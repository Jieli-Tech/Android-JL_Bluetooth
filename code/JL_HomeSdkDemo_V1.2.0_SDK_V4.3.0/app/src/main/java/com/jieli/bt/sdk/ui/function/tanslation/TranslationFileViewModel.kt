package com.jieli.bt.sdk.ui.function.tanslation

import android.media.MediaMetadataRetriever
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.MyApplication
import com.jieli.bt.sdk.data.constant.HomeConstant
import com.jieli.bt.sdk.util.FileUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * @author zqjasonZhong
 * @since 2026/11/24
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译文件管理逻辑实现
 */
class TranslationFileViewModel : ViewModel() {

    companion object {

        /**
         * Tab：录音文件夹
         */
        const val TAB_RECORD = 0

        /**
         * Tab：翻译文件夹
         */
        const val TAB_TRANSLATION = 1
    }

    /**
     * 音频文件列表
     */
    val fileListMLD = MutableLiveData<MutableList<TranslationFileItem>>()

    private val tag = TranslationFileViewModel::class.java.simpleName

    /**
     * 文件扫描任务
     *
     * 切换Tab时取消上一次扫描，避免旧结果覆盖新列表
     */
    private var loadJob: Job? = null

    /**
     * 读取指定文件夹下的WAV文件
     *
     * @param tab [TAB_RECORD] 或 [TAB_TRANSLATION]
     */
    fun loadFiles(tab: Int) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch(Dispatchers.IO) {
            val dirName =
                if (tab == TAB_RECORD) HomeConstant.DIR_RECORD else HomeConstant.DIR_TRANSLATION
            val dirPath = FileUtil.createFilePath(MyApplication.application, dirName)
            val files = File(dirPath).listFiles()?.filter {
                it.isFile && it.name.endsWith(".wav", true)
            }?.sortedByDescending { it.lastModified() }?.map {
                TranslationFileItem(it, readDuration(it))
            }?.toMutableList() ?: mutableListOf()
            JL_Log.d(
                tag,
                "loadFiles",
                "tab : $tab, dir : $dirPath, size : ${files.size}"
            )
            if (!isActive) return@launch
            fileListMLD.postValue(files)
        }
    }

    private fun readDuration(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
        } catch (e: Exception) {
            JL_Log.w(
                tag,
                "readDuration",
                "Failed to read duration. file : ${file.name}, error : $e"
            )
            0L
        } finally {
            try {
                retriever.release()
            } catch (ignore: Exception) {
            }
        }
    }
}
