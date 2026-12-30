package com.jieli.bt.sdk.data.streaming

import com.jieli.bluetooth.bean.command.streaming.peripheral.PeripheralInfo
import com.jieli.bluetooth.constant.Constants

/**
 * MicState
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 麦克风状态
 */
class MicState(info: PeripheralInfo) : PeripheralState(info) {

    /**
     * 编码格式
     */
    var audioType: Int = -1

    /**
     * 采样率
     */
    var sampleRate: Int = 0

    override fun toString(): String {
        return "MicState(info=$info, state=$state, audioType=${Constants.printAudioType(audioType)}, sampleRate=$sampleRate)"
    }
}
