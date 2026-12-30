package com.jieli.bt.sdk.data.device

import android.bluetooth.BluetoothDevice
import com.jieli.bluetooth.annotation.ConnectionState
import com.jieli.bluetooth.bean.history.HistoryBluetoothDevice
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.utils.BluetoothUtil


/**
 * HistoryDevice
 * @author zqjasonZhong
 * @since 2024/7/25
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 历史设备
 */
data class HistoryDevice(val history: HistoryBluetoothDevice) {
    val device: BluetoothDevice? = BluetoothUtil.getRemoteDevice(history.address)
    @ConnectionState
    var connection: Int = StateCode.CONNECTION_DISCONNECT

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as HistoryDevice

        return device == other.device
    }

    override fun hashCode(): Int {
        return device?.hashCode() ?: 0
    }


}
