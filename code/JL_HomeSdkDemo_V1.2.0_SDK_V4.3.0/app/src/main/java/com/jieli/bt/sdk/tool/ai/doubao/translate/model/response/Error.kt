package com.jieli.bt.sdk.tool.ai.doubao.translate.model.response

import com.jieli.bt.sdk.tool.ai.doubao.basic.AIConfig

/**
 * Error
 * @author zqjasonZhong
 * @since 2025/4/8
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 错误信息
 */
data class Error(val Code: String, val Message: String){

    override fun toString(): String {
        return AIConfig.gson.toJson(this)
    }
}
