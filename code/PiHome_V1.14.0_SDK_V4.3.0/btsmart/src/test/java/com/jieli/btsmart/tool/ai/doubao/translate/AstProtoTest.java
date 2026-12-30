package com.jieli.btsmart.tool.ai.doubao.translate;

import org.junit.Test;

import data.speech.ast.AstService;
import data.speech.common.Rpcmeta;
import data.speech.event.Events;
import data.speech.understanding.AuBase;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * AstProtoTest
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc AST v2 protobuf请求/响应测试
 * @since 2026/10/29
 */
public class AstProtoTest {

    @Test
    public void buildStartSessionRequest() throws Exception {
        final AstService.TranslateRequest request = AstService.TranslateRequest.newBuilder()
                .setRequestMeta(Rpcmeta.RequestMeta.newBuilder().setSessionID("session-1"))
                .setEvent(Events.Type.StartSession)
                .setUser(AuBase.User.newBuilder().setUid("uid").setDid("PiHome").setPlatform("Android"))
                .setSourceAudio(AuBase.Audio.newBuilder().setFormat("wav").setRate(16000).setBits(16).setChannel(1))
                .setRequest(AstService.ReqParams.newBuilder()
                        .setMode("s2t")
                        .setSourceLanguage("zh")
                        .setTargetLanguage("en")
                        .setEnableSourceLanguageDetect(true))
                .build();
        final AstService.TranslateRequest parsed = AstService.TranslateRequest.parseFrom(request.toByteArray());
        assertEquals(Events.Type.StartSession, parsed.getEvent());
        assertEquals("session-1", parsed.getRequestMeta().getSessionID());
        assertEquals("s2t", parsed.getRequest().getMode());
        assertEquals("zh", parsed.getRequest().getSourceLanguage());
        assertEquals("en", parsed.getRequest().getTargetLanguage());
        assertEquals(16000, parsed.getSourceAudio().getRate());
    }

    @Test
    public void buildAudioRequest() throws Exception {
        final byte[] pcm = new byte[]{1, 2, 3, 4};
        final AstService.TranslateRequest request = AstService.TranslateRequest.newBuilder()
                .setRequestMeta(Rpcmeta.RequestMeta.newBuilder().setSessionID("session-1"))
                .setEvent(Events.Type.TaskRequest)
                .setSourceAudio(AuBase.Audio.newBuilder()
                        .setBinaryData(com.google.protobuf.ByteString.copyFrom(pcm)))
                .build();
        final AstService.TranslateRequest parsed = AstService.TranslateRequest.parseFrom(request.toByteArray());
        assertEquals(Events.Type.TaskRequest, parsed.getEvent());
        assertEquals(4, parsed.getSourceAudio().getBinaryData().size());
    }

    @Test
    public void parseTranslationResponse() throws Exception {
        final AstService.TranslateResponse response = AstService.TranslateResponse.newBuilder()
                .setEvent(Events.Type.TranslationSubtitleEnd)
                .setText("hello")
                .setStartTime(10)
                .setEndTime(20)
                .setResponseMeta(Rpcmeta.ResponseMeta.newBuilder().setSessionID("session-1"))
                .build();
        final AstService.TranslateResponse parsed = AstService.TranslateResponse.parseFrom(response.toByteArray());
        assertEquals(Events.Type.TranslationSubtitleEnd, parsed.getEvent());
        assertEquals("hello", parsed.getText());
        assertEquals(10, parsed.getStartTime());
        assertEquals(20, parsed.getEndTime());
    }

    @Test
    public void sessionEventsHaveExpectedNumbers() {
        assertEquals(100, Events.Type.StartSession.getNumber());
        assertEquals(102, Events.Type.FinishSession.getNumber());
        assertEquals(150, Events.Type.SessionStarted.getNumber());
        assertEquals(152, Events.Type.SessionFinished.getNumber());
        assertEquals(200, Events.Type.TaskRequest.getNumber());
        assertTrue(Events.Type.TranslationSubtitleEnd.getNumber() == 655);
    }
}
