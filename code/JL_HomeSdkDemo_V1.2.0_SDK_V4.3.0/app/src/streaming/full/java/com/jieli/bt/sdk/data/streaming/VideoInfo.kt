package com.jieli.bt.sdk.data.streaming

/**
 * VideoInfo
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 视频信息
 */
class VideoInfo(val filePath: String) {

    /**
     * 容器格式，如 "mov,mp4,m4a,3gp,3g2,mj2"
     */
    var formatName: String? = null

    /**
     * 时长（秒）
     */
    var duration: Double = 0.0

    /**
     * 总比特率 (bps)
     */
    var bitRate: Long = 0

    /**
     * 视频流索引
     */
    var videoStreamIndex: Int = 0

    /**
     * 视频编码，如 "h264", "mpeg4"
     */
    var videoCodec: String? = null

    /**
     * 分辨率-宽度
     */
    var width: Int = 0

    /**
     * 分辨率-高度
     */
    var height: Int = 0

    /**
     * 平均帧率
     */
    var fps: Double = 0.0

    /**
     * 像素格式，如 "yuvj422p"
     */
    var pixelFormat: String? = null

    /**
     * 视频流比特率 (bps)
     */
    var videoBitRate: Long = 0

    /**
     * 音频流索引
     */
    var audioStreamIndex: Int = 0

    /**
     * 音频编码，如 "aac", "mp3"
     */
    var audioCodec: String? = null

    /**
     * 采样率 (Hz)
     */
    var sampleRate: Int = 0

    /**
     * 声道数
     */
    var channels: Int = 0

    override fun toString(): String {
        return "VideoInfo(filePath='$filePath', formatName=$formatName, duration=$duration, bitRate=$bitRate, " +
                "videoStreamIndex=$videoStreamIndex, videoCodec=$videoCodec, width=$width, height=$height, " +
                "fps=$fps, pixelFormat=$pixelFormat, videoBitRate=$videoBitRate, audioStreamIndex=$audioStreamIndex, " +
                "audioCodec=$audioCodec, sampleRate=$sampleRate, channels=$channels)"
    }
}
