package com.jieli.bt.sdk.data.resource

import java.io.File

/**
 * ResourceInfo
 * @author zqjasonZhong
 * @since 2025/5/12
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 资源信息
 */
data class ResourceInfo(val path: String) {

    val file = File(path)

    fun isFile(): Boolean = file.isFile

    fun isOTAFile(): Boolean = getName().endsWith(".ufw", true)

    fun getName(): String = file.name

    fun getFileSize(): Long = if (file.exists() && file.isFile) {
        file.length()
    } else {
        0L
    }

    override fun toString(): String {
        return "ResourceInfo(path='$path', name=${getName()}, fileSize=${getFileSize()})"
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as ResourceInfo

        return path == other.path
    }

    override fun hashCode(): Int {
        return path.hashCode()
    }


}
