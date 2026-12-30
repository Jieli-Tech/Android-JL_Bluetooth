package com.jieli.bt.sdk.tool.ai.doubao.tts.model

import com.jieli.bluetooth.interfaces.IDataOp
import com.jieli.bluetooth.utils.CHexConver
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

/**
 * LegacyTtsResponse
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @since 2026/10/20
 * @desc 旧版 TTS V1 二进制回复解析（兼容历史鉴权回退）
 */
class LegacyTtsResponse : IDataOp {

    var protocolVersion: Int = 0
    var headerSize: Int = 0
    var messageType: Int = 0
    var messageTypeSpecificFlags: Int = 0
    var serializationMethod: Int = 0
    var messageCompression: Int = 0
    var reserved: Int = 0
    var sequenceNumber: Int = 0
    var payload: ByteArray = ByteArray(0)
    var code: Int = -1
    var message: String = ""

    override fun toData(): ByteArray = ByteArray(0)

    override fun parseData(data: ByteArray?): Int {
        if (data == null || data.size < 4) return 0
        val buffer = ByteBuffer.wrap(data)
        var value = CHexConver.byteToInt(data[0])
        protocolVersion = value shr 4 and 0xFF
        headerSize = value and 0x0F
        value = CHexConver.byteToInt(data[1])
        messageType = value shr 4 and 0xFF
        messageTypeSpecificFlags = value and 0x0F
        value = CHexConver.byteToInt(data[2])
        serializationMethod = value shr 4 and 0xFF
        messageCompression = value and 0x0F
        reserved = CHexConver.byteToInt(data[3])
        buffer.position(headerSize * 4)
        when (messageType) {
            11 -> {
                if (messageTypeSpecificFlags != 0) {
                    if (buffer.remaining() >= 4) sequenceNumber = buffer.getInt()
                    var payloadSize = 0
                    if (buffer.remaining() >= 4) payloadSize = buffer.getInt()
                    if (payloadSize > 0 && buffer.remaining() >= payloadSize) {
                        payload = ByteArray(payloadSize)
                        buffer.get(payload)
                    }
                }
            }

            15 -> {
                if (buffer.remaining() >= 4) code = buffer.getInt()
                var messageSize = 0
                if (buffer.remaining() >= 4) messageSize = buffer.getInt()
                if (messageSize > 0 && buffer.remaining() >= messageSize) {
                    val buf = ByteArray(messageSize)
                    buffer.get(buf)
                    message = try {
                        String(buf, StandardCharsets.UTF_8)
                    } catch (_: Exception) {
                        ""
                    }
                }
            }
        }
        return buffer.position()
    }
}
