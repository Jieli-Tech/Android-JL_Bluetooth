package com.jieli.bt.sdk.demo.bt

import android.bluetooth.BluetoothDevice
import com.jieli.bluetooth.impl.rcsp.RCSPController
import com.jieli.bluetooth.interfaces.rcsp.callback.BTRcspEventCallback
import com.jieli.bluetooth.utils.BluetoothUtil

/**
 * BluetoothConnect
 * @author zqjasonZhong
 * @since 2025/4/2
 * @email zhongzhuocheng@zh-jieli.com
 * @desc
 */
class BluetoothConnect {

    fun switchDevice() {
        val rcspController = RCSPController.getInstance()
        val targetDevice = rcspController.connectedDeviceList[1] //假设第二个设备存在
        val callback = object : BTRcspEventCallback() {
            override fun onSwitchConnectedDevice(device: BluetoothDevice?) {
                //切换设备成功回调
                if(BluetoothUtil.deviceEquals(targetDevice, device)){ //切换设备成功
                    //获取对应的经典蓝牙设备对象
                    val classicDevice = rcspController.btOperation.getCacheEdrDevice(device) ?: return
                    //获取系统活跃经典蓝牙对象
                    val activityDevice = rcspController.btOperation.activityBluetoothDevice
                    if(!BluetoothUtil.deviceEquals(classicDevice, activityDevice)){
                        //系统当前活跃经典蓝牙设备不是使用中设备的经典蓝牙
                        //提供两种策略
                        //1. 提示用户到系统中进行切换
                        //2. 也可以代码设置， 但是有兼容性问题，不一定能设置成功，主要看系统是否支持
                        val ret = rcspController.btOperation.setActivityBluetoothDevice(classicDevice)
                        if(!ret){
                            //系统不支持，弹窗提示用户到系统切换
                        }
                    }
                    rcspController.removeBTRcspEventCallback(this)
                }
            }
        }
        //注册事件回调
        rcspController.addBTRcspEventCallback(callback)
        //执行切换设备
        rcspController.switchUsingDevice(targetDevice)

        //不需要使用时，注销事件回调
//        rcspController.removeBTRcspEventCallback(callback)
    }
}