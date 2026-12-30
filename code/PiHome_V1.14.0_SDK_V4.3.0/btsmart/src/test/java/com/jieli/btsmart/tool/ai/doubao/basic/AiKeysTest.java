package com.jieli.btsmart.tool.ai.doubao.basic;

import com.jieli.btsmart.data.model.translation.ai_auth.AIAuthMessage;
import com.jieli.btsmart.data.model.translation.ai_auth.DoubaoTranslationMessage;
import com.jieli.btsmart.data.model.translation.ai_auth.DoubaoTTSMessage;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * AiKeysTest
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 语音侧API Key解析测试
 * @since 2026/10/29
 */
public class AiKeysTest {

    @Test
    public void ttsApiKeyHasPriority() {
        final AIAuthMessage message = buildMessage("translation-key", "tts-key", System.currentTimeMillis());
        assertEquals("tts-key", AiKeys.speechOf(message));
    }

    @Test
    public void fallbackToTranslationApiKey() {
        final AIAuthMessage message = buildMessage("translation-key", null, System.currentTimeMillis());
        assertEquals("translation-key", AiKeys.speechOf(message));
    }

    @Test
    public void oldQrHasNoApiKey() {
        final AIAuthMessage message = buildMessage(null, null, System.currentTimeMillis());
        assertEquals("", AiKeys.speechOf(message));
    }

    @Test
    public void expiredAuthReturnsEmpty() {
        final AIAuthMessage message = buildMessage(null, "tts-key",
                System.currentTimeMillis() - AIAuthMessage.VALIDITY * 1000 - 1000);
        assertEquals("", AiKeys.speechOf(message));
    }

    @Test
    public void nullAuthReturnsEmpty() {
        assertEquals("", AiKeys.speechOf(null));
    }

    private static AIAuthMessage buildMessage(String translationApiKey, String ttsApiKey, long updateTime) {
        final DoubaoTranslationMessage translation = new DoubaoTranslationMessage("ak", "sk");
        translation.setApiKey(translationApiKey);
        final DoubaoTTSMessage tts = new DoubaoTTSMessage("app", "token", "sk2");
        tts.setApiKey(ttsApiKey);
        return new AIAuthMessage(translation.toString(), tts.toString(), updateTime);
    }
}
