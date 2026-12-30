package com.jieli.bt.sdk.tool.translation.codec

import com.jieli.bluetooth.bean.configuration.TwsHeadsetConfiguration
import com.jieli.bluetooth.bean.translation.AudioData
import com.jieli.bluetooth.bean.translation.TranslationMode
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bt.sdk.tool.configure.ConfigurationKit

/**
 * PcmCodec
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/3/18
 * note: PCM编解码
 */
class PcmCodec(mode: Int) : AudioCodec(mode) {

    private var isRunning: Boolean = false

    /**
     * 流式编码回调（PCM 直接透传）
     */
    private var encodeCallback: OnEncodeStreamCallback? = null

    @Volatile
    private var isEncoding: Boolean = false

    override val audioType: Int
        get() = Constants.AUDIO_TYPE_PCM

    override val isWorking: Boolean
        get() = isRunning

    override fun startDecodeStream(callback: OnAudioStreamCallback?) {
        startDecodeStream(null, callback)
    }

    override fun startDecodeStream(
        option: Any?,
        callback: OnAudioStreamCallback?
    ) {
        if (isWorking) {
            val code = ErrorCode.SUB_ERR_OPERATION_IN_PROGRESS
            callback?.onError(audioType, code, ErrorCode.code2Msg(code))
            return
        }
        this.callback = callback
        isLocalTest = ConfigurationKit.getInstance().isUseTranslationDataTest()
        isRunning = true
        callback?.onStart(audioType)
    }

    override fun writeAudioData(audioData: AudioData?): Boolean {
        if (null == audioData || !isWorking || audioData.type != audioType) return false
        lastAudioData = audioData
        if (isLocalTest) { //开启翻译数据测试
            //缓存PCM数据测试，就不需要解码PCM数据了
            postAudioData(audioData)
        } else {
            callback?.onStream(audioType, Constants.AUDIO_TYPE_PCM, audioData.audioData)
        }
        return true
    }

    override fun stopDecodeStream(): Boolean {
        if (!isWorking) return false
        isRunning = false
        callback?.let {
            callback = null
            it.onStop(audioType, "Success")
        }
        return true
    }

    override fun startEncodeStream(callback: OnEncodeStreamCallback?) {
        startEncodeStream(null, callback)
    }

    override fun startEncodeStream(option: Any?, callback: OnEncodeStreamCallback?) {
        encodeCallback = callback
        isEncoding = true
        callback?.onStart(audioType)
    }

    override fun writePcmData(data: ByteArray): Boolean {
        if (!isEncoding || data.isEmpty()) return false
        encodeCallback?.onEncodeStream(audioType, data)
        return true
    }

    override fun stopEncodeStream(): Boolean {
        if (!isEncoding) return false
        isEncoding = false
        encodeCallback?.onStop(audioType, "Success")
        encodeCallback = null
        return true
    }

    override fun release() {
        stopEncodeStream()
        stopDecodeStream()
        lastAudioData = null
        callback = null
        resetDataTest()
    }
}