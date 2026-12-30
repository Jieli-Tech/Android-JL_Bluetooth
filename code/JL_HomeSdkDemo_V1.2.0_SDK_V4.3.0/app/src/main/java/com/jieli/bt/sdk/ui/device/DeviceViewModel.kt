package com.jieli.bt.sdk.ui.device

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import androidx.lifecycle.MutableLiveData
import com.jieli.bluetooth.bean.BleScanMessage
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.bean.history.HistoryBluetoothDevice
import com.jieli.bluetooth.constant.BluetoothConstant
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.constant.JL_DeviceType
import com.jieli.bluetooth.constant.JLChipFlag
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.interfaces.OnReconnectHistoryRecordListener
import com.jieli.bluetooth.interfaces.bluetooth.BluetoothCallbackImpl
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bt.sdk.data.device.DeviceConnection
import com.jieli.bt.sdk.data.device.HistoryDevice
import com.jieli.bt.sdk.data.device.ScanDevice
import com.jieli.bt.sdk.tool.device.BlacklistManager
import com.jieli.bt.sdk.ui.base.BluetoothViewModel

/**
 * @author zqjasonZhong
 * @since 2024/7/25
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 设备管理的逻辑实现
 */
class DeviceViewModel : BluetoothViewModel() {
    val btStateMLD = MutableLiveData<Boolean>()
    val scanStateMLD = MutableLiveData<Boolean>()
    val foundDeviceMLD = MutableLiveData<ScanDevice>()
    val historyListMLD = MutableLiveData<MutableList<HistoryDevice>>()

    private val btCallback = object : BluetoothCallbackImpl() {
        override fun onAdapterStatus(bEnabled: Boolean, bHasBle: Boolean) {
            btStateMLD.postValue(bEnabled)
        }

        override fun onDiscoveryStatus(bBle: Boolean, bStart: Boolean) {
            scanStateMLD.postValue(bStart)
        }

        @SuppressLint("MissingPermission")
        override fun onDiscovery(device: BluetoothDevice?, bleScanMessage: BleScanMessage?) {
            if (null == device || null == bleScanMessage || btManager.isReconnecting) return
            if (device.name.isNullOrEmpty()) return //过滤没有名字的设备
            val scanDevice = ScanDevice(device, bleScanMessage).also {
                it.connection = getDeviceConnection(device)
            }
            if (isHistoryDevice(device) && !BlacklistManager.isBlacklistDevice(device)) {
                //未连接设备
                if (getUsingDevice() == null && !btOp.isConnecting
                    && scanDevice.connection == StateCode.CONNECTION_DISCONNECT
                ) {
                    connectScanDevice(scanDevice)
                }
                return
            }
            foundDeviceMLD.value = scanDevice
        }

        override fun onBondStatus(device: BluetoothDevice?, status: Int) {
            if (null == device || status == BluetoothDevice.BOND_BONDING) return
            getHistoryList()
        }
    }

    init {
        btManager.addEventListener(btCallback)
    }

    override fun onCleared() {
        btManager.removeEventListener(btCallback)
        stopScan()
        super.onCleared()
    }

    fun isScanning(): Boolean = btOp.isScanning || btManager.isReconnecting

    fun startScan(): Boolean {
        return btManager.scan(30 * 1000) == ErrorCode.ERR_NONE
    }

    fun stopScan() = btManager.stopScan()

    fun getHistoryList() {
        if (!BluetoothUtil.isBluetoothEnable()) return
        val histories = mutableListOf<HistoryDevice>()
        btManager.historyBluetoothDeviceList.forEach {
            histories.add(HistoryDevice(it).also { history ->
                history.connection = getDeviceConnection(history.device)
            })
        }
        historyListMLD.postValue(histories)
    }

    fun isConnecting(): Boolean = btOp.isConnecting

    /**
     * 连接成功后，SDK是否需要把通讯方式从BLE切换到SPP
     *
     * 参考SDK中JL_BluetoothManager#handleDeviceTargetInfo的切换条件。
     * 需要切换时，本次连接成功事件不能跳转设备功能页面，需等SPP连接成功后的回调再跳转。
     */
    fun needSwitchToSpp(device: BluetoothDevice): Boolean {
        val deviceInfo = getDeviceInfo(device) ?: return false
        val classicBtInfo = deviceInfo.classicBtInfo ?: return false
        val bleInfo = deviceInfo.bleInfo ?: return false
        //以下情况SDK不会走BLE切换SPP流程
        if (deviceInfo.isMandatoryUpgrade || bleInfo.isBleOnly
            || !BluetoothAdapter.checkBluetoothAddress(classicBtInfo.edrAddr)
            || deviceInfo.sdkType == JLChipFlag.JL_COLOR_SCREEN_CHARGING_CASE
        ) {
            return false
        }
        //应用未强制使用BLE时，SDK才会进入切换流程
        if (btOp.bluetoothOption.isMandatoryUseBLE) return false
        //设备支持SPP且当前为BLE连接时，SDK会主动断开BLE并切换到SPP
        val isUseSpp = classicBtInfo.edrProfile and 0x80 != 0
        return isBleConnected(device) && isUseSpp &&
                (!bleInfo.isSupportLeAudio || !bleInfo.isLeAudioConnected)
    }


    fun connectScanDevice(scanDevice: ScanDevice) {
        if (scanDevice.connection != StateCode.CONNECTION_DISCONNECT) return
        var connectWay = BluetoothConstant.PROTOCOL_TYPE_BLE
        var device: BluetoothDevice = scanDevice.device
        scanDevice.message.let { adv ->
            if (adv.deviceType != JL_DeviceType.JL_DEVICE_TYPE_WATCH) {
                if (adv.connectWay == BluetoothConstant.PROTOCOL_TYPE_SPP || adv.connectWay == BluetoothConstant.PROTOCOL_TYPE_GATT_OVER_BR_EDR) {
                    BluetoothUtil.getRemoteDevice(adv.edrAddr)?.let { edrDevice ->
                        connectWay = if (adv.connectWay == BluetoothConstant.PROTOCOL_TYPE_GATT_OVER_BR_EDR) {
                                BluetoothConstant.PROTOCOL_TYPE_GATT_OVER_BR_EDR
                            } else {
                                BluetoothConstant.PROTOCOL_TYPE_SPP
                            }
                        device = edrDevice
                    }
                }
            }
        }
        btManager.connect(device, connectWay)
    }

    fun disconnectDevice(mac: String) {
        val device = BluetoothUtil.getRemoteDevice(mac) ?: return
        BlacklistManager.addBlacklist(mac)
        btManager.disconnect(device)
    }

    fun reconnectHistory(historyRecord: HistoryBluetoothDevice) {
        BluetoothUtil.getRemoteDevice(historyRecord.address)?.let { device ->
            stopScan()
            deviceStateMLD.postValue(
                DeviceConnection(
                    device,
                    StateCode.CONNECTION_CONNECTING
                )
            )
            btOp.reconnectHistoryBluetoothDevice(
                historyRecord,
                40 * 1000L,
                object : OnReconnectHistoryRecordListener {
                    override fun onSuccess(record: HistoryBluetoothDevice?) {

                    }

                    override fun onFailed(history: HistoryBluetoothDevice?, error: BaseError?) {
                        deviceStateMLD.postValue(
                            DeviceConnection(device, StateCode.CONNECTION_DISCONNECT)
                        )
                    }
                })
        }
    }

    private fun isHistoryDevice(device: BluetoothDevice): Boolean {
        btManager.historyBluetoothDeviceList?.let { list ->
            for (history in list) {
                if (btManager.isMatchDevice(history.address, device.address)) {
                    return true
                }
            }
        }
        return false
    }
}