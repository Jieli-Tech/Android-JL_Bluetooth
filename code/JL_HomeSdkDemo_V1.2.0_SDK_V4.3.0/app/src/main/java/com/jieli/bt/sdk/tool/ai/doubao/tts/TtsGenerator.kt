package com.jieli.bt.sdk.tool.ai.doubao.tts

import android.os.Handler
import android.os.Looper
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.data.result.StateResult
import com.jieli.bt.sdk.tool.ai.doubao.basic.AIConfig
import com.jieli.bt.sdk.tool.ai.doubao.basic.AiKeys
import com.jieli.bt.sdk.tool.ai.doubao.basic.WebSocketClient
import com.jieli.bt.sdk.tool.ai.doubao.tts.model.LegacyApp
import com.jieli.bt.sdk.tool.ai.doubao.tts.model.LegacyAudio
import com.jieli.bt.sdk.tool.ai.doubao.tts.model.LegacyRequest
import com.jieli.bt.sdk.tool.ai.doubao.tts.model.LegacyTtsRequest
import com.jieli.bt.sdk.tool.ai.doubao.tts.model.LegacyTtsResponse
import com.jieli.bt.sdk.tool.ai.doubao.tts.model.TtsRequest
import com.jieli.bt.sdk.tool.ai.doubao.tts.model.TtsResponse
import com.jieli.bt.sdk.tool.ai.doubao.tts.model.User
import com.jieli.bt.sdk.tool.configure.ConfigurationKit
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * TtsGenerator
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @since 2026/10/20
 * @desc 火山引擎 TTS V3 单向流式 WebSocket 合成器
 *
 * 1) 建连头鉴权（X-Api-Key / X-Api-Resource-Id）
 * 2) 一次性下发文本帧，边收 PCM 音频帧边回调 STATE_WORKING(data=PCM 分片)
 * 3) 收到 SessionFinished 后先关闭本会话连接，等物理断开(onClosed)再回调 STATE_STOP(data=完整 PCM)
 *
 * 收尾延迟到物理断开，保证服务端旧 session 已释放；否则下一句立刻建连会触发
 * "session number limit exceeded"。
 */
class TtsGenerator {

    companion object {
        private const val TAG = "TtsGenerator"

        /** SessionFinished/错误帧发起关闭后，等待物理断开的兜底超时 */
        private const val CLOSE_FINISH_TIMEOUT_MS = 1500L

        /** sendText 文本帧头（protocol v1, full-client-request, JSON, 无事件码） */
        private val TEXT_HEADER = byteArrayOf(0x11, 0x10, 0x10, 0x00)

        /** 旧版 V1 使用的 1.0 音色（历史鉴权回退） */
        private const val LEGACY_VOICE = "zh_female_cancan_mars_bigtts"
    }

    private val webSocketClient = WebSocketClient()

    /**
     * 本会话创建的 WebSocket（按引用关闭，避免与下一次 start 的新连接竞态）
     */
    private var sessionSocket: WebSocket? = null

    private val outputStream = ByteArrayOutputStream()

    private val workState = StateResult<ByteArray>(AIConfig.OP_TTS)

    private var result: Int = -1

    private var message: String = ""

    private val uiHandler = Handler(Looper.getMainLooper())

    private var activeCallback: ((StateResult<ByteArray>) -> Unit)? = null

    private val closeFinishWatchdog = Runnable { onCloseFinishTimeout() }

    /**
     * 外部注入的语音侧 API Key（优先于服务端下发的认证信息）
     */
    private var injectApiKey: String = ""

    fun setApiKey(apiKey: String) {
        injectApiKey = apiKey
    }

    fun isWorking(): Boolean = workState.state == StateResult.STATE_WORKING

    fun start(request: TtsRequest, callback: (StateResult<ByteArray>) -> Unit) {
        if (isWorking()) {
            val code = ErrorCode.SUB_ERR_OPERATION_IN_PROGRESS
            callbackFinish(callback, code, ErrorCode.code2Msg(code))
            return
        }
        val apiKey = injectApiKey.takeIf { it.isNotEmpty() } ?: AiKeys.speech()
        if (apiKey.isNotEmpty()) {
            startV3(request, apiKey, callback)
        } else {
            // 新旧鉴权兼容：历史二维码只有 appId/accessToken 时回退旧版 V1 合成
            startLegacy(request, callback)
        }
    }

    private fun startV3(
        request: TtsRequest,
        apiKey: String,
        callback: (StateResult<ByteArray>) -> Unit
    ) {
        callbackWorking(callback, ByteArray(0))
        JL_Log.d(TAG, "start", "$request")
        uiHandler.removeCallbacks(closeFinishWatchdog)
        activeCallback = callback
        sessionSocket = webSocketClient.start(
            Request.Builder()
                .url(AIConfig.TTS_API_URL)
                .header(AIConfig.TTS_HEADER_API_KEY, apiKey)
                .header(AIConfig.TTS_HEADER_RESOURCE_ID, AIConfig.TTS_RESOURCE_ID)
                .header(AIConfig.TTS_HEADER_REQUEST_ID, UUID.randomUUID().toString())
                .build(),
            object : WebSocketListener() {
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    // 旧会话迟到的 onClosed 不能影响当前会话
                    if (webSocket !== sessionSocket) return
                    sessionSocket = null
                    uiHandler.removeCallbacks(closeFinishWatchdog)
                    if (result == -1) {
                        result = ErrorCode.SUB_ERR_OP_FAILED
                        message = "${ErrorCode.code2Msg(result)}. code: ${
                            CommonUtil.formatInt(code)
                        }, reason: $reason"
                    } else if (message.isEmpty()) {
                        message = ErrorCode.code2Msg(result)
                    }
                    JL_Log.i(
                        TAG, "onClosed",
                        "physical closed. code: ${CommonUtil.formatInt(result)}, $message"
                    )
                    val cb = activeCallback
                    activeCallback = null
                    callbackFinish(cb, result, message)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (webSocket !== sessionSocket) return
                    sessionSocket = null
                    uiHandler.removeCallbacks(closeFinishWatchdog)
                    JL_Log.w(TAG, "onFailure", "Throwable: $t")
                    if (result == -1) {
                        result = ErrorCode.SUB_ERR_IO_EXCEPTION
                        message = "IO Exception: $t"
                    }
                    val cb = activeCallback
                    activeCallback = null
                    callbackFinish(cb, result, message)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    if (webSocket !== sessionSocket) return
                    handleData(callback, bytes.toByteArray())
                }

                override fun onOpen(webSocket: WebSocket, response: Response) {
                    configureTts(request)
                }
            })
    }

    /**
     * 旧版 TTS V1（兼容历史二维码）
     *
     * V1 只返回整段 PCM，这里收到末包后一次性作为 STATE_WORKING 分片上抛，
     * 再以 STATE_FINISH 携带完整 PCM 收尾；TtsManager 仍按 200/210 字节分包下发设备。
     */
    private fun startLegacy(
        request: TtsRequest,
        callback: (StateResult<ByteArray>) -> Unit
    ) {
        val ttsMessage = ConfigurationKit.getInstance()
            .getAiAuthMessage()?.getDoubaoTTSMessage()
        val appId = ttsMessage?.appId.orEmpty()
        val accessToken = ttsMessage?.accessToken.orEmpty()
        if (appId.isEmpty() || accessToken.isEmpty()) {
            callbackFinish(
                callback, ErrorCode.SUB_ERR_UNSUPPORTED_FUNCTION,
                "Missing TTS auth. Need speech API Key or appId/accessToken."
            )
            return
        }
        callbackWorking(callback, ByteArray(0))
        uiHandler.removeCallbacks(closeFinishWatchdog)
        activeCallback = callback
        sessionSocket = webSocketClient.start(
            Request.Builder()
                .url(AIConfig.TTS_V1_API_URL)
                .header("Authorization", "Bearer; $accessToken")
                .build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val legacyRequest = LegacyTtsRequest(
                        LegacyApp(appId),
                        User("uid_${System.currentTimeMillis()}"),
                        LegacyAudio(LEGACY_VOICE),
                        LegacyRequest(UUID.randomUUID().toString(), request.reqParams.text)
                    )
                    val jsonBytes = legacyRequest.toString().toByteArray(StandardCharsets.UTF_8)
                    val requestBytes = ByteBuffer.allocate(8 + jsonBytes.size)
                    requestBytes.put(TEXT_HEADER)
                    requestBytes.putInt(jsonBytes.size)
                    requestBytes.put(jsonBytes)
                    webSocketClient.sendData(requestBytes.array().toByteString())
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    if (webSocket !== sessionSocket) return
                    val legacyResponse = LegacyTtsResponse()
                    if (legacyResponse.parseData(bytes.toByteArray()) <= 0) return
                    when (legacyResponse.messageType) {
                        11 -> {
                            if (legacyResponse.messageTypeSpecificFlags == 0) return
                            if (legacyResponse.payload.isNotEmpty()) {
                                try {
                                    outputStream.write(legacyResponse.payload)
                                } catch (_: Exception) {
                                }
                                // 旧版 V1 也是一边收一边播：收到 PCM 分片立即上抛，
                                // 否则整段 PCM 在会话结束时才交给编码器，容易只编出首帧。
                                callbackWorking(callback, legacyResponse.payload)
                            }
                            if (legacyResponse.sequenceNumber < 0) {
                                // 状态已是 WORKING，FINISH 回调仍能携带 outputStream 中的完整 PCM
                                result = ErrorCode.ERR_NONE
                                message = "Success"
                                webSocketClient.stopSocket(sessionSocket)
                                finishLegacy(callback)
                            }
                        }

                        15 -> {
                            result = ErrorCode.SUB_ERR_OP_FAILED
                            message = "code: ${legacyResponse.code}, reason: ${legacyResponse.message}"
                            webSocketClient.stopSocket(sessionSocket)
                            finishLegacy(callback)
                        }
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (webSocket !== sessionSocket) return
                    sessionSocket = null
                    if (activeCallback == null) return
                    if (result == -1) {
                        result = ErrorCode.SUB_ERR_OP_FAILED
                        message = "Connection closed. code: ${CommonUtil.formatInt(code)}, reason: $reason"
                    }
                    finishLegacy(callback)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (webSocket !== sessionSocket) return
                    sessionSocket = null
                    if (activeCallback == null) return
                    if (result == -1) {
                        result = ErrorCode.SUB_ERR_IO_EXCEPTION
                        message = "IO Exception: $t"
                    }
                    finishLegacy(callback)
                }
            })
    }

    private fun finishLegacy(callback: (StateResult<ByteArray>) -> Unit) {
        uiHandler.removeCallbacks(closeFinishWatchdog)
        activeCallback = null
        val code = if (result == -1) ErrorCode.SUB_ERR_OP_FAILED else result
        val msg = message.ifEmpty { ErrorCode.code2Msg(code) }
        callbackFinish(callback, code, msg)
    }

    fun stop() {
        uiHandler.removeCallbacks(closeFinishWatchdog)
        if (isWorking() && result == -1) {
            result = ErrorCode.SUB_ERR_OPERATION_CANCEL
        }
        webSocketClient.stop()
        sessionSocket = null
    }

    /**
     * 强制停止并同步复位工作状态（看门狗/线程中断用）
     */
    fun forceStop() {
        uiHandler.removeCallbacks(closeFinishWatchdog)
        if (isWorking() && result == -1) {
            result = ErrorCode.SUB_ERR_OPERATION_CANCEL
        }
        webSocketClient.stop()
        sessionSocket = null
        workState.state = StateResult.STATE_FINISH
    }

    private fun configureTts(request: TtsRequest) {
        val jsonBytes = request.toString().toByteArray(StandardCharsets.UTF_8)
        val requestBytes = ByteBuffer.allocate(8 + jsonBytes.size)
        requestBytes.put(TEXT_HEADER)
        requestBytes.putInt(jsonBytes.size)
        requestBytes.put(jsonBytes)
        webSocketClient.sendData(requestBytes.array().toByteString())
    }

    private fun armCloseWatchdog() {
        uiHandler.removeCallbacks(closeFinishWatchdog)
        uiHandler.postDelayed(closeFinishWatchdog, CLOSE_FINISH_TIMEOUT_MS)
    }

    private fun onCloseFinishTimeout() {
        if (sessionSocket == null) return
        sessionSocket = null
        if (result == -1) {
            result = ErrorCode.SUB_ERR_OP_FAILED
            message = "close socket timeout."
        } else if (message.isEmpty()) {
            message = ErrorCode.code2Msg(result)
        }
        JL_Log.w(
            TAG, "onCloseFinishTimeout",
            "close socket timeout, finish with code=${CommonUtil.formatInt(result)}, $message"
        )
        val cb = activeCallback
        activeCallback = null
        callbackFinish(cb, result, message)
    }

    private fun handleData(callback: (StateResult<ByteArray>) -> Unit, data: ByteArray) {
        val ttsResponse = TtsResponse()
        val size = ttsResponse.parseData(data)
        if (size <= 0) return
        when (ttsResponse.messageType) {
            TtsResponse.MESSAGE_TYPE_AUDIO_ONLY_RESPONSE -> {
                val pcmData = ttsResponse.payload
                if (pcmData.isNotEmpty()) {
                    try {
                        outputStream.write(pcmData)
                    } catch (_: Exception) {
                    }
                    callbackWorking(callback, pcmData)
                }
            }

            TtsResponse.MESSAGE_TYPE_FULL_SERVER_RESPONSE -> {
                if (ttsResponse.event == TtsResponse.EVENT_SESSION_FINISHED) {
                    val success = ttsResponse.code == TtsResponse.STATUS_SUCCESS
                    JL_Log.i(
                        TAG, "handleData",
                        "SessionFinished. success: $success, code: ${
                            CommonUtil.formatInt(ttsResponse.code)
                        }, msg: ${ttsResponse.message}"
                    )
                    if (success) {
                        result = ErrorCode.ERR_NONE
                    } else {
                        result = ErrorCode.SUB_ERR_OP_FAILED
                        message =
                            "code: ${CommonUtil.formatInt(ttsResponse.code)}, reason: ${ttsResponse.message}"
                    }
                    // 先关连接等物理断开再回调，避免服务端旧 session 未释放
                    webSocketClient.stopSocket(sessionSocket)
                    armCloseWatchdog()
                }
            }

            TtsResponse.MESSAGE_TYPE_ERROR -> {
                result = ErrorCode.SUB_ERR_OP_FAILED
                message =
                    "code: ${CommonUtil.formatInt(ttsResponse.code)}, reason: ${ttsResponse.message}"
                webSocketClient.stopSocket(sessionSocket)
                armCloseWatchdog()
            }
        }
    }

    private fun cloneState(): StateResult<ByteArray> {
        return StateResult<ByteArray>(workState.op).apply {
            state = workState.state
            progress = workState.progress
            code = workState.code
            message = workState.message
            data = workState.data
        }
    }

    private fun callbackWorking(callback: (StateResult<ByteArray>) -> Unit, data: ByteArray) {
        workState.apply {
            val state = state
            code = ErrorCode.ERR_NONE
            this.data = data
            if (state != StateResult.STATE_WORKING) {
                outputStream.reset()
                result = -1
                progress = 0f
                this.state = StateResult.STATE_WORKING
            }
        }
        callback(cloneState())
    }

    private fun callbackFinish(
        callback: ((StateResult<ByteArray>) -> Unit)?,
        code: Int,
        msg: String
    ) {
        if (workState.state == StateResult.STATE_FINISH) {
            JL_Log.w(TAG, "callbackFinish", "state is finish.")
            return
        }
        workState.state = StateResult.STATE_FINISH
        workState.code = code
        workState.message = msg
        if (code == ErrorCode.ERR_NONE) {
            workState.data = outputStream.toByteArray()
        }
        JL_Log.i(TAG, "callbackFinish", "callback, $workState")
        callback?.invoke(cloneState())
        outputStream.reset()
    }
}
