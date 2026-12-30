package com.jieli.bt.sdk.demo.bt.scan.model

import com.jieli.bluetooth.bean.BleScanMessage

/**
 * JLAdvInfo
 * @author zqjasonZhong
 * @since 2025/4/15
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 杰理产品广播包信息
 */
class JLAdvInfo(
    address: String,
    advData: ByteArray = ByteArray(0),
    rssi: Int = 127,
    isConnectable: Boolean = true,
    var bleScanMessage: BleScanMessage
) : ADVInfo(address, advData, rssi, isConnectable, TYPE_JL) {

    override fun toString(): String {
        return "JLAdvInfo(address='$address', advData=${advData.contentToString()}, rssi=$rssi, isConnectable=$isConnectable, \nbleScanMessage=$bleScanMessage)"
    }

}