package com.jieli.bt.sdk.data.streaming

import com.jieli.bluetooth.bean.command.streaming.peripheral.PeripheralInfo

/**
 * PeripheralState
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 外设状态
 */
open class PeripheralState(val info: PeripheralInfo) {

    /**
     * 播放状态
     */
    var state: Int = StreamingConstant.STATE_TRANSMISSION_STOP

    /**
     * 传输会话ID
     */
    var index: Int = 0

    /**
     * 是否正在录像
     */
    var isRecording: Boolean = false

    override fun toString(): String {
        return "PeripheralState(info=$info, state=$state, index=$index, isRecording=$isRecording)"
    }
}
