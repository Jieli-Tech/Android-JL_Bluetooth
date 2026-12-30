package com.jieli.bt.sdk.tool.ai.doubao.translate.model.response

import com.jieli.bt.sdk.tool.ai.doubao.basic.AIConfig

/**
 * TranslationResponse
 * @author zqjasonZhong
 * @since 2025/3/25
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译结果回复
 */
data class TranslationResponse(
    /**
     * 翻译结果
     */
    val Subtitle: Subtitle? = null,
    /**
     * 回复元数据
     */
    val ResponseMetaData: ResponseMetaData? = null
){

    override fun toString(): String {
        return AIConfig.gson.toJson(this)
    }
}