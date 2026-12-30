package com.jieli.bt.sdk.ui.function.replace_tone

import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.BaseViewHolder
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.data.tone.ToneFile

/**
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 提示音文件适配器
 * @since 2024/1/25
 */
class ToneFileAdapter : BaseQuickAdapter<ToneFile, BaseViewHolder>(R.layout.item_tone) {
    init {
        addChildClickViewIds(R.id.iv_state)
    }

    override fun convert(holder: BaseViewHolder, item: ToneFile) {
        holder.setText(R.id.tv_seq, item.seq.toString())
        holder.setText(R.id.tv_name, item.name)
        holder.setText(
            R.id.tv_nickname, "${context.getString(R.string.nickname)} : ${item.nickname}"
        )
        val file = item.file
        if (null != file) {
            holder.setImageResource(R.id.iv_state, R.drawable.ic_choose_sel)
            holder.setText(
                R.id.tv_file_path,
                "${context.getString(R.string.file_path)} : ${file.path}"
            )
        } else {
            holder.setImageResource(R.id.iv_state, R.drawable.ic_add_file)
        }
    }

    val selectedToneList: MutableList<ToneFile>
        get() {
            val list = mutableListOf<ToneFile>()
            for (tone in data) {
                if (tone.file != null) {
                    list.add(tone)
                }
            }
            return list
        }
}
