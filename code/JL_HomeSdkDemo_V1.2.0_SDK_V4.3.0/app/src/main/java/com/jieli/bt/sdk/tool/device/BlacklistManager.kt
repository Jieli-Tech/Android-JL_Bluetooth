package com.jieli.bt.sdk.tool.device

import android.bluetooth.BluetoothDevice
import java.util.concurrent.CopyOnWriteArraySet

/**
 * BlacklistManager
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/13 11:39
 * note: 黑名单机制
 */
object BlacklistManager {

    private val blacklist = CopyOnWriteArraySet<String>()

    fun isBlacklistDevice(device: BluetoothDevice?): Boolean = isBlacklistDevice(device?.address)

    fun isBlacklistDevice(mac: String?): Boolean = blacklist.contains(mac)

    fun addBlacklist(mac: String) {
        blacklist.add(mac)
    }

    fun removeBlacklist(mac: String) {
        blacklist.remove(mac)
    }

    fun clear() {
        blacklist.clear()
    }
}