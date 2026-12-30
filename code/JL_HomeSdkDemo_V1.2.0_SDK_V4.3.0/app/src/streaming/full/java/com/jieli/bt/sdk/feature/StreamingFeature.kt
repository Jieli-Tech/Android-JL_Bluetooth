package com.jieli.bt.sdk.feature

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGattCharacteristic
import android.content.Context
import androidx.core.os.bundleOf
import com.jieli.bluetooth.bean.BluetoothOption
import com.jieli.bluetooth.bean.ble.BleCharacteristic
import com.jieli.bluetooth.bean.configuration.BaseDeviceCfg
import com.jieli.bluetooth.bean.configuration.DeviceConfiguration
import com.jieli.bluetooth.bean.configuration.WatchConfiguration
import com.jieli.bluetooth.constant.BluetoothConstant
import com.jieli.bt.sdk.data.constant.HomeConstant
import com.jieli.bt.sdk.data.streaming.StreamingConstant
import com.jieli.bt.sdk.ui.common.CommonActivity
import com.jieli.bt.sdk.ui.function.streaming.PushStreamingFragment
import com.jieli.bt.sdk.ui.function.streaming.StreamingCtrlFragment

/**
 * StreamingFeature
 * @author zqjasonZhong
 * @since 2026/10/27
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 流媒体功能入口（完整实现）
 *
 * 只有 app/src/streaming/full 参与编译时才会使用该实现；关闭流媒体开关或 SDK 不含流媒体 API 时，
 * 使用 app/src/streaming/stub 下的空实现，保证公共代码可编译且不暴露入口。
 */
object StreamingFeature {

    /**
     * 注册流媒体数据使用的 BLE 特征值与独立 SPP 通道
     */
    fun registerBluetoothOption(option: BluetoothOption) {
        option.bleConnectParam.bleCharacteristics.addAll(
            arrayListOf(
                BleCharacteristic(
                    BluetoothConstant.UUID_SERVICE,
                    StreamingConstant.UUID_DATA_WRITE,
                    BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
                ),
                BleCharacteristic(
                    BluetoothConstant.UUID_SERVICE,
                    StreamingConstant.UUID_DATA_NOTIFICATION,
                    BluetoothGattCharacteristic.PROPERTY_NOTIFY
                )
            )
        )
        // BluetoothOption 本身没有 addSppUUID，委托给 SppConnectParam
        option.sppConnectParam.addSppUUID(StreamingConstant.UUID_SPP_STREAMING)
    }

    /**
     * 设备是否支持流媒体功能
     *
     * 手表走 WatchConfiguration.ExpandFunction，AI眼镜/普通设备走 BaseDeviceCfg.VideoFunction
     */
    fun isSupported(configuration: DeviceConfiguration?): Boolean {
        return when (configuration) {
            is WatchConfiguration ->
                configuration.expandFunction.isSupportStreamingTransmission

            is BaseDeviceCfg ->
                configuration.videoFunction?.isSupportStreamingTransfer == true

            else -> false
        }
    }

    fun openCtrl(context: Context, device: BluetoothDevice) {
        CommonActivity.startCommonActivity(
            context,
            StreamingCtrlFragment::class.java.canonicalName,
            bundleOf(Pair(HomeConstant.KEY_DEVICE, device))
        )
    }

    fun openPush(context: Context, device: BluetoothDevice) {
        CommonActivity.startCommonActivity(
            context,
            PushStreamingFragment::class.java.canonicalName,
            bundleOf(Pair(HomeConstant.KEY_DEVICE, device))
        )
    }
}
