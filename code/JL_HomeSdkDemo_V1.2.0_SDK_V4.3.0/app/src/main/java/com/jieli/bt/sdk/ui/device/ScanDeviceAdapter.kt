package com.jieli.bt.sdk.ui.device

import android.annotation.SuppressLint
import android.view.View
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.BaseViewHolder
import com.jieli.bluetooth.annotation.ConnectionState
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.data.device.ScanDevice
import com.jieli.bt.sdk.util.DeviceUtil
import com.jieli.bt.sdk.util.hide
import com.jieli.bt.sdk.util.show
import com.wang.avi.AVLoadingIndicatorView

/**
 * ScanDeviceAdapter
 * @author zqjasonZhong
 * @since 2024/7/25
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 搜索设备适配器
 */
class ScanDeviceAdapter : BaseQuickAdapter<ScanDevice, BaseViewHolder>(R.layout.item_scan_device) {

    override fun convert(holder: BaseViewHolder, item: ScanDevice) {
        holder.setText(R.id.tv_device_msg, DeviceUtil.getDeviceName(item.device))
        holder.setImageResource(
            R.id.iv_device_img,
            DeviceUtil.getDeviceIconByAdv(item.message.deviceType)
        )
        holder.getView<AVLoadingIndicatorView>(R.id.aiv_loading).also {
            if (item.connection == StateCode.CONNECTION_CONNECTING) {
                it.visibility = View.VISIBLE
                it.show()
            } else {
                it.hide()
                it.visibility = View.GONE
            }
        }
        holder.getView<View>(R.id.view_line).apply {
            if (isLastItem(item)) hide() else show()
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    fun updateItem(mac: String, @ConnectionState state: Int) {
        val scanDevice = findScanDeviceByMac(mac) ?: return
        scanDevice.connection = state
        if (scanDevice.connection == StateCode.CONNECTION_OK) {
            data.remove(scanDevice)
            notifyDataSetChanged()
        } else {
            notifyItemChanged(getItemPosition(scanDevice))
        }
    }

    private fun isLastItem(item: ScanDevice): Boolean {
        return getItemPosition(item) == data.size - 1
    }

    private fun findScanDeviceByMac(mac: String): ScanDevice? {
        if (data.isEmpty()) return null
        for (scanDevice in data) {
            if (scanDevice.device.address == mac || scanDevice.message.edrAddr == mac) {
                return scanDevice
            }
        }
        return null
    }
}