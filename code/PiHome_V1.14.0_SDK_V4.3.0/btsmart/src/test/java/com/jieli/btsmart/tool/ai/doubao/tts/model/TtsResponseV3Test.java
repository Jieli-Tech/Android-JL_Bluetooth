package com.jieli.btsmart.tool.ai.doubao.tts.model;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

/**
 * TtsResponseV3Test
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc TTS V3二进制帧解析测试
 * @since 2026/10/29
 */
public class TtsResponseV3Test {

    @Test
    public void parseAudioFrame() {
        final byte[] audio = new byte[]{1, 2, 3, 4};
        final byte[] frame = buildFrame(TtsResponseV3.MESSAGE_TYPE_AUDIO_ONLY_RESPONSE, 0, -1, "session", audio);
        final TtsResponseV3 response = new TtsResponseV3();
        response.parseData(frame);
        assertEquals(TtsResponseV3.MESSAGE_TYPE_AUDIO_ONLY_RESPONSE, response.getMessageType());
        assertEquals("session", response.getSessionId());
        assertArrayEquals(audio, response.getPayload());
    }

    @Test
    public void parseSessionFinishedWithStatus() {
        final byte[] payload = "{\"status_code\":20000000,\"message\":\"ok\"}".getBytes(StandardCharsets.UTF_8);
        final byte[] frame = buildFrame(TtsResponseV3.MESSAGE_TYPE_FULL_SERVER_RESPONSE, 0x04,
                TtsResponseV3.EVENT_SESSION_FINISHED, "session", payload);
        final TtsResponseV3 response = new TtsResponseV3();
        response.parseData(frame);
        assertEquals(TtsResponseV3.EVENT_SESSION_FINISHED, response.getEvent());
        assertEquals(TtsResponseV3.STATUS_SUCCESS, response.getCode());
        assertEquals("ok", response.getMessage());
    }

    @Test
    public void parseSessionFinishedWithoutStatus() {
        final byte[] frame = buildFrame(TtsResponseV3.MESSAGE_TYPE_FULL_SERVER_RESPONSE, 0x04,
                TtsResponseV3.EVENT_SESSION_FINISHED, "session", new byte[0]);
        final TtsResponseV3 response = new TtsResponseV3();
        response.parseData(frame);
        assertEquals(TtsResponseV3.STATUS_SUCCESS, response.getCode());
    }

    @Test
    public void parseErrorFrame() {
        final byte[] frame = buildErrorFrame(40000000, "bad request");
        final TtsResponseV3 response = new TtsResponseV3();
        response.parseData(frame);
        assertEquals(TtsResponseV3.MESSAGE_TYPE_ERROR, response.getMessageType());
        assertEquals(40000000, response.getCode());
        assertEquals("bad request", response.getMessage());
    }

    private static byte[] buildFrame(int messageType, int flags, int event, String sessionId, byte[] payload) {
        final byte[] sessionBytes = sessionId.getBytes(StandardCharsets.UTF_8);
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        output.write(0x11);
        output.write((messageType << 4) | flags);
        output.write(0x00);
        output.write(0x00);
        final ByteBuffer buffer = ByteBuffer.allocate(4 * 3 + sessionBytes.length + payload.length);
        if (event >= 0) buffer.putInt(event);
        buffer.putInt(sessionBytes.length).put(sessionBytes);
        buffer.putInt(payload.length).put(payload);
        output.write(buffer.array(), 0, buffer.position());
        return output.toByteArray();
    }

    private static byte[] buildErrorFrame(int code, String message) {
        final byte[] messageBytes = message.getBytes(StandardCharsets.UTF_8);
        final ByteBuffer buffer = ByteBuffer.allocate(8 + messageBytes.length);
        buffer.put((byte) 0x11).put((byte) (TtsResponseV3.MESSAGE_TYPE_ERROR << 4)).put((byte) 0).put((byte) 0);
        buffer.putInt(code).put(messageBytes);
        return buffer.array();
    }
}
