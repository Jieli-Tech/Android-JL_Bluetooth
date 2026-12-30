package com.jieli.bt.sdk.demo.bt.scan.model

/**
 * ADVInfo
 * @author zqjasonZhong
 * @since 2025/4/15
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 广播信息
 */
open class ADVInfo(
    val address: String,
    var advData: ByteArray = ByteArray(0),
    var rssi: Int = 127,
    var isConnectable: Boolean = true,
    var productType: Int = TYPE_UNKNOWN
) {

    companion object {
        const val TYPE_UNKNOWN = -1
        const val TYPE_JL = 1
    }

    override fun toString(): String {
        return "ADVInfo(address='$address', advData=${advData.contentToString()}, rssi=$rssi, isConnectable=$isConnectable, productType=$productType)"
    }

}
