package com.jieli.bt.sdk.ui.device

import android.view.View
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.BaseViewHolder
import com.jieli.bluetooth.annotation.ConnectionState
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.data.device.HistoryDevice
import com.jieli.bt.sdk.util.DeviceUtil
import com.jieli.bt.sdk.util.hide
import com.jieli.bt.sdk.util.show

/**
 * HistoryDeviceAdapter
 * @author zqjasonZhong
 * @since 2024/7/25
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 历史记录适配器
 */
class HistoryDeviceAdapter :
    BaseQuickAdapter<HistoryDevice, BaseViewHolder>(R.layout.item_history) {

    init {
        addChildClickViewIds(R.id.iv_info)
    }

    override fun convert(holder: BaseViewHolder, item: HistoryDevice) {
        holder.setText(R.id.tv_device_msg, DeviceUtil.getHistoryName(item.history))
        holder.setImageResource(R.id.iv_device_img, DeviceUtil.getDeviceIconByChip(item.history.chipType))
        holder.setText(R.id.tv_connection, DeviceUtil.connectionString(context, item.connection))
        holder.getView<View>(R.id.view_line).apply {
            if (isLastItem(item)) hide() else show()
        }
    }

    fun updateItem(mac: String, @ConnectionState state: Int) {
        val history = findHistoryDeviceByMac(mac) ?: return
        history.connection = state
        notifyItemChanged(getItemPosition(history))
    }

    private fun isLastItem(item: HistoryDevice): Boolean {
        return getItemPosition(item) == data.size - 1
    }

    private fun findHistoryDeviceByMac(mac: String): HistoryDevice? {
        if (data.isEmpty()) return null
        for (history in data) {
            if (history.history.address == mac || history.history.otaAddress == mac) {
                return history
            }
        }
        return null;
    }
}