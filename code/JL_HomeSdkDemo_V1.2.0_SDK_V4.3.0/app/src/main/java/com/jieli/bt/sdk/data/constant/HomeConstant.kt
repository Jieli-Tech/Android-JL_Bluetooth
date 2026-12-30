package com.jieli.bt.sdk.data.constant

/**
 * HomeConstant
 * @author zqjasonZhong
 * @since 2024/12/27
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 常量定义
 */
object HomeConstant {

    /**
     * 设备关键词
     */
    const val KEY_DEVICE = "device"


    /**
     * 翻译文件夹
     */
    const val DIR_TRANSLATION = "translation"

    /**
     * 翻译上下行原始音频文件夹(调试用)
     *
     * 不能与 [DIR_TRANSLATION] 共用，资源更新时该目录会被整体删除
     */
    const val DIR_TRANSLATION_AUDIO = "translation_audio"

    /**
     * 录音文件夹
     */
    const val DIR_RECORD = "record"

    /**
     * 下载文件夹
     */
    const val DIR_DOWNLOAD = "download"

    /**
     * 提示音文件夹
     */
    const val DIR_TONE: String = "tone"
    /**
     * WTS文件夹
     */
    const val DIR_WTS: String = "wts"

    /**
     * 输出文件夹
     */
    const val DIR_OUTPUT: String = "output"

    /**
     * 流媒体文件夹
     */
    const val DIR_STREAMING: String = "streaming"

    /**
     * 待推送的视频文件夹
     */
    const val DIR_VIDEO: String = "video"

    /**
     * 流媒体临时文件夹
     */
    const val DIR_TEMP: String = "temp"
}