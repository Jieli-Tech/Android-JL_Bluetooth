package com.jieli.bt.sdk.tool.ai.doubao.tts.model

import com.google.gson.annotations.SerializedName
import com.jieli.bt.sdk.tool.ai.doubao.basic.AIConfig

/**
 * TtsRequest - V3 TTS 单向流式请求（sendText 帧负载）
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @since 2026/10/20
 * @desc 对应 wss://openspeech.bytedance.com/api/v3/tts/unidirectional/stream 的请求体：
 * {
 *   "user": {"uid": "..."},
 *   "req_params": {
 *     "text": "...",
 *     "speaker": "...",
 *     "audio_params": {"format": "pcm", "sample_rate": 16000}
 *   }
 * }
 */
data class TtsRequest(
    /**
     * 用户信息
     */
    val user: User,
    /**
     * 请求参数
     */
    @SerializedName("req_params") val reqParams: RequestParams
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}
