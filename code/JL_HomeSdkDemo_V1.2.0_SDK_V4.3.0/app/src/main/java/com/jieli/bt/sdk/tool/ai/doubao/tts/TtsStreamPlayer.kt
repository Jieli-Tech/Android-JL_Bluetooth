package com.jieli.bt.sdk.tool.ai.doubao.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Looper
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.MyApplication
import java.util.concurrent.LinkedBlockingQueue

/**
 * TtsChunk - 流式 TTS 播放分片
 */
sealed interface TtsChunk

/**
 * 音频分片（16bit/mono/16k PCM）
 */
class AudioChunk(val pcm: ByteArray) : TtsChunk

/**
 * 句尾哨兵（无论成功/失败都必须放入，避免播放线程永久阻塞）
 */
object EndOfSentence : TtsChunk

/**
 * Sentence - 一个待播报的句子（含分片队列与完成状态）
 */
class Sentence {

    /**
     * 是否外放：true 时该句播报到内置扬声器，避免被 A2DP 抢占路由
     *
     * 按句子携带而不是挂在播放器上：TtsManager 是全局串行队列，
     * 多设备/多任务交替入队时，任务级的设置会把别的句子也一起改掉。
     */
    var useSpeaker: Boolean = false

    private val chunks = LinkedBlockingQueue<TtsChunk>()

    @Volatile
    var finished: Boolean = false
        private set

    @Volatile
    var failed: Boolean = false
        private set

    fun putChunk(pcm: ByteArray) {
        if (finished) return
        chunks.put(AudioChunk(pcm))
    }

    fun finish(ok: Boolean) {
        if (finished) return
        finished = true
        failed = !ok
        chunks.put(EndOfSentence)
    }

    internal fun takeChunk(): TtsChunk = chunks.take()
}

/**
 * TtsStreamPlayer - 流式 TTS 播放器（边合成边播放）
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @since 2026/10/20
 * @desc 独立 AudioTrack（16k/mono/16bit/MODE_STREAM）+ 单播放线程 + 句子 FIFO 队列。
 *       句子按翻译结果顺序入队，播放线程逐句逐块 write；上一句播放时下一句已在合成缓冲。
 *       首句首块写入前通过 [preemptHook] 抢占其它播放（如 AudioPlayer）。
 */
class TtsStreamPlayer {

    companion object {
        private const val TAG = "TtsStreamPlayer"
        private const val SAMPLE_RATE = 16000
        private const val DRAIN_TIMEOUT_MS = 2000L

        /**
         * 音频路由切换的检查间隔与超时
         *
         * setMode/setSpeakerphoneOn 是异步生效的，切换后要等系统完成路由再出声，
         * 否则第一片音频仍会走原来的 A2DP 通道。
         */
        private const val ROUTE_CHECK_INTERVAL_MS = 50L
        private const val ROUTE_CHECK_TIMEOUT_MS = 600L

        /**
         * 外放时临时设置的音量百分比
         *
         * USAGE_VOICE_COMMUNICATION 走通话音量，通话音量为 0 或过低时
         * 表现就是"播放完成但手机没有外放"。
         */
        private const val SPEAKER_VOLUME_PERCENT = 70
    }

    private val playQueue = LinkedBlockingQueue<Sentence>()

    /**
     * AudioTrack 懒加载：只在播放线程真正要出声时创建，编码下发路径不创建
     */
    @Volatile
    private var audioTrack: AudioTrack? = null

    private var playThread: Thread? = null

    @Volatile
    private var threadRunning = false

    @Volatile
    private var stopped = false

    @Volatile
    private var released = false

    @Volatile
    private var preempted = false

    @Volatile
    private var writeFrames = 0

    /**
     * 当前 AudioTrack 的用途(null 表示尚未创建)
     *
     * AudioTrack 的 usage 创建后不能修改，外放(VOICE_COMMUNICATION)与
     * 普通播报(MEDIA)之间切换必须重建。
     */
    private var trackUsesSpeaker: Boolean? = null

    /**
     * 外放音频模式是否已生效
     */
    private var speakerModeActive = false

    /**
     * 进入外放前的音频状态，退出外放时恢复
     */
    private var savedAudioMode = AudioManager.MODE_NORMAL
    private var savedMusicVolume = -1
    private var savedVoiceCallVolume = -1
    private var savedScoOn = false

    /**
     * 首句首块写入前回调（用于抢占其它播放）
     */
    var preemptHook: (() -> Unit)? = null

    /**
     * 整段播完回调（stop/release 打断不触发）
     */
    var onPlayCompleted: (() -> Unit)? = null

    @Volatile
    var isPlaying: Boolean = false
        private set

    fun enqueue(sentence: Sentence) {
        if (released) return
        synchronized(this) {
            isPlaying = true
            playQueue.put(sentence)
            ensureThreadStarted()
        }
        JL_Log.i(TAG, "enqueue", "sentence queued. queued=${playQueue.size}, threadRunning=$threadRunning")
    }

    fun stop() {
        JL_Log.i(
            TAG, "stop",
            "stopping. played=${audioTrack?.playbackHeadPosition ?: -1}, written=$writeFrames, " +
                    "queued=${playQueue.size}"
        )
        val drain = mutableListOf<Sentence>()
        synchronized(this) {
            stopped = true
            preempted = false
            isPlaying = false
            playThread?.interrupt()
            playQueue.drainTo(drain)
        }
        stopTrack()
        //停止播放必须把音频模式/音量/SCO 还回去，否则会影响后续通话与其他播报
        exitSpeakerMode()
    }

    fun release() {
        released = true
        stop()
        audioTrack?.let {
            try {
                it.release()
            } catch (_: Exception) {
            }
        }
        audioTrack = null
        trackUsesSpeaker = null
    }

    @Synchronized
    private fun ensureThreadStarted() {
        if (threadRunning) return
        startPlayThreadLocked()
    }

    private fun startPlayThreadLocked() {
        stopped = false
        writeFrames = 0
        threadRunning = true
        playThread = Thread({ runPlayLoop() }, "tts_stream_play_thread").apply { start() }
    }

    @Synchronized
    private fun ensureTrack(useSpeaker: Boolean): AudioTrack? {
        val current = audioTrack
        if (current != null && trackUsesSpeaker == useSpeaker) {
            //用途不变，但音频模式要在每句开始前确认一致
            if (useSpeaker) enterSpeakerMode() else exitSpeakerMode()
            return current
        }
        if (current != null) {
            //切换 usage 必须重建 AudioTrack，先等上一句已写入的帧播完，避免截断尾音
            drainWrittenFrames(current)
            stopTrack()
            try {
                current.release()
            } catch (_: Exception) {
            }
            audioTrack = null
            writeFrames = 0
        }
        //音频模式必须先切，VOICE_COMMUNICATION 的轨在通信模式下创建才不会落到听筒
        if (useSpeaker) enterSpeakerMode() else exitSpeakerMode()
        return try {
            val bufSize = AudioTrack.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            //外放必须用通信类音频：setSpeakerphoneOn/setCommunicationDevice 只对通信路由生效，
            //媒体类音频在部分系统(Android 15 荣耀/OPPO)仍会被 A2DP 抢走，表现为播放完成但手机没有声音
            val usage = if (useSpeaker) AudioAttributes.USAGE_VOICE_COMMUNICATION
            else AudioAttributes.USAGE_MEDIA
            val track = AudioTrack(
                AudioAttributes.Builder()
                    .setUsage(usage)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
                bufSize,
                AudioTrack.MODE_STREAM,
                AudioManager.AUDIO_SESSION_ID_GENERATE
            )
            audioTrack = track
            trackUsesSpeaker = useSpeaker
            JL_Log.i(
                TAG, "ensureTrack",
                "AudioTrack created. useSpeaker=$useSpeaker, state=${track.state}, " +
                        "sessionId=${track.audioSessionId}, minBufBytes=$bufSize"
            )
            track
        } catch (e: Exception) {
            JL_Log.w(TAG, "ensureTrack", "create AudioTrack failed. ${e.message}")
            null
        }
    }

    /**
     * 等待当前 AudioTrack 中已写入的帧播完
     *
     * 重建 AudioTrack 会丢弃播放缓冲，上一句的尾音会被截掉。
     */
    private fun drainWrittenFrames(track: AudioTrack) {
        val deadline = System.currentTimeMillis() + DRAIN_TIMEOUT_MS
        while (!stopped && System.currentTimeMillis() < deadline) {
            if (track.playbackHeadPosition >= writeFrames) return
            try {
                Thread.sleep(20)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }

    private fun runPlayLoop() {
        try {
            while (!released) {
                val sentence = playQueue.take()
                if (!stopped) {
                    playSentence(sentence)
                    drainIfNoMore()
                }
            }
        } catch (_: InterruptedException) {
            // stop() 打断，退出线程
        } finally {
            exitSpeakerMode()
            writeFrames = 0
            preempted = false
            // 退场前交代队列，避免 stop 后紧接着 enqueue 丢醒
            synchronized(this) {
                threadRunning = false
                if (!released && playQueue.isNotEmpty()) {
                    JL_Log.i(
                        TAG, "runPlayLoop",
                        "player thread exiting with pending sentence, restart. queued=${playQueue.size}"
                    )
                    startPlayThreadLocked()
                }
            }
        }
    }

    private fun playSentence(sentence: Sentence) {
        if (stopped) {
            JL_Log.w(TAG, "playSentence", "drop sentence, player stopped.")
            return
        }
        var track: AudioTrack? = null
        var first = true
        var sentenceFrames = 0
        try {
            while (!stopped) {
                when (val chunk = sentence.takeChunk()) {
                    is AudioChunk -> {
                        if (first) {
                            first = false
                            if (!preempted) {
                                preempted = true
                                preemptHook?.invoke()
                            }
                            //播放模式与 AudioTrack usage 由 ensureTrack 按句子用途统一处理
                            val playingTrack = ensureTrack(sentence.useSpeaker)
                            if (playingTrack == null) {
                                JL_Log.w(TAG, "playSentence", "drop sentence, AudioTrack unavailable.")
                                return
                            }
                            track = playingTrack
                            applyRouting(playingTrack, sentence.useSpeaker)
                            try {
                                playingTrack.play()
                            } catch (e: Exception) {
                                JL_Log.w(TAG, "playSentence", "track.play() failed. ${e.message}")
                            }
                        }
                        val output = track ?: return
                        try {
                            val written = output.write(chunk.pcm, 0, chunk.pcm.size)
                            if (written <= 0) {
                                JL_Log.w(
                                    TAG, "playSentence",
                                    "track.write blocked, sentence aborted. ret=$written, " +
                                            "playState=${output.playState}, sdk=${Build.VERSION.SDK_INT}"
                                )
                                return
                            }
                            writeFrames += written / 2
                            sentenceFrames += written / 2
                        } catch (e: Exception) {
                            JL_Log.w(
                                TAG, "playSentence",
                                "track.write failed, abort sentence. ${e.message}"
                            )
                            return
                        }
                    }

                    is EndOfSentence -> break
                }
            }
            JL_Log.d(
                TAG, "playSentence",
                "sentence written. frames=$sentenceFrames (${sentenceFrames * 1000 / SAMPLE_RATE}ms), " +
                        "failed=${sentence.failed}"
            )
        } catch (_: InterruptedException) {
            JL_Log.w(TAG, "playSentence", "interrupted by stop. writtenFrames=$sentenceFrames")
            Thread.currentThread().interrupt()
        }
    }

    private fun drainIfNoMore() {
        val track = audioTrack
        if (track == null) {
            notifyPlayCompleted()
            return
        }
        val deadline = System.currentTimeMillis() + DRAIN_TIMEOUT_MS
        while (!stopped && !released && System.currentTimeMillis() < deadline) {
            if (playQueue.isNotEmpty()) return
            if (track.playbackHeadPosition >= writeFrames) {
                pauseTrack(track)
                notifyPlayCompleted()
                return
            }
            try {
                Thread.sleep(20)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
        pauseTrack(track)
        JL_Log.w(
            TAG, "drainIfNoMore",
            "drain timeout(${DRAIN_TIMEOUT_MS}ms). played=${track.playbackHeadPosition}, " +
                    "written=$writeFrames"
        )
        notifyPlayCompleted()
    }

    private fun notifyPlayCompleted() {
        isPlaying = false
        if (stopped || released) return
        //队列播空后立即恢复音频模式，避免通信模式一直占着通话路由
        exitSpeakerMode()
        JL_Log.d(TAG, "notifyPlayCompleted", "play completed.")
        onPlayCompleted?.invoke()
    }

    /**
     * 切到手机外放
     *
     * 只设置 AudioTrack.setPreferredDevice 不够：媒体类音频在部分系统
     * (Android 15 荣耀/OPPO)仍会被 A2DP 抢走，必须切到通信模式并锁定内置扬声器。
     * 进入前保存音频模式/音量/SCO 状态，[exitSpeakerMode] 中恢复。
     */
    @Synchronized
    private fun enterSpeakerMode() {
        if (speakerModeActive) return
        val am = getAudioManager() ?: return
        try {
            savedAudioMode = am.mode
            savedMusicVolume = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            savedVoiceCallVolume = am.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
            savedScoOn = isScoOn(am)
            //SCO 会抢走通信路由，外放期间先断开，退出时按需恢复
            if (savedScoOn) {
                am.stopBluetoothSco()
                am.setBluetoothScoOn(false)
            }
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            waitForMode(am, AudioManager.MODE_IN_COMMUNICATION)
            am.isSpeakerphoneOn = true
            waitForSpeakerphone(am, true)
            //setSpeakerphoneOn 只改通信路由标记，部分系统仍会把音频送给蓝牙，
            //Android 12 起显式锁定通信设备兜底
            setSpeakerAsCommunicationDevice(am)
            //切模式后系统可能又把 SCO 拉起来，再确认一次
            if (isScoOn(am)) {
                am.stopBluetoothSco()
                am.setBluetoothScoOn(false)
            }
            setSpeakerVolume(am)
            JL_Log.i(
                TAG, "enterSpeakerMode",
                "mode=${am.mode}, speakerphoneOn=${am.isSpeakerphoneOn}, " +
                        "musicVolume=${am.getStreamVolume(AudioManager.STREAM_MUSIC)}, " +
                        "voiceCallVolume=${am.getStreamVolume(AudioManager.STREAM_VOICE_CALL)}, " +
                        "savedScoOn=$savedScoOn"
            )
        } catch (e: Exception) {
            JL_Log.w(TAG, "enterSpeakerMode", "exception. ${e.message}")
        } finally {
            //即使部分设置失败也要走恢复流程，避免音频模式被永久改掉
            speakerModeActive = true
        }
    }

    /**
     * 退出手机外放，恢复进入前的音频状态
     */
    @Synchronized
    private fun exitSpeakerMode() {
        if (!speakerModeActive) return
        speakerModeActive = false
        val am = getAudioManager() ?: return
        try {
            am.isSpeakerphoneOn = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.clearCommunicationDevice()
            }
            if (savedScoOn) {
                savedScoOn = false
                am.startBluetoothSco()
                am.setBluetoothScoOn(true)
            }
            if (savedMusicVolume >= 0) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, savedMusicVolume, 0)
            }
            if (savedVoiceCallVolume >= 0) {
                am.setStreamVolume(AudioManager.STREAM_VOICE_CALL, savedVoiceCallVolume, 0)
            }
            am.mode = savedAudioMode
            //主线程上退出不做等待(可能来自 stop)，避免卡 UI；播放线程恢复时等路由真正回去
            if (Looper.myLooper() != Looper.getMainLooper()) {
                waitForMode(am, savedAudioMode)
            }
            JL_Log.i(
                TAG, "exitSpeakerMode",
                "mode=${am.mode}, speakerphoneOn=${am.isSpeakerphoneOn}"
            )
        } catch (e: Exception) {
            JL_Log.w(TAG, "exitSpeakerMode", "exception. ${e.message}")
        }
    }

    private fun getAudioManager(): AudioManager? =
        MyApplication.application.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private fun isScoOn(am: AudioManager): Boolean = try {
        am.isBluetoothScoOn
    } catch (_: Exception) {
        false
    }

    private fun waitForMode(am: AudioManager, targetMode: Int) {
        val deadline = System.currentTimeMillis() + ROUTE_CHECK_TIMEOUT_MS
        while (am.mode != targetMode && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(ROUTE_CHECK_INTERVAL_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }

    private fun waitForSpeakerphone(am: AudioManager, target: Boolean) {
        val deadline = System.currentTimeMillis() + ROUTE_CHECK_TIMEOUT_MS
        while (am.isSpeakerphoneOn != target && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(ROUTE_CHECK_INTERVAL_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }

    private fun setSpeakerAsCommunicationDevice(am: AudioManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        try {
            val speaker = am.availableCommunicationDevices
                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } ?: return
            val result = am.setCommunicationDevice(speaker)
            JL_Log.i(TAG, "setSpeakerAsCommunicationDevice", "setCommunicationDevice : $result")
        } catch (e: Exception) {
            JL_Log.w(TAG, "setSpeakerAsCommunicationDevice", "exception. ${e.message}")
        }
    }

    /**
     * 临时调整通话音量/媒体音量
     *
     * USAGE_VOICE_COMMUNICATION 播放受通话音量控制，音量过低时表现为外放无声。
     */
    private fun setSpeakerVolume(am: AudioManager) {
        val maxVoiceCallVolume = am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)
        if (maxVoiceCallVolume > 0) {
            val target = maxVoiceCallVolume * SPEAKER_VOLUME_PERCENT / 100
            am.setStreamVolume(AudioManager.STREAM_VOICE_CALL, target, 0)
            val actual = am.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
            if (actual != target) {
                //部分系统会静默忽略音量调整，回读确认便于现场定位"外放无声"
                JL_Log.w(
                    TAG, "setSpeakerVolume",
                    "voice call volume ignored. expect : $target, actual : $actual"
                )
            }
        }
        val maxMusicVolume = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (maxMusicVolume > 0) {
            am.setStreamVolume(
                AudioManager.STREAM_MUSIC,
                maxMusicVolume * SPEAKER_VOLUME_PERCENT / 100, 0
            )
        }
    }

    private fun applyRouting(track: AudioTrack, useSpeaker: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        try {
            if (useSpeaker) {
                val speaker = getAudioManager()?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    ?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                if (speaker != null) {
                    track.setPreferredDevice(speaker)
                    JL_Log.i(TAG, "applyRouting", "preferred = BUILTIN_SPEAKER")
                    return
                }
            }
            track.setPreferredDevice(null)
            JL_Log.i(TAG, "applyRouting", "preferred = null(default)")
        } catch (e: Exception) {
            JL_Log.w(TAG, "applyRouting", "exception. ${e.message}")
        }
    }

    private fun pauseTrack(track: AudioTrack) {
        try {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                track.pause()
            }
        } catch (_: Exception) {
        }
    }

    private fun stopTrack() {
        audioTrack?.let { track ->
            try {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.stop()
                }
            } catch (_: Exception) {
            }
        }
        JL_Log.i(
            TAG, "stopTrack",
            "stopped. played=${audioTrack?.playbackHeadPosition ?: -1}, written=$writeFrames"
        )
    }
}
