package com.jieli.btsmart.tool.ai.doubao.basic;

import androidx.annotation.Nullable;

import com.jieli.btsmart.data.model.translation.ai_auth.AIAuthMessage;
import com.jieli.btsmart.data.model.translation.ai_auth.DoubaoTranslationMessage;
import com.jieli.btsmart.data.model.translation.ai_auth.DoubaoTTSMessage;
import com.jieli.btsmart.tool.configure.ConfigureKit;

/**
 * AiKeys
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc AI服务鉴权Key统一入口
 * @since 2026/10/29
 */
public class AiKeys {

    /**
     * openspeech统一API Key (X-Api-Key)
     * <p>
     * 取值优先级: DoubaoTTSMessage.apiKey -> DoubaoTranslationMessage.apiKey。
     * 服务端下发时两者应为同一个语音侧Key，兼容只下发其中一处的历史数据。
     * 旧版二维码没有apiKey字段，返回空串，由调用方回退旧链路。
     * </p>
     *
     * @return String API Key, 不可用返回空串
     */
    public static String speech() {
        return speechOf(ConfigureKit.getInstance().getAIAuthMessage());
    }

    /**
     * 从指定认证信息中取openspeech语音侧Key
     *
     * @param message AIAuthMessage 认证信息
     * @return String API Key, 不可用返回空串
     */
    public static String speechOf(@Nullable AIAuthMessage message) {
        if (null == message || !message.isValid()) return "";
        final DoubaoTTSMessage ttsMessage = message.getDoubaoTTSMessage();
        String apiKey = null == ttsMessage ? null : ttsMessage.getApiKey();
        if (null != apiKey && !apiKey.isEmpty()) return apiKey;
        final DoubaoTranslationMessage translationMessage = message.getDoubaoTranslationMessage();
        apiKey = null == translationMessage ? null : translationMessage.getApiKey();
        return null == apiKey ? "" : apiKey;
    }
}
