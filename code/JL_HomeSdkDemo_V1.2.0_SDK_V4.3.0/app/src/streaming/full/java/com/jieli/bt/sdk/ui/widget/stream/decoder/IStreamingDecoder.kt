package com.jieli.bt.sdk.ui.widget.stream.decoder

import com.jieli.bluetooth.bean.command.streaming.data.FrameData

/**
 * IStreamingDecoder
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 流媒体解码器
 */
interface IStreamingDecoder {

    /**
     * 是否正在解码
     */
    fun isDecoding(): Boolean

    /**
     * 设置视图大小
     */
    fun setViewSize(width: Int, height: Int)

    /**
     * 开始解码
     */
    fun start(listener: OnDecoderListener)

    /**
     * 写入帧数据
     */
    fun writeFrame(frameData: FrameData): Boolean

    /**
     * 停止解码
     */
    fun stop(): Boolean

    /**
     * 释放资源
     */
    fun release()
}
