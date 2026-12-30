package com.jieli.btsmart.util;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * NetworkUtil
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 网络可用性判断
 * @since 2026/10/29
 */
public class NetworkUtil {

    /**
     * 是否存在可用网络通路
     * <p>
     * 只判断“有没有通路”，不要求 NET_CAPABILITY_VALIDATED：
     * 后者要等系统联网自检跑完，会把“刚恢复的网络”误判成没网。
     * 该判定只用于决定失败后是否值得重试。
     * </p>
     *
     * @param context Context 上下文
     * @return boolean 是否存在可用网络
     */
    public static boolean hasAvailableNetwork(@Nullable Context context) {
        if (null == context) return false;
        try {
            final ConnectivityManager manager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (null == manager) return false;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                final Network network = manager.getActiveNetwork();
                if (null == network) return false;
                final NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
                return null != capabilities
                        && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
            }
            final NetworkInfo networkInfo = manager.getActiveNetworkInfo();
            return null != networkInfo && networkInfo.isConnected();
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 网络是否为系统校验通过状态
     * <p>
     * 仅用于提示文案区分“完全没有通路”和“有通路但请求没走通(弱网)”，不参与重试决策。
     * </p>
     */
    public static boolean isNetworkValidated(@NonNull Context context) {
        try {
            final ConnectivityManager manager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (null == manager || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
            final Network network = manager.getActiveNetwork();
            if (null == network) return false;
            final NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
            return null != capabilities
                    && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        } catch (Exception e) {
            return false;
        }
    }
}
