package com.jieli.bt.sdk.tool.ai.doubao.basic

import com.jieli.bt.sdk.data.ai.AiAuthMessage
import com.jieli.bt.sdk.tool.configure.ConfigurationKit

/**
 * AiKeys
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @since 2026/10/20
 * @desc AI 服务鉴权 Key 统一入口
 *
 * - openspeech 语音侧（TTS / AST / 机器翻译）统一使用 [speech]（请求头 X-Api-Key）；
 * - 兼容历史二维码：新版优先取 tts.apiKey / translation.apiKey，取不到时由调用方回退旧 AK/SK 或 appId/token。
 */
object AiKeys {

    /**
     * openspeech 统一语音侧 API Key
     *
     * 服务端下发时 tts 与 translation 的 apiKey 通常相同，任取一处即可；
     * 优先 TTS（TTS V3 必需），再回退翻译分片。
     */
    @JvmStatic
    fun speech(): String = speechOf(ConfigurationKit.getInstance().getAiAuthMessage())

    /**
     * 从指定的认证信息中取语音侧 Key，空串表示不可用
     */
    @JvmStatic
    fun speechOf(message: AiAuthMessage?): String {
        if (null == message) return ""
        return message.getDoubaoTTSMessage()?.apiKey?.takeIf { it.isNotEmpty() }
            ?: message.getDoubaoTranslationMessage()?.apiKey?.takeIf { it.isNotEmpty() }
            ?: ""
    }
}
