package com.jieli.bt.sdk.ui.widget.stream.decoder

import android.graphics.Bitmap
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.FFmpegSession
import com.jieli.bluetooth.bean.command.streaming.data.FrameData
import com.jieli.bluetooth.bean.command.streaming.transfer.CameraParam
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.MyApplication
import com.jieli.bt.sdk.tool.streaming.FFmpegUtil
import java.io.Closeable
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * H264Decoder
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc H264解码器
 */
class H264Decoder : BaseDecoder() {

    private val frameQueue = LinkedBlockingQueue<FrameData>()
    private val writeFrameQueue = LinkedBlockingQueue<FrameData>()

    private var ffmpegSession: FFmpegSession? = null
    private var stdinPipePath: String? = null
    private var stdoutPipePath: String? = null
    private var stdinStream: FileOutputStream? = null
    private var stdoutStream: FileInputStream? = null

    private var writeThread: Thread? = null
    private var readThread: Thread? = null

    @Volatile
    private var dropFrames = false

    @Volatile
    private var droppedFrameCount = 0

    private val stopNotified = AtomicBoolean(false)

    override fun getCodec(): Int = Constants.VIDEO_TYPE_H264

    override fun start(listener: OnDecoderListener) {
        if (isDecoding()) {
            JL_Log.w(tag, "start", "The decoder is already running.")
            return
        }
        super.start(listener)
        stopNotified.set(false)
        initFfmpeg()
    }

    override fun writeFrame(frameData: FrameData): Boolean {
        if (!isDecoding() || null == ffmpegSession) return false
        return addFrameData(frameData)
    }

    override fun stop(): Boolean {
        if (!isDecoding()) return false
        stopTransfer(ErrorCode.ERR_NONE, ErrorCode.code2Msg(ErrorCode.ERR_NONE))
        return true
    }

    private fun initFfmpeg() {
        releaseFfmpeg()
        try {
            val context = MyApplication.application
            stdinPipePath = FFmpegKitConfig.registerNewFFmpegPipe(context)
            stdoutPipePath = FFmpegKitConfig.registerNewFFmpegPipe(context)
            val command = "-f h264 -i $stdinPipePath -f rawvideo -pix_fmt rgba $stdoutPipePath"
            JL_Log.d(tag, "initFfmpeg", "FFmpeg command: $command")
            ffmpegSession = FFmpegKit.executeAsync(command) { session ->
                JL_Log.d(
                    tag, "initFfmpeg",
                    "FFmpeg session completed with return code: ${session.returnCode}"
                )
                val retCode = session.getReturnCode()
                val code: Int
                val message: String
                if (retCode != null && retCode.isValueSuccess) {
                    code = ErrorCode.ERR_NONE
                    message = ErrorCode.code2Msg(code)
                } else if (retCode != null && retCode.isValueCancel) {
                    code = ErrorCode.SUB_ERR_OPERATION_CANCEL
                    message = ErrorCode.code2Msg(code)
                } else {
                    code = ErrorCode.SUB_ERR_OP_FAILED
                    message = "FFmpeg execution failed:  ${session.getFailStackTrace()}"
                }
                stopTransfer(code, message)
            }

            stdinStream = FileOutputStream(stdinPipePath)
            stdoutStream = FileInputStream(stdoutPipePath)
            isDecoding.set(true)

            writeThread = Thread({ writeLoop() }, "H264-WriteThread").also { it.start() }
            readThread = Thread({ readLoop() }, "H264-ReadThread").also { it.start() }
            onDecoderStart()
        } catch (e: Exception) {
            JL_Log.e(tag, "initFfmpeg", "Failed: ${e.message}")
            releaseFfmpeg()
        }
    }

    private fun releaseFfmpeg() {
        frameQueue.clear()
        writeFrameQueue.clear()
        dropFrames = false
        droppedFrameCount = 0

        shutdownThread(writeThread, "writeThread")
        writeThread = null
        shutdownThread(readThread, "readThread")
        readThread = null

        ffmpegSession?.let { session ->
            try {
                FFmpegKit.cancel(session.getSessionId())
            } catch (ignore: Exception) {
            }
        }
        ffmpegSession = null

        closeStream(stdinStream, "stdinStream")
        stdinStream = null
        closeStream(stdoutStream, "stdoutStream")
        stdoutStream = null

        closePipe(stdinPipePath, "stdinPipePath")
        stdinPipePath = null
        closePipe(stdoutPipePath, "stdoutPipePath")
        stdoutPipePath = null
    }

    private fun closeStream(stream: Closeable?, name: String) {
        if (null == stream) return
        try {
            stream.close()
        } catch (e: Exception) {
            JL_Log.e(tag, "closeStream", "Error closing $name: ${e.message}")
        }
    }

    private fun closePipe(pipePath: String?, name: String) {
        if (null == pipePath) return
        try {
            FFmpegKitConfig.closeFFmpegPipe(pipePath)
        } catch (e: Exception) {
            JL_Log.e(tag, "closePipe", "Error closing $name: ${e.message}")
        }
    }

    private fun shutdownThread(thread: Thread?, name: String) {
        if (null == thread) return
        thread.interrupt()
        try {
            thread.join(1000)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            JL_Log.w(tag, "shutdownThread", "$name join interrupted")
        }
    }

    private fun stopTransfer(code: Int, message: String) {
        if (!stopNotified.compareAndSet(false, true)) return
        releaseFfmpeg()
        onDecoderStop(code, message)
    }

    private fun writeLoop() {
        JL_Log.d(tag, "writeLoop", "Write thread started")
        var fps = 30
        while (isDecoding() && !Thread.currentThread().isInterrupted) {
            val input = stdinStream
            if (null == input) {
                JL_Log.w(tag, "writeLoop", "stdinStream is null, exiting write loop")
                return
            }
            try {
                val frame = frameQueue.take()
                val param = frame.peripheral
                if (param is CameraParam && param.fps > 0) {
                    fps = param.fps
                }
                val frameData = frame.data
                if (frameData != null && frameData.isNotEmpty()) {
                    if (dropFrames) {
                        if (FFmpegUtil.isKeyFrame(frameData)) {
                            dropFrames = false
                            droppedFrameCount = 0
                            JL_Log.d(
                                tag, "writeLoop",
                                "Found I-frame, resuming decoding. seq=${frame.seq}"
                            )
                        } else {
                            droppedFrameCount++
                            // 防止无限丢帧：如果丢帧数超过fps*2，则停止丢帧
                            if (droppedFrameCount >= fps * 2) {
                                dropFrames = false
                                droppedFrameCount = 0
                                JL_Log.w(
                                    tag, "writeLoop",
                                    "Dropped frame count exceeds limit, resuming decoding. seq=${frame.seq}"
                                )
                            } else if (containsSpsOrPps(frameData)) {
                                JL_Log.d(
                                    tag, "writeLoop",
                                    "Retaining SPS/PPS during frame drop. seq=${frame.seq}"
                                )
                            } else {
                                JL_Log.d(
                                    tag, "writeLoop",
                                    "Dropping P-frame due to previous I-frame failure. " +
                                            "seq=${frame.seq}, droppedCount=$droppedFrameCount"
                                )
                                continue
                            }
                        }
                    }
                    input.write(frameData)
                    input.flush()
                    writeFrameQueue.offer(frame)
                } else {
                    JL_Log.w(tag, "writeLoop", "Received empty frame data")
                }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                JL_Log.d(tag, "writeLoop", "Write thread interrupted")
                break
            } catch (e: Exception) {
                JL_Log.e(tag, "writeLoop", "Error: ${e.message}")
                break
            }
        }
        JL_Log.d(tag, "writeLoop", "Write thread stopped")
    }

    private fun readLoop() {
        JL_Log.d(tag, "readLoop", "Read thread started")
        while (isDecoding() && !Thread.currentThread().isInterrupted) {
            val output = stdoutStream
            if (null == output) {
                JL_Log.w(tag, "readLoop", "stdoutStream is null, exiting read loop")
                break
            }
            val frameData = try {
                writeFrameQueue.poll() ?: run {
                    Thread.sleep(10)
                    continue
                }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                JL_Log.d(tag, "readLoop", "Read thread interrupted while waiting for frame")
                break
            }

            val cameraParam = frameData.peripheral as? CameraParam
            if (null == cameraParam) {
                JL_Log.w(tag, "readLoop", "Invalid peripheral parameter type")
                continue
            }
            // 必须使用编码分辨率读取管道数据，ffmpeg不会按视图尺寸缩放
            val videoWidth = cameraParam.width
            val videoHeight = cameraParam.height
            if (videoWidth <= 0 || videoHeight <= 0) {
                JL_Log.w(
                    tag, "readLoop",
                    "Invalid video dimensions: ${videoWidth}x$videoHeight"
                )
                continue
            }
            val frameSize = videoWidth * videoHeight * 4
            val rgbaBuffer = ByteArray(frameSize)
            try {
                var totalRead = 0
                while (totalRead < frameSize && isDecoding() &&
                    !Thread.currentThread().isInterrupted
                ) {
                    val read = output.read(rgbaBuffer, totalRead, frameSize - totalRead)
                    if (read == -1) {
                        JL_Log.w(tag, "readLoop", "End of stream")
                        break
                    }
                    totalRead += read
                }
                if (totalRead == frameSize) {
                    decodeBitmap(frameData, rgbaBuffer, videoWidth, videoHeight)
                } else if (totalRead > 0) {
                    if (FFmpegUtil.isKeyFrame(frameData.data)) {
                        dropFrames = true
                        JL_Log.e(
                            tag, "readLoop",
                            "I-frame decode failed, dropping subsequent P-frames. seq=${frameData.seq}"
                        )
                    }
                    onDecodeError(
                        "readLoop", frameData, ErrorCode.SUB_ERR_PARSE_DATA,
                        "Incomplete frame data, read $totalRead of $frameSize bytes"
                    )
                }
            } catch (e: Exception) {
                if (FFmpegUtil.isKeyFrame(frameData.data)) {
                    dropFrames = true
                    JL_Log.e(
                        tag, "readLoop",
                        "I-frame decode exception, dropping subsequent P-frames. seq=${frameData.seq}"
                    )
                }
                onDecodeError(
                    "readLoop", frameData, ErrorCode.SUB_ERR_IO_EXCEPTION,
                    "Error reading frame: ${e.message}"
                )
            }
        }
        JL_Log.d(tag, "readLoop", "Read thread stopped")
    }

    private fun decodeBitmap(
        frameData: FrameData, rgba: ByteArray, width: Int, height: Int
    ) {
        var bitmap: Bitmap? = null
        try {
            bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(rgba))
            val used = onFrameDecoded(frameData, bitmap)
            if (!used && !bitmap.isRecycled) {
                bitmap.recycle()
            }
        } catch (e: Exception) {
            if (FFmpegUtil.isKeyFrame(frameData.data)) {
                dropFrames = true
                JL_Log.e(
                    tag, "decodeBitmap",
                    "I-frame decode exception, dropping subsequent P-frames. seq=${frameData.seq}"
                )
            }
            onDecodeError(
                "decodeBitmap", frameData, ErrorCode.SUB_ERR_IO_EXCEPTION,
                "Error decoding bitmap: ${e.message}"
            )
            bitmap?.takeIf { !it.isRecycled }?.recycle()
        }
    }

    /**
     * 判断数据是否包含 SPS (7) 或 PPS (8) NAL 单元
     */
    private fun containsSpsOrPps(data: ByteArray?): Boolean {
        if (data == null || data.size < 5) return false
        var i = 0
        while (i < data.size - 4) {
            var offset = -1
            if (data[i].toInt() == 0 && data[i + 1].toInt() == 0 &&
                data[i + 2].toInt() == 0 && data[i + 3].toInt() == 1
            ) {
                offset = i + 4
            } else if (data[i].toInt() == 0 && data[i + 1].toInt() == 0 &&
                data[i + 2].toInt() == 1
            ) {
                offset = i + 3
            }
            if (offset in 1 until data.size) {
                val nalType = data[offset].toInt() and 0x1F
                if (nalType == 7 || nalType == 8) return true
                i = offset + 1
            } else {
                i++
            }
        }
        return false
    }

    private fun addFrameData(frameData: FrameData): Boolean {
        if (!frameData.isVideoFrame()) {
            onDecodeError(
                "addFrameData", frameData, ErrorCode.SUB_ERR_PARAMETER, "Not a video frame."
            )
            return false
        }
        if (frameData.peripheral !is CameraParam) {
            onDecodeError(
                "addFrameData", frameData, ErrorCode.SUB_ERR_PARAMETER,
                "Invalid peripheral parameter."
            )
            return false
        }
        val h264Data = frameData.data
        if (h264Data == null || h264Data.isEmpty()) {
            onDecodeError(
                "addFrameData", frameData, ErrorCode.SUB_ERR_MISSING_DATA,
                "The data is empty."
            )
            return false
        }
        return try {
            val added = frameQueue.offer(frameData)
            if (!added) {
                onDecodeError(
                    "addFrameData", frameData, ErrorCode.SUB_ERR_OP_FAILED,
                    "Frame queue is full, dropping frame(${frameData.seq})."
                )
            }
            added
        } catch (e: Exception) {
            onDecodeError(
                "addFrameData", frameData, ErrorCode.SUB_ERR_IO_EXCEPTION,
                "Joining the queue failed. ${e.message}"
            )
            false
        }
    }
}
