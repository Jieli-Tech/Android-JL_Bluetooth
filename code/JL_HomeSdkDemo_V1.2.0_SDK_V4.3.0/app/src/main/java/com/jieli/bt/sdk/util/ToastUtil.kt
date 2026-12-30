package com.jieli.bt.sdk.util

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.snackbar.BaseTransientBottomBar.Duration
import com.jieli.bt.sdk.R

/**
 * ToastUtil
 * @author zqjasonZhong
 * @since 2024/5/21
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 提示框工具类
 */
object ToastUtil {

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private var toast: Toast? = null

    fun showTips(
        context: Context,
        content: String,
        @Duration duration: Int = Toast.LENGTH_LONG,
        resID: Int = 0
    ) {
        // Toast 只能在有Looper的线程显示，兼容子线程回调的情况
        if (Looper.myLooper() == Looper.getMainLooper()) {
            showTipsInternal(context, content, duration, resID)
        } else {
            mainHandler.post { showTipsInternal(context, content, duration, resID) }
        }
    }

    fun success(context: Context, content: String) {
        showTips(context, content, resID = R.drawable.ic_check_green)
    }

    fun error(context: Context, content: String) {
        showTips(context, content, resID = R.drawable.ic_failure_red)
    }

    private fun showTipsInternal(
        context: Context,
        content: String,
        @Duration duration: Int,
        resID: Int
    ) {
        abortShowTips()
        Toast.makeText(context, content, duration).also {
            toast = it
            if (resID != 0) {
                context.getView(R.layout.view_custom_toast).also { view ->
                    it.view = view
                    view.findViewById<TextView>(R.id.tv_message).text = content
                    view.findViewById<ImageView>(R.id.iv_result).setImageResource(resID)
                }
            }
            it.setGravity(Gravity.CENTER, 0, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                it.addCallback(object : Toast.Callback() {
                    override fun onToastHidden() {
                        toast?.removeCallback(this)
                        toast = null
                    }
                })
            }
            it.show()
        }
    }

    private fun abortShowTips() {
        toast?.cancel()
        toast = null
    }

}