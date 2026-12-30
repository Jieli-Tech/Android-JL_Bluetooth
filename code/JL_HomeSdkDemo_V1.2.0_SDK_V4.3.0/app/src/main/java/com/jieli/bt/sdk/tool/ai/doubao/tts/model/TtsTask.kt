package com.jieli.bt.sdk.tool.ai.doubao.tts.model

import com.jieli.bluetooth.bean.translation.TranslationResult
import com.jieli.bt.sdk.tool.ai.doubao.tts.AssistantVoice
import com.jieli.bt.sdk.tool.ai.doubao.tts.OnTtsResultCallback

/**
 * TtsTask
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @since 2026/10/20
 * @desc 单条 TTS 任务（只合成译文用于播报/下发；原文不合成，避免增加首句延时）
 */
data class TtsTask(
    /**
     * 翻译结果（含译文文本、目标语种与 audioType/source 声明）
     */
    val translationResult: TranslationResult,
    /**
     * 下发设备时的音频来源
     */
    val audioSource: Int,
    /**
     * 下发设备时的音频类型（OPUS/JLA_V2）
     */
    val audioType: Int,
    /**
     * 是否本地播报（A2DP/扬声器）
     */
    val isLocalPlay: Boolean,
    /**
     * 是否强制外放（扬声器路由）
     */
    val isUseSpeaker: Boolean,
    /**
     * 结果回调
     */
    val callback: OnTtsResultCallback?
) {

    fun buildTtsRequest(text: String?, language: String?): TtsRequest? {
        if (text.isNullOrEmpty()) return null
        return TtsRequest(
            User("uid_${System.currentTimeMillis()}"),
            RequestParams(
                text = text,
                speaker = AssistantVoice.voiceFor(language)
            )
        )
    }
}
