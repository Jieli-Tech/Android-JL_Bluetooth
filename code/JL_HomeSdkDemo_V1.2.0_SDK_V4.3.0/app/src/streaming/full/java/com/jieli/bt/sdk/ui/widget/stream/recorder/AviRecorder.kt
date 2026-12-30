package com.jieli.bt.sdk.ui.widget.stream.recorder

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.ReturnCode
import com.jieli.bluetooth.bean.command.streaming.data.FrameData
import com.jieli.bluetooth.bean.command.streaming.transfer.CameraParam
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.data.constant.HomeConstant
import com.jieli.bt.sdk.util.FileUtil
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * AviRecorder
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc AVI录制器
 */
class AviRecorder(private val context: Context) {

    companion object {
        private const val TAG = "AviRecorder"
        private const val DEFAULT_FPS = 25
        private const val MAX_QUEUE_SIZE = 500

        /**
         * 是否单独保存JPEG帧
         */
        private const val IS_SAVE_JPEG = false

        private val sdf = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
    }

    private val isRecording = AtomicBoolean(false)

    private var ffmpegSession: FFmpegSession? = null
    private var videoOutputStream: FileOutputStream? = null
    private var outputFilePath: String? = null
    private var outputDirPath: String? = null

    private var fps = DEFAULT_FPS
    private var frameCount = 0
    private var startTime = 0L

    private var frameQueue: LinkedBlockingQueue<FrameData>? = null
    private var writeThread: Thread? = null
    private val queueLock = Any()

    private val uiHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var listener: OnRecordListener? = null

    @Volatile
    private var isReleased = false

    fun isRecording(): Boolean = isRecording.get()

    fun getFrameCount(): Int = frameCount

    fun startRecording(listener: OnRecordListener): Boolean {
        if (isRecording()) {
            JL_Log.w(TAG, "startRecording", "Already recording")
            return false
        }
        isReleased = false
        return try {
            this.listener = listener
            createOutputStream()
            frameCount = 0
            fps = DEFAULT_FPS
            startTime = System.currentTimeMillis()
            isRecording.set(true)
            synchronized(queueLock) {
                val queue = LinkedBlockingQueue<FrameData>(MAX_QUEUE_SIZE)
                frameQueue = queue
                writeThread = Thread({ writeLoop(queue) }, "AviRecorder-WriteThread").also {
                    it.start()
                }
            }
            notifyRecordStart()
            JL_Log.d(TAG, "startRecording", "Recording started: $outputFilePath")
            true
        } catch (e: IOException) {
            stopRecording(
                ErrorCode.SUB_ERR_IO_EXCEPTION,
                "Failed to start recording: ${e.message}", null
            )
            false
        }
    }

    fun writeFrameData(frameData: FrameData?): Boolean {
        if (!isRecording()) return false
        val cameraParam = frameData?.peripheral as? CameraParam
        if (null == cameraParam) {
            JL_Log.w(TAG, "writeFrameData", "Peripheral type inconsistency.")
            return false
        }
        if (cameraParam.codec != Constants.VIDEO_TYPE_JPEG) {
            JL_Log.w(TAG, "writeFrameData", "Not JPEG encoding.")
            return false
        }
        val jpegData = frameData.data
        if (jpegData == null || jpegData.isEmpty()) {
            JL_Log.w(TAG, "writeFrameData", "Invalid JPEG data.")
            return false
        }
        val queue = synchronized(queueLock) { frameQueue } ?: return false
        return try {
            val added = queue.offer(frameData)
            if (!added) {
                JL_Log.w(
                    TAG, "writeFrameData",
                    "Frame queue is full, dropping frame (seq=${frameData.seq})."
                )
            }
            added
        } catch (e: Exception) {
            JL_Log.e(
                TAG, "writeFrameData",
                "Frame enqueue interrupted: ${e.message}, Lost frame : ${frameData.seq}"
            )
            false
        }
    }

    fun stopRecording(): Boolean =
        stopRecording(ErrorCode.ERR_NONE, "Success", outputFilePath)

    fun release() {
        isReleased = true
        if (isRecording()) {
            stopRecording()
        }
        uiHandler.removeCallbacksAndMessages(null)
        // 注意：不要取消正在执行的 AVI 转换，让 ffmpeg 正常收尾
        synchronized(queueLock) {
            writeThread?.interrupt()
            writeThread = null
            frameQueue?.clear()
            frameQueue = null
        }
        listener = null
    }

    private fun runInMainThread(runnable: () -> Unit) {
        if (Thread.currentThread() == Looper.getMainLooper().thread) {
            runnable()
        } else {
            uiHandler.post { runnable() }
        }
    }

    @Throws(IOException::class)
    private fun createOutputStream() {
        videoOutputStream?.let { closeOutputStream() }
        val dirPath = FileUtil.createFilePath(context, HomeConstant.DIR_RECORD)
        val dateStr = sdf.format(System.currentTimeMillis())
        val fileName = "REC_VID_$dateStr.tmp"
        val outputPath = dirPath + File.separator + fileName
        if (IS_SAVE_JPEG) {
            outputDirPath = FileUtil.createFilePath(context, HomeConstant.DIR_RECORD, dateStr)
        }
        outputFilePath = outputPath
        val outputFile = File(outputPath)
        deleteFile(outputPath)
        videoOutputStream = FileOutputStream(outputFile)
    }

    private fun closeOutputStream() {
        try {
            videoOutputStream?.close()
        } catch (e: IOException) {
            JL_Log.e(TAG, "closeOutputStream", "Failed to close stream: ${e.message}")
        } finally {
            videoOutputStream = null
        }
    }

    private fun writeLoop(queue: LinkedBlockingQueue<FrameData>) {
        JL_Log.d(TAG, "writeLoop", "Write thread started.")
        while (isRecording()) {
            try {
                val frameData = queue.take()
                processFrameData(frameData)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                JL_Log.w(TAG, "writeLoop", "Write thread interrupted.")
                break
            } catch (e: Exception) {
                JL_Log.e(TAG, "writeLoop", "Error in write loop: ${e.message}")
            }
        }
        JL_Log.d(TAG, "writeLoop", "Write thread stopped.")
    }

    private fun processFrameData(frameData: FrameData) {
        val cameraParam = frameData.peripheral as? CameraParam ?: return
        if (cameraParam.codec != Constants.VIDEO_TYPE_JPEG) return
        val jpegData = frameData.data
        if (jpegData == null || jpegData.isEmpty()) return
        if (cameraParam.fps > 0 && fps != cameraParam.fps) {
            fps = cameraParam.fps
        }
        try {
            val outputStream = videoOutputStream ?: return
            outputStream.write(jpegData)
            outputStream.flush()
            outputDirPath?.let { dirPath ->
                val jpegPath = "$dirPath${File.separator}frame_${frameData.seq}.jpg"
                val jpegFile = File(jpegPath)
                if (jpegFile.exists()) {
                    jpegFile.delete()
                }
                if (!FileUtil.bytesToFile(jpegData, jpegPath)) {
                    JL_Log.w(
                        TAG, "processFrameData",
                        "Failed to save frame(${frameData.seq})."
                    )
                }
            }
            frameCount++
            if (frameCount % 10 == 0) {
                notifyRecordProgress(frameCount, System.currentTimeMillis() - startTime)
            }
        } catch (e: IOException) {
            stopRecording(
                ErrorCode.SUB_ERR_IO_EXCEPTION,
                "Failed to write frame(${frameData.seq}) : ${e.message}", null
            )
        }
    }

    private fun stopRecording(code: Int, message: String, filePath: String?): Boolean {
        if (!isRecording.compareAndSet(true, false)) return false
        synchronized(queueLock) {
            writeThread?.let { thread ->
                thread.interrupt()
                try {
                    thread.join(1000)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    JL_Log.w(TAG, "stopRecording", "Wait for write thread interrupted.")
                }
            }
            writeThread = null
            frameQueue?.clear()
            frameQueue = null
        }
        closeOutputStream()
        if (code == ErrorCode.ERR_NONE) {
            val duration = System.currentTimeMillis() - startTime
            JL_Log.d(
                TAG, "stopRecording",
                "Recording stopped. Frames: $frameCount, Duration: ${duration}ms.\n" +
                        "outputFilePath : $outputFilePath"
            )
            convertToAvi()
        } else {
            notifyRecordStop("stopRecording", code, message, filePath)
        }
        return true
    }

    private fun convertToAvi() {
        val inputPath = outputFilePath
        if (inputPath == null || !File(inputPath).exists()) {
            notifyRecordStop(
                "convertToAvi", ErrorCode.SUB_ERR_NOT_FOUND_DATA,
                "Output file does not exist. $inputPath", null
            )
            return
        }
        val aviPath = inputPath.replace(".tmp", ".avi")
        val command = "-f image2pipe -framerate $fps -i \"$inputPath\" -c:v mjpeg -qscale:v 2 \"$aviPath\""
        JL_Log.d(TAG, "convertToAvi", "FFmpeg command: $command")
        ffmpegSession = FFmpegKit.executeAsync(command) { session ->
            ffmpegSession = null
            if (ReturnCode.isSuccess(session.getReturnCode())) {
                deleteFile(inputPath)
                outputFilePath = null
                notifyRecordStop("convertToAvi", ErrorCode.ERR_NONE, "AVI conversion successful", aviPath)
            } else {
                val errorMsg = session.getFailStackTrace()
                deleteFile(aviPath)
                notifyRecordStop(
                    "convertToAvi", ErrorCode.SUB_ERR_OP_FAILED,
                    "AVI conversion failed: $errorMsg", null
                )
            }
        }
    }

    private fun deleteFile(filePath: String?) {
        if (null == filePath) return
        val file = File(filePath)
        if (file.exists()) {
            FileUtil.deleteFile(file)
        }
    }

    private fun notifyRecordStart() {
        val currentListener = listener ?: return
        runInMainThread { currentListener.onRecordStart() }
    }

    private fun notifyRecordProgress(count: Int, duration: Long) {
        val currentListener = listener ?: return
        runInMainThread { currentListener.onRecordProgress(count, duration) }
    }

    private fun notifyRecordStop(
        method: String, code: Int, message: String, filePath: String?
    ) {
        if (code != ErrorCode.ERR_NONE) {
            deleteFile(outputFilePath)
            outputFilePath = null
        }
        val log = "($method) ---> code : ${Integer.toHexString(code)}, $message. filePath : $filePath."
        if (code == ErrorCode.ERR_NONE) {
            JL_Log.i(TAG, "notifyRecordStop", log)
        } else {
            JL_Log.e(TAG, "notifyRecordStop", log)
        }
        val currentListener = listener
        outputDirPath = null
        listener = null
        if (null == currentListener) return
        runInMainThread { currentListener.onRecordStop(code, message, filePath) }
    }
}
