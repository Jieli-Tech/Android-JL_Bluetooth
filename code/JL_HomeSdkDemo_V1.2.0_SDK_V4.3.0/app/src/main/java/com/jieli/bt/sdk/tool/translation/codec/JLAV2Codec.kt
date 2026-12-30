package com.jieli.bt.sdk.tool.translation.codec

import com.jieli.bluetooth.bean.configuration.TwsHeadsetConfiguration
import com.jieli.bluetooth.bean.translation.AudioData
import com.jieli.bluetooth.bean.translation.TranslationMode
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.tool.configure.ConfigurationKit
import com.jieli.lib.audio.v2.JLAudioV2Codec
import com.jieli.lib.audio.v2.callback.OnStateCallback
import com.jieli.lib.audio.v2.callback.OnStreamStateCallback
import com.jieli.lib.audio.v2.constant.ErrorCode
import com.jieli.lib.audio.v2.model.CodecParam

/**
 * JLAV2Codec
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/3/18
 * note: JLA_V2音频编解码
 */
class JLAV2Codec(mode: Int) : AudioCodec(mode) {

    companion object {

        /**
         * 通话翻译的JLA_v2参数
         */
        private val codecParam = CodecParam().apply {
            sampleRate = 16000L
            bitRate = 16000L
            frameLenIdx = 11
        }


        fun encodeFile(inFilePath: String, outFilePath: String, callback: OnAudioStreamCallback?) {
            JL_Log.d(
                "JLAV2Codec",
                "encodeFile",
                "inFilePath : $inFilePath, \noutFilePath : $outFilePath"
            )
            try {
                JLAudioV2Codec().let { encoder ->
                    encoder.encodeFile(
                        inFilePath, outFilePath,
                        codecParam, object : OnStateCallback {
                            override fun onStart() {
                                callback?.onStart(Constants.AUDIO_TYPE_JLA_V2)
                            }

                            override fun onStop(p0: String?) {
                                callback?.onStop(Constants.AUDIO_TYPE_JLA_V2, p0)
                                encoder.release()
                            }

                            override fun onError(p0: Int, p1: String?) {
                                callback?.onError(Constants.AUDIO_TYPE_JLA_V2, p0, p1)
                                encoder.release()
                            }
                        })
                }
            } catch (e: RuntimeException) {
                callback?.onError(
                    Constants.AUDIO_TYPE_JLA_V2,
                    ErrorCode.ERR_NOT_INIT,
                    "Failed to init JLAudioV2 Encoder. ${e.message}"
                )
            }
        }
    }

    /**
     * JLA_V2解码器
     */
    private var decoder: JLAudioV2Codec? = null

    /**
     * JLA_V2流式编码器（与解码器实例分离，互不影响）
     */
    private var encoder: JLAudioV2Codec? = null


    override val audioType: Int
        get() = Constants.AUDIO_TYPE_JLA_V2

    override val isWorking: Boolean
        get() = decoder?.isDecoding ?: false

    /**
     * JLA_V2 每帧 PCM 大小
     *
     * FRAME_LEN_ARRAY 记录的是单帧采样点数，16bit 单声道 → 采样点数 × 2 字节。
     */
    override val pcmFrameBytes: Int
        get() = CodecParam.FRAME_LEN_ARRAY[codecParam.frameLenIdx] * 2

    override fun startDecodeStream(callback: OnAudioStreamCallback?) {
        startDecodeStream(codecParam, callback)
    }

    override fun startDecodeStream(
        option: Any?,
        callback: OnAudioStreamCallback?
    ) {
        val decodeOption = option as? CodecParam ?: codecParam
        try {
            decoder ?: JLAudioV2Codec().also { decoder = it }
        } catch (e: RuntimeException) {
            callback?.onError(
                Constants.AUDIO_TYPE_JLA_V2,
                ErrorCode.ERR_NOT_INIT,
                "Failed to init JLAudioV2 Decoder. ${e.message}"
            )
            return
        }
        this.callback = callback
        isLocalTest = ConfigurationKit.getInstance().isUseTranslationDataTest()
        resetDataTest()
        decoder?.startDecodeStream(decodeOption, object : OnStreamStateCallback {
            override fun onStreamData(data: ByteArray?) {
                data?.let {
                    this@JLAV2Codec.callback?.onStream(
                        audioType,
                        Constants.AUDIO_TYPE_PCM, it
                    )
                }
            }

            override fun onStart() {
                this@JLAV2Codec.callback?.onStart(audioType)
            }

            override fun onStop(p0: String?) {
                this@JLAV2Codec.callback?.let {
                    this@JLAV2Codec.callback = null
                    it.onStop(audioType, p0)
                }
            }

            override fun onError(p0: Int, p1: String?) {
                this@JLAV2Codec.callback?.let {
                    this@JLAV2Codec.callback = null
                    it.onError(audioType, p0, p1)
                }
            }
        })
    }

    override fun writeAudioData(audioData: AudioData?): Boolean {
        if (null == audioData || !isWorking || audioData.type != audioType) return false
        lastAudioData = audioData
        if (isLocalTest) { //开启翻译数据测试
            //缓存JLA_V2数据测试，就不需要解码JLA_V2数据了
            postAudioData(audioData)
        } else {
            decoder?.writeDecodeData(audioData.audioData)
        }
        return true
    }

    override fun stopDecodeStream(): Boolean {
        if (!isWorking) return false
        decoder?.stopDecodeStream()
        return true
    }

    override fun startEncodeStream(callback: AudioCodec.OnEncodeStreamCallback?) {
        startEncodeStream(codecParam, callback)
    }

    override fun startEncodeStream(
        option: Any?,
        callback: AudioCodec.OnEncodeStreamCallback?
    ) {
        val encodeOption = option as? CodecParam ?: codecParam
        try {
            encoder ?: JLAudioV2Codec().also { encoder = it }
        } catch (e: RuntimeException) {
            callback?.onError(
                ConstantAudioType.JLA_V2,
                ErrorCode.ERR_NOT_INIT,
                "Failed to init JLAudioV2 Encoder. ${e.message}"
            )
            return
        }
        encoder?.startEncodeStream(encodeOption, object : OnStreamStateCallback {
            override fun onStreamData(data: ByteArray?) {
                data?.let { callback?.onEncodeStream(ConstantAudioType.JLA_V2, it) }
            }

            override fun onStart() {
                callback?.onStart(ConstantAudioType.JLA_V2)
            }

            override fun onStop(p0: String?) {
                callback?.onStop(ConstantAudioType.JLA_V2, p0 ?: "")
            }

            override fun onError(p0: Int, p1: String?) {
                //JLA_V2 1.1.0 起流式释放改走 onStop("")，保留 ERR_SDK_RELEASE 分支兼容旧版库
                if (p0 == ErrorCode.ERR_SDK_RELEASE) {
                    callback?.onStop(ConstantAudioType.JLA_V2, "")
                    return
                }
                callback?.onError(ConstantAudioType.JLA_V2, p0, p1 ?: "")
            }
        })
    }

    override fun writePcmData(data: ByteArray): Boolean {
        val enc = encoder ?: return false
        if (data.isEmpty() || !enc.isEncoding) return false
        enc.writeEncodeData(data)
        return true
    }

    override fun stopEncodeStream(): Boolean {
        val enc = encoder ?: return false
        if (!enc.isEncoding) return false
        return enc.stopEncodeStream()
    }

    override fun release() {
        lastAudioData = null
        resetDataTest()
        if (isWorking) {
            stopDecodeStream()
        } else {
            callback = null
        }
        decoder?.release()
        decoder = null
        try {
            encoder?.release()
        } catch (_: Exception) {
        }
        encoder = null
    }

    private object ConstantAudioType {
        const val JLA_V2 = Constants.AUDIO_TYPE_JLA_V2
    }
}
