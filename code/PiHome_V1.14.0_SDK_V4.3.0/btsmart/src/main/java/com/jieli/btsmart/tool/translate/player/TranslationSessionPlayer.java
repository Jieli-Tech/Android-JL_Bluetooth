package com.jieli.btsmart.tool.translate.player;

import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import androidx.annotation.NonNull;

import com.jieli.bluetooth.constant.ErrorCode;
import com.jieli.bluetooth.utils.CommonUtil;
import com.jieli.bluetooth.utils.JL_Log;
import com.jieli.btsmart.data.model.translation.TranslationRecord;
import com.jieli.btsmart.data.model.translation.TranslationSessionRecord;
import com.jieli.btsmart.tool.ai.doubao.tts.LazySourceTtsSynthesizer;
import com.jieli.btsmart.tool.room.repository.TranslationRepository;
import com.jieli.btsmart.util.TranslateUtil;
import com.jieli.component.utils.FileUtil;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * TranslationSessionPlayer
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译记录播放器
 * @since 2025/8/18
 */
public class TranslationSessionPlayer {

    private static final String TAG = TranslationSessionPlayer.class.getSimpleName();
    /**
     * 计算进度间隔
     */
    private static final long INTERVAL = 500L;
    /**
     * 计算进度消息
     */
    private static final int MSG_CALC_PROGRESS = 0x6549;
    /**
     * 自动连播时连续跳过的失败记录上限
     * <p>
     * 超过上限就停止播放, 避免整页记录都缺文件时不停失败/反复弹错。
     * </p>
     */
    private static final int MAX_SKIP_FAILED_COUNT = 3;

    /**
     * 单例对象
     */
    private static volatile TranslationSessionPlayer instance;
    /**
     * 音乐播放器
     */
    @NonNull
    private final MediaPlayer mMediaPlayer;
    /**
     * 翻译会议记录
     */
    private TranslationSessionRecord mSessionRecord;
    /**
     * 播放器状态回调
     */
    private OnPlayerStateCallback mCallback;
    /**
     * 播放状态
     */
    private int state;
    /**
     * 翻译记录播放索引
     */
    private int index;
    /**
     * 播放类型
     */
    private int playType;
    /**
     * 是否已释放
     */
    private volatile boolean released;
    /**
     * 正在等待原文懒合成的播放请求, 避免重复提交导致递归播放
     */
    private final Set<Integer> mPendingPlayPositions = Collections.synchronizedSet(new HashSet<>());
    /**
     * 偏移进度
     */
    private int seekProgress;
    /**
     * 是否处于自动连播
     * <p>
     * 只有自动连播(整段播完续播/自动开始)允许跳过失败的记录;
     * 用户手动点某一条失败时直接停下, 不跳到下一条。
     * </p>
     */
    private boolean autoPlaying;
    /**
     * 自动连播中连续播放失败的记录数
     */
    private int skipFailedCount;

    private final Handler mHandler = new Handler(Looper.getMainLooper(), msg -> {
        if (msg.what == MSG_CALC_PROGRESS) {
            handlePlayerProgress();
        }
        return true;
    });

    private TranslationSessionPlayer() {
        mMediaPlayer = new MediaPlayer();
        mMediaPlayer.setAudioAttributes(new AudioAttributes.Builder()
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .build());
        mMediaPlayer.setOnCompletionListener(mp -> {
            JL_Log.d(TAG, "OnCompletion", "play finish.");
            handleMusicStop();
            playNextRecord(ErrorCode.ERR_NONE);
        });
        mMediaPlayer.setOnErrorListener((mp, what, extra) -> {
            JL_Log.w(TAG, "OnError", "what : " + what + ", extra : " + extra);
            handlePlayerError(index, ErrorCode.SUB_ERR_IO_EXCEPTION);
            return true;
        });
        mMediaPlayer.setOnPreparedListener(mp -> {
            //能正常播放说明连续失败已中断, 重新计数
            skipFailedCount = 0;
            mp.start();
            state = AudioPlayer.STATE_PLAYING;
            final OnPlayerStateCallback callback = mCallback;
            if (callback != null) {
                TranslationRecord record = getCurrentRecord();
                if (null != record) {
                    callback.onTranslationRecord(index, record);
                }
                callback.onStateChange(AudioPlayer.STATE_PLAYING);
            }
            if (seekProgress > 0) {
                mp.seekTo(seekProgress);
                seekProgress = 0;
            }
            mHandler.removeMessages(MSG_CALC_PROGRESS);
            mHandler.sendEmptyMessage(MSG_CALC_PROGRESS);
        });
    }

    public static TranslationSessionPlayer getInstance() {
        if (null == instance || instance.released) {
            synchronized (TranslationSessionPlayer.class) {
                if (null == instance || instance.released) {
                    instance = new TranslationSessionPlayer();
                }
            }
        }
        return instance;
    }

    public void setOnPlayerStateCallback(OnPlayerStateCallback callback) {
        mCallback = callback;
    }

    public void updateTranslationSessionRecord(int sessionId) {
        TranslationRepository.getInstance().querySessionRecord(sessionId, record -> {
            //查询在仓储线程完成, 统一切回主线程再改状态: 播放/释放都在主线程, sessionRecord
            //与callback就不存在跨线程可见性问题; 页面退出后handler已清空, 迟到的结果直接丢弃
            mHandler.post(() -> {
                if (!released) updateTranslationSessionRecord(record);
            });
        });
    }

    public void updateTranslationSessionRecord(TranslationSessionRecord record) {
        mSessionRecord = record;
        if (record != null) {
            final OnPlayerStateCallback callback = mCallback;
            if (null != callback) {
                callback.onSessionRecordChange(record);
            }
        }
    }

    public TranslationSessionRecord getSessionRecord() {
        return mSessionRecord;
    }

    public TranslationRecord getCurrentRecord() {
        return getTranslationRecord(index);
    }

    public boolean isPlaying() {
        return state == AudioPlayer.STATE_PLAYING && isMediaPlayerPlaying();
    }

    public boolean isPaused() {
        return state == AudioPlayer.STATE_PAUSE && !isMediaPlayerPlaying();
    }

    public int getCurrentPosition() {
        return index;
    }

    public boolean autoPlay(int type) {
        if (null == mSessionRecord) return false;
        final OnPlayerStateCallback callback = mCallback;
        if (null != callback) {
            callback.onStart();
        }
        //自动连播: 失败的记录由handlePlayerError跳过续播, 这里不再因首条失败而停下
        autoPlaying = true;
        skipFailedCount = 0;
        playInternal(type, 0);
        //已接管自动播放, 即使首条失败也要返回true, 否则界面会在每次刷新时重新触发自动播放
        return true;
    }

    public boolean play(int type, int position) {
        //手动点击: 结束上一轮自动连播, 播放失败直接停下, 不跳到下一条
        autoPlaying = false;
        skipFailedCount = 0;
        return playInternal(type, position);
    }

    public boolean playByProgress(int type, int progress) {
        if (released) return false;
        TranslationRecord record = findTranslationRecordByDuration(type, progress);
        if (null == record) return false;
        //手动拖动进度属于用户操作, 播放失败直接停下
        autoPlaying = false;
        skipFailedCount = 0;
        int position = mSessionRecord.findPosition(record);
        try {
            String wavFilePath = type == TranslationSessionRecord.TYPE_SRC_TEXT ? record.getSrcFilePath()
                    : record.getDestFilePath();
            wavFilePath = resolvePlayablePath(wavFilePath);
            JL_Log.d(TAG, "playByProgress", "type : " + type + ", position : " + position + ", wavFilePath : " + wavFilePath);
            if (!FileUtil.checkFileExist(wavFilePath)) {
                //原文WAV已改为打开记录时懒合成: 文件还没生成好则先合成, 完成后自动续播
                if (type == TranslationSessionRecord.TYPE_SRC_TEXT && !TextUtils.isEmpty(record.getSrcText())) {
                    //同一位置的自动播放/用户点击可能同时触发, 用position去重, 避免重复注册懒合成回调
                    final int pendingKey = position;
                    if (!mPendingPlayPositions.add(pendingKey)) return true;
                    JL_Log.d(TAG, "playByProgress", "source wav missing, synthesize lazily. position : " + position);
                    LazySourceTtsSynthesizer.getInstance().synthesize(record, (success, filePath) -> {
                        mPendingPlayPositions.remove(pendingKey);
                        if (success) {
                            playByProgress(type, progress);
                        } else {
                            handlePlayerError(position, ErrorCode.SUB_ERR_NOT_FOUND_DATA);
                        }
                    });
                    return true;
                }
                handlePlayerError(position, ErrorCode.SUB_ERR_NOT_FOUND_DATA);
                return false;
            }
            playType = type;
            index = position;
            stop(false);
            seekProgress = progress - mSessionRecord.getStartTimeByRecord(type, record);
            //切歌前先撤掉旧的进度消息, prepare失败时不会回调onPrepared, 消息会落到非法状态的播放器上
            mHandler.removeMessages(MSG_CALC_PROGRESS);
            mMediaPlayer.reset();
            mMediaPlayer.setDataSource(wavFilePath);
            mMediaPlayer.prepare();
            return true;
        } catch (Exception e) {
            JL_Log.w(TAG, "playByProgress", "Exception : " + e.getMessage());
            handlePlayerError(position, ErrorCode.SUB_ERR_IO_EXCEPTION);
        }
        return false;
    }

    public boolean pause() {
        TranslationRecord record = getCurrentRecord();
        if (null == record) return false;
        if (isPaused()) return true;
        if (!isPlaying()) return false;
        try {
            mMediaPlayer.pause();
            state = AudioPlayer.STATE_PAUSE;
            final OnPlayerStateCallback callback = mCallback;
            if (callback != null) {
                callback.onStateChange(AudioPlayer.STATE_PAUSE);
            }
            return true;
        } catch (Exception e) {

        }
        return false;
    }

    public boolean resume() {
        TranslationRecord record = getCurrentRecord();
        if (null == record) return false;
        if (isPlaying()) return true;
        if (!isPaused()) return false;
        try {
            mMediaPlayer.start();
            state = AudioPlayer.STATE_PLAYING;
            final OnPlayerStateCallback callback = mCallback;
            if (callback != null) {
                callback.onStateChange(AudioPlayer.STATE_PLAYING);
            }
            return true;
        } catch (Exception e) {

        }
        return false;
    }

    public boolean stop() {
        return stop(true);
    }

    public boolean stop(boolean isAll) {
        if (released) return false;
        TranslationRecord record = getCurrentRecord();
        if (null == record) return false;
        try {
            if (isAll) {
                index = mSessionRecord.getRecordSize();
                JL_Log.w(TAG, "stop", "Stop all music. index : " + index);
            }
            if (isMediaPlayerPlaying() || state == AudioPlayer.STATE_PAUSE) {
                mMediaPlayer.stop();
            }
            handleMusicStop();
            return true;
        } catch (Exception e) {
            //stop失败时MediaPlayer状态不可知, 状态也要回到空闲, 否则界面会卡在播放/暂停态
            JL_Log.w(TAG, "stop", "Exception : " + e.getMessage());
            handleMusicStop();
        }
        return false;
    }

    /**
     * 按回调所有权释放播放器
     * <p>
     * 记录页快速切换时, 新页面会先接管同一个实例再销毁旧页面(旧 Activity 的 onDestroy
     * 晚于新 Activity 的 onCreate), 旧页面若无条件 release 会清掉新页面刚注册的回调、并把
     * 播放器置为已释放, 新页面的查询结果被 released 判定丢弃 —— 表现为记录详情页白屏。
     * 谁最后接管回调谁负责释放, 回调已为空说明没人持有, 直接释放。
     * </p>
     *
     * @param owner 调用方注册的回调
     */
    public void release(OnPlayerStateCallback owner) {
        if (mCallback != null && mCallback != owner) return;
        release();
    }

    public void release() {
        if (released) return;
        stop();
        released = true;
        mCallback = null;
        mHandler.removeCallbacksAndMessages(null);
        mMediaPlayer.release();
        //只清空自己持有的单例, 避免把之后新建的实例置空
        if (instance == this) {
            instance = null;
        }
    }

    /**
     * MediaPlayer播放状态
     * <p>
     * MediaPlayer释放后再调用isPlaying()会抛IllegalStateException(崩溃栈见2026-11-13日志),
     * 而记录页退出后懒合成回调仍可能访问本播放器, 这里统一兜底。
     * </p>
     */
    private boolean isMediaPlayerPlaying() {
        if (released) return false;
        try {
            return mMediaPlayer.isPlaying();
        } catch (Exception e) {
            JL_Log.w(TAG, "isMediaPlayerPlaying", "Exception : " + e.getMessage());
            return false;
        }
    }

    private TranslationRecord getTranslationRecord(int index) {
        if (null == mSessionRecord) return null;
        return mSessionRecord.getItem(index);
    }

    private TranslationRecord findTranslationRecordByDuration(int type, int duration) {
        if (null == mSessionRecord) return null;
        return mSessionRecord.findRecordByDuration(type, duration);
    }

    private boolean playInternal(int type, int position) {
        if (released) return false;
        TranslationRecord record = getTranslationRecord(position);
        if (null == record) return false;
        try {
            String wavFilePath = type == TranslationSessionRecord.TYPE_SRC_TEXT ? record.getSrcFilePath()
                    : record.getDestFilePath();
            wavFilePath = resolvePlayablePath(wavFilePath);
            JL_Log.d(TAG, "playInternal", "type : " + type + ", position : " + position + ", wavFilePath : " + wavFilePath);
            if (!FileUtil.checkFileExist(wavFilePath)) {
                //原文WAV已改为打开记录时懒合成: 文件还没生成好则先合成, 完成后自动开始播放
                if (type == TranslationSessionRecord.TYPE_SRC_TEXT && !TextUtils.isEmpty(record.getSrcText())) {
                    //同一位置的自动播放/用户点击可能同时触发, 用position去重, 避免重复注册懒合成回调
                    final int pendingKey = position;
                    if (!mPendingPlayPositions.add(pendingKey)) return true;
                    JL_Log.d(TAG, "playInternal", "source wav missing, synthesize lazily. position : " + position);
                    LazySourceTtsSynthesizer.getInstance().synthesize(record, (success, filePath) -> {
                        mPendingPlayPositions.remove(pendingKey);
                        if (success) {
                            //沿用内部的播放入口, 保留自动连播状态
                            playInternal(type, position);
                        } else {
                            handlePlayerError(position, ErrorCode.SUB_ERR_NOT_FOUND_DATA);
                        }
                    });
                    return true;
                }
                handlePlayerError(position, ErrorCode.SUB_ERR_NOT_FOUND_DATA);
                return false;
            }
            playType = type;
            index = position;
            stop(false);
            seekProgress = 0;
            //切歌前先撤掉旧的进度消息, prepare失败时不会回调onPrepared, 消息会落到非法状态的播放器上
            mHandler.removeMessages(MSG_CALC_PROGRESS);
            mMediaPlayer.reset();
            mMediaPlayer.setDataSource(wavFilePath);
            mMediaPlayer.prepare();
            return true;
        } catch (Exception e) {
            e.printStackTrace();
            JL_Log.w(TAG, "playInternal", "Exception : " + e.getMessage());
            handlePlayerError(position, ErrorCode.SUB_ERR_IO_EXCEPTION);
        }
        return false;
    }

    private void playNextRecord(int result) {
        if (null == mSessionRecord) return;
        JL_Log.d(TAG, "playNextRecord", "result : " + result);
        final OnPlayerStateCallback callback = mCallback;
        if (index >= mSessionRecord.getRecordSize() - 1) {
            index = 0;
            mHandler.removeMessages(MSG_CALC_PROGRESS);
            if (null != callback) {
                callback.onStop(result);
            }
            return;
        }
        int position = index + 1;//递增
        //自然播完续播下一句属于自动连播, 播放失败由handlePlayerError跳过, 不再重复回调错误
        autoPlaying = true;
        playInternal(playType, position);
    }

    private void handleMusicStop() {
        state = AudioPlayer.STATE_IDLE;
        final OnPlayerStateCallback callback = mCallback;
        if (callback != null) {
            callback.onStateChange(AudioPlayer.STATE_IDLE);
        }
    }

    /**
     * 兼容旧记录中带 ':' 的音频路径
     * <p>
     * 旧版本把 MAC 地址直接做目录名(E4:82:58:FA:1C:98), Android 播放器无法播放;
     * 新版本格式化为 E4_82_58_FA_1C_98, 这里优先返回实际存在的新路径。
     * </p>
     */
    private String resolvePlayablePath(String path) {
        if (TextUtils.isEmpty(path) || !path.contains(":")) return path;
        final String normalizedPath = TranslateUtil.normalizeAudioPath(path);
        if (!TextUtils.equals(normalizedPath, path) && FileUtil.checkFileExist(normalizedPath)) {
            return normalizedPath;
        }
        return path;
    }

    private void handlePlayerError(int position, int code) {
        //出错后MediaPlayer进入Error状态, 之前投递的进度消息必须停掉, 否则它会去读
        //currentPosition/duration并抛IllegalStateException
        mHandler.removeMessages(MSG_CALC_PROGRESS);
        final OnPlayerStateCallback callback = mCallback;
        JL_Log.w(TAG, "handlePlayerError", "position : " + position + ", code : " + CommonUtil.formatInt(code));
        if (callback != null) {
            callback.onError(position, playType, code, ErrorCode.code2Msg(code));
            callback.onStateChange(AudioPlayer.STATE_IDLE);
        }
        if (code != ErrorCode.ERR_NONE) {
            index = position;
        }
        //自动连播时跳过失败的记录继续播; 手动点击播放失败直接停下
        if (autoPlaying) {
            skipFailedRecord();
        }
    }

    /**
     * 自动连播跳过播放失败的记录
     * <p>
     * 只对自动连播生效: 整页记录往往同时缺WAV, 一条失败就停下会导致后面的记录都听不到;
     * 但连续失败超过上限或已到末尾时必须停, 否则会在缺失文件上反复尝试。
     * </p>
     */
    private void skipFailedRecord() {
        final TranslationSessionRecord record = mSessionRecord;
        if (null == record || skipFailedCount >= MAX_SKIP_FAILED_COUNT) {
            JL_Log.w(TAG, "skipFailedRecord", "stop auto play. failures : " + skipFailedCount);
            autoPlaying = false;
            skipFailedCount = 0;
            stop();
            return;
        }
        final int next = index + 1;
        if (next >= record.getRecordSize()) {
            JL_Log.d(TAG, "skipFailedRecord", "reach end. failures : " + skipFailedCount);
            autoPlaying = false;
            skipFailedCount = 0;
            stop();
            return;
        }
        skipFailedCount++;
        JL_Log.w(TAG, "skipFailedRecord", "skip failed record. position : " + index
                + ", next : " + next + ", failures : " + skipFailedCount);
        playInternal(playType, next);
    }

    private void handlePlayerProgress() {
        if (released) return;
        if (null == mSessionRecord) return;
        final int progress;
        final int duration;
        try {
            progress = mMediaPlayer.getCurrentPosition();
            duration = mMediaPlayer.getDuration();
        } catch (Exception e) {
            //setDataSource/prepare失败后MediaPlayer停在Initialized或Error状态,
            //此时已排队的进度消息必须在此收口, 否则getCurrentPosition会抛IllegalStateException
            JL_Log.w(TAG, "handlePlayerProgress", "Exception : " + e.getMessage());
            return;
        }
        if (progress >= duration) {
            //播放完成
            JL_Log.d(TAG, "handlePlayerProgress", "Play finish.");
            return;
        }
        TranslationRecord record = getCurrentRecord();
        if (null == record) return;
        //回调进度
        final OnPlayerStateCallback callback = mCallback;
        if (null != callback) {
            int startTime = mSessionRecord.getStartTimeByRecord(playType, record);
            int readProgress = startTime * 1000 + progress;
            int value = Math.round(readProgress / 1000f);
            JL_Log.d(TAG, "handlePlayerProgress", "position : " + index + ", startTime : " + startTime
                    + ", progress : " + progress + ", readProgress : " + readProgress + ", value : " + value);
            callback.onProgress(value);
        }
        if (isMediaPlayerPlaying()) {
            mHandler.removeMessages(MSG_CALC_PROGRESS);
            mHandler.sendEmptyMessageDelayed(MSG_CALC_PROGRESS, INTERVAL);
        }
    }
}
