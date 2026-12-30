package com.jieli.bt.sdk.tool.translation.codec

import com.jieli.bluetooth.bean.configuration.TwsHeadsetConfiguration
import com.jieli.bluetooth.bean.translation.AudioData
import com.jieli.bluetooth.bean.translation.TranslationMode
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.tool.configure.ConfigurationKit
import com.jieli.jl_audio_decode.callback.OnDecodeStreamCallback
import com.jieli.jl_audio_decode.callback.OnEncodeStreamCallback as JlEncodeStreamCallback
import com.jieli.jl_audio_decode.callback.OnStateCallback
import com.jieli.jl_audio_decode.constant.ErrorCode
import com.jieli.jl_audio_decode.exceptions.OpusException
import com.jieli.jl_audio_decode.opus.OpusManager
import com.jieli.jl_audio_decode.opus.model.OpusOption

/**
 * OpusCodec
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2025/12/10
 * note: OPUS音频编解码
 */
class OpusCodec(mode: Int) : AudioCodec(mode) {

    companion object {

        /**
         * 单帧 PCM 大小：16KHz、16bit、单声道、40ms
         *
         * 与 OpusOption 默认的 packetSize(40ms) 保持一致。
         */
        private const val PCM_FRAME_BYTES = 16000 * 2 * 40 / 1000

        fun encodeFile(inFilePath: String, outFilePath: String, callback: OnAudioStreamCallback?) {
            JL_Log.d(
                "OpusCodec",
                "encodeFile",
                "inFilePath : $inFilePath,\noutFilePath : $outFilePath"
            )
            try {
                OpusManager().let { encoder ->
                    encoder.encodeFile(inFilePath, outFilePath, object : OnStateCallback {
                        override fun onStart() {
                            callback?.onStart(Constants.AUDIO_TYPE_OPUS)
                        }

                        override fun onComplete(result: String?) {
                            callback?.onStop(Constants.AUDIO_TYPE_OPUS, result)
                            encoder.release()
                        }

                        override fun onError(code: Int, message: String?) {
                            callback?.onError(Constants.AUDIO_TYPE_OPUS, code, message)
                            encoder.release()
                        }
                    })
                }
            } catch (e: OpusException) {
                callback?.onError(
                    Constants.AUDIO_TYPE_OPUS,
                    ErrorCode.ERR_NONE_INIT,
                    "Failed to init Opus Encoder. ${e.message}"
                )
            }
        }
    }

    private var decoder: OpusManager? = null

    /**
     * OPUS 流式编码器（与解码器实例分离，互不影响）
     */
    private var encoder: OpusManager? = null

    override val audioType: Int
        get() = Constants.AUDIO_TYPE_OPUS

    override val isWorking: Boolean
        get() = decoder?.isDecodeStream ?: false

    override val pcmFrameBytes: Int
        get() = PCM_FRAME_BYTES


    override fun startDecodeStream(callback: OnAudioStreamCallback?) {
        startDecodeStream(OpusOption(), callback)
    }

    override fun startDecodeStream(
        option: Any?,
        callback: OnAudioStreamCallback?
    ) {
        val opusOption = option as? OpusOption ?: OpusOption()
        try {
            decoder ?: OpusManager().also { decoder = it }
        } catch (e: OpusException) {
            callback?.onError(
                audioType,
                ErrorCode.ERR_NONE_INIT,
                "Failed to init OPUS Decoder. ${e.message}"
            )
            return
        }
        this.callback = callback
        isLocalTest = ConfigurationKit.getInstance().isUseTranslationDataTest()
        resetDataTest()
        decoder?.startDecodeStream(opusOption, object : OnDecodeStreamCallback {
            override fun onStart() {
                this@OpusCodec.callback?.onStart(audioType)
            }

            override fun onComplete(p0: String?) {
                this@OpusCodec.callback?.let {
                    this@OpusCodec.callback = null
                    it.onStop(audioType, p0)
                }
            }

            override fun onError(p0: Int, p1: String?) {
                this@OpusCodec.callback?.let {
                    this@OpusCodec.callback = null
                    it.onError(audioType, p0, p1)
                }
            }

            override fun onDecodeStream(data: ByteArray?) {
                data?.let {
                    this@OpusCodec.callback?.onStream(audioType, Constants.AUDIO_TYPE_PCM, it)
                }
            }
        })
    }

    override fun writeAudioData(audioData: AudioData?): Boolean {
        if (null == audioData || !isWorking || audioData.type != audioType) return false
        lastAudioData = audioData
        if (isLocalTest && audioData.source != AudioData.SOURCE_E_SCO_MIX
            && translationMode != TranslationMode.MODE_RECORD
            && translationMode != TranslationMode.MODE_CALL_RECORD
        ) { //开启翻译数据测试
            //缓存OPUS数据测试，就不需要解码OPUS数据了
            postAudioData(audioData)
        } else {
            decoder?.writeAudioStream(audioData.audioData)
        }
        return true
    }

    override fun stopDecodeStream(): Boolean {
        if (!isWorking) return false
        decoder?.stopDecodeStream()
        return true
    }

    override fun startEncodeStream(callback: AudioCodec.OnEncodeStreamCallback?) {
        startEncodeStream(null, callback)
    }

    override fun startEncodeStream(
        option: Any?,
        callback: AudioCodec.OnEncodeStreamCallback?
    ) {
        if (null == encoder) {
            try {
                encoder = OpusManager()
            } catch (e: OpusException) {
                callback?.onError(
                    audioType,
                    ErrorCode.ERR_NONE_INIT,
                    "Failed to init OPUS Encoder. ${e.message}"
                )
                return
            }
        }
        val enc = encoder ?: return
        val wrapper = object : JlEncodeStreamCallback {
            override fun onStart() {
                callback?.onStart(audioType)
            }

            override fun onEncodeStream(data: ByteArray) {
                callback?.onEncodeStream(audioType, data)
            }

            override fun onComplete(result: String) {
                callback?.onStop(audioType, result)
            }

            override fun onError(code: Int, message: String) {
                callback?.onError(audioType, code, message)
            }
        }
        val opusOption = option as? OpusOption
        if (opusOption != null) {
            enc.startEncodeStream(opusOption, wrapper)
        } else {
            enc.startEncodeStream(wrapper)
        }
    }

    override fun writePcmData(data: ByteArray): Boolean {
        val enc = encoder ?: return false
        if (data.isEmpty() || !enc.isEncodeStream) return false
        enc.writeEncodeStream(data)
        return true
    }

    override fun stopEncodeStream(): Boolean {
        val enc = encoder ?: return false
        if (!enc.isEncodeStream) return false
        enc.stopEncodeStream()
        return true
    }

    override fun release() {
        lastAudioData = null
        resetDataTest()
        if (isWorking) {
            stopDecodeStream()
        }
        //解码库 2.2.0 起，OpusManager.release() 把流回调从 onError(ERR_SDK_RELEASE)
        //改为 onComplete("")；但 release 前 stopDecodeStream() 已把 native 流停掉，
        //release 的补发条件不成立，上层收不到"正常结束"，录音文件会被当成失败删掉。
        //这里在释放前主动按正常结束通知一次，收尾逻辑不再依赖解码库的回调语义。
        notifyDecodeStop()
        decoder?.release()
        decoder = null
        try {
            encoder?.release()
        } catch (_: Exception) {
        }
        encoder = null
    }

    /**
     * 主动通知上层解码流已正常结束
     *
     * 解码库已经回调过 onComplete/onError 时，匿名回调里已经把 [callback] 置空，
     * 这里不会重复通知，避免上层的收尾逻辑执行两次。
     */
    private fun notifyDecodeStop() {
        callback?.let {
            callback = null
            it.onStop(audioType, "Decoder released.")
        }
    }

}