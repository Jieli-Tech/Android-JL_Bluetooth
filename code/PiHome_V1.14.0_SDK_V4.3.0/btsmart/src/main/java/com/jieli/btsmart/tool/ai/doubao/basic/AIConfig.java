package com.jieli.btsmart.tool.ai.doubao.basic;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.jieli.btsmart.BuildConfig;

import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.logging.HttpLoggingInterceptor;

/**
 * AIConfig
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc AI配置
 * @since 2025/6/24
 */
public class AIConfig {

    public static final Gson gson = new GsonBuilder().setLenient().create();

    public static final OkHttpClient httpClient = buildOKHttpClient();

    /**
     * 机器翻译大模型专用HTTP客户端
     * <p>
     * 不能复用 [httpClient]（读超时10s）：大模型翻译实测常见10s以上，10s一到直接
     * SocketTimeoutException，现场表现为“翻译失败”且看不出是超时。
     * </p>
     */
    public static final OkHttpClient mtHttpClient = buildMtHttpClient();

    /* ---------------------------------------- *
     * 操作码
     * ---------------------------------------- */

    public static final int OP_TRANSLATE = 0x4010;
    public static final int OP_TTS = 0x4011;

    /* ---------------------------------------- *
     * 鉴权配置
     * ---------------------------------------- */

    public static final String KEY_ACTION = "Action";
    public static final String KEY_VERSION = "Version";

    public static final String KEY_HOST = "Host";
    public static final String KEY_X_DATE = "X-Date";
    public static final String KEY_X_CONTENT_SHA256 = "X-Content-Sha256";
    public static final String KEY_CONTENT_TYPE = "Content-Type";
    public static final String KEY_AUTHORIZATION = "Authorization";
    public static final String KEY_URL = "URL";

    /**
     * 新版控制台统一API Key请求头 (openspeech 语音侧: TTS/AST/MT 共用)
     */
    public static final String HEADER_API_KEY = "X-Api-Key";

    public static final String METHOD_GET = "GET";
    public static final String METHOD_POST = "POST";

    /* ---------------------------------------- *
     * 翻译配置
     * ---------------------------------------- */

    public static final String API = "SpeechTranslate";
    public static final String VERSION = "2020-06-01";
    public static final String PATH = "/api/translate/speech/v1/";
    public static final String HOST = "translate.volces.com";
    public static final String SERVICE = "translate";
    public static final String REGION = "cn-north-1";
    public static final String TRANSLATE_ACTION = "TranslateText";
    public static final String TRANSLATE_TEXT_HOST = "translate.volcengineapi.com";
    public static final String TRANSLATE_TEXT_PATH = "/";

    /* ---------------------------------------- *
     * 机器翻译大模型(文本翻译) V3 配置
     * ---------------------------------------- */

    public static final String MT_API_URL = "https://openspeech.bytedance.com/api/v3/machine_translation/matx_translate";
    public static final String MT_RESOURCE_ID = "volc.speech.mt";
    public static final String MT_HEADER_RESOURCE_ID = "X-Api-Resource-Id";
    public static final String MT_HEADER_REQUEST_ID = "X-Api-Request-Id";
    /**
     * 业务成功码
     */
    public static final int MT_CODE_SUCCESS = 20000000;

    /* ---------------------------------------- *
     * 同声传译 AST v2.0 配置
     * ---------------------------------------- */

    public static final String AST_HOST = "openspeech.bytedance.com";
    public static final String AST_PATH = "/api/v4/ast/v2/translate";
    public static final String AST_RESOURCE_ID = "volc.service_type.10053";
    public static final String AST_HEADER_RESOURCE_ID = "X-Api-Resource-Id";
    public static final String AST_HEADER_CONNECT_ID = "X-Api-Connect-Id";

    /**
     * 语音转文字(只需要译文文本，TTS由App自行合成)
     */
    public static final String AST_MODE_S2T = "s2t";
    /**
     * 语音转语音(包含服务端TTS音频)
     */
    public static final String AST_MODE_S2S = "s2s";

    /* ---------------------------------------- *
     * 语音合成 V3 配置 (单向流式WebSocket)
     * ---------------------------------------- */

    /**
     * V3单向流式TTS地址
     */
    public static final String TTS_V3_API_URL = "wss://openspeech.bytedance.com/api/v3/tts/unidirectional/stream";
    public static final String TTS_HEADER_API_KEY = "X-Api-Key";
    public static final String TTS_HEADER_RESOURCE_ID = "X-Api-Resource-Id";
    public static final String TTS_HEADER_REQUEST_ID = "X-Api-Request-Id";
    /**
     * 豆包语音合成大模型资源ID(新版控制台 X-Api-Key 鉴权, seed-tts-2.0 = 模型2.0音色)
     */
    public static final String TTS_RESOURCE_ID = "seed-tts-2.0";

    /* ---------------------------------------- *
     * 语音合成 V1 配置 (旧版二维码兜底)
     * ---------------------------------------- */

    public static final String TTS_API_URL = "wss://openspeech.bytedance.com/api/v1/tts/ws_binary";


    private static OkHttpClient buildOKHttpClient() {
        OkHttpClient.Builder builder = new OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS);
        return applyDebugLogging(builder).build();
    }

    /**
     * 机器翻译大模型HTTP客户端: 连接10s, 读/写30s
     */
    private static OkHttpClient buildMtHttpClient() {
        OkHttpClient.Builder builder = new OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS);
        return applyDebugLogging(builder).build();
    }

    private static OkHttpClient.Builder applyDebugLogging(OkHttpClient.Builder builder) {
        if (BuildConfig.DEBUG) {
            builder.addInterceptor(new HttpLoggingInterceptor()
                    .setLevel(HttpLoggingInterceptor.Level.BODY));
        }
        return builder;
    }
}
