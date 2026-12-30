package com.jieli.bt.sdk.ui.widget.stream.audio

import com.jieli.bluetooth.bean.command.streaming.data.FrameData

/**
 * OnAudioStreamCallback
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 音频流事件回调
 */
interface OnAudioStreamCallback {

    /**
     * 回调开始播放音频流
     */
    fun onStart()

    /**
     * 接收到音频数据(子线程)
     */
    fun onReceivedAudioStreaming(frameData: FrameData)

    /**
     * 回调结束播放音频流
     */
    fun onStop(code: Int, message: String)
}
