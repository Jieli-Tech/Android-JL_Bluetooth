package com.jieli.bt.sdk.ui.device.function

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.os.bundleOf
import androidx.lifecycle.ViewModelProvider
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.data.ai.AiAuthMessage
import com.jieli.bt.sdk.data.constant.HomeConstant
import com.jieli.bt.sdk.databinding.FragmentDeviceFunctionBinding
import com.jieli.bt.sdk.feature.StreamingFeature
import com.jieli.bt.sdk.tool.ai.doubao.basic.AIConfig
import com.jieli.bt.sdk.ui.base.BaseFragment
import com.jieli.bt.sdk.ui.common.CommonActivity
import com.jieli.bt.sdk.ui.function.file_transfer.FileTransferFragment
import com.jieli.bt.sdk.ui.function.file_transfer.ReadFileFragment
import com.jieli.bt.sdk.ui.function.replace_tone.ReplaceToneFragment
import com.jieli.bt.sdk.ui.function.tanslation.TranslationFragment
import com.jieli.bt.sdk.ui.qrcode.QRCodeScanActivity
import com.jieli.bt.sdk.ui.widget.dialog.TipsDialog
import com.jieli.bt.sdk.util.DeviceUtil
import com.jieli.bt.sdk.util.gone
import com.jieli.bt.sdk.util.show
import com.king.camera.scan.CameraScan
import permissions.dispatcher.NeedsPermission
import permissions.dispatcher.OnPermissionDenied
import permissions.dispatcher.OnShowRationale
import permissions.dispatcher.PermissionRequest
import permissions.dispatcher.PermissionUtils
import permissions.dispatcher.RuntimePermissions

/**
 * @author zqjasonZhong
 * @since 2024/12/30
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 设备功能页面
 */
@RuntimePermissions
class DeviceFunctionFragment : BaseFragment() {

    companion object {

        fun newInstance() = DeviceFunctionFragment()
    }

    private lateinit var binding: FragmentDeviceFunctionBinding
    private lateinit var viewModel: DeviceFunctionViewModel

    private lateinit var scanQrCodeLauncher: ActivityResultLauncher<Intent>

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentDeviceFunctionBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    @Suppress("DEPRECATION")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        scanQrCodeLauncher =
            registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                if (it.resultCode == Activity.RESULT_OK) {
                    it.data?.getStringExtra(CameraScan.SCAN_RESULT)?.let { result ->
                        try {
                            AIConfig.gson.fromJson(result, AiAuthMessage::class.java)
                                ?.also { message ->
                                    // 兼容历史二维码：旧码可能只带翻译鉴权、没有 tts 段，翻译功能仍可用
                                    if (message.translation?.isNotEmpty() == true) {
                                        viewModel.updateAiAuthMessage(message)
                                        tryToEnterTranslate()
                                        return@registerForActivityResult
                                    }
                                }
                        } catch (_: Exception) {
                            // 这里统一兜底，避免扫码闪退
                        }
                        showTips(getString(R.string.scan_code_tips))
                    }
                }
            }
        val device = arguments?.getParcelable(HomeConstant.KEY_DEVICE) as BluetoothDevice?
        if (null == device) {
            finish(0)
            return
        }
        viewModel =
            ViewModelProvider(this, DeviceFunctionViewModel.Factory(device))[DeviceFunctionViewModel::class.java]
        initUI()
        addObserver()
    }

    @Suppress("DEPRECATION")
    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        onRequestPermissionsResult(requestCode, grantResults)
    }

    @NeedsPermission(value = [Manifest.permission.CAMERA])
    fun onCameraPermissionGrant() {
        dismissPermissionTipsDialog()
        goToScanQrCode()
    }

    @OnShowRationale(value = [Manifest.permission.CAMERA])
    fun onCameraPermissionShowRationale(request: PermissionRequest) {
        request.proceed()
    }

    @OnPermissionDenied(value = [Manifest.permission.CAMERA])
    fun onCameraPermissionDenied() {
        dismissPermissionTipsDialog()
        showTips(getString(R.string.camera_permission_denied_tips))
    }

    private fun initUI() {
        binding.viewToolBar.tvTitle.text = DeviceUtil.getDeviceName(viewModel.device)
        binding.viewToolBar.btnLeft.setOnClickListener { finish(0) }

        binding.btnDisconnect.setOnClickListener {
            viewModel.disconnectDevice(viewModel.device)
        }

        binding.btnTranslation.setOnClickListener {
            tryToEnterTranslate()
        }

        binding.btnFileTransfer.setOnClickListener {
            goToFileTransfer()
        }

        binding.btnReadFile.setOnClickListener {
            goToReadFile()
        }

        binding.btnReplaceTone.setOnClickListener {
            goToReplaceTone()
        }

        binding.btnStreamingCtrl.setOnClickListener {
            goToStreamingCtrl()
        }

        binding.btnPushStreaming.setOnClickListener {
            goToPushStreaming()
        }
    }

    private fun addObserver() {
        viewModel.deviceStateMLD.observe(viewLifecycleOwner) {
            if (!BluetoothUtil.deviceEquals(viewModel.device, it.device)) return@observe
            if (it.state != StateCode.CONNECTION_OK) {
                finish(0)
            }
        }

        viewModel.initMLD.observe(viewLifecycleOwner) {
            if (it) {
                updateDeviceFunc()
            }
        }
    }

    private fun updateDeviceFunc() {
        binding.btnTranslation.apply {
            if (viewModel.isSupportTranslation()) show() else gone()
        }
        binding.btnFileTransfer.apply {
            if (viewModel.isSupportFileTransfer()) show() else gone()
        }
        binding.btnReadFile.apply {
            if (viewModel.isSupportFileTransfer()) show() else gone()
        }
        binding.btnReplaceTone.apply {
            if (viewModel.isSupportReplaceTone()) show() else gone()
        }
        binding.btnStreamingCtrl.apply {
            if (viewModel.isSupportStreamingTransfer()) show() else gone()
        }
        binding.btnPushStreaming.apply {
            if (viewModel.isSupportStreamingTransfer()) show() else gone()
        }
    }

    private fun goToTranslation() {
        CommonActivity.startCommonActivity(
            requireContext(),
            TranslationFragment::class.java.canonicalName,
            bundleOf(Pair(HomeConstant.KEY_DEVICE, viewModel.device))
        )
    }

    private fun goToFileTransfer() {
        CommonActivity.startCommonActivity(
            requireContext(),
            FileTransferFragment::class.java.canonicalName,
            bundleOf(Pair(HomeConstant.KEY_DEVICE, viewModel.device))
        )
    }

    private fun goToReadFile() {
        CommonActivity.startCommonActivity(
            requireContext(),
            ReadFileFragment::class.java.canonicalName,
            bundleOf(Pair(HomeConstant.KEY_DEVICE, viewModel.device))
        )
    }

    private fun goToReplaceTone() {
        CommonActivity.startCommonActivity(
            requireContext(),
            ReplaceToneFragment::class.java.canonicalName,
            bundleOf(Pair(HomeConstant.KEY_DEVICE, viewModel.device))
        )
    }

    private fun goToStreamingCtrl() {
        StreamingFeature.openCtrl(requireContext(), viewModel.device)
    }

    private fun goToPushStreaming() {
        StreamingFeature.openPush(requireContext(), viewModel.device)
    }

    private fun goToScanQrCode() {
        if (!PermissionUtils.hasSelfPermissions(requireContext(), Manifest.permission.CAMERA)) {
            showPermissionTipsDialog(getString(R.string.camera_permission_desc))
            onCameraPermissionGrantWithPermissionCheck()
            return
        }
        scanQrCodeLauncher.launch(Intent(requireContext(), QRCodeScanActivity::class.java))
    }

    private fun showTipsDialog(content: String) {
        TipsDialog.Builder()
            .title(getString(R.string.tips))
            .content(content)
            .cancelBtn(getString(R.string.local_testing)) { dialog, _ ->
                dialog.dismiss()
                viewModel.enableUseTranslationDataTest()
                tryToEnterTranslate()
            }
            .confirmBtn { dialog, _ ->
                dialog.dismiss()
                goToScanQrCode()
            }.build().show(childFragmentManager, TipsDialog::class.simpleName)
    }

    private fun tryToEnterTranslate() {
        if (!viewModel.isUseTranslationDataTest()) {
            val authMessage = viewModel.getAiAuthMessage()
            if (authMessage == null || !authMessage.isValid()) {
                val content =
                    if (null == authMessage) getString(R.string.missing_translation_auth_msg)
                    else getString(R.string.translation_auth_msg_expired)
                showTipsDialog(content)
                return
            }
        }
        goToTranslation()
    }
}