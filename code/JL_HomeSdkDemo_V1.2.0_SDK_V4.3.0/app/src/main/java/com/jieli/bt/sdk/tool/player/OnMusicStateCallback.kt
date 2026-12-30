package com.jieli.bt.sdk.tool.player

/**
 * OnMusicStateCallback
 * @author zqjasonZhong
 * @since 2025/4/24
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 音乐状态回调
 */
interface OnMusicStateCallback {

    /**
     * 回调播放开始
     */
    fun onStart(url: String, duration: Int)

    /**
     * 回调播放进度
     */
    fun onProgress(url: String, position: Int)

    /**
     * 回调播放结束
     */
    fun onCompletion(url: String)

    /**
     * 回调播放异常
     */
    fun onError(url: String, code: Int, message: String?)
}