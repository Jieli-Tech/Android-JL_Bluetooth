package com.jieli.bt.sdk.tool.recoder

/**
 * OnRecordStateCallback
 * @author zqjasonZhong
 * @since 2025/6/17
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 录音状态回调
 */
interface OnRecordStateCallback {
    /**
     * 回调录音开始
     */
    fun onStart()

    /**
     * 回调录音数据
     *
     * @param type 音频类型
     * @param data 音频数据
     */
    fun onRecord(type: Int, data: ByteArray)

    /**
     * 回调录音结束
     */
    fun onStop()

    /**
     * 回调录音失败
     * @param code 错误码
     * @param message 错误描述
     */
    fun onError(code: Int, message: String)
}