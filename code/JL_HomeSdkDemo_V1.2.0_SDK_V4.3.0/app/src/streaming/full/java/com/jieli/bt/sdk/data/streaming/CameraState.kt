package com.jieli.bt.sdk.data.streaming

import com.jieli.bluetooth.bean.command.streaming.peripheral.PeripheralInfo
import com.jieli.bluetooth.constant.Constants

/**
 * CameraState
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 摄像头状态
 */
class CameraState(info: PeripheralInfo) : PeripheralState(info) {

    /**
     * 编码格式
     */
    var codec: Int = 0

    /**
     * 帧率
     */
    var fps: Int = 0

    override fun toString(): String {
        return "CameraState(info=$info, state=$state, codec=${Constants.printVideoType(codec)}, fps=$fps)"
    }
}
