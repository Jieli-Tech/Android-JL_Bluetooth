package com.jieli.bt.sdk.tool.ai.doubao.translate.model.request

import com.jieli.bt.sdk.tool.ai.doubao.basic.AIConfig

/**
 * HotWord
 * @author zqjasonZhong
 * @since 2025/3/25
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 热词
 */
data class HotWord(
    /**
     * 单词
     */
    val Word: String,
    /**
     * 占比
     */
    val Scale: Int
) {

    override fun toString(): String {
        return AIConfig.gson.toJson(this)
    }
}