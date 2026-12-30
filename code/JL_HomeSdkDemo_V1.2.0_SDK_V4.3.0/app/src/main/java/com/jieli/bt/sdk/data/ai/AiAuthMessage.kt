package com.jieli.bt.sdk.data.ai

import com.google.gson.JsonSyntaxException
import com.jieli.bt.sdk.tool.ai.doubao.basic.AIConfig
import java.util.Calendar

/**
 * AiAuthMessage
 * @author zqjasonZhong
 * @since 2025/7/23
 * @email zhongzhuocheng@zh-jieli.com
 * @desc AI认证信息
 */
class AiAuthMessage(
    /**
     * 平台
     */
    var platform: String = PLATFORM_DOUBAO,
    /**
     * 翻译功能认证信息
     */
    var translation: String? = null,
    /**
     * TTS功能认证信息
     */
    var tts: String? = null,
    /**
     * 更新时间戳
     *
     * 单位: 毫秒
     */
    var updateTime: Long = 0,
    /**
     * 有效期
     *
     * 单位: 秒
     */
    var validity: Long = VALIDITY,
) {

    companion object {

        const val PLATFORM_DOUBAO = "doubao"

        const val VALIDITY: Long = 3600 * 24 * 7
    }

    fun isValid(): Boolean {
        val validityTime = updateTime + validity * 1000
        val currentTime = Calendar.getInstance().timeInMillis
        return currentTime <= validityTime
    }

    fun getDoubaoTranslationMessage(): DoubaoTranslationMessage? {
        if (translation.isNullOrEmpty() || platform != PLATFORM_DOUBAO) return null
        try {
            return AIConfig.gson.fromJson(translation, DoubaoTranslationMessage::class.java)
        } catch (_: JsonSyntaxException) {

        }
        return null
    }

    fun getDoubaoTTSMessage(): DoubaoTTSMessage? {
        if (tts.isNullOrEmpty() || platform != PLATFORM_DOUBAO) return null
        try {
            return AIConfig.gson.fromJson(tts, DoubaoTTSMessage::class.java)
        } catch (_: JsonSyntaxException) {

        }
        return null
    }

    override fun toString(): String {
        return AIConfig.gson.toJson(this)
    }
}