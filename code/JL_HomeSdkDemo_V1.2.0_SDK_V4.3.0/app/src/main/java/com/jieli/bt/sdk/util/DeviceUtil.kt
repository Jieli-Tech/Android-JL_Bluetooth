package com.jieli.bt.sdk.util

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.Context
import com.jieli.bluetooth.annotation.ConnectionState
import com.jieli.bluetooth.bean.history.HistoryBluetoothDevice
import com.jieli.bluetooth.constant.JLChipFlag
import com.jieli.bluetooth.constant.JL_DeviceType
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bt.sdk.R

/**
 * DeviceUtil
 * @author zqjasonZhong
 * @since 2024/7/25
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 设备工具类
 */
object DeviceUtil {

    /**
     * 获取设备名
     *
     * @param device BluetoothDevice 设备类型
     * @return String 设备名
     */
    @SuppressLint("MissingPermission")
    fun getDeviceName(device: BluetoothDevice?): String {
        if (null == device) return "Unknown"
        val name = device.name ?: ""
        if (name.isEmpty()) return device.address
        return name
    }

    /**
     * 通过芯片类型获取设备类型
     *
     * @param sdkType Int 芯片类型
     * @return Int 设备类型
     */
    fun getDeviceTypeByChip(sdkType: Int): Int {
        return when (sdkType) {
            JLChipFlag.JL_CHIP_FLAG_692X_AI_SOUNDBOX,
            JLChipFlag.JL_CHIP_FLAG_692X_ST_SOUNDBOX,
            JLChipFlag.JL_CHIP_FLAG_696X_SOUNDBOX,
            JLChipFlag.JL_CHIP_FLAG_MANIFEST_SOUNDBOX ->
                JL_DeviceType.JL_DEVICE_TYPE_SOUNDBOX

            JLChipFlag.JL_CHIP_FLAG_693X_TWS_HEADSET,
            JLChipFlag.JL_CHIP_FLAG_697X_TWS_HEADSET,
            JLChipFlag.JL_CHIP_FLAG_MANIFEST_EARPHONE ->
                JL_DeviceType.JL_DEVICE_TYPE_TWS_HEADSET_V1

            JLChipFlag.JL_CHIP_FLAG_695X_WATCH,
            JLChipFlag.JL_CHIP_FLAG_701X_WATCH ->
                JL_DeviceType.JL_DEVICE_TYPE_WATCH

            JLChipFlag.JL_CHIP_FLAG_695X_SOUND_CARD ->
                JL_DeviceType.JL_DEVICE_TYPE_SOUND_CARD

            JLChipFlag.JL_CHIP_FLAG_695X_CHARGINGBIN,
            JLChipFlag.JL_COLOR_SCREEN_CHARGING_CASE ->
                JL_DeviceType.JL_DEVICE_TYPE_CHARGING_BIN

            else ->
                -1
        }
    }

    /**
     * 获取设备标识
     *
     * @param deviceType Int 设备类型
     * @return Int 资源ID
     */
    fun getDeviceIconByAdv(deviceType: Int): Int {
        return when (deviceType) {
            JL_DeviceType.JL_DEVICE_TYPE_SOUNDBOX ->
                R.drawable.ic_speaker_gray

            JL_DeviceType.JL_DEVICE_TYPE_TWS_HEADSET_V1,
            JL_DeviceType.JL_DEVICE_TYPE_TWS_HEADSET_V2 ->
                R.drawable.ic_headset_gray

            JL_DeviceType.JL_DEVICE_TYPE_WATCH ->
                R.drawable.ic_watch_gray

            JL_DeviceType.JL_DEVICE_TYPE_SOUND_CARD ->
                R.drawable.ic_sound_card_gray

            JL_DeviceType.JL_DEVICE_TYPE_CHARGING_BIN ->
                R.drawable.ic_charging_case_gray

            else ->
                R.drawable.ic_ble_device_gray
        }
    }

    /**
     * 获取设备标识
     *
     * @param sdkType Int 芯片类型
     * @return Int 资源ID
     */
    fun getDeviceIconByChip(sdkType: Int): Int {
        return getDeviceIconByAdv(getDeviceTypeByChip(sdkType))
    }

    /**
     * 获取连接状态描述
     *
     * @param context Context 上下文
     * @param connection Int 连接状态
     * @return String 连接状态描述
     */
    fun connectionString(context: Context, @ConnectionState connection: Int): String {
        return when (connection) {
            StateCode.CONNECTION_CONNECTING -> context.getString(R.string.connection_connecting)
            StateCode.CONNECTION_OK -> context.getString(R.string.connection_connected)
            else -> context.getString(R.string.connection_disconnected)
        }
    }

    /**
     * 获取历史记录的设备名
     *
     * @param history HistoryBluetoothDevice 历史记录
     * @return String 设备名
     */
    fun getHistoryName(history: HistoryBluetoothDevice): String {
        var name: String? = history.name
        if (name.isNullOrEmpty()) {
            name = BluetoothUtil.getRemoteDevice(history.address)?.let { device ->
                getDeviceName(device)
            } ?: ""
        }
        return name
    }
}