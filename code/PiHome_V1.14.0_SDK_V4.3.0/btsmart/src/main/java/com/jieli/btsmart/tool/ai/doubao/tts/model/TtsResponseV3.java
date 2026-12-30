package com.jieli.btsmart.tool.ai.doubao.tts.model;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.jieli.bluetooth.utils.CHexConver;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * TtsResponseV3
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc TTS V3 单向流式二进制回复解析
 * <p>
 * 1) 帧头4字节: byte0=协议版本|帧头长度(×4), byte1=消息类型|特定标志, byte2=序列化|压缩, byte3=保留
 * 2) 正常帧(音频/事件): 标志位带0x04时[4~7]为事件码, 之后是长度前缀的session_id与payload;
 *    音频帧(messageType=0x0B) payload为音频字节, 事件帧(messageType=0x09) payload为JSON文本
 * 3) 错误帧(messageType=0x0F): [4~7]为错误码, 剩余为错误消息对象
 * </p>
 * @since 2026/10/29
 */
public class TtsResponseV3 {

    /**
     * 事件帧/文本帧
     */
    public static final int MESSAGE_TYPE_FULL_SERVER_RESPONSE = 0x09;
    /**
     * 音频帧
     */
    public static final int MESSAGE_TYPE_AUDIO_ONLY_RESPONSE = 0x0B;
    /**
     * 错误帧
     */
    public static final int MESSAGE_TYPE_ERROR = 0x0F;

    /**
     * 会话结束事件
     */
    public static final int EVENT_SESSION_FINISHED = 152;
    /**
     * 合成成功状态码
     */
    public static final int STATUS_SUCCESS = 20000000;

    private static final int FLAG_EVENT = 0x04;

    private int protocolVersion;
    private int headerSize;
    private int messageType;
    private int messageTypeSpecificFlags;
    private int serializationMethod;
    private int messageCompression;
    private int reserved;
    private int event = -1;
    private String sessionId = "";
    private int code = -1;
    private String message = "";
    private byte[] payload = new byte[0];

    public int getProtocolVersion() {
        return protocolVersion;
    }

    public int getHeaderSize() {
        return headerSize;
    }

    public int getMessageType() {
        return messageType;
    }

    public int getMessageTypeSpecificFlags() {
        return messageTypeSpecificFlags;
    }

    public int getSerializationMethod() {
        return serializationMethod;
    }

    public int getMessageCompression() {
        return messageCompression;
    }

    public int getReserved() {
        return reserved;
    }

    /**
     * 事件码(正常帧), 无事件时为-1
     */
    public int getEvent() {
        return event;
    }

    public String getSessionId() {
        return sessionId;
    }

    /**
     * 错误码(错误帧) / SessionFinished的status_code
     */
    public int getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    /**
     * 负载: 音频帧=音频字节, 事件帧=JSON文本字节
     */
    public byte[] getPayload() {
        return payload;
    }

    /**
     * 解析二进制帧
     *
     * @param data byte[] 帧数据
     * @return int 已解析长度, 0表示数据非法
     */
    public int parseData(byte[] data) {
        if (null == data || data.length < 4) return 0;
        final ByteBuffer buffer = ByteBuffer.wrap(data);
        int value = CHexConver.byteToInt(data[0]);
        protocolVersion = (value >> 4) & 0x0F;
        headerSize = value & 0x0F;
        value = CHexConver.byteToInt(data[1]);
        messageType = (value >> 4) & 0x0F;
        messageTypeSpecificFlags = value & 0x0F;
        value = CHexConver.byteToInt(data[2]);
        serializationMethod = (value >> 4) & 0x0F;
        messageCompression = value & 0x0F;
        reserved = CHexConver.byteToInt(data[3]);
        buffer.position(headerSize * 4);

        if (messageType == MESSAGE_TYPE_ERROR) {
            // 错误帧: [错误码(4)] [错误消息对象]
            if (buffer.remaining() >= 4) code = buffer.getInt();
            if (buffer.remaining() > 0) {
                final byte[] buf = new byte[buffer.remaining()];
                buffer.get(buf);
                message = new String(buf, StandardCharsets.UTF_8).trim();
            }
        } else {
            // 正常帧: 标志位带0x04时, [4~7]为事件码
            if ((messageTypeSpecificFlags & FLAG_EVENT) != 0 && buffer.remaining() >= 4) {
                event = buffer.getInt();
            }
            // 长度前缀字段: session_id + payload
            sessionId = readLenPrefixedString(buffer);
            payload = readLenPrefixedBytes(buffer);
            // SessionFinished: payload内为 {"status_code":..., "message":..., "usage":...}
            if (event == EVENT_SESSION_FINISHED) {
                parseSessionMeta();
            }
        }
        return buffer.position();
    }

    private String readLenPrefixedString(ByteBuffer buffer) {
        final byte[] bytes = readLenPrefixedBytes(buffer);
        return bytes.length == 0 ? "" : new String(bytes, StandardCharsets.UTF_8);
    }

    private byte[] readLenPrefixedBytes(ByteBuffer buffer) {
        if (buffer.remaining() < 4) return new byte[0];
        final int length = buffer.getInt();
        if (length > 0 && buffer.remaining() >= length) {
            final byte[] bytes = new byte[length];
            buffer.get(bytes);
            return bytes;
        }
        return new byte[0];
    }

    private void parseSessionMeta() {
        // SessionFinished未携带status_code(payload为空或{})时按合成成功处理:
        // 失败场景服务器会走错误帧或显式携带非20000000的status_code
        code = STATUS_SUCCESS;
        message = "";
        if (payload.length == 0) return;
        try {
            final JsonObject object = JsonParser.parseString(new String(payload, StandardCharsets.UTF_8)).getAsJsonObject();
            if (object.has("status_code") && object.get("status_code").isJsonPrimitive()) {
                code = object.get("status_code").getAsInt();
            }
            if (object.has("message") && object.get("message").isJsonPrimitive()) {
                message = object.get("message").getAsString();
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public String toString() {
        return "TtsResponseV3{" +
                "protocolVersion=" + protocolVersion +
                ", headerSize=" + headerSize +
                ", messageType=" + messageType +
                ", messageTypeSpecificFlags=" + messageTypeSpecificFlags +
                ", event=" + event +
                ", sessionId='" + sessionId + '\'' +
                ", code=" + code +
                ", message='" + message + '\'' +
                '}';
    }
}
