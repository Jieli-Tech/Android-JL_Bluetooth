package com.jieli.bt.sdk.ui.widget.stream.decoder

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.jieli.bluetooth.bean.command.streaming.data.FrameData
import com.jieli.bluetooth.bean.command.streaming.transfer.CameraParam
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.JL_Log
import java.util.concurrent.LinkedBlockingQueue

/**
 * JpegDecoder
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc JPEG解码器
 */
class JpegDecoder : BaseDecoder() {

    private val decodeOptions = BitmapFactory.Options().apply {
        inPreferredConfig = Bitmap.Config.RGB_565
    }

    private var decoderThread: DecoderThread? = null

    override fun getCodec(): Int = Constants.VIDEO_TYPE_JPEG

    override fun start(listener: OnDecoderListener) {
        if (isDecoding()) {
            JL_Log.w(tag, "start", "The decoder is already running.")
            return
        }
        super.start(listener)
        stopDecoderThread()
        isDecoding.set(true)
        decoderThread = DecoderThread().also { it.start() }
        onDecoderStart()
    }

    override fun writeFrame(frameData: FrameData): Boolean {
        if (!isDecoding()) return false
        return decoderThread?.addFrameData(frameData) ?: false
    }

    override fun stop(): Boolean {
        if (!isDecoding()) return false
        isDecoding.set(false)
        stopDecoderThread()
        onDecoderStop(ErrorCode.ERR_NONE)
        return true
    }

    private fun stopDecoderThread() {
        decoderThread?.let { thread ->
            thread.stopThread()
            try {
                thread.join(1000)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                JL_Log.w(tag, "stopDecoderThread", "Thread join interrupted")
            }
        }
        decoderThread = null
    }

    private inner class DecoderThread : Thread("JpegDecoderThread") {

        private val frameQueue = LinkedBlockingQueue<FrameData>()

        override fun run() {
            JL_Log.d(tag, "DecoderThread", "Decode thread started")
            while (isDecoding() && !Thread.currentThread().isInterrupted) {
                try {
                    val frame = frameQueue.take()
                    decodeJpeg(frame)
                } catch (e: InterruptedException) {
                    JL_Log.w(tag, "DecoderThread", "Thread interrupted, exiting")
                    Thread.currentThread().interrupt()
                    break
                } catch (e: Exception) {
                    JL_Log.e(tag, "DecoderThread", "Error decoding frame: ${e.message}")
                    break
                }
            }
            frameQueue.clear()
            JL_Log.d(tag, "DecoderThread", "Decode thread stopped")
        }

        fun addFrameData(frameData: FrameData): Boolean {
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
            val jpegData = frameData.data
            if (jpegData == null || jpegData.isEmpty()) {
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

        fun stopThread() {
            interrupt()
        }

        private fun decodeJpeg(frameData: FrameData) {
            var bitmap: Bitmap? = null
            try {
                val cameraParam = frameData.peripheral as? CameraParam ?: return
                // 解码尺寸以流参数为准，视图尺寸只影响最终绘制
                val width = cameraParam.width
                val height = cameraParam.height
                val jpegData = frameData.data
                if (jpegData == null || jpegData.isEmpty()) return
                val original = BitmapFactory.decodeByteArray(
                    jpegData, 0, jpegData.size, decodeOptions
                )
                if (null == original) {
                    onDecodeError(
                        "decodeJpeg", frameData, ErrorCode.SUB_ERR_PARSE_DATA,
                        "Bitmap rendering failed."
                    )
                    return
                }
                bitmap = if (width > 0 && height > 0 &&
                    (original.width != width || original.height != height)
                ) {
                    Bitmap.createScaledBitmap(original, width, height, true).also {
                        original.recycle()
                    }
                } else {
                    original
                }
                val used = onFrameDecoded(frameData, bitmap)
                if (!used && !bitmap.isRecycled) {
                    bitmap.recycle()
                }
            } catch (e: OutOfMemoryError) {
                onDecodeError(
                    "decodeJpeg", frameData, ErrorCode.SUB_ERR_IO_EXCEPTION,
                    "Out of memory while decoding JPEG: ${e.message}"
                )
                bitmap?.takeIf { !it.isRecycled }?.recycle()
            } catch (e: Exception) {
                onDecodeError(
                    "decodeJpeg", frameData, ErrorCode.SUB_ERR_IO_EXCEPTION,
                    "Failed to decode JPEG. ${e.message}"
                )
                bitmap?.takeIf { !it.isRecycled }?.recycle()
            }
        }
    }
}
