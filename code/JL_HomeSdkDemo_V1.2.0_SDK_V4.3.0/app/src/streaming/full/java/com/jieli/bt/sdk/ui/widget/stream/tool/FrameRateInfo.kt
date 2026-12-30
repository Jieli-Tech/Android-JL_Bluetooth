package com.jieli.bt.sdk.ui.widget.stream.tool

/**
 * FrameRateInfo
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 帧率统计信息
 */
class FrameRateInfo {

    /**
     * 当前帧率
     */
    var currentFps: Int = 0

    /**
     * 目标帧率
     */
    var targetFps: Int = 0

    /**
     * 接收到的帧数
     */
    var receivedFrames: Int = 0

    /**
     * 渲染的帧数
     */
    var renderedFrames: Int = 0

    /**
     * 丢帧数
     */
    var droppedFrames: Int = 0

    /**
     * 丢帧率
     */
    var dropRate: Int = 0

    /**
     * 丢帧率百分比
     */
    var dropRatePercent: Float = 0f

    /**
     * 缓冲队列大小
     */
    var bufferQueueSize: Int = 0

    override fun toString(): String {
        return String.format(
            "FPS: %d/%d, Received: %d, Rendered: %d, Dropped: %d (%.1f%%), Buffer: %d",
            currentFps, targetFps, receivedFrames, renderedFrames, droppedFrames,
            dropRatePercent, bufferQueueSize
        )
    }
}
