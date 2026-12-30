package com.jieli.bt.sdk.demo.bt.scan

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Build.VERSION_CODES
import android.os.Handler
import android.os.Looper
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.interfaces.IActionCallback
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.MyApplication
import com.jieli.bt.sdk.demo.bt.scan.listener.ScanEventCallback
import com.jieli.bt.sdk.demo.bt.scan.model.ADVInfo
import com.jieli.bt.sdk.demo.bt.scan.model.ScanOption
import com.jieli.bt.sdk.demo.bt.scan.model.ScanWrapper

/**
 * ScanBtDevice
 * @author zqjasonZhong
 * @since 2025/4/15
 * @email zhongzhuocheng@zh-jieli.com
 * @desc BLE扫描器
 */
object BLEScanner {

    private val TAG = BLEScanner::class.simpleName

    //错误码
    /**
     * 操作成功
     */
    private const val ERR_NONE = 0

    /**
     * 搜索设备环境无效
     */
    private const val ERR_SCAN_ENV = 0x101

    /**
     * 正在搜索设备
     */
    private const val ERR_SCANNING = 0x102

    /**
     * 搜索失败
     */
    private const val ERR_SCAN_FAIL = 0x103

    /**
     * 蓝牙已关闭
     */
    private const val ERR_BT_CLOSE = 0x104

    private const val MSG_SCAN_BLE_TIMEOUT = 0x1234

    private val context = MyApplication.application

    private val btAdapter: BluetoothAdapter
    private var leScanner: BluetoothLeScanner? = null

    private val advInfoList = mutableListOf<ADVInfo>()
    private var scanWrapper: ScanWrapper? = null
    private var btReceiver: BroadcastReceiver? = null

    private val uiHandler = Handler(Looper.getMainLooper()) {
        if (MSG_SCAN_BLE_TIMEOUT == it.what) {
            JL_Log.i(TAG, "MSG_SCAN_BLE_TIMEOUT", "Scan device timeout.")
            stopScan()
        }
        return@Handler true
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult?) {
            super.onScanResult(callbackType, result)
            result?.scanRecord?.let { record ->
                val device = result.device ?: return@let
                val isConnectable = if (Build.VERSION.SDK_INT >= VERSION_CODES.O) {
                    result.isConnectable
                } else {
                    false
                }
                filterDevice(ADVInfo(device.address, record.bytes, result.rssi, isConnectable))
            }
        }

        override fun onScanFailed(errorCode: Int) {
            super.onScanFailed(errorCode)
            JL_Log.i(TAG, "filterDevice", "onScanFailed : $errorCode")
            if (errorCode != SCAN_FAILED_ALREADY_STARTED) {
                //回调错误
                onError(errorCode, "onScanFailed --> $errorCode")
            }
        }
    }

    private val leScanCallback = BluetoothAdapter.LeScanCallback { device, rssi, scanRecord ->
        filterDevice(ADVInfo(device.address, scanRecord, rssi, true))
    }

    init {
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager?
        btAdapter = btManager?.adapter ?: BluetoothAdapter.getDefaultAdapter()
        if (Build.VERSION.SDK_INT >= VERSION_CODES.LOLLIPOP) {
            leScanner = btAdapter.bluetoothLeScanner
        }
    }

    /**
     * 是否正在搜索BLE设备
     *
     * @return Boolean 结果
     */
    fun isScanning(): Boolean {
        return scanWrapper != null
    }

    /**
     * 开始搜索
     *
     * @param option ScanOption 搜索配置
     * @param callback ScanEventCallback 搜索事件回调
     */
    fun startScan(option: ScanOption, callback: ScanEventCallback) {
        if (!checkScanEnv("startScan")) {
            callback.onError(ERR_SCAN_ENV, "Scan Env error.")
            return
        }
        val wrapper = scanWrapper
        if (wrapper != null) { //正在搜索中
            val takeTime = System.currentTimeMillis() - wrapper.startTime
            if (takeTime >= 1000) { //搜索时间大于1秒 才清除搜索结果
                leScanner?.flushPendingScanResults(scanCallback)
                wrapper.startTime = System.currentTimeMillis()
            }
            JL_Log.d(TAG, "startScan", "It is scanning.")
            callback.onError(ERR_SCANNING, "It is scanning.")
            return
        }
        scanWrapper = ScanWrapper(option, callback).apply {
            startTime = System.currentTimeMillis()
        }
        advInfoList.clear()
        registerBroadcast()
        uiHandler.removeMessages(MSG_SCAN_BLE_TIMEOUT)
        if (option.timeout > 0) {
            uiHandler.sendEmptyMessageDelayed(MSG_SCAN_BLE_TIMEOUT, option.timeout)
        }
        callback.onStart(option)
        JL_Log.d(TAG, "startScan", "Start Searching. $option")

        leScanner?.let { scanner ->
            val scanSettings = if (Build.VERSION.SDK_INT >= VERSION_CODES.M) {
                ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY) //可以放到搜索参数自定义
                    .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE) //可以放到搜索参数自定义
                    .build()
            } else {
                ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY) //可以放到搜索参数自定义
                    .build()
            }
            scanner.startScan(mutableListOf(), scanSettings, scanCallback)
            return
        }
        val ret = btAdapter.startLeScan(leScanCallback)
        if (!ret) {
            onError(ERR_SCAN_FAIL, "Failed to scan device.")
        }
    }

    /**
     * 停止搜索
     */
    fun stopScan(): Boolean {
        if (!checkScanEnv("stopScan")) return false
        val wrapper = scanWrapper
        if (wrapper == null) {
            JL_Log.d(TAG, "stopScan", "Not in search device state")
            return false
        }
        try {
            val scanner = leScanner
            if (scanner != null) {
                scanner.stopScan(scanCallback)
                JL_Log.d(TAG, "stopScan", "stopScan")
            } else {
                btAdapter.stopLeScan(leScanCallback)
                JL_Log.d(TAG, "stopScan", "stopLeScan")
            }
        } catch (e: Exception) {
            JL_Log.w(TAG, "stopScan", "Error : ${e.message}")
        }
        //回调状态
        val callback = wrapper.callback
        unregisterBroadcast()
        uiHandler.removeMessages(MSG_SCAN_BLE_TIMEOUT)
        scanWrapper = null
        callback.onStop(advInfoList)
        return true
    }

    private fun checkScanEnv(method: String): Boolean {
        if (!CommonUtil.checkHasScanPermission(context)) {
            JL_Log.w(TAG, method, "Missing Bluetooth Scan Permission.")
            return false
        }
        if (!btAdapter.isEnabled) {
            JL_Log.w(TAG, method, "Bluetooth is off.")
            return false
        }
        if (!CommonUtil.isHasLocationPermission(context)) {
            JL_Log.w(TAG, method, "Missing location permission.")
            return false
        }
        return true
    }

    private fun registerBroadcast() {
        val receiver = btReceiver
        if (receiver != null) return
        btReceiver = BluetoothReceiver(object : IActionCallback<Boolean> {
            override fun onSuccess(message: Boolean?) {
                if (message == false) { //蓝牙已关闭
                    onError(ERR_BT_CLOSE, "Bluetooth is close.")
                }
            }

            override fun onError(error: BaseError?) {

            }
        })
        context.registerReceiver(btReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
    }

    private fun unregisterBroadcast() {
        btReceiver?.let { receiver ->
            context.unregisterReceiver(receiver)
            btReceiver = null
        }
    }

    private fun filterDevice(advInfo: ADVInfo) {
        val wrapper = scanWrapper ?: return
        var target: ADVInfo? = null
        for (filter in wrapper.option.filters) {
            target = filter.parseAdvData(advInfo)
            if (null != target) break //找到目标设备
        }
        if (null == target) return //找不到目标设备
        val index = advInfoList.indexOf(target)
        if (index == -1) {
            advInfoList.add(target)
            val callback = wrapper.callback
            callback.onFound(target)
        } else {
            advInfoList.add(index, target)
        }
    }

    private fun onError(code: Int, message: String) {
        val wrapper = scanWrapper ?: return
        JL_Log.w(
            TAG, "onError", CommonUtil.formatString(
                "code : %d(0x%X), message : %s",
                code, code, message
            )
        )
        val callback = wrapper.callback
        advInfoList.clear()
        unregisterBroadcast()
        uiHandler.removeMessages(MSG_SCAN_BLE_TIMEOUT)
        scanWrapper = null
        callback.onError(code, message)
    }
}

private class BluetoothReceiver(val callback: IActionCallback<Boolean>) : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        intent?.action?.let { action ->
            if (action.isEmpty()) return
            if (BluetoothAdapter.ACTION_STATE_CHANGED == action) {
                val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)
                val prevState = intent.getIntExtra(BluetoothAdapter.EXTRA_PREVIOUS_STATE, -1)
                if (state == -1 || state == prevState) return
                if (state == BluetoothAdapter.STATE_OFF) {
                    callback.onSuccess(false)
                } else if (state == BluetoothAdapter.STATE_ON) {
                    callback.onSuccess(true)
                }
            }
        }
    }

}