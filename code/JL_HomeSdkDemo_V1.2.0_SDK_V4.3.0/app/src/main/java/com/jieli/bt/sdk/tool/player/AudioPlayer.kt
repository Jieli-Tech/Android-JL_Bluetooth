package com.jieli.bt.sdk.tool.player

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.util.FileUtil
import okhttp3.internal.notifyAll
import okhttp3.internal.wait
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue

/**
 * AudioPlayer
 * @author zqjasonZhong
 * @since 2025/4/24
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 音频播放器
 */
class AudioPlayer private constructor() {

    companion object {
        private const val TAG = "AudioPlayer"
        const val CHANNEL = AudioFormat.CHANNEL_OUT_MONO
        const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        const val SAMPLE_RATE = 16000

        private const val TYPE_PCM = 0
        private const val TYPE_WAV = 1

        @Volatile
        private var instance: AudioPlayer? = null

        fun getInstance(): AudioPlayer {
            instance ?: synchronized(AudioPlayer::class.java) {
                instance ?: AudioPlayer().also { instance = it }
            }
            return instance!!
        }
    }

    private val audioTrack = AudioTrack(
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build(),
        AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setEncoding(AUDIO_FORMAT)
            .setChannelMask(CHANNEL)
            .build(),
        AudioTrack.getMinBufferSize(SAMPLE_RATE, CHANNEL, AUDIO_FORMAT), //缓冲区大小
        AudioTrack.MODE_STREAM, //流模式
        AudioManager.AUDIO_SESSION_ID_GENERATE //自动生成会话ID
    )
    private val mediaPlayer = MediaPlayer()
    private val threadPool = Executors.newSingleThreadExecutor()
    private var handleTaskThread: HandleTaskThread? = null

    @Volatile
    private var wrapper: PlayMusicWrapper? = null

    private val calcProcessRunnable = Runnable {
        while (null != wrapper) {
            val filePath = wrapper?.filePath ?: break
            val callback = wrapper?.callback ?: break
            val progress = mediaPlayer.currentPosition
            val duration = mediaPlayer.duration
            if (progress >= duration) {
                //播放完成
                JL_Log.d(TAG, "calcProcess", "Play finish.")
//                wrapper = null
//                callback.onCompletion(filePath)
                break
            }
            //回调进度
            callback.onProgress(filePath, progress)
            try {
                Thread.sleep(100)
            } catch (e: InterruptedException) {
                wrapper = null
                callback.onError(
                    filePath,
                    ErrorCode.SUB_ERR_IO_EXCEPTION,
                    "Exception : ${e.message}"
                )
                break
            }
        }
    }

    private val checkPlaybackStatus = Runnable {
        while (null != wrapper) {
            val filePath = wrapper?.filePath ?: break
            val callback = wrapper?.callback ?: break
            val dataSize = wrapper?.dataSize ?: 0
            val position = audioTrack.playbackHeadPosition
            val totalFrames = dataSize / 2
            if (position >= totalFrames) {
                //播放完成
                JL_Log.d(TAG, "checkPlayback", "Play finish.")
                wrapper = null
                callback.onCompletion(filePath)
                break
            }
            //回调进度
            callback.onProgress(filePath, position)
            try {
                Thread.sleep(100)
            } catch (e: InterruptedException) {
                wrapper = null
                callback.onError(
                    filePath,
                    ErrorCode.SUB_ERR_IO_EXCEPTION,
                    "Exception : ${e.message}"
                )
                break
            }
        }
    }

    init {
        mediaPlayer.setOnCompletionListener {
            JL_Log.d(TAG, "onCompletion", "--->")
            it.stop()
            wrapper?.let { wrapper ->
                val filePath = wrapper.filePath
                val callback = wrapper.callback
                this@AudioPlayer.wrapper = null
                callback.onCompletion(filePath)
            }
        }
        mediaPlayer.setOnErrorListener { mp, what, extra ->
            mp.stop()
            wrapper?.let {
                val filePath = it.filePath
                val callback = it.callback
                wrapper = null
                callback.onError(filePath, what, "extra : $extra")
            }
            return@setOnErrorListener true
        }
        mediaPlayer.setOnPreparedListener {
            JL_Log.d(TAG, "onPrepared", "--->")
            it.start() //开始播放
            wrapper?.let { wrapper ->
                wrapper.isPlaying = true
                wrapper.isPaused = false
                wrapper.duration = it.duration
                wrapper.callback.onStart(wrapper.filePath, it.duration)
                if (!threadPool.isShutdown) {
                    threadPool.submit(calcProcessRunnable)
                }
            }
        }
    }


    fun isPlaying(): Boolean {
        wrapper?.let {
            if (it.isPlaying) return true
            if (it.isPaused) return false
            return if (it.type == TYPE_PCM) {
                audioTrack.playState == AudioTrack.PLAYSTATE_PLAYING
            } else {
                mediaPlayer.isPlaying
            }
        }
        return false
    }

    fun isPaused(): Boolean {
        wrapper?.let {
            if (it.isPaused) return true
            if (it.isPlaying) return false
            return if (it.type == TYPE_PCM) {
                audioTrack.playState == AudioTrack.PLAYSTATE_PAUSED
            } else {
                !mediaPlayer.isPlaying
            }
        }
        return false
    }

    fun play(filePath: String): Boolean {
        if (null == handleTaskThread) {
            handleTaskThread = HandleTaskThread()
            handleTaskThread?.start()
        }
        return handleTaskThread?.addMusicTask(filePath) ?: false
    }

    fun pause(): Boolean {
        wrapper?.let {
            if (it.isPaused) return true
            if (!it.isPlaying) return false
            if (it.type == TYPE_PCM) {
                audioTrack.pause()
            } else {
                mediaPlayer.pause()
            }
            it.isPlaying = false
            it.isPaused = true
            return true
        }
        return false
    }

    fun resume(): Boolean {
        wrapper?.let {
            if (it.isPlaying) return false
            if (!it.isPaused) return false
            if (it.type == TYPE_PCM) {
                audioTrack.play()
            } else {
                mediaPlayer.start()
            }
            it.isPlaying = true
            it.isPaused = false
            return true
        }
        return false
    }

    fun stop(isAll: Boolean = true) {
        if (isAll) {
            handleTaskThread?.stopThread()
        }
        wrapper?.let {
            if (!it.isPlaying) return
            if (it.type == TYPE_PCM) {
                stopPlayPcm()
            } else {
                stopPlayMusic()
            }
        }
    }

    fun release() {
        stop()
        threadPool.shutdownNow()
        audioTrack.release()
        mediaPlayer.release()
        instance = null
    }

    private fun playPcm(filePath: String, callback: OnMusicStateCallback) {
        wrapper = PlayMusicWrapper(filePath, callback, TYPE_PCM)
        try {
            if (audioTrack.playState == AudioTrack.PLAYSTATE_PLAYING) {
                audioTrack.stop()
            }
            val data = FileUtil.readDataByFilePath(filePath)
            val duration = ((data.size / 2) * 1000.0 / SAMPLE_RATE).toInt()
            wrapper?.let {
                it.duration = duration
                it.dataSize = data.size
            }
            audioTrack.play()
            wrapper?.let {
                it.isPlaying = true
                it.isPaused = false
            }
            callback.onStart(filePath, duration)
            audioTrack.write(data, 0, data.size)
            if (!threadPool.isShutdown) {
                threadPool.submit(checkPlaybackStatus)
            }
        } catch (e: Exception) {
            wrapper = null
            callback.onError(filePath, ErrorCode.SUB_ERR_IO_EXCEPTION, "Exception : ${e.message}")
        }
    }

    private fun stopPlayPcm() {
        wrapper?.let {
            if (it.type != TYPE_PCM) return
            val filePath = it.filePath
            val callback = it.callback
            try {
                if (audioTrack.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    audioTrack.stop()
                }
            } catch (e: Exception) {

            }
            it.isPlaying = false
            it.isPaused = true
            wrapper = null
            callback.onCompletion(filePath)
        }
    }

    private fun playMusic(filePath: String, callback: OnMusicStateCallback) {
        wrapper = PlayMusicWrapper(filePath, callback, TYPE_WAV)
        try {
            if (mediaPlayer.isPlaying) {
                mediaPlayer.stop()
            }
            mediaPlayer.reset()
            mediaPlayer.setDataSource(filePath)
            mediaPlayer.prepare()
        } catch (e: Exception) {
            wrapper = null
            callback.onError(filePath, ErrorCode.SUB_ERR_IO_EXCEPTION, "Exception : ${e.message}")
        }
    }

    private fun stopPlayMusic() {
        wrapper?.let {
            if (it.type != TYPE_WAV) return
            val filePath = it.filePath
            val callback = it.callback
            try {
                if (mediaPlayer.isPlaying) {
                    mediaPlayer.stop()
                }
            } catch (e: Exception) {

            }
            wrapper = null
            callback.onCompletion(filePath)
        }
    }

    private class PlayMusicWrapper(
        val filePath: String,
        val callback: OnMusicStateCallback,
        val type: Int,
        var duration: Int = 0,
        var dataSize: Int = 0,
        var isPlaying: Boolean = false,
        var isPaused: Boolean = true
    ) {

        override fun toString(): String {
            return "PlayMusicWrapper(filePath='$filePath', callback=$callback, type=$type, duration=$duration," +
                    " dataSize=$dataSize, isPlaying=$isPlaying, isPaused=$isPaused)"
        }
    }

    private inner class HandleTaskThread : Thread("HandleTaskThread") {

        private val musicTaskQueue = LinkedBlockingQueue<String>()

        @Volatile
        var isRunning = false

        @Volatile
        private var isLocked = false

        private var result = -1
        private var playUrl: String? = null

        fun addMusicTask(filePath: String): Boolean {
            try {
                val isEmpty = musicTaskQueue.isEmpty()
                musicTaskQueue.put(filePath)
                if (isEmpty && isLocked && playUrl == null) {
                    unlock()
                }
                return true
            } catch (e: InterruptedException) {

            }
            return false
        }

        fun stopThread() {
            isRunning = false
            unlock()
        }

        override fun run() {
            isRunning = true
            synchronized(musicTaskQueue) {
                while (isRunning) {
                    playUrl = null
                    if (musicTaskQueue.isEmpty()) {
                        lock()
                        continue
                    }
                    val filePath = musicTaskQueue.poll() ?: continue
                    playUrl = filePath
                    playFile(filePath)
                }
                isRunning = false
                musicTaskQueue.clear()
                handleTaskThread = null
            }
        }

        private fun lock() {
            synchronized(musicTaskQueue) {
                if (isLocked) return
                try {
                    isLocked = true
                    musicTaskQueue.wait()
                } catch (e: Exception) {

                }
                isLocked = false
            }
        }

        private fun unlock() {
            synchronized(musicTaskQueue) {
                if (!isLocked) return
                try {
                    musicTaskQueue.notifyAll()
                } catch (e: Exception) {

                }
            }
        }

        private fun playFile(filePath: String) {
            val isPcmFile = filePath.endsWith(".pcm", true)
            JL_Log.d(TAG, "playFile", "isPcmFile : $isPcmFile, filePath : $filePath")
            result = -1
            val handler = object : OnMusicStateCallback {
                override fun onStart(url: String, duration: Int) {
                    JL_Log.d(TAG, "playFile", "onStart --> duration : $duration")
                }

                override fun onProgress(url: String, position: Int) {
//                    JL_Log.d(TAG, "playFile", "onProgress --> position : $position")
                }

                override fun onCompletion(url: String) {
                    JL_Log.d(TAG, "playFile", "onCompletion --> url : $url")
                    result = 0
                    unlock()
                }

                override fun onError(url: String, code: Int, message: String?) {
                    JL_Log.i(
                        TAG,
                        "playFile",
                        "onError --> url : $url, code : $code, message : $message"
                    )
                    result = code
                    unlock()
                }
            }
            if (isPcmFile) {
                playPcm(filePath, handler)
            } else {
                playMusic(filePath, handler)
            }
            if (result == -1) {
                lock()
            }
        }
    }
}