package com.jieli.btsmart.tool.ai.doubao.translate;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Base64;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonSyntaxException;
import com.jieli.bluetooth.annotation.AudioSource;
import com.jieli.bluetooth.annotation.AudioType;
import com.jieli.bluetooth.bean.translation.AudioData;
import com.jieli.bluetooth.bean.translation.TranslationResult;
import com.jieli.bluetooth.constant.Constants;
import com.jieli.bluetooth.constant.ErrorCode;
import com.jieli.bluetooth.utils.CommonUtil;
import com.jieli.bluetooth.utils.JL_Log;
import com.jieli.btsmart.MainApplication;
import com.jieli.btsmart.data.model.basic.OpResult;
import com.jieli.btsmart.data.model.basic.StateResult;
import com.jieli.btsmart.data.model.translation.RoleInfo;
import com.jieli.btsmart.data.model.translation.TranslationRecord;
import com.jieli.btsmart.data.model.translation.ai_auth.AIAuthMessage;
import com.jieli.btsmart.data.model.translation.ai_auth.DoubaoTranslationMessage;
import com.jieli.btsmart.tool.ai.doubao.basic.AIConfig;
import com.jieli.btsmart.tool.ai.doubao.basic.AiKeys;
import com.jieli.btsmart.tool.ai.doubao.basic.WebSocketClient;
import com.jieli.btsmart.tool.ai.doubao.translate.auth.SignSpeechTranslate;
import com.jieli.btsmart.tool.ai.doubao.translate.model.TranslateAstAudioParam;
import com.jieli.btsmart.tool.ai.doubao.translate.model.TranslateAudioParam;
import com.jieli.btsmart.tool.ai.doubao.translate.model.TranslateParam;
import com.jieli.btsmart.tool.ai.doubao.translate.model.TranslateTextParam;
import com.jieli.btsmart.tool.ai.doubao.translate.model.language.Language;
import com.jieli.btsmart.tool.ai.doubao.translate.model.request.Configuration;
import com.jieli.btsmart.tool.ai.doubao.translate.model.request.MachineTranslateRequest;
import com.jieli.btsmart.tool.ai.doubao.translate.model.request.StopTranslateRequest;
import com.jieli.btsmart.tool.ai.doubao.translate.model.request.TranslateConfigRequest;
import com.jieli.btsmart.tool.ai.doubao.translate.model.request.TranslateDataRequest;
import com.jieli.btsmart.tool.ai.doubao.translate.model.request.TranslateTextRequest;
import com.jieli.btsmart.tool.ai.doubao.translate.model.response.Error;
import com.jieli.btsmart.tool.ai.doubao.translate.model.response.MachineTranslateItem;
import com.jieli.btsmart.tool.ai.doubao.translate.model.response.MachineTranslateResponse;
import com.jieli.btsmart.tool.ai.doubao.translate.model.response.ResponseMetaData;
import com.jieli.btsmart.tool.ai.doubao.translate.model.response.Subtitle;
import com.jieli.btsmart.tool.ai.doubao.translate.model.response.TextTranslation;
import com.jieli.btsmart.tool.ai.doubao.translate.model.response.TextTranslationResponse;
import com.jieli.btsmart.tool.ai.doubao.translate.model.response.TranslationResponse;
import com.jieli.btsmart.tool.translate.player.AudioPlayer;
import com.jieli.btsmart.tool.ai.doubao.tts.OnTtsResultCallback;
import com.jieli.btsmart.tool.ai.doubao.tts.TtsManager;
import com.jieli.btsmart.tool.configure.ConfigureKit;
import com.jieli.btsmart.tool.room.repository.TranslationRepository;
import com.jieli.btsmart.util.TranslateUtil;
import com.jieli.btsmart.util.WavUtil;
import com.jieli.component.utils.FileUtil;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/**
 * MachineTranslation
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 豆包翻译引擎(同声传译V2 + 旧版机器翻译音频流 + 文本翻译)
 * <p>
 * 引擎策略:
 * 1. 实时模式有语音侧apiKey时走同声传译V2(AST v2, protobuf二进制协议)
 * 2. 面对面翻译或旧版二维码(无apiKey)回退旧版SpeechTranslate音频流(AK/SK签名)
 * 3. 文本翻译有apiKey走机器翻译大模型v3, 否则回退旧版TranslateText签名接口
 * </p>
 * @since 2025/6/24
 */
public class MachineTranslation {

    /**
     * 文本翻译传输层额外重试次数
     * <p>
     * 只重试可能自愈的失败（超时/IO、5xx、空响应体）。
     * </p>
     */
    private static final int MAX_TRANSPORT_RETRY = 1;
    /**
     * AST会话就绪前的PCM缓冲上限: 约2s(16kHz/16bit/mono)
     * <p>
     * AST要等SessionStarted才能发音频, 握手期间直接丢音频会吞掉用户第一句话。
     * </p>
     */
    private static final int AST_PRE_READY_BUFFER_MAX_BYTES = 16000 * 2 * 2;
    /**
     * 回放握手期缓冲时每次发送的PCM大小: 100ms
     */
    private static final int AST_PRE_READY_CHUNK_BYTES = 16000 * 2 / 10;
    /**
     * 实时翻译短间隔合并阈值(ms)
     * <p>
     * 服务端按VAD断句, 同一句话可能被切成多段(如"我在珠海格力科技。"/"股份有限公司，")。
     * 相邻分句间隔不超过该值时合并为一条记录, 超过则视为新的一句。
     * </p>
     */
    private static final long SHORT_GAP_MERGE_TIME_MS = 2000L;
    /**
     * 文本翻译等待TTS收尾的超时时间(ms)
     * <p>
     * 文本翻译(通话翻译提示语/键盘输入)要等TTS把音频逐包下发设备后才能结束会话,
     * 否则会话状态切到FINISH, 后续音频包会被全部丢弃, 设备端只有文字没有声音。
     * TtsManager单个任务超时为20s, 这里留出余量, 同时避免回调丢失时永久阻塞工作线程。
     * </p>
     */
    private static final long TEXT_TTS_FINISH_TIMEOUT_MS = 25000L;
    /**
     * AST分句兜底文本翻译超时(ms)
     * <p>
     * 兜底是加在实时翻译链路里的, 串行执行; 超时后保留服务端给的译文,
     * 不能因为兜底请求卡住后面的分句。
     * </p>
     */
    private static final long AST_FALLBACK_TIMEOUT_MS = 3000L;

    private final String tag = getClass().getSimpleName();

    /**
     * WebSocket客户端
     */
    private final WebSocketClient mWebSocketClient = new WebSocketClient();
    /**
     * 工作状态
     */
    private final StateResult<Wrapper> mWorkState;
    /**
     * 工作线程池
     */
    private volatile ExecutorService mWorkPool;
    /**
     * 音频来源
     */
    @AudioSource
    private volatile int audioSource = AudioData.SOURCE_PHONE_MIC;
    /**
     * 当前翻译模式的音频类型(TranslationMode#getAudioType)
     * <p>
     * 文本翻译(提示语/键盘输入)没有输入音频可继承类型, TTS下发编码格式用该值。
     * </p>
     */
    @AudioType
    private volatile int mAudioType = Constants.AUDIO_TYPE_OPUS;
    /**
     * 翻译结果
     */
    private volatile TranslationResult mTranslationResult;
    /**
     * 最近一次已完成音频合并的TTS结果
     * <p>
     * 同一句TTS会回调两次(先无文件、再有文件), 带文件那次才真正合并音频;
     * 用结果对象本身判重, 避免把相邻两句相同译文误判成重复回调。
     * </p>
     */
    private volatile TranslationResult mLastMergedTtsResult;
    /**
     * 同声传译AST v2.0引擎
     */
    private volatile SimultaneousTranslationV2 mAstTranslation;
    /**
     * 最近一句源语言字幕文本(AST)
     */
    private volatile String lastSourceText = "";
    /**
     * 当前译文增量文本(AST, 服务端结束帧可能不带文本)
     */
    private volatile String lastTranslationText = "";
    /**
     * 待配对的源语言句子(AST, 按到达顺序与译文配对)
     */
    private final java.util.concurrent.ConcurrentLinkedQueue<String> mSourceTextQueue = new java.util.concurrent.ConcurrentLinkedQueue<>();
    /**
     * AST会话就绪前的PCM缓冲
     */
    private final ByteArrayOutputStream mAstPreReadyBuffer = new ByteArrayOutputStream();
    private final Object mAstBufferLock = new Object();
    /**
     * 记录合并/落库串行锁
     * <p>
     * 音频合并是"就地追加WAV再更新记录", 若关麦打断时在中间状态强制落库,
     * 会出现"音频已追加、字幕还没更新"的不一致; 这里把合并+缓存更新与保存快照串行化。
     * </p>
     */
    private final Object mRecordLock = new Object();
    /**
     * AST会话是否已就绪且缓冲已回放(之后音频直发)
     */
    private boolean mAstReadyToWrite;
    /**
     * 是否用户停止翻译
     */
    private volatile boolean isUseStop;
    /**
     * 是否正在启动翻译会话
     * <p>
     * AST要收到SessionStarted才置WORKING, 握手窗口内重复调用start()会重复创建WebSocket会话:
     * 日志中同一毫秒建了两个会话, 旧会话被mAstTranslation覆盖后既不收音频也不关闭。
     * </p>
     */
    private volatile boolean isStarting;
    /**
     * 会议记录ID
     */
    private int sessionId;
    /**
     * 是否A2DP播报
     */
    private boolean isUseA2DP;
    /**
     * 倒计时阻塞
     */
    private volatile CountDownLatch countDownLatch;
    /**
     * 旧版音频流WebSocket(用于停止超时兜底关闭)
     */
    private volatile WebSocket mLegacySocket;
    /**
     * UI处理线程
     */
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService threadPool = Executors.newSingleThreadExecutor();
    /**
     * AST分句处理线程(单线程串行)
     * <p>
     * 服务端偶发把原文当译文返回(短句/跨语种回声), 需要用文本翻译兜底;
     * 兜底是网络请求必须异步, 又必须保证分句按识别顺序进TTS队列,
     * 否则后一句的声音会先播。所以固定单线程, 所有AST分句都走这里。
     * </p>
     */
    private volatile ExecutorService mAstProcessPool;
    /**
     * 翻译会话ID序列
     */
    private static final AtomicLong SESSION_ID_SEQ = new AtomicLong(1000);
    /**
     * 当前翻译会话ID
     * <p>
     * TTS任务携带该ID; 新一轮开始/用户关麦后, 旧会话的TTS只记录、不播报/不下发设备。
     * </p>
     */
    private final long mSessionId = SESSION_ID_SEQ.incrementAndGet();
    /**
     * 未完成的TTS任务数(用户主动结束时等这些任务合成完再收尾)
     */
    private final AtomicInteger mPendingTtsCount = new AtomicInteger();
    /**
     * 用户主动结束、正在等待TTS合成完成
     */
    private volatile boolean mUserStopPending;
    /**
     * 用户停止请求时间: 用于判断兜底看门狗是否到点
     */
    private volatile long mUserStopRequestTime;
    /**
     * 是否强制TTS下发设备(文件翻译)
     * <p>
     * 文件翻译使用专用sessionId, 不受"新一轮开始/会话结束"的静音规则影响。
     * </p>
     */
    private boolean forceTtsOutput;
    /**
     * 用户停止收尾超时: TTS回调丢失时兜底结束会话
     * <p>
     * 需大于单个TTS任务的20s超时, 否则长文本会被提前收尾、丢掉尾部记录。
     * </p>
     */
    private static final long USER_STOP_FINISH_TIMEOUT_MS = 30000L;
    private final Runnable mUserStopFinishWatchdog = this::finishUserStop;
    /**
     * 旧版音频流停止超时兜底
     */
    private final Runnable legacyStopWatchdog = () -> {
        if (!isWorking()) return;
        JL_Log.w(tag, "legacyStopWatchdog", "stop timeout, close socket.");
        mWebSocketClient.stopSocket(mLegacySocket);
        callbackTranslationStop(getCallback(), ErrorCode.ERR_NONE, "User stops translating.");
    };

    public MachineTranslation() {
        mWorkState = new StateResult<>(AIConfig.OP_TRANSLATE);
    }

    public boolean isWorking() {
        return mWorkState.getState() == StateResult.STATE_WORKING;
    }

    public void start(@NonNull TranslateParam param, @NonNull OnTranslateResultCallback callback) {
        if (isWorking() || isStarting) {
            // 启动窗口(AST握手期)或已工作时重复启动: 直接忽略。
            // 这里不能走callbackTranslationStop, 否则会把正在握手的会话停掉再用新会话覆盖,
            // 旧WebSocket既不收音频也不会关闭。
            JL_Log.w(tag, "start", "Translation session is starting or working, ignore duplicate start.");
            return;
        }
        isStarting = true;
        // 复位上一次会话状态, 避免上一次的FINISH状态拦截本次回调
        mWorkState.setState(StateResult.STATE_IDLE);
        mWorkState.setData(null);
        mTranslationResult = null;
        mLastMergedTtsResult = null;
        lastSourceText = "";
        lastTranslationText = "";
        mSourceTextQueue.clear();
        isUseStop = false;
        audioSource = AudioData.SOURCE_PHONE_MIC;

        TtsManager.getInstance().setStateCallback(state -> {
            if (state == TtsManager.STATE_IDLE) {
                tryToSaveRecord();
                // TTS空闲后补一次收尾判定: 若翻译会话已结束但记录此前已保存,
                // tryToSaveRecord会提前返回, 仅靠它可能永远等不到callbackTranslationStop
                handleTtsStopEvent();
            }
        });
        mUserStopPending = false;
        uiHandler.removeCallbacks(mUserStopFinishWatchdog);
        // 激活当前会话: 同角色上一轮如果还有TTS没合成完, 只记录不播报/不下发
        TtsManager.getInstance().activateSession(buildSessionKey(param), mSessionId);

        switch (param.getTranslationWay()) {
            case TranslateParam.WAY_AST_AUDIO_STREAM: {
                if (TextUtils.isEmpty(AiKeys.speech())) {
                    callbackTranslationStop(callback, ErrorCode.SUB_ERR_PARAMETER, "Missing speech API Key.");
                    return;
                }
                startAstAudioStream((TranslateAstAudioParam) param, callback);
                return;
            }
            case TranslateParam.WAY_AUDIO_STREAM: {
                final AIAuthMessage authMessage = ConfigureKit.getInstance().getAIAuthMessage();
                final DoubaoTranslationMessage translationMessage = null == authMessage ? null : authMessage.getDoubaoTranslationMessage();
                if (null == translationMessage || !authMessage.isValid()) {
                    String msg = null == translationMessage ? "NO Doubao Translation Message" : "Auth Message is expired.";
                    callbackTranslationStop(callback, ErrorCode.SUB_ERR_PARAMETER, msg);
                    return;
                }
                String accessKey = translationMessage.getAccessKey();
                String secretKey = translationMessage.getSecretKey();
                if (TextUtils.isEmpty(accessKey) || TextUtils.isEmpty(secretKey)) {
                    callbackTranslationStop(callback, ErrorCode.SUB_ERR_PARAMETER, "accessKey or secretKey is illegal.");
                    return;
                }
                translateAudioStream(accessKey, secretKey, (TranslateAudioParam) param, callback);
                return;
            }
            case TranslateParam.WAY_TEXT: {
                translateText((TranslateTextParam) param, callback);
                return;
            }
            default: {
                callbackTranslationStop(callback, ErrorCode.SUB_ERR_UNSUPPORTED_FUNCTION, "unknown translation way : " + param.getTranslationWay());
            }
        }
    }

    public boolean writeAudio(int source, byte[] data) {
        if (null == data || data.length == 0) return false;
        final int translationWay = getTranslationWay();
        if (translationWay == TranslateParam.WAY_AST_AUDIO_STREAM) {
            return writeAstAudio(source, data);
        }
        if (!isWorking()) return false;
        if (translationWay != TranslateParam.WAY_AUDIO_STREAM) return false;
        audioSource = source; //设置音频来源
        return mWebSocketClient.sendMessage(new TranslateDataRequest(Base64.encodeToString(data, Base64.NO_WRAP)).toString());
    }

    /**
     * 音频流会话是否可写入
     * <p>
     * AST在握手期(isWorking但未就绪)也需要接收音频, 由[#writeAudio]先缓存,
     * 因此不能只判断[#isWorking()](AST要收到SessionStarted才算WORKING)。
     * </p>
     */
    public boolean isAudioStreamActive() {
        if (getTranslationWay() == TranslateParam.WAY_AST_AUDIO_STREAM) {
            final SimultaneousTranslationV2 astTranslation = mAstTranslation;
            return null != astTranslation && astTranslation.isWorking();
        }
        return isWorking();
    }

    /**
     * 写入AST音频
     * <p>
     * 会话未就绪时先缓存(上限约2s), 收到SessionStarted后按顺序回放;
     * 缓冲/回放/直发由同一把锁串行化, 避免回放与新分片乱序。
     * </p>
     */
    private boolean writeAstAudio(int source, byte[] data) {
        final SimultaneousTranslationV2 astTranslation = mAstTranslation;
        if (null == astTranslation || !astTranslation.isWorking()) return false;
        audioSource = source; //设置音频来源
        synchronized (mAstBufferLock) {
            if (mAstReadyToWrite) {
                return astTranslation.sendAudio(data);
            }
            if (mAstPreReadyBuffer.size() + data.length > AST_PRE_READY_BUFFER_MAX_BYTES) {
                JL_Log.w(tag, "writeAstAudio", "pre-ready buffer is full, drop " + data.length + " bytes.");
                return false;
            }
            mAstPreReadyBuffer.write(data, 0, data.length);
            return true;
        }
    }

    /**
     * AST会话就绪: 先回放握手期缓冲的PCM, 再允许直发
     */
    private void onAstReady() {
        final SimultaneousTranslationV2 astTranslation = mAstTranslation;
        if (null == astTranslation || !astTranslation.isReady()) return;
        synchronized (mAstBufferLock) {
            final byte[] pending = mAstPreReadyBuffer.toByteArray();
            mAstPreReadyBuffer.reset();
            if (pending.length > 0) {
                JL_Log.d(tag, "onAstReady", "flush pre-ready audio. size : " + pending.length);
                int offset = 0;
                while (offset < pending.length) {
                    final int length = Math.min(AST_PRE_READY_CHUNK_BYTES, pending.length - offset);
                    final byte[] chunk = new byte[length];
                    System.arraycopy(pending, offset, chunk, 0, length);
                    if (!astTranslation.sendAudio(chunk)) {
                        JL_Log.w(tag, "onAstReady", "Failed to flush pre-ready audio. offset : " + offset);
                        break;
                    }
                    offset += length;
                }
            }
            mAstReadyToWrite = true;
        }
    }

    /**
     * 清空AST握手期缓冲(会话开始/结束时调用)
     */
    private void clearAstBuffer() {
        synchronized (mAstBufferLock) {
            mAstPreReadyBuffer.reset();
            mAstReadyToWrite = false;
        }
    }

    public void stop() {
        if (isWorking()) {
            isUseStop = true;
        }
        int translationWay = getTranslationWay();
        JL_Log.d(tag, "stop", "translationWay : " + translationWay + ", isWorking : " + isWorking());
        if (translationWay == TranslateParam.WAY_AST_AUDIO_STREAM) {
            final SimultaneousTranslationV2 astTranslation = mAstTranslation;
            if (null != astTranslation) {
                astTranslation.stop();
            } else {
                callbackTranslationStop(getCallback(), ErrorCode.ERR_NONE, "User stops translating.");
            }
        } else if (translationWay == TranslateParam.WAY_AUDIO_STREAM) {
            if (mWebSocketClient.sendMessage(new StopTranslateRequest().toString())) {
                // 服务端可能不主动关闭连接, 3秒后兜底收尾, 避免界面一直停在“翻译中”
                uiHandler.removeCallbacks(legacyStopWatchdog);
                uiHandler.postDelayed(legacyStopWatchdog, 3000L);
                return;
            }
            mWebSocketClient.stop();
            callbackTranslationStop(getCallback(), ErrorCode.ERR_NONE, "User stops translating.");
        } else if (translationWay == TranslateParam.WAY_TEXT) {
            callbackTranslationStop(getCallback(), ErrorCode.ERR_NONE, "User stops translating.");
        }
    }

    public void setSessionId(int sessionId) {
        this.sessionId = sessionId;
    }

    /**
     * 会话标识: 链路+翻译模式+角色。同一角色开始新一轮时替换上一轮。
     */
    private String buildSessionKey(@NonNull TranslateParam param) {
        final RoleInfo roleInfo = param.getRoleInfo();
        return param.getTranslationWay() + "-" + roleInfo.getTranslationMode() + "-" + roleInfo.getRole();
    }

    /**
     * 是否强制TTS下发设备(文件翻译)
     */
    public void setForceTtsOutput(boolean forceTtsOutput) {
        this.forceTtsOutput = forceTtsOutput;
    }

    /**
     * TTS任务使用的会话ID: 文件翻译使用固定ID, 始终允许下发
     */
    private long getTtsSessionId() {
        return forceTtsOutput ? TtsManager.SESSION_ID_FILE_TRANSLATION : mSessionId;
    }

    public void setUseA2DP(boolean useA2DP) {
        isUseA2DP = useA2DP;
    }

    /**
     * 设置当前翻译模式的音频类型(TranslationMode#getAudioType)
     */
    public void setAudioType(@AudioType int audioType) {
        mAudioType = audioType;
    }

    public void callbackTranslationStop(int code, String message) {
        callbackTranslationStop(getCallback(), code, message);
    }

    private void translateAudioStream(@NonNull String accessKey, @NonNull String secretKey, @NonNull TranslateAudioParam param,
                                      @NonNull OnTranslateResultCallback callback) {
        SignSpeechTranslate signSpeechTranslate = new SignSpeechTranslate(AIConfig.REGION,
                AIConfig.SERVICE, AIConfig.HOST, AIConfig.PATH, accessKey, secretKey);
        try {
            String signUrl = signSpeechTranslate.getSignUrl(AIConfig.API, AIConfig.VERSION, new byte[0]);
            URI url = new URI(CommonUtil.formatString("wss://%s%s?%s", AIConfig.HOST, AIConfig.PATH, signUrl));
            mWorkState.setData(new Wrapper(param, callback));
            isUseStop = false;
            mLegacySocket = mWebSocketClient.start(new Request.Builder().url(url.toString())
                    .header("Accept", "application/json")
                    .build(), new WebSocketListener() {
                @Override
                public void onClosed(@NonNull WebSocket webSocket, int code, @NonNull String reason) {
                    uiHandler.removeCallbacks(legacyStopWatchdog);
                    mLegacySocket = null;
                    if (isUseStop) {
                        // 用户主动结束本轮: 已在队列里的TTS继续合成并入库(长文本不丢),
                        // 但只记录、不播报/不下发设备; 收尾不停止全局TTS, 不影响下一轮。
                        JL_Log.i(tag, "onClosed", "user stop, record pending tts without output.");
                        requestUserStopFinish();
                        return;
                    }
                    if (TtsManager.getInstance().isCreateTts()) return;
                    if (code == 1000) {
                        // 服务端主动正常关闭(非用户停止) → 视为服务端提前结束会话, 交给上层有限重试
                        JL_Log.w(tag, "onClosed", "Server closed the session. code : " + code + ", reason : " + reason);
                        tryToSaveRecord();
                        callbackTranslationStop(getCallback(), ErrorCode.SUB_ERR_OP_FAILED, "Server closed the session.");
                    } else {
                        callbackTranslationStop(getCallback(), code, reason);
                    }
                }

                @Override
                public void onFailure(@NonNull WebSocket webSocket, @NonNull Throwable t, @Nullable Response response) {
                    callbackTranslationStop(getCallback(), ErrorCode.SUB_ERR_IO_EXCEPTION, "IO Exception : " + t);
                }

                @Override
                public void onOpen(@NonNull WebSocket webSocket, @NonNull Response response) {
                    mWebSocketClient.sendMessage(new TranslateConfigRequest(getConfiguration()).toString());
                    callbackWorking(getCallback());
                }

                @Override
                public void onMessage(@NonNull WebSocket webSocket, @NonNull ByteString bytes) {
                    handleData(bytes.utf8());
                }
            });
        } catch (Exception e) {
            callbackTranslationStop(callback, ErrorCode.SUB_ERR_IO_EXCEPTION, "Exception : " + e);
        }
    }

    private void startAstAudioStream(@NonNull TranslateAstAudioParam param, @NonNull OnTranslateResultCallback callback) {
        mWorkState.setData(new Wrapper(param, callback));
        isUseStop = false;
        lastSourceText = "";
        lastTranslationText = "";
        mSourceTextQueue.clear();
        mTranslationResult = null;
        clearAstBuffer();
        final String sourceLang = param.getConfiguration().getSourceLanguage();
        final List<String> targetLanguages = param.getConfiguration().getTargetLanguages();
        final String targetLang = null == targetLanguages || targetLanguages.isEmpty()
                ? Language.LANG_EN : targetLanguages.get(0);
        final SimultaneousTranslationV2 astTranslation = new SimultaneousTranslationV2();
        mAstTranslation = astTranslation;
        astTranslation.start(sourceLang, targetLang, AIConfig.AST_MODE_S2T, "", new SimultaneousTranslationV2.AstCallback() {
            @Override
            public void onReady() {
                callbackWorking(callback);
                // 会话就绪: 把握手期间缓存的音频按顺序补发, 避免吞掉第一句
                onAstReady();
            }

            @Override
            public void onSourceSubtitleStart(int startTime, boolean spkChg) {
                lastSourceText = "";
            }

            @Override
            public void onSourceSubtitleText(@NonNull String text) {
                lastSourceText = lastSourceText + text;
            }

            @Override
            public void onSourceSubtitleEnd(int startTime, int endTime, @NonNull String text) {
                final String finalSource = TextUtils.isEmpty(text) ? lastSourceText : text;
                // 每句只打一次: 复测"后面的句子没有翻译"时, 用来判断服务端是否已返回原文,
                // 区分缺失发生在ASR侧还是上屏侧
                JL_Log.d(tag, "onSourceSubtitleEnd", "startTime : " + startTime + ", endTime : " + endTime
                        + ", text : " + finalSource);
                if (!TextUtils.isEmpty(finalSource)) {
                    // 按句子入队, 与译文按顺序配对, 避免长句/流水线场景下源文串到下一句
                    mSourceTextQueue.offer(finalSource);
                }
                lastSourceText = finalSource;
            }

            @Override
            public void onTranslationSubtitleStart(int startTime, boolean spkChg) {
                lastTranslationText = "";
            }

            @Override
            public void onTranslationSubtitleText(@NonNull String text) {
                lastTranslationText = lastTranslationText + text;
            }

            @Override
            public void onTranslationSubtitleEnd(int startTime, int endTime, @NonNull String text) {
                // 结束帧可能只带时间不带文本, 此时用增量文本兜底
                final String finalText = TextUtils.isEmpty(text) ? lastTranslationText : text;
                // 每句只打一次: 与服务端原文日志对照, 判断译文事件是否到达
                JL_Log.d(tag, "onTranslationSubtitleEnd", "startTime : " + startTime + ", endTime : " + endTime
                        + ", text : " + finalText);
                if (TextUtils.isEmpty(finalText)) {
                    // 空结束帧不能消耗源文队列, 否则后续译文会与下一句源文错位
                    return;
                }
                lastTranslationText = "";
                final String sourceText = mSourceTextQueue.poll();
                handleAstTranslationEnd(TextUtils.isEmpty(sourceText) ? lastSourceText : sourceText, finalText);
            }

            @Override
            public void onError(int code, String message) {
                callbackTranslationStop(getCallback(), code, message);
            }

            @Override
            public void onStop() {
                if (isUseStop) {
                    // 用户主动结束本轮: 旧任务继续合成并入库, 但只记录、不播报/不下发
                    JL_Log.i(tag, "onStop", "user stop, record pending tts without output.");
                    requestUserStopFinish();
                    return;
                }
                // AST会话已结束；TTS尚未处理完时延迟收尾，避免打断记录保存
                if (!TtsManager.getInstance().isIdleState()) return;
                tryToSaveRecord();
                callbackTranslationStop(getCallback(), ErrorCode.ERR_NONE, "Success");
            }
        });
    }

    private void translateText(@NonNull TranslateTextParam param, @NonNull OnTranslateResultCallback callback) {
        final List<String> textList = param.getSrcTextList();
        if (textList.isEmpty()) {
            callbackTranslationStop(callback, ErrorCode.SUB_ERR_PARAMETER, "Text is empty.");
            return;
        }
        mWorkState.setData(new Wrapper(param, callback));
        callbackWorking(callback);
        JL_Log.d(tag, "translateText", "callbackWorking");
        mWorkPool.submit(() -> {
            JL_Log.d(tag, "translateText", "start Task.");
            final String apiKey = AiKeys.speech();
            final OpResult<List<TextTranslation>> httpResult = TextUtils.isEmpty(apiKey)
                    ? translateTextByUrl(param)
                    : translateTextByV3(apiKey, param);
            JL_Log.d(tag, "translateText", "httpResult : " + httpResult);
            final List<TextTranslation> translations = httpResult.getData();
            if (!httpResult.isSuccess() || null == translations || translations.isEmpty()) {
                callbackTranslationStop(callback, httpResult.getCode(), httpResult.getMessage());
                return;
            }
            try {
                final Wrapper wrapper = mWorkState.getData();
                if (null == wrapper || !isWorking()) {
                    JL_Log.w(tag, "translateText", "It is idle state.");
                    return;
                }
                int count = Math.min(translations.size(), textList.size());
                countDownLatch = new CountDownLatch(count);
                for (int i = 0; i < count; i++) {
                    String srcText = textList.get(i);
                    TextTranslation translation = translations.get(i);
                    TranslationResult translationResult = new TranslationResult()
                            .setId(param.getRoleInfo().getTranslationMode())
                            .setNlpText(srcText)
                            .setSrcLanguage(TextUtils.isEmpty(translation.getSourceLanguage())
                                    ? param.getSrcLanguage() : translation.getSourceLanguage())
                            .setDestLanguage(param.getTargetLanguage())
                            .setTranslationText(translation.getTranslation());
                    //文本翻译(提示语/键盘输入)不等TTS回调: 立刻上屏并入库,
                    //避免TTS回调时序或会话提前结束导致提示语不显示、记录丢失
                    //注意: 这里不能指定内存记录ID。入库是REPLACE语义, 内存ID与数据库主键撞车
                    //会覆盖掉历史翻译记录(提示语曾把旧会话的记录顶掉); 首条记录ID留给数据库生成,
                    //TTS回调合并时用param.getSaveRecordId()取数据库回写的ID。
                    TranslationRecord record = buildRecord(wrapper, translationResult, null);
                    synchronized (mRecordLock) {
                        param.setTranslationRecord(record);
                        param.setLastMergedSrcText(record.getSrcText());
                        param.setLastMergedDestText(record.getDestText());
                    }
                    callbackTranslationRecord(wrapper.getCallback(), record);
                    tryToSaveRecord();
                    //文本已在上面入库, TTS回调只补音频, 不再重复合并文本
                    mLastMergedTtsResult = translationResult;
                    tryToTTS(wrapper, translationResult);
                }
                if (null != countDownLatch) {
                    //等本轮TTS把音频下发/播报完再收尾: 提前结束会话会让状态切到FINISH,
                    //逐包上抛的TTS音频会被isWorking()全部拦掉, 设备端听不到提示语
                    if (!countDownLatch.await(TEXT_TTS_FINISH_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                        JL_Log.w(tag, "translateText", "wait tts finish timeout.");
                    }
                    countDownLatch = null;
                }
                //文本翻译的TTS必须完整下发/播报: 不能停全局TTS队列, 否则队列里刚入队的
                //提示语任务会被stopThread()直接终止, 连一帧音频都发不出去
                callbackTranslationStop(wrapper.getCallback(), ErrorCode.ERR_NONE,
                        "Text translation completed.", false);
            } catch (Exception e) {
                callbackTranslationStop(getCallback(), ErrorCode.SUB_ERR_IO_EXCEPTION, "Exception : " + e);
            }
        });
    }

    /**
     * 机器翻译大模型V3文本翻译(含传输层重试)
     */
    private OpResult<List<TextTranslation>> translateTextByV3(@NonNull String apiKey, @NonNull TranslateTextParam param) {
        final String sourceLanguage = TextUtils.isEmpty(param.getSrcLanguage()) ? null : param.getSrcLanguage();
        final MachineTranslateRequest request = new MachineTranslateRequest(sourceLanguage,
                param.getTargetLanguage(), param.getSrcTextList());
        int retried = 0;
        while (true) {
            final TranslateAttempt attempt = requestTranslateV3(apiKey, request);
            if (!attempt.retryable || retried >= MAX_TRANSPORT_RETRY || isUseStop) {
                return attempt.result;
            }
            retried++;
            JL_Log.w(tag, "translateTextByV3", "翻译请求失败, 第 " + retried + " 次重试 : "
                    + attempt.result.getCode() + " " + attempt.result.getMessage());
        }
    }

    private TranslateAttempt requestTranslateV3(@NonNull String apiKey, @NonNull MachineTranslateRequest request) {
        return requestTranslateV3(apiKey, request, 0L);
    }

    /**
     * 机器翻译V3请求
     *
     * @param timeoutMs long 单次请求超时(ms), <=0 使用客户端默认超时
     */
    private TranslateAttempt requestTranslateV3(@NonNull String apiKey, @NonNull MachineTranslateRequest request,
                                                long timeoutMs) {
        RequestBody body = RequestBody.create(request.toString(), MediaType.get("application/json; charset=utf-8"));
        try {
            Request.Builder builder = new Request.Builder()
                    .url(AIConfig.MT_API_URL)
                    .post(body)
                    .header(AIConfig.HEADER_API_KEY, apiKey)
                    .header(AIConfig.MT_HEADER_RESOURCE_ID, AIConfig.MT_RESOURCE_ID)
                    .header(AIConfig.MT_HEADER_REQUEST_ID, UUID.randomUUID().toString())
                    .header(AIConfig.KEY_CONTENT_TYPE, "application/json; charset=utf-8");
            final Call call = AIConfig.mtHttpClient.newCall(builder.build());
            if (timeoutMs > 0) {
                //AST分句兜底在实时链路上, 不能按客户端默认的30s卡住后续分句
                call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS);
            }
            try (Response response = call.execute()) {
                if (response.isSuccessful()) {
                    ResponseBody responseBody = response.body();
                    String bodyString = null == responseBody ? null : responseBody.string();
                    if (TextUtils.isEmpty(bodyString)) {
                        return new TranslateAttempt(new OpResult<List<TextTranslation>>(AIConfig.OP_TRANSLATE)
                                .setCode(ErrorCode.SUB_ERR_NOT_FOUND_DATA).setMessage("No Response Body."), true);
                    }
                    final MachineTranslateResponse translationResponse;
                    try {
                        translationResponse = AIConfig.gson.fromJson(bodyString, MachineTranslateResponse.class);
                    } catch (JsonSyntaxException e) {
                        return new TranslateAttempt(new OpResult<List<TextTranslation>>(AIConfig.OP_TRANSLATE)
                                .setCode(ErrorCode.SUB_ERR_PARSE_DATA)
                                .setMessage("Failed to parse data. " + bodyString), false);
                    }
                    if (translationResponse.getCode() != AIConfig.MT_CODE_SUCCESS) {
                        return new TranslateAttempt(new OpResult<List<TextTranslation>>(AIConfig.OP_TRANSLATE)
                                .setCode(ErrorCode.SUB_ERR_OP_FAILED)
                                .setMessage("code : " + translationResponse.getCode()
                                        + ", message : " + translationResponse.getMessage()), false);
                    }
                    if (null == translationResponse.getData()
                            || null == translationResponse.getData().getTranslationList()
                            || translationResponse.getData().getTranslationList().isEmpty()) {
                        return new TranslateAttempt(new OpResult<List<TextTranslation>>(AIConfig.OP_TRANSLATE)
                                .setCode(ErrorCode.SUB_ERR_RESPONSE_BAD_RESULT).setMessage("No translation."), false);
                    }
                    final List<TextTranslation> translations = new ArrayList<>();
                    for (MachineTranslateItem item : translationResponse.getData().getTranslationList()) {
                        translations.add(new TextTranslation(item.getTranslation(), item.getDetectedSourceLanguage()));
                    }
                    return new TranslateAttempt(new OpResult<List<TextTranslation>>(AIConfig.OP_TRANSLATE)
                            .setCode(ErrorCode.ERR_NONE).setData(translations), false);
                } else {
                    int code = response.code();
                    ResponseBody responseBody = response.body();
                    String bodyString = null == responseBody ? "" : responseBody.string();
                    return new TranslateAttempt(new OpResult<List<TextTranslation>>(AIConfig.OP_TRANSLATE)
                            .setCode(ErrorCode.SUB_ERR_IO_EXCEPTION)
                            .setMessage("Service reply an bad code(" + code + "). " + bodyString),
                            code >= 500);
                }
            }
        } catch (Exception e) {
            // 不能吞异常: 超时/断网/鉴权异常都会走到这里, 只报固定文案现场分不清原因
            JL_Log.e(tag, "requestTranslateV3", "翻译请求异常 : " + e.getClass().getSimpleName() + " : " + e.getMessage());
            return new TranslateAttempt(new OpResult<List<TextTranslation>>(AIConfig.OP_TRANSLATE)
                    .setCode(ErrorCode.SUB_ERR_OP_FAILED)
                    .setMessage("Failed to translate text. " + e.getClass().getSimpleName() + " : " + e.getMessage()), true);
        }
    }

    /**
     * 旧版二维码: TranslateText签名接口
     */
    private OpResult<List<TextTranslation>> translateTextByUrl(@NonNull TranslateTextParam param) {
        final AIAuthMessage authMessage = ConfigureKit.getInstance().getAIAuthMessage();
        final DoubaoTranslationMessage translationMessage = null == authMessage ? null : authMessage.getDoubaoTranslationMessage();
        if (null == translationMessage || !authMessage.isValid()) {
            String msg = null == translationMessage ? "NO Doubao Translation Message" : "Auth Message is expired.";
            return new OpResult<List<TextTranslation>>(AIConfig.OP_TRANSLATE)
                    .setCode(ErrorCode.SUB_ERR_PARAMETER).setMessage(msg);
        }
        final String accessKey = translationMessage.getAccessKey();
        final String secretKey = translationMessage.getSecretKey();
        if (TextUtils.isEmpty(accessKey) || TextUtils.isEmpty(secretKey)) {
            return new OpResult<List<TextTranslation>>(AIConfig.OP_TRANSLATE)
                    .setCode(ErrorCode.SUB_ERR_PARAMETER).setMessage("accessKey or secretKey is illegal.");
        }
        TranslateTextRequest request = new TranslateTextRequest(param.getTargetLanguage(), param.getSrcTextList());
        RequestBody body = RequestBody.create(request.toString(), MediaType.get("application/json; charset=utf-8"));
        SignSpeechTranslate signSpeechTranslate = new SignSpeechTranslate(AIConfig.REGION, AIConfig.SERVICE,
                AIConfig.TRANSLATE_TEXT_HOST, AIConfig.TRANSLATE_TEXT_PATH, accessKey, secretKey);
        try {
            JL_Log.d(tag, "translateTextByUrl", "body : " + request + ",\n, param : " + param);
            HashMap<String, String> signHeaders = signSpeechTranslate.getSignHeader(AIConfig.METHOD_POST, new HashMap<>(), request.toString().getBytes(),
                    new Date(), AIConfig.TRANSLATE_ACTION, AIConfig.VERSION);
            String url = signHeaders.get(AIConfig.KEY_URL);
            if (null == url || url.isEmpty()) {
                return new OpResult<List<TextTranslation>>(AIConfig.OP_TRANSLATE)
                        .setCode(ErrorCode.SUB_ERR_PARAMETER).setMessage("No Url.");
            }
            Request.Builder builder = new Request.Builder()
                    .url(url)
                    .post(body);
            addHeader(builder, signHeaders, AIConfig.KEY_HOST);
            addHeader(builder, signHeaders, AIConfig.KEY_X_DATE);
            addHeader(builder, signHeaders, AIConfig.KEY_X_CONTENT_SHA256);
            addHeader(builder, signHeaders, AIConfig.KEY_CONTENT_TYPE);
            addHeader(builder, signHeaders, AIConfig.KEY_AUTHORIZATION);
            try (Response response = AIConfig.httpClient.newCall(builder.build()).execute()) {
                if (response.isSuccessful()) {
                    ResponseBody responseBody = response.body();
                    String bodyString = null == responseBody ? null : responseBody.string();
                    if (null == bodyString || bodyString.isEmpty()) {
                        return new OpResult<List<TextTranslation>>(AIConfig.OP_TRANSLATE)
                                .setCode(ErrorCode.SUB_ERR_NOT_FOUND_DATA).setMessage("No Response Body.");
                    }
                    try {
                        TextTranslationResponse translationResponse = AIConfig.gson.fromJson(bodyString, TextTranslationResponse.class);
                        final ResponseMetaData metaData = translationResponse.getResponseMetadata();
                        if (null != metaData && null != metaData.getError()) {
                            final Error error = metaData.getError();
                            return new OpResult<List<TextTranslation>>(AIConfig.OP_TRANSLATE)
                                    .setCode(ErrorCode.SUB_ERR_OP_FAILED)
                                    .setMessage(CommonUtil.formatString("code : %s, %s", error.getCode(), error.getMessage()));
                        }
                        if (null == translationResponse.getTranslationList() || translationResponse.getTranslationList().isEmpty()) {
                            return new OpResult<List<TextTranslation>>(AIConfig.OP_TRANSLATE)
                                    .setCode(ErrorCode.SUB_ERR_RESPONSE_BAD_RESULT).setMessage("No translation.");
                        }
                        return new OpResult<List<TextTranslation>>(AIConfig.OP_TRANSLATE)
                                .setCode(ErrorCode.ERR_NONE).setData(translationResponse.getTranslationList());
                    } catch (JsonSyntaxException e) {
                        return new OpResult<List<TextTranslation>>(AIConfig.OP_TRANSLATE)
                                .setCode(ErrorCode.SUB_ERR_PARSE_DATA).setMessage("Failed to parse data. " + bodyString);
                    }
                } else {
                    int code = response.code();
                    return new OpResult<List<TextTranslation>>(AIConfig.OP_TRANSLATE)
                            .setCode(ErrorCode.SUB_ERR_IO_EXCEPTION)
                            .setMessage(CommonUtil.formatString("Service reply an bad code(%d).", code));
                }
            }
        } catch (Exception e) {
            return new OpResult<List<TextTranslation>>(AIConfig.OP_TRANSLATE)
                    .setCode(ErrorCode.SUB_ERR_OP_FAILED)
                    .setMessage("Failed to translate text. " + e.getClass().getSimpleName() + " : " + e.getMessage());
        }
    }

    private void callbackWorking(OnTranslateResultCallback callback) {
        if (null == callback) return;
        int state = mWorkState.getState();
        if (state == StateResult.STATE_WORKING) {
            JL_Log.d(tag, "callbackWorking", "same state : " + state);
            return;
        }
        mWorkState.setState(StateResult.STATE_WORKING).setCode(0).setProgress(0);
        final int translationWay = getTranslationWay();
        JL_Log.d(tag, "callbackWorking", "translationWay : " + translationWay);
        if (translationWay == TranslateParam.WAY_TEXT) {
            if (null == mWorkPool || mWorkPool.isShutdown()) {
                mWorkPool = Executors.newSingleThreadExecutor();
            }
        }
        callback.onStart();
    }

    private void callbackTranslationResult(OnTranslateResultCallback callback, TranslationResult result) {
        if (null == callback) return;
        int state = mWorkState.getState();
        if (state != StateResult.STATE_WORKING) return;
        callback.onTranslateResult(result);
    }

    private void callbackTranslationRecord(OnTranslateResultCallback callback, TranslationRecord record) {
        if (null == callback) return;
        int state = mWorkState.getState();
        if (state != StateResult.STATE_WORKING) return;
        callback.onTranslateRecord(record);
    }

    private void callbackTranslationError(OnTranslateResultCallback callback, long id, int code, String message) {
        if (null == callback) return;
        int state = mWorkState.getState();
        if (state != StateResult.STATE_WORKING) return;
        JL_Log.w(tag, "callbackTranslationError", "code : " + CommonUtil.formatInt(code) + ", " + message);
        callback.onTranslateError(id, code, message);
    }

    private void callbackTranslationStop(OnTranslateResultCallback callback, int code, String message) {
        callbackTranslationStop(callback, code, message, true);
    }

    /**
     * 结束翻译会话
     *
     * @param stopTts boolean 是否停止全局TTS队列
     *                <p>
     *                旧会话(已被新一轮替换)收尾时不能停TTS, 否则会误停新一轮的任务。
     *                </p>
     */
    private void callbackTranslationStop(OnTranslateResultCallback callback, int code, String message, boolean stopTts) {
        int state = mWorkState.getState();
        if (state == StateResult.STATE_FINISH) return;
        // 会话已收尾, 允许下一轮start(); 必须在上抛onStop之前复位,
        // 否则AITranslationImpl在onStop里立即重连会被isStarting挡住。
        isStarting = false;
        final int way = getTranslationWay();
        if (isUseStop && stopTts && !mUserStopPending
                && (way == TranslateParam.WAY_AUDIO_STREAM || way == TranslateParam.WAY_AST_AUDIO_STREAM)) {
            // 用户主动停止(关麦/超时看门狗/连接失败)统一走"只记录不下发"的收尾,
            // 不在这里直接停全局TTS, 避免长文本被截断、也避免误停下一轮
            JL_Log.i(tag, "callbackTranslationStop", "user stop, defer finish until tts done.");
            requestUserStopFinish();
            return;
        }
        if (isUseStop) {
            code = ErrorCode.ERR_NONE;
            message = "User stops translating.";
            isUseStop = false;
        }
        JL_Log.i(tag, "callbackTranslationStop", "code : " + CommonUtil.formatInt(code) + ", " + message
                + ", stopTts : " + stopTts);
        uiHandler.removeCallbacks(legacyStopWatchdog);
        uiHandler.removeCallbacks(mUserStopFinishWatchdog);
        mUserStopPending = false;
        clearAstBuffer();
        mWorkState.setState(StateResult.STATE_FINISH);
        if (stopTts && TtsManager.getInstance().isSessionActive(mSessionId)) {
            TtsManager.getInstance().stop();
        }
        if (way == TranslateParam.WAY_TEXT) {
            // 会话已收尾(用户停止/异常): 不再等TTS, 立即放行工作线程
            releaseTextTranslation();
            if (null != mWorkPool && !mWorkPool.isShutdown()) {
                mWorkPool.shutdownNow();
                mWorkPool = null;
            }
        } else {
            // 音频翻译会话结束: 释放AST分句处理线程(平台重连时start会重建)
            releaseAstProcessPool();
        }
        if (null != callback) {
            callback.onStop(code, message);
        }
    }

    private OnTranslateResultCallback getCallback() {
        final Wrapper wrapper = mWorkState.getData();
        if (null == wrapper) return null;
        return wrapper.getCallback();
    }

    private int getTranslationWay() {
        final Wrapper wrapper = mWorkState.getData();
        if (null == wrapper) return -1;
        return wrapper.getParam().getTranslationWay();
    }

    private Configuration getConfiguration() {
        final Wrapper wrapper = mWorkState.getData();
        if (null == wrapper) return null;
        TranslateParam param = wrapper.getParam();
        if (!(param instanceof TranslateAudioParam)) return null;
        return ((TranslateAudioParam) param).getConfiguration();
    }

    private void handleData(String data) {
        if (!isWorking() || null == data || data.isEmpty()) return;
        final Wrapper wrapper = mWorkState.getData();
        if (null == wrapper) return;
        TranslateParam param = wrapper.getParam();
        if (!(param instanceof TranslateAudioParam)) return;
        TranslateAudioParam audioParam = (TranslateAudioParam) param;
        final Configuration configuration = audioParam.getConfiguration();
        final OnTranslateResultCallback callback = wrapper.getCallback();
        final RoleInfo roleInfo = wrapper.getRoleInfo();
        try {
            TranslationResponse response = AIConfig.gson.fromJson(data, TranslationResponse.class);
            JL_Log.d(tag, "handleData", "roleInfo : " + roleInfo + ", json : " + data);
            ResponseMetaData responseMetaData = response.getResponseMetaData();
            final Error error = null == responseMetaData ? null : responseMetaData.getError();
            if (error != null) {
                //-500 INTERNAL_ERROR 没有翻译内容，跳过这个错误
                if (!TextUtils.equals(error.getCode(), "-500") || !TextUtils.equals(error.getMessage(), "INTERNAL_ERROR")) {
                    callbackTranslationError(callback, audioParam.getRecordId(), ErrorCode.SUB_ERR_OP_FAILED, error.toString());
                }
                return;
            }
            Subtitle subtitle = response.getSubtitle();
            if (subtitle == null) return;
            if (subtitle.getDefinite() == Boolean.TRUE) { //断句完成
                if (null == mTranslationResult) {
                    mTranslationResult = new TranslationResult();
                    mTranslationResult.setId(roleInfo.getTranslationMode());
                }
                if (TextUtils.equals(subtitle.getLanguage(), configuration.getSourceLanguage())) {
                    mTranslationResult.setSrcLanguage(subtitle.getLanguage())
                            .setNlpText(subtitle.getText());
                } else { //翻译文本
                    mTranslationResult.setDestLanguage(subtitle.getLanguage())
                            .setTranslationText(subtitle.getText());

                    mTranslationResult.setTranslationTTSData(new AudioData(audioSource, audioParam.getAudioType(), new byte[0]));
                    tryToTTS(wrapper, mTranslationResult.cloneObject());
                }
            }
        } catch (JsonSyntaxException e) {
            callbackTranslationError(callback, audioParam.getRecordId(), ErrorCode.SUB_ERR_PARSE_DATA, "Failed to parse json. " + e);
        }
    }

    private void handleAstTranslationEnd(@NonNull String sourceText, @NonNull String translatedText) {
        if (TextUtils.isEmpty(translatedText)) return;
        final Wrapper wrapper = mWorkState.getData();
        if (null == wrapper || !isWorking()) return;
        final TranslateParam param = wrapper.getParam();
        if (!(param instanceof TranslateAstAudioParam)) return;
        final TranslateAstAudioParam audioParam = (TranslateAstAudioParam) param;
        final Configuration configuration = audioParam.getConfiguration();
        final List<String> targetLanguages = configuration.getTargetLanguages();
        final String targetLang = null == targetLanguages || targetLanguages.isEmpty()
                ? Language.LANG_EN : targetLanguages.get(0);
        //音频来源随新数据不断变化, 这里先取当前值, 避免异步兜底时串到下一句的来源
        final int source = audioSource;
        //分句串行处理: 兜底需要请求文本翻译, 不能并发, 也不能让后一句插到前一句前面
        getAstProcessPool().execute(() -> processAstSegment(wrapper, audioParam, source,
                configuration.getSourceLanguage(), targetLang, sourceText, translatedText));
    }

    /**
     * 处理一个AST分句: 译文缺失时用文本翻译兜底, 再交给TTS/记录管线
     */
    private void processAstSegment(@NonNull Wrapper wrapper, @NonNull TranslateAstAudioParam audioParam,
                                   @AudioSource int audioSource, @Nullable String srcLang,
                                   @NonNull String targetLang, @NonNull String sourceText,
                                   @NonNull String translatedText) {
        if (!isWorking() || mWorkState.getData() != wrapper) return;
        String resultText = translatedText;
        if (isAstTranslationMissing(srcLang, targetLang, sourceText, translatedText)) {
            //服务端把原文当译文返回(短句/跨语种回声): 用机器翻译V3兜底,
            //否则"英译中"会把英文原样显示/播报出来
            final String fallback = translateAstSegmentByText(sourceText, targetLang);
            JL_Log.i(tag, "processAstSegment", "translation equals source. fallback : " + fallback
                    + ", text : " + sourceText);
            if (!TextUtils.isEmpty(fallback)) {
                resultText = fallback;
            }
        }
        dispatchAstResult(wrapper, audioParam, audioSource, srcLang, targetLang, sourceText, resultText);
    }

    /**
     * AST译文是否等于原文(服务端未翻译)
     * <p>
     * 只比较去空白后的文本; 源/目标语言相同(如同语种)时不做兜底。
     * </p>
     */
    private static boolean isAstTranslationMissing(@Nullable String srcLang, @NonNull String targetLang,
                                                   @NonNull String sourceText, @NonNull String translatedText) {
        if (TextUtils.isEmpty(srcLang) || TextUtils.equals(srcLang, targetLang)) return false;
        final String src = sourceText.trim();
        final String dest = translatedText.trim();
        return !src.isEmpty() && src.equalsIgnoreCase(dest);
    }

    /**
     * 用机器翻译V3重新翻译一个AST分句
     * <p>
     * 不指定源语言, 交给服务端检测: 回声场景下真实语种可能与配置相反,
     * 指定错误的源语言会译出乱码。
     * </p>
     *
     * @return String 兜底译文, 失败返回null
     */
    @Nullable
    private String translateAstSegmentByText(@NonNull String text, @NonNull String targetLang) {
        final String apiKey = AiKeys.speech();
        if (TextUtils.isEmpty(apiKey) || isUseStop) return null;
        final MachineTranslateRequest request = new MachineTranslateRequest(null, targetLang,
                Collections.singletonList(text));
        final TranslateAttempt attempt = requestTranslateV3(apiKey, request, AST_FALLBACK_TIMEOUT_MS);
        final OpResult<List<TextTranslation>> result = null == attempt ? null : attempt.result;
        if (null == result || !result.isSuccess()) {
            JL_Log.w(tag, "translateAstSegmentByText", "fallback failed. code : "
                    + (null == result ? -1 : result.getCode()) + ", message : "
                    + (null == result ? "" : result.getMessage()));
            return null;
        }
        final List<TextTranslation> translations = result.getData();
        if (null == translations || translations.isEmpty()) return null;
        return translations.get(0).getTranslation();
    }

    private void dispatchAstResult(@NonNull Wrapper wrapper, @NonNull TranslateAstAudioParam audioParam,
                                   @AudioSource int audioSource, @Nullable String srcLang,
                                   @NonNull String targetLang, @NonNull String sourceText,
                                   @NonNull String translatedText) {
        if (!isWorking() || mWorkState.getData() != wrapper) return;
        if (null == mTranslationResult) {
            mTranslationResult = new TranslationResult();
            mTranslationResult.setId(wrapper.getRoleInfo().getTranslationMode());
        }
        mTranslationResult.setSrcLanguage(srcLang)
                .setNlpText(sourceText)
                .setDestLanguage(targetLang)
                .setTranslationText(translatedText)
                .setTranslationTTSData(new AudioData(audioSource, audioParam.getAudioType(), new byte[0]));
        tryToTTS(wrapper, mTranslationResult.cloneObject());
    }

    @NonNull
    private ExecutorService getAstProcessPool() {
        if (null == mAstProcessPool) {
            synchronized (this) {
                if (null == mAstProcessPool) {
                    mAstProcessPool = Executors.newSingleThreadExecutor();
                }
            }
        }
        return mAstProcessPool;
    }

    private void releaseAstProcessPool() {
        final ExecutorService pool = mAstProcessPool;
        mAstProcessPool = null;
        if (null != pool) {
            pool.shutdownNow();
        }
    }

    private TranslationRecord buildRecord(@NonNull Wrapper wrapper, @NonNull TranslationResult result, String[] filePaths) {
        TranslationRecord record = new TranslationRecord();
        record.setMac(wrapper.getMac());
        record.setSessionId(sessionId);
        RoleInfo roleInfo = wrapper.getRoleInfo();
        record.setRole(roleInfo.getRole());
        record.setNikeName(roleInfo.getRoleName(MainApplication.getApplication()));
        record.setSrcText(result.getNlpText());
        record.setSrcLanguage(result.getSrcLanguage());
        if (null != filePaths && filePaths.length >= 2 && !TextUtils.isEmpty(filePaths[1])) {
            String srcFilePath = filePaths[1];
            record.setSrcFilePath(srcFilePath);
            record.setSrcFileDuration(WavUtil.getWavDuration(srcFilePath));
        }
        record.setDestText(result.getTranslationText());
        record.setDestLanguage(result.getDestLanguage());
        if (null != filePaths && filePaths.length >= 1 && !TextUtils.isEmpty(filePaths[0])) {
            String destFilePath = filePaths[0];
            record.setDestFilePath(destFilePath);
            record.setDestFileDuration(WavUtil.getWavDuration(destFilePath));
        }
        record.setUpdateTime(TranslateUtil.currentTime());
        return record;
    }

    private void tryToTTS(@NonNull Wrapper wrapper, @NonNull TranslationResult result) {
        final OnTtsResultCallback callback = new OnTtsResultCallback() {

            @Override
            public void onStart() {

            }

            @Override
            public void onAudioData(TranslationResult result, AudioData audioData) {
                // 流式音频包: 以轻量结果复用onTranslateResult通道, 逐包上抛 -> SDK串行下发设备
                if (!isWorking()) return;
                final TranslationResult packetResult = new TranslationResult()
                        .setId(result.getId())
                        .setTranslationTTSData(audioData);
                callbackTranslationResult(getCallback(), packetResult);
            }

            @Override
            public void onStop(TranslationResult result, String[] filePaths) {
                if (!isWorking()) {
                    JL_Log.i(tag, "tryToTTS", "Not Working.");
                    handleTtsStopEvent();
                    return;
                }
                final Wrapper mWrapper = mWorkState.getData();
                if (null == mWrapper) return;
                final TranslateParam param = mWrapper.getParam();
                JL_Log.d(tag, "tryToTTS", "onStop --->  " + result);
                TranslationRecord record = buildRecord(mWrapper, result, filePaths);
                //实时翻译(同传/通话)也支持"短间隔分句合并": 服务端断句切碎的同一句话合成一条记录
                //文本翻译的TTS回调永远属于translateText里已上屏/入库的同一条记录, 不能按间隔判断:
                //TTS合成通常超过2秒, 按间隔会判成新记录, 再插一条重复的提示语
                final boolean isSameRecord = param.getTranslationWay() == TranslateParam.WAY_TEXT
                        || !param.isIdAutoInc()
                        || canMergeByShortGap(param.getTranslationRecord(), record);
                if (null == filePaths) {
                    //第一次回调(null)表示合成结束: 文本上屏/入库。
                    //第二次回调(postTtsFiles)固定传非null数组, 没有WAV时是空数组, 它只表示任务收尾,
                    //不能再上屏, 否则同一句会在界面上重复显示。
                    if (param.getTranslationWay() == TranslateParam.WAY_TEXT) {
                        //文本翻译记录已在translateText里上屏/入库, 这里只等收尾回调补音频
                        return;
                    }
                    record.setId(param.getNextRecordId());
                    if (isSameRecord && param.getTranslationRecord() != null) {
                        //合并翻译内容(内部只在锁内做文本合并, 音频IO在锁外)
                        record = mergeTranslationRecord(param, param.getTranslationRecord(), record, false);
                        JL_Log.d(tag, "tryToTTS", "mergeTranslationRecord --->  before. " + record);
                    }
                    // 迟到的结果也要展示/入库(同一轮的最后一句), 只是不再下发/播报
                    callbackTranslationResult(getCallback(), result);
                    callbackTranslationRecord(getCallback(), record);
                    return;
                }
                if (filePaths.length == 0) {
                    //收尾回调但没有WAV(合成失败/编码中止): 只结束任务计数, 不能重复上屏。
                    //合成失败没有WAV时也要结束任务计数, 否则会话会一直等到超时。
                    JL_Log.i(tag, "tryToTTS", "stop without wav file. " + param.getTranslationWay());
                    onTtsTaskFinished();
                    return;
                }

                //带文件的回调才是真正合并; 用结果对象判断是否同一句的重复回调
                final boolean isRepeatMerge = result == mLastMergedTtsResult;
                mLastMergedTtsResult = result;
                if (isSameRecord && param.getTranslationRecord() != null) {
                    record.setId(param.getNextRecordId());
                    //合并翻译内容, 合并音频需要放在子线程操作
                    if (!threadPool.isShutdown()) {
                        final TranslationRecord newRecord = record;
                        threadPool.submit(() -> {
                            final Wrapper wrapper1 = mWorkState.getData();
                            if (null == wrapper1) return;
                            final TranslateParam param1 = wrapper1.getParam();
                            final TranslationRecord target;
                            //音频拼接在mergeTranslationRecord内部锁外完成, 这里只快速回写缓存
                            target = mergeTranslationRecord(param1, param1.getTranslationRecord(),
                                    newRecord, true, isRepeatMerge);
                            synchronized (mRecordLock) {
                                param1.setTranslationRecord(target);
                            }
                            JL_Log.d(tag, "tryToTTS", "mergeTranslationRecord --> " + target);
                            uiHandler.post(() -> tryToSaveRecord());
                            // 合并完成才算该TTS任务结束(音频和文本都已落到记录里)
                            onTtsTaskFinished();
                        });
                        return;
                    }
                    synchronized (mRecordLock) {
                        record = mergeTranslationRecord(param, param.getTranslationRecord(), record, true,
                                isRepeatMerge);
                        param.setTranslationRecord(record);
                    }
                    JL_Log.d(tag, "tryToTTS", "mergeTranslationRecord --> " + record);
                } else {
                    synchronized (mRecordLock) {
                        param.setTranslationRecord(record);
                        //首个分句直接落缓存, 同步记录尾部分句, 供后续幂等合并使用
                        param.setLastMergedSrcText(record.getSrcText());
                        param.setLastMergedDestText(record.getDestText());
                    }
                }
                tryToSaveRecord();
                onTtsTaskFinished();
            }

            @Override
            public void onError(TranslationResult result, int code, String message) {
                callbackTranslationError(getCallback(), wrapper.getParam().getRecordId(), code, message);
                onTtsTaskFinished();
                handleTtsStopEvent();
            }
        };
        // 先计数再入队: 入队失败走onError的扣减, 避免计数为负
        mPendingTtsCount.incrementAndGet();
        boolean ret = TtsManager.getInstance().addTask(wrapper.getMac(), wrapper.getRoleInfo(), isUseA2DP,
                getTtsSessionId(), result, mAudioType, callback);
        JL_Log.d(tag, "tryToTTS", "addTask ---> " + ret);
        if (!ret) {
            int code = ErrorCode.SUB_ERR_OP_FAILED;
            callback.onError(result, code, ErrorCode.code2Msg(code));
        }
    }

    private void tryToSaveRecord() {
        tryToSaveRecord(false);
    }

    /**
     * 保存翻译记录
     *
     * @param force boolean 是否强制保存
     *              <p>
     *              用户主动结束本轮时会先强制停止TTS, 此时isIdleState可能还没刷新,
     *              普通判定会漏掉最后一次落库; 强制保存保证已翻译的内容能进历史记录。
     *              </p>
     */
    private void tryToSaveRecord(boolean force) {
        final Wrapper wrapper = mWorkState.getData();
        if (null == wrapper) return;
        final TranslateParam param = wrapper.getParam();
        final TranslationRecord record;
        final boolean isIdleState;
        synchronized (mRecordLock) {
            record = param.getTranslationRecord();
            if (null == record || !record.isValidRecord() || param.isSaveRecord()) return;
            // 面对面翻译同一条记录会持续增长: 首次插入由DB分配ID, 后续合并记录携带的是内存ID,
            // 直接按内存ID保存会REPLACE出一行新记录; 这里统一回写首次保存的ID, 保证是更新同一行。
            if (!param.isIdAutoInc() && param.getSaveRecordId() != -1
                    && record.getId() != param.getSaveRecordId()) {
                record.setId(param.getSaveRecordId());
            }
            isIdleState = TtsManager.getInstance().isIdleState();
            if (!(param.isIdAutoInc() || param.getTranslationWay() == TranslateParam.WAY_TEXT || force ||
                    (!isConnected() && isIdleState))) {
                return;
            }
            param.setSaveRecordId(record.getId());
            param.setSaveRecordTime(record.getUpdateTime());
        }
        JL_Log.d(tag, "tryToSaveRecord", param
                + ", \n isConnected : " + isConnected() + ", isIdleState : " + isIdleState + ", force : " + force);
        TranslationRepository.getInstance().addTranslationRecord(record, id -> {
            JL_Log.d(tag, "tryToSaveRecord", "insert record success. id = " + id + ", sessionId : " + sessionId
                    + ", record id : " + record.getId());
            if (record.getId() != id) {
                record.setId(id);
            }
            param.setSaveRecordId(id);
            handleTtsStopEvent();
        });
    }

    private void handleTtsStopEvent() {
        final int translationWay = getTranslationWay();
        if (translationWay != TranslateParam.WAY_AUDIO_STREAM
                && translationWay != TranslateParam.WAY_AST_AUDIO_STREAM) {
            //文本翻译的收尾只由TTS任务结束(onTtsTaskFinished)或会话停止(callbackTranslationStop)放行。
            //入库回调也会走到这里, 此时TTS可能还没入队, 提前放行会在TTS刚开始时把会话置为FINISH,
            //逐包上抛的提示语音频会被isWorking()全部丢弃。
            return;
        }
        if (!isConnected() && TtsManager.getInstance().isIdleState()) {
            if (mUserStopPending) {
                uiHandler.post(this::finishUserStop);
                return;
            }
            callbackTranslationStop(getCallback(), ErrorCode.ERR_NONE, "Success");
        }
    }

    /**
     * 放行文本翻译的收尾等待
     * <p>
     * TTS任务数归零时释放; 多个文本时count可能大于1, 一次性减到0,
     * 避免只有一个回调时latch永远等不到归零。
     * </p>
     */
    private void releaseTextTranslation() {
        final CountDownLatch latch = countDownLatch;
        if (null == latch) return;
        while (latch.getCount() > 0) {
            latch.countDown();
        }
    }

    /**
     * 一个TTS任务真正结束(文本和音频都已合并进记录)
     */
    private void onTtsTaskFinished() {
        final int remaining = mPendingTtsCount.decrementAndGet();
        if (remaining > 0) return;
        if (remaining < 0) mPendingTtsCount.set(0);
        if (getTranslationWay() == TranslateParam.WAY_TEXT) {
            //文本翻译: TTS已全部结束, 放行translateText里的收尾等待
            releaseTextTranslation();
        }
        if (mUserStopPending) {
            uiHandler.post(this::finishUserStop);
        }
    }

    /**
     * 用户主动结束本轮
     * <p>
     * 不打断已在队列里的TTS: 它们继续合成并入库(长文本不丢), 但会话已停用,
     * 只记录、不播报/不下发设备; 等这些任务结束后再收尾, 收尾不停止全局TTS,
     * 因此不影响下一轮开始。
     * </p>
     */
    private void requestUserStopFinish() {
        // 注意: 这里不deactivate当前会话。
        // 任务ID语义是"新一轮开始才让上一轮失效": 当前轮结束但还没有新一轮时,
        // 它仍是当前会话, 已排队的TTS要继续合成并正常下发/播报;
        // 只有同一角色开始新一轮时, activateSession才会把旧会话置为失效(只记录不下发)。
        mUserStopPending = true;
        mUserStopRequestTime = SystemClock.uptimeMillis();
        final int pending = mPendingTtsCount.get();
        JL_Log.i(tag, "requestUserStopFinish", "pending tts : " + pending);
        if (pending <= 0) {
            uiHandler.post(this::finishUserStop);
            return;
        }
        uiHandler.removeCallbacks(mUserStopFinishWatchdog);
        uiHandler.postDelayed(mUserStopFinishWatchdog, USER_STOP_FINISH_TIMEOUT_MS);
    }

    private void finishUserStop() {
        if (!mUserStopPending) return;
        final int pending = mPendingTtsCount.get();
        if (pending > 0) {
            final long elapsed = SystemClock.uptimeMillis() - mUserStopRequestTime;
            if (elapsed < USER_STOP_FINISH_TIMEOUT_MS) {
                // 还有TTS任务/音频合并在收尾: 继续等, 不能提前收尾把最后一句丢掉
                JL_Log.d(tag, "finishUserStop", "wait pending tts : " + pending + ", elapsed : " + elapsed);
                uiHandler.removeCallbacks(mUserStopFinishWatchdog);
                uiHandler.postDelayed(mUserStopFinishWatchdog, 200L);
                return;
            }
            JL_Log.w(tag, "finishUserStop", "pending tts timeout : " + pending);
        }
        mUserStopPending = false;
        uiHandler.removeCallbacks(mUserStopFinishWatchdog);
        JL_Log.i(tag, "finishUserStop", "user stop finished. pending tts : " + pending);
        tryToSaveRecord(true);
        callbackTranslationStop(getCallback(), ErrorCode.ERR_NONE, "User stops translating.", false);
    }

    private boolean isConnected() {
        if (getTranslationWay() == TranslateParam.WAY_AST_AUDIO_STREAM) {
            final SimultaneousTranslationV2 astTranslation = mAstTranslation;
            return null != astTranslation && astTranslation.isWorking();
        }
        return mWebSocketClient.isConnected();
    }

    /**
     * 实时翻译是否可按短间隔合并到上一条记录
     * <p>
     * 只对实时模式(isIdAutoInc)生效, 且相邻分句的完成时间间隔不超过
     * {@link #SHORT_GAP_MERGE_TIME_MS}; 超过阈值说明用户真正停顿, 应作为新的一句。
     * </p>
     */
    private boolean canMergeByShortGap(@Nullable TranslationRecord cacheRecord,
                                       @NonNull TranslationRecord newRecord) {
        if (null == cacheRecord) return false;
        final long gap = newRecord.getUpdateTime() - cacheRecord.getUpdateTime();
        final boolean mergeable = gap >= 0 && gap <= SHORT_GAP_MERGE_TIME_MS;
        JL_Log.d(tag, "canMergeByShortGap", "gap : " + gap + ", mergeable : " + mergeable);
        return mergeable;
    }

    private TranslationRecord mergeTranslationRecord(@NonNull TranslateParam param,
                                                     @NonNull TranslationRecord cacheRecord,
                                                     @NonNull TranslationRecord newRecord,
                                                     boolean isMergeAudio) {
        return mergeTranslationRecord(param, cacheRecord, newRecord, isMergeAudio, false);
    }

    /**
     * 合并翻译记录
     *
     * @param isRepeatCallback boolean 是否为同一条TTS结果的重复回调
     *                         <p>
     *                         实时翻译按该标记判重, 不能只按文本判重:
     *                         相邻两句译文相同(如两次"你好，")时会把第二句吞掉。
     *                         </p>
     */
    private TranslationRecord mergeTranslationRecord(@NonNull TranslateParam param,
                                                     @NonNull TranslationRecord cacheRecord,
                                                     @NonNull TranslationRecord newRecord,
                                                     boolean isMergeAudio, boolean isRepeatCallback) {
        JL_Log.d(tag, "mergeTranslationRecord", "cacheRecord : " + cacheRecord
                + ",\nnewRecord : " + newRecord
                + ",\nisMergeAudio : " + isMergeAudio + ", isRepeatCallback : " + isRepeatCallback
                + ", thread : " + Thread.currentThread().getName());
        final TranslationRecord record;
        final boolean isDupSrc;
        final boolean isDupDest;
        // 文本与记录字段的合并只做内存操作, 锁内完成;
        // WAV拼接是文件IO, 必须放到锁外, 否则主线程的tryToSaveRecord会一直等锁导致ANR
        synchronized (mRecordLock) {
            record = newRecord.cloneObject();
            // 实时模式合并后必须沿用原记录的ID: 否则保存时REPLACE会插入新行, 旧的半句会留在库里
            if (param.isIdAutoInc()) {
                //优先用数据库回写的ID: 首条记录入库是异步的, 缓存对象可能还停留在内存ID(或0),
                //直接用内存ID做REPLACE会覆盖不相干的历史记录, 用0又会插入一条重复记录
                final int savedId = param.getSaveRecordId();
                record.setId(savedId > 0 ? savedId : cacheRecord.getId());
            }
            // 幂等合并: 只有"最近一次合并进记录的分句"被重复回调时才跳过append。
            // 不能用 累积文本.endsWith(新分句) 判断: 连续对话里 "when" 天然是 "... well when" 的后缀,
            // 会被误判成重复, 把整条记录截成只剩最后一个分句。
            final String cacheSrcText = null == cacheRecord.getSrcText() ? "" : cacheRecord.getSrcText();
            final String newSrcText = null == newRecord.getSrcText() ? "" : newRecord.getSrcText();
            final String cacheDestText = null == cacheRecord.getDestText() ? "" : cacheRecord.getDestText();
            final String newDestText = null == newRecord.getDestText() ? "" : newRecord.getDestText();
            if (param.isIdAutoInc()) {
                //实时模式按"同一条TTS结果的重复回调"判重; 按文本判重会吞掉相邻的相同译文
                isDupSrc = isRepeatCallback;
                isDupDest = isRepeatCallback;
            } else {
                isDupSrc = isSameText(newSrcText, param.getLastMergedSrcText())
                        || isSameText(cacheSrcText, newSrcText);
                isDupDest = isSameText(newDestText, param.getLastMergedDestText())
                        || isSameText(cacheDestText, newDestText);
            }
            if (isDupSrc) {
                // 重复回调必须保留缓存里的完整文本, 直接沿newRecord会把整条记录截成最后一个分句
                record.setSrcText(cacheSrcText);
                // 重复回调时文本沿用缓存, 但本次才拿到的音频文件仍要补上(文本翻译首条记录没有WAV)
                if (TextUtils.isEmpty(cacheRecord.getSrcFilePath()) && !TextUtils.isEmpty(newRecord.getSrcFilePath())) {
                    record.setSrcFilePath(newRecord.getSrcFilePath());
                    record.setSrcFileDuration(newRecord.getSrcFileDuration());
                } else {
                    record.setSrcFilePath(cacheRecord.getSrcFilePath());
                    record.setSrcFileDuration(cacheRecord.getSrcFileDuration());
                }
            } else {
                record.setSrcText(joinText(cacheSrcText, newSrcText));
            }
            if (isDupDest) {
                record.setDestText(cacheDestText);
                // 同上: 本次回调才生成/拿到的译文WAV要补进记录
                if (TextUtils.isEmpty(cacheRecord.getDestFilePath()) && !TextUtils.isEmpty(newRecord.getDestFilePath())) {
                    record.setDestFilePath(newRecord.getDestFilePath());
                    record.setDestFileDuration(newRecord.getDestFileDuration());
                } else {
                    record.setDestFilePath(cacheRecord.getDestFilePath());
                    record.setDestFileDuration(cacheRecord.getDestFileDuration());
                }
            } else {
                record.setDestText(joinText(cacheDestText, newDestText));
            }
            if (isMergeAudio) {
                // 记录本次真正合并进尾部的分句, 供下一次幂等判断
                if (!newSrcText.isEmpty()) param.setLastMergedSrcText(newSrcText);
                if (!newDestText.isEmpty()) param.setLastMergedDestText(newDestText);
            }
        }
        if (isMergeAudio) {
            //锁外做音频拼接, 避免长时间持锁
            mergeRecordAudioFiles(record, cacheRecord, newRecord, isDupSrc, isDupDest);
        }
        JL_Log.d(tag, "mergeTranslationRecord", "record : " + record);
        return record;
    }

    /**
     * 合并记录音频(锁外执行)
     * <p>
     * 文本部分已在锁内处理完; 这里只做WAV拼接和文件路径/时长回写。
     * </p>
     */
    private void mergeRecordAudioFiles(@NonNull TranslationRecord record,
                                       @NonNull TranslationRecord cacheRecord,
                                       @NonNull TranslationRecord newRecord,
                                       boolean isDupSrc, boolean isDupDest) {
        mergeWavFile(record, cacheRecord.getSrcFilePath(), newRecord.getSrcFilePath(),
                newRecord.getSrcFileDuration(), isDupSrc, false);
        mergeWavFile(record, cacheRecord.getDestFilePath(), newRecord.getDestFilePath(),
                newRecord.getDestFileDuration(), isDupDest, true);
    }

    private void mergeWavFile(@NonNull TranslationRecord record, @Nullable String cachePath,
                              @Nullable String newPath, int newDuration, boolean isDup, boolean isDest) {
        if (isDup) {
            //重复回调的文本分支已选好路径(缓存为空时会采用新文件), 无需再拼
            return;
        }
        if (!TextUtils.isEmpty(cachePath) && !TextUtils.isEmpty(newPath)) {
            if (WavUtil.mergeWavFiles(cachePath, newPath)) {
                setRecordAudioPath(record, cachePath, WavUtil.getWavDuration(cachePath), isDest);
                uiHandler.postDelayed(() -> { //过早删除文件会导致音频播放有问题
                    //播放器还在播/排队时不能删: TTS队列积压时此时文件可能还没轮到播放,
                    //删除会让播放报ENOENT、整句译文语音丢失; 由播放器播完后自行删除
                    if (AudioPlayer.getInstance().isPlayingOrQueued(newPath)) {
                        JL_Log.d(tag, "mergeWavFile", "skip delete, still playing or queued. path : " + newPath);
                        return;
                    }
                    FileUtil.deleteFile(new File(newPath)); //合并完成后，删除多余的文件
                }, newDuration * 1000L + 300L);
            } else {
                JL_Log.w(tag, "mergeWavFile", "mergeWavFiles failed. isDest : " + isDest + ", path : " + newPath);
            }
        } else if (!TextUtils.isEmpty(cachePath)) {
            //本次没有新音频, 保留缓存文件
            setRecordAudioPath(record, cachePath, WavUtil.getWavDuration(cachePath), isDest);
        } else if (!TextUtils.isEmpty(newPath)) {
            setRecordAudioPath(record, newPath, newDuration, isDest);
        }
    }

    private void setRecordAudioPath(@NonNull TranslationRecord record, @NonNull String path,
                                    int duration, boolean isDest) {
        if (isDest) {
            record.setDestFilePath(path);
            record.setDestFileDuration(duration);
        } else {
            record.setSrcFilePath(path);
            record.setSrcFileDuration(duration);
        }
    }

    /**
     * 两个分句是否相同(忽略首尾空白), 任一为空视为不相同
     */
    private static boolean isSameText(String text1, String text2) {
        if (TextUtils.isEmpty(text1) || TextUtils.isEmpty(text2)) return false;
        return text1.trim().equals(text2.trim());
    }

    /**
     * 把新分句拼接到缓存文本尾部(用空格分隔, 空串不产生多余空格)
     * <p>
     * 分句自带首尾空格时不再补空格, 避免出现 "Hello,  hello," 这样的双空格。
     * </p>
     */
    private static String joinText(String cacheText, String newText) {
        if (TextUtils.isEmpty(cacheText)) return null == newText ? "" : newText;
        if (TextUtils.isEmpty(newText)) return cacheText;
        if (cacheText.endsWith(" ") || newText.startsWith(" ")) return cacheText + newText;
        return cacheText + " " + newText;
    }

    private void addHeader(@NonNull Request.Builder builder, @NonNull HashMap<String, String> map, String key) {
        String value = map.get(key);
        if (null == value || value.isEmpty()) return;
        builder.header(key, value);
    }

    private static class Wrapper {
        @NonNull
        private final TranslateParam param;
        @NonNull
        private final OnTranslateResultCallback callback;

        public Wrapper(@NonNull TranslateParam param, @NonNull OnTranslateResultCallback callback) {
            this.param = param;
            this.callback = callback;
        }

        @NonNull
        public TranslateParam getParam() {
            return param;
        }

        @NonNull
        public String getMac() {
            return param.getMac();
        }

        @NonNull
        public RoleInfo getRoleInfo() {
            return param.getRoleInfo();
        }


        @NonNull
        public OnTranslateResultCallback getCallback() {
            return callback;
        }

        @NonNull
        @Override
        public String toString() {
            return "Wrapper{" +
                    "param=" + param +
                    ", \ncallback=" + callback +
                    '}';
        }
    }

    /**
     * 单次翻译请求的结果
     */
    private static class TranslateAttempt {
        private final OpResult<List<TextTranslation>> result;
        private final boolean retryable;

        public TranslateAttempt(OpResult<List<TextTranslation>> result, boolean retryable) {
            this.result = result;
            this.retryable = retryable;
        }
    }
}
