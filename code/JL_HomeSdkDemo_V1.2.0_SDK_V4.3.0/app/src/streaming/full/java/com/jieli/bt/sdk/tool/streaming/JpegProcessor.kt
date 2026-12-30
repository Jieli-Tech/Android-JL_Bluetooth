package com.jieli.bt.sdk.tool.streaming

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/**
 * JpegProcessor
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc JPEG图像处理器
 */
object JpegProcessor {

    /**
     * 分割JPEG图像
     *
     * @param jpegFile JPEG文件
     */
    @Throws(IOException::class)
    fun splitJpeg(jpegFile: File): JpegData = splitJpeg(readAllBytes(jpegFile))

    /**
     * 分割JPEG图像数据
     *
     * @param jpegData JPEG图像数据
     * @return JPEG数据
     */
    fun splitJpeg(jpegData: ByteArray): JpegData {
        require(jpegData.size >= 2 && (jpegData[0].toInt() and 0xFF) == 0xFF &&
                (jpegData[1].toInt() and 0xFF) == 0xD8) {
            "Invalid JPEG: missing SOI marker."
        }
        var pos = 2
        while (pos < jpegData.size - 1) {
            if ((jpegData[pos].toInt() and 0xFF) == 0xFF &&
                (jpegData[pos + 1].toInt() and 0xFF) != 0x00
            ) {
                val marker = jpegData[pos + 1].toInt() and 0xFF
                if (marker == 0xDA) { // SOS
                    if (pos + 3 >= jpegData.size) break
                    val len = ((jpegData[pos + 2].toInt() and 0xFF) shl 8) or
                            (jpegData[pos + 3].toInt() and 0xFF)
                    val headerEnd = pos + 2 + len
                    if (headerEnd !in 0..jpegData.size) {
                        throw RuntimeException("Invalid JPEG: SOS segment out of range.")
                    }
                    return JpegData(
                        jpegData.copyOfRange(0, headerEnd),
                        jpegData.copyOfRange(headerEnd, jpegData.size)
                    )
                }
                // 跳过其他段
                if (pos + 3 >= jpegData.size) break
                val segmentLen = ((jpegData[pos + 2].toInt() and 0xFF) shl 8) or
                        (jpegData[pos + 3].toInt() and 0xFF)
                pos += 2 + segmentLen
            } else {
                pos++
            }
        }
        throw RuntimeException("SOS marker not found in JPEG data.")
    }

    fun readAllBytes(file: File): ByteArray {
        ByteArrayOutputStream().use { output ->
            FileInputStream(file).use { input ->
                val buffer = ByteArray(4096)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                }
            }
            return output.toByteArray()
        }
    }

    /**
     * 检查 JPEG 字节数组中是否包含 DRI 段 (0xFF 0xDD)
     */
    fun hasDRI(jpegBytes: ByteArray): Boolean {
        for (i in 0 until jpegBytes.size - 1) {
            if ((jpegBytes[i].toInt() and 0xFF) == 0xFF &&
                (jpegBytes[i + 1].toInt() and 0xFF) == 0xDD
            ) {
                return true
            }
        }
        return false
    }

    /**
     * 解析 JPEG 头，得到设备端解码所需的格式要素
     *
     * 设备端对 JPEG 的要求：YCrCb、SOF0（基线）、YUV 4:4:4 / 4:2:2 / 4:2:0、不带 DRI（重启间隔）。
     */
    fun parseFormat(jpegBytes: ByteArray): JpegFormat {
        val format = JpegFormat()
        if (jpegBytes.size < 4 || (jpegBytes[0].toInt() and 0xFF) != 0xFF ||
            (jpegBytes[1].toInt() and 0xFF) != 0xD8
        ) {
            format.reason = "缺少 SOI"
            return format
        }
        var scanStart = -1
        var pos = 2
        while (pos + 3 < jpegBytes.size) {
            if ((jpegBytes[pos].toInt() and 0xFF) != 0xFF) {
                pos++
                continue
            }
            val marker = jpegBytes[pos + 1].toInt() and 0xFF
            // 填充字节、TEM、RSTn、EOI：无长度字段，直接跳过
            if (marker == 0x00 || marker == 0x01 || marker in 0xD0..0xD9) {
                pos += 2
                continue
            }
            val segLen = ((jpegBytes[pos + 2].toInt() and 0xFF) shl 8) or
                    (jpegBytes[pos + 3].toInt() and 0xFF)
            if (segLen < 2 || pos + 2 + segLen > jpegBytes.size) {
                format.reason = "段长度非法"
                return format
            }
            if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                // SOFn：帧头
                format.sofMarker = marker
                format.precision = jpegBytes[pos + 4].toInt() and 0xFF
                format.height = ((jpegBytes[pos + 5].toInt() and 0xFF) shl 8) or
                        (jpegBytes[pos + 6].toInt() and 0xFF)
                format.width = ((jpegBytes[pos + 7].toInt() and 0xFF) shl 8) or
                        (jpegBytes[pos + 8].toInt() and 0xFF)
                format.components = jpegBytes[pos + 9].toInt() and 0xFF
                val h = IntArray(format.components)
                val v = IntArray(format.components)
                for (i in 0 until format.components) {
                    val base = pos + 10 + i * 3 + 1
                    if (base >= jpegBytes.size) break
                    h[i] = (jpegBytes[base].toInt() shr 4) and 0x0F
                    v[i] = jpegBytes[base].toInt() and 0x0F
                }
                format.subsampling = describeSubsampling(h, v)
            } else if (marker == 0xDD) {
                format.hasDri = true
            } else if (marker == 0xDA) {
                // SOS：扫描数据从本段之后开始
                scanStart = pos + 2 + segLen
                break
            }
            pos += 2 + segLen
        }
        // 扫描数据里出现 RSTn（0xFFD0~0xFFD7）说明用了重启间隔
        if (scanStart > 0) {
            var i = scanStart
            while (i + 1 < jpegBytes.size) {
                if ((jpegBytes[i].toInt() and 0xFF) != 0xFF) {
                    i++
                    continue
                }
                val marker = jpegBytes[i + 1].toInt() and 0xFF
                if (marker == 0x00 || marker == 0xFF) {
                    i++
                    continue
                }
                if (marker in 0xD0..0xD7) {
                    format.hasRestartMarker = true
                    break
                }
                if (marker == 0xD9) break // EOI
                i++
            }
        }
        format.evaluate()
        return format
    }

    /**
     * 由各分量的采样因子推断 YUV 采样格式
     */
    private fun describeSubsampling(h: IntArray, v: IntArray): String {
        if (h.size < 3 || v.size < 3) {
            return "分量数不足(${h.size})"
        }
        val factors = "(${h[0]}x${v[0]},${h[1]}x${v[1]},${h[2]}x${v[2]})"
        if (h[0] == 1 && v[0] == 1 && h[1] == 1 && v[1] == 1 && h[2] == 1 && v[2] == 1) {
            return "4:4:4"
        }
        if (h[0] == 2 && v[0] == 1 && h[1] == 1 && v[1] == 1 && h[2] == 1 && v[2] == 1) {
            return "4:2:2"
        }
        if (h[0] == 2 && v[0] == 2 && h[1] == 1 && v[1] == 1 && h[2] == 1 && v[2] == 1) {
            return "4:2:0"
        }
        return "其它$factors"
    }

    /**
     * JPEG 格式要素（供设备端兼容性判定）
     */
    class JpegFormat {
        /**
         * SOF 标记（0xC0=SOF0 基线，0xC1=SOF1 扩展顺序，0xC2=SOF2 渐进…）
         */
        var sofMarker: Int = 0

        /**
         * 位深（通常 8）
         */
        var precision: Int = 0
        var width: Int = 0
        var height: Int = 0

        /**
         * 分量数（3 表示 YCrCb）
         */
        var components: Int = 0

        /**
         * YUV 采样格式描述
         */
        var subsampling: String = "未知"

        /**
         * 是否带 DRI 段（定义重启间隔）
         */
        var hasDri: Boolean = false

        /**
         * 扫描数据里是否出现 RSTn 重启标记
         */
        var hasRestartMarker: Boolean = false

        /**
         * 是否满足设备解码要求
         */
        var supported: Boolean = false

        /**
         * 不满足要求的原因（supported 为 true 时为空）
         */
        var reason: String = ""

        /**
         * 依据设备要求判定是否可用，并记录原因
         */
        fun evaluate() {
            val reasonBuilder = StringBuilder()
            if (sofMarker != 0xC0) {
                reasonBuilder.append("非SOF0基线(").append(sofName(sofMarker)).append(");")
            }
            if (components != 3) {
                reasonBuilder.append("非YCrCb三分量(").append(components).append(");")
            }
            if (subsampling != "4:4:4" && subsampling != "4:2:2" && subsampling != "4:2:0") {
                reasonBuilder.append("采样格式不支持").append(subsampling).append(";")
            }
            if (hasDri) {
                reasonBuilder.append("带DRI;")
            }
            if (hasRestartMarker) {
                reasonBuilder.append("带RSTn重启标记;")
            }
            reason = reasonBuilder.toString()
            supported = reason.isEmpty()
        }

        private fun sofName(marker: Int): String {
            return when (marker) {
                0xC0 -> "SOF0"
                0xC1 -> "SOF1"
                0xC2 -> "SOF2"
                0xC3 -> "SOF3"
                0xC9 -> "SOF9"
                0xCA -> "SOF10"
                else -> "0x" + Integer.toHexString(marker)
            }
        }

        override fun toString(): String {
            return "JpegFormat(${sofName(sofMarker)}, ${width}x$height, components=$components, $subsampling, " +
                    "dri=$hasDri, rst=$hasRestartMarker, supported=$supported" +
                    (if (supported) "" else ", reason='$reason'") + ")"
        }
    }

    class JpegData(
        /**
         * 头部信息：从 SOI 到 SOS 段结束的全部字节
         */
        val headerData: ByteArray,
        /**
         * 图像数据：压缩图像数据（含 EOI）
         */
        val imageData: ByteArray
    ) {
        /**
         * 构建JPEG图像
         */
        fun buildJpeg(): ByteArray {
            return ByteArrayOutputStream().use { output ->
                output.write(headerData)
                output.write(imageData)
                output.toByteArray()
            }
        }
    }
}
