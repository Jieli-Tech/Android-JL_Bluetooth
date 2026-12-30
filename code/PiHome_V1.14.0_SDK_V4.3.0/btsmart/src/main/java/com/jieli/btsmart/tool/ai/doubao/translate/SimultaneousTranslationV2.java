package com.jieli.btsmart.tool.ai.doubao.translate;

import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.jieli.bluetooth.constant.ErrorCode;
import com.jieli.bluetooth.utils.JL_Log;
import com.jieli.btsmart.tool.ai.doubao.basic.AIConfig;
import com.jieli.btsmart.tool.ai.doubao.basic.AiKeys;
import com.jieli.btsmart.tool.ai.doubao.basic.WebSocketClient;

import java.util.UUID;

import data.speech.ast.AstService;
import data.speech.common.Rpcmeta;
import data.speech.event.Events;
import data.speech.understanding.AuBase;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/**
 * SimultaneousTranslationV2
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 豆包同声传译V2(AST v2)客户端
 * <p>
 * 协议流程:
 * 1. wss连接 -> 发送StartSession(100) [protobuf binary]
 * 2. 收到SessionStarted(150) -> 回调onReady
 * 3. 发送TaskRequest(200)循环发送音频 [raw PCM bytes]
 * 4. 收到SourceSubtitleStart/Response/End(650/651/652) -> 源语言字幕
 * 5. 收到TranslationSubtitleStart/Response/End(653/654/655) -> 译文
 * 6. 发送FinishSession(102) -> 收到SessionFinished(152) -> 回调onStop
 * </p>
 * @since 2026/10/29
 */
public class SimultaneousTranslationV2 {

    /**
     * 关闭握手异常兜底: 发起关闭后等待物理断开的超时(ms)
     */
    private static final long CLOSE_FINISH_TIMEOUT_MS = 1500L;
    /**
     * 等待SessionStarted(150)的超时(ms)
     * <p>
     * 弱网/服务端半开连接时连接已建立但会话迟迟不就绪: 此时音频会全部被丢弃,
     * 上层也会一直停在“翻译中”, 必须显式报错收尾, 交给上层重试。
     * </p>
     */
    private static final long READY_TIMEOUT_MS = 8000L;

    private final String tag = getClass().getSimpleName();

    /**
     * WebSocket客户端
     */
    private final WebSocketClient mWebSocketClient = new WebSocketClient();
    /**
     * 本会话创建的WebSocket
     */
    private volatile WebSocket mSessionSocket;
    /**
     * 是否工作中
     */
    private volatile boolean isWorking;
    /**
     * 会话是否已就绪(收到SessionStarted)
     */
    private volatile boolean isReady;
    /**
     * 是否用户主动停止
     */
    private volatile boolean isUserStop;
    /**
     * 当前会话回调
     */
    private volatile AstCallback mCallback;
    /**
     * 会话ID
     */
    private String sessionId = "";
    /**
     * 当前模式(s2t/s2s)
     */
    private String currentMode = AIConfig.AST_MODE_S2T;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable closeFinishWatchdog = this::onCloseFinishTimeout;
    private final Runnable readyWatchdog = this::onReadyTimeout;

    public boolean isWorking() {
        return isWorking;
    }

    public boolean isReady() {
        return isReady;
    }

    public String getCurrentMode() {
        return currentMode;
    }

    /**
     * 启动同声传译
     *
     * @param sourceLang String 源语言ISO 639-1
     * @param targetLang String 目标语言ISO 639-1
     * @param mode       String 模式: s2t / s2s
     * @param speakerId  String 发音人(s2s使用)
     * @param callback   AstCallback 回调
     */
    public void start(@NonNull String sourceLang, @NonNull String targetLang, @NonNull String mode,
                      @Nullable String speakerId, @NonNull AstCallback callback) {
        if (isWorking) {
            callback.onStop();
            return;
        }
        // 鉴权: 统一语音侧API Key(X-Api-Key), 与TTS/MT共用
        final String apiKey = AiKeys.speech();
        if (TextUtils.isEmpty(apiKey)) {
            callback.onError(ErrorCode.SUB_ERR_PARAMETER, "Missing speech API Key.");
            return;
        }
        currentMode = mode;
        sessionId = UUID.randomUUID().toString();
        mCallback = callback;
        final String url = "wss://" + AIConfig.AST_HOST + AIConfig.AST_PATH;
        JL_Log.d(tag, "start", "url : " + url + ", mode : " + mode
                + ", src : " + sourceLang + " -> tgt : " + targetLang
                + ", speaker : " + speakerId + ", sessionId : " + sessionId);
        isUserStop = false;
        isReady = false;
        isWorking = true;
        uiHandler.removeCallbacks(closeFinishWatchdog);
        // 握手看门狗: 服务端迟迟不回SessionStarted时主动失败, 避免界面无限等待
        uiHandler.removeCallbacks(readyWatchdog);
        uiHandler.postDelayed(readyWatchdog, READY_TIMEOUT_MS);

        final AstService.TranslateRequest startRequest = buildStartSessionRequest(sourceLang, targetLang, mode, speakerId);
        mSessionSocket = mWebSocketClient.start(new Request.Builder()
                .url(url)
                .header(AIConfig.HEADER_API_KEY, apiKey)
                .header(AIConfig.AST_HEADER_RESOURCE_ID, AIConfig.AST_RESOURCE_ID)
                .header(AIConfig.AST_HEADER_CONNECT_ID, sessionId)
                .build(), new WebSocketListener() {
            @Override
            public void onOpen(@NonNull WebSocket webSocket, @NonNull Response response) {
                JL_Log.i(tag, "onOpen", "connected, sending StartSession");
                mWebSocketClient.sendData(new ByteString(startRequest.toByteArray()));
            }

            @Override
            public void onMessage(@NonNull WebSocket webSocket, @NonNull String text) {
                // AST v2服务端只发二进制protobuf，不会走这里
                JL_Log.d(tag, "onMessage", "unexpected text : " + text);
            }

            @Override
            public void onMessage(@NonNull WebSocket webSocket, @NonNull ByteString bytes) {
                handleBinaryMessage(bytes.toByteArray(), callback);
            }

            @Override
            public void onFailure(@NonNull WebSocket webSocket, @NonNull Throwable t, @Nullable Response response) {
                JL_Log.w(tag, "onFailure", "error : " + t.getMessage());
                if (!isWorking) return;
                if (!isUserStop) {
                    callback.onError(ErrorCode.SUB_ERR_IO_EXCEPTION,
                            "AST connect failed : " + t.getMessage());
                }
                callbackStop(callback);
            }

            @Override
            public void onClosed(@NonNull WebSocket webSocket, int code, @NonNull String reason) {
                JL_Log.i(tag, "onClosed", "code : " + code + ", reason : " + reason);
                callbackStop(callback);
            }
        });
    }

    /**
     * 发送音频数据
     *
     * @param data byte[] PCM 16kHz/16bit/mono
     * @return boolean 发送结果
     */
    public boolean sendAudio(@NonNull byte[] data) {
        if (!isWorking || !isReady || null == data || data.length == 0) return false;
        final AstService.TranslateRequest request = AstService.TranslateRequest.newBuilder()
                .setRequestMeta(Rpcmeta.RequestMeta.newBuilder().setSessionID(sessionId))
                .setEvent(Events.Type.TaskRequest)
                .setSourceAudio(AuBase.Audio.newBuilder()
                        .setBinaryData(com.google.protobuf.ByteString.copyFrom(data)))
                .build();
        return mWebSocketClient.sendData(new ByteString(request.toByteArray()));
    }

    /**
     * 停止同声传译
     */
    public void stop() {
        JL_Log.d(tag, "stop", "isWorking : " + isWorking + ", isReady : " + isReady);
        // 用户主动停止时撤销握手看门狗, 避免停止过程中再报“握手超时”
        uiHandler.removeCallbacks(readyWatchdog);
        if (!isWorking) {
            mWebSocketClient.stop();
            return;
        }
        isUserStop = true;
        final AstService.TranslateRequest finishRequest = AstService.TranslateRequest.newBuilder()
                .setRequestMeta(Rpcmeta.RequestMeta.newBuilder().setSessionID(sessionId))
                .setEvent(Events.Type.FinishSession)
                .build();
        if (!mWebSocketClient.sendData(new ByteString(finishRequest.toByteArray()))) {
            mWebSocketClient.stopSocket(mSessionSocket);
        }
        armCloseWatchdog();
    }

    private AstService.TranslateRequest buildStartSessionRequest(@NonNull String sourceLang, @NonNull String targetLang,
                                                                @NonNull String mode, @Nullable String speakerId) {
        AstService.TranslateRequest.Builder builder = AstService.TranslateRequest.newBuilder()
                .setRequestMeta(Rpcmeta.RequestMeta.newBuilder().setSessionID(sessionId))
                .setEvent(Events.Type.StartSession)
                .setUser(AuBase.User.newBuilder()
                        .setUid(UUID.randomUUID().toString())
                        .setDid("PiHome")
                        .setPlatform("Android"))
                .setSourceAudio(AuBase.Audio.newBuilder()
                        .setFormat("wav")
                        .setRate(16000)
                        .setBits(16)
                        .setChannel(1))
                .setRequest(AstService.ReqParams.newBuilder()
                        .setMode(mode)
                        .setSourceLanguage(sourceLang)
                        .setTargetLanguage(targetLang)
                        .setSpeakerId(AIConfig.AST_MODE_S2S.equals(mode) && null != speakerId ? speakerId : "")
                        //源语言是用户在界面上明确选择的, 不能交给服务端逐句检测:
                        //短句/弱音时检测会把英文判成日语(日志中返回语种字段为"ja"), 译文随之变成"喂。"
                        .setEnableSourceLanguageDetect(false));
        if (AIConfig.AST_MODE_S2S.equals(mode)) {
            builder.setTargetAudio(AuBase.Audio.newBuilder()
                    .setFormat("pcm")
                    .setRate(16000));
        }
        return builder.build();
    }

    private void handleBinaryMessage(@NonNull byte[] bytes, @NonNull AstCallback callback) {
        if (!isWorking) return;
        try {
            final AstService.TranslateResponse response = AstService.TranslateResponse.parseFrom(bytes);
            final Events.Type event = response.getEvent();
            JL_Log.d(tag, "handleBinaryMessage", "<-- event : " + event
                    + ", text : " + response.getText() + ", audioLen : " + response.getData().size());
            if (event == Events.Type.SessionStarted) {
                uiHandler.removeCallbacks(readyWatchdog);
                isReady = true;
                callback.onReady();
            } else if (event == Events.Type.SourceSubtitleStart) {
                callback.onSourceSubtitleStart(response.getStartTime(), response.getSpkChg());
            } else if (event == Events.Type.SourceSubtitleResponse) {
                if (!TextUtils.isEmpty(response.getText())) {
                    callback.onSourceSubtitleText(response.getText());
                }
            } else if (event == Events.Type.SourceSubtitleEnd) {
                callback.onSourceSubtitleEnd(response.getStartTime(), response.getEndTime(), response.getText());
            } else if (event == Events.Type.TranslationSubtitleStart) {
                callback.onTranslationSubtitleStart(response.getStartTime(), response.getSpkChg());
            } else if (event == Events.Type.TranslationSubtitleResponse) {
                if (!TextUtils.isEmpty(response.getText())) {
                    callback.onTranslationSubtitleText(response.getText());
                }
            } else if (event == Events.Type.TranslationSubtitleEnd) {
                callback.onTranslationSubtitleEnd(response.getStartTime(), response.getEndTime(), response.getText());
            } else if (event == Events.Type.SessionFinished) {
                JL_Log.i(tag, "handleBinaryMessage", "SessionFinished(152)");
                mWebSocketClient.stopSocket(mSessionSocket);
                armCloseWatchdog();
            } else if (event == Events.Type.SessionFailed) {
                final Rpcmeta.ResponseMeta meta = response.hasResponseMeta() ? response.getResponseMeta() : null;
                final int code = null == meta ? ErrorCode.SUB_ERR_OP_FAILED : meta.getStatusCode();
                final String message = null == meta ? "Session failed." : meta.getMessage();
                JL_Log.w(tag, "handleBinaryMessage", "SessionFailed(153) - status : " + code + ", msg : " + message);
                if (!isUserStop) {
                    callback.onError(code == 0 ? ErrorCode.SUB_ERR_OP_FAILED : code, message);
                }
                mWebSocketClient.stopSocket(mSessionSocket);
                callbackStop(callback);
            } else {
                JL_Log.d(tag, "handleBinaryMessage", "ignore event : " + event);
            }
        } catch (Exception e) {
            JL_Log.w(tag, "handleBinaryMessage", "parse error : " + e.getMessage());
        }
    }

    private void armCloseWatchdog() {
        uiHandler.removeCallbacks(closeFinishWatchdog);
        uiHandler.postDelayed(closeFinishWatchdog, CLOSE_FINISH_TIMEOUT_MS);
    }

    private void onCloseFinishTimeout() {
        if (!isWorking) return;
        JL_Log.w(tag, "onCloseFinishTimeout", "close socket timeout.");
        mWebSocketClient.stopSocket(mSessionSocket);
        callbackStop(mCallback);
    }

    /**
     * 握手超时: 连接建立后迟迟收不到SessionStarted, 直接失败并收尾
     */
    private void onReadyTimeout() {
        if (!isWorking || isReady) return;
        JL_Log.w(tag, "onReadyTimeout", "SessionStarted not received in " + READY_TIMEOUT_MS + "ms.");
        final AstCallback callback = mCallback;
        if (null != callback) {
            callback.onError(ErrorCode.SUB_ERR_IO_EXCEPTION, "Connect AST server timeout.");
        }
        // 不等FinishSession握手, 直接断开并收尾
        mWebSocketClient.stop();
        callbackStop(callback);
    }

    private void callbackStop(@Nullable AstCallback callback) {
        if (!isWorking) return;
        JL_Log.i(tag, "callbackStop", "cleaning up state.");
        isWorking = false;
        isReady = false;
        isUserStop = false;
        uiHandler.removeCallbacks(closeFinishWatchdog);
        uiHandler.removeCallbacks(readyWatchdog);
        mSessionSocket = null;
        mCallback = null;
        if (null != callback) {
            callback.onStop();
        }
    }

    /**
     * AST v2回调
     */
    public interface AstCallback {
        /**
         * 会话就绪，可开始发送音频
         */
        void onReady();

        /**
         * 源语言字幕句子开始
         */
        void onSourceSubtitleStart(int startTime, boolean spkChg);

        /**
         * 源语言字幕增量文本
         */
        void onSourceSubtitleText(@NonNull String text);

        /**
         * 源语言字幕句子结束(含最终文本)
         */
        void onSourceSubtitleEnd(int startTime, int endTime, @NonNull String text);

        /**
         * 译文句子开始
         */
        void onTranslationSubtitleStart(int startTime, boolean spkChg);

        /**
         * 译文增量文本
         */
        void onTranslationSubtitleText(@NonNull String text);

        /**
         * 译文句子结束(含最终文本)
         */
        void onTranslationSubtitleEnd(int startTime, int endTime, @NonNull String text);

        /**
         * 出错
         */
        void onError(int code, String message);

        /**
         * 会话结束
         */
        void onStop();
    }
}
