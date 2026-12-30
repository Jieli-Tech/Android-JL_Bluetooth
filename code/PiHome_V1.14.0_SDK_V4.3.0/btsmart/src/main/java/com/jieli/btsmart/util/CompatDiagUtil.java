package com.jieli.btsmart.util;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.os.Build;
import android.os.StrictMode;

import com.jieli.bluetooth.utils.JL_Log;
import com.jieli.btsmart.BuildConfig;

import java.lang.reflect.InvocationTargetException;

/**
 * CompatDiagUtil
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 新系统版本兼容性诊断工具(仅debug生效)
 * <p>
 * 面向Android 17(API 37)的两类“静默”问题提供定位手段:
 * 1) 应用内存限制: 超限被杀时退出原因仍是REASON_OTHER, 描述里带MemoryLimiter;
 * 2) 隐式URI授权: Android 18起不再自动授予, Android 17开始给告警。
 * </p>
 * @since 2026/10/29
 */
public class CompatDiagUtil {

    private static final String TAG = "CompatDiagUtil";
    /**
     * 历史退出记录最多读取条数
     */
    private static final int MAX_EXIT_INFO_COUNT = 5;
    /**
     * 内存限制器杀掉进程时, 退出描述里包含的标记串
     */
    private static final String MEMORY_LIMITER_TAG = "MemoryLimiter";
    /**
     * Android 17的API级别
     */
    private static final int SDK_INT_ANDROID_17 = 37;

    /**
     * 打印最近几次进程退出原因
     * <p>
     * Android 17引入按设备总RAM的应用内存限制, 超限被杀时reason为REASON_OTHER、
     * 描述里含MemoryLimiter。不读描述的话, 这种退出看起来和普通系统回收没区别。
     * </p>
     */
    public static void logRecentExitReasons(Context context) {
        if (!BuildConfig.DEBUG || null == context) return;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;
        try {
            final ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (null == manager) return;
            for (ApplicationExitInfo info : manager.getHistoricalProcessExitReasons(context.getPackageName(), 0, MAX_EXIT_INFO_COUNT)) {
                final String description = null == info.getDescription() ? "" : info.getDescription();
                final boolean byMemoryLimiter = description.contains(MEMORY_LIMITER_TAG);
                JL_Log.d(TAG, "logRecentExitReasons", "reason=" + info.getReason()
                        + ", status=" + info.getStatus()
                        + ", importance=" + info.getImportance()
                        + ", rss=" + (info.getRss() / 1024) + "KB"
                        + ", pss=" + (info.getPss() / 1024) + "KB"
                        + ", memoryLimiter=" + byMemoryLimiter
                        + ", desc=" + description);
            }
        } catch (Exception e) {
            JL_Log.w(TAG, "logRecentExitReasons", "exception : " + e.getMessage());
        }
    }

    /**
     * 开启“隐式URI授权”检测
     * <p>
     * detectImplicitUriPermissionGrant是Android 17新增API, 低版本上反射必然
     * NoSuchMethodException, 属预期分支。走反射是为了避免在低版本运行时直接引用新符号。
     * </p>
     */
    public static void enableImplicitUriPermissionGrantCheck() {
        if (!BuildConfig.DEBUG) return;
        if (Build.VERSION.SDK_INT < SDK_INT_ANDROID_17) return;
        try {
            final StrictMode.VmPolicy.Builder policy = new StrictMode.VmPolicy.Builder();
            StrictMode.VmPolicy.Builder.class
                    .getMethod("detectImplicitUriPermissionGrant")
                    .invoke(policy);
            StrictMode.setVmPolicy(policy.penaltyLog().build());
            JL_Log.d(TAG, "enableImplicitUriPermissionGrantCheck",
                    "enabled. 命中时logcat过滤 \"Please set the grant explicitly in the app\"");
        } catch (NoSuchMethodException ignored) {
            // 预期: 运行在API 37以下的设备
        } catch (InvocationTargetException e) {
            JL_Log.w(TAG, "enableImplicitUriPermissionGrantCheck", "invoke failed. " + e.getCause());
        } catch (Exception e) {
            JL_Log.w(TAG, "enableImplicitUriPermissionGrantCheck", "exception : " + e.getMessage());
        }
    }
}
