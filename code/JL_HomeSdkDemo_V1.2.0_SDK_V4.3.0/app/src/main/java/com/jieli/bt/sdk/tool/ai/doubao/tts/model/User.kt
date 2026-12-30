package com.jieli.bt.sdk.tool.ai.doubao.tts.model

import com.jieli.bt.sdk.tool.ai.doubao.basic.AIConfig

/**
 * User - TTS 用户信息
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @since 2026/10/20
 * @desc V3 单向流式请求的 user 字段
 */
data class User(
    val uid: String
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}
