package com.jieli.bt.sdk.ui.widget.stream.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.jieli.bluetooth.bean.command.streaming.data.FrameData
import com.jieli.bluetooth.bean.command.streaming.transfer.MicParam
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.JL_Log
import java.util.concurrent.BlockingQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * AudioStreamPlayer
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 音频流播放器
 */
class AudioStreamPlayer {

    companion object {
        private const val TAG = "AudioStreamPlayer"

        /**
         * 默认采样率 --- 16K
         */
        const val SAMPLE_RATE = 16000

        /**
         * 默认声道数 --- 单声道
         */
        const val CHANNELS = AudioFormat.CHANNEL_OUT_MONO

        /**
         * 默认音频格式 --- PCM_16Bit
         */
        const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT

        private const val MIN_BUFFER_SIZE = 2048
        private const val QUEUE_POLL_TIMEOUT_MS = 100L
    }

    private val audioQueue: BlockingQueue<FrameData> = LinkedBlockingQueue()
    private val isPlaying = AtomicBoolean(false)
    private val isRunning = AtomicBoolean(false)

    private var audioTrack: AudioTrack? = null
    private var playThread: Thread? = null

    private val uiHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var callback: OnAudioStreamCallback? = null

    fun isRunning(): Boolean = isRunning.get()

    fun isPlaying(): Boolean = isPlaying.get()

    fun start(callback: OnAudioStreamCallback) {
        if (isRunning()) {
            JL_Log.i(TAG, "start", "Player is already running")
            return
        }
        this.callback = callback
        onStart()
    }

    fun stop() {
        if (!isRunning()) {
            JL_Log.i(TAG, "stop", "Player is not running")
            return
        }
        isRunning.set(false)
        isPlaying.set(false)
        audioQueue.clear()
        playThread?.let { thread ->
            thread.interrupt()
            try {
                thread.join(1000)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                JL_Log.e(TAG, "stop", "Play thread join interrupted")
            }
        }
        playThread = null
        releaseAudioTrack()
        onStop("stop", ErrorCode.ERR_NONE, ErrorCode.code2Msg(ErrorCode.ERR_NONE))
    }

    /**
     * 接收音频帧数据
     */
    fun onAudioFrameReceived(frame: FrameData?) {
        if (frame == null || !frame.isAudioFrame() || frame.data == null) {
            JL_Log.w(TAG, "onAudioFrameReceived", "Invalid frame data")
            return
        }
        if (!isRunning()) {
            JL_Log.w(TAG, "onAudioFrameReceived", "Player is not running, frame seq: ${frame.seq}")
            return
        }
        try {
            audioQueue.put(frame)
            if (!isPlaying()) {
                initAudioTrack(frame)
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            JL_Log.w(TAG, "onAudioFrameReceived", "Audio queue put interrupted, frame seq: ${frame.seq}")
        }
    }

    fun pause() {
        if (!isPlaying()) return
        isPlaying.set(false)
        try {
            audioTrack?.pause()
            JL_Log.d(TAG, "pause", "Audio track paused")
        } catch (e: Exception) {
            JL_Log.e(TAG, "pause", "Error pausing audio track: ${e.message}")
        }
    }

    fun resume() {
        if (isPlaying.get() || !isRunning.get()) return
        isPlaying.set(true)
        try {
            audioTrack?.play()
            JL_Log.d(TAG, "resume", "Audio track resumed")
        } catch (e: Exception) {
            JL_Log.e(TAG, "resume", "Error resuming audio track: ${e.message}")
            isPlaying.set(false)
        }
    }

    fun reset() {
        audioQueue.clear()
        JL_Log.d(TAG, "reset", "Audio queue cleared")
    }

    fun release() {
        stop()
        uiHandler.removeCallbacksAndMessages(null)
        callback = null
    }

    private fun initAudioTrack(audioFrame: FrameData) {
        if (audioTrack != null) return
        var sampleRate = SAMPLE_RATE
        val param = audioFrame.peripheral
        if (param is MicParam && param.sampleRate > 0) {
            sampleRate = param.sampleRate
        }
        createAudioTrack(sampleRate, CHANNELS, AUDIO_FORMAT)
        val track = audioTrack
        if (null == track) {
            onStop("initAudioTrack", ErrorCode.SUB_ERR_OP_FAILED, "AudioTrack initialization failed.")
            return
        }
        try {
            track.play()
            isPlaying.set(true)
            JL_Log.d(TAG, "initAudioTrack", "AudioTrack started, sampleRate: $sampleRate")
        } catch (e: Exception) {
            onStop("initAudioTrack", ErrorCode.SUB_ERR_OP_FAILED, "Error starting audio track: ${e.message}")
            return
        }
        playThread = Thread({ playLoop() }, "AudioPlayThread").also { it.start() }
    }

    private fun createAudioTrack(sampleRate: Int, channels: Int, format: Int) {
        val bufferSize = maxOf(
            AudioTrack.getMinBufferSize(sampleRate, channels, format), MIN_BUFFER_SIZE
        ) * 2
        try {
            val audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val audioFormat = AudioFormat.Builder()
                .setSampleRate(sampleRate)
                .setChannelMask(channels)
                .setEncoding(format)
                .build()
            val track = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                AudioTrack.Builder()
                    .setAudioAttributes(audioAttributes)
                    .setAudioFormat(audioFormat)
                    .setBufferSizeInBytes(bufferSize)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            } else {
                AudioTrack(
                    audioAttributes, audioFormat, bufferSize,
                    AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE
                )
            }
            if (track.state != AudioTrack.STATE_INITIALIZED) {
                JL_Log.e(TAG, "createAudioTrack", "AudioTrack state not initialized")
                track.release()
                audioTrack = null
            } else {
                audioTrack = track
            }
        } catch (e: Exception) {
            JL_Log.e(TAG, "createAudioTrack", "Error creating AudioTrack: ${e.message}")
            audioTrack = null
        }
    }

    private fun releaseAudioTrack() {
        audioTrack?.let { track ->
            try {
                track.stop()
                track.release()
                JL_Log.i(TAG, "releaseAudioTrack", "AudioTrack released")
            } catch (e: Exception) {
                JL_Log.e(TAG, "releaseAudioTrack", "Error releasing audio track: ${e.message}")
            }
        }
        audioTrack = null
    }

    private fun runInMainThread(runnable: () -> Unit) {
        if (Thread.currentThread() == Looper.getMainLooper().thread) {
            runnable()
        } else {
            uiHandler.post { runnable() }
        }
    }

    private fun onStart() {
        isRunning.set(true)
        val streamCallback = callback ?: return
        runInMainThread { streamCallback.onStart() }
    }

    private fun onReceivedAudioStreaming(frameData: FrameData) {
        if (!isRunning()) return
        callback?.onReceivedAudioStreaming(frameData)
    }

    private fun onStop(method: String, code: Int, message: String) {
        isRunning.set(false)
        val log = "($method) ---> code : ${Integer.toHexString(code)}, $message"
        if (code == ErrorCode.ERR_NONE) {
            JL_Log.i(TAG, "onStop", log)
        } else {
            JL_Log.e(TAG, "onStop", log)
        }
        val streamCallback = callback ?: return
        runInMainThread { streamCallback.onStop(code, message) }
        callback = null
    }

    private fun playLoop() {
        JL_Log.d(TAG, "playLoop", "Play loop started")
        while (isRunning()) {
            try {
                val frameData = audioQueue.poll(QUEUE_POLL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    ?: continue
                if (!isPlaying()) continue
                val track = audioTrack
                if (null == track) {
                    JL_Log.w(TAG, "playLoop", "AudioTrack is null")
                    continue
                }
                val audioData = frameData.data
                if (audioData == null || audioData.isEmpty()) {
                    JL_Log.w(TAG, "playLoop", "Empty audio data, frame seq: ${frameData.seq}")
                    continue
                }
                val writeResult = track.write(audioData, 0, audioData.size)
                if (writeResult < 0) {
                    JL_Log.e(TAG, "playLoop", "AudioTrack write error: $writeResult")
                    continue
                }
                onReceivedAudioStreaming(frameData)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                JL_Log.i(TAG, "playLoop", "Play loop interrupted")
                break
            } catch (e: Exception) {
                onStop("playLoop", ErrorCode.SUB_ERR_IO_EXCEPTION, "Error playing audio. ${e.message}")
                break
            }
        }
        JL_Log.i(TAG, "playLoop", "Play loop ended")
    }
}
