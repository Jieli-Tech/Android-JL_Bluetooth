package com.jieli.bt.sdk.tool.translation.codec

import android.os.Handler
import android.os.Looper
import android.os.Parcelable
import androidx.core.os.bundleOf
import com.jieli.bluetooth.annotation.AudioType
import com.jieli.bluetooth.bean.configuration.TwsHeadsetConfiguration
import com.jieli.bluetooth.bean.translation.AudioData
import com.jieli.bluetooth.bean.translation.TranslationMode
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.tool.configure.ConfigurationKit
import java.io.ByteArrayOutputStream
import java.util.concurrent.LinkedBlockingQueue

/**
 * AudioCodec
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 音频编解码
 * @since 2025/6/24
 */
abstract class AudioCodec(
    @param:TranslationMode.Mode
    val translationMode: Int) {

    companion object {

        /**
         * 40Bytes Opus数据 --> 640Bytes PCM数据
         * PCM数据是 单声道， 16K, 16Bit ---> 16K * 2Bytes = 32KB/s
         * 32KB/s ---> 32Byte/ms ---> 640/32 = 20ms
         * 由此可知。每帧大概四20ms的音频，
         * 1秒就是50帧OPUS包， ---> 50 * 40 Bytes = 2000Bytes
         */
        const val LIMIT_DATA_SIZE = 2000 //大概1秒录音

        /**
         * 开始的数据限制
         */
        const val START_DATA_LIMIT = 400

        const val PACKET_SIZE = 200


        const val OP_TIMEOUT = 1000L

        const val KEY_AUDIO_DATA = "audio_data"


        /**
         * 写数据
         */
        const val MSG_WRITE_AUDIO = 0x1314

        /**
         * 写数据超时
         */
        const val MSG_WRITE_AUDIO_TIMEOUT = 0x1345
    }

    protected val tag = javaClass.simpleName

    /**
     * 上一包音频数据
     */
    var lastAudioData: AudioData? = null
        protected set

    /**
     * 音频流事件回调
     */
    protected var callback: OnAudioStreamCallback? = null

    /**
     * 缓存收到的音频数据
     */
    protected val dataCache: LinkedBlockingQueue<AudioData> = LinkedBlockingQueue()

    /**
     * 限制数据大小
     */
    protected var limitSize = START_DATA_LIMIT

    /**
     * 是否本地翻译测试
     */
    protected var isLocalTest: Boolean = ConfigurationKit.getInstance().isUseTranslationDataTest()

    /**
     * 添加音频数据超时任务
     */
    protected val uiHandler = Handler(Looper.getMainLooper()) { msg ->
        when (msg.what) {
            MSG_WRITE_AUDIO -> {
                val bundle = msg.data ?: return@Handler false
                val audioData =
                    bundle.getParcelable(KEY_AUDIO_DATA) as AudioData? ?: return@Handler false
                handleAudioData(audioData)
            }

            MSG_WRITE_AUDIO_TIMEOUT -> {
                limitSize = START_DATA_LIMIT
                JL_Log.d(tag, "MSG_WRITE_AUDIO_TIMEOUT", "--->")
            }
        }
        true
    }


    @AudioType
    abstract val audioType: Int

    abstract val isWorking: Boolean

    /**
     * 流式编码时每帧 PCM 的字节数
     *
     * 流式编码器按帧消费 PCM，整段一次性写入会导致只有首帧被编码。
     * 返回 0 表示不分帧，由实现方自行处理。
     */
    open val pcmFrameBytes: Int
        get() = 0

    abstract fun startDecodeStream(callback: OnAudioStreamCallback?)

    abstract fun startDecodeStream(option: Any?, callback: OnAudioStreamCallback?)

    abstract fun writeAudioData(audioData: AudioData?): Boolean

    abstract fun stopDecodeStream(): Boolean

    /**
     * 开启流式编码（PCM 分片 → 编码字节回调）
     */
    abstract fun startEncodeStream(callback: OnEncodeStreamCallback?)

    /**
     * 开启流式编码（带编码参数）
     */
    abstract fun startEncodeStream(option: Any?, callback: OnEncodeStreamCallback?)

    /**
     * 写入 PCM 分片进行编码
     */
    abstract fun writePcmData(data: ByteArray): Boolean

    /**
     * 结束流式编码（刷新最后帧并回调 [OnEncodeStreamCallback.onStop]）
     */
    abstract fun stopEncodeStream(): Boolean

    abstract fun release()

    protected fun resetDataTest() {
        dataCache.clear()
        limitSize = START_DATA_LIMIT
        uiHandler.removeMessages(MSG_WRITE_AUDIO_TIMEOUT)
        uiHandler.removeCallbacksAndMessages(null)
    }

    protected fun postAudioData(audioData: AudioData){
        val msg = uiHandler.obtainMessage(MSG_WRITE_AUDIO)
        msg.data = bundleOf(Pair<String, Parcelable>(KEY_AUDIO_DATA, audioData))
        uiHandler.sendMessage(msg)
    }

    protected open fun handleAudioData(audioData: AudioData){
        try {
            dataCache.put(audioData)
            uiHandler.removeMessages(MSG_WRITE_AUDIO_TIMEOUT)
            uiHandler.sendEmptyMessageDelayed(MSG_WRITE_AUDIO_TIMEOUT, OP_TIMEOUT)
            var dataLen = 0
            for (data in dataCache) {
                dataLen += data.audioData.size
            }
            if (dataLen >= limitSize) {
                val output = ByteArrayOutputStream()
                while (output.size() < limitSize) {
                    val data = dataCache.poll() ?: break
                    output.write(data.audioData)
                }
                val outputSize = output.size()
                if (outputSize > 0) {
                    callback?.onStream(audioType, audioData.type, output.toByteArray())
                }
                JL_Log.d(
                    tag,
                    "handleAudioData",
                    "output size : $outputSize, left size : ${dataLen - outputSize}"
                )
                if (limitSize < LIMIT_DATA_SIZE) {
                    limitSize += PACKET_SIZE
                    JL_Log.d(tag, "handleAudioData", "limitSize : $limitSize")
                }
            }
        } catch (e: InterruptedException) {
            e.printStackTrace()
        }
    }

    interface OnAudioStreamCallback {

        fun onStart(@AudioType type: Int)

        fun onStop(@AudioType type: Int, result: String?)

        fun onError(@AudioType type: Int, code: Int, message: String?)

        fun onStream(@AudioType srcType: Int, @AudioType audioType: Int, data: ByteArray?)
    }

    /**
     * 流式编码回调（TTS PCM → 设备码流）
     */
    interface OnEncodeStreamCallback {

        fun onStart(@AudioType type: Int)

        fun onEncodeStream(@AudioType type: Int, data: ByteArray)

        fun onStop(@AudioType type: Int, result: String)

        fun onError(@AudioType type: Int, code: Int, message: String)
    }
}
