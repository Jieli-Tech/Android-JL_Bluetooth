package com.jieli.bt.sdk.ui.function.file_transfer

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModelProvider
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.data.constant.HomeConstant
import com.jieli.bt.sdk.data.resource.ResourceInfo
import com.jieli.bt.sdk.data.result.StateResult
import com.jieli.bt.sdk.databinding.FragmentFileTransferBinding
import com.jieli.bt.sdk.ui.base.BaseFragment
import com.jieli.bt.sdk.ui.common.CommonActivity
import com.jieli.bt.sdk.ui.common.SelectFileAdapter
import com.jieli.bt.sdk.ui.widget.dialog.TipsDialog
import com.jieli.bt.sdk.ui.widget.dialog.TransferFileDialog
import com.jieli.bt.sdk.util.FileUtil
import com.jieli.bt.sdk.util.getView
import com.jieli.filebrowse.bean.SDCardBean
import permissions.dispatcher.NeedsPermission
import permissions.dispatcher.OnPermissionDenied
import permissions.dispatcher.OnShowRationale
import permissions.dispatcher.PermissionRequest
import permissions.dispatcher.PermissionUtils
import permissions.dispatcher.RuntimePermissions

/**
 * @author zqjasonZhong
 * @since 2025/5/12
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 文件传输界面
 */
@RuntimePermissions
class FileTransferFragment : BaseFragment() {

    companion object {
        fun newInstance() = FileTransferFragment()

        fun convertStorageTypeList(
            context: Context,
            storages: List<SDCardBean>
        ): MutableList<String> {
            val list = mutableListOf<String>()
            for (storage in storages) {
                val resId = when (storage.index) {
                    SDCardBean.INDEX_USB -> R.string.storage_usb
                    SDCardBean.INDEX_SD0 -> R.string.storage_sd0
                    SDCardBean.INDEX_SD1 -> R.string.storage_sd1
                    SDCardBean.INDEX_FLASH -> R.string.storage_flash
                    SDCardBean.INDEX_LINE_IN -> R.string.storage_line_in
                    SDCardBean.INDEX_FLASH2 -> R.string.storage_flash2
                    SDCardBean.INDEX_FLASH3 -> R.string.storage_flash3
                    SDCardBean.INDEX_RESERVED_AREA -> R.string.storage_reserved_area
                    else -> 0
                }
                if (resId == 0) continue
                list.add(context.getString(resId))
            }
            return list
        }

        fun storageTypeToIndex(context: Context, storageType: String): Int {
            return when (storageType) {
                context.getString(R.string.storage_usb) -> SDCardBean.INDEX_USB
                context.getString(R.string.storage_sd0) -> SDCardBean.INDEX_SD0
                context.getString(R.string.storage_sd1) -> SDCardBean.INDEX_SD1
                context.getString(R.string.storage_flash) -> SDCardBean.INDEX_FLASH
                context.getString(R.string.storage_line_in) -> SDCardBean.INDEX_LINE_IN
                context.getString(R.string.storage_flash2) -> SDCardBean.INDEX_FLASH2
                context.getString(R.string.storage_flash3) -> SDCardBean.INDEX_FLASH3
                context.getString(R.string.storage_reserved_area) -> SDCardBean.INDEX_RESERVED_AREA
                else -> -1
            }
        }
    }

    private lateinit var binding: FragmentFileTransferBinding
    private lateinit var viewModel: FileTransferViewModel
    private lateinit var adapter: SelectFileAdapter
    private lateinit var indexAdapter: ArrayAdapter<String>

    private var transferFileDialog: TransferFileDialog? = null

    private val openFileLauncher: ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
            result.data?.data?.let { uri ->
                JL_Log.d(TAG, "openFileLauncher", "uri : $uri")
                val file =
                    FileUtil.copyFileFromUri(requireContext(), uri, viewModel.getFolderPath())
                JL_Log.i(TAG, "openFileLauncher", "file : $file")
                if (null == file || !file.exists() || !file.isFile) {
                    JL_Log.i(TAG, "openFileLauncher", "Invalid file : $file")
                    showTips(getString(R.string.invalid_file))
                    return@registerForActivityResult
                }
                viewModel.readFiles()
            }
        }


    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentFileTransferBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    @Suppress("DEPRECATION")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val device = arguments?.getParcelable(HomeConstant.KEY_DEVICE) as BluetoothDevice?
        if (device == null) {
            finish(0)
            return
        }
        viewModel = ViewModelProvider(
            this,
            FileTransferViewModel.Factory(device)
        )[FileTransferViewModel::class]
        initUI()
        addObserver()
        viewModel.readFiles()
        viewModel.syncStorageState()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        dismissTransferFileDialog()
    }

    private fun initUI() {
        if (requireActivity() is CommonActivity) {
            (requireActivity() as CommonActivity).customExit = {
                tryToExit()
                true
            }
        }

        binding.viewTopBar.tvTitle.text = getString(R.string.file_transfer)
        binding.viewTopBar.btnLeft.setOnClickListener {
            tryToExit()
        }

        adapter = SelectFileAdapter()
        adapter.setOnItemClickListener { _, _, position ->
            val item = adapter.getItem(position)
            if (adapter.isSelectItem(item)) {
                adapter.updateSelectItem(null)
                return@setOnItemClickListener
            }
            adapter.updateSelectItem(item)
        }
        adapter.setOnItemLongClickListener { _, _, position ->
            val item = adapter.getItem(position)
            if (adapter.isSelectItem(item)) return@setOnItemLongClickListener true
            TipsDialog.Builder()
                .content(getString(R.string.tips_delete_file, item.getName()))
                .cancelBtn { dialog, _ ->
                    dialog.dismiss()
                }
                .confirmBtn { dialog, _ ->
                    dialog.dismiss()
                    FileUtil.deleteFile(item.file)
                    viewModel.readFiles()
                }.build().show(childFragmentManager, "DeleteFileDialog")
            true
        }
        adapter.setEmptyView(requireContext().getView(R.layout.view_file_empty))
        binding.rvFileList.adapter = adapter

        indexAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_item)
        indexAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spStorageType.adapter = indexAdapter
        indexAdapter.add(getString(R.string.storage_unknown))

        binding.btnAddFile.setOnClickListener {
            tryToSelectFile()
        }
        binding.btnFileTransfer.setOnClickListener {
            val resource = adapter.selectFile
            if (null == resource) {
                showTips(getString(R.string.select_file_tips))
                return@setOnClickListener
            }
            val storageIndex =
                storageTypeToIndex(requireContext(), binding.spStorageType.selectedItem as String)
            if (storageIndex == -1) {
                showTips(getString(R.string.max_rename_count_tips))
                return@setOnClickListener
            }
            var maxRenameCount = getEditViewNumber(binding.etMaxRename)
            if (maxRenameCount == 0) {
                maxRenameCount = 30
            }
            viewModel.startFileTransfer(
                resource,
                storageIndex,
                maxRenameCount,
                binding.swShortNameUnicode.isChecked
            )
        }
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>,
        grantResults: IntArray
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

    private fun addObserver() {
        viewModel.deviceStateMLD.observe(viewLifecycleOwner) {
            if (!BluetoothUtil.deviceEquals(viewModel.device, it.device)) return@observe
            if (it.state != StateCode.CONNECTION_OK) {
                finish(0)
            }
        }
        viewModel.switchDeviceMLD.observe(viewLifecycleOwner) {
            if (BluetoothUtil.deviceEquals(viewModel.device, it)) return@observe
            finish(0)
        }
        viewModel.resourceListMLD.observe(viewLifecycleOwner) {
            if (!isFragmentValid) return@observe
            adapter.setList(it)
        }
        viewModel.onlineStoragesMLD.observe(viewLifecycleOwner) {
            if (!isFragmentValid) return@observe
            val list = convertStorageTypeList(requireContext(), it)
            indexAdapter.clear()
            indexAdapter.addAll(list)
            if (list.isEmpty()) {
                indexAdapter.add(getString(R.string.storage_unknown))
            }
            binding.spStorageType.setSelection(0)
        }
        viewModel.transferStateMLD.observe(viewLifecycleOwner) {
            updateTransferFileUI(it)
        }
    }

    private fun getEditViewNumber(et: EditText): Int {
        et.text.toString().trim().let { text ->
            try {
                if (text.isEmpty()) return 0
                return text.toInt()
            } catch (_: Exception) {

            }
        }
        return 0
    }

    private fun openFileChooser() {
        openFileLauncher.launch(Intent(Intent.ACTION_GET_CONTENT).apply {
            setType("*/*")
            addCategory(Intent.CATEGORY_OPENABLE)
        })
    }

    private fun tryToSelectFile() {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2 && !PermissionUtils.hasSelfPermissions(
                requireContext(),
                Manifest.permission.READ_EXTERNAL_STORAGE
            )
        ) {
            showPermissionTipsDialog(getString(R.string.read_storage_permission_tips))
            readStoragePermissionAllowWithPermissionCheck()
            return
        }
        openFileChooser()
    }

    private fun showTransferFileDialog(resourceInfo: ResourceInfo, progress: Int) {
        if (!isFragmentValid) return
        if (null == transferFileDialog) {
            transferFileDialog = TransferFileDialog
                .Builder(resourceInfo.getName())
                .setProgress(progress)
                .build()
        }
        if (transferFileDialog?.isShow == false) {
            transferFileDialog?.show(childFragmentManager, TransferFileDialog::class.simpleName)
        } else {
            transferFileDialog?.updateProgress(progress)
        }
    }

    private fun dismissTransferFileDialog() {
        if (!isFragmentValid) return
        if (transferFileDialog?.isShow == true) {
            transferFileDialog?.dismiss()
        }
        transferFileDialog = null
    }

    private fun updateTransferFileUI(state: StateResult<String>) {
        if (!isFragmentValid) return
        if (state.op != FileTransferViewModel.OP_TRANSFER_FILE) return
        when (state.state) {
            StateResult.STATE_WORKING -> {
                viewModel.transferResource?.let {
                    showTransferFileDialog(it, state.progress.toInt())
                }
            }

            StateResult.STATE_FINISH -> {
                dismissTransferFileDialog()
                if (state.isSuccess()) {
                    showTips(getString(R.string.transfer_success))
                } else {
                    showTips(
                        CommonUtil.formatString(
                            "%s%s\n%s : %s\n%s : %s",
                            getString(R.string.op_transfer_file), getString(R.string.op_failed),
                            getString(R.string.err_code), CommonUtil.formatInt(state.code),
                            getString(R.string.err_msg), state.message
                        )
                    )
                }
            }
        }
    }

    private fun tryToExit() {
        if (viewModel.isTransferring()) {
            showTips(getString(R.string.tips_transferring_file))
            return
        }
        finish()
    }
}