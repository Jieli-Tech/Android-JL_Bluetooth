package com.jieli.bt.sdk.ui.base

import android.bluetooth.BluetoothDevice
import android.content.Context
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import com.jieli.bluetooth.annotation.ConnectionState
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.bean.device.DeviceInfo
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.impl.rcsp.RCSPController
import com.jieli.bluetooth.interfaces.bluetooth.IBluetoothOperation
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspCallback
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.CHexConver
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.MyApplication
import com.jieli.bt.sdk.data.device.DeviceConnection
import com.jieli.bt.sdk.data.result.OpResult
import com.jieli.bt.sdk.tool.device.BlacklistManager

/**
 * BaseViewModel
 * @author zqjasonZhong
 * @since 2024/5/14
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 蓝牙ViewModel基类
 */
open class BluetoothViewModel : ViewModel() {
    protected val tag: String = javaClass.simpleName

    /**
     * RCSP控制器对象
     */
    protected val rcspController = RCSPController.getInstance()
        ?: throw RuntimeException("RCSPController is null.")

    /**
     * 蓝牙管理对象
     */
    protected val btManager = rcspController.bluetoothManager
        ?: throw RuntimeException("JL_BluetoothManager is null.")

    /**
     * 蓝牙功能具体实现对象
     */
    protected val btOp: IBluetoothOperation = btManager.bluetoothOperation

    /**
     * 连接状态回调
     */
    val deviceStateMLD = MutableLiveData<DeviceConnection>()

    /**
     * 切换设备回调
     */
    val switchDeviceMLD = MutableLiveData<BluetoothDevice>()

    /**
     * 操作结果回调
     */
    val opResultMLD = MutableLiveData<OpResult<Any>>()

    private val connectionCallback = object : OnRcspCallback() {

        override fun onRcspInit(device: BluetoothDevice?, code: Int) {
            if (null == device) return
            if (code == 0) { //RCSP初始化成功
                BlacklistManager.removeBlacklist(device.address)
                deviceStateMLD.postValue(DeviceConnection(device, StateCode.CONNECTION_OK))
                return
            }
            BlacklistManager.addBlacklist(device.address)
            btManager.disconnect(device)
        }

        override fun onConnectStateChange(device: BluetoothDevice?, @ConnectionState status: Int) {
            if (null == device || status == StateCode.CONNECTION_OK) return
            JL_Log.i(
                tag, "onConnectStateChange",
                "device : ${BluetoothUtil.printBtDeviceInfo(getContext(), device)}," +
                        " state : ${BluetoothUtil.printConnectionState(status)}"
            )
            if(status == StateCode.CONNECTION_CONNECTING){
                BlacklistManager.removeBlacklist(device.address)
            }
            deviceStateMLD.postValue(DeviceConnection(device, status))
        }

        override fun onSwitchConnectedDevice(device: BluetoothDevice?) {
            device?.let { switchDeviceMLD.postValue(it) }
        }
    }


    init {
        btManager.registerOnRcspCallback(connectionCallback)
    }

    override fun onCleared() {
        super.onCleared()
        release()
    }

    fun isConnected(device: BluetoothDevice): Boolean = btManager.isConnectedBtDevice(device)

    fun isBleConnected(device: BluetoothDevice): Boolean = btOp.isConnectedBLEDevice(device)

    fun isSppConnected(device: BluetoothDevice): Boolean = btOp.isConnectedSppDevice(device)

    fun getUsingDevice(): BluetoothDevice? = btManager.connectedDevice

    fun getDeviceInfo(device: BluetoothDevice? = getUsingDevice()): DeviceInfo? =
        rcspController.getDeviceInfo(device)

    fun getMac(device: BluetoothDevice?): String {
        if (null == device) return ""
        var mac = getDeviceInfo(device)?.edrAddr ?: ""
        if (!CHexConver.checkBluetoothAddress(mac)) {
            mac = device.address
        }
        return mac
    }

    @ConnectionState
    fun getDeviceConnection(device: BluetoothDevice?): Int {
        if (null == device) return StateCode.CONNECTION_DISCONNECT
        if (isConnected(device)) return StateCode.CONNECTION_OK
        if (BluetoothUtil.deviceEquals(device, btOp.connectingDevice))
            return StateCode.CONNECTION_CONNECTING
        return StateCode.CONNECTION_DISCONNECT
    }

    fun disconnectDevice(device: BluetoothDevice?) {
        device?.let {
            BlacklistManager.addBlacklist(it.address)
            btManager.disconnect(it)
        }
    }

    protected open fun release() {
        btManager.unregisterOnRcspCallback(connectionCallback)
    }

    protected fun getContext(): Context = MyApplication.application

    protected inner class BooleanOpResult(private val op: Int) : OnRcspActionCallback<Boolean> {
        override fun onSuccess(device: BluetoothDevice?, message: Boolean?) {
            opResultMLD.postValue(OpResult(op, OpResult.RES_SUCCESS))
        }

        override fun onError(device: BluetoothDevice?, error: BaseError?) {
            opResultMLD.postValue(
                OpResult(
                    op, error?.subCode ?: OpResult.RES_FAILURE,
                    error?.message ?: ""
                )
            )
        }

    }
}