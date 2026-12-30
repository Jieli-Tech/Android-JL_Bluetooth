package com.jieli.btsmart.tool.ai.doubao.translate.model.response;

import com.jieli.btsmart.tool.ai.doubao.basic.AIConfig;
import com.jieli.btsmart.tool.ai.doubao.translate.model.request.MachineTranslateRequest;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * MachineTranslateModelTest
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 机器翻译V3请求/响应解析测试
 * @since 2026/10/29
 */
public class MachineTranslateModelTest {

    @Test
    public void parseSuccessResponse() {
        final String json = "{\"code\":20000000,\"message\":\"ok\",\"data\":{\"translation_list\":["
                + "{\"translation\":\"hello\",\"detected_source_language\":\"zh\","
                + "\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":2,\"total_tokens\":3}}]}}";
        final MachineTranslateResponse response = AIConfig.gson.fromJson(json, MachineTranslateResponse.class);
        assertEquals(AIConfig.MT_CODE_SUCCESS, response.getCode());
        assertEquals(1, response.getData().getTranslationList().size());
        final MachineTranslateItem item = response.getData().getTranslationList().get(0);
        assertEquals("hello", item.getTranslation());
        assertEquals("zh", item.getDetectedSourceLanguage());
        assertEquals(Integer.valueOf(3), item.getUsage().getTotalTokens());
    }

    @Test
    public void requestOmitsNullSourceLanguage() {
        final MachineTranslateRequest request = new MachineTranslateRequest(null, "en", Arrays.asList("你好"));
        final String json = request.toString();
        assertFalse(json.contains("source_language"));
        assertTrue(json.contains("\"target_language\":\"en\""));
        assertTrue(json.contains("\"text_list\""));
    }

    @Test
    public void requestIncludesSourceLanguage() {
        final MachineTranslateRequest request = new MachineTranslateRequest("zh", "en", Arrays.asList("你好"));
        assertTrue(request.toString().contains("\"source_language\":\"zh\""));
    }

    @Test
    public void missFieldsAreNull() {
        final MachineTranslateResponse response = AIConfig.gson.fromJson("{}", MachineTranslateResponse.class);
        assertEquals(0, response.getCode());
        assertNull(response.getData());
    }
}
