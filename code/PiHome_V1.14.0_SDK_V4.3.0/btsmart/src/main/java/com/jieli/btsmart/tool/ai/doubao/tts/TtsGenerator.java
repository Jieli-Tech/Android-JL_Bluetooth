package com.jieli.btsmart.tool.ai.doubao.tts;

import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.util.Consumer;

import com.jieli.bluetooth.constant.ErrorCode;
import com.jieli.bluetooth.utils.CommonUtil;
import com.jieli.bluetooth.utils.JL_Log;
import com.jieli.btsmart.data.model.basic.StateResult;
import com.jieli.btsmart.data.model.translation.ai_auth.AIAuthMessage;
import com.jieli.btsmart.data.model.translation.ai_auth.DoubaoTTSMessage;
import com.jieli.btsmart.tool.ai.doubao.basic.AIConfig;
import com.jieli.btsmart.tool.ai.doubao.basic.AiKeys;
import com.jieli.btsmart.tool.ai.doubao.basic.WebSocketClient;
import com.jieli.btsmart.tool.ai.doubao.tts.model.ITtsRequest;
import com.jieli.btsmart.tool.ai.doubao.tts.model.TtsResponse;
import com.jieli.btsmart.tool.ai.doubao.tts.model.TtsResponseV3;
import com.jieli.btsmart.tool.ai.doubao.tts.model.TtsV3Request;
import com.jieli.btsmart.tool.configure.ConfigureKit;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/**
 * TtsGenerator
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc TTS生成器(双协议)
 * <p>
 * 有语音侧apiKey时走V3单向流式接口(X-Api-Key + seed-tts-2.0)；
 * 旧版二维码没有apiKey时回退V1接口(appId + accessToken)，保证旧码可用。
 * </p>
 * @since 2025/6/24
 */
public class TtsGenerator {

    /**
     * SessionFinished/错误帧发起关闭后, 等待物理断开的超时; 到期兜底收尾, 防止队列永久悬挂
     */
    private static final long CLOSE_FINISH_TIMEOUT_MS = 1500L;

    private final String tag = getClass().getSimpleName();
    /**
     * sendText文本帧头(protocol v1, full-client-request, JSON, 无事件码)
     */
    private final byte[] textHeader = new byte[]{0x11, 0x10, 0x10, 0x00};

    /**
     * WebSocket客户端
     */
    private final WebSocketClient mWebSocketClient = new WebSocketClient();
    /**
     * 输出缓存BUF
     */
    private final ByteArrayOutputStream mOutputStream = new ByteArrayOutputStream();
    /**
     * 工作状态
     */
    private final StateResult<byte[]> mWorkState = new StateResult<>(AIConfig.OP_TTS);
    /**
     * UI处理
     */
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable closeFinishWatchdog = this::onCloseFinishTimeout;

    /**
     * 本会话创建的WebSocket
     */
    private volatile WebSocket mSessionSocket;
    /**
     * 当前会话收尾回调
     */
    private volatile Consumer<StateResult<byte[]>> mActiveCallback;
    /**
     * 是否V3协议
     */
    private boolean isV3;
    /**
     * 结果码
     */
    private int result = -1;
    /**
     * 描述信息
     */
    private String message = "";

    boolean isWorking() {
        return mWorkState.getState() == StateResult.STATE_WORKING;
    }

    public void start(@NonNull ITtsRequest request, @NonNull Consumer<StateResult<byte[]>> callback) {
        if (isWorking()) {
            callbackFinish(callback, ErrorCode.SUB_ERR_OPERATION_IN_PROGRESS,
                    ErrorCode.code2Msg(ErrorCode.SUB_ERR_OPERATION_IN_PROGRESS));
            return;
        }
        isV3 = request instanceof TtsV3Request;
        final String apiKey;
        final String accessToken;
        if (isV3) {
            apiKey = AiKeys.speech();
            if (TextUtils.isEmpty(apiKey)) {
                callbackFinish(callback, ErrorCode.SUB_ERR_PARAMETER, "Missing TTS API Key.");
                return;
            }
            accessToken = "";
        } else {
            final AIAuthMessage authMessage = ConfigureKit.getInstance().getAIAuthMessage();
            final DoubaoTTSMessage ttsMessage = null == authMessage ? null : authMessage.getDoubaoTTSMessage();
            if (null == ttsMessage || !authMessage.isValid()) {
                String msg = null == ttsMessage ? "NO Doubao TTS Message" : "Auth Message is expired.";
                callbackFinish(callback, ErrorCode.SUB_ERR_PARAMETER, msg);
                return;
            }
            accessToken = ttsMessage.getAccessToken();
            if (TextUtils.isEmpty(accessToken)) {
                callbackFinish(callback, ErrorCode.SUB_ERR_PARAMETER, "Missing access token.");
                return;
            }
            apiKey = "";
        }
        // 清掉上一会话遗留的“等待物理断开”看门狗
        uiHandler.removeCallbacks(closeFinishWatchdog);
        callbackWorking(callback);
        mActiveCallback = callback;
        JL_Log.d(tag, "start", (isV3 ? "V3" : "V1") + " request : " + request.toJson());
        final Request.Builder builder;
        if (isV3) {
            builder = new Request.Builder()
                    .url(AIConfig.TTS_V3_API_URL)
                    .header(AIConfig.TTS_HEADER_API_KEY, apiKey)
                    .header(AIConfig.TTS_HEADER_RESOURCE_ID, AIConfig.TTS_RESOURCE_ID)
                    .header(AIConfig.TTS_HEADER_REQUEST_ID, UUID.randomUUID().toString());
        } else {
            builder = new Request.Builder()
                    .url(AIConfig.TTS_API_URL)
                    .header("Authorization", "Bearer; " + accessToken);
        }
        mSessionSocket = mWebSocketClient.start(builder.build(), new WebSocketListener() {
            @Override
            public void onClosed(@NonNull WebSocket webSocket, int code, @NonNull String reason) {
                if (!mWebSocketClient.isCurrentSocket(webSocket)) return;
                mSessionSocket = null;
                uiHandler.removeCallbacks(closeFinishWatchdog);
                if (result == -1) {
                    result = ErrorCode.SUB_ERR_OP_FAILED;
                    message = CommonUtil.formatString("%s. code : %s, reason : %s.",
                            ErrorCode.code2Msg(result), CommonUtil.formatInt(code), reason);
                } else if (TextUtils.isEmpty(message)) {
                    message = ErrorCode.code2Msg(result);
                }
                JL_Log.i(tag, "onClosed", "physical closed. code : " + CommonUtil.formatInt(result) + ", " + message);
                final Consumer<StateResult<byte[]>> cb = mActiveCallback;
                mActiveCallback = null;
                callbackFinish(cb, result, message);
            }

            @Override
            public void onFailure(@NonNull WebSocket webSocket, @NonNull Throwable t, @Nullable Response response) {
                if (!mWebSocketClient.isCurrentSocket(webSocket)) return;
                mSessionSocket = null;
                uiHandler.removeCallbacks(closeFinishWatchdog);
                JL_Log.w(tag, "onFailure", "Throwable : " + t);
                if (result == -1) {
                    result = ErrorCode.SUB_ERR_IO_EXCEPTION;
                    message = "IO Exception : " + t;
                }
                final Consumer<StateResult<byte[]>> cb = mActiveCallback;
                mActiveCallback = null;
                callbackFinish(cb, result, message);
            }

            @Override
            public void onMessage(@NonNull WebSocket webSocket, @NonNull ByteString bytes) {
                if (!mWebSocketClient.isCurrentSocket(webSocket)) return;
                handleData(bytes.toByteArray());
            }

            @Override
            public void onOpen(@NonNull WebSocket webSocket, @NonNull Response response) {
                configureTts(request);
            }
        });
    }

    public void stop() {
        uiHandler.removeCallbacks(closeFinishWatchdog);
        if (isWorking() && result == -1) {
            result = ErrorCode.SUB_ERR_OPERATION_CANCEL;
        }
        mWebSocketClient.stopSocket(mSessionSocket);
        armCloseWatchdog();
    }

    /**
     * 强制停止并同步复位工作状态(任务超时/线程中断用)
     * <p>
     * [stop] 需要等连接物理断开(最长1.5s)才把状态置为FINISH, 这段时间内下一次[start]
     * 会被[isWorking]拦截并直接返回SUB_ERR_OPERATION_IN_PROGRESS, 导致下一句TTS丢音频。
     * 超时场景必须同步复位, 并清掉当前回调, 避免旧会话的迟到事件再驱动上层状态机。
     * </p>
     */
    public void forceStop() {
        uiHandler.removeCallbacks(closeFinishWatchdog);
        if (isWorking() && result == -1) {
            result = ErrorCode.SUB_ERR_OPERATION_CANCEL;
        }
        final int finalCode = result == -1 ? ErrorCode.SUB_ERR_OPERATION_CANCEL : result;
        mActiveCallback = null;
        mSessionSocket = null;
        mWebSocketClient.stop();
        mOutputStream.reset();
        mWorkState.setState(StateResult.STATE_FINISH)
                .setCode(finalCode)
                .setMessage(TextUtils.isEmpty(message) ? ErrorCode.code2Msg(finalCode) : message)
                .setData(null);
    }

    private void configureTts(@NonNull ITtsRequest request) {
        final byte[] jsonBytes = request.toJson().getBytes(StandardCharsets.UTF_8);
        final ByteBuffer requestBytes = ByteBuffer.allocate(8 + jsonBytes.length);
        requestBytes.put(textHeader).putInt(jsonBytes.length).put(jsonBytes);
        mWebSocketClient.sendData(new ByteString(requestBytes.array()));
    }

    private void handleData(byte[] data) {
        if (isV3) {
            handleV3Data(data);
        } else {
            handleV1Data(data);
        }
    }

    private void handleV3Data(byte[] data) {
        final TtsResponseV3 response = new TtsResponseV3();
        if (response.parseData(data) <= 0) return;
        switch (response.getMessageType()) {
            case TtsResponseV3.MESSAGE_TYPE_AUDIO_ONLY_RESPONSE: {
                final byte[] pcmData = response.getPayload();
                if (pcmData.length > 0) {
                    try {
                        mOutputStream.write(pcmData);
                    } catch (IOException ignored) {
                    }
                    // 边收边上抛PCM分片: 上层流式编码器立即消费, 避免整段PCM结束时才编码导致只编出首帧
                    callbackWorking(mActiveCallback, pcmData);
                }
                break;
            }
            case TtsResponseV3.MESSAGE_TYPE_FULL_SERVER_RESPONSE: {
                if (response.getEvent() != TtsResponseV3.EVENT_SESSION_FINISHED) return;
                final boolean success = response.getCode() == TtsResponseV3.STATUS_SUCCESS;
                JL_Log.i(tag, "handleV3Data", "SessionFinished. success : " + success
                        + ", code : " + CommonUtil.formatInt(response.getCode()) + ", msg : " + response.getMessage());
                if (success) {
                    result = ErrorCode.ERR_NONE;
                } else {
                    result = ErrorCode.SUB_ERR_OP_FAILED;
                    message = "code : " + CommonUtil.formatInt(response.getCode())
                            + ", reason : " + response.getMessage();
                }
                // SessionFinished为终态事件, 先关连接等物理断开再回调,
                // 保证下一次start()建连时服务端旧session已释放(否则报 session number limit exceeded)
                mWebSocketClient.stopSocket(mSessionSocket);
                armCloseWatchdog();
                break;
            }
            case TtsResponseV3.MESSAGE_TYPE_ERROR: {
                result = ErrorCode.SUB_ERR_OP_FAILED;
                message = "code : " + CommonUtil.formatInt(response.getCode())
                        + ", reason : " + response.getMessage();
                mWebSocketClient.stopSocket(mSessionSocket);
                armCloseWatchdog();
                break;
            }
            default:
                break;
        }
    }

    private void handleV1Data(byte[] data) {
        final TtsResponse response = new TtsResponse();
        final int size = response.parseData(data);
        if (size <= 0) return;
        switch (response.getMessageType()) {
            case 11: {
                if (response.getMessageTypeSpecificFlags() != 0) {
                    final byte[] pcmData = response.getPayload();
                    try {
                        mOutputStream.write(pcmData);
                    } catch (IOException ignored) {
                    }
                    if (pcmData.length > 0) {
                        // 旧版V1也要边收边上抛: 整段PCM在会话结束时才交给编码器, 容易只编出首帧
                        callbackWorking(mActiveCallback, pcmData);
                    }
                    if (response.getSequenceNumber() < 0) {
                        // received the last segment
                        JL_Log.i(tag, "handleV1Data", "received all audio data.");
                        result = ErrorCode.ERR_NONE;
                        mWebSocketClient.stopSocket(mSessionSocket);
                        armCloseWatchdog();
                    }
                }
                break;
            }
            case 15: {
                result = ErrorCode.SUB_ERR_OP_FAILED;
                message = CommonUtil.formatString("%s. code : %s, reason : %s.",
                        ErrorCode.code2Msg(result), CommonUtil.formatInt(response.getCode()), response.getMessage());
                mWebSocketClient.stopSocket(mSessionSocket);
                armCloseWatchdog();
                break;
            }
            default:
                JL_Log.w(tag, "handleV1Data", "unknown response message type : " + response.getMessageType());
                break;
        }
    }

    private void armCloseWatchdog() {
        uiHandler.removeCallbacks(closeFinishWatchdog);
        uiHandler.postDelayed(closeFinishWatchdog, CLOSE_FINISH_TIMEOUT_MS);
    }

    private void onCloseFinishTimeout() {
        if (!isWorking()) return;
        mSessionSocket = null;
        if (result == -1) {
            result = ErrorCode.SUB_ERR_OP_FAILED;
            message = "close socket timeout.";
        } else if (TextUtils.isEmpty(message)) {
            message = ErrorCode.code2Msg(result);
        }
        JL_Log.w(tag, "onCloseFinishTimeout", "close socket timeout, finish with code : "
                + CommonUtil.formatInt(result) + ", " + message);
        final Consumer<StateResult<byte[]>> cb = mActiveCallback;
        mActiveCallback = null;
        callbackFinish(cb, result, message);
    }

    private StateResult<byte[]> cloneState() {
        return new StateResult<byte[]>(mWorkState.getOp())
                .setState(mWorkState.getState())
                .setProgress(mWorkState.getProgress())
                .setCode(mWorkState.getCode())
                .setMessage(mWorkState.getMessage())
                .setData(mWorkState.getData());
    }

    private void callbackWorking(Consumer<StateResult<byte[]>> callback) {
        final int state = mWorkState.getState();
        if (state == StateResult.STATE_WORKING) return;
        mOutputStream.reset();
        result = -1;
        message = "";
        // 必须清空上一会话残留的数据: 新会话的首个WORKING回调如果带着上一条TTS的整段PCM,
        // 上层(TtsManager)会把它当成本句音频写入编码器, 导致每句都叠加上一句的语音。
        mWorkState.setState(StateResult.STATE_WORKING).setCode(0).setProgress(0)
                .setData(new byte[0]);
        if (null != callback) {
            callback.accept(cloneState());
        }
    }

    /**
     * 上抛流式PCM分片
     */
    private void callbackWorking(Consumer<StateResult<byte[]>> callback, byte[] data) {
        if (mWorkState.getState() == StateResult.STATE_FINISH) return;
        if (mWorkState.getState() != StateResult.STATE_WORKING) {
            mOutputStream.reset();
            result = -1;
            message = "";
            mWorkState.setState(StateResult.STATE_WORKING).setCode(0).setProgress(0);
        }
        mWorkState.setData(null == data ? new byte[0] : data);
        if (null != callback) {
            callback.accept(cloneState());
        }
    }

    private void callbackFinish(Consumer<StateResult<byte[]>> callback, int code, String message) {
        final int state = mWorkState.getState();
        if (state == StateResult.STATE_FINISH) {
            JL_Log.w(tag, "callbackFinish", "state is finish.");
            return;
        }
        mWorkState.setState(StateResult.STATE_FINISH).setCode(code).setMessage(message);
        if (code == ErrorCode.ERR_NONE) { //结束数据成功
            mWorkState.setData(mOutputStream.toByteArray());
        }
        JL_Log.i(tag, "callbackFinish", "callback, code : " + CommonUtil.formatInt(code) + ", " + message);
        if (null != callback) {
            callback.accept(cloneState());
        }
        mOutputStream.reset();
    }
}
