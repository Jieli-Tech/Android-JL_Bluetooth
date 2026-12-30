package com.jieli.bt.sdk.tool.streaming;

import android.graphics.Bitmap;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.jieli.bluetooth.utils.JL_Log;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;

/**
 * H264MediaCodecEncoder
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * note: 基于 MediaCodec 的 H264 硬编码器
 * <p>
 * 将 Bitmap 帧转换为 YUV420 送入硬件编码器，输出 Annex-B 格式的 H264 NAL 单元。
 * 采用 2 秒 GOP 的 P 帧编码：画面变化较小时 P 帧极小，
 * 相比全 I 帧可大幅降低平均码率，在有限带宽下换取更高帧率与清晰度。
 * </p>
 * <p>
 * ⚠️ <b>I 帧间隔按墙钟保证</b>：{@code KEY_I_FRAME_INTERVAL} 只被编码器换算成
 * 「秒 × KEY_FRAME_RATE」帧数后按帧计数，不认墙钟。H264 链路实测约 11 fps（320x240），
 * 画面复杂或链路差时更低，光靠这个键会把 IDR 间隔拉长，
 * 丢一帧后要等很久才自愈 —— 所以额外用 {@link MediaCodec#PARAMETER_KEY_REQUEST_SYNC_FRAME}
 * 每满 2.5 秒主动补一个 I 帧（阈值略大于 2 秒 GOP，避免与编码器自身 IDR 撞车）。
 * </p>
 * <p>
 * ⚠️ <b>2 秒 GOP 与 CBR 是为设备端解码能力让路</b>：实测设备软解约 10 fps，I 帧（20~33KB）
 * 和大 P 帧是最吃力的部分。GOP 拉长减少 I 帧占比、CBR 拉平运动时的帧大小峰值，
 * 都能降低设备端瞬时解码压力；代价是丢包后恢复变慢，由 requestKeyFrameIfNeeded 兜底。
 * </p>
 * <p>
 * ⚠️ <b>必须显式指定 Baseline profile</b>：固件端轻量解码器能解的是「推送视频」链路的码流
 * （libopenh264 输出，Baseline/CAVLC/无 B 帧）。MediaCodec 不指定 profile 时多数硬件编码器
 * 会选 High(CABAC/8x8)，同样的大小、同样的发送流程，固件却解不出来（黑屏/花屏）。
 * </p>
 */
public class H264MediaCodecEncoder {

    private static final String TAG = "H264MediaCodecEncoder";
    private static final String MIME_TYPE = "video/avc";

    private static final int COLOR_FORMAT_YUV420_FLEXIBLE = 0x7F420888;
    private static final int COLOR_FORMAT_YUV420_PLANAR = 0x13; // I420
    private static final int COLOR_FORMAT_YUV420_SEMI_PLANAR = 0x15; // NV12

    /**
     * 请求 I 帧的最小间隔（毫秒）
     * <p>
     * 按墙钟计，与实际喂帧速率无关：{@code KEY_I_FRAME_INTERVAL} 只按帧数生效，
     * 实际帧率低于配置帧率时 IDR 间隔会被成倍拉长（2026-11-20 日志：配置 15 fps、
     * 实际 4.1 fps，IDR 每 15 帧一次，墙钟 3.3~3.9 秒）。
     * </p>
     * <p>
     * ⚠️ 取 2.5 秒而不是与 GOP 相同的 2 秒：编码器按帧计数出的 IDR 有输出延迟，
     * 墙钟检查往往发生在它输出之前，阈值相同时会出现「连续两个 IDR」（实测 5 次，
     * 间隔 26~101ms）。阈值略大于 GOP，让编码器自己的 IDR 先到，
     * 墙钟只兜底「编码器完全不按 GOP 出 I 帧」的情况。
     * </p>
     */
    private static final long KEY_FRAME_REFRESH_INTERVAL_MS = 2500L;

    /**
     * 端到端延迟日志的采样间隔（帧）
     * <p>
     * 实时推流 15 fps，每 15 帧打印一次正好约 1 秒一条，既能看出趋势又不刷爆日志。
     * </p>
     */
    private static final int LATENCY_LOG_SAMPLE_INTERVAL = 15;

    /**
     * H264 编码结果回调（编码线程回调）
     */
    public interface OnH264EncodedListener {
        /**
         * 一帧 H264 数据（Annex-B 格式，含 SPS/PPS/IDR）
         *
         * @param data       H264 数据
         * @param isKeyFrame 是否关键帧
         */
        void onH264Frame(byte[] data, boolean isKeyFrame);
    }

    /**
     * 编码器
     */
    private MediaCodec codec;
    /**
     * 编码结果回调
     */
    private OnH264EncodedListener listener;
    /**
     * 输出宽高
     */
    private int width;
    private int height;
    /**
     * 帧率（用于计算时间戳步长）
     */
    private int fps;
    /**
     * 输入颜色格式
     */
    private int colorFormat;
    /**
     * SPS/PPS（Annex-B 起始码前缀）
     */
    private byte[] spsPps;
    /**
     * 下一帧时间戳（微秒）
     */
    private long presentationTimeUs;
    /**
     * YUV 转换复用缓冲
     */
    private byte[] yuvBuffer;
    /**
     * 像素读取复用缓冲（每帧省一次 int[width*height] 分配，避免实时推流下的 GC 抖动）
     */
    private int[] pixelBuffer;
    /**
     * 待输出帧的采集时刻队列（纳秒）
     * <p>
     * 编码器按输入顺序输出，用 FIFO 把输出帧对应回采集时刻，统计「采集 → 编码输出」延迟。
     * 只用于诊断日志，不参与编码参数。
     * </p>
     */
    private final ArrayDeque<Long> inputTimeQueue = new ArrayDeque<>();
    /**
     * 已输出帧计数（延迟日志采样用）
     */
    private int outputFrameCount;
    /**
     * 上一个关键帧的输出时刻（elapsedRealtime，毫秒）
     */
    private long lastKeyFrameTimeMs;
    /**
     * 上一次请求同步帧的时刻（elapsedRealtime，毫秒），用于避免重复请求
     */
    private long lastSyncRequestTimeMs;
    /**
     * 是否在下次喂帧时强制补 I 帧
     * <p>
     * 实时推流没有重传：设备端上报 I 帧丢失后，后续 P 帧全都没法解码，必须尽快重新出 IDR。
     * 由 SDK 回调线程置位，编码线程在下一次 {@link #encode(Bitmap)} 时消费，
     * 避免两个线程同时操作 MediaCodec。
     * </p>
     */
    private volatile boolean isForceKeyFrameRequested = false;

    /**
     * 启动编码器
     *
     * @param width        输出宽度
     * @param height       输出高度
     * @param bitrateKbps  码率(kbps)
     * @param fps          帧率
     * @param listener     编码结果回调
     */
    public void start(int width, int height, int bitrateKbps, int fps, @NonNull OnH264EncodedListener listener) {
        this.width = width;
        this.height = height;
        this.fps = fps > 0 ? fps : 15;
        this.listener = listener;
        this.spsPps = null;
        this.presentationTimeUs = 0L;
        // 首帧必然是 IDR，从此刻起算 1 秒；此后由 requestKeyFrameIfNeeded 按墙钟补 I 帧
        this.lastKeyFrameTimeMs = SystemClock.elapsedRealtime();
        this.lastSyncRequestTimeMs = 0L;
        this.isForceKeyFrameRequested = false;
        this.inputTimeQueue.clear();
        this.outputFrameCount = 0;

        // 先按 Baseline 约束启动；编码器拒绝（不支持该 profile 或 level）时退回默认配置。
        // 注意不能在这里调 release()：它会清掉 listener，回退后就没有回调了
        if (!configureEncoder(bitrateKbps, true) && !configureEncoder(bitrateKbps, false)) {
            release();
        }
    }

    /**
     * 编码一帧 Bitmap（须由单一编码线程调用，保证顺序）
     *
     * @param bitmap 待编码帧
     */
    public void encode(@NonNull Bitmap bitmap) {
        encode(bitmap, System.nanoTime());
    }

    /**
     * 编码一帧 Bitmap，并登记采集时刻用于延迟统计
     *
     * @param bitmap           待编码帧
     * @param captureTimeNanos 图像传感器采集时刻（纳秒，与 {@link System#nanoTime()} 同源）
     */
    public void encode(@NonNull Bitmap bitmap, long captureTimeNanos) {
        // 取局部引用：停止流程（主线程 release）随时可能把 codec 字段置空，
        // 正在编码的这一帧不能因此 NPE（2026-11-20 日志里的 releaseOutputBuffer on null 就是该竞态）
        final MediaCodec currentCodec = codec;
        if (null == currentCodec) return;
        requestKeyFrameIfNeeded(currentCodec);
        Bitmap scaled = bitmap;
        try {
            if (bitmap.getWidth() != width || bitmap.getHeight() != height) {
                scaled = Bitmap.createScaledBitmap(bitmap, width, height, true);
            }
            int inputBufferIndex = currentCodec.dequeueInputBuffer(10_000L);
            if (inputBufferIndex < 0) {
                JL_Log.w(TAG, "encode", "dequeueInputBuffer failed. index : " + inputBufferIndex);
                return;
            }
            int[] pixels = obtainPixelBuffer();
            scaled.getPixels(pixels, 0, width, 0, 0, width, height);
            byte[] yuv = toYuv420(pixels);
            ByteBuffer inputBuffer = getInputBuffer(currentCodec, inputBufferIndex);
            inputBuffer.clear();
            inputBuffer.put(yuv);
            currentCodec.queueInputBuffer(inputBufferIndex, 0, yuv.length, presentationTimeUs, 0);
            presentationTimeUs += 1_000_000L / fps;
            // 只有真正入队的帧才登记采集时刻，输出时按 FIFO 对应
            synchronized (inputTimeQueue) {
                inputTimeQueue.addLast(captureTimeNanos);
            }
        } catch (Exception e) {
            if (null == codec) {
                // 编码器已被停止流程释放，这一帧丢弃属于正常收尾
                JL_Log.d(TAG, "encode", "encoder released, skip frame.");
            } else {
                JL_Log.e(TAG, "encode", "encode failed. " + e);
            }
        } finally {
            if (null != scaled && scaled != bitmap && !scaled.isRecycled()) {
                scaled.recycle();
            }
        }
        drainOutput(currentCodec);
    }

    /**
     * 直接编码一帧已转换好的 YUV420 数据（须由单一编码线程调用，保证顺序）
     * <p>
     * 摄像头链路由 {@link YuvFrameProcessor} 完成旋转/裁剪/缩放，颜色布局与编码器实际使用的
     * {@code colorFormat} 一致（NV12 或 I420），这里只负责入队，省掉
     * Bitmap → getPixels → RGB 转 YUV 的 CPU 开销。
     * </p>
     *
     * @param yuv              编码器输入数据
     * @param captureTimeNanos 图像传感器采集时刻（纳秒，与 {@link System#nanoTime()} 同源）
     */
    public void encodeYuv(@NonNull byte[] yuv, long captureTimeNanos) {
        final MediaCodec currentCodec = codec;
        if (null == currentCodec) return;
        requestKeyFrameIfNeeded(currentCodec);
        try {
            int inputBufferIndex = currentCodec.dequeueInputBuffer(10_000L);
            if (inputBufferIndex < 0) {
                JL_Log.w(TAG, "encodeYuv", "dequeueInputBuffer failed. index : " + inputBufferIndex);
                return;
            }
            ByteBuffer inputBuffer = getInputBuffer(currentCodec, inputBufferIndex);
            inputBuffer.clear();
            inputBuffer.put(yuv);
            currentCodec.queueInputBuffer(inputBufferIndex, 0, yuv.length, presentationTimeUs, 0);
            presentationTimeUs += 1_000_000L / fps;
            // 只有真正入队的帧才登记采集时刻，输出时按 FIFO 对应
            synchronized (inputTimeQueue) {
                inputTimeQueue.addLast(captureTimeNanos);
            }
        } catch (Exception e) {
            if (null == codec) {
                // 编码器已被停止流程释放，这一帧丢弃属于正常收尾
                JL_Log.d(TAG, "encodeYuv", "encoder released, skip frame.");
            } else {
                JL_Log.e(TAG, "encodeYuv", "encode failed. " + e);
            }
        }
        drainOutput(currentCodec);
    }

    /**
     * 请求强制补一个 I 帧（下一次喂帧时生效）
     * <p>
     * 摄像头实时流没有重传：设备端丢失 IDR 后，后续 P 帧全部无法解码，只能尽快重新出 IDR。
     * 这里只置标志，实际的 {@code setParameters} 放在编码线程的下一次 {@link #encode(Bitmap)} 里，
     * 避免与正在入队的帧或释放流程并发操作 MediaCodec。
     * </p>
     */
    public void requestKeyFrame() {
        isForceKeyFrameRequested = true;
    }

    /**
     * 编码器输入是否为 semi-planar 布局（NV12）
     * <p>
     * {@link #chooseColorFormat} 优先选 NV12，其次 I420，最后 Flexible（按 NV12 处理）。
     * 交给 {@link YuvFrameProcessor} 生成对应布局的 YUV 数据。
     * </p>
     */
    public boolean isSemiPlanarColorFormat() {
        return colorFormat != COLOR_FORMAT_YUV420_PLANAR;
    }

    /**
     * 释放编码器
     */
    public void release() {
        releaseCodec();
        spsPps = null;
        yuvBuffer = null;
        pixelBuffer = null;
        isForceKeyFrameRequested = false;
        synchronized (inputTimeQueue) {
            inputTimeQueue.clear();
        }
        listener = null;
    }

    /**
     * 创建并启动编码器
     *
     * @param bitrateKbps     码率(kbps)
     * @param restrictProfile true 表示显式指定 Baseline profile/level
     * @return true 表示启动成功
     */
    private boolean configureEncoder(int bitrateKbps, boolean restrictProfile) {
        try {
            codec = MediaCodec.createEncoderByType(MIME_TYPE);
            // 按「真正创建出来的编码器」查能力：createEncoderByType 与媒体列表里的首项不一定是同一个，
            // 拿另一个编码器的颜色格式去 configure 会直接抛异常，表现为编码器完全起不来
            MediaCodecInfo codecInfo = findEncoderInfo(codec.getName());
            if (null == codecInfo) {
                codecInfo = findEncoderInfo();
            }
            colorFormat = chooseColorFormat(codecInfo);
            MediaFormat format = createVideoFormat(codecInfo, bitrateKbps, restrictProfile);
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            JL_Log.i(TAG, "configureEncoder", "encoder start. " + width + "x" + height
                    + ", codec : " + codec.getName()
                    + ", colorFormat : 0x" + Integer.toHexString(colorFormat)
                    + ", bitrate : " + bitrateKbps + "k, fps : " + fps
                    + ", profile : " + (restrictProfile ? "baseline" : "default"));
            return true;
        } catch (Exception e) {
            JL_Log.e(TAG, "configureEncoder", "create encoder failed(restrict profile : "
                    + restrictProfile + "). " + e);
            releaseCodec();
            return false;
        }
    }

    /**
     * 构建编码参数
     *
     * @param codecInfo       编码器信息
     * @param bitrateKbps     码率(kbps)
     * @param restrictProfile 是否显式指定 Baseline profile/level
     */
    private MediaFormat createVideoFormat(@Nullable MediaCodecInfo codecInfo, int bitrateKbps, boolean restrictProfile) {
        MediaFormat format = MediaFormat.createVideoFormat(MIME_TYPE, width, height);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, colorFormat);
        format.setInteger(MediaFormat.KEY_BIT_RATE, Math.max(64, bitrateKbps) * 1000);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        // 2 秒一个 I 帧：I 帧是设备端软解最吃力的部分，拉长 GOP 可降低平均解码负载。
        // ⚠️ 这个键被编码器换算成「秒 × KEY_FRAME_RATE」帧数后按帧计数，不认墙钟；
        // 实际帧率低于 fps 时 IDR 间隔会被拉长，墙钟上的 2 秒由 requestKeyFrameIfNeeded 兜底
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
        // CBR：运动时帧大小峰值（实测 P 帧最高 20KB、I 帧 33KB）会瞬时压垮设备解码，
        // 固定码率把帧大小拉平；编码器不支持时保持默认模式
        if (null != codecInfo) {
            MediaCodecInfo.CodecCapabilities caps = codecInfo.getCapabilitiesForType(MIME_TYPE);
            MediaCodecInfo.EncoderCapabilities encoderCaps = null == caps ? null : caps.getEncoderCapabilities();
            if (null != encoderCaps
                    && encoderCaps.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)) {
                format.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR);
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // 低延迟模式：硬件编码器默认会在内部缓冲多帧再输出（实测 c2.qti 一次 drain 吐出 2~4 帧），
            // 实时推流只需要 1 帧 pipeline，输出帧越早进入发送，端到端延迟越低。
            // 编码器不支持该键时会直接忽略，不影响既有配置。
            format.setInteger(MediaFormat.KEY_LATENCY, 1);
        }
        if (restrictProfile && null != codecInfo) {
            // 固件端验证过的码流来自「推送视频」链路（libopenh264 输出：Baseline/CAVLC/无 B 帧）。
            // MediaCodec 不指定 profile 时多数硬件编码器默认选 High(CABAC/8x8)，固件解码器解不了，
            // 于是同一台设备放视频文件正常、导航投屏却黑屏/花屏 —— 码流参数而不是发送流程的问题。
            format.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
            int level = pickBaselineLevel(codecInfo);
            if (level > 0) {
                format.setInteger(MediaFormat.KEY_LEVEL, level);
            }
        }
        return format;
    }

    /**
     * 选择 Baseline profile 下最保守的 Level
     * <p>
     * level_idc 写在 SPS 里，部分嵌入式解码器据此判定能否解码；240x320@15fps 只需要 Level 2.1，
     * 但很多编码器不声明 2.1，因此取「不低于 2.1 的最低已声明等级」，避免默认落到 4.x。
     * </p>
     *
     * @param codecInfo 编码器信息
     * @return Level 常量；0 表示不指定
     */
    private int pickBaselineLevel(@NonNull MediaCodecInfo codecInfo) {
        try {
            MediaCodecInfo.CodecCapabilities caps = codecInfo.getCapabilitiesForType(MIME_TYPE);
            if (null == caps || null == caps.profileLevels) return 0;
            int level = 0;
            for (MediaCodecInfo.CodecProfileLevel profileLevel : caps.profileLevels) {
                if (profileLevel.profile != MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline) continue;
                if (profileLevel.level < MediaCodecInfo.CodecProfileLevel.AVCLevel21) continue;
                if (level == 0 || profileLevel.level < level) {
                    level = profileLevel.level;
                }
            }
            return level;
        } catch (Exception e) {
            JL_Log.e(TAG, "pickBaselineLevel", "get capabilities failed. " + e);
            return 0;
        }
    }

    /**
     * 释放 MediaCodec 实例（不动回调与缓存）
     */
    private void releaseCodec() {
        // 先置空再释放：编码线程通过字段判空得知「正在停止」，把收尾时的
        // IllegalStateException 当正常情况处理，而不是打成 error
        final MediaCodec currentCodec = codec;
        codec = null;
        if (null == currentCodec) return;
        try {
            currentCodec.stop();
        } catch (Exception e) {
            JL_Log.e(TAG, "releaseCodec", "codec stop failed. " + e);
        }
        try {
            currentCodec.release();
        } catch (Exception e) {
            JL_Log.e(TAG, "releaseCodec", "codec release failed. " + e);
        }
    }

    /**
     * 按墙钟补 I 帧：距上一个 IDR 满 2.5 秒就请求一个同步帧
     * <p>
     * ⚠️ 不能只靠 {@code KEY_I_FRAME_INTERVAL}：编码器把它换算成「秒 × KEY_FRAME_RATE」的帧数后
     * 按帧计数，不认墙钟。H264 链路实测约 11 fps（320x240；画面复杂时会下降。
     * 旧版 200 ms 固定节拍构建只有 4.1 fps，IDR 固定每 15 帧一次、墙钟间隔 3.3~3.9 秒）。
     * 调用方已按实际帧率配置编码器，这里再按墙钟兜底，保证 I 帧间隔不超过 2.5 秒。
     * </p>
     * <p>
     * 用 {@link #lastSyncRequestTimeMs} 限制请求频率：编码器若忽略请求，最多每 2.5 秒重试一次，
     * 不会每帧都调 {@code setParameters}。
     * </p>
     */
    private void requestKeyFrameIfNeeded(@NonNull MediaCodec codec) {
        final long now = SystemClock.elapsedRealtime();
        // 设备端上报 I 帧丢失时（requestKeyFrame 置位）无视间隔立即补 IDR；
        // 正常情况下仍按墙钟兜底，避免每个丢失的 P 帧都触发一次同步帧
        final boolean isForce = isForceKeyFrameRequested;
        if (!isForce && now - lastKeyFrameTimeMs < KEY_FRAME_REFRESH_INTERVAL_MS) return;
        if (!isForce && now - lastSyncRequestTimeMs < KEY_FRAME_REFRESH_INTERVAL_MS) return;
        isForceKeyFrameRequested = false;
        lastSyncRequestTimeMs = now;
        try {
            Bundle params = new Bundle();
            params.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
            codec.setParameters(params);
            JL_Log.d(TAG, "requestKeyFrameIfNeeded", (isForce ? "request sync frame by key frame lost, "
                    : "request sync frame, ") + "last key frame : " + (now - lastKeyFrameTimeMs) + " ms ago.");
        } catch (Exception e) {
            if (null == this.codec) {
                // 编码器已被停止流程释放，请求失败属于正常收尾
                JL_Log.d(TAG, "requestKeyFrameIfNeeded", "encoder released, skip request.");
            } else {
                JL_Log.e(TAG, "requestKeyFrameIfNeeded", "request sync frame failed. " + e);
            }
        }
    }

    /**
     * 排空编码器输出，回调 H264 帧
     *
     * @param codec 本次编码使用的编码器（局部引用，避免停止流程并发置空字段）
     */
    private void drainOutput(@NonNull MediaCodec codec) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (true) {
            try {
                int outputBufferIndex = codec.dequeueOutputBuffer(info, 0);
                if (outputBufferIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    break;
                } else if (outputBufferIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    spsPps = readCsdFromFormat(codec.getOutputFormat());
                    // 固件解不了时先看这条：编码器实际输出的 profile/level 与 SPS 是否一致
                    JL_Log.i(TAG, "drainOutput", "output format changed. sps : " + describeSps(spsPps)
                            + ", csd bytes : " + (null == spsPps ? 0 : spsPps.length));
                    continue;
                } else if (outputBufferIndex < 0) {
                    break;
                }
                ByteBuffer outputBuffer = getOutputBuffer(codec, outputBufferIndex);
                if (outputBuffer != null && info.size > 0) {
                    byte[] data = new byte[info.size];
                    outputBuffer.position(info.offset);
                    outputBuffer.limit(info.offset + info.size);
                    outputBuffer.get(data);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        spsPps = data;
                    } else {
                        boolean isKeyFrame = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
                        if (isKeyFrame) {
                            // 记下真实出 IDR 的时刻，requestKeyFrameIfNeeded 据此计算墙钟间隔。
                            // 同时刷新请求时刻：编码器自身也会按 KEY_I_FRAME_INTERVAL 出 IDR，
                            // 若只更新 lastKeyFrameTimeMs，墙钟请求会在它刚出完 IDR 后立刻再次触发，
                            // 产生间隔 1 帧的连续 IDR（实测 dump 中 4 次），瞬时码率被抬高。
                            lastKeyFrameTimeMs = SystemClock.elapsedRealtime();
                            lastSyncRequestTimeMs = lastKeyFrameTimeMs;
                        }
                        logEncodeLatency();
                        byte[] frame = ensureSpsPps(data, isKeyFrame);
                        // 局部引用：release() 可能并发清空 listener，检查与调用之间不能变成 null
                        final OnH264EncodedListener currentListener = listener;
                        if (null != currentListener) {
                            // 与 JPEG 链路（writeJpegFrame 的 jpeg bytes）对照用：同样码率下两边日志能直接比
                            JL_Log.d(TAG, "drainOutput", "frame bytes : " + frame.length + ", keyFrame : " + isKeyFrame);
                            currentListener.onH264Frame(frame, isKeyFrame);
                        }
                    }
                }
                codec.releaseOutputBuffer(outputBufferIndex, false);
            } catch (Exception e) {
                if (null == this.codec) {
                    // 停止流程与编码线程并发时，dequeue/releaseOutputBuffer 会抛 IllegalStateException，
                    // 属于正常收尾，不打成 error
                    JL_Log.d(TAG, "drainOutput", "encoder released, stop draining.");
                } else {
                    JL_Log.e(TAG, "drainOutput", "drain output failed. " + e);
                }
                return;
            }
        }
    }

    /**
     * 打印「采集 → 编码输出」延迟（采样）
     * <p>
     * 编码器按输入顺序输出，所以按 FIFO 取出最早一帧的采集时刻即可对应本次输出。
     * 从这里配合发送侧日志就能拆出「采集 → 编码输出 → 发送完成」的端到端延迟。
     * </p>
     */
    private void logEncodeLatency() {
        Long captureTimeNanos;
        synchronized (inputTimeQueue) {
            captureTimeNanos = inputTimeQueue.pollFirst();
        }
        if (null == captureTimeNanos) return;
        int count = outputFrameCount++;
        if (count % LATENCY_LOG_SAMPLE_INTERVAL != 0) return;
        long latencyMs = (System.nanoTime() - captureTimeNanos) / 1_000_000L;
        JL_Log.d(TAG, "drainOutput", "capture -> encoded : " + latencyMs + " ms");
    }

    /**
     * 关键帧补 SPS/PPS（若编码器未在帧内嵌入）
     */
    private byte[] ensureSpsPps(@NonNull byte[] frame, boolean isKeyFrame) {
        // 局部引用：release() 可能并发清空缓存，检查与使用之间不能变成 null
        final byte[] currentSpsPps = spsPps;
        if (!isKeyFrame || null == currentSpsPps || currentSpsPps.length == 0 || containsSpsOrPps(frame)) {
            return frame;
        }
        ByteBuffer buffer = ByteBuffer.allocate(currentSpsPps.length + frame.length);
        buffer.put(currentSpsPps);
        buffer.put(frame);
        return buffer.array();
    }

    /**
     * 从输出格式读取 csd-0/csd-1 拼装 SPS/PPS
     */
    private byte[] readCsdFromFormat(MediaFormat format) {
        if (null == format) return null;
        ByteBuffer sps = format.getByteBuffer("csd-0");
        ByteBuffer pps = format.getByteBuffer("csd-1");
        if (null == sps) return null;
        int spsLen = sps.remaining();
        int ppsLen = null == pps ? 0 : pps.remaining();
        // csd 中不含起始码，需手动为 SPS/PPS 加 4 字节起始码
        ByteBuffer annexB = ByteBuffer.allocate(4 + spsLen + (null == pps ? 0 : 4 + ppsLen));
        byte[] spsBytes = new byte[spsLen];
        sps.get(spsBytes);
        annexB.put(new byte[]{0, 0, 0, 1});
        annexB.put(spsBytes);
        if (null != pps) {
            byte[] ppsBytes = new byte[ppsLen];
            pps.get(ppsBytes);
            annexB.put(new byte[]{0, 0, 0, 1});
            annexB.put(ppsBytes);
        }
        return annexB.array();
    }

    /**
     * 从 Annex-B 数据里读出 SPS 的 profile_idc / level_idc（仅用于日志）
     *
     * @param annexB SPS/PPS 数据
     * @return 可读描述
     */
    private String describeSps(@Nullable byte[] annexB) {
        if (null == annexB || annexB.length < 8) return "unknown";
        for (int i = 0; i + 4 < annexB.length; i++) {
            int nalStart;
            if (annexB[i] == 0 && annexB[i + 1] == 0 && annexB[i + 2] == 0 && annexB[i + 3] == 1) {
                nalStart = i + 4;
            } else if (annexB[i] == 0 && annexB[i + 1] == 0 && annexB[i + 2] == 1) {
                nalStart = i + 3;
            } else {
                continue;
            }
            // profile_idc : 66=Baseline, 77=Main, 100=High；level_idc : 30=3.0, 31=3.1 ...
            if ((annexB[nalStart] & 0x1F) == 7 && nalStart + 3 < annexB.length) {
                return "profile_idc=" + (annexB[nalStart + 1] & 0xFF)
                        + ", level_idc=" + (annexB[nalStart + 3] & 0xFF);
            }
            i = nalStart;
        }
        return "no sps";
    }

    /**
     * 判断 H264 数据是否包含 SPS(7)/PPS(8) NAL 单元
     */
    private boolean containsSpsOrPps(@NonNull byte[] data) {
        if (data.length < 5) return false;
        int i = 0;
        while (i < data.length - 4) {
            int offset = -1;
            if (data[i] == 0 && data[i + 1] == 0 && data[i + 2] == 0 && data[i + 3] == 1) {
                offset = i + 4;
            } else if (data[i] == 0 && data[i + 1] == 0 && data[i + 2] == 1) {
                offset = i + 3;
            }
            if (offset > 0 && offset < data.length) {
                int nalType = data[offset] & 0x1F;
                if (nalType == 7 || nalType == 8) return true;
                i = offset + 1;
            } else {
                i++;
            }
        }
        return false;
    }

    /**
     * 获取像素读取缓冲，按需扩容
     * <p>
     * 每帧 {@code new int[width * height]} 在实时推流下会产生持续的分配与 GC，
     * 与 {@link #yuvBuffer} 一样复用。
     * </p>
     */
    private int[] obtainPixelBuffer() {
        int size = width * height;
        int[] buffer = pixelBuffer;
        if (null == buffer || buffer.length < size) {
            buffer = new int[size];
            pixelBuffer = buffer;
        }
        return buffer;
    }

    /**
     * ARGB 像素转换为 YUV420 数据（按协商的颜色格式）
     */
    private byte[] toYuv420(@NonNull int[] pixels) {
        int frameSize = width * height;
        int yuvSize = frameSize * 3 / 2;
        // 局部引用：release() 可能并发把缓存置空，检查与使用之间不能变成 null
        byte[] buffer = yuvBuffer;
        if (null == buffer || buffer.length < yuvSize) {
            buffer = new byte[yuvSize];
            yuvBuffer = buffer;
        }
        if (colorFormat == COLOR_FORMAT_YUV420_PLANAR) {
            argbToI420(pixels, buffer);
        } else {
            argbToNv12(pixels, buffer);
        }
        return buffer;
    }

    private void argbToNv12(@NonNull int[] pixels, @NonNull byte[] yuv) {
        int frameSize = width * height;
        int yIndex = 0;
        int uvIndex = frameSize;
        for (int j = 0; j < height; j++) {
            for (int i = 0; i < width; i++) {
                int argb = pixels[j * width + i];
                int r = (argb >> 16) & 0xFF;
                int g = (argb >> 8) & 0xFF;
                int b = argb & 0xFF;
                yuv[yIndex++] = (byte) clamp(((66 * r + 129 * g + 25 * b + 128) >> 8) + 16);
                if ((j & 1) == 0 && (i & 1) == 0) {
                    yuv[uvIndex++] = (byte) clamp(((-38 * r - 74 * g + 112 * b + 128) >> 8) + 128);
                    yuv[uvIndex++] = (byte) clamp(((112 * r - 94 * g - 18 * b + 128) >> 8) + 128);
                }
            }
        }
    }

    private void argbToI420(@NonNull int[] pixels, @NonNull byte[] yuv) {
        int frameSize = width * height;
        int yIndex = 0;
        int uIndex = frameSize;
        int vIndex = frameSize + frameSize / 4;
        for (int j = 0; j < height; j++) {
            for (int i = 0; i < width; i++) {
                int argb = pixels[j * width + i];
                int r = (argb >> 16) & 0xFF;
                int g = (argb >> 8) & 0xFF;
                int b = argb & 0xFF;
                yuv[yIndex++] = (byte) clamp(((66 * r + 129 * g + 25 * b + 128) >> 8) + 16);
                if ((j & 1) == 0 && (i & 1) == 0) {
                    yuv[uIndex++] = (byte) clamp(((-38 * r - 74 * g + 112 * b + 128) >> 8) + 128);
                    yuv[vIndex++] = (byte) clamp(((112 * r - 94 * g - 18 * b + 128) >> 8) + 128);
                }
            }
        }
    }

    private static int clamp(int value) {
        return value < 0 ? 0 : Math.min(value, 255);
    }

    private ByteBuffer getInputBuffer(@NonNull MediaCodec codec, int index) {
        return codec.getInputBuffer(index);
    }

    private ByteBuffer getOutputBuffer(@NonNull MediaCodec codec, int index) {
        return codec.getOutputBuffer(index);
    }

    /**
     * 选择编码器支持的 YUV420 颜色格式（优先 NV12，其次 I420，最后 Flexible）
     *
     * @param codecInfo 实际创建出来的编码器信息
     */
    private int chooseColorFormat(@Nullable MediaCodecInfo codecInfo) throws Exception {
        if (null == codecInfo) {
            throw new IllegalStateException("No H264 encoder found.");
        }
        MediaCodecInfo.CodecCapabilities caps = codecInfo.getCapabilitiesForType(MIME_TYPE);
        int[] formats = caps.colorFormats;
        if (null == formats || formats.length == 0) {
            throw new IllegalStateException("No color format supported.");
        }
        for (int format : formats) {
            if (format == COLOR_FORMAT_YUV420_SEMI_PLANAR) return format;
        }
        for (int format : formats) {
            if (format == COLOR_FORMAT_YUV420_PLANAR) return format;
        }
        for (int format : formats) {
            if (format == COLOR_FORMAT_YUV420_FLEXIBLE) return format;
        }
        throw new IllegalStateException("No YUV420 color format supported.");
    }

    /**
     * 按名字查找编码器信息，保证「查能力」和「实际使用的编码器」是同一个
     *
     * @param codecName 编码器名字
     * @return 编码器信息；未找到返回 null
     */
    private MediaCodecInfo findEncoderInfo(@NonNull String codecName) {
        MediaCodecList list = new MediaCodecList(MediaCodecList.REGULAR_CODECS);
        for (MediaCodecInfo info : list.getCodecInfos()) {
            if (info.isEncoder() && codecName.equals(info.getName())) return info;
        }
        JL_Log.w(TAG, "findEncoderInfo", "codec info not found. name : " + codecName);
        return null;
    }

    private MediaCodecInfo findEncoderInfo() {
        MediaCodecList list = new MediaCodecList(MediaCodecList.REGULAR_CODECS);
        for (MediaCodecInfo info : list.getCodecInfos()) {
            if (!info.isEncoder()) continue;
            String[] types = info.getSupportedTypes();
            for (String type : types) {
                if (MIME_TYPE.equalsIgnoreCase(type)) return info;
            }
        }
        return null;
    }
}
