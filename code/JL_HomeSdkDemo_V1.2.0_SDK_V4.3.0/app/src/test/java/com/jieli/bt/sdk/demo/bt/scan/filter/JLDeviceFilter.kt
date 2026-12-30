package com.jieli.bt.sdk.demo.bt.scan.filter

import com.jieli.bluetooth.bean.BluetoothOption
import com.jieli.bluetooth.utils.ParseDataUtil
import com.jieli.bt.sdk.demo.bt.scan.listener.IDeviceFilter
import com.jieli.bt.sdk.demo.bt.scan.model.ADVInfo
import com.jieli.bt.sdk.demo.bt.scan.model.JLAdvInfo

/**
 * JLDeviceFilter
 * @author zqjasonZhong
 * @since 2025/4/15
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 杰理产品过滤规则
 */
class JLDeviceFilter : IDeviceFilter {
    override fun parseAdvData(advInfo: ADVInfo): ADVInfo? {
        ParseDataUtil.isFilterBleDevice(BluetoothOption.createDefaultOption(), advInfo.advData)?.let { bleScanMessage ->
            return JLAdvInfo(advInfo.address, advInfo.advData, advInfo.rssi, advInfo.isConnectable, bleScanMessage)
        }
        return null
    }
}