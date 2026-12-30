package com.jieli.bt.sdk.ui.common

import android.annotation.SuppressLint
import android.widget.ImageView
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.BaseViewHolder
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.data.resource.ResourceInfo
import com.jieli.bt.sdk.util.FileUtil

/**
 * SelectFileAdapter
 * @author zqjasonZhong
 * @since 2025/5/12
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 选择文件适配器
 */
class SelectFileAdapter :
    BaseQuickAdapter<ResourceInfo, BaseViewHolder>(R.layout.item_choose_file) {

    var selectFile: ResourceInfo? = null
        private set

    override fun convert(holder: BaseViewHolder, item: ResourceInfo) {
        holder.setText(
            R.id.tv_file_name,
            "${item.getName()}\t\t${FileUtil.formatFileSize(item.getFileSize())}"
        )
        holder.setText(R.id.tv_file_path, FileUtil.formatFilePath(item.path))
        holder.getView<ImageView>(R.id.iv_choose_status).setImageResource(
            if (isSelectItem(item)) {
                R.drawable.ic_choose_sel
            } else {
                R.drawable.ic_choose_nol
            }
        )
    }

    fun isSelectItem(item: ResourceInfo): Boolean = item == selectFile

    @SuppressLint("NotifyDataSetChanged")
    fun updateSelectItem(item: ResourceInfo?) {
        if (selectFile != item) {
            selectFile = item
            notifyDataSetChanged()
        }
    }
}