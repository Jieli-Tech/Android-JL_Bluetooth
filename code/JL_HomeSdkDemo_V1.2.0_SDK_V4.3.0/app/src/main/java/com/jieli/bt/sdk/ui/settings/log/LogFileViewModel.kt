package com.jieli.bt.sdk.ui.settings.log

import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.MyApplication
import com.jieli.bt.sdk.data.result.OpResult
import com.jieli.bt.sdk.util.FileUtil
import java.io.File

/**
 * @author zqjasonZhong
 * @since 2024/11/6
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 打印文件逻辑实现
 */
class LogFileViewModel : ViewModel() {

    companion object {

        const val OP_DELETE_FILE = 1

        const val OP_DELETE_FOLDER = 2
    }

    val tag = LogFileViewModel::class.simpleName

    val logFilesMLD = MutableLiveData<MutableList<File>>()
    val opResMLD = MutableLiveData<OpResult<Boolean>>()

    val logFileDirPath = JL_Log.getSaveLogPath(MyApplication.application)


    fun readLogFiles() {
        val folder = File(logFileDirPath)
        if (!folder.exists()) return
        folder.listFiles()?.filter {
            it.isFile && it.length() >= 1024
                    && (it.name.endsWith(".txt") || it.name.endsWith(".TXT"))
        }.also { list ->
            val files = list?.toMutableList() ?: mutableListOf()
            files.sortByDescending { it.lastModified() }
            logFilesMLD.postValue(files)
        }
    }

    fun deleteFile(filePath: String) {
        if (FileUtil.deleteFile(File(filePath))) {
            readLogFiles()
            return
        }
        opResMLD.postValue(
            OpResult(
                OP_DELETE_FILE,
                message = "Failed to delete File.\n filePath : $filePath",
                data = false
            )
        )
    }

    fun clearLog() {
        if (FileUtil.deleteFile(File(logFileDirPath))) {
            logFilesMLD.postValue(mutableListOf())
            return
        }
        opResMLD.postValue(
            OpResult(
                OP_DELETE_FOLDER,
                message = "Failed to delete folder.\n filePath : $logFileDirPath",
                data = false
            )
        )
    }
}