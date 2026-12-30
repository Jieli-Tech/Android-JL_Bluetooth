package com.jieli.bt.sdk.data.device

import android.bluetooth.BluetoothDevice
import com.jieli.bluetooth.annotation.ConnectionState
import com.jieli.bluetooth.bean.BleScanMessage
import com.jieli.bluetooth.constant.StateCode

/**
 * ScanDevice
 * @author zqjasonZhong
 * @since 2024/7/25
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 搜索设备
 */
data class ScanDevice(val device: BluetoothDevice, val message: BleScanMessage) {

    /**
     * 连接状态
     */
    @ConnectionState
    var connection: Int = StateCode.CONNECTION_DISCONNECT

    /**
     * 连接中设备
     */
    var connectingDevice: BluetoothDevice? = null

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as ScanDevice

        return device == other.device
    }

    override fun hashCode(): Int {
        return device.hashCode() ?: 0
    }


}
