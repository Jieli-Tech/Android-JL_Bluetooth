package com.jieli.bt.sdk.util

import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream


/**
 * WavKit
 * @author zqjasonZhong
 * @since 2025/4/3
 * @email zhongzhuocheng@zh-jieli.com
 * @desc Wav工具类
 */
object WavKit {

    fun isWavFile(path: String): Boolean = path.endsWith(".wav", true)

    fun pcmToWav(
        pcmFilePath: String,
        wavFilePath: String,
        sampleRate: Int = 16000,
        channels: Int = 1,
        bitDepth: Int = 16
    ): Boolean {
        return pcmToWav(
            FileUtil.readDataByFilePath(pcmFilePath),
            wavFilePath,
            sampleRate,
            channels,
            bitDepth
        )
    }

    fun pcmToWav(
        pcmData: ByteArray,
        wavFilePath: String,
        sampleRate: Int = 16000,
        channels: Int = 1,
        bitDepth: Int = 16
    ): Boolean {
        //计算WAV文件参数
        val byteRate = sampleRate * channels * bitDepth / 8
        val blockAlign = channels * bitDepth / 8
        val dataSize = pcmData.size
        val totalSize = 36 + dataSize //WAV 文件总大小

        try {
            FileOutputStream(wavFilePath).use { fos ->
                // RIFF Header
                writeString(fos, "RIFF") // ChunkID
                writeInt(fos, totalSize) // ChunkSize
                writeString(fos, "WAVE") // Format

                // fmt Subchunk
                writeString(fos, "fmt ") // Subchunk1ID
                writeInt(fos, 16) // Subchunk1Size (固定为16)
                writeShort(fos, 1.toShort()) // AudioFormat (1 表示 PCM)
                writeShort(fos, channels.toShort()) // NumChannels
                writeInt(fos, sampleRate) // SampleRate
                writeInt(fos, byteRate) // ByteRate
                writeShort(fos, blockAlign.toShort()) // BlockAlign
                writeShort(fos, bitDepth.toShort()) // BitsPerSample

                // data Subchunk
                writeString(fos, "data") // Subchunk2ID
                writeInt(fos, dataSize) // Subchunk2Size
                fos.write(pcmData) // PCM Data
                return true
            }
        } catch (e: IOException) {
            e.printStackTrace()
        }
        return false
    }

    fun wavToPcm(wavFilePath: String): ByteArray {
        val output = ByteArrayOutputStream()
        try {
            FileInputStream(wavFilePath).let { fis ->
                // 跳过WAV文件头（前44字节）
                fis.skip(44)
                // 读取剩余数据（即PCM数据）
                val buffer = ByteArray(1024)
                var bytesRead: Int
                while ((fis.read(buffer).also { bytesRead = it }) != -1) {
                    output.write(buffer, 0, bytesRead)
                }
            }
        } catch (e: IOException) {
            e.printStackTrace()
        }
        return output.toByteArray()
    }

    fun wavToPcm(wavFilePath: String, pcmFilePath: String): Boolean {
        return FileUtil.saveFileData(pcmFilePath, wavToPcm(wavFilePath))
    }


    @Throws(IOException::class)
    private fun writeInt(os: OutputStream, value: Int) {
        os.write(value and 0xFF)
        os.write((value shr 8) and 0xFF)
        os.write((value shr 16) and 0xFF)
        os.write((value shr 24) and 0xFF)
    }

    @Throws(IOException::class)
    private fun writeShort(os: OutputStream, value: Short) {
        os.write(value.toInt() and 0xFF)
        os.write((value.toInt() shr 8) and 0xFF)
    }

    @Throws(IOException::class)
    private fun writeString(os: OutputStream, value: String) {
        for (c in value.toCharArray()) {
            os.write(c.code)
        }
    }
}