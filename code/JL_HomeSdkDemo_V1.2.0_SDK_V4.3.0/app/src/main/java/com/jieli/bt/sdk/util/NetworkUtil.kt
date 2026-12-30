package com.jieli.bt.sdk.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build

/**
 * NetworkUtil
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @since 2026/10/20
 * @desc 网络可用性判断
 */
object NetworkUtil {

    /**
     * 是否存在可用网络
     *
     * 只认 VALIDATED 之前的基础连通性：系统联网自检可能把刚恢复的网络判成不可用，
     * 用它来决定“是否重试”会把可恢复场景挡掉。
     */
    fun hasAvailableNetwork(context: Context?): Boolean {
        if (null == context) return false
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val network = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(network) ?: return false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            } else {
                @Suppress("DEPRECATION")
                cm.activeNetworkInfo?.isConnected == true
            }
        } catch (_: Exception) {
            false
        }
    }
}
