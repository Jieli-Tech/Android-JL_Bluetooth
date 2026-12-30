package com.jieli.bt.sdk.ui.widget.stream

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.AttributeSet
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.jieli.bluetooth.bean.command.streaming.data.FrameData
import com.jieli.bluetooth.bean.command.streaming.transfer.CameraParam
import com.jieli.bluetooth.bean.command.streaming.transfer.MicParam
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.ui.widget.stream.audio.AudioStreamPlayer
import com.jieli.bt.sdk.ui.widget.stream.audio.OnAudioStreamCallback
import com.jieli.bt.sdk.ui.widget.stream.decoder.H264Decoder
import com.jieli.bt.sdk.ui.widget.stream.decoder.IStreamingDecoder
import com.jieli.bt.sdk.ui.widget.stream.decoder.JpegDecoder
import com.jieli.bt.sdk.ui.widget.stream.decoder.OnDecoderListener
import com.jieli.bt.sdk.ui.widget.stream.recorder.AviRecorder
import com.jieli.bt.sdk.ui.widget.stream.recorder.OnRecordListener
import com.jieli.bt.sdk.ui.widget.stream.tool.FrameRateInfo
import com.jieli.bt.sdk.ui.widget.stream.tool.StreamStatistics
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * MediaStreamView
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 媒体流播放控件
 */
class MediaStreamView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : SurfaceView(context, attrs, defStyleAttr), SurfaceHolder.Callback {

    companion object {
        private const val TAG = "MediaStreamView"
        private const val FRAME_RATE_CALLBACK_INTERVAL = 1000L

        /**
         * 视频/音频缓冲上限，避免无消费者时无限增长
         */
        private const val MAX_FRAME_BUFFER_SIZE = 60

        fun isJpegHeader(data: ByteArray?): Boolean {
            if (data == null || data.size < 2) return false
            return (data[0].toInt() and 0xFF) == 0xFF && (data[1].toInt() and 0xFF) == 0xD8
        }

        fun isH264Nalu(data: ByteArray?): Boolean {
            if (data == null || data.size < 4) return false
            val startCode = ((data[0].toInt() and 0xFF) shl 24) or
                    ((data[1].toInt() and 0xFF) shl 16) or
                    ((data[2].toInt() and 0xFF) shl 8) or
                    (data[3].toInt() and 0xFF)
            return startCode == 0x00000001
        }
    }

    interface OnFrameCallback {
        /**
         * 回调解码的图片(子线程)
         */
        fun onFrameDecoded(frame: FrameData, bitmap: Bitmap): Boolean

        /**
         * 回调解码错误(主线程)
         */
        fun onDecodeError(frame: FrameData?, code: Int, message: String)

        /**
         * 回调帧同步信息(主线程)
         */
        fun onFrameSync(videoTimestamp: Long, audioTimestamp: Long)

        /**
         * 回调帧率统计信息(主线程)
         */
        fun onFrameRateInfo(info: FrameRateInfo)

        /**
         * 回调播放模式切换信息(主线程)
         */
        fun onPlaybackModeChanged(mode: PlaybackMode)

        /**
         * 回调播放状态切换信息(主线程)
         */
        fun onStateChanged(state: PlaybackState)
    }

    enum class PlaybackMode {
        /**
         * 音视频同步模式
         */
        SYNC_MODE,

        /**
         * 非音视频同步模式
         */
        NO_SYNC_MODE
    }

    enum class PlaybackState(private val value: Int) {
        /**
         * 停止状态
         */
        STOPPED(0),

        /**
         * 准备状态/等待数据
         */
        PREPARING(1),

        /**
         * 播放状态
         */
        PLAYING(2),

        /**
         * 暂停状态
         */
        PAUSED(3);

        fun getValue(): Int = value

        companion object {
            fun getByValue(value: Int): PlaybackState? = values().firstOrNull { it.value == value }
        }
    }

    private val isRunning = AtomicBoolean(false)
    private val surfaceReady = AtomicBoolean(false)

    private val latestAudioTimestamp = AtomicLong(-1)
    private val latestVideoTimestamp = AtomicLong(-1)
    private val lastRenderTime = AtomicLong(-1)
    private val lastVideoTimestamp = AtomicLong(-1)

    private val isProcessingScheduled = AtomicBoolean(false)

    private val videoFrameBuffer = ArrayList<FrameData>()
    private val audioFrameBuffer = ArrayList<FrameData>()
    private val bufferLock = Any()

    private var renderThread: HandlerThread? = null
    private var renderHandler: Handler? = null
    private val uiHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var frameCallback: OnFrameCallback? = null

    private val audioPlayer = AudioStreamPlayer()
    private var aviRecorder: AviRecorder? = null

    private var viewWidth = 0
    private var viewHeight = 0

    private val videoFps = AtomicInteger(25)
    private val videoSyncThreshold = AtomicInteger(3)

    @Volatile
    private var currentMode = PlaybackMode.NO_SYNC_MODE

    @Volatile
    private var currentState = PlaybackState.STOPPED

    private var lastFrameRateCallbackTime = 0L

    /**
     * 是否显示统计数据
     */
    var isShowFrameRateInfo: Boolean = false

    @Volatile
    private var streamingDecoder: IStreamingDecoder? = null

    private val statistics = StreamStatistics()

    init {
        holder.addCallback(this)
        setZOrderOnTop(false)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady.set(true)
        startRendering()
        audioPlayer.start(object : OnAudioStreamCallback {
            override fun onStart() {}
            override fun onReceivedAudioStreaming(frameData: FrameData) {}
            override fun onStop(code: Int, message: String) {}
        })
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        viewWidth = width
        viewHeight = height
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady.set(false)
        stopRendering()
        audioPlayer.stop()
    }

    /**
     * 设置帧数据回调
     */
    fun setOnFrameCallback(callback: OnFrameCallback?) {
        frameCallback = callback
        runInMainThread {
            callback?.onPlaybackModeChanged(currentMode)
            callback?.onStateChanged(currentState)
        }
    }

    fun getPlaybackMode(): PlaybackMode = currentMode

    fun getPlaybackState(): PlaybackState = currentState

    fun getLatestAudioTimestamp(): Long = latestAudioTimestamp.get()

    fun getLatestVideoTimestamp(): Long = latestVideoTimestamp.get()

    fun getStatistics(): StreamStatistics = statistics

    /**
     * 处理通用帧数据
     */
    fun onFrameReceived(frame: FrameData?) {
        if (null == frame) return
        JL_Log.d(
            TAG, "onFrameReceived",
            "isVideoFrame : ${frame.isVideoFrame()}, isAudioFrame: ${frame.isAudioFrame()}, seq : ${frame.seq}"
        )
        updateStatistics(frame)
        if (frame.isVideoFrame()) {
            onVideoFrameReceived(frame)
        } else if (frame.isAudioFrame()) {
            onAudioFrameReceived(frame)
        }
    }

    /**
     * 重置同步状态和缓冲队列
     */
    fun resetSync() {
        uiHandler.removeCallbacksAndMessages(null)
        synchronized(bufferLock) {
            latestAudioTimestamp.set(-1)
            latestVideoTimestamp.set(-1)
            lastRenderTime.set(-1)
            lastVideoTimestamp.set(-1)
            videoFrameBuffer.clear()
            audioFrameBuffer.clear()
            switchPlaybackMode("resetSync", PlaybackMode.NO_SYNC_MODE)
            switchPlaybackState("resetSync", PlaybackState.STOPPED)
        }
        audioPlayer.reset()
        releaseStreamingDecoder()
        statistics.reset()
    }

    /**
     * 释放资源
     */
    fun release() {
        // 先断开回调，避免 reset 过程中再向 UI 派发状态
        frameCallback = null
        // 显式清空音视频缓冲、时间戳、统计、解码器与音频队列，
        // 不依赖 stopRendering() 的副作用，避免控件复用时残留上一路流的状态
        resetSync()
        stopRendering()
        releaseStreamingDecoder()
        audioPlayer.release()
        aviRecorder?.release()
        aviRecorder = null
    }

    fun isRecording(): Boolean = aviRecorder?.isRecording() == true

    fun getFrameCount(): Int = aviRecorder?.getFrameCount() ?: 0

    fun startRecording(listener: OnRecordListener): Boolean {
        val recorder = aviRecorder ?: AviRecorder(context).also { aviRecorder = it }
        return recorder.startRecording(listener)
    }

    fun stopRecording(): Boolean = aviRecorder?.stopRecording() == true

    private fun runInMainThread(runnable: () -> Unit) {
        if (Thread.currentThread() == Looper.getMainLooper().thread) {
            runnable()
        } else {
            uiHandler.post { runnable() }
        }
    }

    private fun callbackFrameDecoded(frameData: FrameData, bitmap: Bitmap): Boolean {
        return frameCallback?.onFrameDecoded(frameData, bitmap) ?: false
    }

    private fun callbackDecodeError(frameData: FrameData?, code: Int, message: String) {
        val callback = frameCallback ?: return
        runInMainThread { callback.onDecodeError(frameData, code, message) }
    }

    private fun callbackFrameSync(syncVideoTs: Long, syncAudioTs: Long) {
        val callback = frameCallback ?: return
        runInMainThread { callback.onFrameSync(syncVideoTs, syncAudioTs) }
    }

    private fun switchPlaybackMode(method: String, mode: PlaybackMode) {
        if (currentMode == mode) return
        currentMode = mode
        JL_Log.d(TAG, "switchPlaybackMode", "($method) ---> Switching to $mode.")
        val callback = frameCallback ?: return
        runInMainThread { callback.onPlaybackModeChanged(mode) }
    }

    private fun switchPlaybackState(method: String, state: PlaybackState) {
        if (currentState == state) return
        currentState = state
        JL_Log.d(TAG, "switchPlaybackState", "($method) ---> Switching to $state.")
        val callback = frameCallback ?: return
        runInMainThread { callback.onStateChanged(state) }
    }

    private fun startRendering() {
        renderThread?.quitSafely()
        renderThread = HandlerThread("MediaRenderThread").also { it.start() }
        renderHandler = Handler(renderThread!!.looper)
        isRunning.set(true)
    }

    private fun stopRendering() {
        isRunning.set(false)
        renderThread?.quitSafely()
        renderThread = null
        renderHandler = null
        synchronized(bufferLock) {
            videoFrameBuffer.clear()
            audioFrameBuffer.clear()
        }
        isProcessingScheduled.set(false)
    }

    private fun updateStatistics(frame: FrameData) {
        val frameSize = frame.data?.size ?: 0
        val timestamp = frame.timestamp
        if (frame.isVideoFrame()) {
            statistics.recordVideoFrame(frameSize, timestamp)
            val param = frame.peripheral
            if (param is CameraParam) {
                statistics.setVideoResolution(param.width, param.height)
                statistics.setVideoFps(param.fps)
            }
        } else if (frame.isAudioFrame()) {
            statistics.recordAudioFrame(frameSize, timestamp)
            val param = frame.peripheral
            if (param is MicParam) {
                statistics.setAudioSampleRate(param.sampleRate)
            }
        }
    }

    private fun onAudioFrameReceived(frame: FrameData) {
        if (!frame.isAudioFrame() || frame.data == null) return
        synchronized(bufferLock) {
            if (audioFrameBuffer.size >= MAX_FRAME_BUFFER_SIZE) {
                audioFrameBuffer.removeAt(0)
            }
            audioFrameBuffer.add(frame)
            latestAudioTimestamp.set(frame.timestamp)
        }
        triggerFrameProcessing()
    }

    private fun onVideoFrameReceived(frame: FrameData) {
        if (!frame.isVideoFrame() || frame.data == null) return
        if (!surfaceReady.get()) return
        if (null == streamingDecoder) {
            initStreamingDecoder(frame)
        }
        val decoder = streamingDecoder
        if (null == decoder) {
            callbackDecodeError(
                frame, ErrorCode.SUB_ERR_UNSUPPORTED_FUNCTION,
                "Unsupported encoding formats."
            )
            return
        }
        val param = frame.peripheral
        if (param is CameraParam) {
            val fps = param.fps
            videoFps.set(if (fps > 0) fps else 25)
            videoSyncThreshold.set(maxOf(fps / 3, 2))
        }
        statistics.recordFrameReceived()
        synchronized(bufferLock) {
            if (videoFrameBuffer.size >= MAX_FRAME_BUFFER_SIZE) {
                videoFrameBuffer.removeAt(0)
                statistics.recordFrameDropped(1)
            }
            videoFrameBuffer.add(frame)
            if (aviRecorder?.isRecording() == true) {
                aviRecorder?.writeFrameData(frame)
            }
        }
        triggerFrameProcessing()
    }

    private fun detectCodec(frame: FrameData): Int {
        val param = frame.peripheral
        if (param is CameraParam) {
            return param.codec
        }
        if (frame.isVideoFrame()) {
            val data = frame.data
            if (isJpegHeader(data)) {
                return Constants.VIDEO_TYPE_JPEG
            } else if (isH264Nalu(data)) {
                return Constants.VIDEO_TYPE_H264
            }
        }
        return -1
    }

    private fun initStreamingDecoder(frameData: FrameData) {
        val codec = detectCodec(frameData)
        JL_Log.i(TAG, "initDecoder", "Initialize decoder for codec: $codec")
        statistics.setCurrentCodec(codec)
        streamingDecoder = when (codec) {
            Constants.VIDEO_TYPE_JPEG -> JpegDecoder()
            Constants.VIDEO_TYPE_H264 -> H264Decoder()
            else -> null
        }
        val decoder = streamingDecoder
        if (null == decoder) {
            JL_Log.e(TAG, "initDecoder", "Unknown codec : $codec")
            return
        }
        decoder.setViewSize(viewWidth, viewHeight)
        decoder.start(object : OnDecoderListener {
            override fun onDecoderStart(codec: Int) {
                JL_Log.d(
                    TAG, "onDecoderStart",
                    "${Constants.printVideoType(codec)} Decoder started."
                )
            }

            override fun onFrameDecoded(frame: FrameData, bitmap: Bitmap): Boolean {
                val startTime = System.currentTimeMillis()
                val rendered = renderBitmap(frame, bitmap)
                statistics.setRenderTime((System.currentTimeMillis() - startTime).toInt())
                if (rendered) {
                    statistics.recordFrameRendered()
                }
                return callbackFrameDecoded(frame, bitmap)
            }

            override fun onDecodeError(frame: FrameData?, code: Int, message: String) {
                callbackDecodeError(frame, code, message)
            }

            override fun onDecoderStop(codec: Int, code: Int, message: String) {
                JL_Log.d(
                    TAG, "onDecoderStop",
                    "${Constants.printVideoType(codec)} Decoder stopped."
                )
            }
        })
    }

    private fun releaseStreamingDecoder() {
        streamingDecoder?.release()
        streamingDecoder = null
    }

    private fun triggerFrameProcessing() {
        if (!isRunning.get() || !surfaceReady.get()) return
        val handler = renderHandler ?: return
        if (isProcessingScheduled.compareAndSet(false, true)) {
            handler.post {
                try {
                    processFrame()
                } finally {
                    isProcessingScheduled.set(false)
                }
            }
        }
    }

    /**
     * 处理视频/音频帧
     */
    private fun processFrame() {
        if (!isRunning.get() || !surfaceReady.get()) return
        var hasVideo: Boolean
        synchronized(bufferLock) {
            hasVideo = videoFrameBuffer.isNotEmpty()
        }
        if (!hasVideo) {
            // 纯音频流：直接消费音频缓冲
            drainAudioBuffer()
            return
        }
        if (currentMode == PlaybackMode.SYNC_MODE) {
            val videoBufferSize: Int
            val syncThreshold: Int
            synchronized(bufferLock) {
                videoBufferSize = videoFrameBuffer.size
                syncThreshold = videoSyncThreshold.get()
            }
            if (videoBufferSize < syncThreshold) {
                switchPlaybackState("processFrame", PlaybackState.PREPARING)
            }
            processSyncWithAudio()
        } else {
            switchToNoSyncMode()
        }
    }

    /**
     * 无视频帧时消费音频缓冲
     */
    private fun drainAudioBuffer() {
        val frames = ArrayList<FrameData>()
        synchronized(bufferLock) {
            if (audioFrameBuffer.isEmpty()) return
            frames.addAll(audioFrameBuffer)
            audioFrameBuffer.clear()
        }
        frames.forEach { audioPlayer.onAudioFrameReceived(it) }
        switchPlaybackState("drainAudioBuffer", PlaybackState.PLAYING)
    }

    private fun switchToNoSyncMode() {
        switchPlaybackMode("switchToNoSyncMode", PlaybackMode.NO_SYNC_MODE)
        processNoSyncMode()
    }

    /**
     * 处理音视频同步模式
     */
    private fun processSyncWithAudio() {
        if (!isRunning.get() || !surfaceReady.get()) return
        var audioFrame: FrameData? = null
        var matchedFrames: List<FrameData>? = null
        var shouldSwitchToNoSync = false

        synchronized(bufferLock) {
            if (videoFrameBuffer.isEmpty()) return
            if (audioFrameBuffer.isEmpty()) {
                if (videoFrameBuffer.size >= videoSyncThreshold.get()) {
                    shouldSwitchToNoSync = true
                }
            } else {
                for (i in audioFrameBuffer.indices) {
                    val currentAudio = audioFrameBuffer[i]
                    val frames = findVideoFramesForAudio(currentAudio)
                    if (frames.isNotEmpty()) {
                        audioFrame = currentAudio
                        matchedFrames = frames
                        if (i > 0) {
                            audioFrameBuffer.subList(0, i).clear()
                            JL_Log.d(TAG, "processSyncWithAudio", "Cleared $i old audio frames")
                        }
                        val firstMatchIndex = videoFrameBuffer.indexOf(frames[0])
                        if (firstMatchIndex > 0) {
                            videoFrameBuffer.subList(0, firstMatchIndex).clear()
                            statistics.recordFrameDropped(firstMatchIndex)
                            JL_Log.d(
                                TAG, "processSyncWithAudio",
                                "Cleared $firstMatchIndex old video frames"
                            )
                        }
                        break
                    }
                }
                if (matchedFrames.isNullOrEmpty() &&
                    videoFrameBuffer.size >= videoSyncThreshold.get()
                ) {
                    shouldSwitchToNoSync = true
                }
            }
        }
        if (shouldSwitchToNoSync) {
            switchToNoSyncMode()
            return
        }
        val frames = matchedFrames
        val audio = audioFrame
        if (!frames.isNullOrEmpty() && audio != null) {
            playVideoFramesWithAudio(frames, audio)
        }
    }

    private fun calculateAudioDuration(audioFrame: FrameData): Long {
        val data = audioFrame.data ?: return 0
        var sampleRate = AudioStreamPlayer.SAMPLE_RATE
        val param = audioFrame.peripheral
        if (param is MicParam && param.sampleRate > 0) {
            sampleRate = param.sampleRate
        }
        val bytesPerSample = 2 * 1 // AUDIO_FORMAT(PCM_16BIT) * CHANNELS(mono)
        val samples = data.size / bytesPerSample
        return (samples * 1000.0 / sampleRate).toLong()
    }

    private fun findVideoFramesForAudio(audioFrame: FrameData): List<FrameData> {
        val audioTs = audioFrame.timestamp
        val endTs = audioTs + calculateAudioDuration(audioFrame)
        val matchedFrames = ArrayList<FrameData>()
        for (videoFrame in videoFrameBuffer) {
            val videoTs = videoFrame.timestamp
            if (videoTs > endTs) break
            if (videoTs >= audioTs) matchedFrames.add(videoFrame)
        }
        return matchedFrames
    }

    private fun playVideoFramesWithAudio(videoFrames: List<FrameData>, audioFrame: FrameData) {
        synchronized(bufferLock) {
            switchPlaybackMode("playVideoFramesWithAudio", PlaybackMode.SYNC_MODE)
            videoFrameBuffer.removeAll(videoFrames.toSet())
            audioFrameBuffer.remove(audioFrame)
            audioPlayer.onAudioFrameReceived(audioFrame)
        }
        if (videoFrames.isEmpty()) return
        val audioDuration = calculateAudioDuration(audioFrame)
        val frameInterval = if (videoFrames.size > 1) audioDuration / (videoFrames.size - 1) else 0
        callbackFrameSync(videoFrames[0].timestamp, audioFrame.timestamp)
        var interrupted = false
        for (i in videoFrames.indices) {
            if (i > 0 && frameInterval > 0) {
                try {
                    Thread.sleep(frameInterval)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    interrupted = true
                    break
                }
            }
            val frame = videoFrames[i]
            renderFrame(frame)
            lastVideoTimestamp.set(frame.timestamp)
            lastRenderTime.set(System.currentTimeMillis())
            latestVideoTimestamp.set(frame.timestamp)
        }
        if (interrupted) {
            JL_Log.w(
                TAG, "playVideoFramesWithAudio",
                "Playback interrupted, remaining frames skipped"
            )
        }
    }

    /**
     * 处理非同步模式
     */
    private fun processNoSyncMode() {
        if (!isRunning.get() || !surfaceReady.get()) return
        val frame: FrameData
        val droppedFrames: List<FrameData>
        synchronized(bufferLock) {
            if (videoFrameBuffer.isEmpty()) return
            frame = videoFrameBuffer.removeAt(videoFrameBuffer.size - 1)
            droppedFrames = ArrayList(videoFrameBuffer)
            videoFrameBuffer.clear()
        }
        if (droppedFrames.isNotEmpty()) {
            statistics.recordFrameDropped(droppedFrames.size)
            droppedFrames.forEach {
                JL_Log.i(
                    TAG, "processNoSyncMode",
                    "Dropped frame(seq=${it.seq}, ts=${it.timestamp})"
                )
            }
        }
        renderFrame(frame)
        lastVideoTimestamp.set(frame.timestamp)
        lastRenderTime.set(System.currentTimeMillis())
        latestVideoTimestamp.set(frame.timestamp)
    }

    private fun renderFrame(frame: FrameData) {
        val decoder = streamingDecoder
        if (null == decoder) {
            JL_Log.w(TAG, "renderFrame", "Decoder not initialized")
            return
        }
        val startTime = System.currentTimeMillis()
        val ret = decoder.writeFrame(frame)
        val decodeTime = System.currentTimeMillis() - startTime
        if (ret) {
            switchPlaybackState("renderFrame", PlaybackState.PLAYING)
            notifyFrameRateInfo()
        }
        if (decodeTime > 50) {
            JL_Log.w(
                TAG, "renderFrame",
                "Frame(seq=${frame.seq}) rendering slow: decode=${decodeTime}ms"
            )
        }
    }

    private fun notifyFrameRateInfo() {
        val now = System.currentTimeMillis()
        if (now - lastFrameRateCallbackTime >= FRAME_RATE_CALLBACK_INTERVAL) {
            lastFrameRateCallbackTime = now
            val callback = frameCallback ?: return
            if (!isShowFrameRateInfo) return
            val frameRateInfo = statistics.getFrameRateInfo()
            runInMainThread { callback.onFrameRateInfo(frameRateInfo) }
        }
    }

    private fun renderBitmap(frameData: FrameData, bitmap: Bitmap): Boolean {
        if (!surfaceReady.get()) return false
        if (bitmap.isRecycled) {
            JL_Log.w(TAG, "renderBitmap", "Bitmap is null or recycled")
            return false
        }
        var canvas: Canvas? = null
        try {
            canvas = holder.lockCanvas()
            if (canvas != null) {
                val canvasWidth = canvas.width
                val canvasHeight = canvas.height
                val bitmapWidth = bitmap.width
                val bitmapHeight = bitmap.height
                if (canvasWidth <= 0 || canvasHeight <= 0 ||
                    bitmapWidth <= 0 || bitmapHeight <= 0
                ) {
                    return false
                }
                val canvasRatio = canvasWidth.toFloat() / canvasHeight
                val bitmapRatio = bitmapWidth.toFloat() / bitmapHeight
                val destRect = Rect()
                if (bitmapRatio > canvasRatio) {
                    val destWidth = canvasWidth
                    val destHeight = (destWidth / bitmapRatio).toInt()
                    val top = (canvasHeight - destHeight) / 2
                    destRect.set(0, top, destWidth, top + destHeight)
                } else {
                    val destHeight = canvasHeight
                    val destWidth = (destHeight * bitmapRatio).toInt()
                    val left = (canvasWidth - destWidth) / 2
                    destRect.set(left, 0, left + destWidth, destHeight)
                }
                canvas.drawBitmap(bitmap, null, destRect, null)
                if (detectCodec(frameData) == Constants.VIDEO_TYPE_JPEG) {
                    JL_Log.d(TAG, "renderBitmap", "Show bitmap(${frameData.seq}).")
                }
                return true
            }
        } catch (e: Exception) {
            JL_Log.e(TAG, "renderBitmap", "Render error. ${e.message}")
        } finally {
            if (canvas != null) {
                try {
                    holder.unlockCanvasAndPost(canvas)
                } catch (e: Exception) {
                    JL_Log.e(TAG, "renderBitmap", "Unlock error. ${e.message}")
                }
            }
        }
        return false
    }
}
