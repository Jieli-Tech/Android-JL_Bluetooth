package com.jieli.bt.sdk.tool.ai.doubao.translate.model.request

import com.jieli.bt.sdk.tool.ai.doubao.basic.AIConfig

/**
 * TranslateConfigRequest
 * @author zqjasonZhong
 * @since 2025/3/25
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译配置指令
 */
data class TranslateConfigRequest(
    /**
     * 配置
     */
    val Configuration: Configuration
){

    override fun toString(): String {
        return AIConfig.gson.toJson(this)
    }
}