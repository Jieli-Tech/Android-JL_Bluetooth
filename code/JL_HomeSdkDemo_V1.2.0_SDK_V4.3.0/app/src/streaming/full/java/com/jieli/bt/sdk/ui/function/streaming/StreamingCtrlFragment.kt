package com.jieli.bt.sdk.ui.function.streaming

import android.bluetooth.BluetoothDevice
import android.graphics.Bitmap
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import com.jieli.bluetooth.bean.command.streaming.StreamingCtrlCmd
import com.jieli.bluetooth.bean.command.streaming.data.FrameData
import com.jieli.bluetooth.bean.command.streaming.data.FrameError
import com.jieli.bluetooth.bean.command.streaming.peripheral.PeripheralInfo
import com.jieli.bluetooth.bean.command.streaming.transfer.CameraParam
import com.jieli.bluetooth.bean.command.streaming.transfer.PeripheralParam
import com.jieli.bluetooth.bean.command.streaming.transfer.PeripheralResult
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.data.constant.HomeConstant
import com.jieli.bt.sdk.data.result.StateResult
import com.jieli.bt.sdk.data.streaming.CameraState
import com.jieli.bt.sdk.data.streaming.MicState
import com.jieli.bt.sdk.data.streaming.PeripheralState
import com.jieli.bt.sdk.data.streaming.StreamingConstant
import com.jieli.bt.sdk.databinding.FragmentStreamingCtrlBinding
import com.jieli.bt.sdk.ui.base.BaseFragment
import com.jieli.bt.sdk.ui.common.CommonActivity
import com.jieli.bt.sdk.ui.widget.dialog.TipsDialog
import com.jieli.bt.sdk.ui.widget.stream.MediaStreamView
import com.jieli.bt.sdk.ui.widget.stream.recorder.OnRecordListener
import com.jieli.bt.sdk.ui.widget.stream.tool.FrameRateInfo
import com.jieli.bt.sdk.util.FileUtil

/**
 * StreamingCtrlFragment
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 流媒体传输界面
 */
class StreamingCtrlFragment : BaseFragment() {

    companion object {
        fun newInstance() = StreamingCtrlFragment()
    }

    private lateinit var binding: FragmentStreamingCtrlBinding
    private lateinit var viewModel: StreamingCtrlViewModel
    private lateinit var adapter: PeripheralStateAdapter

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        FragmentStreamingCtrlBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    @Suppress("DEPRECATION")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val device = arguments?.getParcelable(HomeConstant.KEY_DEVICE) as? BluetoothDevice
        if (null == device) {
            finish(0)
            return
        }
        viewModel = ViewModelProvider(
            this, StreamingCtrlViewModel.Factory(device)
        )[StreamingCtrlViewModel::class.java]
        initUI()
        addObserver()
    }

    override fun onDestroyView() {
        if (::viewModel.isInitialized) {
            viewModel.setMediaStreamView(null)
        }
        if (::binding.isInitialized) {
            binding.viewMediaStream.release()
        }
        super.onDestroyView()
    }

    private fun initUI() {
        (requireActivity() as? CommonActivity)?.customExit = {
            tryToExit()
            true
        }
        binding.viewTopBar.tvTitle.text = getString(R.string.streaming_transmission)
        binding.viewTopBar.btnLeft.setOnClickListener { tryToExit() }
        initMediaStreamView()

        adapter = PeripheralStateAdapter()
        adapter.setOnItemChildClickListener { _, view, position ->
            val state = adapter.getItem(position) ?: return@setOnItemChildClickListener
            when (view.id) {
                R.id.btn_state -> {
                    if (state.state == StreamingConstant.STATE_TRANSMISSION_STOP) {
                        // 默认不支持多路摄像头同时播放
                        val playingPeripheral = adapter.getSteamingPeripheralState()
                        if (null != playingPeripheral) {
                            viewModel.stopStreamingTransfer(playingPeripheral)
                            binding.root.postDelayed({
                                viewModel.startStreamingTransfer(state)
                            }, 300)
                        } else {
                            viewModel.startStreamingTransfer(state)
                        }
                    } else {
                        viewModel.stopStreamingTransfer(state)
                    }
                }

                R.id.btn_record -> {
                    if (binding.viewMediaStream.isRecording()) {
                        binding.viewMediaStream.stopRecording()
                    } else {
                        startRecording(state)
                    }
                }
            }
        }
        binding.rvPeripheral.layoutManager = LinearLayoutManager(requireContext())
        binding.rvPeripheral.adapter = adapter
    }

    private fun initMediaStreamView() {
        binding.viewMediaStream.setOnFrameCallback(object : MediaStreamView.OnFrameCallback {
            override fun onFrameDecoded(frame: FrameData, bitmap: Bitmap): Boolean {
                // 子线程回调，返回false由控件回收Bitmap
                return false
            }

            override fun onDecodeError(frame: FrameData?, code: Int, message: String) {
                if (!isFragmentValid) return
                showTips("Decode error. code : ${CommonUtil.formatInt(code)}, $message")
            }

            override fun onFrameSync(videoTimestamp: Long, audioTimestamp: Long) {}

            override fun onFrameRateInfo(info: FrameRateInfo) {
                if (!isFragmentValid) return
                binding.tvFrameRate.text =
                    getString(R.string.frame_rate_format, info.currentFps)
            }

            override fun onPlaybackModeChanged(mode: MediaStreamView.PlaybackMode) {}

            override fun onStateChanged(state: MediaStreamView.PlaybackState) {
                if (!isFragmentValid) return
                if (state == MediaStreamView.PlaybackState.PREPARING) {
                    binding.avLoading.visibility = View.VISIBLE
                    binding.avLoading.show()
                } else {
                    binding.avLoading.hide()
                    binding.avLoading.visibility = View.GONE
                }
            }
        })
        binding.viewMediaStream.isShowFrameRateInfo = true
        viewModel.setMediaStreamView(binding.viewMediaStream)
    }

    private fun addObserver() {
        viewModel.deviceStateMLD.observe(viewLifecycleOwner) {
            if (!BluetoothUtil.deviceEquals(viewModelDevice(), it.device)) return@observe
            if (it.state != StateCode.CONNECTION_OK) {
                finish(0)
            }
        }
        viewModel.opResultMLD.observe(viewLifecycleOwner) { opResult ->
            if (opResult.isSuccess()) return@observe
            showTips(
                CommonUtil.formatString(
                    "%s\n%s : %s, %s : %s",
                    getString(R.string.op_failed, getString(R.string.op_streaming_ctrl)),
                    getString(R.string.err_code),
                    StreamingConstant.printStreamingOp(opResult.op),
                    getString(R.string.err_msg), opResult.message
                )
            )
        }
        viewModel.initMLD.observe(viewLifecycleOwner) { init ->
            if (!init) {
                finish(300L) { showTips(getString(R.string.tips_unsupported_function)) }
                return@observe
            }
            viewModel.readPeripheralInfos()
        }
        viewModel.peripheralInfoMLD.observe(viewLifecycleOwner) { peripheralInfos ->
            if (!isFragmentValid) return@observe
            val stateList = ArrayList<PeripheralState>()
            peripheralInfos.forEach { info ->
                val state = when (info.type) {
                    Constants.DEVICE_TYPE_MIC -> MicState(info)
                    Constants.DEVICE_TYPE_CAMERA -> CameraState(info)
                    else -> null
                } ?: return@forEach
                state.state = StreamingConstant.STATE_TRANSMISSION_STOP
                stateList.add(state)
            }
            adapter.setList(stateList)
        }
        viewModel.streamingStateMLD.observe(viewLifecycleOwner) { stateResult ->
            updateStreamingStateUI(stateResult)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun updateStreamingStateUI(stateResult: StateResult<Any>) {
        when (stateResult.state) {
            StreamingConstant.STATE_TRANSMISSION_STOP -> {
                requireActivity().window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                binding.viewMediaStream.resetSync()
                binding.tvFrameRate.visibility = View.GONE
                val results = stateResult.data as? List<PeripheralResult> ?: return
                results.forEach { result ->
                    val info = viewModel.findPeripheralInfo(result.index) ?: return@forEach
                    adapter.updatePeripheralState(
                        info, StreamingConstant.STATE_TRANSMISSION_STOP
                    )
                }
            }

            StreamingConstant.STATE_TRANSMISSION_START -> {
                requireActivity().window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                val params = stateResult.data as? List<PeripheralParam> ?: return
                // 视频流传输期间始终显示当前帧率，与是否录像无关
                val cameraParam = params.filterIsInstance<CameraParam>().firstOrNull()
                binding.tvFrameRate.visibility =
                    if (cameraParam != null) View.VISIBLE else View.GONE
                if (cameraParam != null) {
                    binding.tvFrameRate.text =
                        getString(R.string.frame_rate_format, 0)
                }
                params.forEach { param ->
                    val info = viewModel.findPeripheralInfo(param.index) ?: return@forEach
                    adapter.updatePeripheralState(
                        info, StreamingConstant.STATE_TRANSMISSION_START
                    )
                }
            }

            StreamingConstant.STATE_FRAME_LOST -> {
                val error = stateResult.data as? FrameError ?: return
                val frameData = error.frameData ?: return
                val info = viewModel.findPeripheralInfo(frameData.index) ?: return
                showTips(
                    CommonUtil.formatString(
                        "%s\t%s: %s",
                        getString(
                            R.string.tips_lost_frame,
                            PeripheralInfo.printPeripheralName(info), frameData.seq
                        ),
                        getString(R.string.reason), StreamingCtrlCmd.printReason(error.reason)
                    )
                )
            }
        }
    }

    private fun startRecording(state: PeripheralState) {
        binding.viewMediaStream.startRecording(object : OnRecordListener {
            override fun onRecordStart() {
                adapter.updatePeripheralRecord(state.info, true)
                binding.viewRecordState.root.visibility = View.VISIBLE
                binding.viewRecordState.tvFrameValue.text = "0"
                binding.viewRecordState.tvDurationValue.text = formatDuration(0)
            }

            override fun onRecordProgress(frameCount: Int, duration: Long) {
                if (!isFragmentValid) return
                binding.viewRecordState.tvRecordState.visibility =
                    if (binding.viewRecordState.tvRecordState.visibility == View.VISIBLE) {
                        View.INVISIBLE
                    } else {
                        View.VISIBLE
                    }
                binding.viewRecordState.tvFrameValue.text = frameCount.toString()
                binding.viewRecordState.tvDurationValue.text = formatDuration(duration)
            }

            override fun onRecordStop(code: Int, message: String, filePath: String?) {
                if (!isFragmentValid) return
                binding.viewRecordState.root.visibility = View.GONE
                adapter.updatePeripheralRecord(state.info, false)
                if (code == com.jieli.bluetooth.constant.ErrorCode.ERR_NONE) {
                    showResultDialog(
                        getString(R.string.record_successful),
                        CommonUtil.formatString(
                            "%s : %s", getString(R.string.record_file_path),
                            FileUtil.formatFilePath(filePath ?: "")
                        )
                    )
                } else {
                    showResultDialog(
                        getString(R.string.record_failed),
                        CommonUtil.formatString(
                            "%s : %s\n%s : %s", getString(R.string.err_code),
                            CommonUtil.formatInt(code), getString(R.string.err_msg), message
                        )
                    )
                }
            }
        })
    }

    private fun formatDuration(durationMs: Long): String {
        val duration = (durationMs / 1000).toInt()
        val hour = duration / 3600
        val minute = duration % 3600 / 60
        val second = duration % 60
        return String.format("%02d:%02d:%02d", hour, minute, second)
    }

    private fun showResultDialog(title: String, content: String) {
        TipsDialog.Builder()
            .title(title)
            .content(content)
            .confirmBtn { dialog, _ -> dialog.dismiss() }
            .build()
            .show(childFragmentManager, "StreamingResultDialog")
    }

    private fun tryToExit() {
        finish()
    }

    private fun viewModelDevice(): BluetoothDevice? =
        arguments?.getParcelable(HomeConstant.KEY_DEVICE)
}
