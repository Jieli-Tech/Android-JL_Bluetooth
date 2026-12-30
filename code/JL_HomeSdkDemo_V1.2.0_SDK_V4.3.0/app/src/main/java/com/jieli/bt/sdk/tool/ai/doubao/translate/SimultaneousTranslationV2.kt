package com.jieli.bt.sdk.tool.ai.doubao.translate

import android.os.Handler
import android.os.Looper
import com.google.protobuf.ByteString as PbByteString
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.tool.ai.doubao.basic.AIConfig
import com.jieli.bt.sdk.tool.ai.doubao.basic.AiKeys
import com.jieli.bt.sdk.tool.ai.doubao.basic.WebSocketClient
import data.speech.ast.AstService
import data.speech.common.Rpcmeta
import data.speech.event.Events
import data.speech.understanding.AuBase
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.util.UUID

/**
 * SimultaneousTranslationV2
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @since 2026/10/20
 * @desc 火山引擎同声传译 AST v2.0（protobuf 二进制协议）
 *
 * 协议流程：
 *   1. wss 连接 → 发送 StartSession(100)
 *   2. 收到 SessionStarted(150) → onReady，开始送音频
 *   3. 循环发送 TaskRequest(200) [raw PCM 16k/16bit/mono]
 *   4. SourceSubtitleStart(650)/Response(651)/End(652) → 源语言字幕
 *   5. TranslationSubtitleStart(653)/Response(654)/End(655) → 译文
 *   6. 发送 FinishSession(102) → SessionFinished(152) → 连接关闭 → onStop
 */
class SimultaneousTranslationV2(
    private val roleName: String = ""
) {

    companion object {
        private const val TAG = "SimultaneousTranslationV2"
    }

    interface AstCallback {
        /** 会话就绪，可以开始发送音频 */
        fun onReady()

        fun onSourceSubtitleStart(startTime: Int, spkChg: Boolean)

        /** 源语言字幕增量文本 */
        fun onSourceSubtitleText(text: String)

        /** 源语言字幕句子结束（含最终文本） */
        fun onSourceSubtitleEnd(startTime: Int, endTime: Int, text: String)

        fun onTranslationSubtitleStart(startTime: Int, spkChg: Boolean)

        /** 译文增量文本 */
        fun onTranslationSubtitleText(text: String)

        /** 译文句子结束（含最终文本） */
        fun onTranslationSubtitleEnd(startTime: Int, endTime: Int, text: String)

        fun onUsage(statusCode: Int, message: String)

        /** 服务端 VAD 静音检测 */
        fun onAudioMuted(durationMs: Int)

        fun onError(code: Int, message: String)

        /** 会话结束（正常/异常关闭都会回调一次） */
        fun onStop()
    }

    private val webSocketClient = WebSocketClient()

    /**
     * 日志 TAG
     *
     * 左右耳模式会同时存在 Main/Secondary 两个会话，需按角色区分字幕事件。
     */
    private val logTag: String = if (roleName.isBlank()) TAG else "$TAG-$roleName"

    private val uiHandler = Handler(Looper.getMainLooper())

    @Volatile
    var isWorking: Boolean = false
        private set

    @Volatile
    private var isReady: Boolean = false

    private var sessionId: String = ""

    private val readyTimeout = Runnable {
        if (!isWorking || isReady) return@Runnable
        JL_Log.w(logTag, "readyTimeout", "SessionStarted not received in ${AIConfig.AST_READY_TIMEOUT_MS}ms.")
        callback?.onError(
            com.jieli.bluetooth.constant.ErrorCode.SUB_ERR_IO_EXCEPTION,
            "Connect AST server timeout."
        )
        stop()
    }

    private var callback: AstCallback? = null

    fun start(
        sourceLang: String,
        targetLang: String,
        mode: String = AIConfig.AST_MODE_S2T,
        callback: AstCallback
    ) {
        if (isWorking) {
            callback.onStop()
            return
        }
        val apiKey = AiKeys.speech()
        if (apiKey.isEmpty()) {
            callback.onError(
                com.jieli.bluetooth.constant.ErrorCode.SUB_ERR_UNSUPPORTED_FUNCTION,
                "Missing AST API Key. Please scan the AI auth QR code."
            )
            callback.onStop()
            return
        }

        this.callback = callback
        isReady = false
        isWorking = true
        sessionId = UUID.randomUUID().toString()
        val url = "wss://${AIConfig.AST_HOST}${AIConfig.AST_PATH}"
        JL_Log.d(
            logTag, "start",
            "url: $url, mode=$mode, src=$sourceLang → tgt=$targetLang, sessionId=$sessionId"
        )

        uiHandler.removeCallbacks(readyTimeout)
        uiHandler.postDelayed(readyTimeout, AIConfig.AST_READY_TIMEOUT_MS)

        val startReq = buildStartSessionRequest(sourceLang, targetLang, mode)
        webSocketClient.start(
            Request.Builder()
                .url(url)
                .header(AIConfig.HEADER_API_KEY, apiKey)
                .header("X-Api-Resource-Id", AIConfig.AST_RESOURCE_ID)
                .header("X-Api-Connect-Id", sessionId)
                .build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    JL_Log.i(logTag, "onOpen", "connected, sending StartSession")
                    webSocketClient.sendData(startReq.toByteArray().toByteString())
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    // AST v2 服务端只发二进制 protobuf
                    JL_Log.d(logTag, "onMessage", "unexpected text: $text")
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    handleBinaryMessage(bytes)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    JL_Log.w(logTag, "onFailure", "error: ${t.message}")
                    if (isWorking) {
                        callback.onError(
                            com.jieli.bluetooth.constant.ErrorCode.SUB_ERR_IO_EXCEPTION,
                            "AST connect failed. ${t.message}"
                        )
                        callbackStop()
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    JL_Log.i(logTag, "onClosed", "code=$code, reason=$reason")
                    if (isWorking) callbackStop()
                }
            }
        )
    }

    /**
     * 发送 PCM 音频（16kHz/16bit/单声道）
     */
    fun sendAudio(data: ByteArray): Boolean {
        if (!isWorking || !isReady || data.isEmpty()) return false
        val request = AstService.TranslateRequest.newBuilder()
            .setRequestMeta(
                Rpcmeta.RequestMeta.newBuilder().setSessionID(sessionId)
            )
            .setEvent(Events.Type.TaskRequest)
            .setSourceAudio(
                AuBase.Audio.newBuilder().setBinaryData(PbByteString.copyFrom(data))
            )
            .build()
        return webSocketClient.sendData(request.toByteArray().toByteString())
    }

    fun stop() {
        JL_Log.d(logTag, "stop", "isWorking=$isWorking, isReady=$isReady")
        uiHandler.removeCallbacks(readyTimeout)
        if (isWorking) {
            val finishReq = AstService.TranslateRequest.newBuilder()
                .setRequestMeta(
                    Rpcmeta.RequestMeta.newBuilder().setSessionID(sessionId)
                )
                .setEvent(Events.Type.FinishSession)
                .build()
            if (!webSocketClient.sendData(finishReq.toByteArray().toByteString())) {
                webSocketClient.stop()
                callbackStop()
            }
        } else {
            webSocketClient.stop()
        }
    }

    /**
     * 强制结束会话（停止看门狗/异常中断用）：直接关闭连接并回调 onStop，不等待服务端 FinishSession
     */
    fun forceStop() {
        JL_Log.w(logTag, "forceStop", "close session directly.")
        uiHandler.removeCallbacks(readyTimeout)
        webSocketClient.stop()
        callbackStop()
    }

    private fun buildStartSessionRequest(
        sourceLang: String,
        targetLang: String,
        mode: String
    ): AstService.TranslateRequest {
        return AstService.TranslateRequest.newBuilder()
            .setRequestMeta(
                Rpcmeta.RequestMeta.newBuilder().setSessionID(sessionId)
            )
            .setEvent(Events.Type.StartSession)
            .setUser(
                AuBase.User.newBuilder()
                    .setUid(UUID.randomUUID().toString())
                    .setDid("JL_HomeSdkDemo")
                    .setPlatform("Android")
            )
            .setSourceAudio(
                AuBase.Audio.newBuilder()
                    .setFormat("wav")
                    .setRate(16000)
                    .setBits(16)
                    .setChannel(1)
            )
            .setRequest(
                AstService.ReqParams.newBuilder()
                    .setMode(mode)
                    .setSourceLanguage(sourceLang)
                    .setTargetLanguage(targetLang)
                    .setEnableSourceLanguageDetect(true)
            )
            .build()
    }

    private fun handleBinaryMessage(bytes: ByteString) {
        if (!isWorking) return
        val cb = callback ?: return
        try {
            val resp = AstService.TranslateResponse.parseFrom(bytes.toByteArray())
            val event = resp.event
            JL_Log.d(
                logTag, "handleBinaryMessage",
                "<-- event=$event, text=${resp.text}, audioLen=${resp.data.size()}"
            )
            when {
                event == Events.Type.SessionStarted -> {
                    JL_Log.i(logTag, "handleBinaryMessage", "SessionStarted(150) - ready")
                    isReady = true
                    uiHandler.removeCallbacks(readyTimeout)
                    cb.onReady()
                }

                event == Events.Type.SourceSubtitleStart -> {
                    cb.onSourceSubtitleStart(resp.startTime, resp.spkChg)
                }

                event == Events.Type.SourceSubtitleResponse -> {
                    if (resp.text.isNotEmpty()) cb.onSourceSubtitleText(resp.text)
                }

                event == Events.Type.SourceSubtitleEnd -> {
                    cb.onSourceSubtitleEnd(resp.startTime, resp.endTime, resp.text)
                }

                event == Events.Type.TranslationSubtitleStart -> {
                    cb.onTranslationSubtitleStart(resp.startTime, resp.spkChg)
                }

                event == Events.Type.TranslationSubtitleResponse -> {
                    if (resp.text.isNotEmpty()) cb.onTranslationSubtitleText(resp.text)
                }

                event == Events.Type.TranslationSubtitleEnd -> {
                    cb.onTranslationSubtitleEnd(resp.startTime, resp.endTime, resp.text)
                }

                event == Events.Type.UsageResponse -> {
                    val meta = resp.responseMeta
                    cb.onUsage(meta.statusCode, meta.message)
                }

                event == Events.Type.AudioMuted -> {
                    cb.onAudioMuted(resp.mutedDurationMs)
                }

                event == Events.Type.SessionFinished -> {
                    JL_Log.i(logTag, "handleBinaryMessage", "SessionFinished(152)")
                    webSocketClient.stop()
                }

                event == Events.Type.SessionFailed -> {
                    val meta = resp.responseMeta
                    JL_Log.w(
                        logTag, "handleBinaryMessage",
                        "SessionFailed(153) - status=${meta.statusCode}, msg=${meta.message}"
                    )
                    cb.onError(
                        if (meta.statusCode != 0) meta.statusCode
                        else com.jieli.bluetooth.constant.ErrorCode.SUB_ERR_OP_FAILED,
                        meta.message
                    )
                    callbackStop()
                }

                else -> {
                    JL_Log.d(logTag, "handleBinaryMessage", "unknown event: $event")
                }
            }
        } catch (e: Exception) {
            JL_Log.w(logTag, "handleBinaryMessage", "parse error: ${e.message}")
        }
    }

    private fun callbackStop() {
        if (!isWorking) return
        uiHandler.removeCallbacks(readyTimeout)
        JL_Log.i(logTag, "callbackStop", "cleaning up state, calling onStop")
        isWorking = false
        isReady = false
        callback?.onStop()
    }
}
