package com.jieli.bt.sdk.ui.widget.stream.tool

import com.jieli.bluetooth.constant.Constants
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * StreamStatistics
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 流媒体统计
 */
class StreamStatistics {

    companion object {
        private const val STATS_INTERVAL_MS = 1000L
    }

    private val videoFrameCount = AtomicInteger(0)
    private val audioFrameCount = AtomicInteger(0)
    private val videoBytes = AtomicLong(0)
    private val audioBytes = AtomicLong(0)
    private val startTime = AtomicLong(0)

    private val videoWidth = AtomicInteger(0)
    private val videoHeight = AtomicInteger(0)
    private val targetFps = AtomicInteger(0)
    private val audioSampleRate = AtomicInteger(0)
    private val currentCodec = AtomicInteger(0)

    private val decodeTime = AtomicInteger(0)
    private val renderTime = AtomicInteger(0)

    private val droppedFrames = AtomicInteger(0)
    private val receivedFrames = AtomicInteger(0)
    private val renderedFrames = AtomicInteger(0)

    private val bufferQueueSize = AtomicInteger(0)

    private var lastCalcTime = 0L
    private var lastVideoCount = 0
    private var lastDroppedCount = 0

    @Volatile
    private var currentFps = 0

    @Volatile
    private var dropRate = 0

    /**
     * 重置所有统计数据
     */
    fun reset() {
        videoFrameCount.set(0)
        audioFrameCount.set(0)
        videoBytes.set(0)
        audioBytes.set(0)
        startTime.set(System.currentTimeMillis())
        videoWidth.set(0)
        videoHeight.set(0)
        targetFps.set(0)
        audioSampleRate.set(0)
        currentCodec.set(0)
        decodeTime.set(0)
        renderTime.set(0)
        droppedFrames.set(0)
        receivedFrames.set(0)
        renderedFrames.set(0)
        bufferQueueSize.set(0)
        lastCalcTime = 0
        lastVideoCount = 0
        lastDroppedCount = 0
        currentFps = 0
        dropRate = 0
    }

    fun recordVideoFrame(frameSize: Int, timestamp: Long) {
        videoFrameCount.incrementAndGet()
        videoBytes.addAndGet(frameSize.toLong())
        calculateFps()
    }

    fun recordAudioFrame(frameSize: Int, timestamp: Long) {
        audioFrameCount.incrementAndGet()
        audioBytes.addAndGet(frameSize.toLong())
    }

    fun recordFrameReceived() {
        receivedFrames.incrementAndGet()
    }

    fun recordFrameDropped(count: Int) {
        droppedFrames.addAndGet(count)
        calculateDropRate()
    }

    fun recordFrameRendered() {
        renderedFrames.incrementAndGet()
    }

    fun setVideoResolution(width: Int, height: Int) {
        videoWidth.set(width)
        videoHeight.set(height)
    }

    fun setVideoFps(fps: Int) {
        targetFps.set(fps)
    }

    fun setAudioSampleRate(sampleRate: Int) {
        audioSampleRate.set(sampleRate)
    }

    fun setCurrentCodec(codec: Int) {
        currentCodec.set(codec)
    }

    fun setDecodeTime(timeMs: Int) {
        decodeTime.set(timeMs)
    }

    fun setRenderTime(timeMs: Int) {
        renderTime.set(timeMs)
    }

    fun setBufferQueueSize(size: Int) {
        bufferQueueSize.set(size)
    }

    fun getVideoFrameCount(): Int = videoFrameCount.get()

    fun getAudioFrameCount(): Int = audioFrameCount.get()

    fun getVideoBytesReceived(): Long = videoBytes.get()

    fun getAudioBytesReceived(): Long = audioBytes.get()

    fun getVideoWidth(): Int = videoWidth.get()

    fun getVideoHeight(): Int = videoHeight.get()

    fun getVideoFps(): Int = targetFps.get()

    fun getCurrentFps(): Int = currentFps

    fun getAudioSampleRate(): Int = audioSampleRate.get()

    fun getCurrentCodec(): Int = currentCodec.get()

    fun getDecodeTime(): Int = decodeTime.get()

    fun getRenderTime(): Int = renderTime.get()

    fun getDroppedFrameCount(): Int = droppedFrames.get()

    fun getReceivedFrameCount(): Int = receivedFrames.get()

    fun getRenderedFrameCount(): Int = renderedFrames.get()

    fun getDropRate(): Int = dropRate

    fun getBufferQueueSize(): Int = bufferQueueSize.get()

    fun getDuration(): Long {
        val start = startTime.get()
        return if (start == 0L) 0 else System.currentTimeMillis() - start
    }

    /**
     * 获取丢帧百分比
     *
     * @return 0-100
     */
    fun getDropRatePercent(): Float {
        val received = receivedFrames.get()
        return if (received == 0) 0f else droppedFrames.get() * 100.0f / received
    }

    fun getCodecName(): String = Constants.printVideoType(currentCodec.get())

    fun getVideoSizeString(): String {
        val w = videoWidth.get()
        val h = videoHeight.get()
        return if (w > 0 && h > 0) "${w}x$h" else "N/A"
    }

    fun getBitrateString(bytes: Long, duration: Long): String {
        if (duration <= 0) return "N/A"
        val kbps = bytes * 8 / duration
        return if (kbps > 1024) "${kbps / 1024} Mbps" else "$kbps Kbps"
    }

    fun getVideoBitrateString(): String = getBitrateString(videoBytes.get(), getDuration())

    fun getAudioBitrateString(): String = getBitrateString(audioBytes.get(), getDuration())

    fun getDurationString(): String {
        val seconds = getDuration() / 1000
        return String.format("%02d:%02d", seconds / 60, seconds % 60)
    }

    fun getFrameRateInfo(): FrameRateInfo {
        val info = FrameRateInfo()
        info.currentFps = currentFps
        info.targetFps = targetFps.get()
        info.receivedFrames = receivedFrames.get()
        info.renderedFrames = renderedFrames.get()
        info.droppedFrames = droppedFrames.get()
        info.dropRate = dropRate
        info.dropRatePercent = getDropRatePercent()
        info.bufferQueueSize = bufferQueueSize.get()
        return info
    }

    private fun calculateFps() {
        val now = System.currentTimeMillis()
        if (lastCalcTime == 0L) {
            lastCalcTime = now
            lastVideoCount = videoFrameCount.get()
            return
        }
        val elapsed = now - lastCalcTime
        if (elapsed >= STATS_INTERVAL_MS) {
            val currentCount = videoFrameCount.get()
            currentFps = ((currentCount - lastVideoCount) * 1000 / elapsed).toInt()
            lastCalcTime = now
            lastVideoCount = currentCount
        }
    }

    private fun calculateDropRate() {
        val now = System.currentTimeMillis()
        if (lastCalcTime == 0L) {
            lastDroppedCount = droppedFrames.get()
            return
        }
        val elapsed = now - lastCalcTime
        if (elapsed >= STATS_INTERVAL_MS) {
            val currentDropped = droppedFrames.get()
            val droppedDelta = currentDropped - lastDroppedCount
            dropRate = (droppedDelta * 1000 / elapsed).toInt()
            lastDroppedCount = currentDropped
        }
    }
}
