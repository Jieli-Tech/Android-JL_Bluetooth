package com.jieli.bt.sdk.ui.function.file_transfer

import android.bluetooth.BluetoothDevice
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.jieli.bluetooth.bean.device.status.DevStorageInfo
import com.jieli.bluetooth.bean.file.BrowseResult
import com.jieli.bluetooth.bean.file.op.CreateFileParam
import com.jieli.bluetooth.bean.file.op.DeleteFileByClusterParam
import com.jieli.bluetooth.bean.file.op.ReadFileByClusterParam
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.impl.rcsp.file.FileOpImpl
import com.jieli.bluetooth.interfaces.rcsp.callback.OnFlowStateCallback
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspEventListener
import com.jieli.bluetooth.interfaces.rcsp.callback.OnTaskStateListener
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.CHexConver
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.data.constant.HomeConstant
import com.jieli.bt.sdk.data.resource.DeviceFile
import com.jieli.bt.sdk.data.resource.ResourceInfo
import com.jieli.bt.sdk.data.result.OpResult
import com.jieli.bt.sdk.data.result.StateResult
import com.jieli.bt.sdk.ui.base.BluetoothViewModel
import com.jieli.bt.sdk.util.FileUtil
import com.jieli.filebrowse.bean.FileStruct
import com.jieli.filebrowse.bean.Folder
import com.jieli.filebrowse.bean.SDCardBean
import com.jieli.filebrowse.interfaces.DeleteCallback
import java.io.File

/**
 * FileTransferViewModel
 *
 * @author zqjasonZhong
 * @since 2025/5/12
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 文件传输功能逻辑实现
 */
class FileTransferViewModel(val device: BluetoothDevice) : BluetoothViewModel() {

    companion object {

        const val OP_SYNC_STORAGE_STATE = 0x3001
        const val OP_TRANSFER_FILE = 0x3002
        const val OP_CANCEL_FILE_TRANSFER = 0x3003

        const val OP_LIST_FILES = 0x3004
        const val OP_READ_FILE_BY_CLUSTER = 0x3005
        const val OP_DELETE_FILE = 0x3006


        private const val PAGE_NUMBER = 15
    }

    /**
     * 文件操作对象
     */
    private val fileOp = FileOpImpl(rcspController.rcspOp)

    /**
     * 资源列表回调
     */
    val resourceListMLD = MutableLiveData<List<ResourceInfo>>()

    /**
     * 在线存储器列表回调
     */
    val onlineStoragesMLD = MutableLiveData<List<SDCardBean>>()

    /**
     * 传输状态回调
     */
    val transferStateMLD = MutableLiveData<StateResult<String>>()

    /**
     * 浏览设备文件列表回调
     */
    val listDeviceFileMLD = MutableLiveData<StateResult<BrowseResult>>()

    var transferResource: ResourceInfo? = null
        private set

    var readFileResource: DeviceFile? = null
        private set

    private val onRcspEventListener = object : OnRcspEventListener() {

        override fun onDevStorageInfoChange(
            device: BluetoothDevice?,
            storageInfo: DevStorageInfo?
        ) {
            if (!BluetoothUtil.deviceEquals(this@FileTransferViewModel.device, device)) return
            storageInfo?.let {
                val onlineStorages = mutableListOf<SDCardBean>()
                for (state in it.storageStates) {
                    if (state.isOnline) {
                        onlineStorages.add(state)
                    }
                }
                onlineStoragesMLD.postValue(onlineStorages)
            }
        }
    }

    init {
        rcspController.registerOnRcspEventListener(onRcspEventListener)
    }

    override fun release() {
        rcspController.unregisterOnRcspEventListener(onRcspEventListener)
        fileOp.destroy()
        super.release()
    }

    fun getMac(): String = getMac(device)

    fun getFolderPath(): String = FileUtil.createFilePath(getContext(), HomeConstant.DIR_DOWNLOAD)

    fun readFiles() {
        resourceListMLD.postValue(listFiles(getFolderPath(), mutableListOf()))
    }

    fun isTransferring(): Boolean = fileOp.isFileOperating(device)

    fun getOnlineStorages(): List<SDCardBean> = fileOp.onlineStorage

    fun syncStorageState(isForce: Boolean = false) {
        val onlineStorages = getOnlineStorages()
        if (!isForce && onlineStorages.isEmpty()) {
            rcspController.getDevStorageInfo(device, BooleanOpResult(OP_SYNC_STORAGE_STATE))
            return
        }
        onlineStoragesMLD.postValue(onlineStorages)
    }

    fun startFileTransfer(
        resourceInfo: ResourceInfo, storageIndex: Int, maxRenameCount: Int = 30,
        isUseOther: Boolean = false
    ) {
        val storage = findStorageByIndex(storageIndex)
        if (null == storage) {
            transferStateMLD.postValue(
                StateResult(
                    OP_TRANSFER_FILE, StateResult.STATE_FINISH,
                    ErrorCode.SUB_ERR_PARAMETER,
                    "Not found storage. storage index : $storageIndex"
                )
            )
            return
        }
        transferResource = resourceInfo
        val param = CreateFileParam(device, resourceInfo.file, storage).apply {
            maxRenameNum = maxRenameCount
            isOtherEncode = isUseOther
        }
        fileOp.createBigFile(param, TransferTaskListener(OP_TRANSFER_FILE, resourceInfo.path))
    }

    fun cancelFileTransfer() {
        fileOp.cancelBigFileTransfer(device, 0, BooleanOpResult(OP_CANCEL_FILE_TRANSFER))
    }

    fun listFiles(storageIndex: Int, offset: Int = 0) {
        val storage = findStorageByIndex(storageIndex)
        if (null == storage) {
            listDeviceFileMLD.postValue(
                StateResult(
                    OP_LIST_FILES, StateResult.STATE_FINISH, ErrorCode.SUB_ERR_PARAMETER,
                    "Not found storage. storage index : $storageIndex"
                )
            )
            return
        }
        var folder = fileOp.getCurrentFolder(storage)
        if (null == folder) {
            folder = com.jieli.filebrowse.bean.File.createRootFolder(storageIndex)
        }
        val requestOffset = if (offset == 0) folder.childCount + 1 else offset
        fileOp.listFiles(device, folder, requestOffset, PAGE_NUMBER, ListFileCallback())
    }

    fun listFiles(deviceFile: DeviceFile) {
        val storage = findStorageByIndex(CHexConver.byteToInt(deviceFile.file.devIndex))
        if (null == storage) {
            listDeviceFileMLD.postValue(
                StateResult(
                    OP_LIST_FILES, StateResult.STATE_FINISH, ErrorCode.SUB_ERR_PARAMETER,
                    "Not found storage. storage index : ${deviceFile.file.devIndex}"
                )
            )
            return
        }
        if (deviceFile.file.isFile) {
            listDeviceFileMLD.postValue(
                StateResult(
                    OP_LIST_FILES, StateResult.STATE_FINISH, ErrorCode.SUB_ERR_PARAMETER,
                    "Unable to browse file types. $deviceFile"
                )
            )
            return
        }
        val folder = deviceFile.file as Folder
        fileOp.listFiles(
            device, folder, folder.childCount + 1, PAGE_NUMBER, ListFileCallback()
        )
    }

    fun rollback(storageIndex: Int) {
        val storage = findStorageByIndex(storageIndex)
        if (null == storage) {
            listDeviceFileMLD.postValue(
                StateResult(
                    OP_LIST_FILES, StateResult.STATE_FINISH, ErrorCode.SUB_ERR_PARAMETER,
                    "Not found storage. storage index : $storageIndex"
                )
            )
            return
        }
        val folder = fileOp.getCurrentFolder(storage)
        if (null == folder) {
            listDeviceFileMLD.postValue(
                StateResult(
                    OP_LIST_FILES, StateResult.STATE_FINISH, ErrorCode.SUB_ERR_PARAMETER,
                    "Not found folder. storage index : $storageIndex"
                )
            )
            return
        }
        val target = folder.parent
        if (null == target) {
            listDeviceFileMLD.postValue(
                StateResult(
                    OP_LIST_FILES, StateResult.STATE_FINISH, ErrorCode.SUB_ERR_PARAMETER,
                    "It's root folder. storage index : $storageIndex"
                )
            )
            return
        }
        fileOp.listFiles(device, target, 1, PAGE_NUMBER, ListFileCallback())
    }

    fun readFileByCluster(deviceFile: DeviceFile) {
        val storage = findStorageByIndex(CHexConver.byteToInt(deviceFile.file.devIndex))
        if (null == storage) {
            transferStateMLD.postValue(
                StateResult(
                    OP_READ_FILE_BY_CLUSTER, StateResult.STATE_FINISH,
                    ErrorCode.SUB_ERR_PARAMETER,
                    "Not found storage. storage index : ${deviceFile.file.devIndex}"
                )
            )
            return
        }
        readFileResource = deviceFile
        val outputPath = deviceFile.getLocalPath()
        val param = ReadFileByClusterParam(
            device,
            storage.devHandler,
            0,
            deviceFile.file.cluster,
            outputPath
        )
        JL_Log.d(tag, "readFileByCluster", "deviceFile : $deviceFile,\nparam : $param")
        fileOp.readBigFile(param, TransferTaskListener(OP_READ_FILE_BY_CLUSTER, outputPath))
    }

    fun deleteDeviceFile(deviceFile: DeviceFile) {
        if (deviceFile.isFileDownloaded()) {
            val localFile = File(deviceFile.getLocalPath())
            if (localFile.exists()) {
                localFile.delete()
            }
        }
        val param = DeleteFileByClusterParam(device, deviceFile.file)
        fileOp.deleteFile(param, object : DeleteCallback {
            override fun onSuccess(fileStruct: FileStruct?) {
                opResultMLD.postValue(OpResult(OP_DELETE_FILE, 0, data = fileStruct))
            }

            override fun onError(
                code: Int,
                fileStruct: FileStruct?
            ) {
                opResultMLD.postValue(
                    OpResult(
                        OP_DELETE_FILE,
                        code,
                        ErrorCode.code2Msg(code),
                        fileStruct
                    )
                )
            }

            override fun onFinish() {

            }
        })
    }

    private fun findStorageByIndex(index: Int): SDCardBean? {
        val onlineStorages = getOnlineStorages()
        if (onlineStorages.isEmpty()) return null
        for (state in onlineStorages) {
            if (state.index == index) {
                return state
            }
        }
        return null
    }

    private fun listFiles(path: String, list: MutableList<ResourceInfo>): List<ResourceInfo> {
        val parent = File(path)
        if (!parent.exists()) return list
        if (parent.isFile) {
            list.add(ResourceInfo(parent.path))
            return list
        }
        parent.listFiles()?.forEach {
            if (it.isFile) {
                list.add(ResourceInfo(it.path))
            } else {
                listFiles(it.path, list)
            }
        }
        return list
    }

    @Suppress("UNCHECKED_CAST")
    class Factory(private val device: BluetoothDevice) : ViewModelProvider.Factory {

        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return FileTransferViewModel(device) as T
        }
    }

    private inner class TransferTaskListener(val op: Int, val path: String?) :
        OnTaskStateListener {
        override fun onStart() {
            transferStateMLD.postValue(
                StateResult(op, StateResult.STATE_WORKING, 0)
            )
        }

        override fun onProgress(progress: Int) {
            transferStateMLD.value = StateResult<String>(op, StateResult.STATE_WORKING, 0).apply {
                this.progress = progress.toFloat()
            }
        }

        override fun onStop() {
            resetParam()
            transferStateMLD.postValue(
                StateResult(op, StateResult.STATE_FINISH, 0, "Success", data = path)
            )
        }

        override fun onCancel(reason: Int) {
            resetParam()
            transferStateMLD.postValue(
                StateResult(
                    op, StateResult.STATE_FINISH,
                    ErrorCode.SUB_ERR_OPERATION_CANCEL,
                    ErrorCode.code2Msg(ErrorCode.SUB_ERR_OPERATION_CANCEL)
                )
            )
        }

        override fun onError(code: Int, message: String?) {
            resetParam()
            transferStateMLD.postValue(
                StateResult(
                    op, StateResult.STATE_FINISH,
                    code, message ?: "Unknown"
                )
            )
        }

        private fun resetParam() {
            if (op == OP_TRANSFER_FILE) {
                transferResource = null
            } else if (op == OP_READ_FILE_BY_CLUSTER) {
                readFileResource = null
            }
        }
    }

    private inner class ListFileCallback() : OnFlowStateCallback<BrowseResult> {
        override fun onStart(device: BluetoothDevice?) {
            listDeviceFileMLD.postValue(StateResult(OP_LIST_FILES, StateResult.STATE_WORKING, 0))
        }

        override fun onProgress(
            device: BluetoothDevice?,
            progress: Int
        ) {
            listDeviceFileMLD.value = StateResult<BrowseResult>(
                OP_LIST_FILES,
                StateResult.STATE_WORKING,
                0
            ).apply {
                this.progress = progress.toFloat()
            }
        }

        override fun onStop(
            device: BluetoothDevice?,
            result: BrowseResult?
        ) {
            listDeviceFileMLD.postValue(
                StateResult(
                    OP_LIST_FILES,
                    StateResult.STATE_FINISH,
                    0, data = result
                )
            )
        }

        override fun onError(
            device: BluetoothDevice?,
            code: Int,
            message: String?
        ) {
            listDeviceFileMLD.postValue(
                StateResult(
                    OP_LIST_FILES,
                    StateResult.STATE_FINISH,
                    code, message ?: ""
                )
            )
        }
    }
}