package com.jieli.bt.sdk.tool.resource

import android.content.Context
import com.jieli.bluetooth.interfaces.IActionCallback
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.util.FileUtil
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import java.io.File

/**
 * ResourceManager
 * @author zqjasonZhong
 * @since 2025/1/21
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 资源管理器
 */
object ResourceManager {

    @OptIn(DelicateCoroutinesApi::class)
    fun syncResource(
        context: Context,
        dirArray: Array<String>,
        isForce: Boolean = false,
        callback: IActionCallback<Boolean>
    ) {
        GlobalScope.launch {
            var result = false
            for (dirName in dirArray) {
                val dirFile = File(FileUtil.createFilePath(context, dirName))
                if (dirFile.exists() && dirFile.isDirectory && (dirFile.listFiles()?.size ?: 0) > 0) {
                    if (!isForce) {
                        continue
                    }
                    FileUtil.deleteFile(dirFile)
                }
                result = FileUtil.copyAssets(context, dirName, dirFile.path)
                JL_Log.d("ResourceManager", "syncResource >>> $result")
                if (!result) break
            }
            launch(Dispatchers.Main) {
                callback.onSuccess(result)
            }
        }
    }
}