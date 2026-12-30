package com.jieli.bt.sdk.ui.device.function

import android.bluetooth.BluetoothDevice
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.bean.configuration.DeviceConfiguration
import com.jieli.bluetooth.bean.configuration.TwsHeadsetConfiguration
import com.jieli.bluetooth.impl.rcsp.RCSPController
import com.jieli.bluetooth.interfaces.rcsp.callback.BTRcspEventCallback
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bt.sdk.data.ai.AiAuthMessage
import com.jieli.bt.sdk.feature.StreamingFeature
import com.jieli.bt.sdk.tool.configure.ConfigurationKit
import com.jieli.bt.sdk.ui.base.BluetoothViewModel

/**
 * @author zqjasonZhong
 * @since 2024/12/30
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 设备功能页面
 */
class DeviceFunctionViewModel(val device: BluetoothDevice) : BluetoothViewModel() {
    private val configurationKit = ConfigurationKit.getInstance()

    val initMLD = MutableLiveData<Boolean>()

    private val btRcspEventCallback = object : BTRcspEventCallback() {

        override fun onSwitchConnectedDevice(device: BluetoothDevice?) {
            init()
        }
    }

    init {
        initMLD.value = false
        rcspController.addBTRcspEventCallback(btRcspEventCallback)
        val connectedDevice = rcspController.usingDevice
        if (!BluetoothUtil.deviceEquals(connectedDevice, device)) {
            rcspController.switchUsingDevice(device)
        } else {
            init()
        }
    }

    fun isSupportReplaceTone(): Boolean {
        getDeviceConfiguration()?.let { configuration ->
            if (configuration is TwsHeadsetConfiguration) {
                return configuration.isSupportReplaceTone
            }
        }
        return false
    }

    fun isSupportTranslation(): Boolean {
        getDeviceConfiguration()?.let { configuration ->
            if (configuration is TwsHeadsetConfiguration) {
                return configuration.isSupportTranslation
            }
        }
        return false
    }

    fun isSupportFileTransfer(): Boolean {
        getDeviceInfo(device)?.let { deviceInfo ->
            return deviceInfo.isSupportPackageCrc16
        }
        return false
    }

    /**
     * 是否支持流媒体功能
     */
    fun isSupportStreamingTransfer(): Boolean {
        return StreamingFeature.isSupported(getDeviceConfiguration())
    }

    fun isUseTranslationDataTest(): Boolean = configurationKit.isUseTranslationDataTest()

    fun enableUseTranslationDataTest() {
        configurationKit.setUseTranslationDataTest(true)
    }

    fun getAiAuthMessage(): AiAuthMessage? = configurationKit.getAiAuthMessage()

    fun updateAiAuthMessage(authMessage: AiAuthMessage) {
        configurationKit.updateAiAuthMessage(authMessage)
    }

    private fun getDeviceConfiguration(): DeviceConfiguration? {
        return rcspController.statusManager.getDeviceConfigure(device)
    }

    private fun init() {
        rcspController.readDeviceConfiguration(
            device,
            object : OnRcspActionCallback<DeviceConfiguration> {
                override fun onSuccess(device: BluetoothDevice?, message: DeviceConfiguration?) {
                    initSuccess()
                }

                override fun onError(device: BluetoothDevice?, error: BaseError?) {
                    initSuccess()
                }
            })
    }

    private fun initSuccess() {
        initMLD.postValue(true)
        rcspController.controlAdvBroadcast(device, false, null)
    }

    @Suppress("UNCHECKED_CAST")
    class Factory(private val device: BluetoothDevice) : ViewModelProvider.Factory {

        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DeviceFunctionViewModel(device) as T
        }
    }
}