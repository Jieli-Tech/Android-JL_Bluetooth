package com.jieli.bt.sdk.ui.device.history

import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.bean.history.HistoryBluetoothDevice
import com.jieli.bluetooth.impl.rcsp.RCSPController
import com.jieli.bluetooth.interfaces.IActionCallback
import com.jieli.bt.sdk.data.result.OpResult
import com.jieli.bt.sdk.data.result.StateResult

/**
 * @author zqjasonZhong
 * @since 2024/8/2
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 历史设备的逻辑实现
 */
class HistoryDeviceViewModel(val historyDevice: HistoryBluetoothDevice) : ViewModel() {

    companion object {
        const val OP_REMOVE_HISTORY = 0x20
    }

    private val btOp = RCSPController.getInstance().btOperation

    val deleteDeviceStateMLD = MutableLiveData<StateResult<HistoryBluetoothDevice>>()

    init {
        deleteDeviceStateMLD.postValue(StateResult(OP_REMOVE_HISTORY, StateResult.STATE_IDLE))
    }

    fun removeHistory() {
        if (deleteDeviceStateMLD.value?.state == StateResult.STATE_WORKING) {
            return
        }
        deleteDeviceStateMLD.postValue(
            StateResult(
                OP_REMOVE_HISTORY,
                StateResult.STATE_WORKING,
                OpResult.RES_SUCCESS
            )
        )
        btOp.removeHistoryDevice(historyDevice, object : IActionCallback<HistoryBluetoothDevice> {
            override fun onSuccess(record: HistoryBluetoothDevice?) {
//                ConfigurationKit.getInstance().removeDeviceDfuCfg(historyDevice.address)
                deleteDeviceStateMLD.postValue(
                    StateResult(
                        OP_REMOVE_HISTORY,
                        StateResult.STATE_FINISH,
                        OpResult.RES_SUCCESS,
                        "Success",
                        historyDevice
                    )
                )
            }

            override fun onError(error: BaseError?) {
                deleteDeviceStateMLD.postValue(
                    StateResult(
                        OP_REMOVE_HISTORY,
                        StateResult.STATE_FINISH,
                        error?.code ?: -1,
                        error?.message ?: ""
                    )
                )
            }
        })
    }

    @Suppress("UNCHECKED_CAST")
    class Factory(private val historyDevice: HistoryBluetoothDevice) : ViewModelProvider.Factory {

        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HistoryDeviceViewModel(historyDevice) as T
        }
    }
}