package com.jieli.btsmart.util;

import android.os.Build;
import android.text.TextUtils;

import java.lang.reflect.Method;

/**
 * HarmonyUtils
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/4/7
 * note: 鸿蒙系统工具类
 */
public class HarmonyUtils {

    /**
     * 是否为任意版本鸿蒙系统（包含老款带 Android 兼容层的鸿蒙 4.x 及以下）
     */
    public static boolean isHarmonyOs() {
        try {
            Class<?> buildExClass = Class.forName("com.huawei.system.BuildEx");
            Object osBrand = buildExClass.getMethod("getOsBrand").invoke(buildExClass);
            return "Harmony".equalsIgnoreCase(osBrand != null ? osBrand.toString() : "");
        } catch (Throwable e) {
            return false;
        }
    }

    /**
     * 是否为纯血鸿蒙 HarmonyOS NEXT（无 Android 兼容层，5.x 及以上）
     */
    public static boolean isHarmonyOSNext() {
        // 1. 先判断是否为华为或荣耀品牌
        boolean isHuaweiBrand = "HUAWEI".equalsIgnoreCase(Build.BRAND)
                || "HONOR".equalsIgnoreCase(Build.BRAND);
        if (!isHuaweiBrand) {
            return false;
        }
        // 2. 核心判断：Build.DISPLAY 以 "System" 开头则为纯血鸿蒙
        return Build.DISPLAY != null && Build.DISPLAY.startsWith("System");
    }

    /**
     * 获取鸿蒙版本号（如 "5.0.0"）
     * 非鸿蒙设备返回空字符串 ""
     */
    public static String getHarmonyVersion() {
        return getSystemProp("hw_sc.build.platform.version", "");
    }

    /**
     * 获取鸿蒙显示版本号（Build.DISPLAY）
     */
    public static String getHarmonyDisplayVersion() {
        return Build.DISPLAY != null ? Build.DISPLAY : "";
    }

    /**
     * 读取系统底层属性
     */
    private static String getSystemProp(String key, String defaultValue) {
        try {
            Class<?> spClass = Class.forName("android.os.SystemProperties");
            Method method = spClass.getDeclaredMethod("get", String.class);
            String value = (String) method.invoke(spClass, key);
            if (!TextUtils.isEmpty(value)) {
                return value;
            }
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return defaultValue;
    }
}
