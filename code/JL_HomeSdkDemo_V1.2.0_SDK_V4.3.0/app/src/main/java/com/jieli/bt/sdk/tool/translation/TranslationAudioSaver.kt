package com.jieli.bt.sdk.tool.translation

import com.jieli.bluetooth.bean.translation.AudioData
import com.jieli.bluetooth.bean.translation.TranslationMode
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.MyApplication
import com.jieli.bt.sdk.data.constant.HomeConstant
import com.jieli.bt.sdk.tool.configure.ConfigurationKit
import com.jieli.bt.sdk.util.FileUtil
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * TranslationAudioSaver
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译上下行原始音频保存器(调试用)
 * @since 2025/10/8
 *
 * 保存的是链路两端的**原始码流**，与 App 喂给解码器的数据完全一致，便于定位问题。
 * 文件落在 [HomeConstant.DIR_TRANSLATION_AUDIO] 目录，文件名以方向开头：
 *
 * - `up_{来源}_{声道}ch_{会话时间}.{后缀}` 设备/手机上行码流，每会话每来源一个文件
 * - `down_{来源}_{声道}ch_{会话时间}.{后缀}` 下行码流
 * - `mix_{来源}_{声道}ch_{会话时间}.{后缀}` 立体声模式，一路 2 声道码流，码流层面分不出上下行
 * - `down_tts_{角色}_{序号}_{时间戳}.{后缀}` 真正下发给设备的 TTS，每条一个文件
 *
 * 注意：原始码流不含容器头，声道数/包长无法从数据本身推导，
 * 所以声道数写进文件名，解码时按 `OpusOption(channel = 声道数, isHasHead = false)` 配置。
 *
 * 保存器按设备维度创建(与 TranslationViewModel 同生命周期)，多设备同时翻译时互不干扰。
 */
class TranslationAudioSaver {

    companion object {

        private const val TAG = "TranslationAudioSaver"

        /**
         * 时间戳格式
         *
         * 带毫秒，避免跨会话或同秒内重名导致文件被截断
         */
        private const val TIME_PATTERN = "yyyyMMdd_HHmmss_SSS"

        /**
         * 传输方向
         */
        private const val DIRECTION_UP = "up"
        private const val DIRECTION_DOWN = "down"
        private const val DIRECTION_MIX = "mix"

        /**
         * 下发 TTS 标识
         */
        private const val TTS_TAG = "tts"

        /**
         * 音频来源短名
         */
        private fun getSourceName(source: Int): String = when (source) {
            AudioData.SOURCE_FILE -> "file"
            AudioData.SOURCE_DEVICE_MIC -> "device_mic"
            AudioData.SOURCE_PHONE_MIC -> "phone_mic"
            AudioData.SOURCE_E_SCO_UP_LINK -> "e_sco_up_link"
            AudioData.SOURCE_E_SCO_DOWN_LINK -> "e_sco_down_link"
            AudioData.SOURCE_M_SBC -> "m_sbc"
            AudioData.SOURCE_E_SCO_MIX -> "e_sco_mix"
            else -> "unknown"
        }

        /**
         * 音频来源对应的传输方向
         *
         * eSCO 上行为设备发给手机，下行为手机发给设备
         */
        private fun getDirection(source: Int): String = when (source) {
            AudioData.SOURCE_E_SCO_DOWN_LINK, AudioData.SOURCE_M_SBC -> DIRECTION_DOWN
            AudioData.SOURCE_E_SCO_MIX -> DIRECTION_MIX
            else -> DIRECTION_UP
        }

        /**
         * 音频类型对应的文件后缀
         */
        private fun getFileSuffix(audioType: Int): String = when (audioType) {
            Constants.AUDIO_TYPE_OPUS -> "opus"
            Constants.AUDIO_TYPE_JLA_V2 -> "jla"
            Constants.AUDIO_TYPE_M_SBC -> "msbc"
            Constants.AUDIO_TYPE_SPEEX -> "speex"
            else -> "pcm"
        }
    }

    /**
     * 保存目录
     */
    private var saveDir: String? = null

    /**
     * 会话时间戳
     */
    private var sessionTime: String? = null

    /**
     * 声道数
     */
    private var channels: Int = 1

    /**
     * 各来源的音频文件流，键为文件名
     */
    private val outputStreamMap: HashMap<String, FileOutputStream> = HashMap()

    /**
     * 流式 TTS 文件流，键为 角色_句子ID
     */
    private val ttsStreamMap: HashMap<String, FileOutputStream> = HashMap()

    /**
     * 下发 TTS 的序号
     */
    private var ttsIndex: Int = 0

    /**
     * 当前保存的翻译模式
     */
    private var currentMode: Int = TranslationMode.MODE_IDLE

    /**
     * 时间格式化器
     *
     * SimpleDateFormat 非线程安全，这里持有独立实例且只在锁内使用，
     * 不能复用 AITranslationImpl.TIME_FORMAT
     */
    private val timeFormat: SimpleDateFormat = SimpleDateFormat(TIME_PATTERN, Locale.ENGLISH)

    /**
     * 是否正在保存
     */
    fun isSaving(): Boolean = saveDir != null

    /**
     * 开始保存
     *
     * 模式可以直接从非空闲切到另一个非空闲，所以先关掉上一个会话再开新的；
     * 同一模式可能被重复通知(设备通知 + App设置)，此时保持当前会话，避免把码流切成多个文件
     *
     * @return 保存目录，未开启保存时返回 null
     */
    @Synchronized
    fun startSession(mode: TranslationMode): String? {
        if (isSaving() && currentMode == mode.mode) return saveDir
        stopSession()
        if (!ConfigurationKit.getInstance().isSaveTranslationAudio()) return null
        val dir = FileUtil.createFilePath(MyApplication.application, HomeConstant.DIR_TRANSLATION_AUDIO)
        if (dir.isEmpty()) {
            JL_Log.w(TAG, "startSession", "Failed to create save dir.")
            return null
        }
        saveDir = dir
        sessionTime = timeFormat.format(Calendar.getInstance().time)
        channels = if (mode.channel > 0) mode.channel else 1
        currentMode = mode.mode
        ttsIndex = 0
        JL_Log.i(TAG, "startSession", "mode : $mode, channels : $channels, dir : ${FileUtil.formatFilePath(dir)}")
        return dir
    }

    /**
     * 保存上下行原始码流
     *
     * 无活跃会话时直接丢弃，绝不惰性重建会话，
     * 避免会话结束后延迟投递的回调复活出陈旧文件
     */
    @Synchronized
    fun saveAudio(audioData: AudioData?) {
        val dir = saveDir ?: return
        val data = audioData?.audioData ?: return
        if (data.isEmpty()) return
        val fileName = "${getDirection(audioData.source)}_${getSourceName(audioData.source)}" +
                "_${channels}ch_${sessionTime}.${getFileSuffix(audioData.type)}"
        val output = outputStreamMap[fileName] ?: openFileStream(dir, fileName) ?: return
        try {
            output.write(data)
        } catch (e: IOException) {
            JL_Log.w(TAG, "saveAudio", "Failed to write data. fileName : $fileName, error : $e")
        }
    }

    /**
     * 保存流式下发给设备的 TTS 音频
     *
     * TTS V3 是边合成边下发，同一句会产生多个小包；按 角色+句子ID 聚合到一个文件，
     * 避免每个分包生成一个文件。
     */
    @Synchronized
    fun saveTtsAudioStream(roleName: String, id: Long, audioData: AudioData?) {
        val dir = saveDir ?: return
        val data = audioData?.audioData ?: return
        if (data.isEmpty()) return
        val key = "${roleName}_${id}"
        val output = ttsStreamMap[key] ?: run {
            val timeContent = timeFormat.format(Calendar.getInstance().time)
            val fileName = "${DIRECTION_DOWN}_${TTS_TAG}_${roleName}_${id}_$timeContent" +
                    ".${getFileSuffix(audioData.type)}"
            openFileStream(dir, fileName)?.also {
                ttsStreamMap[key] = it
                JL_Log.i(TAG, "saveTtsAudioStream", "key : $key, file : $fileName")
            }
        } ?: return
        try {
            output.write(data)
        } catch (e: IOException) {
            JL_Log.w(TAG, "saveTtsAudioStream", "Failed to write data. key : $key, error : $e")
        }
    }

    /**
     * 保存下发给设备的 TTS 音频
     *
     * @param roleName 角色名，用于区分主/次解码器下发的数据
     */
    @Synchronized
    fun saveTtsAudio(roleName: String, audioData: AudioData?) {
        val dir = saveDir ?: return
        val data = audioData?.audioData ?: return
        if (data.isEmpty()) return
        val timeContent = timeFormat.format(Calendar.getInstance().time)
        val fileName = "${DIRECTION_DOWN}_${TTS_TAG}_${roleName}_${ttsIndex++}_$timeContent" +
                ".${getFileSuffix(audioData.type)}"
        val filePath = "$dir/$fileName"
        if (!FileUtil.bytesToFile(data, filePath)) {
            JL_Log.w(TAG, "saveTtsAudio", "Failed to save file. path : $filePath")
            return
        }
        JL_Log.i(TAG, "saveTtsAudio", "path : ${FileUtil.formatFilePath(filePath)}, size : ${data.size}")
    }

    /**
     * 结束保存
     */
    @Synchronized
    fun stopSession() {
        closeFileStreams()
        closeTtsStreams()
        saveDir = null
        sessionTime = null
        channels = 1
        currentMode = TranslationMode.MODE_IDLE
        ttsIndex = 0
    }

    /**
     * 打开音频文件流
     */
    private fun openFileStream(dir: String, fileName: String): FileOutputStream? {
        val filePath = "$dir/$fileName"
        return try {
            FileOutputStream(filePath).also {
                outputStreamMap[fileName] = it
                JL_Log.i(TAG, "openFileStream", "path : ${FileUtil.formatFilePath(filePath)}")
            }
        } catch (e: Exception) {
            JL_Log.w(TAG, "openFileStream", "Failed to open file. path : $filePath, error : $e")
            null
        }
    }

    /**
     * 关闭全部文件流
     */
    private fun closeFileStreams() {
        if (outputStreamMap.isEmpty()) return
        for ((fileName, output) in outputStreamMap) {
            try {
                output.close()
            } catch (e: IOException) {
                JL_Log.w(TAG, "closeFileStreams", "Failed to close stream. fileName : $fileName, error : $e")
            }
        }
        outputStreamMap.clear()
    }

    private fun closeTtsStreams() {
        if (ttsStreamMap.isEmpty()) return
        for ((key, output) in ttsStreamMap) {
            try {
                output.close()
            } catch (e: IOException) {
                JL_Log.w(TAG, "closeTtsStreams", "Failed to close stream. key : $key, error : $e")
            }
        }
        ttsStreamMap.clear()
    }
}
