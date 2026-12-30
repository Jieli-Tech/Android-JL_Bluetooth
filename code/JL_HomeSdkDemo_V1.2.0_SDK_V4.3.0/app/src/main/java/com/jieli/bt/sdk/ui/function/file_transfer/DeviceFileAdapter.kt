package com.jieli.bt.sdk.ui.function.file_transfer

import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.module.LoadMoreModule
import com.chad.library.adapter.base.viewholder.BaseViewHolder
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.data.resource.DeviceFile
import com.jieli.bt.sdk.util.FileUtil
import com.jieli.filebrowse.bean.FileStruct

/**
 * DeviceFileAdapter
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/4/22
 * note: 设备文件适配器
 */
class DeviceFileAdapter : BaseQuickAdapter<DeviceFile, BaseViewHolder>(R.layout.item_device_file),
    LoadMoreModule {

    init {
        addChildClickViewIds(R.id.btn_download, R.id.btn_remove)
    }

    override fun convert(
        holder: BaseViewHolder,
        item: DeviceFile
    ) {
        val isFile = item.file.isFile
        val isFileDownloaded = isFile && item.isFileDownloaded()
        holder.setImageResource(
            R.id.iv_icon,
            if (isFile) R.drawable.ic_file else R.drawable.ic_folder_yellow
        )
        holder.setText(R.id.tv_file_name, item.file.name)
        val btnDownload = holder.getView<ImageButton>(R.id.btn_download)
        btnDownload.visibility = (if (isFile) View.VISIBLE else View.GONE)
        btnDownload.setImageResource(if (isFileDownloaded) R.drawable.ic_downloaded_green else R.drawable.ic_download_blue)
        val tvFilePath = holder.getView<TextView>(R.id.tv_file_path)
        tvFilePath.visibility = if (isFileDownloaded) View.VISIBLE else View.GONE
        if (isFileDownloaded) {
            tvFilePath.text = FileUtil.formatFilePath(item.getLocalPath())
        }
        holder.setGone(R.id.btn_remove, !isFile)

        holder.getView<ConstraintLayout>(R.id.cl_content).setOnClickListener { v ->
            getOnItemClickListener()?.onItemClick(this@DeviceFileAdapter, v, getItemPosition(item))
        }
    }

    fun removeItem(file: FileStruct) {
        val item = findItem(file) ?: return
        remove(item)
    }

    private fun findItem(file: FileStruct): DeviceFile? {
        for (item in data) {
            if (item.file.fileStruct == file) {
                return item
            }
        }
        return null
    }
}