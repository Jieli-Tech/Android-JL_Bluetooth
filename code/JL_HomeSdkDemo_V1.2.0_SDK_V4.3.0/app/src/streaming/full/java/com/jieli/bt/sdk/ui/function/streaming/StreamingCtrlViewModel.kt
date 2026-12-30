package com.jieli.bt.sdk.ui.function.streaming

import android.bluetooth.BluetoothDevice
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.bean.command.streaming.StreamingCtrlCmd
import com.jieli.bluetooth.bean.command.streaming.data.FrameData
import com.jieli.bluetooth.bean.command.streaming.peripheral.CameraInfo
import com.jieli.bluetooth.bean.command.streaming.peripheral.MicInfo
import com.jieli.bluetooth.bean.command.streaming.transfer.CameraParam
import com.jieli.bluetooth.bean.command.streaming.transfer.MicParam
import com.jieli.bluetooth.bean.command.streaming.transfer.PeripheralParam
import com.jieli.bluetooth.bean.command.streaming.transfer.PeripheralResult
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.data.result.OpResult
import com.jieli.bt.sdk.data.streaming.CameraState
import com.jieli.bt.sdk.data.streaming.MicState
import com.jieli.bt.sdk.data.streaming.PeripheralState
import com.jieli.bt.sdk.data.streaming.StreamingConstant
import com.jieli.bt.sdk.ui.widget.stream.MediaStreamView

/**
 * StreamingCtrlViewModel
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 流媒体传输功能逻辑实现
 */
class StreamingCtrlViewModel(device: BluetoothDevice) : BaseStreamingViewModel(device) {

    private var mediaStreamView: MediaStreamView? = null

    fun setMediaStreamView(view: MediaStreamView?) {
        mediaStreamView = view
    }

    override fun release() {
        // 避免 ViewModel 销毁后仍持有已释放的控件引用
        mediaStreamView = null
        super.release()
    }

    fun startStreamingTransfer(state: PeripheralState) {
        val info = state.info
        val session = obtainSessionId()
        val param: PeripheralParam? = when (info.type) {
            Constants.DEVICE_TYPE_MIC -> {
                val micState = state as? MicState ?: return
                val micInfo = info as? MicInfo
                var audioType = micState.audioType
                if (audioType < 0) {
                    val types = micInfo?.audioTypes
                    audioType = when {
                        types == null || types.isEmpty() -> Constants.AUDIO_TYPE_PCM
                        types.contains(Constants.AUDIO_TYPE_PCM) -> Constants.AUDIO_TYPE_PCM
                        types.contains(Constants.AUDIO_TYPE_OPUS) -> Constants.AUDIO_TYPE_OPUS
                        else -> types[0]
                    }
                }
                var sampleRate = micState.sampleRate
                if (sampleRate <= 0) {
                    sampleRate = micInfo?.sampleRates?.firstOrNull() ?: 16000
                }
                MicParam(session, info.number, audioType, sampleRate)
            }

            Constants.DEVICE_TYPE_CAMERA -> {
                val cameraState = state as? CameraState ?: return
                val cameraInfo = info as? CameraInfo ?: return
                var codec = cameraState.codec
                if (codec <= 0) {
                    codec = cameraInfo.codecs?.firstOrNull() ?: Constants.VIDEO_TYPE_JPEG
                }
                var fps = cameraState.fps
                if (fps <= 0) {
                    fps = cameraInfo.maxFps
                }
                CameraParam(session, info.number, codec, fps, cameraInfo.width, cameraInfo.height)
            }

            else -> null
        }
        if (null == param) {
            opResultMLD.postValue(
                OpResult(
                    StreamingConstant.OP_START_STREAMING_TRANSFER,
                    ErrorCode.SUB_ERR_PARAMETER,
                    "Invalid peripheral parameter.",
                    null
                )
            )
            return
        }
        state.index = session
        JL_Log.i(tag, "startStreamingTransfer", "param : $param")
        streamingTransfer.startStreamingTransfer(
            listOf(param),
            object : OnRcspActionCallback<List<PeripheralResult>> {
                override fun onSuccess(
                    device: BluetoothDevice?,
                    message: List<PeripheralResult>?
                ) {
                    if (message.isNullOrEmpty()) {
                        opResultMLD.postValue(
                            OpResult(
                                StreamingConstant.OP_START_STREAMING_TRANSFER,
                                ErrorCode.SUB_ERR_OP_FAILED,
                                "No result for starting streaming.",
                                null
                            )
                        )
                        return
                    }
                    val result = message[0]
                    val code = StreamingCtrlCmd.code2Error(result.code)
                    opResultMLD.postValue(
                        OpResult(
                            StreamingConstant.OP_START_STREAMING_TRANSFER,
                            code,
                            ErrorCode.code2Msg(code),
                            if (code == ErrorCode.ERR_NONE) message else null
                        )
                    )
                }

                override fun onError(device: BluetoothDevice?, error: BaseError?) {
                    postError(StreamingConstant.OP_START_STREAMING_TRANSFER, error)
                }
            })
    }

    fun stopStreamingTransfer(state: PeripheralState) {
        val params = findPeripheralParams(state.info)
        if (params.isEmpty()) {
            opResultMLD.postValue(
                OpResult(
                    StreamingConstant.OP_STOP_STREAMING_TRANSFER,
                    ErrorCode.SUB_ERR_PARAMETER,
                    "Not in streaming mode.",
                    null
                )
            )
            return
        }
        streamingTransfer.stopStreamingTransfer(
            params,
            object : OnRcspActionCallback<Boolean> {
                override fun onSuccess(device: BluetoothDevice?, message: Boolean?) {
                    if (mediaStreamView?.isRecording() == true) {
                        mediaStreamView?.stopRecording()
                    }
                    opResultMLD.postValue(
                        OpResult(
                            StreamingConstant.OP_STOP_STREAMING_TRANSFER,
                            OpResult.RES_SUCCESS,
                            "",
                            message
                        )
                    )
                }

                override fun onError(device: BluetoothDevice?, error: BaseError?) {
                    postError(StreamingConstant.OP_STOP_STREAMING_TRANSFER, error)
                }
            })
    }

    override fun handleFrameReceived(frameData: FrameData) {
        mediaStreamView?.onFrameReceived(frameData)
    }

    override fun handleStopTransfer(
        reason: Int,
        isFinish: Boolean,
        results: List<PeripheralResult>?
    ) {
        if (mediaStreamView?.isRecording() == true) {
            mediaStreamView?.stopRecording()
        }
    }

    private fun postError(op: Int, error: BaseError?) {
        opResultMLD.postValue(
            OpResult(
                op,
                error?.subCode ?: OpResult.RES_FAILURE,
                error?.message ?: "",
                null
            )
        )
    }

    @Suppress("UNCHECKED_CAST")
    class Factory(private val device: BluetoothDevice) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return StreamingCtrlViewModel(device) as T
        }
    }
}
