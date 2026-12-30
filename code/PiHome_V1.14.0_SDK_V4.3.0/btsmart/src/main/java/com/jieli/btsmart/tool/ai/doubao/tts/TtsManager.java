package com.jieli.btsmart.tool.ai.doubao.tts;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.core.util.Consumer;

import com.jieli.bluetooth.annotation.AudioType;
import com.jieli.bluetooth.bean.translation.AudioData;
import com.jieli.bluetooth.bean.translation.TranslationMode;
import com.jieli.bluetooth.bean.translation.TranslationResult;
import com.jieli.bluetooth.constant.Constants;
import com.jieli.bluetooth.constant.ErrorCode;
import com.jieli.bluetooth.utils.CommonUtil;
import com.jieli.bluetooth.utils.JL_Log;
import com.jieli.btsmart.MainApplication;
import com.jieli.btsmart.constant.SConstant;
import com.jieli.btsmart.data.model.basic.StateResult;
import com.jieli.btsmart.data.model.translation.RoleInfo;
import com.jieli.btsmart.tool.ai.doubao.translate.model.language.Language;
import com.jieli.btsmart.tool.ai.doubao.tts.model.ITtsRequest;
import com.jieli.btsmart.tool.ai.doubao.tts.model.TtsTask;
import com.jieli.btsmart.tool.translate.player.AudioPlayer;
import com.jieli.btsmart.util.AppUtil;
import com.jieli.btsmart.util.TranslateUtil;
import com.jieli.btsmart.util.WavUtil;
import com.jieli.component.utils.FileUtil;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * TtsManager
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc TTS管理器
 * @since 2025/6/30
 */
public class TtsManager {

    /**
     * 空闲状态
     */
    public static final int STATE_IDLE = 0;
    /**
     * 工作状态
     */
    public static final int STATE_WORKING = 1;

    /**
     * 单个TTS任务最长等待时间(ms)
     * <p>
     * 回调丢失时 handleTtsTask 会永久阻塞在 lockThread()，导致整个翻译记录管线卡死。
     * </p>
     */
    private static final long TTS_TASK_TIMEOUT_MS = 20000L;
    /**
     * TTS下发分包阈值: JLA_V2(与AudioData默认值保持一致)
     */
    private static final int TTS_BLOCK_MTU_JLA_V2 = 210;
    /**
     * TTS下发分包阈值: OPUS(与AudioData默认值保持一致)
     */
    private static final int TTS_BLOCK_MTU_OPUS = 200;

    private static final String tag = TtsManager.class.getSimpleName();
    /**
     * 处理线程
     */
    private HandleThread mHandleThread;
    /**
     * 单例对象
     */
    private static volatile TtsManager instance;
    /**
     * 工作状态回调
     */
    private Consumer<Integer> stateCallback;
    /**
     * 工作状态
     */
    private int workState;

    public static TtsManager getInstance() {
        if (null == instance) {
            synchronized (TtsManager.class) {
                if (null == instance) {
                    instance = new TtsManager();
                }
            }
        }
        return instance;
    }

    public boolean isCreateTts() {
        return null != mHandleThread && mHandleThread.isCreateTts();
    }

    public boolean isIdleState() {
        if (null == mHandleThread) return true;
        return mHandleThread.isIdleState();
    }

    public void setStateCallback(Consumer<Integer> stateCallback) {
        this.stateCallback = stateCallback;
    }

    /**
     * 活跃会话映射: key(链路+模式+角色) -> sessionId
     * <p>
     * 同一角色开始新一轮时替换旧会话; 旧会话的TTS任务继续合成并入库, 但不再播报/下发设备。
     * </p>
     */
    private final Map<String, Long> activeSessionMap = new ConcurrentHashMap<>();
    /**
     * 允许播报/下发设备的会话ID集合
     */
    private final Set<Long> activeSessionIds = ConcurrentHashMap.newKeySet();

    /**
     * 激活翻译会话
     *
     * @param key       String 会话标识(链路+模式+角色)
     * @param sessionId long 会话ID
     */
    public void activateSession(@NonNull String key, long sessionId) {
        final Long oldSessionId = activeSessionMap.put(key, sessionId);
        activeSessionIds.add(sessionId);
        if (null != oldSessionId && oldSessionId != sessionId) {
            activeSessionIds.remove(oldSessionId);
            muteInactiveSession();
        }
    }

    /**
     * 停用翻译会话: 该会话后续完成的TTS只记录, 不播报/不下发
     */
    public void deactivateSession(long sessionId) {
        activeSessionIds.remove(sessionId);
        activeSessionMap.values().removeIf(id -> null != id && id == sessionId);
        muteInactiveSession();
    }

    /**
     * 文件翻译专用会话ID
     * <p>
     * 文件翻译没有"下一轮"的概念, 其TTS必须完整下发/播报, 不参与会话失效静音。
     * </p>
     */
    public static final long SESSION_ID_FILE_TRANSLATION = -1L;

    /**
     * 指定会话是否仍允许播报/下发
     * <p>
     * 产品决策: TTS音频一律下发/播报, 不再按会话做静音限制。
     * TtsManager是串行队列, 上一轮未播完的TTS会先播完, 再播下一轮的, 不会混音;
     * 记录完整性优先于"关麦立即静音"。
     * </p>
     */
    public boolean isSessionActive(long sessionId) {
        return true;
    }

    private void muteInactiveSession() {
        // 已改为所有TTS都下发/播报, 会话切换时不再静音当前任务/停止本地播放
    }

    public boolean addTask(@NonNull String mac, @NonNull RoleInfo roleInfo, boolean isUseA2DP, long sessionId,
                           @NonNull TranslationResult result, @AudioType int audioType,
                           OnTtsResultCallback callback) {
        if (mHandleThread == null || !mHandleThread.isWorking()) {
            JL_Log.d(tag, "addTask", "create handle thread");
            mHandleThread = new HandleThread(this::postWorkState);
            mHandleThread.start();
            SystemClock.sleep(30);
        }
        boolean ret = mHandleThread.addTtsTask(new TtsTask(mac, roleInfo, isUseA2DP, sessionId, result,
                audioType, callback));
        if (ret) {
            postWorkState(STATE_WORKING);
        }
        return ret;
    }

    /**
     * 清空待播任务并停止当前TTS
     * <p>
     * 切换翻译模式/退出翻译时调用, 避免上一模式的语音继续播到新界面。
     * </p>
     */
    public void clearPendingTasks() {
        final HandleThread handleThread = mHandleThread;
        if (null != handleThread && handleThread.isWorking()) {
            handleThread.clearPendingTasks();
            postWorkState(STATE_IDLE);
        }
    }

    public void stop() {
        JL_Log.d(tag, "stop", "stop tts thread");
        if (mHandleThread != null) {
            if (mHandleThread.isWorking()) {
                mHandleThread.stopThread();
            }
            postWorkState(STATE_IDLE);
            mHandleThread = null;
        }
    }

    private void postWorkState(int state) {
        if (workState != state) {
            workState = state;
            if (null != stateCallback) {
                stateCallback.accept(workState);
            }
        }
    }

    private static class HandleThread extends Thread {

        /**
         * 工作状态回调
         */
        private final Consumer<Integer> stateCallback;
        /**
         * 上下文
         */
        private final Context mContext = MainApplication.getApplication();
        /**
         * TTS生成器
         */
        private final TtsGenerator mTtsGenerator = new TtsGenerator();
        /**
         * 任务队列
         */
        private final LinkedBlockingQueue<TtsTask> mTaskQueue = new LinkedBlockingQueue<>();
        /**
         * UI处理
         */
        private final Handler uiHandler = new Handler(Looper.getMainLooper());

        /**
         * 是否工作中
         */
        private volatile boolean isWorking;
        /**
         * 是否为空队列
         */
        private volatile boolean isQueueEmpty = true;
        /**
         * 是否阻塞线程
         */
        private volatile boolean isBlocked;
        /**
         * 执行任务结果
         */
        private volatile int result = -1;
        /**
         * 是否正在合成TTS
         */
        private volatile boolean isCreateTts;
        /**
         * 当前任务是否已超时(超时后忽略迟到的合成回调)
         */
        private volatile boolean timedOut;
        /**
         * 任务令牌
         * <p>
         * 每次开始新任务自增。超时/停止后, 上一任务的迟到回调通过令牌比对直接丢弃,
         * 避免解锁新任务的等待、串用新任务的记录。
         * </p>
         */
        private final AtomicInteger mTaskToken = new AtomicInteger();
        /**
         * 当前流式编码会话
         */
        private volatile TtsStreamEncodeSession activeEncodeSession;
        /**
         * 当前处理的TTS任务
         */
        private volatile TtsTask mCurrentTask;
        private int state;

        public HandleThread(Consumer<Integer> callback) {
            super("tts_handle_thread");
            this.stateCallback = callback;
        }

        @Override
        public synchronized void start() {
            isWorking = true;
            super.start();
        }

        @Override
        public void run() {
            synchronized (mTaskQueue) {
                while (isWorking) {
                    isQueueEmpty = mTaskQueue.isEmpty();
                    if (isQueueEmpty) {
                        //挂起处理线程
                        JL_Log.d(tag, "run", "queue empty. waiting");
                        postWorkState(STATE_IDLE);
                        lockThread();
                    } else {
                        TtsTask task = mTaskQueue.poll();
                        if (null == task) continue;
                        postWorkState(STATE_WORKING);
                        handleTtsTask(task);
                    }
                }
            }
            mTaskQueue.clear();
            isQueueEmpty = true;
            isWorking = false;
            isBlocked = false;
            if (null != activeEncodeSession) {
                activeEncodeSession.abort();
                activeEncodeSession = null;
            }
            uiHandler.removeCallbacksAndMessages(null);
        }

        public boolean isWorking() {
            return isWorking;
        }

        public boolean isCreateTts() {
            return isCreateTts;
        }

        public boolean isIdleState() {
            return isQueueEmpty && !isCreateTts;
        }

        public void stopThread() {
            mTaskQueue.clear();
            isWorking = false;
            timedOut = true;
            mTaskToken.incrementAndGet(); //丢弃所有在途回调
            // 同步复位状态, 避免下一次addTask时生成器还停留在WORKING
            mTtsGenerator.forceStop();
            if (null != activeEncodeSession) {
                activeEncodeSession.abort();
                activeEncodeSession = null;
            }
            unlockThread();
        }

        public boolean addTtsTask(@NonNull TtsTask task) {
            if (!isWorking()) return false;
            try {
                mTaskQueue.put(task);
                JL_Log.d(tag, "addTtsTask", "isQueueEmpty : " + isQueueEmpty + ", isBlocked : " + isBlocked);
                if (isQueueEmpty && isBlocked) {
                    isQueueEmpty = false;
                    unlockThread();
                }
                return true;
            } catch (InterruptedException e) {
                e.printStackTrace();
            }
            return false;
        }

        private boolean lockThread() {
            synchronized (mTaskQueue) {
                if (isBlocked) return true;
                boolean ret = false;
                try {
                    isBlocked = true;
                    JL_Log.d(tag, "lockThread", "ready to lock.");
                    mTaskQueue.wait();
                    ret = true;
                } catch (InterruptedException e) {

                }
                isBlocked = false;
                JL_Log.d(tag, "lockThread", "release lock.");
                return ret;
            }
        }

        /**
         * 带超时的等待任务完成
         *
         * @param deadline long 截止时间(SystemClock.uptimeMillis)
         * @return boolean 是否收到完成回调
         */
        private boolean lockThreadUntil(long deadline) {
            synchronized (mTaskQueue) {
                if (isBlocked) return true;
                isBlocked = true;
                boolean ret = false;
                while (result == -1 && isWorking) {
                    final long remain = deadline - SystemClock.uptimeMillis();
                    if (remain <= 0) break;
                    try {
                        mTaskQueue.wait(remain);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
                isBlocked = false;
                ret = result != -1;
                return ret;
            }
        }

        private boolean unlockThread() {
            synchronized (mTaskQueue) {
                if (!isBlocked) return true;
                try {
                    JL_Log.d(tag, "unlockThread", "notify to release lock.");
                    mTaskQueue.notify();
                    return true;
                } catch (Exception e) {

                }
                return false;
            }
        }

        private void postWorkState(int state) {
            if (this.state != state) {
                this.state = state;
                if (null != stateCallback) {
                    stateCallback.accept(state);
                }
            }
        }

        private void callbackTtsError(TtsTask task, int code, String message) {
            if (null == task) return;
            JL_Log.w(tag, "callbackTtsError", CommonUtil.formatString("code : %s, %s", CommonUtil.formatInt(code), message));
            final OnTtsResultCallback callback = task.getCallback();
            if (null != callback) {
                uiHandler.post(() -> callback.onError(task.getTranslationResult(), code, message));
            }
            result = code;
            unlockThread();
        }

        private void callbackTtsSuccess(TtsTask task, List<String> filePaths) {
            if (null == task) return;
            JL_Log.d(tag, "callbackTtsSuccess", "src text : " + task.getTranslationResult().getNlpText()
                    + ", \n dest text : " + task.getTranslationResult().getTranslationText() + ", files : " + (null == filePaths ? 0 : filePaths.size()));
            final OnTtsResultCallback callback = task.getCallback();
            if (null != callback) {
                final String[] paths = filePaths != null ? filePaths.toArray(new String[0]) : null;
                uiHandler.post(() -> callback.onStop(task.getTranslationResult(), paths));
            }
            if (filePaths != null && !filePaths.isEmpty()) {
                this.result = 0;
                unlockThread();
            }
        }

        /**
         * 标记当前TTS任务已收尾(即使没有生成任何WAV)
         * <p>
         * 原文TTS失败且译文也没有WAV时, 不能只依赖[#callbackTtsSuccess]里的
         * filePaths非空判断, 否则任务会一直等到超时。
         * </p>
         */
        private void callbackTtsComplete() {
            this.result = 0;
            unlockThread();
        }

        private void synthesizedDestText(TtsTask task, List<String> filePaths, int taskToken) {
            if (null == task || !isActiveTask(taskToken)) return;
            ITtsRequest request = task.buildTtsRequest(task.getTranslationResult().getDestLanguage(),
                    task.getTranslationResult().getTranslationText());
            if (request == null) {
                callbackTtsError(task, ErrorCode.SUB_ERR_PARAMETER, "No TTS Task.");
                return;
            }
            final boolean isLocalPlay = task.isLocalPlay();
            final AtomicBoolean destFinalized = new AtomicBoolean(false);
            final TtsStreamEncodeSession[] encodeSessionRef = new TtsStreamEncodeSession[1];
            final Runnable finalizeDest = () -> {
                if (!isActiveTask(taskToken)) return;
                if (!destFinalized.compareAndSet(false, true)) return;
                activeEncodeSession = null;
                // 流式音频包已逐包上抛, 置空避免SDK再收到整块大包
                task.getTranslationResult().setTranslationTTSData(null);
                uiHandler.post(() -> {
                    if (!isActiveTask(taskToken)) return;
                    //先上抛文本记录(界面显示原文/译文), 再释放播报队列; 原文音频改为打开记录时懒合成
                    callbackTtsSuccess(task, null);
                    callbackTtsComplete();
                    postTtsFiles(task, filePaths);
                });
            };

            if (!isLocalPlay) {
                // 下发设备: 边合成边编码, 按设备分包阈值逐包上抛
                final TtsStreamEncodeSession session = new TtsStreamEncodeSession(task, resolveEncodeBatchSize(task));
                encodeSessionRef[0] = session;
                activeEncodeSession = session;
                session.setListener(new TtsStreamEncodeSession.OnEncodeSessionListener() {
                    @Override
                    public void onFinished() {
                        finalizeDest.run();
                    }

                    @Override
                    public void onFailed(int code, String message) {
                        JL_Log.w(tag, "synthesizedDestText", "encode failed. code : " + code + ", " + message);
                        // 编码失败仍保留译文/记录, 不让整句文本因编码问题丢失
                        finalizeDest.run();
                    }
                });
                session.start();
            }

            //通话翻译提示语缓存: 同一语向已合成过就直接复用WAV, 跳过TTS网络请求
            final File tipsCacheFile = getTipsCacheFile(task);
            if (null != tipsCacheFile && tipsCacheFile.exists() && tipsCacheFile.length() > 0) {
                final byte[] tipsPcm = WavUtil.wavToPcm(tipsCacheFile.getAbsolutePath());
                if (null != tipsPcm && tipsPcm.length > 0) {
                    JL_Log.i(tag, "synthesizedDestText", "use cached tips audio. path : " + tipsCacheFile);
                    filePaths.add(tipsCacheFile.getAbsolutePath());
                    if (!isLocalPlay) {
                        final TtsStreamEncodeSession session = encodeSessionRef[0];
                        if (null == session) {
                            finalizeDest.run();
                            return;
                        }
                        if (!TtsManager.getInstance().isSessionActive(task.getSessionId())) {
                            session.abort();
                            finalizeDest.run();
                            return;
                        }
                        session.write(tipsPcm);
                        session.finish();
                        return;
                    }
                    //本地播报: 直接播放缓存WAV, 不再合成
                    callbackTtsSuccess(task, null);
                    callbackTtsComplete();
                    if (TtsManager.getInstance().isSessionActive(task.getSessionId())
                            && task.getRoleInfo().getTranslationMode() != TranslationMode.MODE_AUDIO_TRANSLATION) {
                        final boolean isUseSpeak = task.getRoleInfo().isUseSpeaker();
                        if (!AudioPlayer.getInstance().play(new AudioPlayer.PlayTask(
                                tipsCacheFile.getAbsolutePath(), isUseSpeak))) {
                            JL_Log.w(tag, "synthesizedDestText", "Failed to play cached tips wav.");
                        }
                    }
                    postTtsFiles(task, filePaths);
                    return;
                }
            }

            mTtsGenerator.start(request, stateResult -> {
                if (!isActiveTask(taskToken)) return;
                if (stateResult.getState() == StateResult.STATE_WORKING) {
                    // 非当前会话只记录不下发: 立即中止下发会话, 继续合成用于入库
                    if (!TtsManager.getInstance().isSessionActive(task.getSessionId())) {
                        final TtsStreamEncodeSession session = encodeSessionRef[0];
                        if (null != session) {
                            session.abort();
                            encodeSessionRef[0] = null;
                            activeEncodeSession = null;
                        }
                        return;
                    }
                    // 流式PCM分片: 立即写入编码器, 避免整段PCM结束时才编码只编出首帧
                    final byte[] pcm = stateResult.getData();
                    final TtsStreamEncodeSession session = encodeSessionRef[0];
                    if (null != session && null != pcm && pcm.length > 0) {
                        session.write(pcm);
                    }
                    return;
                }
                if (stateResult.getState() != StateResult.STATE_FINISH) return;
                if (!stateResult.isSuccess()) { //TTS合成失败
                    JL_Log.w(tag, "synthesizedDestText", "Failed to generate tts. code : "
                            + CommonUtil.formatInt(stateResult.getCode()) + ", " + stateResult.getMessage());
                    final TtsStreamEncodeSession session = encodeSessionRef[0];
                    if (null != session) {
                        session.abort();
                        activeEncodeSession = null;
                    }
                    uiHandler.post(() -> {
                        if (!isActiveTask(taskToken)) return;
                        //译文合成失败也要先上抛文本记录, 再释放播报队列; 原文TTS异步兜底存档
                        callbackTtsSuccess(task, null);
                        callbackTtsComplete();
                        postTtsFiles(task, filePaths);
                    });
                    return;
                }
                final byte[] data = stateResult.getData();
                if (null == data || data.length == 0) {
                    final TtsStreamEncodeSession session = encodeSessionRef[0];
                    if (null != session) {
                        session.abort();
                        activeEncodeSession = null;
                    }
                    callbackTtsError(task, ErrorCode.SUB_ERR_NOT_FOUND_DATA,
                            ErrorCode.code2Msg(ErrorCode.SUB_ERR_NOT_FOUND_DATA));
                    return;
                }
                long id = task.getTranslationResult().getId();
                String filename = AppUtil.formatString("tts_dest_%d_%s", id, TranslateUtil.getDateString());
                String wavFilePath = FileUtil.createFilePath(mContext, SConstant.DIR_TRANSLATION, task.getMac())
                        + File.separator + filename + TranslateUtil.WAV_SUFFIX;
                if (!WavUtil.pcmToWav(data, wavFilePath)) { //保存WAV文件
                    final TtsStreamEncodeSession session = encodeSessionRef[0];
                    if (null != session) {
                        session.abort();
                        activeEncodeSession = null;
                    }
                    callbackTtsError(task, ErrorCode.SUB_ERR_IO_EXCEPTION, "Failed to save wav file.");
                    return;
                }
                filePaths.add(wavFilePath);
                //第一次合成后缓存提示语, 下次同语向直接复用
                if (null != tipsCacheFile && !tipsCacheFile.exists()) {
                    saveTipsCache(tipsCacheFile, wavFilePath);
                }
                final TtsStreamEncodeSession session = encodeSessionRef[0];
                if (null != session) {
                    if (!TtsManager.getInstance().isSessionActive(task.getSessionId())) {
                        // 旧会话: 停止下发, 但仍继续合成原文/入库
                        session.abort();
                        finalizeDest.run();
                        return;
                    }
                    // 下发设备: 刷新剩余PCM并等待编码队列排空
                    session.finish();
                    return;
                }
                // 本地播报(A2DP/扬声器): 整段WAV播放
                final boolean isSessionActive = TtsManager.getInstance().isSessionActive(task.getSessionId());
                boolean isUseSpeak = task.getRoleInfo().isUseSpeaker();
                JL_Log.d(tag, "synthesizedDestText", "isUseA2DP = " + task.isUseA2DP() + ", isUseSpeak : " + isUseSpeak
                        + ", sessionActive : " + isSessionActive);
                task.getTranslationResult().setTranslationTTSData(null);
                //先上抛文本记录(界面显示原文/译文), 再释放播报队列; 原文TTS异步存档
                callbackTtsSuccess(task, null);
                callbackTtsComplete();
                //音视频翻译模式不进行播报; 非当前会话只记录不播报
                if (isSessionActive && task.getRoleInfo().getTranslationMode() != TranslationMode.MODE_AUDIO_TRANSLATION) {
                    JL_Log.d(tag, "synthesizedDestText", "try to play wav. wavFilePath : " + wavFilePath);
                    //临时WAV交给播放器在播完后删除: 合成完成到真正播放之间可能隔着多句,
                    //由合成侧按固定延时删除会在播放前/播放中删掉文件, 表现为TTS播报丢失
                    if (!AudioPlayer.getInstance().play(new AudioPlayer.PlayTask(wavFilePath, isUseSpeak, true))) {
                        JL_Log.w(tag, "synthesizedDestText", "Failed to play wav. path : " + wavFilePath);
                    }
                }
                postTtsFiles(task, filePaths);
            });
        }

        /**
         * 解析流式下发分包阈值
         * <p>
         * 使用AudioData默认blockMtu(OPUS=200/JLA_V2=210), SDK内部仍会按设备MTU再拆包。
         * </p>
         */
        private int resolveEncodeBatchSize(TtsTask task) {
            final AudioData audioData = task.getTranslationResult().getTranslationTTSData();
            if (null != audioData && audioData.getBlockMtu() > 0) return audioData.getBlockMtu();
            //文本翻译(提示语/键盘输入)没有输入音频可继承分包阈值, 按下发编码类型取默认值:
            //JLA_V2必须按210字节分包, 用200会把编码帧切断, 设备解不出音频(提示语只有数据没有声音)
            return task.getAudioType() == Constants.AUDIO_TYPE_JLA_V2
                    ? TTS_BLOCK_MTU_JLA_V2 : TTS_BLOCK_MTU_OPUS;
        }

        /**
         * 获取通话翻译提示语缓存文件
         * <p>
         * 只有"原文等于当前源语言的通话翻译提示语"的TTS任务才命中,
         * 文件名按 源语言_目标语言_call_translation_tips.wav 保存。
         * </p>
         */
        private File getTipsCacheFile(@NonNull TtsTask task) {
            if (!task.isCallTranslationTips()) return null;
            final TranslationResult result = task.getTranslationResult();
            final String srcLang = result.getSrcLanguage();
            final String destLang = result.getDestLanguage();
            if (TextUtils.isEmpty(srcLang) || TextUtils.isEmpty(destLang)) return null;
            final String dir = FileUtil.createFilePath(mContext, SConstant.DIR_TRANSLATION, "tips");
            if (TextUtils.isEmpty(dir)) return null;
            return new File(dir, srcLang + "_" + destLang + "_call_translation_tips.wav");
        }

        /**
         * 缓存提示语WAV, 下次同语向直接复用
         */
        private void saveTipsCache(@NonNull File cacheFile, @NonNull String wavFilePath) {
            try {
                final byte[] data = FileUtil.getBytes(wavFilePath);
                if (null == data || data.length == 0) return;
                if (FileUtil.bytesToFile(data, cacheFile.getAbsolutePath())) {
                    JL_Log.i(tag, "saveTipsCache", "success. path : " + cacheFile);
                } else {
                    JL_Log.w(tag, "saveTipsCache", "failed. path : " + cacheFile);
                }
            } catch (Exception e) {
                JL_Log.w(tag, "saveTipsCache", "exception : " + e.getMessage());
            }
        }

        /**
         * 回传TTS文件路径给记录管线(不触碰播报队列状态)
         */
        private void postTtsFiles(TtsTask task, List<String> filePaths) {
            if (null == task) return;
            final OnTtsResultCallback callback = task.getCallback();
            if (null == callback) return;
            final String[] paths;
            synchronized (filePaths) {
                //收尾回调固定传非null数组(没有生成WAV时为空数组):
                //onStop第一次(null)只表示合成结束, 第二次才是任务收尾, 调用方据此区分
                paths = filePaths.toArray(new String[0]);
            }
            uiHandler.post(() -> callback.onStop(task.getTranslationResult(), paths));
        }

        /**
         * 清空待播任务并停止当前TTS
         * <p>
         * 切换翻译模式/退出时调用, 避免上一模式的TTS继续播到新界面。
         * </p>
         */
        public void clearPendingTasks() {
            mTaskQueue.clear();
            mTaskToken.incrementAndGet();
            timedOut = true;
            if (null != activeEncodeSession) {
                activeEncodeSession.abort();
                activeEncodeSession = null;
            }
            mTtsGenerator.forceStop();
            isCreateTts = false;
            result = 0;
            unlockThread();
        }

        /**
         * 处理TTS任务
         *
         * <p>
         * 1. 优先合成翻译文本，用于语音下发
         * 2. 再合成原文
         * </p>
         *
         * @param task TtsTask TTS任务
         */
        private synchronized void handleTtsTask(TtsTask task) {
            if (null == task) return;
            mCurrentTask = task;
            try {
                // 先让上一任务的在途回调失效, 再重置本任务状态, 避免时序窗口内被旧回调提前解锁
                final int taskToken = mTaskToken.incrementAndGet();
                result = -1; //重置结果
                timedOut = false;
                isCreateTts = true;
                List<String> filePaths = new ArrayList<>();
                synthesizedDestText(task, filePaths, taskToken);
                if (result == -1) {
                    JL_Log.d(tag, "handleTtsTask", "waiting for result callback");
                    if (!lockThreadUntil(SystemClock.uptimeMillis() + TTS_TASK_TIMEOUT_MS)) {
                        if (!isWorking) { //线程被停止, 不再上报超时错误
                            isCreateTts = false;
                            return;
                        }
                        // 回调丢失/服务端无响应: 主动取消本次合成, 避免队列永久挂起
                        JL_Log.w(tag, "handleTtsTask", "tts task timeout.");
                        timedOut = true;
                        // 同步复位: 否则下一条任务start()会被isWorking()拦截并直接失败
                        mTtsGenerator.forceStop();
                        if (null != activeEncodeSession) {
                            activeEncodeSession.abort();
                            activeEncodeSession = null;
                        }
                        callbackTtsError(task, ErrorCode.SUB_ERR_OPERATION_TIMEOUT,
                                "TTS task timeout.");
                    }
                }
                isCreateTts = false;
            } finally {
                mCurrentTask = null;
            }
        }

        /**
         * 会话已失效时静音当前任务的输出
         * <p>
         * 任务仍继续合成并入库, 只是不再下发设备/本地播报。
         * </p>
         */
        void muteIfInactive() {
            final TtsTask task = mCurrentTask;
            if (null == task) return;
            if (TtsManager.getInstance().isSessionActive(task.getSessionId())) return;
            final TtsStreamEncodeSession session = activeEncodeSession;
            if (null != session) {
                session.abort();
                activeEncodeSession = null;
            }
            if (task.isLocalPlay()) {
                AudioPlayer.getInstance().stop();
            }
            JL_Log.d(tag, "muteIfInactive", "session is not active, mute output. sessionId : " + task.getSessionId());
        }

        /**
         * 回调是否仍属于当前任务
         * <p>
         * 令牌不匹配(上一任务的迟到回调)或当前任务已超时, 都不能再驱动本任务的收尾/解锁。
         * </p>
         */
        private boolean isActiveTask(int taskToken) {
            return !timedOut && taskToken == mTaskToken.get();
        }
    }
}
