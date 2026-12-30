package com.jieli.bt.sdk.tool.ai.doubao.tts.model

import com.google.gson.annotations.SerializedName
import com.jieli.bt.sdk.tool.ai.doubao.basic.AIConfig

/**
 * RequestParams - V3 语音合成请求参数（req_params）
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @since 2026/10/20
 * @desc V3 单向流式请求体中的 req_params
 */
data class RequestParams(
    /**
     * 输入文本
     */
    val text: String,
    /**
     * 发音人（必须 2.0 音色 *_uranus_bigtts）
     */
    val speaker: String,
    /**
     * 音频参数
     */
    @SerializedName("audio_params") val audioParams: AudioParams = AudioParams(),
    /**
     * 用户自定义参数（JSON 字符串），如 {"disable_markdown_filter": true}
     */
    val additions: String? = null
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}
