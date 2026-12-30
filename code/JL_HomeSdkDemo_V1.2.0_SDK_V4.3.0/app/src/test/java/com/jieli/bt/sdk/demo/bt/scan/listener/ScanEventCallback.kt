package com.jieli.bt.sdk.demo.bt.scan.listener

import com.jieli.bt.sdk.demo.bt.scan.model.ADVInfo
import com.jieli.bt.sdk.demo.bt.scan.model.ScanOption

/**
 * ScanEventCallback
 * @author zqjasonZhong
 * @since 2025/4/15
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 搜索设备回调
 */
interface ScanEventCallback {

    /**
     * 回调开始搜索
     *
     * @param option ScanOption 搜索配置
     */
    fun onStart(option: ScanOption)

    /**
     * 回调发现的设备
     *
     * @param advInfo ADVInfo 广播信息
     */
    fun onFound(advInfo: ADVInfo)

    /**
     * 回调搜索结束
     *
     * @param advInfos List<ADVInfo> 已发现的设备列表
     */
    fun onStop(advInfos: List<ADVInfo>)

    /**
     * 回调搜索错误
     *
     * @param code Int 错误码
     * @param message String 错误描述
     */
    fun onError(code: Int, message: String)
}