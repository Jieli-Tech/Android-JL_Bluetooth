package com.jieli.bt.sdk.tool.ai.doubao.translate.model.response

import com.jieli.bt.sdk.tool.ai.doubao.basic.AIConfig

/**
 * Subtitle
 * @author zqjasonZhong
 * @since 2025/3/25
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译结果
 */
data class Subtitle(
    /**
     * 翻译结果
     */
    val Text: String,
    /**
     * 文本识别的开始时间
     */
    val BeginTime: Int,
    /**
     * 文本识别的结束时间
     */
    val EndTime: Int,
    /**
     * 文本是否确定
     */
    val Definite: Boolean? = null,
    /**
     * 语言
     */
    val Language: String? = null,
    /**
     * 序列号
     */
    val Sequence: Int
) {
    override fun toString(): String {
        return AIConfig.gson.toJson(this)
    }
}