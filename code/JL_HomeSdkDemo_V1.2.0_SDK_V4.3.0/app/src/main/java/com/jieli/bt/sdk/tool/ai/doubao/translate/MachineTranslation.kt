package com.jieli.bt.sdk.tool.ai.doubao.translate

import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Base64
import com.google.gson.JsonSyntaxException
import com.jieli.bluetooth.bean.configuration.TwsHeadsetConfiguration
import com.jieli.bluetooth.bean.translation.AudioData
import com.jieli.bluetooth.bean.translation.TranslationMode
import com.jieli.bluetooth.bean.translation.TranslationResult
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.interfaces.rcsp.translation.AITranslationCallback
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.data.result.StateResult
import com.jieli.bt.sdk.tool.ai.doubao.basic.AIConfig
import com.jieli.bt.sdk.tool.ai.doubao.basic.AiKeys
import com.jieli.bt.sdk.tool.ai.doubao.basic.WebSocketClient
import com.jieli.bt.sdk.tool.ai.doubao.translate.auth.SignSpeechTranslate
import com.jieli.bt.sdk.tool.ai.doubao.translate.model.Language.Language
import com.jieli.bt.sdk.tool.ai.doubao.translate.model.request.Configuration
import com.jieli.bt.sdk.tool.ai.doubao.translate.model.request.StopTranslateRequest
import com.jieli.bt.sdk.tool.ai.doubao.translate.model.request.TranslateConfigRequest
import com.jieli.bt.sdk.tool.ai.doubao.translate.model.request.TranslateDataRequest
import com.jieli.bt.sdk.tool.ai.doubao.translate.model.response.TranslationResponse
import com.jieli.bt.sdk.tool.ai.doubao.tts.OnTtsResultCallback
import com.jieli.bt.sdk.tool.ai.doubao.tts.TtsManager
import com.jieli.bt.sdk.tool.ai.doubao.tts.model.TtsTask
import com.jieli.bt.sdk.tool.configure.ConfigurationKit
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.net.URI
import java.util.concurrent.atomic.AtomicLong

/**
 * MachineTranslation
 *
 * @author zqjasonZhong
 * @since 2025/3/21
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 豆包机器翻译（实时翻译引擎）
 *
 * 引擎策略：
 * - AI 翻译**优先使用同声传译 AST v2.0**（连续音频流，识别+翻译一体，尾句由服务端 flush）；
 * - 仅当 QR 未下发统一语音侧 apiKey（历史鉴权）时，回退旧版语音流翻译 SpeechTranslate（AK/SK）。
 */
class MachineTranslation(
    val audioType: Int = Constants.AUDIO_TYPE_OPUS,
    val twsCfg: TwsHeadsetConfiguration? = null,
    val translationMode: Int = TranslationMode.MODE_IDLE,
    val roleName: String = ""
) {

    companion object {
        private const val TAG = "MachineTranslation"

        /** AST 会话结束后等待 TTS 排空的轮询间隔 */
        private const val WAIT_TTS_IDLE_INTERVAL_MS = 100L

        /** AST 会话结束后等待 TTS 排空的上限，防止 handler 永久轮询 */
        private const val WAIT_TTS_IDLE_TIMEOUT_MS = 30_000L

        /** 主动 stop 后等待服务端 SessionFinished 的上限 */
        private const val STOP_TIMEOUT_MS = 3000L

        /** 配置帧发送前暂存设备音频的上限（约 2 秒 OPUS 数据） */
        private const val MAX_PENDING_AUDIO_BYTES = 4 * 1024

        /** AST 空闲保活检查间隔 */
        private const val AST_KEEPALIVE_TICK_MS = 100L

        /** 单次补静音的最大时长，避免空闲很久后一次性发送过大 */
        private const val AST_SILENCE_MAX_FILL_MS = 200L

        /** AST 音频采样率 */
        private const val AST_SAMPLE_RATE = 16000

        /** 16bit 单声道每采样字节数 */
        private const val BYTES_PER_SAMPLE = 2

        /** 每毫秒音频字节数 */
        private const val BYTES_PER_MS = AST_SAMPLE_RATE * BYTES_PER_SAMPLE / 1000
    }

    private val webSocketClient = WebSocketClient()

    /**
     * 日志 TAG
     *
     * 面对面翻译(左右耳)模式下会同时存在 Main/Secondary 两个实例，
     * 只靠类名无法区分是哪一路音频的结果，这里追加角色名。
     */
    private val logTag: String = if (roleName.isBlank()) TAG else "$TAG-$roleName"

    /**
     * 工作状态
     */
    private val workState = StateResult<Wrapper>(AIConfig.OP_TRANSLATE)

    /**
     * 同声传译 AST v2.0 引擎
     */
    private var astTranslation: SimultaneousTranslationV2? = null

    /**
     * 音频来源（TTS 下发时沿用输入来源，保证左右耳/上下行路由一致）
     *
     * 同时作为字幕方向的判据对外只读暴露：同一条解码链路上可能并发跑着正向/反向两条会话，
     * 字幕只能用产生该结果的那条会话的来源，不能取全局的「最近一次输入音频来源」。
     */
    var audioSource: Int = AudioData.SOURCE_PHONE_MIC
        private set

    /**
     * 最近一句源语言字幕文本（AST）
     */
    private var lastSourceText: String = ""

    private var isUseStop: Boolean = false

    /**
     * 本次会话是否使用 AST v2
     */
    private var useAstEngine: Boolean = false

    /**
     * 旧版语音流会话是否已就绪（Configuration 已发送）
     *
     * 连接建立后必须先发送配置帧，否则服务端会返回
     * -400 configuration not set 并关闭会话。
     */
    @Volatile
    private var isSessionReady: Boolean = false

    /**
     * 配置帧发送前暂存的设备音频
     */
    private val pendingAudioLock = Object()
    private val pendingAudio = ArrayDeque<ByteArray>()
    private var pendingAudioBytes: Int = 0

    /**
     * 结果 ID 自增
     */
    private val resultId = AtomicLong(0)

    /**
     * 会话结束后的收尾任务
     */
    private var pendingStopCode: Int? = null
    private var pendingStopMessage: String? = null
    private var pendingStopDeadline: Long = 0L

    private val uiHandler = Handler(Looper.getMainLooper())

    /**
     * 最近一次收到真实音频的时间
     */
    private var lastAudioTimeMs: Long = 0L

    /**
     * AST 空闲保活任务
     *
     * 双向翻译时两个方向共用一个 TTS 队列、各自一个云端会话，
     * 空闲方向的会话需要持续发送静音帧，否则会被服务端判定超时。
     */
    private val keepAliveTask = object : Runnable {
        override fun run() {
            if (!isWorking()) return
            val ast = astTranslation ?: return
            if (!ast.isWorking) return
            val now = System.currentTimeMillis()
            val idleMs = now - lastAudioTimeMs
            //按实际空闲时长补静音，不能依赖 Handler 定时精度：
            //20ms 定时在真机上会抖动，累计后输入时间轴落后，服务端判定 AudioSendSlow(45000014)
            if (idleMs >= AST_KEEPALIVE_TICK_MS) {
                val fillMs = idleMs.coerceAtMost(AST_SILENCE_MAX_FILL_MS)
                ast.sendAudio(ByteArray((fillMs * BYTES_PER_MS).toInt()))
                lastAudioTimeMs += fillMs
            }
            uiHandler.postDelayed(this, AST_KEEPALIVE_TICK_MS)
        }
    }

    /**
     * stop 后若服务端迟迟不回 SessionFinished，强制关连接收尾，避免会话悬挂
     */
    private val stopWatchdog = Runnable {
        if (!isWorking() || pendingStopCode != null) return@Runnable
        JL_Log.w(logTag, "stopWatchdog", "stop timeout, force close session.")
        if (useAstEngine) {
            astTranslation?.forceStop()
        } else {
            webSocketClient.stop()
            finishSession(ErrorCode.ERR_NONE, "Stop timeout.")
        }
    }

    fun isWorking(): Boolean = workState.state == StateResult.STATE_WORKING

    fun start(configuration: Configuration, callback: AITranslationCallback) {
        if (isWorking()) {
            callbackTranslationStop(callback, ErrorCode.SUB_ERR_OPERATION_IN_PROGRESS)
            return
        }
        // 复用实例时，上一次的 STOP 状态不能阻止本次回调
        workState.state = StateResult.STATE_IDLE
        isUseStop = false
        isSessionReady = false
        clearPendingAudio()
        lastSourceText = ""
        pendingStopCode = null
        pendingStopMessage = null

        val auth = ConfigurationKit.getInstance().getAiAuthMessage()
        val translationMsg = auth?.getDoubaoTranslationMessage()
        val accessKey = translationMsg?.accessKey.orEmpty()
        val secretKey = translationMsg?.secretKey.orEmpty()
        val speechKey = AiKeys.speechOf(auth)

        // AI 翻译优先走同声传译 AST v2；只有统一语音侧 Key 缺失时才回退旧版 SpeechTranslate（AK/SK）
        useAstEngine = speechKey.isNotEmpty()

        workState.data = Wrapper(configuration, callback)
        JL_Log.i(
            logTag, "start",
            "mode=$translationMode, useAst=$useAstEngine, configuration=$configuration"
        )
        // 与旧逻辑保持一致：进入翻译模式即回调 onStart；AST 就绪时不再重复回调
        callbackWorking(callback)

        if (useAstEngine) {
            startAst(configuration, callback)
        } else {
            if (accessKey.isEmpty() || secretKey.isEmpty()) {
                callbackTranslationStop(
                    callback,
                    ErrorCode.SUB_ERR_UNSUPPORTED_FUNCTION,
                    "Missing AI auth. Need speech API Key or AK/SK."
                )
                return
            }
            startLegacy(configuration, callback, accessKey, secretKey)
        }
    }

    fun writeAudio(source: Int = AudioData.SOURCE_PHONE_MIC, data: ByteArray): Boolean {
        if (data.isEmpty() || !isWorking()) return false
        this.audioSource = source
        lastAudioTimeMs = System.currentTimeMillis()
        if (useAstEngine) {
            return astTranslation?.sendAudio(data) ?: false
        }
        // 旧版语音流必须等配置帧发送成功后再写音频，否则服务端会判定未配置
        if (!isSessionReady) {
            // 连接建立阶段的语音先缓存，配置发送成功后再补发，避免第一句缺头
            cachePendingAudio(data)
            return true
        }
        return webSocketClient.sendMessage(
            TranslateDataRequest(Base64.encodeToString(data, Base64.NO_WRAP)).toString()
        )
    }

    /**
     * 暂存配置帧发送前的设备音频
     *
     * 超过上限时丢弃最旧的数据，保证内存占用可控。
     */
    private fun cachePendingAudio(data: ByteArray) {
        synchronized(pendingAudioLock) {
            while (pendingAudio.isNotEmpty()
                && pendingAudioBytes + data.size > MAX_PENDING_AUDIO_BYTES
            ) {
                pendingAudioBytes -= pendingAudio.removeFirst().size
            }
            if (pendingAudioBytes + data.size > MAX_PENDING_AUDIO_BYTES) return
            pendingAudio.addLast(data.copyOf())
            pendingAudioBytes += data.size
        }
    }

    /**
     * 补发配置帧发送前暂存的设备音频
     */
    private fun flushPendingAudio() {
        val packets = synchronized(pendingAudioLock) {
            val list = pendingAudio.toList()
            pendingAudio.clear()
            pendingAudioBytes = 0
            list
        }
        if (packets.isEmpty()) return
        JL_Log.d(logTag, "flushPendingAudio", "size: ${packets.size}")
        packets.forEach { data ->
            webSocketClient.sendMessage(
                TranslateDataRequest(Base64.encodeToString(data, Base64.NO_WRAP)).toString()
            )
        }
    }

    private fun clearPendingAudio() {
        synchronized(pendingAudioLock) {
            pendingAudio.clear()
            pendingAudioBytes = 0
        }
    }

    fun stop() {
        if (isWorking()) {
            isUseStop = true
        }
        JL_Log.d(logTag, "stop", "useAst=$useAstEngine, isWorking=${isWorking()}")
        if (useAstEngine) {
            astTranslation?.stop()
        } else {
            if (!webSocketClient.sendMessage(StopTranslateRequest().toString())) {
                webSocketClient.stop()
                finishSession(ErrorCode.ERR_NONE, "User stops translating.")
            }
        }
        uiHandler.removeCallbacks(keepAliveTask)
        uiHandler.removeCallbacks(stopWatchdog)
        uiHandler.postDelayed(stopWatchdog, STOP_TIMEOUT_MS)
    }

    /**
     * 外部主动上报错误并结束会话
     */
    fun callbackTranslationStop(code: Int, message: String) {
        callbackTranslationStop(getCallback(), code, message)
    }

    // ---------------------------------- AST v2 ----------------------------------

    private fun startAst(configuration: Configuration, callback: AITranslationCallback) {
        val sourceLang = configuration.SourceLanguage
        val targetLang = configuration.TargetLanguages.firstOrNull() ?: Language.LANG_EN
        astTranslation = SimultaneousTranslationV2(roleName)
        astTranslation?.start(sourceLang, targetLang, AIConfig.AST_MODE_S2T,
            callback = object : SimultaneousTranslationV2.AstCallback {
                override fun onReady() {
                    JL_Log.i(logTag, "startAst", "AST session ready.")
                    lastAudioTimeMs = System.currentTimeMillis()
                    uiHandler.removeCallbacks(keepAliveTask)
                    uiHandler.postDelayed(keepAliveTask, AST_KEEPALIVE_TICK_MS)
                    callbackWorking(callback)
                }

                override fun onSourceSubtitleStart(startTime: Int, spkChg: Boolean) {}

                override fun onSourceSubtitleText(text: String) {}

                override fun onSourceSubtitleEnd(startTime: Int, endTime: Int, text: String) {
                    lastSourceText = text
                }

                override fun onTranslationSubtitleStart(startTime: Int, spkChg: Boolean) {}

                override fun onTranslationSubtitleText(text: String) {}

                override fun onTranslationSubtitleEnd(
                    startTime: Int,
                    endTime: Int,
                    text: String
                ) {
                    if (text.isEmpty()) return
                    handleTranslationText(configuration, text)
                }

                override fun onUsage(statusCode: Int, message: String) {
                    JL_Log.d(logTag, "startAst", "usage: status=$statusCode, message=$message")
                }

                override fun onAudioMuted(durationMs: Int) {
                    JL_Log.d(logTag, "startAst", "audio muted ${durationMs}ms.")
                }

                override fun onError(code: Int, message: String) {
                    JL_Log.w(
                        logTag, "startAst",
                        "error: ${CommonUtil.formatInt(code)}, $message"
                    )
                    callbackTranslationError(getCallback(), resultId.get(), code, message)
                    // 部分错误不会再有 onStop，主动收尾，避免会话悬挂
                    finishSession(code, message)
                }

                override fun onStop() {
                    finishSession(ErrorCode.ERR_NONE, "AST session finished.")
                }
            })
    }

    // ---------------------------------- 旧版语音流 ----------------------------------

    private fun startLegacy(
        configuration: Configuration,
        callback: AITranslationCallback,
        accessKey: String,
        secretKey: String
    ) {
        val signSpeechTranslate = SignSpeechTranslate(
            AIConfig.REGION,
            AIConfig.SERVICE,
            AIConfig.HOST,
            AIConfig.PATH,
            accessKey,
            secretKey
        )
        try {
            val signUrl = signSpeechTranslate.getSignUrl(AIConfig.API, AIConfig.VERSION, ByteArray(0))
            val url = URI("wss://${AIConfig.HOST}${AIConfig.PATH}?$signUrl")
            JL_Log.d(logTag, "startLegacy", "url: $url")
            webSocketClient.start(
                Request.Builder().url(url.toString())
                    .header("Accept", "application/json")
                    .build(), object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        val configSent = webSocketClient.sendMessage(
                            TranslateConfigRequest(configuration).toString()
                        )
                        if (!configSent) {
                            JL_Log.w(logTag, "onOpen", "Failed to send translation configuration.")
                            callbackTranslationStop(
                                callback,
                                ErrorCode.SUB_ERR_IO_EXCEPTION,
                                "Failed to send translation configuration."
                            )
                            webSocketClient.stop()
                            return
                        }
                        // 配置帧发送成功后才允许写入音频，避免音频先于配置到达服务端
                        isSessionReady = true
                        flushPendingAudio()
                        callbackWorking(getCallback())
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {}

                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                        handleLegacyData(bytes.utf8())
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        JL_Log.w(logTag, "onFailure", "error: ${t.message}")
                        callbackTranslationError(
                            getCallback(), resultId.get(),
                            ErrorCode.SUB_ERR_IO_EXCEPTION, t.message ?: "IO Exception"
                        )
                        finishSession(ErrorCode.SUB_ERR_IO_EXCEPTION, t.message ?: "IO Exception")
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        if (isUseStop) {
                            finishSession(ErrorCode.ERR_NONE, "User stops translating.")
                        } else if (code == 1000) {
                            // 服务端主动正常关闭：视为会话提前结束
                            finishSession(ErrorCode.SUB_ERR_OP_FAILED, "Server closed the session.")
                        } else {
                            finishSession(code, reason)
                        }
                    }
                })
        } catch (e: Exception) {
            callbackTranslationStop(
                callback,
                ErrorCode.SUB_ERR_IO_EXCEPTION,
                "Exception: ${e.message}"
            )
        }
    }

    // ---------------------------------- 结果处理 ----------------------------------

    private fun handleLegacyData(content: String?) {
        if (!isWorking() || content.isNullOrEmpty()) return
        val wrapper = workState.data ?: return
        try {
            val response = AIConfig.gson.fromJson(content, TranslationResponse::class.java)
            JL_Log.d(logTag, "handleLegacyData", "json: $content")
            response.ResponseMetaData?.Error?.let { error ->
                // -500 INTERNAL_ERROR 是服务端偶发，忽略，避免误报中断会话
                if (error.Code != "-500" || error.Message != "INTERNAL_ERROR") {
                    callbackTranslationError(
                        wrapper.callback, resultId.get(),
                        ErrorCode.SUB_ERR_OP_FAILED, error.toString()
                    )
                }
                return
            }
            val subtitle = response.Subtitle ?: return
            if (subtitle.Definite != true) return
            if (TextUtils.equals(subtitle.Language, wrapper.configuration.SourceLanguage)) {
                lastSourceText = subtitle.Text
                return
            }
            val result = TranslationResult()
                .setId(subtitle.Sequence.toLong())
                .setSrcLanguage(subtitle.Language ?: wrapper.configuration.SourceLanguage)
                .setNlpText(lastSourceText)
                .setDestLanguage(subtitle.Language ?: Language.LANG_ZH)
                .setTranslationText(subtitle.Text)
            handleTranslationResult(wrapper, result)
        } catch (e: JsonSyntaxException) {
            JL_Log.w(logTag, "handleLegacyData", "error: $e")
            callbackTranslationError(
                workState.data?.callback, resultId.get(),
                ErrorCode.SUB_ERR_PARSE_DATA, e.message ?: "Parse error"
            )
        }
    }

    private fun handleTranslationText(configuration: Configuration, text: String) {
        val result = TranslationResult()
            .setId(resultId.incrementAndGet())
            .setSrcLanguage(configuration.SourceLanguage)
            .setNlpText(lastSourceText)
            .setDestLanguage(configuration.TargetLanguages.firstOrNull() ?: Language.LANG_EN)
            .setTranslationText(text)
        handleTranslationResult(workState.data ?: return, result)
    }

    private fun handleTranslationResult(wrapper: Wrapper, result: TranslationResult) {
        val callback = wrapper.callback
        val isPlayAudioInAVTranslation = isPlayAudioInAVTranslation()
        // 通话录音/音频翻译（非 AV 播报）不需要 TTS，直接上抛文本结果
        if (translationMode == TranslationMode.MODE_CALL_RECORD
            || (translationMode == TranslationMode.MODE_AUDIO_TRANSLATION
                    && !isPlayAudioInAVTranslation)
        ) {
            callbackTranslationResult(callback, result)
            return
        }
        tryToTTS(result, callback)
    }

    private fun tryToTTS(result: TranslationResult, callback: AITranslationCallback) {
        // 面对面翻译(手机+耳机)的设备方向必须由手机扬声器外放：耳机此时仍连接着，
        // 不指定扬声器时 AudioTrack 会被路由回耳机，设备端的译文又回到耳机里
        val isUseSpeaker = shouldPlayTTSOnPhoneSpeaker()
        val isLocalPlay = isUseSpeaker || shouldPlayTTSLocally()
        JL_Log.i(
            logTag, "tryToTTS",
            "audioSource=${AudioData.printfAudioSource(audioSource)}, isLocalPlay=$isLocalPlay, isUseSpeaker=$isUseSpeaker"
        )
        // 声明 TTS 音频类型/来源，供 TtsManager 选择编码器与下发通道
        result.translationTTSData = AudioData(audioSource, audioType, ByteArray(0))
        val task = TtsTask(
            translationResult = result,
            audioSource = audioSource,
            audioType = audioType,
            isLocalPlay = isLocalPlay,
            isUseSpeaker = isUseSpeaker,
            callback = object : OnTtsResultCallback {
                override fun onStart() {}

                override fun onAudioData(result: TranslationResult, audioData: AudioData) {
                    if (!isWorking()) return
                    // 轻量结果逐包复用 onTranslateResult 通道，由 SDK 串行下发设备
                    val packetResult = TranslationResult()
                        .setId(result.id)
                        .setTranslationTTSData(audioData)
                    callbackTranslationResult(getCallback(), packetResult)
                }

                override fun onStop(result: TranslationResult, filePaths: Array<String>?) {
                    // 流式包已逐包上抛，这里只补最终文本结果
                    result.translationTTSData = null
                    if (isWorking()) {
                        callbackTranslationResult(getCallback(), result)
                    }
                    tryDeliverPendingStop()
                }

                override fun onError(result: TranslationResult, code: Int, message: String) {
                    callbackTranslationError(getCallback(), result.id, code, message)
                    tryDeliverPendingStop()
                }
            }
        )
        if (!TtsManager.getInstance().addTask(task)) {
            val code = ErrorCode.SUB_ERR_OP_FAILED
            callbackTranslationError(callback, result.id, code, ErrorCode.code2Msg(code))
        }
    }

    /**
     * 会话已结束：等 TTS 队列排空（尾句播完/下发完）后再向上层回调 onStop，
     * 避免 SDK 提前退出翻译模式导致尾句音频被截断。
     */
    private fun finishSession(code: Int, message: String?) {
        // AST/WebSocket 回调可能来自 OkHttp 线程，统一切到主线程处理收尾状态
        uiHandler.post {
            if (pendingStopCode == null) {
                pendingStopDeadline = System.currentTimeMillis() + WAIT_TTS_IDLE_TIMEOUT_MS
            }
            pendingStopCode = code
            pendingStopMessage = message
            tryDeliverPendingStop()
        }
    }

    private fun tryDeliverPendingStop() {
        val code = pendingStopCode ?: return
        if (TtsManager.getInstance().isBusy()
            && System.currentTimeMillis() < pendingStopDeadline
        ) {
            uiHandler.removeCallbacksAndMessages(null)
            uiHandler.postDelayed({ tryDeliverPendingStop() }, WAIT_TTS_IDLE_INTERVAL_MS)
            return
        }
        pendingStopCode = null
        val message = pendingStopMessage
        pendingStopMessage = null
        callbackTranslationStop(getCallback(), code, message)
    }

    /**
     * 面对面翻译(手机+耳机)的设备方向，TTS 是否由手机扬声器外放
     *
     * 该模式两端轮流说话：设备端说话的译文必须在手机外放，否则两人的译文都从耳机出来；
     * 手机端说话的译文下发设备播报(设备支持 A2DP 时可走 A2DP)。
     */
    private fun shouldPlayTTSOnPhoneSpeaker(): Boolean =
        translationMode == TranslationMode.MODE_FACE_TO_FACE_TRANSLATION
                && audioSource == AudioData.SOURCE_DEVICE_MIC

    /**
     * TTS 是否在手机本地播报
     *
     * 面对面翻译(手机+耳机)模式按录音源分流：设备方向强制外放，
     * 手机方向与其它模式一样，只有设备支持 A2DP 播报时才本地播放。
     */
    private fun shouldPlayTTSLocally(): Boolean {
        if (translationMode == TranslationMode.MODE_FACE_TO_FACE_TRANSLATION) {
            return shouldPlayTTSOnPhoneSpeaker() || isPlayAudio()
        }
        return isPlayAudio()
                && (translationMode != TranslationMode.MODE_AUDIO_TRANSLATION
                || !isPlayAudioInAVTranslation())
    }

    private fun isPlayAudio(): Boolean {
        return translationMode != TranslationMode.MODE_CALL_TRANSLATION
                && translationMode != TranslationMode.MODE_CALL_TRANSLATION_WITH_STEREO
                && translationMode != TranslationMode.MODE_CALL_RECORD
                && twsCfg?.isUseA2dpPlay == true
    }

    private fun isPlayAudioInAVTranslation(): Boolean {
        return twsCfg?.isPlayAudioInAVTranslation == true
    }

    private fun getCallback(): AITranslationCallback? = workState.data?.callback

    private fun callbackWorking(callback: AITranslationCallback?) {
        if (workState.state == StateResult.STATE_WORKING) return
        workState.state = StateResult.STATE_WORKING
        workState.code = ErrorCode.ERR_NONE
        workState.progress = 0f
        callback?.onStart()
    }

    private fun callbackTranslationResult(
        callback: AITranslationCallback?,
        result: TranslationResult
    ) {
        if (workState.state != StateResult.STATE_WORKING) return
        JL_Log.i(logTag, "callbackTranslationResult", "result: $result")
        callback?.onTranslateResult(result)
    }

    private fun callbackTranslationError(
        callback: AITranslationCallback?,
        id: Long,
        code: Int,
        message: String? = ErrorCode.code2Msg(code)
    ) {
        if (workState.state != StateResult.STATE_WORKING) return
        JL_Log.w(
            logTag, "callbackTranslationError",
            "id: $id, code: ${CommonUtil.formatInt(code)}, $message"
        )
        callback?.onTranslateError(id, code, message)
    }

    private fun callbackTranslationStop(
        callback: AITranslationCallback?,
        code: Int,
        message: String? = ErrorCode.code2Msg(code)
    ) {
        if (workState.state == StateResult.STATE_FINISH) return
        var finalCode = code
        var finalMessage = message
        if (isUseStop) {
            finalCode = ErrorCode.ERR_NONE
            finalMessage = "User stops translating."
            isUseStop = false
        }
        JL_Log.i(
            logTag, "callbackTranslationStop",
            "code: ${CommonUtil.formatInt(finalCode)}, $finalMessage"
        )
        workState.state = StateResult.STATE_FINISH
        isSessionReady = false
        clearPendingAudio()
        uiHandler.removeCallbacksAndMessages(null)
        astTranslation = null
        // 注意：这里不能 stop 全局 TtsManager —— 左右耳/主从两个角色共用一条 TTS 串行队列，
        // 单个角色先结束就全局 stop 会把另一角色尚未播完的译文截断。
        // 只有整个翻译流程结束时（AITranslationImpl.stopTranslating）才统一停止。
        callback?.onStop(finalCode, finalMessage)
    }

    private inner class Wrapper(
        val configuration: Configuration,
        val callback: AITranslationCallback
    )
}
