package com.jieli.bt.sdk.tool.recoder

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.ui.base.GlobalCoroutineScope
import com.jieli.jl_audio_decode.callback.OnEncodeStreamCallback
import com.jieli.jl_audio_decode.exceptions.OpusException
import com.jieli.jl_audio_decode.opus.OpusManager
import com.jieli.lib.audio.v2.JLAudioV2Codec
import com.jieli.lib.audio.v2.callback.OnStreamStateCallback
import com.jieli.lib.audio.v2.model.CodecParam
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import permissions.dispatcher.PermissionUtils
import java.nio.BufferOverflowException
import java.nio.ByteBuffer

/**
 * AudioRecoder
 * @author zqjasonZhong
 * @since 2025/6/17
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 音频录音器
 */
class AudioRecorder private constructor() {

    companion object {

        /**
         * 操作成功
         */
        const val ERR_NONE = 0

        /**
         * 缺少权限
         */
        const val ERR_MISSING_PERMISSION = 1

        /**
         * 操作中
         */
        const val ERR_IN_PROGRESS = 2

        /**
         * 音频录音机初始化失败
         */
        const val ERR_AUDIO_RECORD_INIT = 3

        /**
         * 录音数据异常
         */
        const val ERR_RECORD_DATA = 4

        /**
         * 编码器初始化失败
         */
        const val ERR_ENCODE_INIT = 5

        /**
         * 编码数据失败
         */
        const val ERR_ENCODE_FAIL = 6

        /**
         * 音频源: 麦克风
         */
        private const val AUDIO_SOURCE = MediaRecorder.AudioSource.MIC

        /**
         * 采样率: 16K
         */
        private const val SAMPLE_RATE = 16000

        /**
         * 声道: 单声道
         */
        private const val CHANNEL = AudioFormat.CHANNEL_IN_MONO

        /**
         * 位深度: PCM_16Bit
         */
        private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT

        /**
         * 通话翻译的JLA_v2参数
         */
        private val codecParam = CodecParam().apply {
            bitRate = 16000L
            frameLenIdx = 11
        }

        /**
         * 录音缓存默认大小
         *
         * 缓存要能容纳一次 AudioRecord.read 的数据：部分设备(如 Pixel 9)的读取粒度
         * 远大于 20ms/640 字节，固定 4KB 会在录音开始几百毫秒后写满。
         */
        private const val DEFAULT_CACHE_BUFFER_SIZE = 4096

        /**
         * 单例对象
         */
        @Volatile
        private var instance: AudioRecorder? = null

        fun getInstance(): AudioRecorder = instance ?: synchronized(AudioRecorder::class) {
            instance ?: AudioRecorder().also { instance = it }
        }
    }

    private val tag: String = AudioRecorder::class.java.simpleName

    /**
     * 录音对象
     */
    private var audioRecord: AudioRecord? = null

    /**
     * 缓存空间大小
     */
    private val bufferSize: Int

    /**
     * 录音封装
     */
    private var recordWrapper: RecordWrapper? = null

    /**
     * 录音线程
     */
    private var recordingThread: Thread? = null

    /**
     * 超时任务
     */
    private var timeoutJob: Job? = null

    init {
        var bufSize = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, AUDIO_FORMAT)
        if (bufSize == AudioRecord.ERROR || bufSize == AudioRecord.ERROR_BAD_VALUE) {
            bufSize = SAMPLE_RATE * 2 //备用值
        }
        bufferSize = bufSize
    }


    fun isRecording(): Boolean = recordWrapper?.isRecording() == true

    fun startRecording(
        context: Context,
        audioType: Int,
        blockSize: Int = 200,
        timeout: Long = 30000L,
        callback: OnRecordStateCallback
    ) {
        if (!PermissionUtils.hasSelfPermissions(context, Manifest.permission.RECORD_AUDIO)) {
            //没有录音权限
            JL_Log.e(tag, "startRecording", "Lack of recording permission.")
            callback.onError(ERR_MISSING_PERMISSION, "Lack of recording permission.")
            return
        }
        if (isRecording()) {
            JL_Log.e(tag, "startRecording", "Recording in progress.")
            callback.onError(ERR_IN_PROGRESS, "Recording in progress.")
            return
        }
        if (!initAudioRecord()) {
            JL_Log.e(tag, "startRecording", "Recorder initialization failed.")
            callback.onError(ERR_AUDIO_RECORD_INIT, "Recorder initialization failed.")
            return
        }
        recordWrapper = RecordWrapper(audioType, blockSize, timeout, callback)
        if (!recordWrapper!!.start()) {
            return
        }
        audioRecord!!.startRecording()
        recordWrapper?.onStart()
        startRecordThread()
        startTimeoutTask(timeout)
    }

    fun stopRecording() {
        stopRecording(ERR_NONE, "Success")
    }

    @SuppressLint("MissingPermission")
    private fun initAudioRecord(): Boolean {
        if (audioRecord == null) {
            audioRecord = AudioRecord(AUDIO_SOURCE, SAMPLE_RATE, CHANNEL, AUDIO_FORMAT, bufferSize)
        }
        return audioRecord?.state == AudioRecord.STATE_INITIALIZED
    }

    private fun releaseAudioRecord() {
        if (isRecording()) {
            audioRecord?.stop()
        }
        if (audioRecord?.state == AudioRecord.STATE_INITIALIZED) {
            audioRecord?.release()
        }
        audioRecord = null
    }

    private fun startTimeoutTask(timeout: Long) {
        if (timeout <= 0) return
        stopTimeoutTask()
        timeoutJob = GlobalCoroutineScope.applicationScope.launch(Dispatchers.IO) {
            delay(timeout)
            stopRecording()
        }
    }

    private fun stopTimeoutTask() {
        timeoutJob?.cancel()
        timeoutJob = null
    }

    private fun startRecordThread() {
        recordingThread = Thread({
            val buf = ByteArray(bufferSize / 2)
            while (recordWrapper != null) {
                val readSize = audioRecord?.read(buf, 0, buf.size) ?: -1
                if (readSize < 0) {
                    stopRecording(ERR_RECORD_DATA, "Abnormal recording data.")
                    break
                }
                if (readSize > 0) {
                    startTimeoutTask(recordWrapper?.timeout ?: 0)
                    recordWrapper?.writePcmData(buf.copyOfRange(0, readSize))
                }
            }
        }, "AudioRecorder Thread")
        recordingThread!!.start()
    }

    private fun stopRecordThread() {
        recordWrapper = null
        try {
            recordingThread?.join()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        recordingThread = null
    }

    private fun stopRecording(code: Int, message: String) {
        if (!isRecording()) return
        val wrapper = recordWrapper
        stopTimeoutTask()
        stopRecordThread()
        releaseAudioRecord()
        wrapper?.let {
            it.stop()
            if (code == 0) {
                it.onStop()
            } else {
                it.onError(code, message)
            }
        }
    }

    private inner class RecordWrapper(
        val audioType: Int,
        val blockSize: Int,
        val timeout: Long,
        val callback: OnRecordStateCallback
    ) {
        /**
         * 是否录音中
         */
        private var isRecording = false

        /**
         * OPUS编码器
         */
        private var opusManager: OpusManager? = null

        /**
         * JLA_v2编码器
         */
        private var jlaV2Codec: JLAudioV2Codec? = null

        /**
         * 缓存BUF
         *
         * 按需扩容：AudioRecord.read 的单次数据量因设备而异，固定容量会在
         * Google 设备(如 Pixel 9)上写满溢出，导致手机录音整段丢失。
         */
        private var cacheBuffer = ByteBuffer.allocate(
            maxOf(DEFAULT_CACHE_BUFFER_SIZE, bufferSize)
        )

        fun isRecording(): Boolean = isRecording

        fun start(): Boolean {
            if (audioType == Constants.AUDIO_TYPE_JLA_V2) {
                try {
                    jlaV2Codec = JLAudioV2Codec()
                } catch (e: RuntimeException) {
                    onError(ERR_ENCODE_INIT, "JLAudioV2Codec initialization failed.")
                    return false
                }
            } else if (audioType == Constants.AUDIO_TYPE_PCM) {
                //PCM 直通，无需编码器
            } else {
                try {
                    opusManager = OpusManager()
                } catch (e: OpusException) {
                    onError(ERR_ENCODE_INIT, "OpusManager initialization failed.")
                    return false
                }
            }
            if (audioType == Constants.AUDIO_TYPE_JLA_V2) {
                jlaV2Codec?.startEncodeStream(codecParam, object : OnStreamStateCallback {
                    override fun onStart() {

                    }

                    override fun onStop(message: String?) {
                        stopRecording()
                    }

                    override fun onError(code: Int, message: String?) {
                        stopRecording(ERR_ENCODE_FAIL, "code : $code, message : $message")
                    }

                    override fun onStreamData(data: ByteArray?) {
                        data?.let {
                            addAudioData(data)
                        }
                    }
                })
            } else {
                opusManager?.startEncodeStream(object : OnEncodeStreamCallback {
                    override fun onStart() {

                    }

                    override fun onComplete(message: String?) {
                        stopRecording()
                    }

                    override fun onError(code: Int, message: String?) {
                        stopRecording(ERR_ENCODE_FAIL, "code : $code, message : $message")
                    }

                    override fun onEncodeStream(data: ByteArray?) {
                        data?.let {
                            addAudioData(data)
                        }
                    }
                })
            }
            return true
        }

        fun writePcmData(pcmData: ByteArray) {
            when (audioType) {
                Constants.AUDIO_TYPE_JLA_V2 -> {
                    if (jlaV2Codec?.isEncoding == true) {
                        jlaV2Codec?.writeEncodeData(pcmData)
                    }
                }

                Constants.AUDIO_TYPE_PCM -> {
                    //PCM 直通，按分片大小直接回调
                    addAudioData(pcmData)
                }

                else -> {
                    if (opusManager?.isEncodeStream == true) {
                        opusManager?.writeEncodeStream(pcmData)
                    }
                }
            }
        }

        fun stop() {
            if (audioType == Constants.AUDIO_TYPE_JLA_V2) {
                if (jlaV2Codec?.isEncoding == true) {
                    jlaV2Codec?.stopEncodeStream()
                }
            } else {
                if (opusManager?.isEncodeStream == true) {
                    opusManager?.stopEncodeStream()
                }
            }
        }

        fun onStart() {
            cacheBuffer.clear()
            isRecording = true
            callback.onStart()
        }

        fun onStop() {
            resetParam()
            if (isRecording()) {
                isRecording = false
                callback.onStop()
            }
        }

        fun onError(code: Int, message: String) {
            JL_Log.e(tag, "onError", "code : $code, message : $message")
            resetParam()
            if (isRecording()) {
                isRecording = false
                callback.onError(code, message)
            }
        }

        private fun resetParam() {
            cacheBuffer.clear()
            jlaV2Codec?.release()
            jlaV2Codec = null
            opusManager?.release()
            opusManager = null
        }

        /**
         * 确保缓存能容纳本次写入
         *
         * 扩容时保留未读数据，容量按 2 倍增长。
         */
        private fun ensureCacheCapacity(required: Int) {
            val current = cacheBuffer
            val oldCapacity = current.capacity()
            if (required <= oldCapacity) return
            var capacity = oldCapacity
            while (capacity < required) {
                capacity = capacity shl 1
            }
            val expanded = ByteBuffer.allocate(capacity)
            current.flip()
            expanded.put(current)
            cacheBuffer = expanded
            JL_Log.d(
                tag, "ensureCacheCapacity",
                "expand cache buffer. $oldCapacity -> $capacity"
            )
        }

        private fun addAudioData(data: ByteArray) {
            if (!isRecording() || data.isEmpty() || blockSize <= 0) return
            try {
                ensureCacheCapacity(cacheBuffer.position() + data.size)
                cacheBuffer.put(data)
                //一次读取可能包含多个 block，必须循环取完：
                //部分设备(如 Pixel 9)的 read 粒度远大于 blockSize，只取一块会让
                //剩余数据不断累积，最终 put 溢出后整段录音数据被丢弃
                while (cacheBuffer.position() >= blockSize) {
                    cacheBuffer.flip()  //切换为读模式
                    val buf = ByteArray(blockSize)
                    cacheBuffer.get(buf) //读取块数据
                    callback.onRecord(audioType, buf)
                    cacheBuffer.compact() //压缩缓冲区，保留未读部分
                }
            } catch (e: BufferOverflowException) {
                JL_Log.e(tag, "addAudioData", "Buffer overflow: $e")
            } catch (e: Exception) {
                JL_Log.e(tag, "addAudioData", "Exception: $e")
            }
        }
    }
}