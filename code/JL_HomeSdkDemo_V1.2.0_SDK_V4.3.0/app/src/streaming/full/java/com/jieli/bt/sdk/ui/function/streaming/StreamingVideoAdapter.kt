package com.jieli.bt.sdk.ui.function.streaming

import android.annotation.SuppressLint
import android.widget.ImageView
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.BaseViewHolder
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.util.FileUtil
import java.io.File

/**
 * StreamingVideoAdapter
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 选择推送视频适配器
 */
class StreamingVideoAdapter :
    BaseQuickAdapter<File, BaseViewHolder>(R.layout.item_choose_file) {

    var selectedItem: File? = null
        private set

    override fun convert(holder: BaseViewHolder, item: File) {
        holder.setText(
            R.id.tv_file_name,
            "${item.name}\t\t${FileUtil.formatFileSize(item.length())}"
        )
        holder.setText(R.id.tv_file_path, FileUtil.formatFilePath(item.path))
        holder.getView<ImageView>(R.id.iv_choose_status).setImageResource(
            if (isSelected(item)) R.drawable.ic_choose_sel else R.drawable.ic_choose_nol
        )
    }

    fun isSelected(file: File?): Boolean = null != file && selectedItem == file

    @SuppressLint("NotifyDataSetChanged")
    fun updateSelectedItem(file: File?) {
        if (selectedItem != file) {
            selectedItem = file
            notifyDataSetChanged()
        }
    }
}
