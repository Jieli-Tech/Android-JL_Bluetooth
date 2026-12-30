package com.jieli.bt.sdk.data.ai

import com.jieli.bt.sdk.tool.ai.doubao.basic.AIConfig

/**
 * DoubaoTranslationMsg
 * @author zqjasonZhong
 * @since 2025/7/24
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 豆包云翻译认证信息
 */
class DoubaoTranslationMessage(
    /**
     * 访问密钥
     */
    var accessKey: String,
    /**
     * 加密密钥
     */
    var secretKey: String,
    /**
     * 火山方舟 API Key (用于同声传译)
     */
    var apiKey: String = "") {


    override fun toString(): String {
        return AIConfig.gson.toJson(this)
    }
}