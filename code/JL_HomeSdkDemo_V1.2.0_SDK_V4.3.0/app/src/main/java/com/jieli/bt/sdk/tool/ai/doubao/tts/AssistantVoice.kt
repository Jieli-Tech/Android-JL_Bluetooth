package com.jieli.bt.sdk.tool.ai.doubao.tts

import com.jieli.bt.sdk.tool.ai.doubao.translate.model.Language.Language

/**
 * AssistantVoice
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @since 2026/10/20
 * @desc 翻译播报音色
 *
 * 注意：TTS V3 的 resource id 是 seed-tts-2.0，只能用 2.0 音色（*_uranus_bigtts）。
 * 误配 1.0 音色（*_mars_bigtts 等）会返回 55000000 resource ID is mismatched。
 */
object AssistantVoice {

    /** 中文（含繁中）默认音色：知性灿灿 2.0，同时支持中英文 */
    private const val DEFAULT_VOICE = "zh_female_cancan_uranus_bigtts"

    /** 日语默认音色：Hana 2.0 */
    private const val VOICE_JA = "ja_female_bv522_uranus_bigtts"

    /**
     * 按目标语种解析音色
     */
    fun voiceFor(language: String?): String {
        return when (language) {
            Language.LANG_JA -> VOICE_JA
            else -> DEFAULT_VOICE
        }
    }
}
