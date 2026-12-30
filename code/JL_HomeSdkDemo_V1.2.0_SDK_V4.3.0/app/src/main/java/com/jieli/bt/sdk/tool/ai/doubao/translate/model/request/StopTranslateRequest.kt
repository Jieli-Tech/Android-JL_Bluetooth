package com.jieli.bt.sdk.tool.ai.doubao.translate.model.request

import com.jieli.bt.sdk.tool.ai.doubao.basic.AIConfig

/**
 * StopTranslateRequest
 * @author zqjasonZhong
 * @since 2025/3/25
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 停止翻译指令
 */
data class StopTranslateRequest(
    /**
     * 是否发完音频数据
     */
    val End: Boolean = true
){

    override fun toString(): String {
        return AIConfig.gson.toJson(this)
    }
}