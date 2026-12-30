package com.jieli.bt.sdk.data.tone

import java.io.File

/**
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 提示音文件
 * @since 2024/1/25
 */
class ToneFile(
    /**
     * 序号
     */
    val seq: Int,
    /**
     * 文件名
     */
    val name: String?,
    /**
     * 昵称
     */
    val nickname: String?
) {
    /**
     * PCM文件路径
     */
    var file: File? = null

    /**
     * WTS文件路径
     */
    var wtsFile: File? = null

    override fun toString(): String {
        return "ToneFile{" +
                "seq=" + seq +
                ", name='" + name + '\'' +
                ", nickname='" + nickname + '\'' +
                ", file=" + file +
                ", wtsFile=" + wtsFile +
                '}'
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as ToneFile

        return seq == other.seq
    }

    override fun hashCode(): Int {
        return seq
    }


}
