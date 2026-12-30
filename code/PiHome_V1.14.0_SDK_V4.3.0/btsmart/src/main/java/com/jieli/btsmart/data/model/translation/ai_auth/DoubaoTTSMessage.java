package com.jieli.btsmart.data.model.translation.ai_auth;

import com.jieli.btsmart.tool.ai.doubao.basic.AIConfig;

/**
 * DoubaoTTSMessage
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 豆包语音合成认证信息
 * @since 2025/9/15
 */
public class DoubaoTTSMessage {

    /**
     * 应用标识
     */
    private String appId;
    /**
     * 访问凭证
     */
    private String accessToken;
    /**
     * 加密密钥
     */
    private String secretKey;
    /**
     * 豆包大模型统一语音侧 API KEY (openspeech: TTS/AST/MT 共用)
     * <p>
     * 新版二维码才有该字段；旧版二维码为 null，此时继续使用 appId/accessToken 的 TTS V1 链路。
     * </p>
     */
    private String apiKey;

    public DoubaoTTSMessage(String appId, String accessToken, String secretKey) {
        this.appId = appId;
        this.accessToken = accessToken;
        this.secretKey = secretKey;
    }

    public String getAppId() {
        return appId;
    }

    public void setAppId(String appId) {
        this.appId = appId;
    }

    public String getAccessToken() {
        return accessToken;
    }

    public void setAccessToken(String accessToken) {
        this.accessToken = accessToken;
    }

    public String getSecretKey() {
        return secretKey;
    }

    public void setSecretKey(String secretKey) {
        this.secretKey = secretKey;
    }

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    @Override
    public String toString() {
        return AIConfig.gson.toJson(this);
    }
}
