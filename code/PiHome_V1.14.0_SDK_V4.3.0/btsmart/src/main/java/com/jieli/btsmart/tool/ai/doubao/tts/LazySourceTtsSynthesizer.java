package com.jieli.btsmart.tool.ai.doubao.tts;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.jieli.bluetooth.utils.JL_Log;
import com.jieli.btsmart.MainApplication;
import com.jieli.btsmart.constant.SConstant;
import com.jieli.btsmart.data.model.basic.StateResult;
import com.jieli.btsmart.data.model.translation.TranslationRecord;
import com.jieli.btsmart.data.model.translation.ai_auth.AIAuthMessage;
import com.jieli.btsmart.data.model.translation.ai_auth.DoubaoTTSMessage;
import com.jieli.btsmart.tool.ai.doubao.basic.AiKeys;
import com.jieli.btsmart.tool.ai.doubao.tts.model.App;
import com.jieli.btsmart.tool.ai.doubao.tts.model.Audio;
import com.jieli.btsmart.tool.ai.doubao.tts.model.ITtsRequest;
import com.jieli.btsmart.tool.ai.doubao.tts.model.Request;
import com.jieli.btsmart.tool.ai.doubao.tts.model.RequestParams;
import com.jieli.btsmart.tool.ai.doubao.tts.model.TtsRequest;
import com.jieli.btsmart.tool.ai.doubao.tts.model.TtsTask;
import com.jieli.btsmart.tool.ai.doubao.tts.model.TtsV3Request;
import com.jieli.btsmart.tool.ai.doubao.tts.model.User;
import com.jieli.btsmart.tool.configure.ConfigureKit;
import com.jieli.btsmart.tool.room.repository.TranslationRepository;
import com.jieli.btsmart.util.AppUtil;
import com.jieli.btsmart.util.TranslateUtil;
import com.jieli.btsmart.util.WavUtil;
import com.jieli.component.utils.FileUtil;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * LazySourceTtsSynthesizer
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 原文TTS懒合成
 * <p>
 * 翻译过程中不再为每条记录额外合成原文音频, 只在打开翻译记录/播放原文时
 * 才按记录懒合成原文WAV, 避免原文合成占用翻译时的网络和播报链路。
 * </p>
 * @since 2026/11/5
 */
public class LazySourceTtsSynthesizer {

    private static final String tag = LazySourceTtsSynthesizer.class.getSimpleName();
    /**
     * 单条原文TTS合成超时(ms)
     */
    private static final long TIMEOUT_MS = 10000L;

    private static volatile LazySourceTtsSynthesizer instance;

    private final Context mContext = MainApplication.getApplication();
    private final TtsGenerator mTtsGenerator = new TtsGenerator();
    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor();
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    /**
     * 正在合成的记录
     */
    private final Set<Integer> mPendingRecords = ConcurrentHashMap.newKeySet();
    /**
     * 同一记录等待结果的回调(打开记录页 + 点击播放可能同时注册)
     */
    private final Map<Integer, List<OnSynthesizeCallback>> mPendingCallbacks = new ConcurrentHashMap<>();
    /**
     * 合成失败的记录, 避免界面刷新时反复重试
     */
    private final Set<Integer> mFailedRecords = ConcurrentHashMap.newKeySet();

    public interface OnSynthesizeCallback {
        void onResult(boolean success, @Nullable String filePath);
    }

    private LazySourceTtsSynthesizer() {
    }

    public static LazySourceTtsSynthesizer getInstance() {
        if (null == instance) {
            synchronized (LazySourceTtsSynthesizer.class) {
                if (null == instance) {
                    instance = new LazySourceTtsSynthesizer();
                }
            }
        }
        return instance;
    }

    /**
     * 清空失败记录, 重新打开记录页时允许重试
     */
    public void resetFailedRecords() {
        mFailedRecords.clear();
    }

    /**
     * 懒合成原文WAV; 已有文件、正在合成或已失败时直接回调结果
     *
     * @param record   TranslationRecord 翻译记录
     * @param callback OnSynthesizeCallback 结果回调(主线程)
     */
    public void synthesize(@NonNull TranslationRecord record, @Nullable OnSynthesizeCallback callback) {
        if (!TextUtils.isEmpty(record.getSrcFilePath()) && FileUtil.checkFileExist(record.getSrcFilePath())) {
            postResult(callback, true, record.getSrcFilePath());
            return;
        }
        if (TextUtils.isEmpty(record.getSrcText())) {
            postResult(callback, false, null);
            return;
        }
        final int key = getRecordKey(record);
        if (mFailedRecords.contains(key)) {
            postResult(callback, false, null);
            return;
        }
        final List<OnSynthesizeCallback> callbacks = mPendingCallbacks.computeIfAbsent(key,
                k -> Collections.synchronizedList(new ArrayList<>()));
        if (null != callback) {
            callbacks.add(callback);
        }
        if (!mPendingRecords.add(key)) {
            return; // 已在合成队列中, 回调会在完成后统一分发
        }
        final ITtsRequest request = buildRequest(record);
        if (null == request) {
            finish(key, false, null);
            return;
        }
        final ExecutorService executor = mExecutor;
        if (executor.isShutdown()) {
            finish(key, false, null);
            return;
        }
        executor.submit(() -> {
            boolean success = false;
            String resultPath = null;
            //超时后本次合成已被放弃: 迟到的结果不能再落盘, 否则会留下没人引用的孤儿WAV。
            //写盘与「放弃+清理」用同一把锁, 避免竞态下漏删。
            final boolean[] abandoned = {false};
            final String[] savedPath = new String[1];
            try {
                final CountDownLatch latch = new CountDownLatch(1);
                mTtsGenerator.start(request, stateResult -> {
                    if (stateResult.getState() != StateResult.STATE_FINISH) return;
                    //这里跑在TTS连接线程上: 抛出去会打死进程, 同时必须保证放行等待
                    try {
                        if (stateResult.isSuccess()) {
                            synchronized (abandoned) {
                                if (!abandoned[0]) {
                                    savedPath[0] = saveWav(record, stateResult.getData());
                                }
                            }
                        }
                    } catch (Exception e) {
                        JL_Log.w(tag, "synthesize", "save wav exception : " + e.getMessage());
                    } finally {
                        latch.countDown();
                    }
                });
                if (!latch.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                    JL_Log.w(tag, "synthesize", "timeout. recordId : " + key);
                    abandon(abandoned, savedPath);
                    mTtsGenerator.forceStop();
                }
                final String filePath = savedPath[0];
                if (!TextUtils.isEmpty(filePath)) {
                    record.setSrcFilePath(filePath);
                    record.setSrcFileDuration(WavUtil.getWavDuration(filePath));
                    TranslationRepository.getInstance().updateTranslationRecord(record, result ->
                            JL_Log.d(tag, "synthesize", "update record. id : " + key + ", result : " + result));
                    resultPath = filePath;
                    success = true;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                abandon(abandoned, savedPath);
                mTtsGenerator.forceStop();
            } catch (Exception e) {
                JL_Log.w(tag, "synthesize", "Exception : " + e.getMessage());
                abandon(abandoned, savedPath);
            } finally {
                //无论哪一步失败都必须走到finish: 否则这条记录会一直占用mPendingRecords,
                //之后所有synthesize都会被当成「正在合成」而不回调, 记录页会一直转圈/播不出来
                finish(key, success, resultPath);
            }
        });
    }

    /**
     * 放弃本次合成: 已经写出来的WAV删掉, 并置位让迟到的回调不再落盘
     */
    private void abandon(@NonNull boolean[] abandoned, @NonNull String[] savedPath) {
        synchronized (abandoned) {
            abandoned[0] = true;
            if (!TextUtils.isEmpty(savedPath[0])) {
                new File(savedPath[0]).delete();
                savedPath[0] = null;
            }
        }
    }

    /**
     * 结束一次合成并通知该记录的所有等待回调
     */
    private void finish(int key, boolean success, @Nullable String filePath) {
        mPendingRecords.remove(key);
        if (!success) {
            mFailedRecords.add(key);
        }
        final List<OnSynthesizeCallback> callbacks = mPendingCallbacks.remove(key);
        if (null == callbacks) return;
        final List<OnSynthesizeCallback> snapshot;
        synchronized (callbacks) {
            snapshot = new ArrayList<>(callbacks);
        }
        for (OnSynthesizeCallback callback : snapshot) {
            postResult(callback, success, filePath);
        }
    }

    private int getRecordKey(@NonNull TranslationRecord record) {
        return record.getId() > 0 ? record.getId() : System.identityHashCode(record);
    }

    @NonNull
    private String buildFilePath(@NonNull TranslationRecord record) {
        String filename = AppUtil.formatString("tts_src_%d_%s", record.getId(), TranslateUtil.getDateString());
        return FileUtil.createFilePath(mContext, SConstant.DIR_TRANSLATION,
                TranslateUtil.formatDeviceAddress(record.getMac()))
                + java.io.File.separator + filename + TranslateUtil.WAV_SUFFIX;
    }

    @Nullable
    private String saveWav(@NonNull TranslationRecord record, @Nullable byte[] data) {
        if (null == data || data.length == 0) return null;
        final String filePath = buildFilePath(record);
        return WavUtil.pcmToWav(data, filePath) ? filePath : null;
    }

    @Nullable
    private ITtsRequest buildRequest(@NonNull TranslationRecord record) {
        final String text = record.getSrcText();
        final String language = record.getSrcLanguage();
        final String apiKey = AiKeys.speech();
        if (!TextUtils.isEmpty(apiKey)) {
            return new TtsV3Request(new User(record.getMac()),
                    new RequestParams(text, TtsTask.getVoiceType(language, true)));
        }
        final AIAuthMessage authMessage = ConfigureKit.getInstance().getAIAuthMessage();
        final DoubaoTTSMessage ttsMessage = null == authMessage ? null : authMessage.getDoubaoTTSMessage();
        if (null == ttsMessage || !authMessage.isValid()) return null;
        final String appId = ttsMessage.getAppId();
        if (TextUtils.isEmpty(appId)) return null;
        return new TtsRequest(new App(appId, ""), new User(record.getMac()),
                new Audio(TtsTask.getVoiceType(language, false)),
                new Request(UUID.randomUUID().toString(), text));
    }

    private void postResult(@Nullable OnSynthesizeCallback callback, boolean success, @Nullable String filePath) {
        if (null == callback) return;
        mHandler.post(() -> callback.onResult(success, filePath));
    }
}
