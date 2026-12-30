package com.jieli.bt.sdk.tool.ai.doubao.tts.model

import com.google.gson.JsonParser
import com.jieli.bluetooth.interfaces.IDataOp
import com.jieli.bluetooth.utils.CHexConver
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

/**
 * TtsResponse - V3 TTS 二进制回复解析
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @since 2026/10/20
 * @desc 解析 V3 单向流式 WebSocket 二进制帧：
 *   1) 帧头 4 字节：byte0=协议版本|帧头长度(×4)，byte1=消息类型|特定标志，byte2=序列化|压缩，byte3=保留
 *   2) 正常帧（音频/事件）：标志位带 0x04 时 [4~7] 为事件码，之后是长度前缀的 session_id 与 payload；
 *      音频帧(0x0B) payload 为 PCM 字节，事件帧(0x09) payload 为 JSON 文本
 *   3) 错误帧(0x0F)：[4~7] 为错误码，剩余为错误消息
 */
class TtsResponse : IDataOp {

    companion object {
        // 消息类型（byte1 高 4 位）
        const val MESSAGE_TYPE_FULL_SERVER_RESPONSE = 0x09
        const val MESSAGE_TYPE_AUDIO_ONLY_RESPONSE = 0x0B
        const val MESSAGE_TYPE_ERROR = 0x0F

        // 事件码
        const val EVENT_CONNECTION_FINISHED = 52
        const val EVENT_SESSION_FINISHED = 152
        const val EVENT_SENTENCE_START = 350
        const val EVENT_SENTENCE_END = 351
        const val EVENT_TTS_RESPONSE = 352

        // 合成成功状态码
        const val STATUS_SUCCESS = 20000000

        private const val FLAG_EVENT = 0x04
    }

    var protocolVersion: Int = 0
        private set
    var headerSize: Int = 0
        private set
    var messageType: Int = 0
        private set
    var messageTypeSpecificFlags: Int = 0
        private set
    var serializationMethod: Int = 0
        private set
    var messageCompression: Int = 0
        private set
    var reserved: Int = 0
        private set

    /** 事件码（正常帧），无事件时为 -1 */
    var event: Int = -1
        private set

    /** 会话 ID（正常帧） */
    var sessionId: String = ""
        private set

    /** 错误码（错误帧）/ SessionFinished 的 status_code */
    var code: Int = -1
        private set

    /** 错误/会话结束描述信息 */
    var message: String = ""
        private set

    /** 负载：音频帧=PCM 字节，事件帧=JSON 文本字节 */
    var payload: ByteArray = ByteArray(0)
        private set

    override fun toData(): ByteArray = ByteArray(0)

    override fun parseData(data: ByteArray?): Int {
        if (data == null || data.size < 4) return 0
        val buffer = ByteBuffer.wrap(data)
        var value = CHexConver.byteToInt(data[0])
        protocolVersion = (value shr 4) and 0x0F
        headerSize = value and 0x0F
        value = CHexConver.byteToInt(data[1])
        messageType = (value shr 4) and 0x0F
        messageTypeSpecificFlags = value and 0x0F
        value = CHexConver.byteToInt(data[2])
        serializationMethod = (value shr 4) and 0x0F
        messageCompression = value and 0x0F
        reserved = CHexConver.byteToInt(data[3])
        buffer.position(headerSize * 4)

        if (messageType == MESSAGE_TYPE_ERROR) {
            if (buffer.remaining() >= 4) code = buffer.int
            if (buffer.remaining() > 0) {
                val buf = ByteArray(buffer.remaining())
                buffer.get(buf)
                message = try {
                    String(buf, StandardCharsets.UTF_8).trim()
                } catch (_: Exception) {
                    ""
                }
            }
        } else {
            if ((messageTypeSpecificFlags and FLAG_EVENT) != 0 && buffer.remaining() >= 4) {
                event = buffer.int
            }
            sessionId = readLenPrefixedString(buffer)
            payload = readLenPrefixedBytes(buffer)
            if (event == EVENT_SESSION_FINISHED) {
                parseSessionMeta()
            }
        }
        return buffer.position()
    }

    private fun readLenPrefixedString(buffer: ByteBuffer): String {
        val bytes = readLenPrefixedBytes(buffer)
        return if (bytes.isNotEmpty()) {
            try {
                String(bytes, StandardCharsets.UTF_8)
            } catch (_: Exception) {
                ""
            }
        } else {
            ""
        }
    }

    private fun readLenPrefixedBytes(buffer: ByteBuffer): ByteArray {
        if (buffer.remaining() < 4) return ByteArray(0)
        val length = buffer.int
        if (length > 0 && buffer.remaining() >= length) {
            val bytes = ByteArray(length)
            buffer.get(bytes)
            return bytes
        }
        return ByteArray(0)
    }

    private fun parseSessionMeta() {
        // SessionFinished 未携带 status_code（payload 为空或 {}）时按成功处理：
        // 失败场景服务器会走错误帧(0x0F) 或显式携带非 20000000 的 status_code。
        code = STATUS_SUCCESS
        message = ""
        if (payload.isEmpty()) return
        try {
            val obj = JsonParser.parseString(String(payload, StandardCharsets.UTF_8)).asJsonObject
            obj.get("status_code")?.takeIf { it.isJsonPrimitive }?.let {
                code = it.asInt
            }
            obj.get("message")?.takeIf { it.isJsonPrimitive }?.let {
                message = it.asString
            }
        } catch (_: Exception) {
        }
    }

    override fun toString(): String {
        return "TtsResponse{" +
                "protocolVersion=$protocolVersion, headerSize=$headerSize, messageType=$messageType" +
                ", messageTypeSpecificFlags=$messageTypeSpecificFlags, event=$event, sessionId='$sessionId'" +
                ", code=$code, message='$message'" +
                '}'
    }
}
