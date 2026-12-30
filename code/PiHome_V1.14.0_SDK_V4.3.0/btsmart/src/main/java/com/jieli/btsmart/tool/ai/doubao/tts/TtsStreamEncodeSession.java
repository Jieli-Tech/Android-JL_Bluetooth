package com.jieli.btsmart.tool.ai.doubao.tts;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.jieli.bluetooth.bean.translation.AudioData;
import com.jieli.bluetooth.constant.Constants;
import com.jieli.bluetooth.utils.JL_Log;
import com.jieli.btsmart.tool.ai.doubao.tts.model.TtsTask;
import com.jieli.btsmart.tool.translate.codec.AudioCodec;
import com.jieli.btsmart.tool.translate.codec.JLAV2Codec;
import com.jieli.btsmart.tool.translate.codec.OpusCodec;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * TtsStreamEncodeSession
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc TTS流式编码会话(PCM分片 -> OPUS/JLA_V2 -> 按分包阈值逐包上抛)
 * <p>
 * 旧版TTS V1和新版V3都走这里: 边合成边编码, 每攒够一个设备分包就上抛一次,
 * 避免整段PCM在会话结束时才编码/一次性下发导致只编出首帧或被SDK吞掉。
 * </p>
 * @since 2026/10/29
 */
public class TtsStreamEncodeSession {

    private static final String TAG = "TtsStreamEncodeSession";
    /**
     * 编码结束看门狗: 编码线程异常未回调时强制收尾
     */
    private static final long ENCODE_STOP_TIMEOUT_MS = 2000L;
    /**
     * 编码结束前等待异步编码队列排空的时间
     * <p>
     * 流式编码器内部通过队列异步消费PCM, 写完立即stop只会编出首帧。
     * </p>
     */
    private static final long ENCODE_FLUSH_DRAIN_MS = 300L;
    /**
     * 编解码器生命周期线程
     * <p>
     * 原生 stop 内部会 pthread_join 编码线程, release 在库内改为异步销毁;
     * 两者仍不能在主线程执行(ANR), 也不能在编码线程自身的回调里同步执行。
     * </p>
     */
    private static final ScheduledExecutorService CODEC_EXECUTOR =
            Executors.newSingleThreadScheduledExecutor(r -> {
                final Thread thread = new Thread(r, "tts-codec-lifecycle");
                thread.setDaemon(true);
                return thread;
            });

    @NonNull
    private final TtsTask mTask;
    private final int mSource;
    private final int mType;
    private final int mBatchSize;
    @NonNull
    private final AudioCodec mCodec;
    private final Handler mUiHandler = new Handler(Looper.getMainLooper());
    private final Object mLock = new Object();
    private final Object mPcmLock = new Object();
    private final ByteArrayOutputStream mBuffer = new ByteArrayOutputStream();
    private final ByteArrayOutputStream mPcmBuffer = new ByteArrayOutputStream();
    private volatile boolean mFeeding;
    private volatile boolean mFinished;
    /**
     * 编解码器是否已提交释放(避免重复 stop/release 原生对象)
     */
    private final AtomicBoolean mCodecReleased = new AtomicBoolean(false);
    private long mPcmWriteBytes;
    private long mPcmWriteFailedBytes;
    private long mEncodedBytes;
    private final Runnable mStallWatchdog = this::onEncodeFinished;
    private final Runnable mStopEncodeTask;

    @Nullable
    private OnEncodeSessionListener mListener;

    public TtsStreamEncodeSession(@NonNull TtsTask task, int batchSize) {
        mTask = task;
        mSource = task.getAudioSource();
        mType = task.getAudioType() == Constants.AUDIO_TYPE_JLA_V2
                ? Constants.AUDIO_TYPE_JLA_V2 : Constants.AUDIO_TYPE_OPUS;
        mCodec = mType == Constants.AUDIO_TYPE_JLA_V2 ? new JLAV2Codec() : new OpusCodec();
        mBatchSize = batchSize > 0 ? batchSize : 200;
        mStopEncodeTask = () -> {
            if (!mFinished) {
                mCodec.stopEncodeStream();
            }
        };
    }

    public void setListener(@Nullable OnEncodeSessionListener listener) {
        mListener = listener;
    }

    public void start() {
        if (mFinished) return;
        mFeeding = true;
        mCodec.startEncodeStream(new AudioCodec.OnEncodeStreamCallback() {
            @Override
            public void onStart(int type) {
            }

            @Override
            public void onEncodeStream(int type, byte[] data) {
                if (null != data && data.length > 0) {
                    append(data);
                }
            }

            @Override
            public void onStop(int type, String result) {
                JL_Log.d(TAG, "onStop", "encode onStop. result : " + result);
                onEncodeFinished();
            }

            @Override
            public void onError(int type, int code, String message) {
                JL_Log.w(TAG, "onError", "encode onError. code : " + code + ", " + message);
                onEncodeFailed(code, message);
            }
        });
    }

    /**
     * 写入TTS PCM分片
     */
    public void write(byte[] pcm) {
        if (null == pcm || pcm.length == 0 || !mFeeding || mFinished) return;
        final int frameBytes = mCodec.getPcmFrameBytes();
        if (frameBytes <= 0) {
            mPcmWriteBytes += pcm.length;
            if (!mCodec.writePcmData(pcm)) {
                mPcmWriteFailedBytes += pcm.length;
            }
            return;
        }
        // 编码器按帧消费PCM, 整段写入只会编出首帧, 这里按帧切分后逐帧写入
        synchronized (mPcmLock) {
            mPcmBuffer.write(pcm, 0, pcm.length);
            final byte[] pending = mPcmBuffer.toByteArray();
            mPcmBuffer.reset();
            int offset = 0;
            while (pending.length - offset >= frameBytes) {
                final byte[] frame = new byte[frameBytes];
                System.arraycopy(pending, offset, frame, 0, frameBytes);
                mPcmWriteBytes += frameBytes;
                if (!mCodec.writePcmData(frame)) {
                    mPcmWriteFailedBytes += frameBytes;
                }
                offset += frameBytes;
            }
            if (offset < pending.length) {
                mPcmBuffer.write(pending, offset, pending.length - offset);
            }
        }
    }

    /**
     * 结束流式编码(刷新剩余PCM并等待编码队列排空)
     */
    public void finish() {
        if (mFinished) return;
        mFeeding = false;
        flushPcmRemainder();
        //原生stop会join编码线程, 放到后台线程执行, 避免阻塞主线程
        CODEC_EXECUTOR.schedule(mStopEncodeTask, ENCODE_FLUSH_DRAIN_MS, TimeUnit.MILLISECONDS);
        armStallWatchdog();
    }

    /**
     * 中止流式编码(失败/任务取消)
     */
    public void abort() {
        if (mFinished) return;
        mFinished = true;
        mFeeding = false;
        mUiHandler.removeCallbacks(mStopEncodeTask);
        disarmStallWatchdog();
        mListener = null;
        releaseCodecAsync();
        mUiHandler.removeCallbacksAndMessages(null);
    }

    private void flushPcmRemainder() {
        final int frameBytes = mCodec.getPcmFrameBytes();
        if (frameBytes <= 0) return;
        final byte[] remainder;
        synchronized (mPcmLock) {
            remainder = mPcmBuffer.toByteArray();
            mPcmBuffer.reset();
        }
        if (remainder.length == 0) return;
        final byte[] frame = new byte[frameBytes];
        System.arraycopy(remainder, 0, frame, 0, Math.min(remainder.length, frameBytes));
        mPcmWriteBytes += frameBytes;
        if (!mCodec.writePcmData(frame)) {
            mPcmWriteFailedBytes += frameBytes;
        }
    }

    private void append(@NonNull byte[] data) {
        if (mFinished) return;
        mEncodedBytes += data.length;
        final List<byte[]> packets = new ArrayList<>();
        synchronized (mLock) {
            mBuffer.write(data, 0, data.length);
            final byte[] buf = mBuffer.toByteArray();
            mBuffer.reset();
            int offset = 0;
            while (buf.length - offset >= mBatchSize) {
                final byte[] packet = new byte[mBatchSize];
                System.arraycopy(buf, offset, packet, 0, mBatchSize);
                packets.add(packet);
                offset += mBatchSize;
            }
            if (offset < buf.length) {
                mBuffer.write(buf, offset, buf.length - offset);
            }
        }
        for (byte[] packet : packets) {
            dispatchAudioData(packet);
        }
        if (!mFeeding) {
            armStallWatchdog();
        }
    }

    private void flushLast() {
        final byte[] tail;
        synchronized (mLock) {
            tail = mBuffer.toByteArray();
            mBuffer.reset();
        }
        if (tail.length > 0) {
            mEncodedBytes += tail.length;
            dispatchAudioData(tail);
        }
    }

    private void dispatchAudioData(@NonNull byte[] data) {
        final AudioData audioData = new AudioData(mSource, mType, data);
        mUiHandler.post(() -> {
            final OnTtsResultCallback callback = mTask.getCallback();
            if (null != callback) {
                callback.onAudioData(mTask.getTranslationResult(), audioData);
            }
        });
    }

    private void armStallWatchdog() {
        mUiHandler.removeCallbacks(mStallWatchdog);
        mUiHandler.postDelayed(mStallWatchdog, ENCODE_STOP_TIMEOUT_MS);
    }

    private void disarmStallWatchdog() {
        mUiHandler.removeCallbacks(mStallWatchdog);
    }

    private void onEncodeFinished() {
        if (mFinished) return;
        mFinished = true;
        mFeeding = false;
        disarmStallWatchdog();
        mUiHandler.removeCallbacks(mStopEncodeTask);
        flushLast();
        releaseCodecAsync();
        JL_Log.i(TAG, "onEncodeFinished", "encode finished. pcm bytes : " + mPcmWriteBytes
                + ", failed bytes : " + mPcmWriteFailedBytes + ", encoded bytes : " + mEncodedBytes);
        final OnEncodeSessionListener listener = mListener;
        mListener = null;
        if (null != listener) {
            mUiHandler.post(listener::onFinished);
        }
    }

    private void onEncodeFailed(int code, String message) {
        if (mFinished) return;
        mFinished = true;
        mFeeding = false;
        disarmStallWatchdog();
        mUiHandler.removeCallbacks(mStopEncodeTask);
        releaseCodecAsync();
        final OnEncodeSessionListener listener = mListener;
        mListener = null;
        if (null != listener) {
            mUiHandler.post(() -> listener.onFailed(code, message));
        }
    }

    private void releaseCodec() {
        if (!mCodecReleased.compareAndSet(false, true)) return;
        mUiHandler.removeCallbacks(mStopEncodeTask);
        try {
            mCodec.stopEncodeStream();
        } catch (Exception ignored) {
        }
        try {
            mCodec.release();
        } catch (Exception ignored) {
        }
    }

    /**
     * 异步释放编解码器
     * <p>
     * 原生stop内部会join编码线程, release在库内异步销毁;
     * 仍不能在主线程或编码回调线程里同步执行。
     * </p>
     */
    private void releaseCodecAsync() {
        CODEC_EXECUTOR.execute(this::releaseCodec);
    }

    /**
     * 流式编码会话回调
     */
    public interface OnEncodeSessionListener {

        /**
         * 编码结束
         */
        void onFinished();

        /**
         * 编码失败
         */
        void onFailed(int code, String message);
    }
}
