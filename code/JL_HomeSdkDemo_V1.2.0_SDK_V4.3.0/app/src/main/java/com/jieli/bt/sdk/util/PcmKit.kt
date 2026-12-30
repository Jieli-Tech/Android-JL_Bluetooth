package com.jieli.bt.sdk.util

import android.media.AudioFormat
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer

/**
 * PcmKit
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2025/12/10
 * note: PCM工具栏
 */
object PcmKit {


    /**
     * 分离立体声PCM数据
     *
     * @param pcmData ByteArray 立体声PCM数据
     * @param bitRate Int 编码深度
     *
     *  默认是PCM_16Bit
     * @return Array/<ByteArray/> 数据列表
     *
     * 固定为2个ByteArray的列表，第一个是左声道，第二个是右声道
     *
     */
    fun splitStereoPcmData(pcmData: ByteArray, bitRate: Int = AudioFormat.ENCODING_PCM_16BIT): Array<ByteArray> {
        if (pcmData.size < bitRate * 2) return arrayOf(ByteArray(0), ByteArray(0))
        val leftData = ByteArrayOutputStream()
        val rightData = ByteArrayOutputStream()
        val dataBuf = ByteBuffer.wrap(pcmData)
        val buf = ByteArray(bitRate * 2)
        try {
            while (dataBuf.remaining() >= buf.size) {
                dataBuf.get(buf)
                leftData.write(buf.copyOfRange(0, bitRate))
                rightData.write(buf.copyOfRange(bitRate, bitRate * 2))
            }
        } catch (ignore: IOException) {

        }
        return arrayOf(leftData.toByteArray(), rightData.toByteArray())
    }

}