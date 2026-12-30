package com.jieli.bt.sdk.data.resource

import com.jieli.bluetooth.utils.CHexConver
import com.jieli.bt.sdk.MyApplication
import com.jieli.bt.sdk.data.constant.HomeConstant
import com.jieli.bt.sdk.util.FileUtil
import com.jieli.filebrowse.bean.File
import java.util.Locale.getDefault

/**
 * DeviceFile
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/4/22
 * note: 设备文件
 */
data class DeviceFile(val mac: String, val file: File) {

    companion object {
        const val SEPARATOR = "#"
    }

    fun isFileDownloaded(): Boolean {
        val localPath = getLocalPath()
        val localFile = java.io.File(localPath)
        if (!localFile.exists() || !localFile.isFile) return false
        val suffix = FileUtil.getFileSuffix(localFile.name)
        val devFileSuffix = FileUtil.getFileSuffix(file.name)
        if (!suffix.equals(devFileSuffix, true)) return false
        val localFileName = FileUtil.getNameNoSuffix(localFile.name)
        val array = localFileName.split(SEPARATOR)
        if (array.size < 3) return false
        val devFileName = FileUtil.getNameNoSuffix(file.name)
        try {
            return (array[0] == devFileName
                    && array[1].toInt() == CHexConver.byteToInt(file.devIndex)
                    && array[2].toInt() == file.cluster)
        } catch (_: Exception) {

        }
        return false
    }

    fun getLocalPath(): String {
        if (!file.isFile) return "" //文件夹不存在本地路径
        val dirPath =
            FileUtil.createFilePath(MyApplication.application, HomeConstant.DIR_DOWNLOAD, formatMac(mac))
        val devFileName = file.name
        val localFileNam =
            "${FileUtil.getNameNoSuffix(devFileName)}${SEPARATOR}${CHexConver.byteToInt(file.devIndex)}${SEPARATOR}${file.cluster}${
                FileUtil.getFileSuffix(devFileName).lowercase(getDefault())
            }"
        return dirPath + java.io.File.separator + localFileNam
    }

    override fun toString(): String {
        return "DeviceFile(mac='$mac', file=$file)"
    }

    private fun formatMac(mac: String): String = mac.replace(":", "")

}
