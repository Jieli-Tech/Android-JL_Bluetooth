package com.jieli.bt.sdk.ui.widget.dialog

/**
 * DialogResultCallback
 * @author zqjasonZhong
 * @since 2024/10/28
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 对话框结果回调
 */
fun interface DialogResultCallback<D : CommonDialog, T> {

    /**
     * 回调结果
     *
     * @param dialog 对话框
     * @param result 结果
     */
    fun onResult(dialog: D, result: T?)
}