@file:Suppress("UNUSED_PARAMETER")

package com.jieli.bt.sdk.feature

import android.bluetooth.BluetoothDevice
import android.content.Context
import com.jieli.bluetooth.bean.BluetoothOption
import com.jieli.bluetooth.bean.configuration.DeviceConfiguration

/**
 * StreamingFeature
 * @author zqjasonZhong
 * @since 2026/10/27
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 流媒体功能入口（空实现）
 *
 * 流媒体开关关闭（或 jl_bluetooth_rcsp 不含流媒体 API）时使用该实现，保证公共代码可编译且不暴露入口。
 * 完整实现在 app/src/streaming/full/java/com/jieli/bt/sdk/feature/StreamingFeature.kt，
 * 两份文件由 Gradle 属性 streaming.enabled 决定哪一份参与编译。
 */
object StreamingFeature {

    fun registerBluetoothOption(option: BluetoothOption) = Unit

    fun isSupported(configuration: DeviceConfiguration?): Boolean = false

    fun openCtrl(context: Context, device: BluetoothDevice) = Unit

    fun openPush(context: Context, device: BluetoothDevice) = Unit
}
