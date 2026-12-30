package com.jieli.bt.sdk.demo.bt.scan.listener

import com.jieli.bt.sdk.demo.bt.scan.model.ADVInfo

/**
 * IDeviceFilter
 * @author zqjasonZhong
 * @since 2025/4/15
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 设备过滤规则
 */
fun interface IDeviceFilter {

    /**
     * 解析广播数据
     */
    fun parseAdvData(advInfo: ADVInfo): ADVInfo?
}