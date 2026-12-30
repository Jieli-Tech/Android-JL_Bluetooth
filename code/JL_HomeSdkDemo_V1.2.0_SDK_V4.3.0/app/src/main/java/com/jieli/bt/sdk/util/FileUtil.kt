package com.jieli.bt.sdk.util

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.TextUtils
import androidx.core.content.FileProvider
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.Arrays

/**
 * FileUtil
 * @author zqjasonZhong
 * @since 2024/9/20
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 文件工具类
 */
object FileUtil {

    private val TAG = FileUtil::class.simpleName

    const val DIR_PI_HOME = "PiHome"

    /**
     * 创建文件夹路径
     *
     * @param context  上下文
     * @param dirNames 文件夹名称
     * @return 文件夹路径
     */
    fun createFilePath(context: Context?, vararg dirNames: String?): String {
        if (context == null || dirNames.isEmpty()) return ""
        var file = context.getExternalFilesDir(null)
        if (file == null || !file.exists()) return ""
        var filePath = StringBuilder(file.path)
        if (filePath.toString().endsWith("/")) {
            filePath = StringBuilder(filePath.substring(0, filePath.lastIndexOf("/")))
        }
        try {
            for (dirName in dirNames) {
                filePath.append("/").append(dirName)
                file = File(filePath.toString())
                if (!file.exists() || file.isFile) { //文件不存在
                    if (!file.mkdir()) {
                        JL_Log.w(
                            TAG, "createFilePath",
                            "create dir failed. filePath = $filePath"
                        )
                        break
                    }
                }
            }
        } catch (ignore: Exception) {
        }
        return filePath.toString()
    }

    /**
     * 格式化文件大小
     * @param fileSize long 文件大小
     * @return String 格式化内容
     */
    fun formatFileSize(fileSize: Long): String {
        if (fileSize < 1024) {
            return "$fileSize Bytes"
        }
        var value = fileSize / 1024f
        if (value < 1024) {
            return CommonUtil.formatString("%.1f KB", value)
        }
        value /= 1024f
        if (value < 1024) {
            return CommonUtil.formatString("%.1f MB", value)
        }
        value /= 1024f
        return CommonUtil.formatString("%.1f GB", value)
    }

    fun formatFilePath(filePath: String): String = filePath.replace("/storage/emulated/0", "")

    /**
     * 是否分区存储
     */
    fun isScopedStorage(): Boolean =
        Environment.getExternalStorageDirectory().equals(Environment.getRootDirectory())

    /**
     * 获取文件夹输出路径
     */
    fun getDownloadFilePath(fileName: String): String =
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).path + File.separator + DIR_PI_HOME + File.separator + fileName

    /**
     * 判断文件是否Download文件夹
     *
     * @param context Context 上下文
     * @param fileName String 文件名
     * @return Boolean 结果
     */
    fun isFileInDownload(context: Context, fileName: String): Boolean {
//        if (!PermissionUtil.hasReadStoragePermission(context)) return false
        val selection = MediaStore.Downloads.DISPLAY_NAME + " = ?"
        val args = arrayOf(fileName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                context.contentResolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    null,
                    selection,
                    args,
                    null
                )?.let { cursor ->
                    var result = false
                    while (cursor.moveToFirst()) {
                        val name =
                            cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME))
                        result = name == fileName
                        if (result) break
                    }
                    cursor.close()
                    if (result) return true
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        try {
            return File(getDownloadFilePath(fileName)).exists()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return false
    }

    fun getDownloadDirectoryUri(): Uri =
        Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ADownload")

    fun getUriByPath(context: Context, path: String): Uri? =
        if (path.isBlank()) null else getUriByFile(context, File(path))

    fun getUriByFile(context: Context, file: File): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            FileProvider.getUriForFile(
                context, context.packageName + ".provider",
                file
            )
        } else {
            Uri.fromFile(file)
        }
    }

    fun deleteFile(file: File): Boolean {
        if (!file.exists()) return false
        if (file.isFile) {
            return file.delete()
        }
        val childFiles = file.listFiles()
        if (null == childFiles || childFiles.isEmpty()) {
            //空文件夹，直接删除
            return file.delete()
        }
        for (child in childFiles) {
            if (!deleteFile(child)) {
                //删除文件失败
                return false
            }
        }
        //已删除子文件，空文件夹，删除
        return file.delete()
    }

    /**
     * 复制Assets文件夹资源
     *
     * @param context 上下文
     * @param assertsPath Asserts指定路径
     * @param outputPath 输出文件夹路径
     * @return 结果
     */
    fun copyAssets(context: Context, assertsPath: String, outputPath: String): Boolean {
        try {
            val fileNames = context.assets.list(assertsPath) ?: return false
            if (fileNames.isNotEmpty()) {
                val file = File(outputPath)
                if (!file.exists()) {
                    if (!file.mkdirs()) return false
                }
                fileNames.forEach { name ->
                    if (!copyAssets(
                            context,
                            assertsPath + File.separator + name,
                            outputPath + File.separator + name
                        )
                    ) {
                        return false
                    }
                }
                return true
            }
            val inputStream = context.assets.open(assertsPath)
            val fos = FileOutputStream(outputPath)
            val buffer = ByteArray(1024)
            var count: Int
            while ((inputStream.read(buffer).also { count = it }) != -1) {
                fos.write(buffer, 0, count)
            }
            fos.flush()
            inputStream.close()
            fos.close()
            return true
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return false
    }

    fun saveFileData(filePath: String, data: ByteArray): Boolean {
        try {
            FileOutputStream(filePath).write(data)
            return true
        } catch (e: IOException) {
            e.printStackTrace()
        }
        return false
    }

    fun readDataByFilePath(filePath: String): ByteArray {
        var output = ByteArray(0)
        try {
            FileInputStream(filePath).let { input ->
                output = ByteArray(input.available())
                input.read(output).also {
                    output = output.copyOf(it)
                }
                input.close()
            }
        } catch (e: FileNotFoundException) {
            e.printStackTrace()
        } catch (e: IOException) {
            e.printStackTrace()
        }
        return output
    }

    fun copyFileFromUri(
        context: Context, uri: Uri,
        outputDirPath: String, vararg suffixs: String
    ): File? {
        try {
            val fileName: String = readFileNameFromUri(context, uri) ?: return null
            var isTargetFile = suffixs.isEmpty()
            if (!isTargetFile) {
                for (suffix in suffixs) {
                    if (fileName.endsWith(suffix, true)) {
                        isTargetFile = true
                        break
                    }
                }
            }
            if (!isTargetFile) return null
            val outputFilePath = outputDirPath + File.separator + fileName
            val inputStream = context.contentResolver.openInputStream(uri) ?: return null
            val outputStream = FileOutputStream(outputFilePath)
            var isCopyOk = false
            try {
                var len: Int
                val buf = ByteArray(2048)
                while ((inputStream.read(buf).also { len = it }) != -1) {
                    val data = Arrays.copyOfRange(buf, 0, len)
                    outputStream.write(data)
                }
                isCopyOk = true
            } catch (e: IOException) {
                JL_Log.w(
                    TAG, "copyFileFromUri", "IO Exception. $e"
                )
            } finally {
                inputStream.close()
                outputStream.close()
            }
            return if (isCopyOk) File(outputFilePath) else null
        } catch (e: IOException) {
            JL_Log.w(
                TAG, "copyFileFromUri", "IO Exception. ---> $e"
            )
        }
        return null
    }

    private fun readFileNameFromUri(context: Context, uri: Uri): String? {
        var fileName: String? = null
        try {
            if ("content".equals(uri.scheme, ignoreCase = true)) {
                val cursor =
                    context.contentResolver.query(uri, null, null, null, null) ?: return null
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)
                    if (index != -1) {
                        fileName = cursor.getString(index)
                    }
                    JL_Log.d(
                        TAG, "readFileNameFromUri", "index : $index, fileName : $fileName"
                    )
                }
                cursor.close()
            } else if ("file".equals(uri.scheme, ignoreCase = true)) {
                val path = uri.path ?: return null
                fileName = File(path).name
                JL_Log.d(
                    TAG, "readFileNameFromUri", "file way, fileName : $fileName"
                )
            }
        } catch (e: java.lang.Exception) {
            JL_Log.w(
                TAG, "readFileNameFromUri", "Exception. ---> $e"
            )
        }
        return fileName
    }


    fun getNameNoSuffix(name: String?): String {
        if(null == name) return ""
        val index = name.lastIndexOf(".")
        if (index == -1) return name
        return name.take(index)
    }

    fun getFileSuffix(filename: String): String {
        val index = filename.lastIndexOf(".")
        if (index == -1) return ""
        return filename.substring(index)
    }

    fun bytesToFile(data: ByteArray, outputPath: String): Boolean {
        if (!TextUtils.isEmpty(outputPath)) {
            var outputStream: OutputStream? = null
            try {
                outputStream = FileOutputStream(outputPath)
                outputStream.write(data)
                return true
            } catch (e: IOException) {
                e.printStackTrace()
            } finally {
                if (outputStream != null) {
                    try {
                        outputStream.close()
                    } catch (e: IOException) {
                        e.printStackTrace()
                    }
                }
            }
        }
        return false
    }
}