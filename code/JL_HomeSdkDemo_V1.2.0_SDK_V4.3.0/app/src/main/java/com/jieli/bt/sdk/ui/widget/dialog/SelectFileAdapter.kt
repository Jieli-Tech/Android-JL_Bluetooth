package com.jieli.bt.sdk.ui.widget.dialog

import android.annotation.SuppressLint
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.BaseViewHolder
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.util.FileUtil
import java.io.File

/**
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 选择文件适配器
 * @since 2024/1/25
 */
class SelectFileAdapter : BaseQuickAdapter<File, BaseViewHolder>(R.layout.item_select_file) {
    var selectedFile: File? = null
        private set

    override fun convert(holder: BaseViewHolder, item: File) {
        holder.setText(
            R.id.tv_file_msg,
            CommonUtil.formatString(
                "%s(%s)",
                item.getName(),
                FileUtil.formatFileSize(item.length())
            )
        )
        holder.setImageResource(
            R.id.iv_state,
            if (isSelectedItem(item)) R.drawable.ic_choose_sel else R.drawable.ic_choose_nol
        )
    }

    fun isSelectedItem(file: File?): Boolean {
        if (null == file) return false
        return file == selectedFile
    }

    @SuppressLint("NotifyDataSetChanged")
    fun updateSelectedFile(file: File?) {
        var isChange = false
        if (selectedFile == null) {
            selectedFile = file
            isChange = true
        } else if (selectedFile != file) {
            selectedFile = file
            isChange = true
        }
        if (isChange) notifyDataSetChanged()
    }
}
