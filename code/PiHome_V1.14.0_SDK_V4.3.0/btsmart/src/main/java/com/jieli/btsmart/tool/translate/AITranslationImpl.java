package com.jieli.btsmart.tool.translate;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;

import androidx.annotation.NonNull;

import com.jieli.bluetooth.annotation.AudioSource;
import com.jieli.bluetooth.annotation.AudioType;
import com.jieli.bluetooth.bean.translation.AudioData;
import com.jieli.bluetooth.bean.translation.TranslationMode;
import com.jieli.bluetooth.bean.translation.TranslationResult;
import com.jieli.bluetooth.constant.Constants;
import com.jieli.bluetooth.constant.ErrorCode;
import com.jieli.bluetooth.interfaces.rcsp.translation.AITranslationCallback;
import com.jieli.bluetooth.interfaces.rcsp.translation.IAITranslationApi;
import com.jieli.bluetooth.utils.CommonUtil;
import com.jieli.bluetooth.utils.JL_Log;
import com.jieli.btsmart.MainApplication;
import com.jieli.btsmart.data.model.translation.RoleInfo;
import com.jieli.btsmart.data.model.translation.TranslationRecord;
import com.jieli.btsmart.tool.ai.doubao.basic.AiKeys;
import com.jieli.btsmart.tool.ai.doubao.translate.MachineTranslation;
import com.jieli.btsmart.tool.ai.doubao.translate.OnTranslateResultCallback;
import com.jieli.btsmart.tool.ai.doubao.translate.model.TranslateAstAudioParam;
import com.jieli.btsmart.tool.ai.doubao.translate.model.TranslateAudioParam;
import com.jieli.btsmart.tool.ai.doubao.translate.model.TranslateTextParam;
import com.jieli.btsmart.tool.ai.doubao.translate.model.language.Language;
import com.jieli.btsmart.tool.ai.doubao.translate.model.request.Configuration;
import com.jieli.btsmart.tool.ai.doubao.tts.TtsManager;
import com.jieli.btsmart.tool.translate.codec.AudioCodec;
import com.jieli.btsmart.tool.translate.codec.JLAV2Codec;
import com.jieli.btsmart.tool.translate.codec.OpusCodec;
import com.jieli.btsmart.tool.translate.codec.PcmCodec;
import com.jieli.btsmart.tool.translate.player.AudioPlayer;
import com.jieli.btsmart.util.NetworkUtil;
import com.jieli.btsmart.util.PcmKit;
import com.jieli.jl_audio_decode.opus.model.OpusOption;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * AITranslationImpl
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc AI云翻译实现
 * @since 2025/6/24
 */
public class AITranslationImpl implements IAITranslationApi {

    /**
     * 文件翻译停止看门狗: 上传完成起算, 每收到一个识别/翻译结果就重置
     * <p>
     * 服务端语音流有约10s的Recv timeout: 文件音频上传完后若迟迟不发StopTranslateRequest,
     * 服务端会回err_code=4001("Recv timeout")并关闭会话, 表现为"翻译失败"。
     * 这里保持3s, 到点先发停止请求让服务端flush尾句; TTS/音频合并由TtsManager继续完成。
     * </p>
     */
    private static final long WRITE_AUDIO_FILE_GRACE_MS = 3000L;
    /**
     * 文件上传完成后最长等待时间(ms)
     * <p>
     * 服务端语音流约10s收不到音频/停止请求会回4001 Recv timeout;
     * 这里硬性在7s内发出StopTranslateRequest, 让服务端flush结果后关闭,
     * 避免TTS/结果回调把停止时间拖过服务端超时。
     * </p>
     */
    private static final long WRITE_AUDIO_FILE_MAX_WAIT_MS = 7000L;
    /**
     * 文件翻译首段宽限上限: 覆盖开头静音/服务端处理长文件的首次结果延迟
     */
    private static final long WRITE_AUDIO_FILE_FIRST_RESULT_GRACE_MAX_MS = 10000L;
    /**
     * 等待文件上传开始/完成的超时(ms)
     */
    private static final long WRITE_AUDIO_FILE_UPLOAD_TIMEOUT_MS = 20000L;
    /**
     * 主动收尾后等待翻译会话真正结束的回调超时(ms)
     */
    private static final long WRITE_AUDIO_FILE_STOP_TIMEOUT_MS = 1000L;
    /**
     * 判「一条结果都没有」前等 TTS 收尾的上限(ms)
     * <p>
     * 字幕到达要先走 TTS 合成, 合成完成才落库并上抛结果 —— 这个窗口晚于看门狗的宽限。
     * 2026-11-13 日志: 18.1 看门狗到期 → 18.5 收到字幕 → 19.1 判无结果 → 20.0 记录才落库,
     * 界面同时出现译文和「未获得翻译结果，请靠近麦克风后重试」。
     * </p>
     */
    private static final long WRITE_AUDIO_FILE_TTS_TIMEOUT_MS = 5000L;
    /**
     * TTS 空闲后再等结果上抛的收尾窗口(ms)
     * <p>
     * TTS worker 置空闲与其 onStop 回调里的落库/上抛相差几毫秒, 不留窗口会在这一瞬间
     * 仍读到 resultCount = 0。
     * </p>
     */
    private static final long WRITE_AUDIO_FILE_RESULT_SETTLE_MS = 300L;
    /**
     * 翻译异常重试最大次数
     */
    private static final int MAX_RETRY_COUNT = 3;
    /**
     * 重试基础退避延迟(ms)
     */
    private static final long RETRY_BASE_DELAY_MS = 500L;
    /**
     * 服务端主动结束AST会话的状态码
     * <p>
     * 固件长时间只推静音帧时, 豆包AST会返回"Timeout waiting next packet, session has ended"。
     * 这是会话级错误: 重连即可继续翻译, 不能升级为整轮翻译失败。
     * </p>
     */
    private static final int AST_SESSION_TIMEOUT_CODE = 45000081;
    /**
     * 会话级错误重连的最大退避(ms)
     */
    private static final long SESSION_RETRY_MAX_DELAY_MS = 3000L;

    private static Context getContext() {
        return MainApplication.getApplication();
    }

    private final String tag = getClass().getSimpleName();
    /**
     * 设备地址
     */
    @NonNull
    private final String mac;
    /**
     * 工作状态
     */
    private TranslateState workState = TranslateState.STATE_IDLE;
    /**
     * AI云翻译事件回调
     */
    private TranslationStateCallback mTranslateCallback;
    /**
     * AI云翻译事件回调
     */
    private Wrapper mCallback;
    /**
     * 音频解码器
     */
    private AudioCodec mDecoder;
    /**
     * 第二个音频解码器
     */
    private AudioCodec mSecondDecoder;
    /**
     * 是否已打印上行音频首包
     * <p>
     * 仅诊断用: 通话翻译要求上下行各一路解码器, 首包日志用于确认下行是否真的到达。
     * </p>
     */
    private volatile boolean isLoggedUpLinkAudio;
    /**
     * 是否已打印下行音频首包
     */
    private volatile boolean isLoggedDownLinkAudio;
    /**
     * 源语言
     */
    @NonNull
    private String srcLanguage = Language.LANG_ZH;
    /**
     * 翻译语言
     */
    @NonNull
    private final List<String> destLanguage;
    /**
     * 会议ID
     */
    private int sessionId;
    /**
     * 是否使用A2DP播报
     */
    private boolean isUseA2DP;
    /**
     * 当前翻译模式的音频类型(TranslationMode#getAudioType)
     * <p>
     * 文本翻译(提示语/键盘输入)没有输入音频可继承类型, TTS下发编码格式用该值。
     * </p>
     */
    @AudioType
    private volatile int audioType = Constants.AUDIO_TYPE_OPUS;
    /**
     * 是否使用同声传译AST v2.0引擎
     */
    private boolean useAstEngine;
    /**
     * 任务线程池
     */
    private volatile ExecutorService mThreadPool;
    /**
     * 文本翻译器
     */
    private volatile MachineTranslation textTranslation;
    /**
     * 主解码器对应的翻译会话回调
     * <p>
     * 退出翻译模式时需要显式停掉它持有的MachineTranslation/AST会话:
     * 解码器release时库会把onComplete回调丢弃(dispatchStateCallback里mReleased判断),
     * 只靠回调兜底会漏关WebSocket, 留下服务端约9s超时后才回收的僵尸会话。
     * </p>
     */
    private CustomAudioStreamCallback mStreamCallback;
    /**
     * 第二解码器对应的翻译会话回调
     */
    private CustomAudioStreamCallback mSecondStreamCallback;
    /**
     * 文件翻译(面对面录音文件)使用的翻译会话回调
     * <p>
     * 文件翻译的回调是在[#writeAudioFile]里临时创建的, 不在[#initDecoder]的管理范围内,
     * 同样需要在退出时显式停止: 解码器release会丢弃onStop, AST连接会被遗留到服务端超时。
     * </p>
     */
    private volatile CustomAudioStreamCallback mFileStreamCallback;
    /**
     * 设备录音翻译(面对面设备端录音)使用的翻译会话回调
     */
    private volatile CustomAudioStreamCallback mDeviceRecordCallback;

    public AITranslationImpl(@NonNull String mac) {
        this.mac = mac;
        destLanguage = new ArrayList<>();
        destLanguage.add(Language.LANG_EN);
    }

    @Override
    public boolean isWorking() {
        return workState == TranslateState.STATE_WORKING;
    }

    public boolean isPaused() {
        return workState == TranslateState.STATE_PAUSE;
    }

    @Override
    public void startTranslating(@NonNull TranslationMode mode, @NonNull AITranslationCallback callback) {
        this.audioType = mode.getAudioType();
        //新一轮开始: 上一轮回调一律作废, 其迟到的结果/错误不能打到新会话上
        final Wrapper previous = mCallback;
        if (null != previous) {
            previous.invalidate();
        }
        this.mCallback = new Wrapper(isUseA2DP, mode, mTranslateCallback, callback);
        SystemClock.sleep(80);
        initDecoder(mode, this.mCallback);
        postTranslateState(TranslateState.STATE_WORKING);
        this.mCallback.postStartEvent();
    }

    @Override
    public void stopTranslating() {
        //停止云翻译流程
        releaseDecoder();
        AudioPlayer.getInstance().release();
        postTranslateState(TranslateState.STATE_IDLE);
        final Wrapper callback = mCallback;
        if (callback != null) {
            callback.postStopEvent(ErrorCode.ERR_NONE, "Stop Translating.");
            //本轮已收尾: 之后到达的翻译结果/错误全部丢弃
            callback.invalidate();
            mCallback = null;
        }
    }

    @Override
    public void writeAudio(@NonNull AudioData audioData) {
        if (!isWorking() || null == mCallback) return;
        final int mode = mCallback.getMode().getMode();
        //诊断: 通话翻译依赖上下行两路解码器, 首包确认两路音频是否都到达
        if (audioData.getSource() == AudioData.SOURCE_E_SCO_DOWN_LINK) {
            if (!isLoggedDownLinkAudio) {
                isLoggedDownLinkAudio = true;
                JL_Log.i(tag, "writeAudio", "first down-link audio. type : " + audioData.getType()
                        + ", size : " + audioData.getAudioData().length + ", secondDecoder : " + mSecondDecoder);
            }
        } else if (!isLoggedUpLinkAudio) {
            isLoggedUpLinkAudio = true;
            JL_Log.i(tag, "writeAudio", "first up-link audio. source : "
                    + AudioData.printfAudioSource(audioData.getSource()) + ", type : " + audioData.getType()
                    + ", size : " + audioData.getAudioData().length + ", decoder : " + mDecoder);
        }
        if ((mode == TranslationMode.MODE_CALL_TRANSLATION && audioData.getSource() == AudioData.SOURCE_E_SCO_DOWN_LINK)
                || (mode == TranslationMode.MODE_FACE_TO_FACE_TRANSLATION && audioData.getType() != Constants.AUDIO_TYPE_PCM)) {
            if (mSecondDecoder != null) {
                mSecondDecoder.writeAudioData(audioData);
            }
            return;
        }
        if (mDecoder != null) {
            mDecoder.writeAudioData(audioData);
        }
    }

    public void setTranslateCallback(TranslationStateCallback callback) {
        this.mTranslateCallback = callback;
    }

    public void updateLanguage(@NonNull String srcLanguage, @NonNull List<String> destLanguage) {
        JL_Log.d(tag, "updateLanguage", "srcLanguage : " + srcLanguage + ", destLanguage : " + destLanguage);
        this.srcLanguage = srcLanguage;
        if (!destLanguage.isEmpty()) {
            this.destLanguage.clear();
            this.destLanguage.addAll(destLanguage);
        }
    }

    public void setSessionId(int sessionId) {
        this.sessionId = sessionId;
    }

    public void setUseA2DP(boolean useA2DP) {
        isUseA2DP = useA2DP;
    }

    public void setUseAstEngine(boolean useAstEngine) {
        this.useAstEngine = useAstEngine;
    }

    /**
     * 暂停翻译
     */
    public boolean pauseTranslate() {
        if (!isWorking()) return false;
        //停止云翻译流程
        releaseDecoder();
        postTranslateState(TranslateState.STATE_PAUSE);
        return true;
    }

    /**
     * 恢复翻译
     */
    public boolean resumeTranslate() {
        if (!isPaused()) return false;
        final Wrapper wrapper = mCallback;
        if (null == wrapper) return false;
        initDecoder(wrapper.getMode(), wrapper);
        postTranslateState(TranslateState.STATE_WORKING);
        return true;
    }

    /**
     * 写入音频文件(默认是麦克风输入，PCM音频)
     *
     * @param roleInfo    RoleInfo 角色
     * @param pcmFilePath String 音频文件路径
     */
    public void writeAudioFile(@NonNull RoleInfo roleInfo, String pcmFilePath) {
        writeAudioFile(roleInfo, AudioData.SOURCE_PHONE_MIC, Constants.AUDIO_TYPE_PCM, pcmFilePath);
    }

    /**
     * 写入音频文件
     *
     * @param roleInfo RoleInfo 角色
     * @param source   int 音频来源
     * @param type     int 音频类型
     * @param filePath String 音频文件路径
     */
    public void writeAudioFile(@NonNull RoleInfo roleInfo, @AudioSource int source, @AudioType int type, String filePath) {
        if (null == mThreadPool || mThreadPool.isShutdown() || !isWorking()) {
            JL_Log.w(tag, "writeAudioFile", "No working");
            return;
        }
        final AudioCodec codec = getAudioCodec(roleInfo, source, type);
        if (null == codec) {
            JL_Log.w(tag, "writeAudioFile", "Not found audio codec.");
            return;
        }
        JL_Log.d(tag, "writeAudioFile", "start. file Path : " + filePath);
        mThreadPool.submit(() -> {
            // 文件翻译会话状态机(统一监视器驱动):
            // 1. 等翻译会话就绪并整段文件上传完成(uploadFinished)
            // 2. 上传完成起跑“停止看门狗”: 每收到识别/翻译结果(resultCount++)就重置计时
            // 3. 连续无新结果 / 自然结束(onStop) / 超时 才收尾, 避免固定宽限把尾句译文掐断
            final Object lock = new Object();
            final boolean[] uploadFinished = {false};
            final int[] resultCount = {0};
            final boolean[] stopped = {false};
            final long[] uploadFinishedTime = {0};
            final int[] stopReason = {ErrorCode.ERR_NONE};
            final String[] stopMessage = {""};
            final long fileDurationMs = estimatePcmDurationMs(filePath, type);
            JL_Log.d(tag, "writeAudioFile", "startDecodeStream, fileDuration : " + fileDurationMs + "ms");
            String srcLang = getSrcLanguageByRole(roleInfo);
            List<String> destLang = new ArrayList<>();
            destLang.add(getDestLanguageByRole(roleInfo));
            final CustomAudioStreamCallback streamCallback = new CustomAudioStreamCallback(mac, codec, roleInfo, srcLang, destLang,
                    sessionId, isUseA2DP, false, (null == mCallback ? 0 : mCallback.getRecordId()),
                    useAstEngine, audioType,
                    new OnTranslateResultCallback() {
                        @Override
                        public void onTranslateRecord(@NonNull TranslationRecord record) {
                            if (null != mCallback) {
                                mCallback.onTranslateRecord(record);
                            }
                            // 识别结果已落库上抛 → 同样视为“有新结果”, 重置看门狗
                            synchronized (lock) {
                                resultCount[0]++;
                                lock.notifyAll();
                            }
                        }

                        @Override
                        public void onStart() {
                            // 翻译会话就绪后才回调: 整段文件在此同步上送, 完成后标记上传结束
                            writeFileData(codec, source, type, filePath);
                            synchronized (lock) {
                                uploadFinishedTime[0] = SystemClock.uptimeMillis();
                                uploadFinished[0] = true;
                                lock.notifyAll();
                            }
                        }

                        @Override
                        public void onTranslateResult(@NonNull TranslationResult result) {
                            if (null != mCallback) {
                                mCallback.onTranslateResult(result);
                            }
                            // 收到识别/合成结果 → 重置停止看门狗
                            synchronized (lock) {
                                resultCount[0]++;
                                lock.notifyAll();
                            }
                        }

                        @Override
                        public void onTranslateError(long id, int code, String message) {
                            JL_Log.i(tag, "writeAudioFile", "onTranslateError --> " + code + ", " + message);
                            if (null != mCallback) {
                                mCallback.onTranslateError(id, code, message);
                            }
                        }

                        @Override
                        public void onStop(int reason, String message) {
                            JL_Log.i(tag, "writeAudioFile", "onStop --> " + reason + ", " + message);
                            if (null != mCallback) {
                                mCallback.onStop(reason, message);
                            }
                            synchronized (lock) {
                                stopReason[0] = reason;
                                stopMessage[0] = message;
                                stopped[0] = true;
                                lock.notifyAll();
                            }
                        }
                    });
            // 文件翻译没有"下一轮"概念: TTS必须完整下发/播报, 使用专用会话ID
            streamCallback.setForceTtsOutput(true);
            //登记到退出路径: 用户中途退出时由[#stopStreamTranslation]显式结束本轮翻译会话
            mFileStreamCallback = streamCallback;
            codec.startDecodeStream(streamCallback);
            // 等文件上传完成(超时兜底, 防翻译会话一直不就绪导致永久阻塞)
            synchronized (lock) {
                final long uploadDeadline = SystemClock.uptimeMillis() + WRITE_AUDIO_FILE_UPLOAD_TIMEOUT_MS;
                while (!uploadFinished[0] && !stopped[0]) {
                    final long remain = uploadDeadline - SystemClock.uptimeMillis();
                    if (remain <= 0) break;
                    try {
                        lock.wait(Math.min(remain, 500L));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
                // 上传完成 → 跑停止看门狗; 有新结果会 notify 提前唤醒并重新计时
                if (!stopped[0] && uploadFinished[0]) {
                    // 首段宽限: 覆盖“开头静音/服务器处理长文件”导致的首次结果延迟
                    long graceMs = Math.max(WRITE_AUDIO_FILE_GRACE_MS,
                            Math.min(fileDurationMs, WRITE_AUDIO_FILE_FIRST_RESULT_GRACE_MAX_MS));
                    final long maxWaitDeadline = uploadFinishedTime[0] + WRITE_AUDIO_FILE_MAX_WAIT_MS;
                    int lastResultMark = resultCount[0];
                    while (!stopped[0]) {
                        // 硬上限: 必须早于服务端约10s的Recv timeout发出停止请求
                        final long maxRemain = maxWaitDeadline - SystemClock.uptimeMillis();
                        if (maxRemain <= 0) break;
                        try {
                            lock.wait(Math.min(graceMs, maxRemain));
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                        if (stopped[0]) break;
                        if (resultCount[0] != lastResultMark) {
                            lastResultMark = resultCount[0];
                            // 已收到结果 → 后续停顿用短宽限即可
                            graceMs = WRITE_AUDIO_FILE_GRACE_MS;
                            continue;
                        }
                        // 不再等待TTS: 先发停止请求让服务端flush尾句(避免10s Recv timeout),
                        // TTS任务会继续合成并入库, 由MachineTranslation等待它们结束后再收尾
                        break;
                    }
                }
            }
            // 快照终态: 看门狗到期(未自然结束)则主动收尾
            final boolean needStop;
            synchronized (lock) {
                needStop = !stopped[0];
            }
            if (needStop) {
                JL_Log.d(tag, "writeAudioFile", "watchdog timeout, stop decode & translate session.");
                codec.stopDecodeStream();
                final long stopDeadline = SystemClock.uptimeMillis() + WRITE_AUDIO_FILE_STOP_TIMEOUT_MS;
                synchronized (lock) {
                    while (!stopped[0]) {
                        final long remain = stopDeadline - SystemClock.uptimeMillis();
                        if (remain <= 0) break;
                        try {
                            lock.wait(remain);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                }
            }
            // 看门狗到期时服务端结果可能刚回来、正在 TTS 合成: 合成完成才会落库并上抛结果,
            // 此刻 resultCount 仍是 0。不等它收尾就判「没有翻译结果」会误报 —— 见
            // WRITE_AUDIO_FILE_TTS_TIMEOUT_MS 的日志判据。
            synchronized (lock) {
                final long ttsDeadline = SystemClock.uptimeMillis() + WRITE_AUDIO_FILE_TTS_TIMEOUT_MS;
                while (resultCount[0] == 0 && !TtsManager.getInstance().isIdleState()
                        && SystemClock.uptimeMillis() < ttsDeadline) {
                    try {
                        lock.wait(100L);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
                // TTS 置空闲与其 onStop 里的落库上抛有几毫秒差, 再留一个收尾窗口
                if (resultCount[0] == 0) {
                    try {
                        lock.wait(WRITE_AUDIO_FILE_RESULT_SETTLE_MS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
            final int finalResultCount;
            final int finalStopReason;
            final String finalStopMessage;
            synchronized (lock) {
                finalResultCount = resultCount[0];
                finalStopReason = stopReason[0];
                finalStopMessage = stopMessage[0];
            }
            if (finalResultCount == 0) {
                JL_Log.w(tag, "writeAudioFile", "no translation result. reason : "
                        + CommonUtil.formatInt(finalStopReason) + ", " + finalStopMessage);
            }
            JL_Log.d(tag, "writeAudioFile", "stop");
            //本轮文件翻译已收尾, 解除登记(退出时不再重复停止)
            if (mFileStreamCallback == streamCallback) {
                mFileStreamCallback = null;
            }
        });
    }

    /**
     * 开始设备录音解码
     *
     * @param roleInfo RoleInfo 角色
     * @return boolean 结果
     */
    public boolean startDeviceRecordDecoder(@NonNull RoleInfo roleInfo) {
        if (mSecondDecoder == null) return false;
        if (stopDeviceRecordDecoder()) {
            SystemClock.sleep(100);
        }
        String srcLang = getSrcLanguageByRole(roleInfo);
        List<String> destLang = new ArrayList<>();
        destLang.add(getDestLanguageByRole(roleInfo));
        //登记到退出路径: 用户中途退出时由[#stopStreamTranslation]显式结束本轮翻译会话
        mDeviceRecordCallback = new CustomAudioStreamCallback(mac, mSecondDecoder,
                roleInfo, srcLang, destLang, sessionId, isUseA2DP, false,
                (null == mCallback ? 0 : mCallback.getRecordId()), useAstEngine, audioType, mCallback);
        mSecondDecoder.startDecodeStream(mDeviceRecordCallback);
        return true;
    }

    /**
     * 停止设备录音解码
     *
     * @return boolean 结果
     */
    public boolean stopDeviceRecordDecoder() {
        if (mSecondDecoder == null) return false;
        if (mSecondDecoder.isWorking()) {
            mSecondDecoder.stopDecodeStream();
            return true;
        }
        return false;
    }

    /**
     * 是否正在翻译文本
     *
     * @return boolean 结果
     */
    public boolean isTextTranslating() {
        return textTranslation != null && textTranslation.isWorking();
    }

    /**
     * 翻译文本
     *
     * @param roleInfo RoleInfo 角色
     * @param texts    List\<String\> 文本信息
     * @return boolean 操作结果
     */
    public boolean translateText(@NonNull RoleInfo roleInfo, @NonNull List<String> texts) {
        if (null == textTranslation) {
            textTranslation = new MachineTranslation();
            textTranslation.setSessionId(sessionId);
            textTranslation.setUseA2DP(isUseA2DP);
        }
        textTranslation.setAudioType(audioType);
        if (textTranslation.isWorking()) return false;
        String srcLang = getSrcLanguageByRole(roleInfo);
        String destLang = getDestLanguageByRole(roleInfo);
        JL_Log.d(tag, "translateText", "srcLang : " + srcLang + ", destLang : " + destLang);
        textTranslation.start(new TranslateTextParam(mac, roleInfo,
                (null == mCallback ? 0 : mCallback.getRecordId()),
                srcLang, destLang, texts), mCallback);
        return true;
    }

    private String getSrcLanguageByRole(@NonNull RoleInfo roleInfo) {
        String targetLang = destLanguage.isEmpty() ? Language.LANG_EN : destLanguage.get(0);
        return roleInfo.getRole() == RoleInfo.ROLE_DEVICE ? targetLang : srcLanguage;
    }

    private String getDestLanguageByRole(@NonNull RoleInfo roleInfo) {
        String targetLang = destLanguage.isEmpty() ? Language.LANG_EN : destLanguage.get(0);
        return roleInfo.getRole() == RoleInfo.ROLE_DEVICE ? srcLanguage : targetLang;
    }

    private AudioCodec getAudioCodec(@NonNull RoleInfo roleInfo, int source, int type) {
        final AudioCodec codec;
        if (roleInfo.getTranslationMode() == TranslationMode.MODE_FACE_TO_FACE_TRANSLATION) {
            if (type != Constants.AUDIO_TYPE_PCM) {
                codec = mSecondDecoder;
            } else {
                codec = mDecoder;
            }
        } else {
            if (source == AudioData.SOURCE_E_SCO_DOWN_LINK) {
                codec = mSecondDecoder;
            } else {
                codec = mDecoder;
            }
        }
        return codec;
    }

    private void writeFileData(@NonNull AudioCodec codec, @AudioSource int source, @AudioType int type, String filePath) {
        if (!codec.isWorking()) return;
        try (FileInputStream fis = new FileInputStream(filePath)) {
            byte[] buf = new byte[200 * 32];
            int bytesLeft = fis.available();
            while (bytesLeft > 0) {
                int readSize = fis.read(buf);
                if (readSize == -1) break;
                byte[] data = Arrays.copyOfRange(buf, 0, readSize);
                codec.writeAudioData(new AudioData(source, type, data));
                bytesLeft -= readSize;
            }
        } catch (IOException e) {
            JL_Log.w(tag, "writeFileData", "Exception : " + e.getMessage());
        }
        // 注意: 这里不能立即 stopDecodeStream()。
        // 一旦立刻结束, 解码 onStop 链会马上结束翻译会话, 若服务器还没把尾句译文 flush 回来就会被丢弃。
        // 收尾由 writeAudioFile 的宽限看门狗统一处理: 到期/自然结束再停。
    }

    /**
     * 估算录音文件时长(ms), 用于文件翻译收尾看门狗的首段宽限
     * <p>
     * 仅对PCM(16k/16bit/mono)估算; 其它编码返回0, 由调用方回落固定短宽限。
     * </p>
     */
    private long estimatePcmDurationMs(String filePath, int type) {
        if (type != Constants.AUDIO_TYPE_PCM) return 0L;
        final long bytes;
        try {
            bytes = new File(filePath).length();
        } catch (Exception e) {
            return 0L;
        }
        final long bytesPerSec = 16000L * 2L; // 16k * 16bit/mono
        return bytesPerSec > 0 ? bytes * 1000L / bytesPerSec : 0L;
    }

    private void initDecoder(@NonNull TranslationMode mode, @NonNull TranslationStateCallback callback) {
        releaseDecoder();
        JL_Log.d(tag, "initDecoder", "" + mode);
        final int translationMode = mode.getMode();
        switch (translationMode) {
            case TranslationMode.MODE_IDLE:
            case TranslationMode.MODE_RECORD: //不处理
                break;
            case TranslationMode.MODE_CALL_TRANSLATION:
            case TranslationMode.MODE_CALL_RECORD: {
                if (mode.getAudioType() == Constants.AUDIO_TYPE_OPUS) {
                    mDecoder = new OpusCodec();
                    if (translationMode == TranslationMode.MODE_CALL_TRANSLATION) {
                        mSecondDecoder = new OpusCodec();
                    }
                } else if (mode.getAudioType() == Constants.AUDIO_TYPE_JLA_V2) {
                    mDecoder = new JLAV2Codec();
                    mSecondDecoder = new JLAV2Codec();
                }
                if (mDecoder != null) {
                    OpusOption option = translationMode == TranslationMode.MODE_CALL_RECORD ?
                            new OpusOption().setHasHead(false).setChannel(2).setPacketSize(80) : new OpusOption();
                    JL_Log.d(tag, "initDecoder", "start phone decoder. srcLanguage : " + srcLanguage
                            + ", destLanguage : " + destLanguage + ", decoder : " + mDecoder);
                    mStreamCallback = new CustomAudioStreamCallback(mac, mDecoder,
                            new RoleInfo(translationMode, RoleInfo.ROLE_PHONE), srcLanguage, destLanguage,
                            sessionId, isUseA2DP, true,
                            (null == mCallback ? 0 : mCallback.getRecordId()), useAstEngine,
                            mode.getAudioType(), callback);
                    mDecoder.startDecodeStream(option, mStreamCallback);
                }
                if (mSecondDecoder != null) {
                    RoleInfo deviceRole = new RoleInfo(translationMode, RoleInfo.ROLE_DEVICE);
                    String srcLang = getSrcLanguageByRole(deviceRole);
                    List<String> destLang = new ArrayList<>();
                    destLang.add(getDestLanguageByRole(deviceRole));
                    JL_Log.d(tag, "initDecoder", "start device decoder. srcLanguage : " + srcLang
                            + ", destLanguage : " + destLang + ", decoder : " + mSecondDecoder);
                    mSecondStreamCallback = new CustomAudioStreamCallback(mac, mSecondDecoder,
                            deviceRole, srcLang, destLang, sessionId, isUseA2DP, true,
                            (null == mCallback ? 0 : mCallback.getRecordId()), useAstEngine,
                            mode.getAudioType(), callback);
                    mSecondDecoder.startDecodeStream(mSecondStreamCallback);
                }
                break;
            }
            case TranslationMode.MODE_FACE_TO_FACE_TRANSLATION:
                //创建任务线程池
                initThreadPool();
                mDecoder = new PcmCodec();
                if (mode.getAudioType() == Constants.AUDIO_TYPE_OPUS) {
                    mSecondDecoder = new OpusCodec();
                } else if (mode.getAudioType() == Constants.AUDIO_TYPE_JLA_V2) {
                    mSecondDecoder = new JLAV2Codec();
                }
                break;
            case TranslationMode.MODE_AUDIO_TRANSLATION:
            case TranslationMode.MODE_RECORDING_TRANSLATION: {
                if (mode.getRecordingStrategy() == TranslationMode.STRATEGY_CUSTOM_RECORDING) {
                    JL_Log.d(tag, "initDecoder", "APP Record");
                    mDecoder = new PcmCodec();
                } else {
                    if (mode.getAudioType() == Constants.AUDIO_TYPE_OPUS) {
                        mDecoder = new OpusCodec();
                    } else if (mode.getAudioType() == Constants.AUDIO_TYPE_JLA_V2) {
                        mDecoder = new JLAV2Codec();
                    } else if (mode.getAudioType() == Constants.AUDIO_TYPE_PCM) {
                        mDecoder = new PcmCodec();
                    }
                }
                if (mDecoder != null) {
                    mStreamCallback = new CustomAudioStreamCallback(mac, mDecoder,
                            new RoleInfo(translationMode, RoleInfo.ROLE_PHONE), srcLanguage, destLanguage,
                            sessionId, isUseA2DP, true,
                            (null == mCallback ? 0 : mCallback.getRecordId()), useAstEngine,
                            mode.getAudioType(), callback);
                    mDecoder.startDecodeStream(mStreamCallback);
                }
                break;
            }
            case TranslationMode.MODE_CALL_TRANSLATION_WITH_STEREO: {
                //暂时只支持立体声OPUS格式
                if (mode.getAudioType() == Constants.AUDIO_TYPE_OPUS) {
                    mDecoder = new OpusCodec();
                }
                if (mDecoder != null) {
                    mStreamCallback = new CustomAudioStreamCallback(mac, mDecoder,
                            new RoleInfo(translationMode, RoleInfo.ROLE_PHONE), srcLanguage, destLanguage,
                            sessionId, isUseA2DP, true,
                            (null == mCallback ? 0 : mCallback.getRecordId()), useAstEngine,
                            mode.getAudioType(), callback);
                    mDecoder.startDecodeStream(new OpusOption()
                            .setHasHead(false)
                            .setChannel(2)
                            .setPacketSize(80), mStreamCallback);
                }
                break;
            }
            case TranslationMode.MODE_F2F_TRANSLATION_LEFT_AND_RIGHT_EAR: {
                // 当前App未暴露该模式(仅SDK Demo使用)。该模式在App端没有解码器分支,
                // SDK下发的音频会被丢弃; 本次仅记录该缺口, 不在本次改动中修复。
                JL_Log.w(tag, "initDecoder", "MODE_F2F_TRANSLATION_LEFT_AND_RIGHT_EAR is not supported in App.");
                break;
            }
        }
    }

    private void releaseDecoder() {
        JL_Log.i(tag, "releaseDecoder", "");
        //必须先停翻译会话再释放解码器: release虽然会补发onStop, 但属于被动结束,
        //AST/WebSocket仍会一直开着直到服务端约9s后超时踢掉, 且超时回调会误伤下一轮翻译
        stopStreamTranslation();
        if (mDecoder != null) {
            mDecoder.release();
            mDecoder = null;
        }
        if (mSecondDecoder != null) {
            mSecondDecoder.release();
            mSecondDecoder = null;
        }
        releaseThreadPool();
    }

    /**
     * 停止解码器上挂载的翻译会话
     * <p>
     * 退出/切换/暂停翻译时调用: 让MachineTranslation正常结束AST会话(发送FinishSession并断开连接),
     * 而不是等解码器release或服务端超时。
     * <p>
     * 覆盖[#initDecoder]创建的实时会话回调, 以及[#writeAudioFile]、[#startDeviceRecordDecoder]
     * 临时创建的文件翻译/设备录音翻译回调 —— 这些回调同样挂着AST连接。
     * </p>
     */
    private void stopStreamTranslation() {
        stopStreamCallback(mStreamCallback);
        mStreamCallback = null;
        stopStreamCallback(mSecondStreamCallback);
        mSecondStreamCallback = null;
        stopStreamCallback(mFileStreamCallback);
        mFileStreamCallback = null;
        stopStreamCallback(mDeviceRecordCallback);
        mDeviceRecordCallback = null;
    }

    /**
     * 停止单个解码回调持有的翻译会话
     */
    private void stopStreamCallback(CustomAudioStreamCallback streamCallback) {
        if (null != streamCallback) {
            streamCallback.stopTranslation();
        }
    }

    private void initThreadPool() {
        releaseThreadPool();
        mThreadPool = Executors.newSingleThreadExecutor();
    }

    private void releaseThreadPool() {
        if (mThreadPool != null) {
            if (!mThreadPool.isShutdown()) {
                mThreadPool.shutdownNow();
            }
            mThreadPool = null;
        }
    }

    private void postTranslateState(TranslateState state) {
        if (workState == state) return;
        workState = state;
        if (workState == TranslateState.STATE_IDLE) {
            if (null != textTranslation) {
                if (textTranslation.isWorking()) {
                    textTranslation.stop();
                }
                textTranslation = null;
            }
        }
        final Wrapper callback = mCallback;
        if (callback != null) {
            callback.onTranslateState(state);
        }
    }

    /**
     * 自定义编解码回调
     */
    private static class CustomAudioStreamCallback implements AudioCodec.OnAudioStreamCallback {

        private static final String TAG = "CustomAudioStreamCallback";
        /**
         * 设备地址
         */
        @NonNull
        private final String mac;
        /**
         * 解码器
         */
        @NonNull
        private final AudioCodec decoder;
        /**
         * 角色信息
         */
        @NonNull
        private final RoleInfo roleInfo;
        /**
         * 源语言
         */
        private final String srcLanguage;
        /**
         * 目标语言
         */
        private final List<String> destLanguage;
        /**
         * AI云翻译回调
         */
        private final OnTranslateResultCallback callback;
        /**
         * 记录ID是否自增
         */
        private final boolean isIdAutoInc;
        /**
         * 记录ID
         */
        private final int recordId;
        /**
         * 是否使用同声传译AST v2.0引擎
         */
        private final boolean useAstEngine;
        /**
         * 当前翻译模式的音频类型(TranslationMode#getAudioType)
         */
        @AudioType
        private final int audioType;
        /**
         * 是否已打印首包解码数据
         * <p>
         * 仅诊断用: 确认每个角色的解码器是否真的产出PCM(通话翻译上下行各一路)。
         * </p>
         */
        private boolean isLoggedFirstStream;
        /**
         * 机器翻译
         */
        private MachineTranslation aiTranslation;
        /**
         * 第二声道机器翻译
         */
        private MachineTranslation secondAiTranslation;
        /**
         * 失败重试次数(整个解码会话累计, 防止无限重试)
         */
        private volatile int retryCount;
        /**
         * 会话级错误(服务端结束AST会话)的重连次数
         * <p>
         * 不占用[#retryCount]的失败预算: 静音帧导致的会话结束重连后应继续翻译,
         * 只有重新产出翻译结果时清零, 避免连续几次服务端超时就退出整轮翻译。
         * </p>
         */
        private volatile int sessionRetryCount;
        /**
         * 重试调度
         */
        private final Handler retryHandler = new Handler(Looper.getMainLooper());
        /**
         * 重试期间暂存的错误
         * <p>
         * 服务端偶发超时/断连会自动重试; 重试成功不应给用户弹"翻译失败"。
         * 只有重试耗尽或不可重试时才上抛。
         * </p>
         */
        private volatile int mPendingErrorCode;
        private volatile String mPendingErrorMessage;
        /**
         * 是否强制TTS下发设备(文件翻译使用专用会话ID)
         */
        private boolean forceTtsOutput;


        public CustomAudioStreamCallback(@NonNull String mac, @NonNull AudioCodec decoder, @NonNull RoleInfo roleInfo,
                                         String srcLanguage, List<String> destLanguage, int sessionId, boolean isUseA2DP,
                                         boolean isIdAutoInc, int recordId, boolean useAstEngine,
                                         @AudioType int audioType, OnTranslateResultCallback callback) {
            this.mac = mac;
            this.decoder = decoder;
            this.roleInfo = roleInfo;
            this.srcLanguage = srcLanguage;
            this.destLanguage = destLanguage;
            this.isIdAutoInc = isIdAutoInc;
            this.recordId = recordId;
            this.useAstEngine = useAstEngine;
            this.audioType = audioType;
            this.callback = callback;
            initAITranslation(sessionId, isUseA2DP);
        }

        @Override
        public void onStart(int type) {
            JL_Log.i(TAG, "onStart", "role : " + roleInfo + ", src : " + srcLanguage
                    + ", dest : " + destLanguage + ", type : " + type);
            startAITranslate(type);
        }

        @Override
        public void onStop(int type, String result) {
            stopAiTranslation(ErrorCode.ERR_NONE, "");
        }

        @Override
        public void onError(int type, int code, String message) {
            JL_Log.w(TAG, "onError", "role : " + roleInfo + ", type : " + type
                    + ", code : " + CommonUtil.formatInt(code) + ", " + message);
            stopAiTranslation(code, message);
        }

        @Override
        public void onStream(int srcType, int audioType, byte[] data) {
            if (srcType == getAudioType()) {
                handleDecodedData(audioType, data);
            }
        }

        @TranslationMode.Mode
        private int getTranslationMode() {
            return roleInfo.getTranslationMode();
        }

        private int getAudioType() {
            return decoder.getAudioType();
        }

        private void initAITranslation(int sessionId, boolean isUseA2DP) {
            final int mode = getTranslationMode();
            if (mode == TranslationMode.MODE_RECORD || mode == TranslationMode.MODE_CALL_RECORD) {
                //录音功能，不初始化AI翻译服务
                return;
            }
            aiTranslation = new MachineTranslation();
            aiTranslation.setSessionId(sessionId);
            aiTranslation.setUseA2DP(isUseA2DP);
            aiTranslation.setForceTtsOutput(forceTtsOutput);
            aiTranslation.setAudioType(audioType);

            //通话翻译立体声模式，初始化第二声道AI翻译服务
            if (mode == TranslationMode.MODE_CALL_TRANSLATION_WITH_STEREO) {
                secondAiTranslation = new MachineTranslation();
                secondAiTranslation.setSessionId(sessionId);
                secondAiTranslation.setUseA2DP(isUseA2DP);
                secondAiTranslation.setForceTtsOutput(forceTtsOutput);
                secondAiTranslation.setAudioType(audioType);
            }
        }

        /**
         * 是否强制TTS下发设备(文件翻译使用专用会话ID, 不受静音规则影响)
         */
        public void setForceTtsOutput(boolean force) {
            forceTtsOutput = force;
            if (null != aiTranslation) {
                aiTranslation.setForceTtsOutput(force);
            }
            if (null != secondAiTranslation) {
                secondAiTranslation.setForceTtsOutput(force);
            }
        }

        private void startAITranslate(int audioType) {
            final OnTranslateResultCallback translateResultCallback = new OnTranslateResultCallback() {
                @Override
                public void onTranslateRecord(@NonNull TranslationRecord record) {
                    if (null != callback) callback.onTranslateRecord(record);
                }

                @Override
                public void onStart() {
                    if (null != callback) callback.onStart();
                }

                @Override
                public void onTranslateResult(@NonNull TranslationResult result) {
                    // 已产出有效结果, 说明服务端/网络正常: 失败次数与重连次数都从头计,
                    // 避免长时间通话里几次零星失败就累计到"重试耗尽"而退出整轮。
                    retryCount = 0;
                    sessionRetryCount = 0;
                    if (null != callback) callback.onTranslateResult(result);
                }

                @Override
                public void onTranslateError(long id, int code, String message) {
                    if (decoder.isWorking() && retryCount < MAX_RETRY_COUNT
                            && (code == ErrorCode.SUB_ERR_OP_FAILED || code == ErrorCode.SUB_ERR_IO_EXCEPTION)) {
                        // 可重试的临时错误先缓存, 重试成功就不弹"翻译失败"
                        mPendingErrorCode = code;
                        mPendingErrorMessage = message;
                        JL_Log.w(TAG, "onTranslateError", "hold retryable error. code : "
                                + CommonUtil.formatInt(code) + ", " + message);
                        return;
                    }
                    if (null != callback) callback.onTranslateError(id, code, message);
                }

                @Override
                public void onStop(int reason, String message) {
                    // 解码器仍在工作且非用户主动停止 → 视为异常中断, 有限重试(带退避)
                    if (decoder.isWorking() && reason != ErrorCode.ERR_NONE) {
                        // 没有可用通路时重试没有意义: 3次退避只是把同一个失败推迟3秒,
                        // 用户看到的是“进了翻译页什么都不发生, 几秒后才弹错误并退出去”。
                        // 判据只认 hasAvailableNetwork, 不认 VALIDATED(后者要等系统联网自检跑完)
                        if (!NetworkUtil.hasAvailableNetwork(MainApplication.getApplication())) {
                            JL_Log.w(TAG, "onStop", "no available network, skip retry.\n"
                                    + "report error : " + CommonUtil.formatInt(reason) + ", " + message);
                            deliverPendingError();
                            stopAiTranslation(ErrorCode.ERR_NONE, "");
                            if (null != callback) callback.onStop(reason, message);
                            return;
                        }
                        if (reason == AST_SESSION_TIMEOUT_CODE) {
                            // 服务端结束AST会话(固件长时间只推静音帧时最常见):
                            // 只是本次会话没了, 直接重连续翻; 不能占用失败预算, 否则几次静音就退出整轮。
                            scheduleSessionRestart();
                            return;
                        }
                        if (retryCount < MAX_RETRY_COUNT) {
                            retryCount++;
                            final long delayMs = RETRY_BASE_DELAY_MS * retryCount;
                            JL_Log.i(TAG, "onStop", "retry translate. count : " + retryCount
                                    + ", delayMs : " + delayMs);
                            clearPendingError(); // 重试成功则不弹错误
                            retryHandler.postDelayed(() -> {
                                if (decoder.isWorking()) {
                                    startAITranslate(decoder.getAudioType());
                                }
                            }, delayMs);
                            return;
                        }
                        // 重试耗尽 → 清理翻译资源, 并直接向上层返回错误
                        JL_Log.w(TAG, "onStop", "retry exhausted.\n"
                                + "report error : " + CommonUtil.formatInt(reason) + ", " + message);
                        deliverPendingError();
                        stopAiTranslation(ErrorCode.ERR_NONE, "");
                        if (null != callback) callback.onStop(reason, message);
                        return;
                    }
                    clearPendingError();
                    if (null != callback) callback.onStop(reason, message);
                }

                private void clearPendingError() {
                    mPendingErrorCode = 0;
                    mPendingErrorMessage = null;
                }

                private void deliverPendingError() {
                    final int code = mPendingErrorCode;
                    final String message = mPendingErrorMessage;
                    if (code == 0) return;
                    clearPendingError();
                    if (null != callback) callback.onTranslateError(recordId, code, message);
                }

                /**
                 * 调度AST会话级重连
                 * <p>
                 * 退避随连续失败次数增长并封顶, 避免服务端持续结束会话时反复高频建连;
                 * 只要重新产出翻译结果, 计数就在onTranslateResult里清零。
                 * </p>
                 */
                private void scheduleSessionRestart() {
                    sessionRetryCount++;
                    final long delayMs = Math.min(RETRY_BASE_DELAY_MS * sessionRetryCount, SESSION_RETRY_MAX_DELAY_MS);
                    JL_Log.i(TAG, "onStop", "AST session timeout, reconnect. count : " + sessionRetryCount
                            + ", delayMs : " + delayMs);
                    clearPendingError(); // 重连成功则不弹错误
                    retryHandler.postDelayed(() -> {
                        if (decoder.isWorking()) {
                            startAITranslate(decoder.getAudioType());
                        }
                    }, delayMs);
                }
            };
            final boolean useAst = resolveUseAstEngine();
            if (aiTranslation != null && !aiTranslation.isWorking()) {
                final Configuration configuration = new Configuration(srcLanguage, destLanguage);
                if (useAst) {
                    aiTranslation.start(new TranslateAstAudioParam(mac, roleInfo, isIdAutoInc, recordId,
                            configuration, audioType), translateResultCallback);
                } else {
                    aiTranslation.start(new TranslateAudioParam(mac, roleInfo, isIdAutoInc, recordId,
                            configuration, audioType), translateResultCallback);
                }
            }
            if (secondAiTranslation != null && !secondAiTranslation.isWorking()) {
                //第二个角色，就是第二声道的角色，下行数据，就是远端用户
                RoleInfo secondRole = new RoleInfo(roleInfo.getTranslationMode(), roleInfo.getRole() == RoleInfo.ROLE_DEVICE ?
                        RoleInfo.ROLE_PHONE : RoleInfo.ROLE_DEVICE);
                //角色对调，翻译语种也要对调
                String sourceLang = destLanguage.get(0);
                List<String> targetLang = new ArrayList<>();
                targetLang.add(srcLanguage);
                final Configuration configuration = new Configuration(sourceLang, targetLang);
                if (useAst) {
                    secondAiTranslation.start(new TranslateAstAudioParam(mac, secondRole, isIdAutoInc, recordId,
                            configuration, audioType), translateResultCallback);
                } else {
                    secondAiTranslation.start(new TranslateAudioParam(mac, secondRole, isIdAutoInc, recordId,
                            configuration, audioType), translateResultCallback);
                }
            }
        }

        /**
         * 引擎选择:
         * - 面对面翻译(手机按住说话/眼镜端按键录音)是“整句/整段”输入, 走机器翻译音频流(SpeechTranslate),
         *   收尾用StopTranslateRequest语义, flush尾句可靠, 不受实时同传V2的VAD/半双工结束会话竞态影响。
         * - 同声传译/通话翻译等持续实时流优先走同声传译V2(AST)。
         * - 旧版二维码没有apiKey时, 回退机器翻译音频流。
         */
        private boolean resolveUseAstEngine() {
            return useAstEngine
                    && roleInfo.getTranslationMode() != TranslationMode.MODE_FACE_TO_FACE_TRANSLATION
                    && !TextUtils.isEmpty(AiKeys.speech());
        }

        /**
         * 停止本解码器持有的翻译会话
         * <p>
         * 由[#stopStreamTranslation]在释放解码器之前调用。release会补发onStop, 但属于被动结束,
         * AST会话仍可能等到服务端超时, 因此不能依赖[#onStop]兜底关闭AST会话。
         * </p>
         */
        private void stopTranslation() {
            stopAiTranslation(ErrorCode.ERR_NONE, "");
        }

        private void stopAiTranslation(int code, String message) {
            // 主动停止时取消所有待执行的重试任务
            retryHandler.removeCallbacksAndMessages(null);
            if (aiTranslation != null) {
                if (code != ErrorCode.ERR_NONE) { //失败，就回调错误码
                    aiTranslation.callbackTranslationStop(code, message);
                }
                aiTranslation.stop();
                aiTranslation = null;
            }
            if (secondAiTranslation != null) {
                if (code != ErrorCode.ERR_NONE) { //失败，就回调错误码
                    secondAiTranslation.callbackTranslationStop(code, message);
                }
                secondAiTranslation.stop();
                secondAiTranslation = null;
            }
        }

        private void handleDecodedData(int audioType, byte[] data) {
            if (null == data || data.length == 0) return;
            final AudioData audioData = decoder.getLastAudioData();
            int source = audioData == null ? AudioData.SOURCE_PHONE_MIC : audioData.getSource();
            if (!isLoggedFirstStream) {
                isLoggedFirstStream = true;
                JL_Log.i(TAG, "handleDecodedData", "role : " + roleInfo + ", source : "
                        + AudioData.printfAudioSource(source) + ", size : " + data.length);
            }
            if (source == AudioData.SOURCE_E_SCO_MIX) { //如果是混合上下行的立体声，说明是通话翻译立体声模式
                byte[][] dataArray = PcmKit.splitStereoPcmData(data);
                //第一个是左声道，固定是上行数据
                byte[] leftPcm = dataArray[0];
                //第二个是右声道，固定是下行数据
                byte[] rightPcm = dataArray[1];
                if (leftPcm.length > 0) {
                    if (aiTranslation != null && aiTranslation.isAudioStreamActive()) {
                        aiTranslation.writeAudio(AudioData.SOURCE_E_SCO_UP_LINK, leftPcm);
                    }
                }
                if (rightPcm.length > 0) {
                    if (secondAiTranslation != null && secondAiTranslation.isAudioStreamActive()) {
                        secondAiTranslation.writeAudio(AudioData.SOURCE_E_SCO_DOWN_LINK, rightPcm);
                    }
                }
                return;
            }
            if (aiTranslation != null && aiTranslation.isAudioStreamActive()) {
                aiTranslation.writeAudio(source, data);
            }
        }
    }

    private static class Wrapper implements TranslationStateCallback {
        private final boolean isUseA2DP;
        @NonNull
        private final TranslationMode mode;
        private final TranslationStateCallback globalCallback;
        private final AITranslationCallback callback;
        /**
         * 记录ID
         */
        private int recordId;
        /**
         * 是否仍是当前会话的回调
         * <p>
         * 退出/切换翻译模式后, 上一轮遗留的AST会话可能在下一轮开始后才超时回调(约9s);
         * 过期回调必须丢弃, 否则会把新一轮翻译误判为失败并退出模式。
         * </p>
         */
        private volatile boolean isValid = true;

        public Wrapper(boolean isUseA2DP, @NonNull TranslationMode mode, TranslationStateCallback globalCallback,
                       AITranslationCallback callback) {
            this.isUseA2DP = isUseA2DP;
            this.mode = mode;
            this.globalCallback = globalCallback;
            this.callback = callback;
            recordId = new Random().nextInt(256);
        }

        @NonNull
        public TranslationMode getMode() {
            return mode;
        }

        public int getRecordId() {
            final int id = recordId;
            JL_Log.d(AITranslationImpl.class.getSimpleName(), "getRecordId", "" + id);
            autoInc();
            return id;
        }

        /**
         * 标记本轮回调作废
         */
        public void invalidate() {
            isValid = false;
        }

        @Override
        public void onStart() {

        }

        @Override
        public void onTranslateResult(@NonNull TranslationResult result) {
            if (!isValid) return;
            if (!isUseA2DP && result.getTranslationTTSData() != null && null != callback) {
                callback.onTranslateResult(result);
            }
            if (null != globalCallback) {
                globalCallback.onTranslateResult(result);
            }
        }

        @Override
        public void onTranslateError(long id, int code, String message) {
            if (!isValid) return;
            autoInc();
            if (null != callback) {
                callback.onTranslateError(id, code, message);
            }
            if (null != globalCallback) {
                globalCallback.onTranslateError(id, code, message);
            }
        }

        @Override
        public void onStop(int reason, String message) {
            if (!isValid) return;
            autoInc();
            if (reason != ErrorCode.ERR_NONE) {
                // 异常结束必须上抛给SDK, 由SDK退出翻译模式并回调错误;
                // 只报onTranslateError会让界面停在“翻译中”, 模式无法退出
                JL_Log.i(AITranslationImpl.class.getSimpleName(), "onStop", "(postStopEvent) --> "
                        + CommonUtil.formatInt(reason) + ", " + message);
                postStopEvent(reason, message);
            }
        }

        @Override
        public void onTranslateState(TranslateState state) {
            if (null != globalCallback) {
                globalCallback.onTranslateState(state);
            }
        }

        @Override
        public void onTranslateRecord(@NonNull TranslationRecord record) {
            if (!isValid) return;
            autoInc();
            if (null != globalCallback) {
                globalCallback.onTranslateRecord(record);
            }
        }

        public void postStartEvent() {
            if (null != callback) {
                callback.onStart();
            }
            if (null != globalCallback) {
                globalCallback.onStart();
            }
        }

        public void postStopEvent(int reason, String message) {
            if (!isValid) return;
            if (null != callback) {
                callback.onStop(reason, message);
            }
            if (null != globalCallback) {
                globalCallback.onStop(reason, message);
            }
        }

        private void autoInc() {
            int id = recordId;
            id++;
            id = id % 65536;
            recordId = id;
            JL_Log.d(AITranslationImpl.class.getSimpleName(), "autoInc", "" + recordId);
        }
    }
}
