package com.jieli.bt.sdk.ui.function.streaming

import android.bluetooth.BluetoothDevice
import android.util.Size
import androidx.camera.core.ImageProxy
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.bean.command.streaming.StreamingCtrlCmd
import com.jieli.bluetooth.bean.command.streaming.data.FrameData
import com.jieli.bluetooth.bean.command.streaming.data.FrameError
import com.jieli.bluetooth.bean.command.streaming.data.StreamingData
import com.jieli.bluetooth.bean.command.streaming.peripheral.LocalDeviceInfo
import com.jieli.bluetooth.bean.command.streaming.transfer.CameraParam
import com.jieli.bluetooth.bean.command.streaming.transfer.CameraResult
import com.jieli.bluetooth.bean.command.streaming.transfer.PeripheralParam
import com.jieli.bluetooth.bean.command.streaming.transfer.PeripheralResult
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback
import com.jieli.bluetooth.interfaces.rcsp.streaming.OnStreamingStateCallback
import com.jieli.bluetooth.utils.CryptoUtil
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.BuildConfig
import com.jieli.bt.sdk.data.constant.HomeConstant
import com.jieli.bt.sdk.data.result.StateResult
import com.jieli.bt.sdk.data.streaming.StreamingConstant
import com.jieli.bt.sdk.data.streaming.VideoInfo
import com.jieli.bt.sdk.tool.streaming.FFmpegUtil
import com.jieli.bt.sdk.tool.streaming.H264MediaCodecEncoder
import com.jieli.bt.sdk.tool.streaming.JpegProcessor
import com.jieli.bt.sdk.tool.streaming.YuvFrameProcessor
import com.jieli.bt.sdk.util.FileUtil
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * PushStreamingViewModel
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 推送流媒体逻辑实现
 */
class PushStreamingViewModel(device: BluetoothDevice) : BaseStreamingViewModel(device) {

    companion object {
        private const val TAG = "PushStreamingViewModel"

        /**
         * 是否拆分JPEG头
         */
        private const val IS_SPLIT_JPEG = true

        /**
         * 单帧写入超时时间
         */
        private const val WRITE_FRAME_TIMEOUT_MS = 30_000L

        /**
         * 未协商到有效帧率时使用的默认推流帧率
         */
        private const val DEFAULT_STREAM_FPS = 15

        /**
         * 是否将提交给 SDK 的 H264 码流落盘
         *
         * 设备端出现花屏/灰屏时，先用它自证 APP 发出的画面是否完整：落盘的是
         * [handleH264Stream] 提交给 SDK 的原始 Annex-B 码流，拉取后可直接用 ffplay/ffprobe
         * 解码查看。文件路径：`Android/data/<包名>/files/streaming/dump/`。
         *
         * ⚠️ 码流约 1~2 MB/s，release 包不落盘；排查时 debug 包自动开启，验证完注意清理存储。
         */
        private val IS_DUMP_H264_STREAM: Boolean = BuildConfig.DEBUG

        /**
         * 码流落盘子目录名
         */
        private const val DUMP_DIR_NAME = "dump"

        /**
         * 最近发送 I 帧 seq 的跟踪上限
         */
        private const val MAX_TRACKED_KEY_FRAME_COUNT = 8

        /**
         * 摄像头实时流允许的在途帧数（已提交 SDK、尚未回调发送结果）
         *
         * 实测窗口 2 会让 SDK 队列常驻两帧：第二帧要等前一帧发送完成、再过一个 66ms 节流周期才轮到，
         * 「编码输出 → 发送完成」从 42ms 涨到 177ms；而编码器批量输出并没有减少
         * （KEY_LATENCY 被 c2.qti 忽略）。所以取 1：发送完成后立刻取最新帧，排队延迟最低。
         */
        private const val MAX_IN_FLIGHT_CAMERA_FRAME_COUNT = 1

        /**
         * 等待在途帧窗口释放的最长时间(毫秒)
         *
         * 正常每 1/fps 秒就会有一帧回调，2 秒足够；超时说明发送链路异常或推流已停止，
         * 丢弃当前帧而不是把编码线程永久卡住。
         */
        private const val IN_FLIGHT_WAIT_TIMEOUT_MS = 2_000L

        /**
         * 摄像头推流默认分辨率（设备未上报 videoCfg 时使用）
         */
        private const val DEFAULT_CAMERA_WIDTH = 240
        private const val DEFAULT_CAMERA_HEIGHT = 320

        /**
         * 摄像头编码线程等待新帧的轮询间隔(毫秒)
         *
         * 相机未出帧时短暂等待，避免空转占满 CPU；线程被 shutdownNow 中断时立即退出。
         */
        private const val CAMERA_FRAME_IDLE_WAIT_MS = 5L

        /**
         * 摄像头 I420 帧复用池的最大容量
         *
         * 同时在用的最多两帧（槽里一帧、编码线程一帧），多留一帧余量即可；
         * 池满时归还的帧直接交给 GC，避免内存无限增长。
         */
        private const val MAX_CAMERA_FRAME_POOL_SIZE = 3
    }

    /**
     * 帧序号
     */
    private val frameSeq = AtomicInteger(0)

    /**
     * 是否取消推送
     */
    private val isCancelled = AtomicBoolean(false)

    /**
     * 最近发送过的 I 帧 seq（用于识别设备端上报的 I 帧丢失）
     *
     * 文件推流丢 IDR 后，后续 P 帧都不可解码，只能丢弃到下一个 I 帧。
     * 写入在 FFmpeg 转码线程，读取在 SDK 回调线程，访问统一加锁。
     */
    private val sentKeyFrameSeqSet = LinkedHashSet<Int>()

    /**
     * [sentKeyFrameSeqSet] 的锁
     */
    private val keyFrameLock = Any()

    /**
     * 文件推流是否处于「丢弃 P 帧直到下一个 I 帧」状态
     */
    @Volatile
    private var isDiscardUntilKeyFrame = false

    /**
     * H264 码流落盘输出流（转码线程写入，启动/停止在主线程）
     */
    private var h264DumpStream: FileOutputStream? = null

    /**
     * H264 码流落盘路径（日志与收尾用）
     */
    private var h264DumpPath: String? = null

    /**
     * [h264DumpStream] 的锁
     */
    private val dumpLock = Any()

    /**
     * 是否正在推送摄像头画面
     */
    @Volatile
    private var isPushingCamera = false

    /**
     * 摄像头推流启动中（防止连点重复启动）
     */
    @Volatile
    private var isCameraStarting = false

    /**
     * 摄像头实时编码器
     */
    @Volatile
    private var h264Encoder: H264MediaCodecEncoder? = null

    /**
     * 摄像头编码目标宽高与帧率
     */
    @Volatile
    private var cameraWidth = DEFAULT_CAMERA_WIDTH

    @Volatile
    private var cameraHeight = DEFAULT_CAMERA_HEIGHT

    @Volatile
    private var cameraFps = DEFAULT_STREAM_FPS

    /**
     * 摄像头最新帧槽（相机线程写入，编码线程取走）
     *
     * 相机线程只负责更新最新帧，不参与编码/发送；编码线程按「上一帧发送完成」的节奏取走并下发。
     */
    private var pendingCameraFrame: CameraFrame? = null

    /**
     * 最新帧槽的锁：写入时整体替换、取走时置空，避免相机线程与编码线程同时持有同一帧
     */
    private val cameraFrameLock = Any()

    /**
     * 摄像头 I420 帧复用池（相机线程取、编码线程用完归还），减少逐帧数组分配
     */
    private val cameraFramePool = ArrayDeque<YuvFrameProcessor.I420Frame>()

    /**
     * 摄像头编码/下发线程：每帧等 SDK 发送完成后再取最新帧
     */
    private var cameraEncodeExecutor: ExecutorService? = null

    /**
     * 摄像头编码线程的 YUV 输出缓冲（复用，避免每帧分配约 190KB）
     */
    private var cameraYuvBuffer: ByteArray? = null

    /**
     * 摄像头实时流在途帧许可
     *
     * 控制「已提交 SDK、尚未回调发送结果」的帧数：窗口满时编码线程阻塞，空出来后继续，
     * 既不让发送节流阻塞编码器的 drain，也不让帧无限堆在 SDK 队列里。
     */
    @Volatile
    private var cameraFramePermits = Semaphore(MAX_IN_FLIGHT_CAMERA_FRAME_COUNT)

    /**
     * 摄像头画面的显示效果（fill / center / center_crop）
     */
    @Volatile
    private var cameraDisplayEffect: String = FFmpegUtil.EFFECT_CENTER_CROP

    /**
     * JPEG文件读取/拆分线程，避免在主线程做文件IO
     */
    private val sendExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "PushStreamingSendThread")
    }

    private var processVideoToJpegParam: FFmpegUtil.ProcessVideoToJpegParam? = null
    private var convertMp4Param: FFmpegUtil.ConvertMp4Param? = null

    @Volatile
    private var jpegFiles: List<File> = emptyList()

    @Volatile
    private var jpegIndex = 0

    @Volatile
    private var lastJpegHeader: ByteArray? = null

    fun isStreamPushing(): Boolean {
        val stateResult = streamingStateMLD.value
        return stateResult != null &&
                stateResult.state != StreamingConstant.STATE_TRANSMISSION_STOP
    }

    fun getLocalDeviceInfo(): LocalDeviceInfo? {
        return streamingTransfer.getPeripheralInfos()
            .firstOrNull { it.type == Constants.DEVICE_TYPE_LOCAL } as? LocalDeviceInfo
    }

    fun readVideoFiles(): Array<File> {
        val dirPath = FileUtil.createFilePath(
            getContext(), HomeConstant.DIR_STREAMING, HomeConstant.DIR_VIDEO
        )
        val dir = File(dirPath)
        if (!dir.exists()) return emptyArray()
        if (dir.isFile) return arrayOf(dir)
        val files = dir.listFiles { file ->
            file.isFile && (file.name.lowercase(Locale.ENGLISH).endsWith(".mp4") ||
                    file.name.lowercase(Locale.ENGLISH).endsWith(".avi"))
        } ?: return emptyArray()
        return files.sortedBy { it.name }.toTypedArray()
    }

    fun startPushStreaming(
        video: File,
        codec: Int,
        displayEffect: String,
        yuvFormat: String,
        quality: Int
    ) {
        if (isStreamPushing()) {
            JL_Log.d(tag, "startPushStreaming", "Pushing streaming media.")
            return
        }
        isCancelled.set(false)
        frameSeq.set(0)
        streamingStateMLD.postValue(
            StateResult(
                StreamingConstant.OP_START_STREAMING_TRANSFER,
                StreamingConstant.STATE_PROCESSING_VIDEO,
                ErrorCode.ERR_NONE,
                ""
            )
        )
        JL_Log.d(
            tag, "startPushStreaming",
            "file path : ${video.path},\ncodec : ${Constants.printVideoType(codec)}, " +
                    "displayEffect : $displayEffect,\nyuvFormat : $yuvFormat, quality : $quality"
        )
        FFmpegUtil.getVideoInfo(video.absolutePath, object : FFmpegUtil.OnResultCallback<VideoInfo> {
            override fun onSuccess(result: VideoInfo) {
                startStreamingTransfer(result, codec, displayEffect, yuvFormat, quality)
            }

            override fun onError(error: BaseError) {
                finishWithError("getVideoInfo", error)
            }
        })
    }

    fun stopPushStreaming() {
        JL_Log.i(tag, "stopPushStreaming", "user call.")
        if (!isStreamPushing()) return
        isCancelled.set(true)
        FFmpegUtil.cancelAllSessions()
        cleanupTempFiles()
        postStopState(ErrorCode.ERR_NONE, ErrorCode.code2Msg(ErrorCode.ERR_NONE))
        stopTransferInternal()
    }

    /**
     * 摄像头是否正在推流
     */
    fun isCameraStreaming(): Boolean = isPushingCamera

    /**
     * 获取摄像头推流的编码尺寸（设备 videoCfg）
     *
     * CameraX 的 ImageAnalysis 应直接按该尺寸出图。此前固定 640x480 分析、再逐帧居中裁剪缩放到
     * 编码尺寸，多出来的大图拷贝与缩放会把单帧处理耗时推到 60ms 量级，15 fps 被压到 8 fps 左右。
     *
     * @return 编码目标尺寸
     */
    fun getCameraTargetSize(): Size = Size(cameraWidth, cameraHeight)

    /**
     * 开始推送摄像头画面
     *
     * 与文件推送共用同一条流媒体传输链路，区别是不做文件转码：摄像头帧由
     * [H264MediaCodecEncoder] 实时编码后直接下发。分辨率/帧率取设备 videoCfg，
     * 码率取质量等级对应的目标码率。
     *
     * @param quality       质量等级(18~35)
     * @param displayEffect 显示效果(fill / center / center_crop)
     */
    fun startCameraStreaming(quality: Int, displayEffect: String) {
        if (isCameraStarting || isPushingCamera || isStreamPushing()) {
            JL_Log.d(tag, "startCameraStreaming", "Pushing streaming media.")
            return
        }
        cameraDisplayEffect = displayEffect.ifEmpty { FFmpegUtil.EFFECT_CENTER_CROP }
        val videoCfg = obtainDeviceVideoCfg()
        // 摄像头按设备最大能力出图；这里不能用 clampStreamSize，否则 240x320 的兜底值会压过设备的 360x360
        val width = (videoCfg?.width?.takeIf { it > 0 } ?: DEFAULT_CAMERA_WIDTH) and 1.inv()
        val height = (videoCfg?.height?.takeIf { it > 0 } ?: DEFAULT_CAMERA_HEIGHT) and 1.inv()
        val fps = obtainDeviceFps()
        val bitrate = FFmpegUtil.getH264BitrateKbps(quality)
        isCameraStarting = true
        JL_Log.d(
            tag, "startCameraStreaming",
            "stream size : ${width}x$height, fps : $fps, bitrate : ${bitrate}k, " +
                    "quality : $quality, displayEffect : $cameraDisplayEffect"
        )
        val cameraParam = CameraParam(
            obtainSessionId(), StreamingConstant.PUSH_VIDEO_STREAMING_ID,
            Constants.VIDEO_TYPE_H264, fps, width, height
        )
        isCancelled.set(false)
        streamingTransfer.startStreamingTransfer(
            StreamingCtrlCmd.WAY_PUSH_DATA,
            listOf(cameraParam),
            object : OnRcspActionCallback<List<PeripheralResult>> {
                override fun onSuccess(
                    device: BluetoothDevice?,
                    message: List<PeripheralResult>?
                ) {
                    isCameraStarting = false
                    val result = message?.firstOrNull()
                    if (null == result) {
                        finishWithError(
                            "startCameraStreaming",
                            BaseError(ErrorCode.SUB_ERR_OP_FAILED)
                        )
                        return
                    }
                    val code = StreamingCtrlCmd.code2Error(result.code)
                    if (code != ErrorCode.ERR_NONE) {
                        finishWithError(
                            "startCameraStreaming",
                            BaseError(code, ErrorCode.code2Msg(code))
                        )
                        return
                    }
                    // 先置位再启动编码线程：编码循环以 isPushingCamera 作为运行条件，
                    // 晚置位会让刚启动的循环立刻退出
                    resetKeyFrameTrack()
                    startH264Dump()
                    isPushingCamera = true
                    startCameraEncoder(width, height, fps, bitrate)
                    frameSeq.set(0)
                    streamingStateMLD.postValue(
                        StateResult(
                            StreamingConstant.OP_START_STREAMING_TRANSFER,
                            StreamingConstant.STATE_TRANSMISSION_START,
                            ErrorCode.ERR_NONE,
                            "",
                            listOf(cameraParam)
                        )
                    )
                    JL_Log.i(tag, "startCameraStreaming", "Camera streaming started.")
                }

                override fun onError(device: BluetoothDevice?, error: BaseError?) {
                    isCameraStarting = false
                    finishWithError(
                        "startCameraStreaming",
                        error ?: BaseError(ErrorCode.SUB_ERR_OP_FAILED)
                    )
                }
            })
    }

    /**
     * 推送一帧摄像头画面（CameraX 分析线程回调）
     *
     * 只更新「最新帧槽」，不做编码和任何等待：真正的编码/下发由
     * [runCameraEncodeLoop] 在独立线程里按 SDK 发送完成的节奏推进。
     *
     * ⚠️ 这里不再按帧率丢帧：编码线程本身就是每 1000/fps 取一帧。如果相机侧再按
     * 15 fps 丢帧，帧率相位错开时槽在「发送完成」那一刻经常是空的，编码线程只能干等下一帧，
     * 反而把帧率从 15 fps 拉到 10 fps 左右。
     *
     * @param image            CameraX 图像（本方法内完成 YUV 拷贝，返回后调用方可 close）
     * @param rotationDegrees  画面需要旋转的角度
     * @param mirror           是否需要水平镜像（前置摄像头）
     * @param captureTimeNanos 图像传感器采集时刻（[android.media.Image.getTimestamp]），用于统计端到端延迟
     */
    fun pushCameraFrame(
        image: ImageProxy,
        rotationDegrees: Int,
        mirror: Boolean,
        captureTimeNanos: Long
    ) {
        if (!isPushingCamera || null == h264Encoder) return
        val reusable = synchronized(cameraFrameLock) { cameraFramePool.pollFirst() }
        // 拷贝在相机线程完成（约 1~3ms）；帧槽只由相机线程写入，拷贝不需要持锁
        val frame = YuvFrameProcessor.copyToI420(image, reusable)
        synchronized(cameraFrameLock) {
            var replaced: YuvFrameProcessor.I420Frame? = null
            pendingCameraFrame?.let { replaced = it.frame }
            pendingCameraFrame = CameraFrame(frame, rotationDegrees, mirror, captureTimeNanos)
            if (null != replaced && cameraFramePool.size < MAX_CAMERA_FRAME_POOL_SIZE) {
                cameraFramePool.addLast(replaced)
            }
        }
    }

    /**
     * 释放摄像头推流资源
     *
     * 停止推流、页面销毁时调用；编码器释放后，CameraX 再送帧也不会继续编码。
     */
    fun releaseCameraStreaming() {
        isPushingCamera = false
        isCameraStarting = false
        releaseCameraEncoder()
    }

    private fun startStreamingTransfer(
        videoInfo: VideoInfo,
        codec: Int,
        displayEffect: String,
        yuvFormat: String,
        quality: Int
    ) {
        if (videoInfo.width <= 0 || videoInfo.height <= 0) {
            finishWithError(
                "startStreamingTransfer",
                BaseError(
                    ErrorCode.SUB_ERR_PARAMETER,
                    "Invalid video resolution : ${videoInfo.width}x${videoInfo.height}"
                )
            )
            return
        }
        val (width, height, fps) = resolvePushParam(videoInfo)
        JL_Log.d(
            tag, "startStreamingTransfer",
            "video : ${videoInfo.width}x${videoInfo.height}@${videoInfo.fps}, push : ${width}x$height@$fps"
        )
        val cameraParam = CameraParam(
            obtainSessionId(), StreamingConstant.PUSH_VIDEO_STREAMING_ID,
            codec, fps, width, height
        )
        streamingTransfer.startStreamingTransfer(
            StreamingCtrlCmd.WAY_PUSH_DATA,
            listOf(cameraParam),
            object : OnRcspActionCallback<List<PeripheralResult>> {
                override fun onSuccess(
                    device: BluetoothDevice?,
                    message: List<PeripheralResult>?
                ) {
                    val result = message?.firstOrNull()
                    if (null == result) {
                        finishWithError(
                            "startStreamingTransfer",
                            BaseError(
                                ErrorCode.SUB_ERR_OP_FAILED,
                                "No result for starting push streaming."
                            )
                        )
                        return
                    }
                    val code = StreamingCtrlCmd.code2Error(result.code)
                    if (code != ErrorCode.ERR_NONE) {
                        finishWithError(
                            "startStreamingTransfer",
                            BaseError(code, ErrorCode.code2Msg(code))
                        )
                        return
                    }
                    handlePeripheralResult(
                        videoInfo, result, codec, displayEffect, yuvFormat, quality
                    )
                }

                override fun onError(device: BluetoothDevice?, error: BaseError?) {
                    finishWithError(
                        "startStreamingTransfer",
                        error ?: BaseError(ErrorCode.SUB_ERR_OP_FAILED)
                    )
                }
            })
    }

    /**
     * 计算实际推送参数
     *
     * 设备会按本机上报的 [LocalDeviceInfo.VideoConfiguration] 校验开始传输的参数，超出范围直接
     * 返回 ERR_INVALID_PARAM（实测请求 1920x1080@30、设备能力 360x360@15 时推流启动失败）。
     * 源视频比设备小时保持原尺寸，不做无意义上采样。
     *
     * @return 依次为 宽度、高度、帧率
     */
    private fun resolvePushParam(videoInfo: VideoInfo): Triple<Int, Int, Int> {
        val videoCfg = obtainDeviceVideoCfg()
        val width = clampStreamSize(videoInfo.width, videoCfg?.width ?: 0)
        val height = clampStreamSize(videoInfo.height, videoCfg?.height ?: 0)
        val fps = obtainStreamFps(videoInfo.fps.roundToInt())
        return Triple(width, height, fps)
    }

    /**
     * 获取设备上报的视频能力
     */
    private fun obtainDeviceVideoCfg(): LocalDeviceInfo.VideoConfiguration? =
        getLocalDeviceInfo()?.videoCfg

    /**
     * 获取设备上报的视频帧率，未上报时使用默认值
     */
    private fun obtainDeviceFps(): Int {
        val fps = obtainDeviceVideoCfg()?.fps ?: 0
        return if (fps > 0) fps else DEFAULT_STREAM_FPS
    }

    /**
     * 计算推流帧率
     *
     * 源视频帧率可能高于设备解码能力（实测 360x360 视频 30 fps、设备上报 15 fps）。
     * 按源帧率转码后，SDK 还会按协商帧率再节流一次，多编码的帧只能堆在发送队列里，
     * 推流总时长会被拉长到源视频的数倍。这里取源帧率与设备帧率的较小值。
     */
    private fun obtainStreamFps(sourceFps: Int): Int {
        val deviceFps = obtainDeviceFps()
        return if (sourceFps > 0) min(sourceFps, deviceFps) else deviceFps
    }

    /**
     * 按设备能力限制推流尺寸
     *
     * 设备上报的是解码/显示上限，源视频超过时按上限缩放（配合 center_crop 铺满屏幕）；
     * 源视频比设备小时保持原尺寸，避免白白增加帧体积。
     */
    private fun clampStreamSize(sourceSize: Int, deviceSize: Int): Int {
        if (sourceSize <= 0) return if (deviceSize > 0) deviceSize else 0
        if (deviceSize <= 0) return sourceSize
        return min(sourceSize, deviceSize)
    }

    private fun handlePeripheralResult(
        videoInfo: VideoInfo,
        peripheralResult: PeripheralResult,
        codec: Int,
        displayEffect: String,
        yuvFormat: String,
        quality: Int
    ) {
        if (isCancelled.get()) return
        val inputFilePath = videoInfo.filePath
        val fileName = File(inputFilePath).name
        val fileNameNoSuffix = FileUtil.getNameNoSuffix(fileName)
        val tempDirPath = FileUtil.createFilePath(
            getContext(), HomeConstant.DIR_STREAMING, HomeConstant.DIR_TEMP
        )
        val (pushWidth, pushHeight, pushFps) = resolvePushParam(videoInfo)
        var width = pushWidth
        var height = pushHeight
        var fps = pushFps
        if (peripheralResult is CameraResult) {
            if (peripheralResult.width > 0) width = peripheralResult.width
            if (peripheralResult.height > 0) height = peripheralResult.height
            if (peripheralResult.fps > 0) fps = peripheralResult.fps
        }
        // 协商结果仍可能高于设备能力（如源视频 1080p、设备 360x360；源视频 30 fps、设备 15 fps）：
        // 不按设备上限收口的话，单帧体积和发送队列都会失控，把 20 秒的视频推成 60 秒以上。
        val videoCfg = obtainDeviceVideoCfg()
        width = clampStreamSize(width, videoCfg?.width ?: 0)
        height = clampStreamSize(height, videoCfg?.height ?: 0)
        fps = obtainStreamFps(fps)
        JL_Log.d(tag, "handlePeripheralResult", "stream size : ${width}x$height, fps : $fps")
        if (codec == Constants.VIDEO_TYPE_H264) {
            val outMp4Path = "$tempDirPath${File.separator}$fileNameNoSuffix.mp4"
            val param = FFmpegUtil.ConvertMp4Param(
                inputFilePath, outMp4Path, width, height, fps, displayEffect, quality
            )
            convertMp4Param = param
            resetKeyFrameTrack()
            startH264Dump()
            frameSeq.set(0)
            FFmpegUtil.processVideoToH264(param, object : FFmpegUtil.OnH264StreamCallback {
                override fun onTranscodeStart() {}

                override fun onH264Data(data: ByteArray, isKeyFrame: Boolean) {
                    handleH264Stream(data, isKeyFrame)
                }

                override fun onTranscodeEnd(
                    filePath: String, resultCode: Int, message: String
                ) {
                    if (isCancelled.get()) return
                    if (resultCode == ErrorCode.ERR_NONE) {
                        finishSuccess()
                    } else {
                        finishWithError(
                            "processVideoToH264",
                            BaseError(resultCode, message)
                        )
                    }
                }
            })
        } else {
            val outAviPath = "$tempDirPath${File.separator}$fileNameNoSuffix.avi"
            val outJpegDirPath = "$tempDirPath${File.separator}$fileNameNoSuffix"
            val param = FFmpegUtil.ProcessVideoToJpegParam(
                inputFilePath, outAviPath, outJpegDirPath, "frame_%04d.jpg",
                width, height, fps, yuvFormat, quality, displayEffect
            )
            processVideoToJpegParam = param
            FFmpegUtil.processVideoToJpeg(param, object :
                FFmpegUtil.OnResultCallback<FFmpegUtil.ProcessVideoToJpegParam> {
                override fun onSuccess(result: FFmpegUtil.ProcessVideoToJpegParam) {
                    if (isCancelled.get()) return
                    prepareJpegFiles(result)
                }

                override fun onError(error: BaseError) {
                    finishWithError("processVideoToJpeg", error)
                }
            })
        }
    }

    private fun handleH264Stream(data: ByteArray, isKeyFrame: Boolean) {
        if (data.isEmpty()) {
            JL_Log.w(tag, "handleH264Stream", "Missing H264 Streaming data.")
            return
        }
        if (isCancelled.get()) return
        // 文件推流丢失 I 帧后，后续 P 帧设备端无法解码，丢弃到下一个 I 帧为止；
        // 摄像头实时流走补 I 帧的路径，不进入这里的丢弃状态
        if (isDiscardUntilKeyFrame && !isPushingCamera) {
            if (!isKeyFrame) {
                JL_Log.d(tag, "handleH264Stream", "key frame lost, drop p frame.")
                return
            }
            isDiscardUntilKeyFrame = false
            JL_Log.i(tag, "handleH264Stream", "key frame received, resume pushing.")
        }
        val param = currentPeripheralParam() ?: run {
            JL_Log.w(tag, "handleH264Stream", "The streaming media push process has been terminated.")
            return
        }
        val seq = frameSeq.getAndIncrement()
        val frameData = buildFrameData(param, StreamingData.DATA_TYPE_FRAME, data, seq)
        // 先登记再提交：设备端的丢帧上报是异步的，提交后再登记可能漏掉刚发出的 IDR
        if (isKeyFrame) recordSentKeyFrameSeq(seq)
        // 落盘的是最终提交给 SDK 的码流（关键帧已补齐 SPS/PPS），可据此判断 APP 输出是否完整
        writeH264Dump(data)
        JL_Log.d(tag, "handleH264Stream", "isKeyFrame : $isKeyFrame, seq : $seq, frameSize : ${data.size}")
        if (isPushingCamera) {
            // 实时流不能等单帧发送完成：等待期间编码器没有输入、输出也取不走，
            // 实测一次 drain 会吐出 2~4 帧（编码器内滞留 1~3 帧）。改由在途帧窗口控速。
            writeFrameDataAsync(frameData)
        } else {
            // 文件推流：FFmpeg 转码线程会瞬间产出整段视频的帧，必须等上一帧发送完成再继续
            val isSent = writeFrameDataAndWait(frameData)
            // 发送失败/超时的 I 帧设备端同样解码不了，按「I 帧丢失」处理
            if (!isSent && isKeyFrame) {
                handleKeyFrameLost("send failed, seq : $seq")
            }
        }
    }

    /**
     * 异步提交一帧（摄像头实时流），受在途帧窗口约束
     *
     * 与 [writeFrameDataAndWait] 的区别：不等「本帧发送完成」，只在窗口满时阻塞。编码线程因此
     * 可以持续 drain 编码器，输出帧不会因为发送节流滞留在编码器里；同时在途帧数被限制在
     * [MAX_IN_FLIGHT_CAMERA_FRAME_COUNT]，不会堆满 SDK 队列。
     *
     * @param frameData 帧数据
     */
    private fun writeFrameDataAsync(frameData: FrameData) {
        val permits = cameraFramePermits
        try {
            if (!permits.tryAcquire(IN_FLIGHT_WAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                JL_Log.w(
                    tag, "writeFrameDataAsync",
                    "wait in-flight window timeout, drop frame. seq : ${frameData.seq}"
                )
                if (isSentKeyFrame(frameData.seq)) {
                    handleKeyFrameLost("drop by window timeout, seq : ${frameData.seq}")
                }
                return
            }
        } catch (e: InterruptedException) {
            JL_Log.d(tag, "writeFrameDataAsync", "wait in-flight window interrupted. seq : ${frameData.seq}")
            Thread.currentThread().interrupt()
            return
        }
        streamingTransfer.writeFrameData(
            frameData,
            object : OnRcspActionCallback<Boolean> {
                override fun onSuccess(device: BluetoothDevice?, message: Boolean?) {
                    permits.release()
                }

                override fun onError(device: BluetoothDevice?, error: BaseError?) {
                    permits.release()
                    reportFrameLost(frameData, error)
                    // I 帧发送失败时设备端同样解码不了，走补 I 帧路径
                    if (isSentKeyFrame(frameData.seq)) {
                        handleKeyFrameLost("send failed, seq : ${frameData.seq}")
                    }
                }
            })
    }

    /**
     * 提交一帧并等待 SDK 回调结果（文件推流背压）
     *
     * 文件转码会一次性产出整段视频的帧，而 SDK 发送队列容量有限，灌满后直接丢帧且不重投。
     * 这里等「本帧发送完成」的回调再返回，让转码线程跟着发送线程走：队列里最多一帧，
     * 既不会溢出，速率也由 SDK 自己的 1000/fps 节流决定。
     *
     * @param frameData 帧数据
     * @return true 表示该帧发送成功
     */
    private fun writeFrameDataAndWait(frameData: FrameData): Boolean {
        val seq = frameData.seq
        val latch = CountDownLatch(1)
        var isSuccess = false
        var writeError: BaseError? = null
        streamingTransfer.writeFrameData(
            frameData,
            object : OnRcspActionCallback<Boolean> {
                override fun onSuccess(device: BluetoothDevice?, message: Boolean?) {
                    isSuccess = true
                    latch.countDown()
                }

                override fun onError(device: BluetoothDevice?, error: BaseError?) {
                    writeError = error
                    latch.countDown()
                }
            })
        val completed = try {
            latch.await(WRITE_FRAME_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            JL_Log.w(tag, "writeFrameDataAndWait", "wait frame result interrupted. seq=$seq")
            return false
        }
        if (!completed) {
            JL_Log.w(tag, "writeFrameDataAndWait", "wait frame result timeout. seq=$seq")
            reportFrameLost(frameData, null)
            return false
        }
        if (!isSuccess) {
            reportFrameLost(frameData, writeError)
        }
        return isSuccess
    }

    /**
     * 上报丢帧状态
     */
    private fun reportFrameLost(frameData: FrameData, error: BaseError?) {
        val frameError = FrameError()
            .setFrameData(frameData)
            .setReason(error?.code ?: ErrorCode.SUB_ERR_OP_FAILED)
        streamingStateMLD.postValue(
            StateResult(
                StreamingConstant.OP_START_STREAMING_TRANSFER,
                StreamingConstant.STATE_FRAME_LOST,
                OnStreamingStateCallback.REASON_SDK,
                "",
                frameError
            )
        )
    }

    /**
     * 记录已发送 I 帧的 seq，只保留最近 [MAX_TRACKED_KEY_FRAME_COUNT] 个
     */
    private fun recordSentKeyFrameSeq(seq: Int) {
        synchronized(keyFrameLock) {
            sentKeyFrameSeqSet.add(seq)
            while (sentKeyFrameSeqSet.size > MAX_TRACKED_KEY_FRAME_COUNT) {
                val oldest = sentKeyFrameSeqSet.iterator().next()
                sentKeyFrameSeqSet.remove(oldest)
            }
        }
    }

    /**
     * 指定 seq 是否为最近发送的 I 帧
     */
    private fun isSentKeyFrame(seq: Int): Boolean =
        synchronized(keyFrameLock) { sentKeyFrameSeqSet.contains(seq) }

    /**
     * 重置 I 帧记录与丢帧等待状态（每次开始推流时调用）
     */
    private fun resetKeyFrameTrack() {
        synchronized(keyFrameLock) { sentKeyFrameSeqSet.clear() }
        isDiscardUntilKeyFrame = false
    }

    /**
     * 处理 I 帧丢失
     *
     * 实时流：请求编码器立即补一个 IDR，后续画面才能恢复；
     * 文件推流：等待中的 P 帧都依赖丢失的 IDR，全部丢弃，直到转码流的下一个 I 帧。
     *
     * @param source 丢失来源描述（设备上报 seq / 本端发送失败 seq）
     */
    private fun handleKeyFrameLost(source: String) {
        if (isPushingCamera) {
            h264Encoder?.requestKeyFrame()
            JL_Log.w(tag, "handleKeyFrameLost", "key frame lost($source), request new IDR.")
            return
        }
        isDiscardUntilKeyFrame = true
        JL_Log.w(
            tag, "handleKeyFrameLost",
            "key frame lost($source), drop p frames until next key frame."
        )
    }

    /**
     * 开始 H264 码流落盘
     *
     * 每次推流会话一个文件，文件名带开始时刻，便于和设备端现象对齐。
     */
    private fun startH264Dump() {
        if (!IS_DUMP_H264_STREAM) return
        stopH264Dump()
        val dirPath = FileUtil.createFilePath(
            getContext(), HomeConstant.DIR_STREAMING, DUMP_DIR_NAME
        )
        val fileName = "dump_" + SimpleDateFormat(
            "yyyyMMdd_HHmmss", Locale.ENGLISH
        ).format(Date()) + ".h264"
        val file = File(dirPath, fileName)
        try {
            val stream = FileOutputStream(file, false)
            synchronized(dumpLock) {
                h264DumpStream = stream
                h264DumpPath = file.absolutePath
            }
            JL_Log.i(tag, "startH264Dump", "dump file : ${file.absolutePath}")
        } catch (e: IOException) {
            JL_Log.e(tag, "startH264Dump", "create dump file failed. ${e.message}")
        }
    }

    /**
     * 结束 H264 码流落盘
     */
    private fun stopH264Dump() {
        val stream: FileOutputStream?
        val path: String?
        synchronized(dumpLock) {
            stream = h264DumpStream
            path = h264DumpPath
            h264DumpStream = null
            h264DumpPath = null
        }
        if (null == stream) return
        try {
            stream.close()
            JL_Log.i(tag, "stopH264Dump", "dump file : $path")
        } catch (e: IOException) {
            JL_Log.e(tag, "stopH264Dump", "close dump file failed. ${e.message}")
        }
    }

    /**
     * 写入一帧码流（Annex-B，含关键帧的 SPS/PPS）
     */
    private fun writeH264Dump(data: ByteArray) {
        if (!IS_DUMP_H264_STREAM) return
        synchronized(dumpLock) {
            val stream = h264DumpStream ?: return
            try {
                stream.write(data)
            } catch (e: IOException) {
                JL_Log.e(tag, "writeH264Dump", "write dump file failed. ${e.message}")
            }
        }
    }

    /**
     * 启动摄像头实时编码器
     */
    private fun startCameraEncoder(width: Int, height: Int, fps: Int, bitrate: Int) {
        releaseCameraEncoder()
        cameraWidth = width
        cameraHeight = height
        cameraFps = max(1, fps)
        val encoder = H264MediaCodecEncoder()
        h264Encoder = encoder
        encoder.start(
            width, height, bitrate, cameraFps,
            object : H264MediaCodecEncoder.OnH264EncodedListener {
                override fun onH264Frame(data: ByteArray, isKeyFrame: Boolean) {
                    handleH264Stream(data, isKeyFrame)
                }
            })
        // 每次开始推流重建窗口：上一次会话若有回调丢失，许可数可能不准，不能沿用
        cameraFramePermits = Semaphore(MAX_IN_FLIGHT_CAMERA_FRAME_COUNT)
        // 编码/下发放在独立线程：相机分析线程只更新最新帧，不能被 SDK 发送耗时拖慢
        cameraEncodeExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "CameraEncodeThread")
        }
        startCameraEncodeLoop()
        JL_Log.i(
            tag, "startCameraEncoder",
            "encoder started. ${cameraWidth}x$cameraHeight, $cameraFps fps, ${bitrate}k"
        )
    }

    /**
     * 启动摄像头编码循环
     */
    private fun startCameraEncodeLoop() {
        cameraEncodeExecutor?.execute { runCameraEncodeLoop() }
    }

    /**
     * 摄像头编码循环：持续取最新帧编码下发
     *
     * 相机线程只更新最新帧，不受发送耗时影响；编码线程每轮取槽里最新的一张编码。
     * 发送节奏由 [writeFrameDataAsync] 的在途帧窗口控制：窗口满时短暂阻塞，空出来后立即继续。
     * 这样编码器不会因为等单帧发送而停止 drain（旧实现一次吐出 2~4 帧、滞留 1~3 帧 ≈ 66~200ms），
     * 也不会把帧无限堆进 SDK 队列。
     */
    private fun runCameraEncodeLoop() {
        JL_Log.d(tag, "runCameraEncodeLoop", "Camera encode loop started.")
        while (isPushingCamera && !Thread.currentThread().isInterrupted) {
            val frame = takeLatestCameraFrame()
            if (null == frame) {
                try {
                    Thread.sleep(CAMERA_FRAME_IDLE_WAIT_MS)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
                continue
            }
            try {
                encodeCameraFrame(frame)
            } catch (e: Exception) {
                if (!isPushingCamera) {
                    JL_Log.d(tag, "runCameraEncodeLoop", "encoder released, stop encode loop.")
                    break
                }
                JL_Log.e(tag, "runCameraEncodeLoop", "encode camera frame failed. $e")
            } finally {
                recycleCameraFrame(frame.frame)
            }
        }
        JL_Log.d(tag, "runCameraEncodeLoop", "Camera encode loop stopped.")
    }

    /**
     * 从最新帧槽取走一帧（I420 数据所有权随之转移给调用方）
     */
    private fun takeLatestCameraFrame(): CameraFrame? = synchronized(cameraFrameLock) {
        val frame = pendingCameraFrame
        pendingCameraFrame = null
        frame
    }

    /**
     * 编码并下发一帧摄像头画面
     *
     * 由 [YuvFrameProcessor] 在 YUV 平面上完成旋转/镜像/裁剪缩放，直接交给
     * [H264MediaCodecEncoder.encodeYuv]；实时流只在在途帧窗口满时阻塞，不会等单帧发送完成，
     * 编码器 pipeline 得以持续输出。
     */
    private fun encodeCameraFrame(frame: CameraFrame) {
        val encoder = h264Encoder ?: return
        cameraYuvBuffer = YuvFrameProcessor.transformToEncoderYuv(
            frame.frame, frame.rotationDegrees, frame.mirror,
            cameraWidth, cameraHeight, cameraDisplayEffect,
            encoder.isSemiPlanarColorFormat(), cameraYuvBuffer
        )
        encoder.encodeYuv(cameraYuvBuffer!!, frame.captureTimeNanos)
    }

    /**
     * 归还 I420 帧到复用池
     */
    private fun recycleCameraFrame(frame: YuvFrameProcessor.I420Frame?) {
        if (null == frame) return
        synchronized(cameraFrameLock) {
            if (cameraFramePool.size < MAX_CAMERA_FRAME_POOL_SIZE) {
                cameraFramePool.addLast(frame)
            }
        }
    }

    /**
     * 释放摄像头编码器与编码线程
     */
    private fun releaseCameraEncoder() {
        // 先停编码线程：shutdownNow 会中断正在等待 SDK 回调的 await，
        // 让循环尽快退出，再释放编码器
        val executor = cameraEncodeExecutor
        cameraEncodeExecutor = null
        executor?.shutdownNow()
        // 清空最新帧槽与复用池，I420 字节数组交给 GC
        takeLatestCameraFrame()
        synchronized(cameraFrameLock) { cameraFramePool.clear() }
        cameraYuvBuffer = null
        val encoder = h264Encoder
        h264Encoder = null
        encoder?.release()
    }

    private fun prepareJpegFiles(param: FFmpegUtil.ProcessVideoToJpegParam) {
        val dir = File(param.outputDirPath)
        if (!dir.exists() || dir.isFile) {
            finishWithError(
                "prepareJpegFiles",
                BaseError(
                    ErrorCode.SUB_ERR_PARAMETER,
                    "Invalid jpeg folder. ${param.outputDirPath}"
                )
            )
            return
        }
        val files = dir.listFiles { file -> file.isFile && file.name.endsWith(".jpg") }
            ?.sortedBy { it.name }
        if (files.isNullOrEmpty()) {
            finishWithError(
                "prepareJpegFiles",
                BaseError(
                    ErrorCode.SUB_ERR_NOT_FOUND_DATA,
                    "Not found jpeg. ${param.outputDirPath}"
                )
            )
            return
        }
        jpegFiles = files
        jpegIndex = 0
        lastJpegHeader = null
        sendExecutor.execute { sendNextJpeg() }
    }

    private fun sendNextJpeg() {
        if (isCancelled.get()) return
        if (jpegIndex >= jpegFiles.size) {
            finishSuccess()
            return
        }
        val file = jpegFiles[jpegIndex]
        try {
            val param = currentPeripheralParam() ?: run {
                JL_Log.w(tag, "sendNextJpeg", "The streaming media push process has been terminated.")
                return
            }
            val tasks = ArrayList<FrameData>()
            if (IS_SPLIT_JPEG) {
                val jpegData = JpegProcessor.splitJpeg(file)
                val header = jpegData.headerData
                if (header.isNotEmpty() &&
                    (lastJpegHeader == null || !header.contentEquals(lastJpegHeader))
                ) {
                    lastJpegHeader = header
                    tasks.add(
                        buildFrameData(
                            param, StreamingData.DATA_TYPE_HEAD, header,
                            frameSeq.getAndIncrement()
                        )
                    )
                }
                if (jpegData.imageData.isNotEmpty()) {
                    tasks.add(
                        buildFrameData(
                            param, StreamingData.DATA_TYPE_RAW, jpegData.imageData,
                            frameSeq.getAndIncrement()
                        )
                    )
                }
            } else {
                val data = JpegProcessor.readAllBytes(file)
                tasks.add(
                    buildFrameData(
                        param, StreamingData.DATA_TYPE_FRAME, data,
                        frameSeq.getAndIncrement()
                    )
                )
            }
            if (tasks.isEmpty()) {
                jpegIndex++
                sendNextJpeg()
                return
            }
            sendJpegTasks(tasks, 0)
        } catch (e: Exception) {
            finishWithError(
                "sendNextJpeg",
                BaseError(
                    ErrorCode.SUB_ERR_IO_EXCEPTION,
                    "JPEG sequence processing failed. ${e.message}"
                )
            )
        }
    }

    private fun sendJpegTasks(tasks: List<FrameData>, index: Int) {
        if (isCancelled.get()) return
        if (index >= tasks.size) {
            sendExecutor.execute {
                jpegIndex++
                sendNextJpeg()
            }
            return
        }
        streamingTransfer.writeFrameData(
            tasks[index],
            object : OnRcspActionCallback<Boolean> {
                override fun onSuccess(device: BluetoothDevice?, message: Boolean?) {
                    sendJpegTasks(tasks, index + 1)
                }

                override fun onError(device: BluetoothDevice?, error: BaseError?) {
                    // 单帧发送失败只上报丢帧，继续发送后续帧：与 H264 链路的容错保持一致
                    reportFrameLost(tasks[index], error)
                    sendJpegTasks(tasks, index + 1)
                }
            })
    }

    private fun buildFrameData(
        param: PeripheralParam, dataType: Int, data: ByteArray, seq: Int
    ): FrameData {
        return FrameData()
            .setPeripheral(param)
            .setDataType(dataType)
            .setSeq(seq)
            .setFrameSize(data.size)
            .setTimestamp(System.currentTimeMillis())
            .setData(data)
            .setCrc(CryptoUtil.CRC16(data, 0.toShort()))
    }

    private fun currentPeripheralParam(): PeripheralParam? =
        streamingTransfer.getPeripheralParams(null).firstOrNull()

    private fun finishSuccess() {
        if (isCancelled.get()) return
        cleanupTempFiles()
        postStopState(ErrorCode.ERR_NONE, "Push streaming success.")
        stopTransferInternal()
    }

    private fun finishWithError(method: String, error: BaseError) {
        if (!isCancelled.compareAndSet(false, true)) return
        JL_Log.e(tag, "finishWithError", "($method) ---> code : ${Integer.toHexString(error.subCode)}, ${error.message}")
        FFmpegUtil.cancelAllSessions()
        cleanupTempFiles()
        postStopState(error.subCode, error.message ?: "")
        stopTransferInternal()
    }

    private fun postStopState(code: Int, message: String) {
        streamingStateMLD.postValue(
            StateResult(
                StreamingConstant.OP_START_STREAMING_TRANSFER,
                StreamingConstant.STATE_TRANSMISSION_STOP,
                code,
                message,
                null
            )
        )
    }

    private fun stopTransferInternal() {
        val params = streamingTransfer.getPeripheralParams(null)
        if (params.isEmpty()) return
        streamingTransfer.stopStreamingTransfer(
            params,
            object : OnRcspActionCallback<Boolean> {
                override fun onSuccess(device: BluetoothDevice?, message: Boolean?) {}
                override fun onError(device: BluetoothDevice?, error: BaseError?) {
                    JL_Log.w(tag, "stopTransferInternal", "Failed to stop. ${error?.message}")
                }
            })
    }

    private fun cleanupTempFiles() {
        // 所有停止路径都会走到这里：摄像头推流结束时必须复位标志并停掉编码器，
        // 否则 isPushingCamera 一直为 true，再次点「开始传输」会被直接忽略
        releaseCameraStreaming()
        stopH264Dump()
        resetKeyFrameTrack()
        processVideoToJpegParam?.let { param ->
            FileUtil.deleteFile(File(param.outputAviPath))
            FileUtil.deleteFile(File(param.outputDirPath))
        }
        processVideoToJpegParam = null
        convertMp4Param?.let { param ->
            FileUtil.deleteFile(File(param.outputMp4Path))
        }
        convertMp4Param = null
        jpegFiles = emptyList()
        jpegIndex = 0
        lastJpegHeader = null
    }

    override fun handleFrameLost(reason: Int, frameError: FrameError?) {
        // 只处理设备端上报的丢帧；丢的是 P 帧时设备端还能靠前一个 I 帧继续解码，无需干预
        if (reason != OnStreamingStateCallback.REASON_REMOTE) return
        val seq = frameError?.frameData?.seq ?: return
        if (!isSentKeyFrame(seq)) return
        if (isCancelled.get()) return
        handleKeyFrameLost("device report, seq : $seq")
    }

    override fun handleStreamingSppDisconnected() {
        if (isCancelled.get()) return
        JL_Log.w(tag, "handleStreamingSppDisconnected", "Streaming SPP disconnected.")
        finishWithError(
            "handleStreamingSppDisconnected",
            BaseError(
                ErrorCode.SUB_ERR_REMOTE_DEVICE_DISCONNECT,
                "Streaming SPP disconnected."
            )
        )
    }

    override fun handleStopTransfer(
        reason: Int,
        isFinish: Boolean,
        results: List<PeripheralResult>?
    ) {
        if (!isCancelled.get()) {
            // 设备主动停止或异常停止，终止本地转码
            isCancelled.set(true)
            FFmpegUtil.cancelAllSessions()
        }
        cleanupTempFiles()
    }

    override fun release() {
        isCancelled.set(true)
        FFmpegUtil.cancelAllSessions()
        sendExecutor.shutdownNow()
        cleanupTempFiles()
        super.release()
    }

    @Suppress("UNCHECKED_CAST")
    class Factory(private val device: BluetoothDevice) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return PushStreamingViewModel(device) as T
        }
    }

    /**
     * 摄像头帧快照：最新帧槽里保存的画面与朝向信息
     */
    private class CameraFrame(
        val frame: YuvFrameProcessor.I420Frame,
        val rotationDegrees: Int,
        val mirror: Boolean,
        /**
         * 图像传感器采集时刻（纳秒，与 System.nanoTime() 同源），用于统计端到端延迟
         */
        val captureTimeNanos: Long
    )
}
