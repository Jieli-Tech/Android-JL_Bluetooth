package com.jieli.bt.sdk.tool.ai.doubao.tts.model

import com.google.gson.annotations.SerializedName
import com.jieli.bt.sdk.tool.ai.doubao.basic.AIConfig

/**
 * LegacyTtsRequest
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @since 2026/10/20
 * @desc 旧版 TTS V1 请求（仅用于历史二维码只有 appId/accessToken 时的兼容回退）
 */
data class LegacyTtsRequest(
    val app: LegacyApp,
    val user: User,
    val audio: LegacyAudio,
    val request: LegacyRequest
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}

data class LegacyApp(
    @SerializedName("appid") val appId: String,
    val token: String = "",
    val cluster: String = "volcano_tts"
)

data class LegacyAudio(
    @SerializedName("voice_type") val voiceType: String,
    val encoding: String = "pcm",
    val rate: Int = 16000,
    @SerializedName("BitRate") val bitRate: Int = 16
)

data class LegacyRequest(
    @SerializedName("reqid") val reqId: String,
    val text: String,
    val operation: String = "submit"
)
