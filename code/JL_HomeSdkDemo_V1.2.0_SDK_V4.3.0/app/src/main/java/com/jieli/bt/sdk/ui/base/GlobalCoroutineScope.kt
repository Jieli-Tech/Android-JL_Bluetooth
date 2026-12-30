package com.jieli.bt.sdk.ui.base

import com.jieli.bluetooth.utils.JL_Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren

/**
 * GlobalCoroutineScope
 * @author zqjasonZhong
 * @since 2025/6/17
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 全局协程
 */
object GlobalCoroutineScope {
    private val job = SupervisorJob()

    val applicationScope =
        CoroutineScope(Dispatchers.Default + job + CoroutineExceptionHandler { _, e ->
            // 全局异常处理
            JL_Log.e("GlobalCoroutineScope", "Global coroutine error: ${e.message}")
        })

    fun cancelAll() {
        job.cancelChildren() // 取消所有子协程
        // job.cancel() // 完全取消作用域（谨慎使用）
    }
}