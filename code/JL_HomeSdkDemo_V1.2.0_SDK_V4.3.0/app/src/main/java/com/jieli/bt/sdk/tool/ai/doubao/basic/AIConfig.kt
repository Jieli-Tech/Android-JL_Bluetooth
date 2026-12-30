package com.jieli.bt.sdk.tool.ai.doubao.basic

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * AIConfig
 * @author zqjasonZhong
 * @since 2025/3/21
 * @email zhongzhuocheng@zh-jieli.com
 * @desc AI配置
 */
object AIConfig {
    val gson: Gson = GsonBuilder().setLenient().create()

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    /**
     * 机器翻译大模型专用 HTTP 客户端
     *
     * 大模型翻译实测经常超过 10s，不能复用 [client] 的读超时，否则现场只会看到“翻译失败”。
     */
    val mtHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    /* ---------------------------------------- *
     * 操作码
     * ---------------------------------------- */

    const val OP_TRANSLATE = 0x4010
    const val OP_TTS = 0x4011

    /* ---------------------------------------- *
     * 翻译配置 (旧版语音流翻译 SpeechTranslate，用于面对面翻译兜底)
     * ---------------------------------------- */

    const val API = "SpeechTranslate"
    const val VERSION = "2020-06-01"
    const val PATH = "/api/translate/speech/v1/"
    const val HOST = "translate.volces.com"
    const val SERVICE = "translate"
    const val REGION = "cn-north-1"

    /* ---------------------------------------- *
     * 统一鉴权
     * ---------------------------------------- */

    /** 新版控制台统一 API Key 请求头（openspeech 语音侧：TTS/AST 共用） */
    const val HEADER_API_KEY = "X-Api-Key"


    /* ---------------------------------------- *
     * 语音合成配置 (V3 单向流式 WebSocket)
     * ---------------------------------------- */

    const val TTS_API_URL = "wss://openspeech.bytedance.com/api/v3/tts/unidirectional/stream"

    /** 旧版 TTS V1（仅用于历史二维码只有 appId/accessToken 时的兼容回退） */
    const val TTS_V1_API_URL = "wss://openspeech.bytedance.com/api/v1/tts/ws_binary"
    const val TTS_HEADER_API_KEY = "X-Api-Key"
    const val TTS_HEADER_RESOURCE_ID = "X-Api-Resource-Id"
    const val TTS_HEADER_REQUEST_ID = "X-Api-Request-Id"

    /** 豆包语音合成大模型资源 ID（必须配 2.0 音色 *_uranus_bigtts） */
    const val TTS_RESOURCE_ID = "seed-tts-2.0"

    /* ---------------------------------------- *
     * 同声传译 AST v2.0 配置
     * ---------------------------------------- */

    const val AST_HOST = "openspeech.bytedance.com"
    const val AST_PATH = "/api/v4/ast/v2/translate"
    const val AST_RESOURCE_ID = "volc.service_type.10053"

    /** AST v2 模式 */
    const val AST_MODE_S2T = "s2t"  // Speech-to-Text（字幕 + 由 App 侧 TTS 播报）
    const val AST_MODE_S2S = "s2s"  // Speech-to-Speech（服务端直接返回 TTS 音频）

    /** AST v2 话务会话建立超时（ms）：超时未收到 SessionStarted 视为连接失败 */
    const val AST_READY_TIMEOUT_MS = 8000L

    /* ---------------------------------------- *
     * 机器翻译大模型 (文本) 配置
     * ---------------------------------------- */

    const val MT_API_URL =
        "https://openspeech.bytedance.com/api/v3/machine_translation/matx_translate"
    const val MT_RESOURCE_ID = "volc.speech.mt"
    const val MT_HEADER_RESOURCE_ID = "X-Api-Resource-Id"
    const val MT_HEADER_REQUEST_ID = "X-Api-Request-Id"
    const val MT_CODE_SUCCESS = 20000000
}