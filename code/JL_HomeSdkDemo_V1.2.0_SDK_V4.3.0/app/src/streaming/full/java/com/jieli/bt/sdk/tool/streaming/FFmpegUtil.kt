package com.jieli.bt.sdk.tool.streaming

import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.data.streaming.VideoInfo
import com.jieli.bt.sdk.util.FileUtil
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.Locale

/**
 * FFmpegUtil
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc FFmpeg工具类
 */
object FFmpegUtil {

    private const val TAG = "FFmpegUtil"

    /// YUV格式

    const val YUV_FORMAT_J_420 = "yuvj420p"
    const val YUV_FORMAT_J_422 = "yuvj422p"
    const val YUV_FORMAT_J_444 = "yuvj444p"

    /// 显示效果

    /**
     * 填充效果(平铺)：直接把画面缩放到指定的分辨率
     */
    const val EFFECT_FILL = "fill"

    /**
     * 居中效果：保持原视频宽高比缩放，其他区域补黑
     */
    const val EFFECT_CENTER = "center"

    /**
     * 居中裁剪效果(推荐)：按目标宽高比缩放后居中裁剪
     */
    const val EFFECT_CENTER_CROP = "center_crop"

    /**
     * 默认图片质量
     */
    const val DEFAULT_IMAGER_QUALITY = 2

    /**
     * 默认视频质量
     */
    const val DEFAULT_VIDEO_QUALITY = 23

    /**
     * GOP 时长(秒)
     *
     * 15 fps 下 GOP 30 帧 ≈ 2 秒。GOP 取 1 秒时 I 帧约 30 KB，单帧就要拆 30 个 SPP 分包，
     * 很容易在发送队列里被拆散、丢失；设备端为软解，2 秒一个 I 帧也能兼顾恢复速度。
     */
    private const val GOP_SECONDS = 2

    /**
     * 未协商到有效帧率时使用的默认视频帧率
     */
    private const val DEFAULT_VIDEO_FPS = 15

    /**
     * 质量等级转目标码率(kbps)
     *
     * 文件转码（libopenh264 的 -b:v）与摄像头实时编码共用同一套映射。数值越小质量越高、
     * 码率越大；设备端为软解，码率过高会掉帧（实测 900 kbps 时约 10 fps），因此档位整体偏低。
     *
     * @param quality 质量等级(18~35)
     * @return 目标码率(kbps)
     */
    fun getH264BitrateKbps(quality: Int): Int = when {
        quality <= 18 -> 2400
        quality <= 22 -> 1800
        quality <= 26 -> 1200
        quality <= 30 -> 900
        quality <= 35 -> 600
        else -> 400
    }

    /**
     * 操作结果回调（子线程回调）
     */
    interface OnResultCallback<T> {
        fun onSuccess(result: T)
        fun onError(error: BaseError)
    }

    /**
     * H264流媒体数据回调接口
     */
    interface OnH264StreamCallback {
        /**
         * 转码开始
         */
        fun onTranscodeStart()

        /**
         * H264流媒体数据回调
         *
         * @param data       H264数据帧
         * @param isKeyFrame 是否为关键帧
         */
        fun onH264Data(data: ByteArray, isKeyFrame: Boolean)

        /**
         * 转码结束
         *
         * @param filePath   输入文件路径
         * @param resultCode 结果码
         * @param message    描述信息
         */
        fun onTranscodeEnd(filePath: String, resultCode: Int, message: String)
    }

    /**
     * 本工具类发起的FFmpeg会话
     *
     * 用于按页面/功能取消，避免使用全局 FFmpegKit.cancel() 误杀其他会话
     */
    private val activeSessions: MutableSet<FFmpegSession> =
        Collections.synchronizedSet(LinkedHashSet<FFmpegSession>())

    /**
     * 获取视频信息
     *
     * @param filePath 文件路径
     * @param callback 结果回调(子线程回调)
     */
    fun getVideoInfo(filePath: String, callback: OnResultCallback<VideoInfo>) {
        FFprobeKit.getMediaInformationAsync(filePath) { session ->
            val info = session.getMediaInformation()
            if (null == info) {
                callback.onError(
                    BaseError(
                        ErrorCode.SUB_ERR_PARSE_DATA,
                        "ffprobe returned null. file path : $filePath"
                    )
                )
                return@getMediaInformationAsync
            }
            try {
                val videoInfo = VideoInfo(filePath)
                videoInfo.formatName = info.getFormat()
                videoInfo.duration = info.getDuration()?.toDoubleOrNull() ?: 0.0
                videoInfo.bitRate = info.getBitrate()?.toLongOrNull() ?: 0L
                info.getStreams().orEmpty().forEach { stream ->
                    val type = stream.getType()
                    if ("video".equals(type, ignoreCase = true)) {
                        videoInfo.videoStreamIndex = stream.getIndex()?.toInt() ?: 0
                        videoInfo.videoCodec = stream.getCodec()
                        videoInfo.width = stream.getWidth()?.toInt() ?: 0
                        videoInfo.height = stream.getHeight()?.toInt() ?: 0
                        videoInfo.fps = parseFraction(stream.getAverageFrameRate())
                        videoInfo.pixelFormat = stream.getStringProperty("pix_fmt")
                        videoInfo.videoBitRate = stream.getBitrate()?.toLongOrNull() ?: 0L
                    } else if ("audio".equals(type, ignoreCase = true)) {
                        videoInfo.audioStreamIndex = stream.getIndex()?.toInt() ?: 0
                        videoInfo.audioCodec = stream.getCodec()
                        videoInfo.sampleRate = stream.getSampleRate()?.toIntOrNull() ?: 0
                        // ⚠️ getChannelLayout() 返回的是 "mono"/"stereo"/"5.1" 这类布局名，不是声道数；
                        // 直接 parseInt 会抛 NumberFormatException，使整个 getVideoInfo 失败、推流无法开始
                        // （实测 SVID_*.mp4、360x360_裁切.mp4 都因此推流失败）。声道数取 ffprobe 的数值字段 channels
                        videoInfo.channels =
                            stream.getNumberProperty("channels")?.toInt() ?: 0
                    }
                }
                callback.onSuccess(videoInfo)
            } catch (e: Exception) {
                callback.onError(
                    BaseError(
                        ErrorCode.SUB_ERR_IO_EXCEPTION,
                        "Failed to parse video information : ${e.message},\n File path : $filePath"
                    )
                )
            }
        }
    }

    /**
     * 视频转为JPEG图像序列
     *
     * 完整流程：输入视频 -> MJPEG AVI -> JPEG 序列
     */
    fun processVideoToJpeg(
        param: ProcessVideoToJpegParam,
        callback: OnResultCallback<ProcessVideoToJpegParam>
    ) {
        val convertAviParam = ConvertAviParam(
            param.inputPath, param.outputAviPath, param.width, param.height, param.fps,
            param.yuvFormat, param.quality, param.displayEffect
        )
        convertToAvi(convertAviParam, object : OnResultCallback<String> {
            override fun onSuccess(result: String) {
                val extractJpegParam = ExtractJpegParam(
                    param.outputAviPath, param.outputDirPath, param.outputPattern,
                    param.yuvFormat, param.quality
                )
                extractJpegSequence(extractJpegParam, object : OnResultCallback<String> {
                    override fun onSuccess(result: String) {
                        JL_Log.d(TAG, "processVideoToJpeg", "Video processing successful.")
                        callback.onSuccess(param)
                    }

                    override fun onError(error: BaseError) {
                        callback.onError(error)
                    }
                })
            }

            override fun onError(error: BaseError) {
                callback.onError(error)
            }
        })
    }

    /**
     * 将视频转为 MJPEG 编码的 AVI 文件
     */
    fun convertToAvi(param: ConvertAviParam, callback: OnResultCallback<String>) {
        val outputAviPath = param.outputAviPath
        val cmd = param.buildCommand()
        JL_Log.d(TAG, "convertToAvi", "cmd : $cmd")
        executeAsync(cmd) { session ->
            if (ReturnCode.isSuccess(session.getReturnCode())) {
                JL_Log.d(TAG, "convertToAvi", "AVI video transcoding successful. File path : $outputAviPath")
                callback.onSuccess(outputAviPath)
                return@executeAsync
            }
            FileUtil.deleteFile(File(outputAviPath))
            callback.onError(
                BaseError(
                    ErrorCode.SUB_ERR_OP_FAILED,
                    "AVI video transcoding failed. Message : ${session.getFailStackTrace()}"
                )
            )
        }
    }

    /**
     * 从AVI视频提取JPEG图片序列（无 DRI，基线 SOF0）
     */
    fun extractJpegSequence(param: ExtractJpegParam, callback: OnResultCallback<String>) {
        val outputDirPath = param.outputDirPath
        val dirFile = File(outputDirPath)
        if (dirFile.exists()) { //删除旧的文件夹
            FileUtil.deleteFile(dirFile)
        }
        if (!dirFile.mkdir()) {
            callback.onError(
                BaseError(
                    ErrorCode.SUB_ERR_IO_EXCEPTION,
                    "Failed to create output folder. $outputDirPath"
                )
            )
            return
        }
        val cmd = param.buildCommand()
        JL_Log.d(TAG, "extractJpegSequence", "cmd : $cmd")
        executeAsync(cmd) { session ->
            if (ReturnCode.isSuccess(session.getReturnCode())) {
                JL_Log.d(TAG, "extractJpegSequence", "JPEG sequence extraction successful. Folder path : $outputDirPath")
                callback.onSuccess(outputDirPath)
                return@executeAsync
            }
            FileUtil.deleteFile(dirFile)
            callback.onError(
                BaseError(
                    ErrorCode.SUB_ERR_OP_FAILED,
                    "Failed to extract JPEG sequence. ${session.getFailStackTrace()}"
                )
            )
        }
    }

    /**
     * 将视频转为H264流
     */
    fun processVideoToH264(param: ConvertMp4Param, callback: OnH264StreamCallback) {
        val inputPath = param.inputPath
        convertToMp4(param, object : OnResultCallback<String> {
            override fun onSuccess(result: String) {
                convertH264Stream(result, callback)
            }

            override fun onError(error: BaseError) {
                callbackTranscodeEnd(callback, inputPath, error.subCode, error.message ?: "Unknown")
            }
        })
    }

    /**
     * 将MP4/AVI格式视频转码为MP4视频
     */
    fun convertToMp4(param: ConvertMp4Param, callback: OnResultCallback<String>) {
        val inputFile = File(param.inputPath)
        if (!inputFile.exists() || !inputFile.isFile) {
            callback.onError(
                BaseError(
                    ErrorCode.SUB_ERR_NOT_FOUND_DATA,
                    "Input file not found: ${param.inputPath}"
                )
            )
            return
        }
        val fileName = inputFile.name.lowercase(Locale.ENGLISH)
        if (!fileName.endsWith(".mp4") && !fileName.endsWith(".avi")) {
            callback.onError(
                BaseError(
                    ErrorCode.SUB_ERR_PARAMETER,
                    "Input file is not MP4 or AVI format: ${param.inputPath}"
                )
            )
            return
        }
        val outputMp4Path = param.outputMp4Path
        val cmd = param.buildCommand()
        JL_Log.d(TAG, "convertToMp4", "cmd : $cmd")
        executeAsync(cmd) { session ->
            if (ReturnCode.isSuccess(session.getReturnCode())) {
                JL_Log.d(TAG, "convertToMp4", "MP4 transcoding successful. File path : $outputMp4Path")
                callback.onSuccess(outputMp4Path)
                return@executeAsync
            }
            FileUtil.deleteFile(File(outputMp4Path))
            callback.onError(
                BaseError(
                    ErrorCode.SUB_ERR_OP_FAILED,
                    "MP4 transcoding failed. Message : ${session.getFailStackTrace()}"
                )
            )
        }
    }

    /**
     * 将MP4文件转码为H264流并推送数据
     *
     * @param inputMp4Path 输入MP4文件路径
     * @param callback     H264流回调接口(子线程回调)
     */
    fun convertH264Stream(inputMp4Path: String, callback: OnH264StreamCallback) {
        val inputFile = File(inputMp4Path)
        if (!inputFile.exists() || !inputFile.isFile) {
            callbackTranscodeEnd(
                callback, inputMp4Path, ErrorCode.SUB_ERR_NOT_FOUND_DATA,
                "Input file not found: $inputMp4Path"
            )
            return
        }
        if (!inputFile.name.lowercase(Locale.ENGLISH).endsWith(".mp4")) {
            callbackTranscodeEnd(
                callback, inputMp4Path, ErrorCode.SUB_ERR_PARAMETER,
                "Input file is not MP4 format: $inputMp4Path"
            )
            return
        }
        val tempH264File = try {
            File.createTempFile("h264_stream_", ".h264")
        } catch (e: IOException) {
            callbackTranscodeEnd(
                callback, inputMp4Path, ErrorCode.SUB_ERR_IO_EXCEPTION,
                "Failed to create temp file: ${e.message}"
            )
            return
        }
        val tempH264Path = tempH264File.absolutePath
        val cmd = "-i \"$inputMp4Path\" -c:v copy -bsf:v h264_mp4toannexb -f h264 -y \"$tempH264Path\""
        JL_Log.d(TAG, "convertH264Stream", "cmd : $cmd")
        callback.onTranscodeStart()
        executeAsync(cmd) { session ->
            if (ReturnCode.isSuccess(session.getReturnCode())) {
                JL_Log.d(TAG, "convertH264Stream", "H264 transcoding successful. File path : $tempH264Path")
                try {
                    readAndPushH264Data(tempH264Path, callback)
                    callbackTranscodeEnd(
                        callback, inputMp4Path, ErrorCode.ERR_NONE,
                        "H264 stream conversion completed successfully"
                    )
                } catch (e: IOException) {
                    callbackTranscodeEnd(
                        callback, inputMp4Path, ErrorCode.SUB_ERR_IO_EXCEPTION,
                        "Failed to read H264 data: ${e.message}"
                    )
                } finally {
                    FileUtil.deleteFile(tempH264File)
                }
                return@executeAsync
            }
            FileUtil.deleteFile(tempH264File)
            callbackTranscodeEnd(
                callback, inputMp4Path, ErrorCode.SUB_ERR_OP_FAILED,
                "H264 transcoding failed. Message : ${session.getFailStackTrace()}"
            )
        }
    }

    /**
     * 停止本工具类发起的ffmpeg操作
     *
     * 注意：不使用全局 FFmpegKit.cancel()，避免影响H264预览解码和录像转码
     */
    fun cancelAllSessions() {
        JL_Log.d(TAG, "cancelAllSessions", "Stop all sessions.")
        val sessions = synchronized(activeSessions) { activeSessions.toList() }
        activeSessions.clear()
        sessions.forEach { session ->
            try {
                FFmpegKit.cancel(session.getSessionId())
            } catch (e: Exception) {
                JL_Log.w(TAG, "cancelAllSessions", "Cancel session failed. ${e.message}")
            }
        }
    }

    /**
     * 读取H264文件并推送数据帧
     *
     * H264流格式：每个帧以起始码(00 00 00 01 或 00 00 01)开始<br/>
     * 一帧包含多个NAL单元：SPS(7) + PPS(8) + IDR(5) 或 P(1)<br/>
     * 帧边界：SPS/PPS 视为<b>下一个</b> IDR 帧的起始。遇到 slice NAL(type 1或5) 时，
     * 上一帧截到 SPS 起点（若有），新帧从 SPS 起点开始 —— 保证每个 IDR 帧都自带参数集。
     */
    @Throws(IOException::class)
    private fun readAndPushH264Data(h264FilePath: String, callback: OnH264StreamCallback) {
        val fileBuffer = JpegProcessor.readAllBytes(File(h264FilePath))
        val totalBytes = fileBuffer.size
        if (totalBytes <= 0) return

        val nalUnits = ArrayList<IntArray>()
        var i = 0
        while (i < totalBytes - 3) {
            var nalOffset = -1
            var skip = 1
            if (fileBuffer[i].toInt() == 0 && fileBuffer[i + 1].toInt() == 0 &&
                fileBuffer[i + 2].toInt() == 0 && fileBuffer[i + 3].toInt() == 1
            ) {
                nalOffset = i + 4
                skip = 4
            } else if (fileBuffer[i].toInt() == 0 && fileBuffer[i + 1].toInt() == 0 &&
                fileBuffer[i + 2].toInt() == 1
            ) {
                nalOffset = i + 3
                skip = 3
            }
            if (nalOffset in 1 until totalBytes) {
                val nalType = fileBuffer[nalOffset].toInt() and 0x1F
                nalUnits.add(intArrayOf(i, nalType))
                i = nalOffset + 1
            } else {
                i += skip
            }
        }
        if (nalUnits.isEmpty()) return

        var frameStart = -1
        var isKeyFrame = false
        var spsPpsStart = -1
        for (index in nalUnits.indices) {
            val nalStart = nalUnits[index][0]
            val nalType = nalUnits[index][1]
            if (nalType == 7 || nalType == 8) {
                // SPS/PPS 属于下一个 IDR 帧，先记下起点；重复出现的参数集以最后一组 SPS 为准
                if (nalType == 7 || spsPpsStart < 0) {
                    spsPpsStart = nalStart
                }
            } else if (nalType == 5 || nalType == 1) {
                // ⚠️ 上一帧必须截到 SPS 起点，而不是当前 slice 起点：
                // 否则 SPS/PPS 会被粘到上一帧尾部，而 IDR 帧本身反而不带参数集，
                // 设备端会报 h264 decode err（实测 2026-11-20 日志）。
                if (frameStart >= 0) {
                    val frameEnd = if (spsPpsStart > frameStart) spsPpsStart else nalStart
                    val frameData = fileBuffer.copyOfRange(frameStart, frameEnd)
                    callback.onH264Data(frameData, isKeyFrame)
                }
                // 新帧从参数集开始（如果有），保证每个 IDR 帧都自带 SPS/PPS
                frameStart = if (spsPpsStart >= 0) spsPpsStart else nalStart
                spsPpsStart = -1
                isKeyFrame = nalType == 5
            }
        }
        if (frameStart in 0 until totalBytes) {
            // 文件尾部如果残留一组没有后续 slice 的 SPS/PPS，不并入最后一帧
            val frameEnd = if (spsPpsStart > frameStart) spsPpsStart else totalBytes
            val frameData = fileBuffer.copyOfRange(frameStart, frameEnd)
            callback.onH264Data(frameData, isKeyFrame)
        }
    }

    /**
     * 判断是否为关键帧
     */
    fun isKeyFrame(data: ByteArray?): Boolean {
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
                // IDR帧
                if (nalType == 5) return true
                // 单帧切片（NAL类型 1 或 21），进一步判断 slice_type
                if (nalType == 1 || nalType == 21) {
                    if (offset + 1 < data.size) {
                        val sliceType = data[offset + 1].toInt() and 0x1F
                        // slice_type: 2=I_SLICE, 4=I_SLICE, 7=SI_SLICE
                        if (sliceType == 2 || sliceType == 4 || sliceType == 7) {
                            return true
                        }
                    }
                }
                i = offset + 1
            } else {
                i++
            }
        }
        return false
    }

    private fun executeAsync(command: String, onComplete: (FFmpegSession) -> Unit) {
        val session = FFmpegKit.executeAsync(command) { result ->
            activeSessions.remove(result)
            onComplete(result)
        }
        activeSessions.add(session)
    }

    /**
     * 解析形如 "30/1" 或 "30000/1001" 的分数帧率字符串
     */
    private fun parseFraction(fpsStr: String?): Double {
        if (fpsStr.isNullOrEmpty()) return 0.0
        if (fpsStr.contains("/")) {
            val parts = fpsStr.split("/")
            if (parts.size == 2) {
                return try {
                    parts[0].toDouble() / parts[1].toDouble()
                } catch (ignore: NumberFormatException) {
                    0.0
                }
            }
        }
        return fpsStr.toDoubleOrNull() ?: 0.0
    }

    private fun callbackTranscodeEnd(
        callback: OnH264StreamCallback, inputPath: String, code: Int, message: String
    ) {
        val log = "onTranscodeEnd ---> filePath : $inputPath,\ncode : ${Integer.toHexString(code)}, message : $message"
        if (code == ErrorCode.ERR_NONE) {
            JL_Log.i(TAG, "convertH264Stream", log)
        } else {
            JL_Log.e(TAG, "convertH264Stream", log)
        }
        callback.onTranscodeEnd(inputPath, code, message)
    }

    internal fun buildVideoFilter(width: Int, height: Int, displayEffect: String): String {
        val w = (width / 2) * 2
        val h = (height / 2) * 2
        return when (displayEffect) {
            EFFECT_CENTER -> "scale=$w:$h:force_original_aspect_ratio=decrease:flags=lanczos," +
                    "pad=$w:$h:(ow-iw)/2:(oh-ih)/2:color=black"
            EFFECT_CENTER_CROP -> {
                val rateWH = w.toDouble() / h
                val rateHW = h.toDouble() / w
                String.format(
                    Locale.ENGLISH,
                    "crop='if(gt(iw/ih,%f),ih*%f,iw):if(gt(iw/ih,%f),ih,iw*%f):(iw-ow)/2:(ih-oh)/2',scale=%d:%d:flags=lanczos",
                    rateWH, rateWH, rateWH, rateHW, w, h
                )
            }
            EFFECT_FILL -> "scale=$w:$h"
            else -> "scale=$w:$h"
        }
    }

    open class ConvertAviParam(
        val inputPath: String,
        val outputAviPath: String,
        /**
         * 输出宽度：若值≤0，则不对原视频进行缩放处理
         */
        val width: Int,
        /**
         * 输出高度：若值≤0，则不对原视频进行缩放处理
         */
        val height: Int,
        /**
         * 输出帧率：若值≤0，则保持原视频帧率
         */
        val fps: Int,
        val yuvFormat: String = YUV_FORMAT_J_420,
        /**
         * JPEG质量：[1, 31]，数值越小质量越高
         */
        val quality: Int = DEFAULT_IMAGER_QUALITY,
        val displayEffect: String = EFFECT_CENTER_CROP
    ) {
        fun buildCommand(): String {
            val cmdBuilder = StringBuilder()
            // 流媒体只需要视频帧，不打包音轨（同时避免依赖libmp3lame）
            cmdBuilder.append(
                "-i \"$inputPath\" -c:v mjpeg -pix_fmt $yuvFormat -q:v $quality -huffman default -an"
            )
            if (width > 0 && height > 0) {
                cmdBuilder.append(" -vf \"${buildVideoFilter(width, height, displayEffect)}\"")
            }
            if (fps > 0) {
                cmdBuilder.append(" -r $fps")
            }
            cmdBuilder.append(" -y \"$outputAviPath\"")
            return cmdBuilder.toString()
        }

        override fun toString(): String {
            return "ConvertAviParam(inputPath='$inputPath', outputAviPath='$outputAviPath', " +
                    "WxH=$width x $height, fps=$fps, yuvFormat='$yuvFormat', quality=$quality, " +
                    "displayEffect=$displayEffect)"
        }
    }

    class ExtractJpegParam(
        val inputAviPath: String,
        val outputDirPath: String,
        val outputPattern: String,
        val yuvFormat: String = YUV_FORMAT_J_420,
        val quality: Int = DEFAULT_IMAGER_QUALITY
    ) {
        fun buildCommand(): String {
            val outputPath = "$outputDirPath${File.separator}$outputPattern"
            return "-i \"$inputAviPath\" -c:v copy -f image2 \"$outputPath\""
        }

        override fun toString(): String {
            return "ExtractJpegParam(inputAviPath='$inputAviPath', outputDirPath='$outputDirPath', " +
                    "outputPattern='$outputPattern', yuvFormat='$yuvFormat', quality=$quality)"
        }
    }

    class ProcessVideoToJpegParam(
        inputPath: String,
        outputAviPath: String,
        val outputDirPath: String,
        val outputPattern: String,
        width: Int,
        height: Int,
        fps: Int,
        yuvFormat: String = YUV_FORMAT_J_420,
        quality: Int = DEFAULT_IMAGER_QUALITY,
        displayEffect: String = EFFECT_CENTER_CROP
    ) : ConvertAviParam(
        inputPath, outputAviPath, width, height, fps, yuvFormat, quality, displayEffect
    ) {
        override fun toString(): String {
            return "ProcessVideoToJpegParam(inputPath='$inputPath', outputAviPath='$outputAviPath', " +
                    "outputDirPath='$outputDirPath', outputPattern='$outputPattern', " +
                    "WxH=$width x $height, fps=$fps, yuvFormat='$yuvFormat', quality=$quality, " +
                    "displayEffect=$displayEffect)"
        }
    }

    class ConvertMp4Param(
        val inputPath: String,
        val outputMp4Path: String,
        /**
         * 输出宽度：若值≤0，则不对原视频进行缩放处理
         */
        val width: Int,
        /**
         * 输出高度：若值≤0，则不对原视频进行缩放处理
         */
        val height: Int,
        /**
         * 输出帧率：若值≤0，则保持原视频帧率
         */
        val fps: Int,
        val displayEffect: String = EFFECT_CENTER_CROP,
        /**
         * 恒定速率因子(CRF)：0-51，推荐18~28
         */
        val crf: Int = DEFAULT_VIDEO_QUALITY
    ) {
        fun buildCommand(): String {
            val cmdBuilder = StringBuilder()
            cmdBuilder.append("-i \"$inputPath\"")
            val needReencode = (width > 0 && height > 0) || fps > 0
            if (needReencode) {
                if (width > 0 && height > 0) {
                    cmdBuilder.append(" -vf \"${buildVideoFilter(width, height, displayEffect)}\"")
                }
                if (fps > 0) {
                    cmdBuilder.append(" -r $fps")
                }
                val bitRate = getH264BitrateKbps(crf)
                val gopSize = (if (fps > 0) fps else DEFAULT_VIDEO_FPS) * GOP_SECONDS
                // ⚠️ 推流只发送视频帧，音频轨不参与传输；-c:a aac 会让 ffmpeg 白做一次音频编码
                // （实测 360x360_裁切.mp4 的 AAC 音轨约 320 kbps，几乎和视频轨一样大），故直接 -an。
                cmdBuilder.append(
                    " -c:v libopenh264 -b:v ${bitRate}k -g $gopSize -keyint_min $gopSize -an"
                )
            } else {
                // 推流只取视频帧，音轨无需保留
                cmdBuilder.append(" -c:v copy -an")
            }
            cmdBuilder.append(" -y \"$outputMp4Path\"")
            return cmdBuilder.toString()
        }

        override fun toString(): String {
            return "ConvertMp4Param(inputPath='$inputPath', outputMp4Path='$outputMp4Path', " +
                    "WxH=$width x $height, fps=$fps, displayEffect='$displayEffect', crf=$crf)"
        }
    }
}
