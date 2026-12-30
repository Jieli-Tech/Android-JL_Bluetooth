package com.jieli.bt.sdk.ui.function.file_transfer

import android.bluetooth.BluetoothDevice
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.data.constant.HomeConstant
import com.jieli.bt.sdk.data.resource.DeviceFile
import com.jieli.bt.sdk.data.result.StateResult
import com.jieli.bt.sdk.databinding.FragmentReadFileBinding
import com.jieli.bt.sdk.ui.base.BaseFragment
import com.jieli.bt.sdk.ui.common.CommonActivity
import com.jieli.bt.sdk.ui.widget.dialog.TipsDialog
import com.jieli.bt.sdk.ui.widget.dialog.TransferFileDialog
import com.jieli.bt.sdk.util.hide
import com.jieli.bt.sdk.util.show
import com.jieli.filebrowse.bean.Folder
import java.io.File


/**
 * ReadFileFragment
 *
 * @author zqjasonZhong
 * @since 2025/5/12
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 读取文件测试界面
 */
class ReadFileFragment : BaseFragment() {

    private lateinit var binding: FragmentReadFileBinding

    private lateinit var viewModel: FileTransferViewModel

    private lateinit var adapter: DeviceFileAdapter

    private lateinit var indexAdapter: ArrayAdapter<String>

    private var transferFileDialog: TransferFileDialog? = null

    private var tipsDialog: TipsDialog? = null

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentReadFileBinding.inflate(inflater, container, false).also {
            binding = it
            return binding.root
        }
    }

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
        binding.viewTopBar.tvTitle.text = getString(R.string.read_device_file)
        binding.viewTopBar.btnLeft.setOnClickListener {
            tryToExit()
        }

        binding.btnReturn.setOnClickListener {
            val storageIndex = getCurrentStorageIndex()
            if (storageIndex == -1) return@setOnClickListener
            viewModel.rollback(storageIndex)
        }

        indexAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_item)
        indexAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spinnerStorage.adapter = indexAdapter
        binding.spinnerStorage.onItemSelectedListener =
            object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long
                ) {
                    val item = indexAdapter.getItem(position) ?: return
                    val storageIndex =
                        FileTransferFragment.storageTypeToIndex(requireContext(), item)
                    if (storageIndex == -1) return
                    viewModel.listFiles(storageIndex, 1)
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {

                }
            }
        indexAdapter.add(getString(R.string.storage_unknown))

        adapter = DeviceFileAdapter()
        adapter.setOnItemClickListener { _, _, position ->
            val item = adapter.getItem(position)
            if (item.file.isFile) return@setOnItemClickListener
            viewModel.listFiles(item) //进入下一层
        }
        adapter.setOnItemChildClickListener { _, view, position ->
            val item = adapter.getItem(position)
            if (!item.file.isFile) return@setOnItemChildClickListener
            val viewId = view.id
            when (viewId) {
                R.id.btn_download -> {
                    if (item.isFileDownloaded()) return@setOnItemChildClickListener
                    viewModel.readFileByCluster(item)
                }

                R.id.btn_remove -> {
                    if (item.isFileDownloaded()) {
                        val localFile = File(item.getLocalPath())
                        if (localFile.exists()) {
                            localFile.delete()
                            adapter.notifyItemChanged(position)
                        }
                        return@setOnItemChildClickListener
                    }
                    viewModel.deleteDeviceFile(item)
                }
            }
        }

        adapter.loadMoreModule.setOnLoadMoreListener {
            val storageIndex = getCurrentStorageIndex()
            if (storageIndex == -1) return@setOnLoadMoreListener
            viewModel.listFiles(storageIndex) //加载当前文件夹下的更多文件
        }
        adapter.loadMoreModule.isAutoLoadMore = false
        adapter.loadMoreModule.isEnableLoadMoreIfNotFullPage = false

        binding.rvDeviceFile.layoutManager = LinearLayoutManager(requireActivity())
        binding.rvDeviceFile.adapter = adapter

    }

    private fun addObserver() {
        viewModel.deviceStateMLD.observe(viewLifecycleOwner) { connection ->
            connection?.let {
                if (BluetoothUtil.deviceEquals(it.device, viewModel.device)
                    && it.state != StateCode.CONNECTION_OK
                ) {
                    finish()
                }
            }
        }
        viewModel.switchDeviceMLD.observe(viewLifecycleOwner) {
            if (BluetoothUtil.deviceEquals(viewModel.device, it)) return@observe
            finish()
        }
        viewModel.opResultMLD.observe(viewLifecycleOwner) {
            if (null == it) return@observe
            if (!it.isSuccess()) {
                val op = when (it.op) {
                    FileTransferViewModel.OP_SYNC_STORAGE_STATE -> getString(R.string.op_sync_storage_status)
                    FileTransferViewModel.OP_CANCEL_FILE_TRANSFER -> getString(R.string.op_cancel_file_transfer)
                    FileTransferViewModel.OP_DELETE_FILE -> getString(R.string.op_delete_device_file)
                    else -> ""
                }
                if (op.isEmpty()) return@observe
                showTips(
                    CommonUtil.formatString(
                        "%s%s\n%s : %s\n%s : %s",
                        op, getString(R.string.op_failed),
                        getString(R.string.err_code), CommonUtil.formatInt(it.code),
                        getString(R.string.err_msg), it.message
                    )
                )
            }
        }
        viewModel.onlineStoragesMLD.observe(viewLifecycleOwner) { storages ->
            if (!isFragmentValid) return@observe
            val list = FileTransferFragment.convertStorageTypeList(requireContext(), storages)
            indexAdapter.clear()
            indexAdapter.addAll(list)
            if (list.isEmpty()) {
                indexAdapter.add(getString(R.string.storage_unknown))
            }
            binding.spinnerStorage.setSelection(0)
        }
        viewModel.transferStateMLD.observe(viewLifecycleOwner) {
            updateReadFileUI(it)
        }
        viewModel.listDeviceFileMLD.observe(viewLifecycleOwner) {
            if (!isFragmentValid) return@observe
            when (it.state) {
                StateResult.STATE_WORKING -> {
                    showLoading(getString(R.string.tips_browsing_file))
                }

                StateResult.STATE_FINISH -> {
                    dismissLoading()
                    if (!it.isSuccess()) { //浏览设备文件失败
                        showTipsDialog(
                            CommonUtil.formatString(
                                "%s%s",
                                getString(R.string.op_list_device_file),
                                getString(R.string.op_failed)
                            ),
                            CommonUtil.formatString(
                                "%s : %s\n%s : %s",
                                getString(R.string.err_code), CommonUtil.formatInt(it.code),
                                getString(R.string.err_msg), it.message
                            )
                        )
                        adapter.loadMoreModule.loadMoreFail()
                        return@observe
                    }
                    val browseResult = it.data ?: return@observe
                    JL_Log.d(
                        TAG,
                        "listDeviceFileMLD",
                        "[STATE_FINISH] browseResult : $browseResult"
                    )
                    updateFolderPath(browseResult.parent)
                    val files = browseResult.fileList
                    val deviceFiles = mutableListOf<DeviceFile>()
                    for (file in files) {
                        deviceFiles.add(DeviceFile(viewModel.getMac(), file))
                    }
                    if (browseResult.offset <= 1) {
                        adapter.setList(deviceFiles)
                    } else {
                        adapter.addData(deviceFiles)
                    }
                    if (browseResult.isEnd) {
                        adapter.loadMoreModule.loadMoreEnd()
                    } else {
                        adapter.loadMoreModule.loadMoreComplete()
                    }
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

    private fun getCurrentStorageIndex(): Int {
        val item = binding.spinnerStorage.selectedItem as String? ?: return -1
        return FileTransferFragment.storageTypeToIndex(requireContext(), item)
    }

    private fun showTransferFileDialog(deviceFile: DeviceFile, progress: Int) {
        if (!isFragmentValid) return
        if (null == transferFileDialog) {
            transferFileDialog = TransferFileDialog
                .Builder(deviceFile.file.name)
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

    private fun updateReadFileUI(state: StateResult<String>) {
        if (!isFragmentValid) return
        if (state.op != FileTransferViewModel.OP_READ_FILE_BY_CLUSTER) return
        when (state.state) {
            StateResult.STATE_WORKING -> {
                viewModel.readFileResource?.let {
                    showTransferFileDialog(it, state.progress.toInt())
                }
            }

            StateResult.STATE_FINISH -> {
                dismissTransferFileDialog()
                if (!state.isSuccess()) {
                    showTipsDialog(
                        CommonUtil.formatString(
                            "%s%s",
                            getString(R.string.op_read_device_file), getString(R.string.op_failed)
                        ),
                        CommonUtil.formatString(
                            "%s : %s\n%s : %s",
                            getString(R.string.err_code), CommonUtil.formatInt(state.code),
                            getString(R.string.err_msg), state.message
                        )
                    )
                    return
                }
                showTips(getString(R.string.transfer_success))
                adapter.notifyDataSetChanged()
            }
        }
    }

    private fun updateFolderPath(folder: Folder?) {
        if (null == folder || !isFragmentValid) return
        binding.tvFolderPath.text = folder.path
        if (folder.isRootFolder) {
            binding.btnReturn.hide()
        } else {
            binding.btnReturn.show()
        }
    }

    private fun showTipsDialog(title: String, tips: String) {
        if (!isFragmentValid) return
        if (null == tipsDialog) {
            tipsDialog = TipsDialog.Builder()
                .title(title)
                .content(tips)
                .confirmBtn { _, _ ->
                    dismissTipsDialog()
                }.apply {
                    cancelable = false
                }.build()
        }
        tipsDialog?.let {
            if (!it.isShow) {
                it.show(childFragmentManager, TipsDialog::class.simpleName)
            } else {
                if (it.builder is TipsDialog.Builder) {
                    it.builder.title(title)
                        .content(tips)
                }
                it.refreshUI()
            }
        }
    }

    private fun dismissTipsDialog() {
        if (!isFragmentValid) return
        if (tipsDialog?.isShow == true) {
            tipsDialog?.dismiss()
        }
        tipsDialog = null
    }
}