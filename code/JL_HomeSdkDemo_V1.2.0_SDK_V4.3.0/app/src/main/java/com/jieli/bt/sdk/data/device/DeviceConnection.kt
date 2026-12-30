package com.jieli.bt.sdk.data.device

import android.bluetooth.BluetoothDevice
import com.jieli.bluetooth.annotation.ConnectionState

/**
 * DeviceConnection
 * @author zqjasonZhong
 * @since 2024/5/15
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 设备连接状态
 */
data class DeviceConnection(val device: BluetoothDevice, @ConnectionState val state: Int) {

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as DeviceConnection

        return device == other.device
    }

    override fun hashCode(): Int {
        return device.hashCode()
    }
}
