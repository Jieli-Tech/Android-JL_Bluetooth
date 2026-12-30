package com.jieli.bt.sdk.ui.function.streaming

import android.bluetooth.BluetoothDevice
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.MutableLiveData
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.bean.command.streaming.StreamingCtrlCmd
import com.jieli.bluetooth.bean.command.streaming.data.FrameData
import com.jieli.bluetooth.bean.command.streaming.data.FrameError
import com.jieli.bluetooth.bean.command.streaming.peripheral.PeripheralInfo
import com.jieli.bluetooth.bean.command.streaming.transfer.PeripheralParam
import com.jieli.bluetooth.bean.command.streaming.transfer.PeripheralResult
import com.jieli.bluetooth.bean.configuration.DeviceConfiguration
import com.jieli.bluetooth.constant.BluetoothConstant
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.impl.rcsp.streaming.StreamingTransferImpl
import com.jieli.bluetooth.interfaces.bluetooth.BluetoothCallbackImpl
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback
import com.jieli.bluetooth.interfaces.rcsp.streaming.IStreamingDataProxy
import com.jieli.bluetooth.interfaces.rcsp.streaming.OnStreamingDataListener
import com.jieli.bluetooth.interfaces.rcsp.streaming.OnStreamingStateCallback
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bluetooth.utils.UuidUtil
import com.jieli.bt.sdk.data.result.OpResult
import com.jieli.bt.sdk.data.result.StateResult
import com.jieli.bt.sdk.data.streaming.StreamingConstant
import com.jieli.bt.sdk.ui.base.BluetoothViewModel
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * BaseStreamingViewModel
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 流媒体ViewModel基类
 */
abstract class BaseStreamingViewModel(protected val device: BluetoothDevice) : BluetoothViewModel() {

    companion object {
        private const val TAG = "BaseStreamingViewModel"
    }

    /**
     * 是否支持流媒体功能
     */
    val initMLD = MutableLiveData<Boolean>()

    /**
     * 外设信息
     */
    val peripheralInfoMLD = MutableLiveData<List<PeripheralInfo>>()

    /**
     * 流媒体传输状态
     */
    val streamingStateMLD = MutableLiveData<StateResult<Any>>()

    @Volatile
    private var dataListener: OnStreamingDataListener? = null

    /**
     * 流数据解析/帧处理线程，避免在主线程做协议解析和H264管道初始化
     */
    private val receiveExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "StreamingReceiveThread")
    }

    private var sessionId = 0

    private val isDestroyed = AtomicBoolean(false)

    private val dataProxy = object : IStreamingDataProxy {
        // 必须显式指向外部类的属性，否则 `device` 会被解析为当前匿名对象自身的
        // synthetic 属性（Java 接口 IStreamingDataProxy.getDevice()），导致自递归
        override fun getDevice(): BluetoothDevice = this@BaseStreamingViewModel.device

        override fun setOnStreamingDataListener(listener: OnStreamingDataListener?) {
            dataListener = listener
        }

        override fun writeStreamingData(
            device: BluetoothDevice?,
            data: ByteArray?,
            callback: OnRcspActionCallback<Boolean>?
        ) {
            if (null == device || null == data || data.isEmpty()) {
                callback?.onError(
                    device,
                    BaseError(ErrorCode.SUB_ERR_PARAMETER, "Invalid streaming data.")
                )
                return
            }
            // 流媒体SPP通道已连接时优先走SPP，否则回退BLE
            if (isStreamingSppConnected(device)) {
                if (btOp.writeDataToSppDevice(
                        device,
                        StreamingConstant.UUID_SPP_STREAMING,
                        data
                    )
                ) {
                    callback?.onSuccess(device, true)
                } else {
                    callback?.onError(
                        device,
                        BaseError(
                            ErrorCode.SUB_ERR_WRITE_DATA,
                            "Failed to write streaming data by SPP."
                        )
                    )
                }
                return
            }
            // writeDataByBleAsync内部已按BLE MTU分片
            btOp.writeDataByBleAsync(
                device,
                BluetoothConstant.UUID_SERVICE,
                StreamingConstant.UUID_DATA_WRITE,
                data
            ) { device1, _, _, result, _ ->
                if (result) {
                    callback?.onSuccess(device1, true)
                } else {
                    callback?.onError(
                        device1,
                        BaseError(ErrorCode.SUB_ERR_WRITE_DATA, "Failed to write streaming data.")
                    )
                }
            }
        }
    }

    /**
     * 流媒体传输实现
     */
    protected val streamingTransfer: StreamingTransferImpl =
        StreamingTransferImpl(rcspController.rcspOp, dataProxy)

    private val btCallback = object : BluetoothCallbackImpl() {
        override fun onBleDataNotification(
            device: BluetoothDevice?,
            serviceUuid: UUID?,
            characteristicsUuid: UUID?,
            data: ByteArray?
        ) {
            if (null == data || null == device) return
            if (!BluetoothUtil.deviceEquals(this@BaseStreamingViewModel.device, device)) return
            if (!UuidUtil.equalUUID(BluetoothConstant.UUID_SERVICE, serviceUuid) ||
                !UuidUtil.equalUUID(
                    StreamingConstant.UUID_DATA_NOTIFICATION,
                    characteristicsUuid
                )
            ) {
                return
            }
            // 流媒体SPP通道已连接时以SPP数据为准，避免两个通道的数据混杂解析
            if (isStreamingSppConnected(device)) return
            dispatchStreamingData(device, data)
        }

        override fun onSppChannelDataNotification(
            device: BluetoothDevice?,
            sppUUID: UUID?,
            data: ByteArray?
        ) {
            if (null == data || data.isEmpty() || null == device) return
            if (!BluetoothUtil.deviceEquals(this@BaseStreamingViewModel.device, device)) return
            if (!UuidUtil.equalUUID(StreamingConstant.UUID_SPP_STREAMING, sppUUID)) return
            dispatchStreamingData(device, data)
        }

        override fun onSppChannelStatus(device: BluetoothDevice?, uuid: UUID?, status: Int) {
            if (null == device || null == uuid) return
            if (!BluetoothUtil.deviceEquals(this@BaseStreamingViewModel.device, device)) return
            if (!UuidUtil.equalUUID(StreamingConstant.UUID_SPP_STREAMING, uuid)) return
            JL_Log.i(tag, "onSppChannelStatus", "streaming spp status : ${BluetoothUtil.printConnectionState(status)}")
            if (status == StateCode.CONNECTION_DISCONNECT && isTransferring()) {
                // 此时主连接状态回调不会触发，页面会一直停在推流中，必须在这里收口
                handleStreamingSppDisconnected()
            }
        }
    }

    private val streamingStateCallback = object : OnStreamingStateCallback {
        override fun onPeripheralInfoChange(peripheralInfos: List<PeripheralInfo>?) {
            peripheralInfoMLD.postValue(peripheralInfos ?: emptyList())
        }

        override fun onStartTransfer(reason: Int, params: List<PeripheralParam>?) {
            streamingStateMLD.postValue(
                StateResult(
                    StreamingConstant.OP_START_STREAMING_TRANSFER,
                    StreamingConstant.STATE_TRANSMISSION_START,
                    ErrorCode.ERR_NONE,
                    "",
                    params
                )
            )
            handleStartTransfer(reason, params)
        }

        override fun onReceiveFrame(frameData: FrameData?) {
            if (null == frameData) return
            // 帧数据直接交给播放控件，避免每帧都分发LiveData造成主线程压力
            handleFrameReceived(frameData)
        }

        override fun onFrameLost(reason: Int, frameError: FrameError?) {
            streamingStateMLD.postValue(
                StateResult(
                    StreamingConstant.OP_START_STREAMING_TRANSFER,
                    StreamingConstant.STATE_FRAME_LOST,
                    reason,
                    "",
                    frameError
                )
            )
            handleFrameLost(reason, frameError)
        }

        override fun onStopTransfer(
            reason: Int,
            isFinish: Boolean,
            results: List<PeripheralResult>?
        ) {
            val code = if (results.isNullOrEmpty()) {
                if (isFinish) ErrorCode.ERR_NONE else ErrorCode.ERR_UNKNOWN
            } else {
                StreamingCtrlCmd.code2Error(results[0].code)
            }
            streamingStateMLD.postValue(
                StateResult(
                    StreamingConstant.OP_START_STREAMING_TRANSFER,
                    StreamingConstant.STATE_TRANSMISSION_STOP,
                    code,
                    ErrorCode.code2Msg(code),
                    results
                )
            )
            handleStopTransfer(reason, isFinish, results)
        }
    }

    init {
        btOp.registerBluetoothCallback(btCallback)
        streamingTransfer.addOnStreamingStateCallback(streamingStateCallback)
        // 注意：不能先赋值为false，否则观察者会立即收到不支持的结果并退出页面
        // 先读取设备配置，避免配置缓存为空导致误判不支持
        rcspController.readDeviceConfiguration(
            device,
            object : OnRcspActionCallback<DeviceConfiguration> {
                override fun onSuccess(
                    device: BluetoothDevice?,
                    message: DeviceConfiguration?
                ) {
                    initMLD.postValue(isSupportStreamingTransfer())
                }

                override fun onError(device: BluetoothDevice?, error: BaseError?) {
                    initMLD.postValue(isSupportStreamingTransfer())
                }
            })
    }

    fun isSupportStreamingTransfer(): Boolean = streamingTransfer.isSupportStreamTransfer()

    fun isTransferring(): Boolean = streamingTransfer.isTransferring()

    fun findPeripheralInfo(index: Int): PeripheralInfo? =
        streamingTransfer.findPeripheralInfo(index)

    fun readPeripheralInfos() {
        streamingTransfer.readPeripheralInfos(object :
            OnRcspActionCallback<List<PeripheralInfo>> {
            override fun onSuccess(
                device: BluetoothDevice?,
                message: List<PeripheralInfo>?
            ) {
                opResultMLD.postValue(
                    OpResult(
                        StreamingConstant.OP_READ_PERIPHERAL_INFO,
                        OpResult.RES_SUCCESS,
                        "",
                        message
                    )
                )
            }

            override fun onError(device: BluetoothDevice?, error: BaseError?) {
                opResultMLD.postValue(
                    OpResult(
                        StreamingConstant.OP_READ_PERIPHERAL_INFO,
                        error?.subCode ?: OpResult.RES_FAILURE,
                        error?.message ?: "",
                        null
                    )
                )
            }
        })
    }

    /**
     * 根据当前正在传输的外设查找传输参数
     */
    protected fun findPeripheralParams(info: PeripheralInfo?): List<PeripheralParam> =
        streamingTransfer.getPeripheralParams(info)

    protected fun obtainSessionId(): Int {
        val index = sessionId + 1
        sessionId = index % 256
        return sessionId
    }

    /**
     * 流媒体SPP通道是否已连接
     */
    private fun isStreamingSppConnected(device: BluetoothDevice): Boolean =
        btOp.isConnectedSppDevice(device, StreamingConstant.UUID_SPP_STREAMING)

    /**
     * 将流媒体数据交给解析线程，避免在主线程做协议解析
     */
    private fun dispatchStreamingData(device: BluetoothDevice, data: ByteArray) {
        receiveExecutor.execute {
            if (!isDestroyed.get()) {
                dataListener?.onStreamingData(device, data)
            }
        }
    }

    protected open fun handleFrameReceived(frameData: FrameData) {}

    /**
     * 处理丢帧回调
     *
     * @param reason     丢帧原因，[OnStreamingStateCallback.REASON_REMOTE] 表示设备端上报
     * @param frameError 丢帧信息
     */
    protected open fun handleFrameLost(reason: Int, frameError: FrameError?) {}

    /**
     * 流媒体 SPP 通道断开
     *
     * 与主连接状态无关：设备只断 SPP/EDR 时 BLE 主连接仍在，需要子类主动终止传输流程。
     */
    protected open fun handleStreamingSppDisconnected() {}

    protected open fun handleStartTransfer(reason: Int, params: List<PeripheralParam>?) {}

    protected open fun handleStopTransfer(
        reason: Int,
        isFinish: Boolean,
        results: List<PeripheralResult>?
    ) {
    }

    override fun release() {
        val firstRelease = isDestroyed.compareAndSet(false, true)
        // 释放后不再把残留帧分发给 UI
        dataListener = null
        btOp.unregisterBluetoothCallback(btCallback)
        streamingTransfer.removeOnStreamingStateCallback(streamingStateCallback)
        receiveExecutor.shutdownNow()
        if (firstRelease) {
            if (streamingTransfer.isTransferring) {
                streamingTransfer.stopStreamingTransfer(
                    streamingTransfer.getPeripheralParams(null), null
                )
                Handler(Looper.getMainLooper()).postDelayed({
                    streamingTransfer.destroy()
                }, 1000)
            } else {
                streamingTransfer.destroy()
            }
        }
        super.release()
    }

    protected fun stopTransfer(params: List<PeripheralParam>?) {
        if (params.isNullOrEmpty()) return
        streamingTransfer.stopStreamingTransfer(params, object :
            OnRcspActionCallback<Boolean> {
            override fun onSuccess(device: BluetoothDevice?, message: Boolean?) {}

            override fun onError(device: BluetoothDevice?, error: BaseError?) {
                JL_Log.e(TAG, "stopTransfer", "Failed to stop streaming. ${error?.message}")
            }
        })
    }
}
