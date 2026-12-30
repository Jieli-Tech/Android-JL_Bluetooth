package com.jieli.bt.sdk.tool.ai.doubao.translate.model.request

import com.jieli.bt.sdk.tool.ai.doubao.basic.AIConfig

/**
 * TranslateDataRequest
 * @author zqjasonZhong
 * @since 2025/3/25
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译数据指令
 */
data class TranslateDataRequest(
    /**
     * 音频数据
     */
    val AudioData: String
) {

    override fun toString(): String {
        return AIConfig.gson.toJson(this)
    }
}