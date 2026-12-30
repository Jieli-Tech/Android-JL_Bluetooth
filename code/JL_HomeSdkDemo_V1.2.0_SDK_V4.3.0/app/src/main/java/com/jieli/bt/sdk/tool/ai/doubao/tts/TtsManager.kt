package com.jieli.bt.sdk.tool.ai.doubao.tts

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.jieli.bluetooth.bean.translation.AudioData
import com.jieli.bluetooth.bean.translation.TranslationMode
import com.jieli.bluetooth.bean.translation.TranslationResult
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.MyApplication
import com.jieli.bt.sdk.data.constant.HomeConstant
import com.jieli.bt.sdk.data.result.StateResult
import com.jieli.bt.sdk.tool.ai.doubao.tts.model.TtsTask
import com.jieli.bt.sdk.tool.player.AudioPlayer
import com.jieli.bt.sdk.tool.translation.codec.AudioCodec
import com.jieli.bt.sdk.tool.translation.codec.JLAV2Codec
import com.jieli.bt.sdk.tool.translation.codec.OpusCodec
import com.jieli.bt.sdk.util.FileUtil
import com.jieli.bt.sdk.util.WavKit
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * TtsManager
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @since 2026/10/20
 * @desc TTS 任务队列管理器
 *
 * 后台串行执行 TTS 任务：译文文本 → TTS V3 流式合成 →
 *  - 本地播报：TtsStreamPlayer 边合成边播放；
 *  - 下发设备：AudioCodec 流式编码（OPUS/JLA_V2），按分包阈值逐包回调 onAudioData。
 *
 * 使用单例串行队列的原因：火山 TTS 单向流式单连接单会话，多个角色（左右耳/主从）
 * 并发合成会触发 "session number limit exceeded"。
 */
class TtsManager private constructor() {

    companion object {
        private const val TAG = "TtsManager"
        const val STATE_IDLE = 0
        const val STATE_WORKING = 1

        /** 流式编码结束看门狗：编码线程异常未回调时强制收尾 */
        private const val ENCODE_STOP_TIMEOUT_MS = 2000L

        /**
         * 编码结束前等待异步编码队列排空的时间
         *
         * 流式编码器内部通过队列异步消费 PCM，写完立即 stop 只会编出首帧。
         */
        private const val ENCODE_FLUSH_DRAIN_MS = 300L

        /** 单条 TTS 任务总超时，防止一次卡死永久冻结串行队列 */
        private const val TTS_TASK_TIMEOUT_MS = 20000L

        /**
         * 合成“无进展”看门狗：连续这么久既无音频分片也无终态回调（典型：服务端静默掐断会话），
         * 判定卡死并强制收尾。必须小于上层翻译会话看门狗。
         */
        private const val SYNTH_STALL_TIMEOUT_MS = 4000L

        private const val TASK_POLL_INTERVAL_MS = 300L
        private const val IDLE_POLL_TIMEOUT_MS = 50L
        private const val OLD_THREAD_JOIN_TIMEOUT_MS = 300L

        @Volatile
        private var instance: TtsManager? = null

        fun getInstance(): TtsManager {
            return instance ?: synchronized(this) {
                instance ?: TtsManager().also { instance = it }
            }
        }

        private val DATE_FORMAT = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ENGLISH)
    }

    private var handleThread: HandleThread? = null
    private var stateCallback: ((Int) -> Unit)? = null
    private var workState: Int = STATE_IDLE

    /**
     * 流式下发分包阈值（每个 AudioData 载荷攒到该字节数再上抛）
     *
     * 0 = 使用 AudioData 默认 blockMtu
     */
    @Volatile
    private var streamBlockMtu: Int = 0

    fun setStreamBlockMtu(mtu: Int) {
        streamBlockMtu = mtu
    }

    fun isCreateTts(): Boolean = handleThread?.isCreateTts == true

    /**
     * 是否仍有待合成/待编码任务（队列非空或正在处理）
     */
    fun isBusy(): Boolean = handleThread?.hasPendingTask() == true

    fun isIdleState(): Boolean = handleThread?.isIdleState ?: true

    fun setStateCallback(callback: ((Int) -> Unit)?) {
        stateCallback = callback
    }

    fun addTask(task: TtsTask): Boolean {
        val thread = handleThread
        if (thread == null || !thread.isWorking) {
            // 旧线程正在退出但 socket 可能尚未完全关闭，等它退出再建新线程，
            // 否则会短暂存在两个 TTS 会话 → 服务端按会话上限拒绝新会话
            if (thread != null && thread.isAlive) {
                try {
                    thread.join(OLD_THREAD_JOIN_TIMEOUT_MS)
                } catch (_: InterruptedException) {
                }
            }
            JL_Log.d(TAG, "addTask", "create handle thread")
            handleThread = HandleThread(this::postWorkState)
            handleThread?.start()
        }
        val ret = handleThread?.addTtsTask(task) ?: false
        if (ret) {
            postWorkState(STATE_WORKING)
        }
        return ret
    }

    fun stop() {
        JL_Log.d(TAG, "stop", "stop tts thread")
        handleThread?.let {
            if (it.isWorking) it.stopThread()
            postWorkState(STATE_IDLE)
        }
        handleThread = null
    }

    private fun postWorkState(state: Int) {
        if (workState != state) {
            workState = state
            stateCallback?.invoke(workState)
        }
    }

    private inner class HandleThread(
        private val stateCallback: (Int) -> Unit
    ) : Thread("tts_handle_thread") {

        private val ttsGenerator = TtsGenerator()
        private val taskQueue = LinkedBlockingQueue<TtsTask>()
        private val uiHandler = Handler(Looper.getMainLooper())

        /**
         * 流式播放器（本地 A2DP/外放播报；与 handle 线程同生命周期，任务间串行播放）
         */
        private val streamPlayer = TtsStreamPlayer().apply {
            preemptHook = { AudioPlayer.getInstance().stop() }
            onPlayCompleted = {
                JL_Log.i(TAG, "streamPlayer", "local TTS playback completed.")
            }
        }

        @Volatile
        private var activeEncodeSession: StreamEncodeSession? = null

        @Volatile
        var isWorking: Boolean = false
            private set

        @Volatile
        var isCreateTts: Boolean = false
            private set

        @Volatile
        var isIdleState: Boolean = true
            private set

        private var isQueueEmpty: Boolean = true
        private var threadState: Int = STATE_IDLE

        @Volatile
        private var taskCompleted: Boolean = false

        @Volatile
        private var destFinalized: Boolean = false

        @Volatile
        private var lastSynthProgressMs: Long = 0L

        @Volatile
        private var currentTask: TtsTask? = null

        private val taskCompletion = Object()

        override fun start() {
            isWorking = true
            super.start()
        }

        override fun run() {
            try {
                while (isWorking) {
                    val task = taskQueue.poll(IDLE_POLL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    if (task != null) {
                        currentTask = task
                        isQueueEmpty = false
                        isIdleState = false
                        postThreadState(STATE_WORKING)
                        handleTtsTask(task)
                        currentTask = null
                        isQueueEmpty = taskQueue.isEmpty()
                        isIdleState = isQueueEmpty && !isCreateTts
                        if (isIdleState) postThreadState(STATE_IDLE)
                        continue
                    }
                    isQueueEmpty = taskQueue.isEmpty()
                    isIdleState = isQueueEmpty && !isCreateTts
                    if (isIdleState) postThreadState(STATE_IDLE)
                }
            } catch (_: InterruptedException) {
                // 线程被中断 → 退出
            } finally {
                taskQueue.clear()
                currentTask = null
                isQueueEmpty = true
                isIdleState = true
                isWorking = false
                streamPlayer.stop()
                ttsGenerator.forceStop()
                activeEncodeSession?.abort()
                activeEncodeSession = null
                uiHandler.removeCallbacksAndMessages(null)
            }
        }

        fun stopThread() {
            taskQueue.clear()
            isWorking = false
            // 立即释放 TTS socket，避免旧线程与新线程会话重叠
            ttsGenerator.forceStop()
            activeEncodeSession?.abort()
            activeEncodeSession = null
            streamPlayer.stop()
            wakeTaskWait()
        }

        fun hasPendingTask(): Boolean = isCreateTts || taskQueue.isNotEmpty()

        fun addTtsTask(task: TtsTask): Boolean {
            if (!isWorking) return false
            return try {
                taskQueue.put(task)
                true
            } catch (_: InterruptedException) {
                false
            }
        }

        private fun postThreadState(state: Int) {
            if (this.threadState != state) {
                this.threadState = state
                stateCallback(state)
            }
        }

        private fun handleTtsTask(task: TtsTask) {
            taskCompleted = false
            destFinalized = false
            lastSynthProgressMs = SystemClock.uptimeMillis()
            isCreateTts = true
            val filePaths = mutableListOf<String>()
            try {
                synthesizedDestText(task, filePaths)
                if (!taskCompleted) {
                    waitTaskTermination(task, filePaths)
                }
            } catch (t: Throwable) {
                JL_Log.w(TAG, "handleTtsTask", "exception: ${t.message}")
                if (!taskCompleted) {
                    taskCompleted = true
                    callbackTtsError(
                        task, ErrorCode.SUB_ERR_OP_FAILED,
                        "TTS task exception: ${t.message}", filePaths
                    )
                }
            } finally {
                isCreateTts = false
            }
        }

        private fun waitTaskTermination(task: TtsTask, filePaths: MutableList<String>) {
            val deadline = SystemClock.uptimeMillis() + TTS_TASK_TIMEOUT_MS
            var abortReason = ""
            synchronized(taskCompletion) {
                while (!taskCompleted && isWorking) {
                    val now = SystemClock.uptimeMillis()
                    if (now >= deadline) {
                        abortReason = "task watchdog timeout"
                        break
                    }
                    if (now - lastSynthProgressMs >= SYNTH_STALL_TIMEOUT_MS) {
                        abortReason = "synth stall timeout"
                        break
                    }
                    try {
                        (taskCompletion as Object).wait(
                            minOf(TASK_POLL_INTERVAL_MS, deadline - now).coerceAtLeast(1L)
                        )
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
            if (!taskCompleted && isWorking) {
                JL_Log.w(TAG, "handleTtsTask", "$abortReason, abort current task.")
                abortTask(task, filePaths)
            }
        }

        private fun touchSynthProgress() {
            lastSynthProgressMs = SystemClock.uptimeMillis()
        }

        private fun signalTaskCompleted() {
            synchronized(taskCompletion) {
                taskCompleted = true
                (taskCompletion as Object).notifyAll()
            }
        }

        private fun wakeTaskWait() {
            synchronized(taskCompletion) {
                (taskCompletion as Object).notifyAll()
            }
        }

        private fun abortTask(task: TtsTask, filePaths: MutableList<String>) {
            if (taskCompleted) return
            taskCompleted = true
            ttsGenerator.forceStop()
            activeEncodeSession?.abort()
            activeEncodeSession = null
            streamPlayer.stop()
            if (!destFinalized) {
                // 译文文字已产出 → 兜底上抛纯文本，防止卡死超时把整句文字丢掉
                destFinalized = true
                task.translationResult.translationTTSData = null
                callbackTtsSuccess(task, filePaths)
            }
            signalTaskCompleted()
        }

        private fun synthesizedDestText(task: TtsTask, filePaths: MutableList<String>) {
            val destLanguage = task.translationResult.destLanguage
            val destText = task.translationResult.translationText
            val request = task.buildTtsRequest(destText, destLanguage)
            if (request == null) {
                callbackTtsError(task, ErrorCode.SUB_ERR_PARAMETER, "No TTS Text.", filePaths)
                return
            }

            // 本地播报：整段作为一个 Sentence 流式送入播放器（首片即播）
            val sentence = if (task.isLocalPlay) Sentence() else null
            sentence?.let { s ->
                //外放属性跟随句子入队，避免多个任务交替时改到别的句子
                s.useSpeaker = task.isUseSpeaker
                streamPlayer.enqueue(s)
            }

            // 下发设备：流式编码 + 按分包阈值攒包上抛
            val encodeSession: StreamEncodeSession? = if (!task.isLocalPlay) {
                StreamEncodeSession(task, resolveEncodeBlockMtu(task)).also {
                    activeEncodeSession = it
                }
            } else null

            val finalizeDest = Runnable {
                if (destFinalized || taskCompleted) return@Runnable
                destFinalized = true
                activeEncodeSession = null
                // 流式音频包已逐包上抛，这里置空避免 SDK 再收到整块大包
                task.translationResult.translationTTSData = null
                uiHandler.post {
                    if (taskCompleted) return@post
                    callbackTtsSuccess(task, filePaths)
                    // 本地播报在后台继续播放，队列可以继续处理下一句
                    signalTaskCompleted()
                }
            }
            encodeSession?.onFinished = { finalizeDest.run() }
            encodeSession?.onFailed = { code, msg ->
                JL_Log.w(TAG, "synthesizedDestText", "encode failed. code=$code, $msg")
                finalizeDest.run()
            }
            encodeSession?.start()

            ttsGenerator.start(request) { stateResult ->
                if (taskCompleted) return@start
                when (stateResult.state) {
                    StateResult.STATE_WORKING -> {
                        touchSynthProgress()
                        val pcmData = stateResult.data ?: return@start
                        if (pcmData.isEmpty()) return@start
                        if (sentence != null) {
                            sentence.putChunk(pcmData)
                        } else {
                            encodeSession?.write(pcmData)
                        }
                    }

                    StateResult.STATE_FINISH -> {
                        touchSynthProgress()
                        val isSuccess = stateResult.isSuccess()
                        val fullPcm = stateResult.data
                        if (!isSuccess) {
                            // 合成失败：中止编码器，避免把空音频当成“成功结束”下发
                            JL_Log.w(
                                TAG, "synthesizedDestText",
                                "TTS failed. code=${CommonUtil.formatInt(stateResult.code)}, " +
                                        stateResult.message
                            )
                            encodeSession?.abort()
                            activeEncodeSession = null
                            sentence?.finish(false)
                            callbackTtsError(
                                task, stateResult.code, stateResult.message, filePaths
                            )
                            return@start
                        }
                        if (fullPcm != null && fullPcm.isNotEmpty()) {
                            val wavFilePath = saveDestWav(task, fullPcm)
                            if (wavFilePath != null) filePaths.add(wavFilePath)
                        }
                        if (encodeSession != null) {
                            encodeSession.finish()
                        } else {
                            sentence?.finish(fullPcm != null && fullPcm.isNotEmpty())
                            finalizeDest.run()
                        }
                    }
                }
            }
        }

        private fun saveDestWav(task: TtsTask, pcm: ByteArray): String? {
            val dirPath = FileUtil.createFilePath(
                MyApplication.application, HomeConstant.DIR_TRANSLATION
            )
            if (dirPath.isEmpty()) {
                JL_Log.w(TAG, "saveDestWav", "translation dir is unavailable, skip saving.")
                return null
            }
            val filename = "tts_dest_${task.translationResult.id}_${DATE_FORMAT.format(Date())}"
            val wavFilePath = "$dirPath${File.separator}$filename.wav"
            return if (WavKit.pcmToWav(pcm, wavFilePath)) {
                wavFilePath
            } else {
                JL_Log.w(TAG, "saveDestWav", "Failed to save wav file. $wavFilePath")
                null
            }
        }

        /**
         * 解析流式下发分包阈值
         *
         * 优先取外部注入的设备端接收 MTU；未注入时使用 AudioData 默认 blockMtu（OPUS=200/JLA_V2=210）
         */
        private fun resolveEncodeBlockMtu(task: TtsTask): Int {
            val injected = this@TtsManager.streamBlockMtu
            return if (injected > 0) {
                injected
            } else {
                task.translationResult.translationTTSData?.blockMtu ?: 200
            }
        }

        private inner class StreamEncodeSession(
            private val task: TtsTask,
            private val batchSize: Int
        ) {
            private val source: Int = task.audioSource
            private val type: Int = if (task.audioType == Constants.AUDIO_TYPE_JLA_V2) {
                Constants.AUDIO_TYPE_JLA_V2
            } else {
                Constants.AUDIO_TYPE_OPUS
            }
            private val codec: AudioCodec = when (type) {
                Constants.AUDIO_TYPE_JLA_V2 -> JLAV2Codec(TranslationMode.MODE_IDLE)
                else -> OpusCodec(TranslationMode.MODE_IDLE)
            }

            private val lock = Object()
            private val buffer = ByteArrayOutputStream()

            /**
             * 待编码的 PCM 缓存，保证按编码器要求的帧大小写入
             */
            private val pcmLock = Object()
            private val pcmBuffer = ByteArrayOutputStream()

            /**
             * 已写入编码器的 PCM 字节数
             */
            @Volatile
            private var pcmWriteBytes: Long = 0L

            /**
             * 编码器拒绝接收的 PCM 字节数
             */
            @Volatile
            private var pcmWriteFailedBytes: Long = 0L

            /**
             * 编码器已输出的字节数
             */
            @Volatile
            private var encodedBytes: Long = 0L

            @Volatile
            private var feeding: Boolean = false

            @Volatile
            private var finished: Boolean = false

            private val stallWatchdog = Runnable { onEncodeFinished() }

            /**
             * 延迟停止编码器，等待异步编码队列排空
             */
            private val stopEncodeTask = Runnable {
                if (finished) return@Runnable
                codec.stopEncodeStream()
            }

            var onFinished: (() -> Unit)? = null
            var onFailed: ((Int, String) -> Unit)? = null

            fun start() {
                if (finished) return
                feeding = true
                codec.startEncodeStream(object : AudioCodec.OnEncodeStreamCallback {
                    override fun onStart(type: Int) {}

                    override fun onEncodeStream(type: Int, data: ByteArray) {
                        if (data.isNotEmpty()) append(data)
                    }

                    override fun onStop(type: Int, result: String) {
                        JL_Log.d(TAG, "StreamEncodeSession", "encode onStop. result: $result")
                        onEncodeFinished()
                    }

                    override fun onError(type: Int, code: Int, message: String) {
                        JL_Log.w(TAG, "StreamEncodeSession", "encode onError. code=$code, $message")
                        onEncodeFailed(code, message)
                    }
                })
            }

            fun write(pcm: ByteArray) {
                if (pcm.isEmpty() || !feeding || finished) return
                val frameBytes = codec.pcmFrameBytes
                if (frameBytes <= 0) {
                    pcmWriteBytes += pcm.size
                    if (!codec.writePcmData(pcm)) {
                        pcmWriteFailedBytes += pcm.size
                    }
                    return
                }
                // 编码器按帧消费 PCM，整段写入只会编出首帧，这里按帧切分后逐帧写入
                synchronized(pcmLock) {
                    pcmBuffer.write(pcm)
                    val pending = pcmBuffer.toByteArray()
                    pcmBuffer.reset()
                    var offset = 0
                    while (pending.size - offset >= frameBytes) {
                        pcmWriteBytes += frameBytes
                        val frame = pending.copyOfRange(offset, offset + frameBytes)
                        if (!codec.writePcmData(frame)) {
                            pcmWriteFailedBytes += frameBytes
                        }
                        offset += frameBytes
                    }
                    if (offset < pending.size) {
                        pcmBuffer.write(pending, offset, pending.size - offset)
                    }
                }
            }

            fun finish() {
                if (finished) return
                feeding = false
                flushPcmRemainder()
                // 编码器内部异步消费队列，立即 stop 会丢掉队列中尚未编码的 PCM
                uiHandler.removeCallbacks(stopEncodeTask)
                uiHandler.postDelayed(stopEncodeTask, ENCODE_FLUSH_DRAIN_MS)
                armStallWatchdog()
            }

            /**
             * 把不足一帧的尾部 PCM 补零后写入编码器
             */
            private fun flushPcmRemainder() {
                val frameBytes = codec.pcmFrameBytes
                if (frameBytes <= 0) return
                val remainder: ByteArray = synchronized(pcmLock) {
                    val data = pcmBuffer.toByteArray()
                    pcmBuffer.reset()
                    data
                }
                if (remainder.isEmpty()) return
                val frame = ByteArray(frameBytes)
                System.arraycopy(remainder, 0, frame, 0, minOf(remainder.size, frameBytes))
                pcmWriteBytes += frame.size
                if (!codec.writePcmData(frame)) {
                    pcmWriteFailedBytes += frame.size
                }
            }

            fun abort() {
                if (finished) return
                finished = true
                feeding = false
                uiHandler.removeCallbacks(stopEncodeTask)
                disarmStallWatchdog()
                onFinished = null
                onFailed = null
                releaseCodec()
            }

            private fun append(data: ByteArray) {
                if (finished) return
                touchSynthProgress()
                encodedBytes += data.size
                val packets = mutableListOf<AudioData>()
                synchronized(lock) {
                    buffer.write(data)
                    val buf = buffer.toByteArray()
                    buffer.reset()
                    var offset = 0
                    while (buf.size - offset >= batchSize) {
                        packets.add(
                            AudioData(source, type, buf.copyOfRange(offset, offset + batchSize))
                        )
                        offset += batchSize
                    }
                    if (offset < buf.size) buffer.write(buf, offset, buf.size - offset)
                }
                packets.forEach { packet ->
                    uiHandler.post { task.callback?.onAudioData(task.translationResult, packet) }
                }
                if (!feeding) armStallWatchdog()
            }

            private fun flushLast() {
                val tail: ByteArray = synchronized(lock) {
                    val t = buffer.toByteArray()
                    buffer.reset()
                    t
                }
                if (tail.isNotEmpty()) {
                    encodedBytes += tail.size
                    val packet = AudioData(source, type, tail)
                    uiHandler.post { task.callback?.onAudioData(task.translationResult, packet) }
                }
            }

            private fun armStallWatchdog() {
                uiHandler.removeCallbacks(stallWatchdog)
                uiHandler.postDelayed(stallWatchdog, ENCODE_STOP_TIMEOUT_MS)
            }

            private fun disarmStallWatchdog() {
                uiHandler.removeCallbacks(stallWatchdog)
            }

            private fun onEncodeFinished() {
                if (finished) return
                finished = true
                feeding = false
                disarmStallWatchdog()
                uiHandler.removeCallbacks(stopEncodeTask)
                flushLast()
                releaseCodec()
                JL_Log.i(
                    TAG, "StreamEncodeSession",
                    "encode finished. pcm bytes: $pcmWriteBytes, " +
                            "failed bytes: $pcmWriteFailedBytes, encoded bytes: $encodedBytes"
                )
                onFinished?.invoke()
            }

            private fun onEncodeFailed(code: Int, message: String) {
                if (finished) return
                finished = true
                feeding = false
                disarmStallWatchdog()
                releaseCodec()
                onFailed?.invoke(code, message)
            }

            private fun releaseCodec() {
                uiHandler.removeCallbacks(stopEncodeTask)
                try {
                    codec.stopEncodeStream()
                } catch (_: Exception) {
                }
                try {
                    codec.release()
                } catch (_: Exception) {
                }
            }
        }

        private fun callbackTtsError(
            task: TtsTask, code: Int, message: String,
            filePaths: List<String>
        ) {
            JL_Log.w(TAG, "callbackTtsError", "code: ${CommonUtil.formatInt(code)}, $message")
            val callback = task.callback
            if (callback != null) {
                uiHandler.post { callback.onError(task.translationResult, code, message) }
            }
            for (filePath in filePaths) {
                FileUtil.deleteFile(File(filePath))
            }
            signalTaskCompleted()
        }

        private fun callbackTtsSuccess(task: TtsTask, filePaths: List<String>) {
            val callback = task.callback
            if (callback != null) {
                val paths = if (filePaths.isNotEmpty()) filePaths.toTypedArray() else null
                uiHandler.post { callback.onStop(task.translationResult, paths) }
            }
        }
    }
}
