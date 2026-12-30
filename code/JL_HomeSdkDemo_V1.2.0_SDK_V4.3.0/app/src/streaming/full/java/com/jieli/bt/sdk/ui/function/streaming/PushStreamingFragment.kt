package com.jieli.bt.sdk.ui.function.streaming

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.google.android.material.tabs.TabLayout
import com.google.common.util.concurrent.ListenableFuture
import com.jieli.bluetooth.bean.command.streaming.data.FrameData
import com.jieli.bluetooth.bean.command.streaming.data.FrameError
import com.jieli.bluetooth.bean.command.streaming.peripheral.LocalDeviceInfo
import com.jieli.bluetooth.bean.command.streaming.peripheral.PeripheralInfo
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.data.constant.HomeConstant
import com.jieli.bt.sdk.data.result.StateResult
import com.jieli.bt.sdk.data.streaming.StreamingConstant
import com.jieli.bt.sdk.databinding.FragmentPushStreamingBinding
import com.jieli.bt.sdk.tool.streaming.FFmpegUtil
import com.jieli.bt.sdk.tool.streaming.H264MediaCodecEncoder
import com.jieli.bt.sdk.ui.base.BaseFragment
import com.jieli.bt.sdk.ui.common.CommonActivity
import com.jieli.bt.sdk.ui.widget.dialog.TipsDialog
import com.jieli.bt.sdk.util.FileUtil
import com.jieli.bt.sdk.util.getView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import permissions.dispatcher.NeedsPermission
import permissions.dispatcher.OnPermissionDenied
import permissions.dispatcher.OnShowRationale
import permissions.dispatcher.PermissionRequest
import permissions.dispatcher.PermissionUtils
import permissions.dispatcher.RuntimePermissions
import java.io.File

/**
 * PushStreamingFragment
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 推送流媒体界面
 */
@RuntimePermissions
class PushStreamingFragment : BaseFragment() {

    companion object {
        private const val TAG = "PushStreamingFragment"

        fun newInstance() = PushStreamingFragment()
    }

    private lateinit var binding: FragmentPushStreamingBinding
    private lateinit var viewModel: PushStreamingViewModel
    private lateinit var adapter: StreamingVideoAdapter

    /**
     * 当前是否为摄像头推流模式（与文件模式互斥）
     */
    private var isCameraMode = false

    /**
     * 摄像头预览/分析的执行线程
     */
    private var cameraExecutor: java.util.concurrent.ExecutorService? = null

    /**
     * CameraX Provider
     */
    private var cameraProvider: ProcessCameraProvider? = null

    /**
     * 当前使用的摄像头：前置/后置
     */
    private var lensFacing = CameraSelector.LENS_FACING_BACK

    /**
     * 是否正在回滚来源 Tab 的选中状态（避免选择回调递归）
     */
    private var isUpdatingSourceTab = false

    /**
     * 分析用例是否已绑定：只在推流期间绑定，空闲预览时不做逐帧转换，降低耗电
     */
    private var isAnalysisBound = false

    /**
     * 是否已打印本次分析用例的实际出图尺寸（每次重新绑定分析用例时重置）
     *
     * CameraX 未必支持 targetResolution，实际尺寸可能被换成同比例的其它档位，
     * 帧率异常时先看这条日志确认喂给编码器的画面到底多大。
     */
    @Volatile
    private var isAnalysisSizeLogged = false

    /**
     * 设备是否支持 H264：摄像头实时链路只有 H264 编码器，不支持时不允许进入摄像头模式
     */
    private var isH264Supported = true

    private val albumLauncher: ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
            val uri: Uri = result.data?.data ?: run {
                showTips(getString(R.string.invalid_video))
                return@registerForActivityResult
            }
            copyVideoFile(uri)
        }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        FragmentPushStreamingBinding.inflate(inflater, container, false).also {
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
            this, PushStreamingViewModel.Factory(device)
        )[PushStreamingViewModel::class.java]
        initUI()
        addObserver()
    }

    override fun onDestroy() {
        activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        stopCameraPreview()
        if (::viewModel.isInitialized) {
            viewModel.releaseCameraStreaming()
        }
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        onRequestPermissionsResult(requestCode, grantResults)
    }

    @NeedsPermission(value = [Manifest.permission.READ_EXTERNAL_STORAGE])
    fun readStoragePermissionAllow() {
        dismissPermissionTipsDialog()
        openFileChooser()
    }

    @OnShowRationale(value = [Manifest.permission.READ_EXTERNAL_STORAGE])
    fun onReadStoragePermissionShowRationale(request: PermissionRequest?) {
        request?.proceed()
    }

    @OnPermissionDenied(value = [Manifest.permission.READ_EXTERNAL_STORAGE])
    fun onReadStoragePermissionDenied() {
        dismissPermissionTipsDialog()
        showTips(getString(R.string.missing_permission_desc))
    }

    @NeedsPermission(value = [Manifest.permission.CAMERA])
    fun cameraPermissionAllow() {
        dismissPermissionTipsDialog()
        startCameraPreview()
    }

    @OnShowRationale(value = [Manifest.permission.CAMERA])
    fun onCameraPermissionShowRationale(request: PermissionRequest?) {
        request?.proceed()
    }

    @OnPermissionDenied(value = [Manifest.permission.CAMERA])
    fun onCameraPermissionDenied() {
        dismissPermissionTipsDialog()
        showTips(getString(R.string.camera_permission_tips))
        revertToFileSource()
    }

    private fun initUI() {
        (requireActivity() as? CommonActivity)?.customExit = {
            tryToExit()
            true
        }
        binding.viewTopBar.tvTitle.text = getString(R.string.push_streaming)
        binding.viewTopBar.btnLeft.setOnClickListener { tryToExit() }

        binding.btnAddFile.setOnClickListener { tryToAddVideo() }
        binding.btnTransfer.setOnClickListener {
            if (viewModel.isTransferring()) {
                viewModel.stopPushStreaming()
                return@setOnClickListener
            }
            tryToPushStreaming()
        }

        adapter = StreamingVideoAdapter()
        adapter.setOnItemClickListener { _, _, position ->
            val item = adapter.getItem(position) ?: return@setOnItemClickListener
            if (adapter.isSelected(item)) return@setOnItemClickListener
            adapter.updateSelectedItem(item)
        }
        adapter.setOnItemLongClickListener { _, _, position ->
            val item = adapter.getItem(position) ?: return@setOnItemLongClickListener true
            if (adapter.isSelected(item)) return@setOnItemLongClickListener true
            showDeleteFileTipsDialog(item)
            true
        }
        adapter.setEmptyView(requireContext().getView(R.layout.view_file_empty))
        binding.rvFile.layoutManager =
            androidx.recyclerview.widget.LinearLayoutManager(requireContext())
        binding.rvFile.adapter = adapter
        initKeyboardHandling()
        initSourceSelector()
    }

    /**
     * 适配质量输入框的键盘交互
     *
     * 1. 输入框只有一行文字高度且没有背景，点击区域很小，这里让「点击标题」也能获取焦点并弹键盘；
     * 2. targetSdk 35 起系统强制 edge-to-edge，adjustResize/adjustPan 不再生效，
     *    键盘会直接盖住底部参数区，这里按 IME insets 给根布局让出底部高度。
     */
    private fun initKeyboardHandling() {
        binding.tvQuality.setOnClickListener {
            binding.etQuality.requestFocus()
            val imm = requireContext()
                .getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(binding.etQuality, InputMethodManager.SHOW_IMPLICIT)
        }
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, windowInsets ->
            val systemBars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            var bottom = systemBars.bottom
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                // Android 15+ 窗口不会被键盘顶起，需要自己让出 IME 高度
                bottom = maxOf(bottom, windowInsets.getInsets(WindowInsetsCompat.Type.ime()).bottom)
            }
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, bottom)
            WindowInsetsCompat.CONSUMED
        }
    }

    /**
     * 初始化「文件 / 摄像头」来源选择
     */
    private fun initSourceSelector() {
        binding.tabSource.addTab(binding.tabSource.newTab().setText(R.string.stream_source_file))
        binding.tabSource.addTab(binding.tabSource.newTab().setText(R.string.stream_source_camera))
        binding.tabSource.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                setStreamSource(tab.position == 1)
            }

            override fun onTabUnselected(tab: TabLayout.Tab) {}

            override fun onTabReselected(tab: TabLayout.Tab) {}
        })
        binding.btnSwitchCamera.setOnClickListener { switchCamera() }
        updateSwitchCameraText()
    }

    /**
     * 切换推流来源
     *
     * 文件与摄像头互斥：摄像头模式下隐藏文件列表和文件转码参数，显示预览；
     * 推流过程中不允许切换，避免传输链路与编码源不一致。
     */
    private fun setStreamSource(isCamera: Boolean) {
        if (!isFragmentValid || isUpdatingSourceTab) return
        // 已经是目标模式就不用再处理：回调可能异步到达，重复进来会被误判成一次新的切换
        if (isCameraMode == isCamera) return
        if (viewModel.isTransferring()) {
            showTips(getString(R.string.tips_stop_before_switch_source))
            isUpdatingSourceTab = true
            binding.tabSource.getTabAt(if (isCameraMode) 1 else 0)?.select()
            isUpdatingSourceTab = false
            return
        }
        if (isCamera && !isH264Supported) {
            // 摄像头实时链路只有 H264，设备不支持时退回文件模式
            showTips(getString(R.string.tips_camera_require_h264))
            isUpdatingSourceTab = true
            binding.tabSource.getTabAt(0)?.select()
            isUpdatingSourceTab = false
            return
        }
        isCameraMode = isCamera
        applySourceVisibility(isCamera)
        // 切换来源时一定不在推流中（上面已拦截），质量输入框恢复可编辑
        updateTransferParamEditable(false)
        if (isCamera) {
            startCameraPreview()
        } else {
            stopCameraPreview()
        }
    }

    /**
     * 应用来源模式的控件可见性
     */
    private fun applySourceVisibility(isCamera: Boolean) {
        // 用 INVISIBLE 而不是 GONE，避免加文件按钮消失后顶部布局宽度跳变
        binding.btnAddFile.visibility = if (isCamera) View.INVISIBLE else View.VISIBLE
        binding.rvFile.visibility = if (isCamera) View.GONE else View.VISIBLE
        binding.flCamera.visibility = if (isCamera) View.VISIBLE else View.GONE
        // 编码格式和显示效果两种来源都保留：摄像头链路固定 H264，把下拉框切到 H264 并锁定；
        // 显示效果（fill/center/center_crop）由 ViewModel 的缩放逻辑实现
        binding.groupYuvFormat.visibility = View.GONE
        binding.groupQuality.visibility = View.VISIBLE
        if (isCamera) {
            selectH264Codec()
            binding.spCodec.isEnabled = false
            binding.spCodec.alpha = 0.5f
            // 摄像头推流走 H264 质量区间（18~35），与文件模式选 JPEG 时的文案区分开
            binding.tvQuality.setText(R.string.video_quality)
            binding.etQuality.hint = getString(R.string.hint_input_video_quality)
        } else {
            binding.spCodec.isEnabled = true
            binding.spCodec.alpha = 1.0f
            updateCodecFormat(
                PeripheralStateAdapter.string2VideoCodec(binding.spCodec.selectedItem as? String)
            )
        }
    }

    /**
     * 摄像头模式固定 H264：把编码格式下拉框切到 H264（若设备支持）
     */
    private fun selectH264Codec() {
        val codecAdapter = binding.spCodec.adapter as? ArrayAdapter<*> ?: return
        val h264 = PeripheralStateAdapter.videoCodecToString(Constants.VIDEO_TYPE_H264)
        for (i in 0 until codecAdapter.count) {
            if (h264 == codecAdapter.getItem(i)?.toString()) {
                if (binding.spCodec.selectedItemPosition != i) {
                    binding.spCodec.setSelection(i)
                }
                return
            }
        }
    }

    /**
     * 根据设备上报的编码能力控制摄像头入口
     *
     * 摄像头实时链路只有 [H264MediaCodecEncoder]。设备不支持 H264 时无法推流，
     * 直接禁用 Tab 并提示，避免用户走到「开始传输」才失败。
     */
    private fun updateCameraSourceAvailability(localDeviceInfo: LocalDeviceInfo?) {
        val codecs = localDeviceInfo?.videoCfg?.codecs
        isH264Supported = codecs?.any { it == Constants.VIDEO_TYPE_H264 } == true
        binding.tabSource.getTabAt(1)?.apply {
            view.isEnabled = isH264Supported
            view.alpha = if (isH264Supported) 1.0f else 0.5f
        }
        JL_Log.i(TAG, "updateCameraSourceAvailability", "support H264 : $isH264Supported")
    }

    /**
     * 相机权限被拒后回退到文件模式
     */
    private fun revertToFileSource() {
        if (!isFragmentValid) return
        isCameraMode = false
        isUpdatingSourceTab = true
        binding.tabSource.getTabAt(0)?.select()
        isUpdatingSourceTab = false
        applySourceVisibility(false)
    }

    /**
     * 启动摄像头预览（没有权限时先申请）
     */
    private fun startCameraPreview() {
        if (!isFragmentValid || null != cameraProvider) return
        if (!PermissionUtils.hasSelfPermissions(requireContext(), Manifest.permission.CAMERA)) {
            showPermissionTipsDialog(getString(R.string.camera_permission_tips))
            cameraPermissionAllowWithPermissionCheck()
            return
        }
        if (null == cameraExecutor || cameraExecutor?.isShutdown == true) {
            cameraExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
        }
        val future: ListenableFuture<ProcessCameraProvider> =
            ProcessCameraProvider.getInstance(requireContext())
        future.addListener({
            if (!isFragmentValid) {
                stopCameraPreview()
                return@addListener
            }
            try {
                cameraProvider = future.get()
                // 进入摄像头模式先只开预览，节省空闲耗电；点开始推流后再绑定分析用例
                bindCameraUseCases(false)
            } catch (e: Exception) {
                JL_Log.e(TAG, "startCameraPreview", "get camera provider failed. $e")
                showTips(
                    CommonUtil.formatString(
                        "%s %s", getString(R.string.open_camera_failed), e.message
                    )
                )
            }
        }, ContextCompat.getMainExecutor(requireContext()))
    }

    /**
     * 绑定预览与图像分析用例
     *
     * 只有推流期间才绑定 [ImageAnalysis]：空闲预览时摄像头仍在出图，若同时跑分析/转换
     * 会白白增加 CPU 与耗电。停止推流后重新只绑预览。
     *
     * @param enableAnalysis true 表示同时绑定图像分析
     */
    private fun bindCameraUseCases(enableAnalysis: Boolean) {
        val provider = cameraProvider ?: return
        if (!isFragmentValid) return
        if (null == cameraExecutor || cameraExecutor?.isShutdown == true) {
            cameraExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
        }
        try {
            val preview = Preview.Builder().build()
            preview.setSurfaceProvider(binding.previewCamera.surfaceProvider)
            provider.unbindAll()
            val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
            if (enableAnalysis) {
                // 分析分辨率直接对齐编码尺寸（设备 videoCfg，常见 360x360）：
                // 此前固定 640x480，每帧要多做一次大图拷贝再居中裁剪+缩放，单帧仅格式转换就占到 60ms 量级，
                // 把 15 fps 的推流压到 8 fps 左右。
                @Suppress("DEPRECATION")
                val analysis = ImageAnalysis.Builder()
                    // 只保留最新一帧：编码速度跟不上时丢弃旧帧，避免内存和延迟堆积
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                    .setTargetResolution(viewModel.getCameraTargetSize())
                    .build()
                analysis.setAnalyzer(cameraExecutor!!) { image -> analyzeCameraImage(image) }
                isAnalysisSizeLogged = false
                provider.bindToLifecycle(viewLifecycleOwner, selector, preview, analysis)
            } else {
                provider.bindToLifecycle(viewLifecycleOwner, selector, preview)
            }
            isAnalysisBound = enableAnalysis
            JL_Log.i(
                TAG, "bindCameraUseCases",
                "bind camera success. lensFacing : $lensFacing, analysis : $enableAnalysis"
            )
        } catch (e: Exception) {
            JL_Log.e(TAG, "bindCameraUseCases", "bind camera failed. $e")
            showTips(
                CommonUtil.formatString(
                    "%s %s", getString(R.string.open_camera_failed), e.message
                )
            )
        }
    }

    /**
     * 切换前置/后置摄像头
     */
    private fun switchCamera() {
        lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
            CameraSelector.LENS_FACING_FRONT
        } else {
            CameraSelector.LENS_FACING_BACK
        }
        updateSwitchCameraText()
        if (null != cameraProvider) {
            // 保持当前分析用例状态：推流中切摄像头也要继续出帧
            bindCameraUseCases(isAnalysisBound)
        } else if (isCameraMode) {
            startCameraPreview()
        }
    }

    private fun updateSwitchCameraText() {
        binding.btnSwitchCamera.setText(
            if (lensFacing == CameraSelector.LENS_FACING_BACK) R.string.camera_lens_back
            else R.string.camera_lens_front
        )
    }

    /**
     * CameraX 分析回调：画面交给 ViewModel 做限帧、编码和下发
     */
    private fun analyzeCameraImage(image: ImageProxy) {
        try {
            // 未推流时只保留预览，不做 YUV 拷贝，减少空闲 CPU/耗电
            if (!isCameraMode || !viewModel.isCameraStreaming()) return
            if (!isAnalysisSizeLogged) {
                isAnalysisSizeLogged = true
                JL_Log.i(
                    TAG, "analyzeCameraImage",
                    "analysis size : ${image.width}x${image.height}, " +
                            "rotation : ${image.imageInfo.rotationDegrees}, " +
                            "target : ${viewModel.getCameraTargetSize()}"
                )
            }
            // ViewModel 在相机线程完成 YUV 拷贝，编码线程再做旋转/裁剪/缩放，省掉 RGBA Bitmap 中转
            viewModel.pushCameraFrame(
                image,
                image.imageInfo.rotationDegrees,
                lensFacing == CameraSelector.LENS_FACING_FRONT,
                image.imageInfo.timestamp
            )
        } catch (e: Exception) {
            JL_Log.e(TAG, "analyzeCameraImage", "convert camera frame failed. $e")
        } finally {
            image.close()
        }
    }

    /**
     * 停止摄像头预览并释放分析线程
     */
    private fun stopCameraPreview() {
        cameraProvider?.unbindAll()
        cameraProvider = null
        cameraExecutor?.shutdown()
        cameraExecutor = null
        isAnalysisBound = false
    }

    /**
     * 推流期间锁定转码参数
     *
     * 码率、编码格式、显示效果、YUV 在转码/编码启动时就确定了，推流中修改不会生效。
     * 文件推流与摄像头推流统一锁定。
     *
     * @param isStreaming 是否正在推流（含转码阶段）
     */
    private fun updateTransferParamEditable(isStreaming: Boolean) {
        val enabled = !isStreaming
        binding.etQuality.isEnabled = enabled
        binding.etQuality.alpha = if (enabled) 1.0f else 0.5f
        // 摄像头链路固定 H264，即使没有推流也不允许改编码格式
        val codecEnabled = enabled && !isCameraMode
        binding.spCodec.isEnabled = codecEnabled
        binding.spCodec.alpha = if (codecEnabled) 1.0f else 0.5f
        binding.spDisplayEffect.isEnabled = enabled
        binding.spDisplayEffect.alpha = if (enabled) 1.0f else 0.5f
        binding.spYuvFormat.isEnabled = enabled
        binding.spYuvFormat.alpha = if (enabled) 1.0f else 0.5f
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
            if (opResult.op == StreamingConstant.OP_READ_PERIPHERAL_INFO) {
                finish(300L)
            }
        }
        viewModel.initMLD.observe(viewLifecycleOwner) { init ->
            if (!init) {
                finish(300L) { showTips(getString(R.string.tips_unsupported_function)) }
                return@observe
            }
            loadVideos()
            viewModel.readPeripheralInfos()
        }
        viewModel.peripheralInfoMLD.observe(viewLifecycleOwner) {
            if (!isFragmentValid) return@observe
            updateTransferParamUI(viewModel.getLocalDeviceInfo())
        }
        viewModel.streamingStateMLD.observe(viewLifecycleOwner) { stateResult ->
            updateStreamingStateUI(stateResult)
        }
    }

    private fun updateStreamingStateUI(stateResult: StateResult<Any>) {
        when (stateResult.state) {
            StreamingConstant.STATE_TRANSMISSION_STOP -> {
                requireActivity().window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                dismissLoading()
                updateTransferButton(true, false)
                updateTransferParamEditable(false)
                if (isCameraMode && isAnalysisBound) {
                    // 停止推流后只保留预览，避免摄像头画面继续逐帧转换/编码
                    bindCameraUseCases(false)
                }
                if (stateResult.code == ErrorCode.SUB_ERR_REMOTE_DEVICE_DISCONNECT) {
                    // 设备已断开（可能只断流媒体 SPP 通道）：推流无法恢复，退出页面避免停留在无效状态
                    showTips(getString(R.string.tips_streaming_device_disconnected))
                    finish(300L)
                    return
                }
                if (!stateResult.isSuccess()) {
                    showResultDialog(
                        getString(R.string.push_streaming_failed),
                        CommonUtil.formatString(
                            "%s : %s,\n%s : %s",
                            getString(R.string.err_code),
                            CommonUtil.formatInt(stateResult.code),
                            getString(R.string.err_msg), stateResult.message
                        )
                    )
                }
            }

            StreamingConstant.STATE_TRANSMISSION_START -> {
                requireActivity().window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                dismissLoading()
                updateTransferButton(true, true)
                updateTransferParamEditable(true)
                if (isCameraMode && !isAnalysisBound) {
                    bindCameraUseCases(true)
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
                        getString(R.string.reason),
                        com.jieli.bluetooth.bean.command.streaming.StreamingCtrlCmd.printReason(
                            error.reason
                        )
                    )
                )
            }

            StreamingConstant.STATE_PROCESSING_VIDEO -> {
                showLoading(getString(R.string.transcoding))
                updateTransferButton(false, false)
            }
        }
    }

    private fun updateTransferParamUI(localDeviceInfo: LocalDeviceInfo?) {
        if (!isFragmentValid) return
        // 设备能力变化时先更新摄像头入口可用性，推流中也要同步
        updateCameraSourceAvailability(localDeviceInfo)
        // 推流期间不重建参数控件：updateCodecFormat 会把质量重置成默认值，与「参数锁定」冲突
        if (viewModel.isTransferring()) return
        val videoCfg = localDeviceInfo?.videoCfg
        val codecArray = videoCfg?.codecs?.takeIf { it.isNotEmpty() }
            ?: intArrayOf(Constants.VIDEO_TYPE_JPEG)
        val codecList = codecArray.map { PeripheralStateAdapter.videoCodecToString(it) }
        val codecAdapter = ArrayAdapter(
            requireContext(), android.R.layout.simple_spinner_item, codecList
        )
        codecAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spCodec.adapter = codecAdapter
        binding.spCodec.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?, view: View?, position: Int, id: Long
            ) {
                val item = parent?.getItemAtPosition(position) as? String ?: return
                updateCodecFormat(PeripheralStateAdapter.string2VideoCodec(item))
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        if (codecList.isNotEmpty()) {
            binding.spCodec.setSelection(0)
        }

        val displayEffectList = mutableListOf(
            FFmpegUtil.EFFECT_FILL,
            FFmpegUtil.EFFECT_CENTER,
            FFmpegUtil.EFFECT_CENTER_CROP
        )
        val displayEffectAdapter = ArrayAdapter(
            requireContext(), android.R.layout.simple_spinner_item, displayEffectList
        )
        displayEffectAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spDisplayEffect.adapter = displayEffectAdapter
        binding.spDisplayEffect.setSelection(2)

        val yuvFormatList = mutableListOf(
            FFmpegUtil.YUV_FORMAT_J_420,
            FFmpegUtil.YUV_FORMAT_J_422,
            FFmpegUtil.YUV_FORMAT_J_444
        )
        val yuvFormatAdapter = ArrayAdapter(
            requireContext(), android.R.layout.simple_spinner_item, yuvFormatList
        )
        yuvFormatAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spYuvFormat.adapter = yuvFormatAdapter
        binding.spYuvFormat.setSelection(0)

        updateCodecFormat(
            PeripheralStateAdapter.string2VideoCodec(codecList.firstOrNull())
        )
    }

    private fun updateCodecFormat(codecValue: Int) {
        if (!isFragmentValid) return
        // 摄像头模式固定 H264：文件转码参数（编码格式/YUV/显示效果）不参与，别把界面切回去
        if (isCameraMode) return
        val isH264 = codecValue == Constants.VIDEO_TYPE_H264
        binding.groupQuality.visibility = View.VISIBLE
        binding.groupYuvFormat.visibility = if (isH264) View.GONE else View.VISIBLE
        if (isH264) {
            binding.tvQuality.setText(R.string.video_quality)
            binding.etQuality.hint = getString(R.string.hint_input_video_quality)
            binding.etQuality.setText(FFmpegUtil.DEFAULT_VIDEO_QUALITY.toString())
        } else {
            binding.tvQuality.setText(R.string.image_quality)
            binding.etQuality.hint = getString(R.string.hint_input_quality)
            binding.etQuality.setText(FFmpegUtil.DEFAULT_IMAGER_QUALITY.toString())
        }
    }

    private fun updateTransferButton(isEnabled: Boolean, isPushing: Boolean) {
        binding.btnTransfer.apply {
            alpha = if (isEnabled) 1.0f else 0.5f
            this.isEnabled = isEnabled
            isClickable = isEnabled
            if (!isEnabled) {
                setText(R.string.transcoding)
                setBackgroundResource(R.drawable.bg_btn_c45_blue_gray_selector)
                return
            }
            setText(if (isPushing) R.string.stop_transmission else R.string.start_transmission)
            setBackgroundResource(
                if (isPushing) R.drawable.bg_btn_c0808_red_gray_selector
                else R.drawable.bg_btn_c45_blue_gray_selector
            )
        }
    }

    private fun loadVideos() {
        val videos = viewModel.readVideoFiles()
        adapter.setList(videos.toList())
        adapter.updateSelectedItem(null)
        if (videos.isNotEmpty()) {
            adapter.updateSelectedItem(videos[0])
        }
    }

    private fun copyVideoFile(uri: Uri) {
        val context = requireContext().applicationContext
        val outputDir = FileUtil.createFilePath(
            context, HomeConstant.DIR_STREAMING, HomeConstant.DIR_VIDEO
        )
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                FileUtil.copyFileFromUri(context, uri, outputDir, ".mp4", ".avi")
            }
            if (!isFragmentValid) return@launch
            if (null == file || !file.exists()) {
                showTips(getString(R.string.tips_add_video_failed))
                return@launch
            }
            loadVideos()
        }
    }

    private fun tryToAddVideo() {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2 &&
            !PermissionUtils.hasSelfPermissions(
                requireContext(), Manifest.permission.READ_EXTERNAL_STORAGE
            )
        ) {
            showPermissionTipsDialog(getString(R.string.read_storage_permission_tips))
            readStoragePermissionAllowWithPermissionCheck()
            return
        }
        openFileChooser()
    }

    private fun openFileChooser() {
        albumLauncher.launch(Intent(Intent.ACTION_GET_CONTENT).apply {
            setType("video/*")
            addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("video/mp4", "video/avi", "video/x-msvideo")
            )
        })
    }

    private fun tryToPushStreaming() {
        if (isCameraMode) {
            tryToPushCameraStreaming()
            return
        }
        val selectedVideo = adapter.selectedItem
        if (null == selectedVideo) {
            showTips(getString(R.string.select_video_tips))
            return
        }
        val codecStr = binding.spCodec.selectedItem as? String
        val codec = PeripheralStateAdapter.string2VideoCodec(codecStr)
        if (codec == -1) {
            showTips(
                CommonUtil.formatString(
                    "%s : %s", getString(R.string.tips_unsupported_codec), codecStr ?: ""
                )
            )
            return
        }
        val displayEffect = binding.spDisplayEffect.selectedItem as? String ?: ""
        val yuvFormat = binding.spYuvFormat.selectedItem as? String ?: ""
        val qualityValue = binding.etQuality.text.toString()
        if (displayEffect.isEmpty()) {
            showTips(getString(R.string.tips_display_effect_empty))
            return
        }
        if (codec == Constants.VIDEO_TYPE_JPEG && yuvFormat.isEmpty()) {
            showTips(getString(R.string.tips_yuv_format_empty))
            return
        }
        val quality = qualityValue.toIntOrNull()
        if (null == quality) {
            showTips(
                getString(
                    if (codec == Constants.VIDEO_TYPE_H264) R.string.hint_input_video_quality
                    else R.string.hint_input_quality
                )
            )
            return
        }
        if (codec == Constants.VIDEO_TYPE_H264 && (quality < 18 || quality > 35)) {
            showTips(getString(R.string.hint_input_video_quality))
            return
        }
        if (codec == Constants.VIDEO_TYPE_JPEG && (quality < 1 || quality > 31)) {
            showTips(getString(R.string.hint_input_quality))
            return
        }
        // 转码一旦开始，参数就固定了，先锁住输入，失败/停止时由状态回调解锁
        updateTransferParamEditable(true)
        viewModel.startPushStreaming(
            selectedVideo, codec, displayEffect, yuvFormat, quality
        )
    }

    /**
     * 摄像头模式下的推流校验与启动
     */
    private fun tryToPushCameraStreaming() {
        if (!isH264Supported) {
            showTips(getString(R.string.tips_camera_require_h264))
            return
        }
        if (!PermissionUtils.hasSelfPermissions(requireContext(), Manifest.permission.CAMERA)) {
            showPermissionTipsDialog(getString(R.string.camera_permission_tips))
            cameraPermissionAllowWithPermissionCheck()
            return
        }
        val qualityValue = binding.etQuality.text.toString()
        if (qualityValue.isEmpty()) {
            showTips(getString(R.string.hint_input_video_quality))
            return
        }
        val displayEffect = binding.spDisplayEffect.selectedItem as? String
        if (displayEffect.isNullOrEmpty()) {
            showTips(getString(R.string.tips_display_effect_empty))
            return
        }
        val quality = qualityValue.toIntOrNull()
        if (null == quality) {
            showTips(getString(R.string.hint_input_video_quality))
            return
        }
        if (quality < 18 || quality > 35) {
            showTips(getString(R.string.hint_input_video_quality))
            return
        }
        // 编码器一旦启动码率就固定了，启动瞬间就锁住参数
        updateTransferParamEditable(true)
        viewModel.startCameraStreaming(quality, displayEffect)
    }

    private fun showDeleteFileTipsDialog(file: File) {
        if (!isFragmentValid) return
        TipsDialog.Builder()
            .title(getString(R.string.tips))
            .content(getString(R.string.tips_delete_video, file.name))
            .cancelBtn { dialog, _ -> dialog.dismiss() }
            .confirmBtn { dialog, _ ->
                dialog.dismiss()
                if (FileUtil.deleteFile(file)) {
                    loadVideos()
                }
            }
            .build()
            .show(childFragmentManager, "DeleteVideoTipsDialog")
    }

    private fun showResultDialog(title: String, content: String) {
        if (!isFragmentValid) return
        TipsDialog.Builder()
            .title(title)
            .content(content)
            .confirmBtn { dialog, _ -> dialog.dismiss() }
            .build()
            .show(childFragmentManager, "PushStreamingResultDialog")
    }

    private fun tryToExit() {
        if (viewModel.isStreamPushing()) {
            showTips(getString(R.string.tips_exit_push_streaming))
            return
        }
        finish()
    }

    private fun viewModelDevice(): BluetoothDevice? =
        arguments?.getParcelable(HomeConstant.KEY_DEVICE)
}
