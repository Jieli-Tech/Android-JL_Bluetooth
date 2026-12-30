package com.jieli.bt.sdk.ui.widget.stream.decoder

import android.graphics.Bitmap
import com.jieli.bluetooth.bean.command.streaming.data.FrameData

/**
 * OnDecoderListener
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 解码器监听器
 */
interface OnDecoderListener {

    /**
     * 解码开始
     *
     * @param codec 编码格式
     */
    fun onDecoderStart(codec: Int)

    /**
     * 回调解码的图片
     *
     * @param frame  帧数据
     * @param bitmap 解码后的图片
     * @return 是否使用Bitmap数据（true时由调用方负责回收）
     */
    fun onFrameDecoded(frame: FrameData, bitmap: Bitmap): Boolean

    /**
     * 回调解码错误
     */
    fun onDecodeError(frame: FrameData?, code: Int, message: String)

    /**
     * 解码结束
     */
    fun onDecoderStop(codec: Int, code: Int, message: String)
}
