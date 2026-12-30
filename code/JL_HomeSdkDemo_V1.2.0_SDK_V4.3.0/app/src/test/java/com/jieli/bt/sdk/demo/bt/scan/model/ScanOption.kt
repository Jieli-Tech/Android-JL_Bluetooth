package com.jieli.bt.sdk.demo.bt.scan.model

import com.jieli.bt.sdk.demo.bt.scan.filter.JLDeviceFilter
import com.jieli.bt.sdk.demo.bt.scan.listener.IDeviceFilter

/**
 * ScanOption
 * @author zqjasonZhong
 * @since 2025/4/15
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 搜索选项
 */
data class ScanOption(val timeout: Long,
    val filters: MutableList<IDeviceFilter> = mutableListOf(JLDeviceFilter())
){

    override fun toString(): String {
        return "ScanOption(timeout=$timeout)"
    }
}
