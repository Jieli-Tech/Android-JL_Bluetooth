package com.jieli.bt.sdk.tool.ai.doubao.tts.model

import com.google.gson.annotations.SerializedName
import com.jieli.bt.sdk.tool.ai.doubao.basic.AIConfig

/**
 * AudioParams - V3 语音合成音频参数（req_params.audio_params）
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @since 2026/10/20
 * @desc 流式场景固定使用 pcm/16k，便于边合成边编码下发或 AudioTrack 播放
 */
data class AudioParams(
    /**
     * 音频编码格式：mp3 / ogg_opus / pcm
     */
    val format: String = FORMAT_PCM,
    /**
     * 采样率
     */
    @SerializedName("sample_rate") val sampleRate: Int = SAMPLE_RATE
) {
    companion object {
        const val FORMAT_PCM = "pcm"
        const val FORMAT_MP3 = "mp3"
        const val FORMAT_OGG_OPUS = "ogg_opus"

        /** 与设备音频链路、TtsStreamPlayer 保持一致 */
        const val SAMPLE_RATE = 16000
    }

    override fun toString(): String = AIConfig.gson.toJson(this)
}
