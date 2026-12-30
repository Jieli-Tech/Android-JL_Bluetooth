package com.jieli.bt.sdk.ui.function.replace_tone

import android.bluetooth.BluetoothDevice
import android.content.Context
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.bean.tone.ToneBlockInfo
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.impl.rcsp.tone.ReplaceToneOpImpl
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback
import com.jieli.bluetooth.interfaces.rcsp.tone.OnToneStateCallback
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.data.constant.HomeConstant
import com.jieli.bt.sdk.data.result.OpResult
import com.jieli.bt.sdk.data.result.StateResult
import com.jieli.bt.sdk.data.tone.ToneFile
import com.jieli.bt.sdk.tool.configure.ConfigurationKit
import com.jieli.bt.sdk.ui.base.BluetoothViewModel
import com.jieli.bt.sdk.util.FileUtil
import com.jieli.filebrowse.bean.SDCardBean
import com.jieli.lib.pack.PackResFormat
import com.jieli.lib.pack.model.ResourceInfo
import com.jieli.lib.pack.model.ResourceInfoList
import com.jieli.lib.wts.WtsEncode
import com.jieli.lib.wts.model.EncodeParam
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * ReplaceToneViewModel
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 替换提示音文件逻辑实现
 * @since 2024/1/25
 */
class ReplaceToneViewModel(val device: BluetoothDevice) : BluetoothViewModel() {

    companion object {

        const val OP_SYNC_RESOURCE = 0x4000

        const val OP_READ_TONE_BLOCK_INFO = 0x4001

        const val OP_REPLACE_TONE = 0x4002
    }

    /**
     * 替换文件功能实现
     */
    private val mReplaceToneOp: ReplaceToneOpImpl = ReplaceToneOpImpl(rcspController.rcspOp, device)
        /*ReplaceToneOpImpl.instance(rcspController.getRcspOp())*/

    /**
     * 打包算法操作类
     */
    private val mPackResFormat: PackResFormat = PackResFormat()

    /**
     * WTS转码操作类
     */
    private val mWtsEncode: WtsEncode = WtsEncode.getInstance()

    /**
     * 操作线程
     */
    private val mThreadTool: ExecutorService = Executors.newSingleThreadExecutor()

    /**
     * 初始化结果回调
     */
    private val _initMLD: MutableLiveData<OpResult<Boolean>> = MutableLiveData<OpResult<Boolean>>()

    val initMLD: LiveData<OpResult<Boolean>> = _initMLD

    /**
     * 同步资源结果回调
     */
    private val _syncResMLD: MutableLiveData<StateResult<Boolean>> =
        MutableLiveData<StateResult<Boolean>>()

    val syncResMLD: LiveData<StateResult<Boolean>> = _syncResMLD

    /**
     * 读取提示音区域信息回调
     */
    private val _toneBlockInfoMLD: MutableLiveData<OpResult<ToneBlockInfo>> =
        MutableLiveData<OpResult<ToneBlockInfo>>()

    val toneBlockInfoMLD: LiveData<OpResult<ToneBlockInfo>> = _toneBlockInfoMLD

    /**
     * 替换文件结果回调
     */
    private val _replaceStateMLD: MutableLiveData<StateResult<Boolean>> =
        MutableLiveData<StateResult<Boolean>>()

    val replaceStateMLD: LiveData<StateResult<Boolean>> = _replaceStateMLD

    init {
        val code =
            if (mReplaceToneOp.isSupportReplaceTone()) ErrorCode.ERR_NONE else ErrorCode.SUB_ERR_UNSUPPORTED_FUNCTION
        _initMLD.postValue(
            OpResult<Boolean>(0, code, ErrorCode.code2Msg(code), code == ErrorCode.ERR_NONE)
        )
    }

    val isReplacing: Boolean
        get() = mReplaceToneOp.isReplacing

    fun syncResource(context: Context) {
        if (syncResMLD.value?.state == StateResult.STATE_WORKING) {
            return
        }
        if (!ConfigurationKit.getInstance().isNeedUpdateToneFile(context)) {
            return
        }
        _syncResMLD.postValue(StateResult(OP_SYNC_RESOURCE, StateResult.STATE_WORKING, 0))
        asyncRun {
            val dirArray = arrayOf(HomeConstant.DIR_TONE)
            for (dirName in dirArray) {
                val dirFile = File(FileUtil.createFilePath(context, dirName))
                if (dirFile.exists()) {
                    FileUtil.deleteFile(dirFile)
                }
                FileUtil.copyAssets(context, dirName, dirFile.path)
            }
            ConfigurationKit.getInstance().updateUpdateToneFileVersion(context)
            _syncResMLD.postValue(
                StateResult<Boolean>(OP_SYNC_RESOURCE, StateResult.STATE_FINISH, 0, data = true)
            )
        }
    }

    val toneBlockInfo: ToneBlockInfo?
        get() {
            val result = _toneBlockInfoMLD.value
            if (null == result || !result.isSuccess()) return null
            return result.data
        }

    fun readToneBlockInfo() {
        mReplaceToneOp.requestToneBlockInfo(object : OnRcspActionCallback<ToneBlockInfo> {
            override fun onSuccess(device: BluetoothDevice?, message: ToneBlockInfo) {
                _toneBlockInfoMLD.postValue(
                    OpResult(OP_READ_TONE_BLOCK_INFO, OpResult.RES_SUCCESS, data = message)
                )
            }

            override fun onError(device: BluetoothDevice?, error: BaseError?) {
                error?.let {
                    _toneBlockInfoMLD.postValue(
                        OpResult(
                            OP_READ_TONE_BLOCK_INFO,
                            it.subCode,
                            it.message
                        )
                    )
                }
            }
        })
    }

    fun replaceToneFile(files: MutableList<ToneFile>, isBold: Boolean) {
        if (_replaceStateMLD.value?.state == StateResult.STATE_WORKING
        ) {
            return
        }
        _replaceStateMLD.postValue(
            StateResult(OP_REPLACE_TONE, StateResult.STATE_WORKING, 0)
        )
        fileToWts(files, isBold)
    }

    override fun release() {
        if (!mThreadTool.isShutdown) {
            mThreadTool.shutdownNow()
        }
        mPackResFormat.destroy()
        mReplaceToneOp.destroy()
        super.release()
    }

    private fun asyncRun(runnable: Runnable?) {
        if (null == runnable || mThreadTool.isShutdown) return
        mThreadTool.submit(runnable)
    }

    //文件转码
    private fun fileToWts(files: MutableList<ToneFile>, isBold: Boolean) {
        asyncRun {
            val dirPath: String =
                FileUtil.createFilePath(getContext(), HomeConstant.DIR_TONE, HomeConstant.DIR_WTS)
            for (file in files) {
                val outFilePath =
                    dirPath + File.separator + FileUtil.getNameNoSuffix(file.name) + ".wts"
                val ret: Int =
                    mWtsEncode.pcmToWts(EncodeParam(file.file?.path, outFilePath))
                if (ret < 0) {
                    _replaceStateMLD.postValue(
                        StateResult(
                            OP_REPLACE_TONE, StateResult.STATE_FINISH, ret,
                            "WTS transcoding failed. File name: $file.name."
                        )
                    )
                    return@asyncRun
                }
                file.wtsFile = File(outFilePath)
            }
            val blockInfo: ToneBlockInfo? = this.toneBlockInfo
            if (null == blockInfo) {
                _replaceStateMLD.postValue(
                    StateResult(
                        OP_REPLACE_TONE, StateResult.STATE_FINISH, ErrorCode.SUB_ERR_PARAMETER,
                        getContext().getString(R.string.missing_block_info)
                    )
                )
                return@asyncRun
            }
            val packetFilePath = packWtsFiles(files, blockInfo)
            val packetFile = File(packetFilePath)
            if (!packetFile.exists() || !packetFile.isFile()) {
                return@asyncRun
            }
            replaceTone(packetFile, isBold)
        }
    }

    //文件打包
    private fun packWtsFiles(files: MutableList<ToneFile>, blockInfo: ToneBlockInfo): String {
        val resourceInfos: MutableList<ResourceInfo> = ArrayList()
        for (tone in files) {
            val wtsFile: File = tone.wtsFile ?: continue
            val data = readDataByFile(wtsFile)
            resourceInfos.add(
                ResourceInfo(wtsFile.name, tone.nickname, wtsFile.path, data)
            )
        }
        val resourceInfoList = ResourceInfoList()
        resourceInfoList.list = resourceInfos
        val packetName: String? = blockInfo.fileName
        val packetData: ByteArray? = mPackResFormat.packResource(resourceInfoList, packetName)
        if (packetData == null || packetData.isEmpty()) {
            _replaceStateMLD.postValue(
                StateResult(
                    OP_REPLACE_TONE, StateResult.STATE_FINISH, ErrorCode.SUB_ERR_PARSE_DATA,
                    "Packaging failed. Package name: ${packetName}."
                )
            )
            return ""
        }
        val dirPath: String = FileUtil.createFilePath(
            getContext(), HomeConstant.DIR_TONE, HomeConstant.DIR_OUTPUT
        )
        val outputFilePath = dirPath + File.separator + "tone.cfg"
        val outputFile = File(outputFilePath)
        if (outputFile.exists() && outputFile.isFile()) {
            outputFile.delete()
        }
        if (FileUtil.bytesToFile(packetData, outputFilePath)) {
            return outputFilePath
        }
        //保存文件失败
        _replaceStateMLD.postValue(
            StateResult(
                OP_REPLACE_TONE, StateResult.STATE_FINISH, ErrorCode.SUB_ERR_PARSE_DATA,
                "Failed to save package file. Output File Path: ${outputFilePath}."
            )
        )
        return ""
    }

    //替换文件
    private fun replaceTone(file: File, isBold: Boolean) {
        mReplaceToneOp.replaceToneFile(
            file,
            SDCardBean().setDevHandler(-1).setOnline(true),
            isBold,
            object : OnToneStateCallback {
                override fun onStart(filePath: String?) {
                }

                override fun onProgress(progress: Int) {
                    _replaceStateMLD.postValue(
                        StateResult<Boolean>(OP_REPLACE_TONE, StateResult.STATE_WORKING, 0).apply {
                            this.progress = progress.toFloat()
                        }
                    )
                }

                override fun onStop() {
                    _replaceStateMLD.postValue(
                        StateResult(
                            OP_REPLACE_TONE,
                            StateResult.STATE_FINISH,
                            0,
                            data = true
                        )
                    )
                }

                override fun onError(error: BaseError?) {
                    error?.let {
                        _replaceStateMLD.postValue(
                            StateResult(
                                OP_REPLACE_TONE,
                                StateResult.STATE_FINISH,
                                it.subCode,
                                it.message
                            )
                        )
                    }
                }
            })
    }

    private fun readDataByFile(file: File?): ByteArray {
        try {
            val inputStream = FileInputStream(file)
            val outputStream = ByteArrayOutputStream()
            var readSize: Int
            val buffer = ByteArray(1024)
            while ((inputStream.read(buffer).also { readSize = it }) != -1) {
                outputStream.write(buffer, 0, readSize)
            }
            val data = outputStream.toByteArray()
            inputStream.close()
            outputStream.close()
            return data
        } catch (e: IOException) {
            e.printStackTrace()
        }
        return ByteArray(0)
    }

    @Suppress("UNCHECKED_CAST")
    class Factory(private val device: BluetoothDevice) : ViewModelProvider.Factory {

        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ReplaceToneViewModel(device) as T
        }
    }
}