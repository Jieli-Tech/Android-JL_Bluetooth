package com.jieli.bt.sdk.tool.ai.doubao.translate.model.response

import com.jieli.bt.sdk.tool.ai.doubao.basic.AIConfig

/**
 * ResponseMetaData
 * @author zqjasonZhong
 * @since 2025/3/25
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 回复元数据
 */
data class ResponseMetaData(
    /**
     * 请求ID
     */
    val RequestId: String,
    /**
     * 操作行为
     */
    val Action: String,
    /**
     * 版本
     */
    val Version: String,
    /**
     * 服务类型
     */
    val Service: String,
    /**
     * 地区
     */
    val Region: String,
    /**
     * 错误信息
     */
    var Error: Error? = null

) {

    override fun toString(): String {
        return AIConfig.gson.toJson(this)
    }
}