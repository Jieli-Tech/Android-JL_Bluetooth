package com.jieli.bt.sdk.tool.ai.doubao.translate.model.request

import com.jieli.bt.sdk.tool.ai.doubao.basic.AIConfig

/**
 * Configuration
 * @author zqjasonZhong
 * @since 2025/3/25
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译配置
 */
data class Configuration(
    /**
     * 源语言
     */
    val SourceLanguage: String,
    /**
     * 目标语言
     */
    val TargetLanguages: List<String>,
    /**
     * 热词
     */
    val HotWordList: List<HotWord> = emptyList()
){

    override fun toString(): String {
        return AIConfig.gson.toJson(this)
    }
}