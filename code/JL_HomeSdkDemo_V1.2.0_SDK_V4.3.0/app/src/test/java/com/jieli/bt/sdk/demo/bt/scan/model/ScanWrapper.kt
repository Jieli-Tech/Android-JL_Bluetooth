package com.jieli.bt.sdk.demo.bt.scan.model

import com.jieli.bt.sdk.demo.bt.scan.listener.ScanEventCallback

/**
 * ScanWrapper
 * @author zqjasonZhong
 * @since 2025/4/15
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 搜索参数封装器
 */
data class ScanWrapper(val option: ScanOption, val callback: ScanEventCallback) {
    var startTime: Long = 0

}
