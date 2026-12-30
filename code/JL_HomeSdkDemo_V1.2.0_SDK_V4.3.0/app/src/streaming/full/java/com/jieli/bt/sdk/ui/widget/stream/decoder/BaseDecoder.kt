package com.jieli.bt.sdk.ui.widget.stream.decoder

import android.graphics.Bitmap
import com.jieli.bluetooth.bean.command.streaming.data.FrameData
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.JL_Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * BaseDecoder
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 解码器基类
 */
abstract class BaseDecoder : IStreamingDecoder {

    protected val tag: String = javaClass.simpleName

    protected var listener: OnDecoderListener? = null

    protected val isDecoding = AtomicBoolean(false)

    protected var viewWidth: Int = 0
    protected var viewHeight: Int = 0

    abstract fun getCodec(): Int

    init {
        JL_Log.i(tag, "init", "codec : ${Constants.printVideoType(getCodec())}, clazz : $this")
    }

    override fun setViewSize(width: Int, height: Int) {
        viewWidth = width
        viewHeight = height
    }

    override fun isDecoding(): Boolean = isDecoding.get()

    override fun start(listener: OnDecoderListener) {
        this.listener = listener
    }

    override fun release() {
        stop()
        listener = null
        JL_Log.i(tag, "release", "codec : ${Constants.printVideoType(getCodec())}, clazz : $this")
    }

    protected fun onDecoderStart() {
        isDecoding.set(true)
        JL_Log.d(tag, "onDecoderStart", "codec : ${Constants.printVideoType(getCodec())}")
        listener?.onDecoderStart(getCodec())
    }

    protected fun onFrameDecoded(frameData: FrameData, bitmap: Bitmap): Boolean {
        if (!isDecoding.get()) return false
        return listener?.onFrameDecoded(frameData, bitmap) ?: false
    }

    protected fun onDecodeError(
        method: String, frameData: FrameData?, code: Int, message: String
    ) {
        if (!isDecoding.get()) return
        JL_Log.e(
            tag, "onDecodeError",
            "($method) ---> Decoding frame(${frameData?.seq ?: -1}) failed. " +
                    "code : ${Integer.toHexString(code)}, $message"
        )
        listener?.onDecodeError(frameData, code, message)
    }

    protected fun onDecoderStop(code: Int) {
        onDecoderStop(code, ErrorCode.code2Msg(code))
    }

    protected fun onDecoderStop(code: Int, message: String) {
        isDecoding.set(false)
        val log = "code : ${Integer.toHexString(code)}, $message"
        if (code == ErrorCode.ERR_NONE) {
            JL_Log.i(tag, "onDecoderStop", log)
        } else {
            JL_Log.w(tag, "onDecoderStop", log)
        }
        listener?.onDecoderStop(getCodec(), code, message)
        listener = null
    }
}
