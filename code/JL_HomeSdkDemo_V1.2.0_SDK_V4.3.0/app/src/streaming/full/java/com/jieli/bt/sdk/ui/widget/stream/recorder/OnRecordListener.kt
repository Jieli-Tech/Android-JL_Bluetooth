package com.jieli.bt.sdk.ui.widget.stream.recorder

/**
 * OnRecordListener
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 录像监听器
 */
interface OnRecordListener {

    /**
     * 回调录制开始
     */
    fun onRecordStart()

    /**
     * 回调录制进度
     *
     * @param frameCount 帧数
     * @param duration   时长(ms)
     */
    fun onRecordProgress(frameCount: Int, duration: Long)

    /**
     * 回调录制结束
     *
     * @param code     结果码
     * @param message  描述信息
     * @param filePath 输出文件路径
     */
    fun onRecordStop(code: Int, message: String, filePath: String?)
}
