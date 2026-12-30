package com.jieli.bt.sdk.data.ai

import com.jieli.bt.sdk.tool.ai.doubao.basic.AIConfig

/**
 * DoubaoTTSMessage
 * @author zqjasonZhong
 * @since 2025/7/24
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 豆包语音合成认证信息
 *
 * 新版鉴权只下发 [apiKey]（openspeech 统一语音侧 Key，TTS/AST 共用）；
 * 旧版二维码仍可能只有 appId/accessToken/secretKey，保留字段以兼容历史二维码。
 */
class DoubaoTTSMessage(
    /**
     * 应用标识（旧版 V1 TTS）
     */
    var appId: String = "",
    /**
     * 访问凭证（旧版 V1 TTS）
     */
    var accessToken: String = "",
    /**
     * 加密密钥（旧版，预留）
     */
    var secretKey: String = "",
    /**
     * openspeech 统一 API Key（新版 V3 TTS，请求头 X-Api-Key）
     */
    var apiKey: String = ""
) {

    override fun toString(): String {
        return AIConfig.gson.toJson(this)
    }
}
