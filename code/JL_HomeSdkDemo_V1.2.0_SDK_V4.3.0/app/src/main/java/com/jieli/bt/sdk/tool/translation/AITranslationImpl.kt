package com.jieli.bt.sdk.tool.translation

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import com.jieli.bluetooth.bean.configuration.TwsHeadsetConfiguration
import com.jieli.bluetooth.bean.translation.AudioData
import com.jieli.bluetooth.bean.translation.TranslationMode
import com.jieli.bluetooth.bean.translation.TranslationResult
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.interfaces.rcsp.translation.AITranslationCallback
import com.jieli.bluetooth.interfaces.rcsp.translation.IAITranslationApi
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.MyApplication
import com.jieli.bt.sdk.data.constant.HomeConstant
import com.jieli.bt.sdk.data.translation.TranslationTestOption
import com.jieli.bt.sdk.tool.ai.doubao.translate.MachineTranslation
import com.jieli.bt.sdk.tool.ai.doubao.translate.model.Language.Language
import com.jieli.bt.sdk.tool.ai.doubao.translate.model.request.Configuration
import com.jieli.bt.sdk.tool.ai.doubao.translate.model.request.HotWord
import com.jieli.bt.sdk.tool.ai.doubao.tts.TtsManager
import com.jieli.bt.sdk.tool.player.AudioPlayer
import com.jieli.bt.sdk.tool.recoder.AudioRecorder
import com.jieli.bt.sdk.tool.recoder.OnRecordStateCallback
import com.jieli.bt.sdk.tool.translation.codec.AudioCodec
import com.jieli.bt.sdk.tool.translation.codec.JLAV2Codec
import com.jieli.bt.sdk.tool.translation.codec.OpusCodec
import com.jieli.bt.sdk.util.FileUtil
import com.jieli.bt.sdk.util.NetworkUtil
import com.jieli.bt.sdk.util.PcmKit
import com.jieli.bt.sdk.util.WavKit
import com.jieli.jl_audio_decode.constant.ErrorCode as JlAudioErrorCode
import com.jieli.jl_audio_decode.opus.model.OpusOption
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.concurrent.atomic.AtomicInteger
import java.util.Calendar
import java.util.Collections
import java.util.Locale

/**
 * AITranslationImpl
 * @author zqjasonZhong
 * @since 2025/1/1
 * @email zhongzhuocheng@zh-jieli.com
 * @desc AI云翻译实现
 */
class AITranslationImpl(
    val testOption: TranslationTestOption,
    private val audioSaver: TranslationAudioSaver,
    var twsCfg: TwsHeadsetConfiguration? = null,
    private val logListener: OnLogListener? = null,
) : IAITranslationApi {

    companion object {

        /**
         * 主要角色
         */
        private const val ROLE_MAIN = 1

        /**
         * 次要角色
         */
        private const val ROLE_SECONDARY = 2

        /**
         * 面对面翻译(左耳右耳)模式的本地测试音频
         *
         * 开启翻译数据测试后，直接读取该文件分片下发到设备左右耳
         */
        private const val TEST_AUDIO_FILE = "translation/test.opus"

        /**
         * 测试音频分片大小
         *
         * test.opus是40Bytes一帧的码流(帧头"KA")，200Bytes即5帧，约100ms音频，
         * 与设备上报的音频包长([AudioCodec.PACKET_SIZE])保持一致
         */
        private const val TEST_AUDIO_BLOCK_SIZE = 200

        /**
         * 手机录音分片大小(OPUS)，与设备上报的音频包长保持一致
         */
        private const val PHONE_RECORD_BLOCK_SIZE = 200

        /**
         * 手机录音分片大小(PCM)
         *
         * 16kHz/16bit/单声道 20ms 对应的字节数，直接上传云端。
         */
        private const val PHONE_RECORD_PCM_BLOCK_SIZE = 640

        /**
         * 手机录音分片大小(JLA_V2)
         */
        private const val PHONE_RECORD_BLOCK_SIZE_JLA_V2 = 210

        /**
         * 面对面翻译(左耳右耳)模式下，需要等待上报录音数据的音频通道
         *
         * SDK在从机进入翻译模式前，会把本该转发给从机的下行数据兜底发到主机，
         * 导致开头一段音频在主机侧重复播放、从机侧丢失。
         * 因此等两台设备的录音数据都上报(说明从机已进入翻译模式)后，才开始下发测试音频
         */
        private val REQUIRED_RECORD_SOURCES = listOf(
            AudioData.SOURCE_E_SCO_UP_LINK,
            AudioData.SOURCE_E_SCO_DOWN_LINK
        )

        /**
         * 等待设备上报录音数据的超时时间(ms)
         */
        private const val RECORD_WAIT_TIMEOUT = 3000L

        @SuppressLint("ConstantLocale")
        val TIME_FORMAT = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())

        private fun getRoleString(role: Int): String {
            return when (role) {
                ROLE_MAIN -> "Main"
                ROLE_SECONDARY -> "Secondary"
                else -> "Unknown Role($role)"
            }
        }

        private fun getAudioTypeString(audioType: Int): String {
            return when (audioType) {
                Constants.AUDIO_TYPE_OPUS -> "OPUS"
                Constants.AUDIO_TYPE_JLA_V2 -> "JLA_V2"
                else -> "PCM"
            }
        }
    }

    val tag: String = AITranslationImpl::class.java.simpleName ?: "AITranslationImpl"

    /**
     * 翻译文本结果监听器
     *
     * 识别文本/译文不会通过 SDK 的 TranslationCallback 上抛，由 UI 直接订阅。
     */
    var translationTextListener: ((TranslationTextResult) -> Unit)? = null

    /**
     * 手机端录音原始码流监听器
     *
     * 录音模式选择"手机端持续录音"时，音频由 App 采集后直接送入解码器，
     * 不会经过 SDK 的设备音频回调([com.jieli.bluetooth.interfaces.rcsp.translation.TranslationCallback.onReceiveAudioData])。
     * 录音文件保存需要这份原始码流，由这里抛给上层，避免手机端录音模式保存不出文件。
     */
    var phoneRecordListener: ((AudioData) -> Unit)? = null

    /**
     * 源语言
     */
    private var translateSourceLanguage: String = Language.LANG_ZH

    /**
     * 目标语言
     */
    private var translateTargetLanguage: String = Language.LANG_EN

    /**
     * 主解码器
     */
    private var mainDecoder: AudioCodec? = null

    /**
     * 次要解码器
     */
    private var secondDecoder: AudioCodec? = null

    /**
     * 是否正在工作
     */
    @Volatile
    private var isWorking = false

    /**
     * 本地测试音频下发任务
     */
    private var testAudioJob: Job? = null

    /**
     * 等待设备上报录音数据的超时任务
     */
    private var recordWaitJob: Job? = null

    /**
     * 自定义解码回调处理
     */
    private var customCallback: CustomStreamCallback? = null

    /**
     * 待下发的测试音频模式
     *
     * 非空表示正在等待设备上报录音数据，数据到齐后才会开始下发
     */
    private var pendingTestAudioMode: TranslationMode? = null

    /**
     * 已上报录音数据的音频通道
     */
    private val recordedAudioSources: MutableSet<Int> = Collections.synchronizedSet(HashSet())

    /**
     * AI云翻译事件回调
     */
    var callback: AITranslationCallback? = null
        private set


    override fun isWorking(): Boolean = isWorking

    /**
     * 设置翻译语言
     *
     * 这里设置的是 Main 方向的语言，Secondary 方向自动取反。
     */
    fun setTranslateLanguages(sourceLanguage: String, targetLanguage: String) {
        translateSourceLanguage = sourceLanguage
        translateTargetLanguage = targetLanguage
    }

    override fun startTranslating(mode: TranslationMode, callback: AITranslationCallback) {
        logMsg("Start AI cloud translation. $mode")
        this.callback = callback
        //开启云翻译流程
        initDecoder(mode)
        isWorking = true
        JL_Log.i(tag, "startTranslating", "$mode")
        this.callback?.onStart()
        tryToStartAppRecord(mode)
        tryToStartTestAudioPush(mode)
    }

    override fun stopTranslating() {
        //停止云翻译流程
        stopTestAudioPush()
        AudioPlayer.getInstance().release()
        // 整个翻译流程结束才停止全局 TTS 队列
        TtsManager.getInstance().stop()
        isWorking = false
        tryToStopAppRecord()
        releaseDecoder()
        JL_Log.i(tag, "stopTranslating", "Stop AI cloud translation.")
        logMsg("Stop AI cloud translation.")
        this.callback?.onStop(0, "Stop Translating.")
        this.callback = null
    }

    override fun writeAudio(audioData: AudioData) {
        if (!isWorking) return
        //保存原始码流，必须放在下面下行数据的提前返回之前，否则会漏掉部分模式的下行数据
        audioSaver.saveAudio(audioData)
        //记录设备上报的录音数据，用于判断从机是否已进入翻译模式
        handleDeviceRecorded(audioData.source)
        //手机端录音的原始码流抛给上层(录音模式保存文件用)
        if (audioData.source == AudioData.SOURCE_PHONE_MIC) {
            phoneRecordListener?.invoke(audioData)
        }
        //手机麦克风采集的 PCM 直接送云端，不用走 OPUS 解码
        if (audioData.source == AudioData.SOURCE_PHONE_MIC
            && audioData.type == Constants.AUDIO_TYPE_PCM
        ) {
            customCallback?.handlePcmAudio(audioData)
            return
        }
        //SDK传递接收到的音频数据，执行线性解码
        if (audioData.source == AudioData.SOURCE_E_SCO_DOWN_LINK) {
            secondDecoder?.writeAudioData(audioData)
            return
        }
        mainDecoder?.writeAudioData(audioData)
    }

    /**
     * 开始手机麦克风录音
     *
     * 面对面翻译(手机+耳机)模式的录音由客户控制，SDK 不处理。
     * 手机采集的音频在内部编码后，与设备录音走同一入口送入 AI 翻译会话。
     *
     * @param audioType 音频类型，默认 OPUS
     * @return true 表示已开始录音
     */
    fun startPhoneRecord(audioType: Int = Constants.AUDIO_TYPE_PCM): Boolean {
        if (!isWorking) {
            logMsg("Start phone recording failed. AI translation is not working.")
            return false
        }
        if (AudioRecorder.getInstance().isRecording()) {
            logMsg("Start phone recording failed. Recording is in progress.")
            return false
        }
        AudioRecorder.getInstance().startRecording(
            MyApplication.application,
            audioType,
            when (audioType) {
                Constants.AUDIO_TYPE_PCM -> PHONE_RECORD_PCM_BLOCK_SIZE
                Constants.AUDIO_TYPE_JLA_V2 -> PHONE_RECORD_BLOCK_SIZE_JLA_V2
                else -> PHONE_RECORD_BLOCK_SIZE
            },
            0L,
            object : OnRecordStateCallback {
                override fun onStart() {
                    logMsg("Phone recording started.")
                }

                override fun onRecord(type: Int, data: ByteArray) {
                    writeAudio(AudioData(AudioData.SOURCE_PHONE_MIC, type, data))
                }

                override fun onStop() {
                    logMsg("Phone recording stopped.")
                }

                override fun onError(code: Int, message: String) {
                    logMsg("Phone recording error. code : $code, message : $message")
                }
            })
        return AudioRecorder.getInstance().isRecording()
    }

    /**
     * 停止手机麦克风录音
     */
    fun stopPhoneRecord() {
        if (!AudioRecorder.getInstance().isRecording()) return
        AudioRecorder.getInstance().stopRecording()
    }

    /**
     * 是否正在手机麦克风录音
     */
    fun isPhoneRecording(): Boolean = AudioRecorder.getInstance().isRecording()

    /**
     * 设置当前工作的录音方向
     *
     * 面对面翻译(手机+耳机)模式下手机录音与设备录音互斥，只有当前方向的翻译会话保持工作；
     * 传入非法值(-1)表示两个方向都停止。
     */
    fun setActiveRecordSource(source: Int) {
        customCallback?.setActiveDirection(source)
    }

    fun handleResult(code: Int) {
        if (code != 0) {
            customCallback?.closeFileOutputSteam(false)
        }
    }

    fun logMsg(content: String) {
        logListener?.onLog(content)
    }

    private fun initDecoder(mode: TranslationMode) {
        releaseDecoder()
//        JL_Log.d(tag, "initDecoder", "" + mode)
        val translationMode = mode.mode
        if (translationMode == TranslationMode.MODE_IDLE) return
        val audioType = mode.audioType
        val isSupportStereo = twsCfg?.isSupportCallTranslationWithStereo ?: false

        mainDecoder = when (audioType) {
            Constants.AUDIO_TYPE_OPUS -> OpusCodec(translationMode)
            Constants.AUDIO_TYPE_JLA_V2 -> JLAV2Codec(translationMode)
            else -> null
        }

        if (mode.mode == TranslationMode.MODE_CALL_TRANSLATION
            || (mode.mode == TranslationMode.MODE_CALL_RECORD && !isSupportStereo)
            || mode.mode == TranslationMode.MODE_F2F_TRANSLATION_LEFT_AND_RIGHT_EAR
        ) {
            secondDecoder = when (audioType) {
                Constants.AUDIO_TYPE_OPUS -> OpusCodec(translationMode)
                Constants.AUDIO_TYPE_JLA_V2 -> JLAV2Codec(translationMode)
                else -> null
            }
        }

        mainDecoder?.let {
            val callback = CustomStreamCallback(
                this@AITranslationImpl, it, testOption,
                twsCfg, Configuration(
                    translateSourceLanguage,
                    listOf(translateTargetLanguage),
                    listOf(HotWord("hello", 1))
                ), translationMode, ROLE_MAIN
            )
            //保留主回调：手机录音 PCM 直通、录音文件收尾都会用到
            this.customCallback = callback
            val option = if (audioType == Constants.AUDIO_TYPE_OPUS &&
                (translationMode == TranslationMode.MODE_CALL_TRANSLATION_WITH_STEREO
                        || (translationMode == TranslationMode.MODE_CALL_RECORD && isSupportStereo))
            ) {
                OpusOption().apply {
                    isHasHead = false
                    channel = 2
                    packetSize = 80
                }
            } else {
                null
            }
            logMsg("[Main decoder] Enable ${getAudioTypeString(audioType)} stream decoding")
            it.startDecodeStream(option, callback)
        }

        secondDecoder?.let {
            logMsg("[Secondary decoder] Enable ${getAudioTypeString(audioType)} stream decoding")
            it.startDecodeStream(
                CustomStreamCallback(
                    this@AITranslationImpl, it, testOption,
                    twsCfg, Configuration(
                        translateTargetLanguage,
                        listOf(translateSourceLanguage),
                        listOf(HotWord("hello", 1))
                    ), translationMode, ROLE_SECONDARY
                )
            )
        }
    }

    private fun releaseDecoder() {
        JL_Log.d(tag, "releaseDecoder", "")
        customCallback = null
        mainDecoder?.release()
        mainDecoder = null
        secondDecoder?.release()
        secondDecoder = null
    }

    private fun tryToStartAppRecord(mode: TranslationMode) {
        if ((mode.mode == TranslationMode.MODE_RECORD || mode.mode == TranslationMode.MODE_RECORDING_TRANSLATION)
            && mode.recordingStrategy == TranslationMode.STRATEGY_CUSTOM_RECORDING
        ) {
            AudioRecorder.getInstance().startRecording(
                MyApplication.application,
                mode.audioType,
                if (mode.audioType == Constants.AUDIO_TYPE_JLA_V2) 210 else 200,
                0L,
                object : OnRecordStateCallback {
                    override fun onStart() {

                    }

                    override fun onRecord(type: Int, data: ByteArray) {
                        writeAudio(AudioData(AudioData.SOURCE_PHONE_MIC, type, data))
                    }

                    override fun onStop() {

                    }

                    override fun onError(code: Int, message: String) {
                        stopTranslating()
                    }
                })
        }
    }

    private fun tryToStopAppRecord() {
        AudioRecorder.getInstance().stopRecording()
    }

    /**
     * 面对面翻译(左耳右耳)模式，开启本地数据测试时，读取测试音频分片下发到左右耳
     *
     * 该模式不做云端翻译，直接把测试音频分片当成TTS数据下发给设备，用于验证左右耳的音频链路
     */
    @OptIn(DelicateCoroutinesApi::class)
    private fun tryToStartTestAudioPush(mode: TranslationMode) {
        if (!testOption.isTestTranslation) return
        if (mode.mode != TranslationMode.MODE_F2F_TRANSLATION_LEFT_AND_RIGHT_EAR) return
        stopTestAudioPush()
        //等设备上报录音数据后再下发。SDK在从机进入翻译模式前，
        //会把本该转发给从机的下行数据兜底发到主机，导致开头音频在主机重复、从机丢失
        pendingTestAudioMode = mode
        logMsg("Waiting for the devices to report the recording data before pushing the test audio.")
        recordWaitJob = GlobalScope.launch(Dispatchers.IO) {
            delay(RECORD_WAIT_TIMEOUT)
            synchronized(recordedAudioSources) {
                if (pendingTestAudioMode == null) return@launch
                pendingTestAudioMode = null
            }
            logMsg("Timeout waiting for the recording data. Push the test audio directly.")
            startTestAudioPush(mode)
        }
    }

    /**
     * 记录设备上报的录音数据
     *
     * 面对面翻译(左耳右耳)模式开启测试数据下发时，需要等两台设备都上报录音数据
     * (说明从机已进入翻译模式)后，才开始下发测试音频
     */
    private fun handleDeviceRecorded(source: Int) {
        val mode = pendingTestAudioMode ?: return
        synchronized(recordedAudioSources) {
            recordedAudioSources.add(source)
            if (!recordedAudioSources.containsAll(REQUIRED_RECORD_SOURCES)) return
            //等待超时任务已抢先启动下发
            if (pendingTestAudioMode == null) return
            pendingTestAudioMode = null
        }
        recordWaitJob?.cancel()
        recordWaitJob = null
        logMsg("Both devices have reported the recording data. Start pushing the test audio.")
        startTestAudioPush(mode)
    }

    @OptIn(DelicateCoroutinesApi::class)
    private fun startTestAudioPush(mode: TranslationMode) {
        testAudioJob?.cancel()
        testAudioJob = GlobalScope.launch(Dispatchers.IO) {
            pushTestAudioData(mode)
        }
    }

    private fun stopTestAudioPush() {
        pendingTestAudioMode = null
        synchronized(recordedAudioSources) { recordedAudioSources.clear() }
        recordWaitJob?.cancel()
        recordWaitJob = null
        testAudioJob?.cancel()
        testAudioJob = null
    }

    private fun pushTestAudioData(mode: TranslationMode) {
        val audioData = readTestAudioData() ?: return
        logMsg(
            "Start pushing the test audio to the left and right ear.\n" +
                    "file : $TEST_AUDIO_FILE, size : ${audioData.size}, blockSize : $TEST_AUDIO_BLOCK_SIZE"
        )
        var offset = 0
        var sequence = 0L
        while (isWorking && offset < audioData.size) {
            val end = (offset + TEST_AUDIO_BLOCK_SIZE).coerceAtMost(audioData.size)
            val block = audioData.copyOfRange(offset, end)
            offset = end
            //左耳固定是上行数据，右耳固定是下行数据，TTS数据下发给对侧耳朵
            pushTestTtsData(sequence++, mode, AudioData.SOURCE_E_SCO_UP_LINK, block)
            pushTestTtsData(sequence++, mode, AudioData.SOURCE_E_SCO_DOWN_LINK, block)
        }
        logMsg("The test audio push is complete. block count : $sequence")
    }

    private fun pushTestTtsData(
        sequence: Long,
        mode: TranslationMode,
        source: Int,
        data: ByteArray
    ) {
        val isUpLink = source == AudioData.SOURCE_E_SCO_UP_LINK
        val result = TranslationResult()
            .setId(sequence)
            .setSrcLanguage(if (isUpLink) Language.LANG_ZH else Language.LANG_EN)
            .setDestLanguage(if (isUpLink) Language.LANG_EN else Language.LANG_ZH)
            .setTranslationText("Test audio")
            .setTranslationTTSData(AudioData(source, mode.audioType, data))
        callback?.onTranslateResult(result)
    }

    private fun readTestAudioData(): ByteArray? {
        return try {
            MyApplication.application.assets.open(TEST_AUDIO_FILE).use { it.readBytes() }
        } catch (e: IOException) {
            logMsg("Failed to read the test audio. file : $TEST_AUDIO_FILE, error : $e")
            null
        }
    }

    /**
     * 翻译文本结果
     *
     * 用于界面展示识别文本、译文、音频来源与格式。
     */
    data class TranslationTextResult(
        /**
         * 结果ID，可作为会话内序号
         */
        val id: Long,
        /**
         * 识别文本
         */
        val sourceText: String,
        /**
         * 译文
         */
        val targetText: String,
        /**
         * 输入音频来源
         */
        val audioSource: Int,
        /**
         * 输入音频格式
         */
        val audioType: Int,
        /**
         * 回调时间
         */
        val time: Long
    )

    private class CustomStreamCallback(
        /**
         * AI云翻译实现
         */
        private val aiTranslationImpl: AITranslationImpl,
        /**
         * 解码器
         */
        private val decoder: AudioCodec,
        /**
         * 测试选项
         */
        private val testOption: TranslationTestOption?,
        /**
         * TWS耳机功能配置
         */
        private val twsCfg: TwsHeadsetConfiguration?,
        /**
         * 翻译配置
         */
        private val translateCfg: Configuration,
        /**
         * 翻译模式
         */
        private val translationMode: Int,
        /**
         * 角色
         */
        private val role: Int,
    ) : AudioCodec.OnAudioStreamCallback {

        private val tag = "CustomStreamCallback"

        companion object {
            /** 云端会话异常中断的最大重试次数 */
            private const val MAX_RETRY_COUNT = 3

            /** 重试基础退避延迟(ms) */
            private const val RETRY_BASE_DELAY_MS = 500L
        }

        /**
         * 主声道AI翻译
         */
        private var mainAITranslation: MachineTranslation? = null

        /**
         * 下行通道豆包翻译
         */
        private var secondAITranslation: MachineTranslation? = null

        /**
         * 失败重试次数（整个解码会话累计，防止无限重试）
         */
        private var retryCount: Int = 0

        @Volatile
        private var isStopping: Boolean = false

        /**
         * 重试调度
         */
        private val retryHandler = Handler(Looper.getMainLooper())

        /**
         * 主动结束方向会话的计数
         *
         * 面对面翻译(手机+耳机)模式下手机录音与设备录音互斥，切换录音源时会主动结束
         * 另一方向的翻译会话。此时的 onStop 只代表该方向结束，不能结束整个翻译模式。
         */
        private val directionStopCount = AtomicInteger(0)

        /**
         * 左声道PCM文件路径
         */
        private var leftPcmFilePath: String? = null

        /**
         * 左声道PCM文件流
         */
        private var leftPcmOutput: FileOutputStream? = null

        /**
         * 右声道PCM文件路径
         */
        private var rightPcmFilePath: String? = null

        /**
         * 右声道PCM文件流
         */
        private var rightPcmOutput: FileOutputStream? = null


        init {
            initAITranslation()
        }

        override fun onStart(type: Int) {
            aiTranslationImpl.logMsg("[${getRoleString(role)}] ${getAudioTypeString(type)} stream decoding begins.")
            initFileOutputStream()
            //面对面翻译(手机+耳机)模式由录音源决定方向，等 setActiveDirection 再启动会话
            if (translationMode != TranslationMode.MODE_FACE_TO_FACE_TRANSLATION) {
                startAITranslate()
            }
        }

        override fun onStop(type: Int, result: String?) {
            aiTranslationImpl.logMsg("[${getRoleString(role)}] ${getAudioTypeString(type)} stream decoding ends.")
            closeFileOutputSteam(true)
            releaseAITranslation()
        }

        override fun onError(type: Int, code: Int, message: String?) {
            aiTranslationImpl.logMsg(
                "[${getRoleString(role)}] ${getAudioTypeString(type)} stream decoding exception.\n" +
                        "code : ${CommonUtil.formatInt(code)}, message : $message"
            )
            //解码器释放属于退出模式的正常收尾，不能按失败处理，否则已录好的文件会被删掉：
            //OPUS 2.2.0 起流式释放走 onComplete，JLA_V2 1.1.0 起流式释放走 onStop("")；
            //这里保留 ERR_SDK_RELEASE 判断，兼容仍按 onError(128) 上报的旧版库。
            closeFileOutputSteam(code == JlAudioErrorCode.ERR_SDK_RELEASE)
            releaseAITranslation()
            if (aiTranslationImpl.isWorking()) {
                aiTranslationImpl.stopTranslating()
            }
        }

        override fun onStream(srcType: Int, audioType: Int, data: ByteArray?) {
            if (!aiTranslationImpl.isWorking()) return
            JL_Log.d(
                tag, "onStream",
                "[${getRoleString(role)}] audio type : ${Constants.printAudioType(audioType)}, data size : ${data?.size ?: 0}"
            )
            //传输到云端服务器进行语音识别 和 文本翻译
            handleStreamData(
                audioType,
                data,
                decoder.lastAudioData?.source ?: AudioData.SOURCE_DEVICE_MIC
            )
        }

        /**
         * 处理手机麦克风采集的 PCM 数据
         *
         * 手机 PCM 不经过 OPUS 解码，直接与设备解码后的音频走同一套分发逻辑。
         */
        fun handlePcmAudio(audioData: AudioData) {
            if (!aiTranslationImpl.isWorking()) return
            handleStreamData(audioData.type, audioData.audioData, audioData.source)
        }

        private fun isLocalTest(): Boolean = testOption?.isTestTranslation ?: false

        private fun isEnableCallRecordOutputStereo(): Boolean =
            testOption?.isEnableCallRecordOutputStereo ?: false

        /**
         * 是否是本地测试音频下发模式
         *
         * 面对面翻译(左耳右耳)模式开启翻译数据测试时，由测试音频下发流程直接灌测试码流，
         * 此时不能再走本地回显分支，否则设备音频会和测试音频混在一起
         */
        private fun isTestAudioPushMode(): Boolean =
            translationMode == TranslationMode.MODE_F2F_TRANSLATION_LEFT_AND_RIGHT_EAR

        private fun initAITranslation() {
            if (isLocalTest() || translationMode == TranslationMode.MODE_RECORD
                || translationMode == TranslationMode.MODE_CALL_RECORD
            ) return
            mainAITranslation ?: MachineTranslation(
                decoder.audioType,
                twsCfg,
                translationMode,
                getRoleString(role)
            ).also { mainAITranslation = it }
            if (translationMode == TranslationMode.MODE_CALL_TRANSLATION_WITH_STEREO
                || translationMode == TranslationMode.MODE_FACE_TO_FACE_TRANSLATION
            ) {
                //面对面翻译(手机+耳机)模式复用同一个解码链路，但云端 AST 会话固定翻译语言，
                //需要额外建立一条反向会话，按录音源分发解码后的 PCM。
                val secondRole = if (translationMode == TranslationMode.MODE_FACE_TO_FACE_TRANSLATION) {
                    "${getRoleString(role)}-Reverse"
                } else {
                    getRoleString(role)
                }
                secondAITranslation ?: MachineTranslation(
                    decoder.audioType,
                    twsCfg,
                    translationMode,
                    secondRole
                ).also { secondAITranslation = it }
            }
        }

        private fun releaseAITranslation() {
            isStopping = true
            retryHandler.removeCallbacksAndMessages(null)
            mainAITranslation?.stop()
            mainAITranslation = null
            secondAITranslation?.stop()
            secondAITranslation = null
        }

        private fun startAITranslate() {
            isStopping = false
            retryHandler.removeCallbacksAndMessages(null)
            mainAITranslation?.let { startTranslation(it, false) }
            secondAITranslation?.let { startTranslation(it, true) }
        }

        /**
         * 创建指定会话的 AI 翻译回调
         *
         * 同一条解码链路上可能并发跑着正向/反向两条云端会话(通话翻译立体声、面对面翻译左右耳)，
         * 字幕里的输入来源必须绑定到产生该结果的会话上。
         * 若取全局的「最近一次输入音频来源」，两路 20ms 音频会逐帧互相覆盖，
         * 回调时拿到的往往是另一路的方向，字幕方向就会随机错乱。
         *
         * @param translation 该回调所属的翻译会话，用于读取它自己的输入音频来源
         */
        private fun createAiTranslationCallback(translation: MachineTranslation): AITranslationCallback =
            object : AITranslationCallback {
                override fun onStart() {
                    aiTranslationImpl.logMsg("Successfully connected to the AI server.")
                }

                override fun onTranslateResult(result: TranslationResult) {
                    retryCount = 0
                    aiTranslationImpl.logMsg("Output translation results. $result")
                    if (result.translationTTSData != null) {
                        //保存真正下发给设备的音频（流式分包按 角色+句子 聚合）
                        aiTranslationImpl.audioSaver.saveTtsAudioStream(
                            getRoleString(role).lowercase(),
                            result.id,
                            result.translationTTSData
                        )
                        aiTranslationImpl.callback?.onTranslateResult(result)
                    } else if (!result.translationText.isNullOrEmpty()) {
                        //最终文本结果只用于界面展示，音频下发由 TTS 流式分包完成
                        aiTranslationImpl.translationTextListener?.invoke(
                            TranslationTextResult(
                                result.id,
                                result.nlpText ?: "",
                                result.translationText,
                                translation.audioSource,
                                decoder.audioType,
                                System.currentTimeMillis()
                            )
                        )
                    }
                }

                override fun onTranslateError(id: Long, code: Int, message: String?) {
                    aiTranslationImpl.logMsg(
                        "Translation failed.  id : $id, code : ${
                            CommonUtil.formatInt(
                                code
                            )
                        }, $message"
                    )
                    aiTranslationImpl.callback?.onTranslateError(id, code, message)
                }

                override fun onStop(reason: Int, message: String?) {
                    aiTranslationImpl.logMsg(
                        "Disconnect from AI server. reason : ${
                            CommonUtil.formatInt(
                                reason
                            )
                        }, message : $message"
                    )
                    if (isStopping) return
                    //主动结束单个方向的会话：只清理该方向，不结束整个翻译模式
                    if (directionStopCount.get() > 0) {
                        directionStopCount.decrementAndGet()
                        return
                    }
                    // 解码器仍在工作且非正常结束 → 视为云端会话异常中断，有限重试
                    if (decoder.isWorking && isRetryableStop(reason)) {
                        // 没有网络时重试只会把同一个失败推迟几秒，直接上报并退出
                        if (!NetworkUtil.hasAvailableNetwork(MyApplication.application)) {
                            aiTranslationImpl.logMsg("No available network, skip retry.")
                            stopAiTranslation(ErrorCode.ERR_NONE, "")
                            aiTranslationImpl.stopTranslating()
                            return
                        }
                        if (retryCount < MAX_RETRY_COUNT) {
                            retryCount++
                            val delayMs = RETRY_BASE_DELAY_MS * retryCount
                            aiTranslationImpl.logMsg(
                                "Retry translate. count=$retryCount, delayMs=$delayMs"
                            )
                            retryHandler.postDelayed({
                                if (decoder.isWorking && !isStopping) {
                                    startAITranslate()
                                }
                            }, delayMs)
                            return
                        }
                        aiTranslationImpl.logMsg("Retry exhausted.")
                        stopAiTranslation(ErrorCode.ERR_NONE, "")
                    }
                    aiTranslationImpl.stopTranslating()
                }
            }

        /**
         * 启动指定方向的翻译会话
         */
        private fun startTranslation(translation: MachineTranslation, isReverse: Boolean) {
            if (translation.isWorking()) return
            val cfg = if (isReverse) {
                Configuration(
                    translateCfg.TargetLanguages.first(),
                    arrayListOf(translateCfg.SourceLanguage),
                    translateCfg.HotWordList
                )
            } else {
                translateCfg
            }
            translation.start(cfg, createAiTranslationCallback(translation))
        }

        /**
         * 切换当前工作的录音方向
         *
         * 手机录音与设备录音互斥：只保留当前方向的翻译会话，另一方向主动结束，
         * 避免空闲会话触发服务端超时(45000081)或 AudioSendSlow(45000014)。
         */
        fun setActiveDirection(source: Int) {
            if (translationMode != TranslationMode.MODE_FACE_TO_FACE_TRANSLATION) return
            val isPhoneActive = source == AudioData.SOURCE_PHONE_MIC
            val isDeviceActive = source == AudioData.SOURCE_DEVICE_MIC
            setDirectionActive(mainAITranslation, false, isPhoneActive)
            setDirectionActive(secondAITranslation, true, isDeviceActive)
        }

        private fun setDirectionActive(
            translation: MachineTranslation?,
            isReverse: Boolean,
            active: Boolean
        ) {
            if (null == translation) return
            if (active) {
                if (!translation.isWorking()) {
                    startTranslation(translation, isReverse)
                }
            } else if (translation.isWorking()) {
                //主动结束单个方向，onStop 回调里不会结束整个翻译模式
                directionStopCount.incrementAndGet()
                translation.stop()
            }
        }

        /**
         * 是否值得重试：参数/鉴权/正在处理这类错误重试多少次结果都一样，直接上报
         */
        private fun isRetryableStop(reason: Int): Boolean {
            if (reason == ErrorCode.ERR_NONE) return false
            return when (reason) {
                ErrorCode.SUB_ERR_PARAMETER,
                ErrorCode.SUB_ERR_UNSUPPORTED_FUNCTION,
                ErrorCode.SUB_ERR_OPERATION_IN_PROGRESS -> false

                else -> true
            }
        }

        private fun stopAiTranslation(code: Int, message: String) {            isStopping = true
            retryHandler.removeCallbacksAndMessages(null)
            mainAITranslation?.let {
                if (code != ErrorCode.ERR_NONE) {
                    it.callbackTranslationStop(code, message)
                }
                it.stop()
            }
            mainAITranslation = null
            secondAITranslation?.let {
                if (code != ErrorCode.ERR_NONE) {
                    it.callbackTranslationStop(code, message)
                }
                it.stop()
            }
            secondAITranslation = null
        }

        private fun handleStreamData(audioType: Int, data: ByteArray?, source: Int) {
            if (null == data || data.isEmpty()) return
            val isSupportStereo = twsCfg?.isSupportCallTranslationWithStereo ?: false
            val isSpiltAudio = !isEnableCallRecordOutputStereo() && isSupportStereo
                    && translationMode == TranslationMode.MODE_CALL_RECORD
            if (translationMode == TranslationMode.MODE_CALL_TRANSLATION_WITH_STEREO
                || isSpiltAudio
            ) {
                //立体声PCM
                val dataArray = PcmKit.splitStereoPcmData(data)
                dataArray[0].let { leftPcm -> //左声道
                    if (leftPcm.isNotEmpty()) {
                        writePcmData(leftPcmOutput, leftPcm)
                        mainAITranslation?.let {
                            if (it.isWorking()) {
                                it.writeAudio(AudioData.SOURCE_E_SCO_UP_LINK, leftPcm)
                            }
                        }
                    }
                }

                dataArray[1].let { rightPcm -> //右声道
                    if (rightPcm.isNotEmpty()) {
                        writePcmData(rightPcmOutput, rightPcm)
                        secondAITranslation?.let {
                            if (it.isWorking()) {
                                it.writeAudio(AudioData.SOURCE_E_SCO_DOWN_LINK, rightPcm)
                            }
                        }
                    }
                }
                return
            }
            val isSkipTestDataHandler =
                isEnableCallRecordOutputStereo() && translationMode != TranslationMode.MODE_CALL_RECORD
            if (isLocalTest() && isSkipTestDataHandler && !isTestAudioPushMode()) {
                val result = TranslationResult()
                    .setId(-1)
                    .setSrcLanguage(translateCfg.SourceLanguage)
                    .setNlpText("设备的测试数据")
                    .setDestLanguage(translateCfg.TargetLanguages.first())
                    .setTranslationText("Device test data")
                    .setTranslationTTSData(
                        AudioData(source, audioType, data)
                    )
                aiTranslationImpl.callback?.onTranslateResult(result)
                return
            }
            writePcmData(leftPcmOutput, data)
            //面对面翻译(手机+耳机)模式：手机录音走正向会话，设备录音走反向会话
            val target = if (translationMode == TranslationMode.MODE_FACE_TO_FACE_TRANSLATION
                && source == AudioData.SOURCE_DEVICE_MIC
            ) {
                secondAITranslation ?: mainAITranslation
            } else {
                mainAITranslation
            }
            target?.let {
                if (it.isWorking()) {
                    it.writeAudio(source, data)
                }
            }
        }

        private fun initFileOutputStream() {
            closeFileOutputSteam(false)
            //录音模式的音频由RecordFileHelper保存，且录音模式的数据不会送入AI解码器，
            //这里不写这份调试文件：它与录音文件同名，退出时按丢弃处理会把整段录音删掉
            if (translationMode != TranslationMode.MODE_CALL_TRANSLATION_WITH_STEREO &&
                translationMode != TranslationMode.MODE_CALL_RECORD
            ) return
            val context = MyApplication.application
            val timeContent = TIME_FORMAT.format(Calendar.getInstance().time)
            val isSupportStereo = twsCfg?.isSupportCallTranslationWithStereo ?: false
            val recordDirPath = FileUtil.createFilePath(context, HomeConstant.DIR_RECORD)
            val isOutputCallRecordStereo =
                isEnableCallRecordOutputStereo() && translationMode == TranslationMode.MODE_CALL_RECORD
            val prefix =
                if (isOutputCallRecordStereo) "rec"
                else if (role == ROLE_SECONDARY) "right" else "left"

            leftPcmFilePath = "${recordDirPath}/${prefix}_$timeContent" + ".pcm"
            leftPcmFilePath?.let {
                try {
                    leftPcmOutput = FileOutputStream(it)
                    aiTranslationImpl.logMsg("Start saving the audio file. path : $it")
                } catch (e: IOException) {
                    aiTranslationImpl.logMsg("Failed to open the audio file. path : $it, error : ${e.message}")
                }
            }
            val isSpiltAudio = !isEnableCallRecordOutputStereo() && isSupportStereo
                    && translationMode == TranslationMode.MODE_CALL_RECORD
            if (translationMode == TranslationMode.MODE_CALL_TRANSLATION_WITH_STEREO || isSpiltAudio
            ) {
                rightPcmFilePath = "${recordDirPath}/right_$timeContent" + ".pcm"
                rightPcmFilePath?.let {
                    try {
                        rightPcmOutput = FileOutputStream(it)
                        aiTranslationImpl.logMsg("Start saving the audio file. path : $it")
                    } catch (e: IOException) {
                        aiTranslationImpl.logMsg("Failed to open the audio file. path : $it, error : ${e.message}")
                    }
                }
            }
        }

        private fun writePcmData(outputStream: FileOutputStream?, data: ByteArray) {
            outputStream?.write(data)
        }

        @OptIn(DelicateCoroutinesApi::class)
        private fun closeFile(fos: FileOutputStream?, filePath: String?, isSaveFile: Boolean) {
            fos?.let {
                try {
                    it.close()
                } catch (_: IOException) {

                }
            }
            filePath?.let { path ->
                val pcmFile = File(path)
                if (!pcmFile.exists()) return
                //退出模式时把路径和保存/丢弃的结论打到测试日志里，方便直接定位文件
                aiTranslationImpl.logMsg("Close the audio file. isSaveFile : $isSaveFile, path : $path")
                if (!isSaveFile) {
                    pcmFile.delete()
                    aiTranslationImpl.logMsg("Discard the audio file. path : $path")
                    return
                }
                GlobalScope.launch(Dispatchers.IO) {
                    val channels =
                        if (isEnableCallRecordOutputStereo() && translationMode == TranslationMode.MODE_CALL_RECORD) 2 else 1
                    val wavFilePath = path.replace(".pcm", ".wav")
                    if (WavKit.pcmToWav(path, wavFilePath, channels = channels)) {
                        FileUtil.deleteFile(pcmFile)
                        launch(Dispatchers.Main) {
                            aiTranslationImpl.logMsg("Successfully saved the call recording file.\n Wav File Path : $wavFilePath")
                        }
                    } else {
                        launch(Dispatchers.Main) {
                            aiTranslationImpl.logMsg("Failed to convert the recording file.\n Pcm File Path : $path")
                        }
                    }
                }
            }
        }

        fun closeFileOutputSteam(isSaveFile: Boolean) {
            closeFile(leftPcmOutput, leftPcmFilePath, isSaveFile)
            leftPcmOutput = null
            leftPcmFilePath = null
            closeFile(rightPcmOutput, rightPcmFilePath, isSaveFile)
            rightPcmOutput = null
            rightPcmFilePath = null
        }
    }

}