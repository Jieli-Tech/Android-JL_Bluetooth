package com.jieli.bt.sdk.util

import android.Manifest
import android.content.Context
import android.location.LocationManager
import android.os.Build
import android.os.PowerManager
import permissions.dispatcher.PermissionUtils

/**
 * PermissionUtil
 * @author zqjasonZhong
 * @since 2024/8/12
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 权限工具类
 */
object PermissionUtil {

    /**
     * 应用是否具有位置权限
     *
     * @param context Context 上下文
     * @return Boolean 结果
     */
    fun isHasLocationPermission(context: Context): Boolean {
        return PermissionUtils.hasSelfPermissions(context, Manifest.permission.ACCESS_FINE_LOCATION)
                || PermissionUtils.hasSelfPermissions(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
    }

    /**
     * 手机系统是否开启位置服务
     *
     * @param context Context 上下文
     * @return Boolean 结果
     */
    fun isLocationServiceEnabled(context: Context): Boolean {
        val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
                || locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
    }

    /**
     * 应用是否具有读取外部存储器权限
     *
     * @param context Context 上下文
     * @return Boolean 结果
     */
    fun hasReadStoragePermission(context: Context): Boolean {
        return PermissionUtils.hasSelfPermissions(
            context,
            Manifest.permission.READ_EXTERNAL_STORAGE
        )
    }

    /**
     * 应用是否具有写入外部存储器权限
     *
     * @param context Context 上下文
     * @return Boolean 结果
     */
    fun hasWriteStoragePermission(context: Context): Boolean {
        return PermissionUtils.hasSelfPermissions(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        )
    }

    /**
     * 应用是否已经处于白名单
     */
    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager?
        return powerManager?.isIgnoringBatteryOptimizations(context.packageName) ?: false
    }


}