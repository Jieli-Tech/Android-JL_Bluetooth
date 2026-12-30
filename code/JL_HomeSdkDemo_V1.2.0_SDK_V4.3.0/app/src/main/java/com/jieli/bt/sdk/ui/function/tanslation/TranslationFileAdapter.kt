package com.jieli.bt.sdk.ui.function.tanslation

import androidx.core.content.ContextCompat
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.BaseViewHolder
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.util.FileUtil
import java.util.Locale

/**
 * @author zqjasonZhong
 * @since 2026/11/24
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译音频文件适配器
 */
class TranslationFileAdapter :
    BaseQuickAdapter<TranslationFileItem, BaseViewHolder>(R.layout.item_translation_file) {

    companion object {

        /**
         * 毫秒转 mm:ss
         */
        fun formatDuration(durationMs: Long): String {
            val totalSecond = (durationMs / 1000).coerceAtLeast(0)
            return String.format(
                Locale.getDefault(),
                "%02d:%02d",
                totalSecond / 60,
                totalSecond % 60
            )
        }
    }

    /**
     * 当前选中/播放的文件路径
     *
     * 为null表示没有选中文件
     */
    var playingPath: String? = null
        private set

    /**
     * 当前是否是播放状态
     *
     * 文件名按状态区分颜色：播放中(蓝色)、暂停(橙色)、未选中(默认色)
     */
    var isPlaying: Boolean = false
        private set

    override fun convert(holder: BaseViewHolder, item: TranslationFileItem) {
        holder.setText(R.id.tv_file_name, item.fileName)
        holder.setText(R.id.tv_file_size, FileUtil.formatFileSize(item.file.length()))
        val colorRes = when {
            item.filePath != playingPath -> R.color.text_color
            isPlaying -> R.color.main_color
            else -> R.color.orange_FF9800
        }
        holder.setTextColor(
            R.id.tv_file_name,
            ContextCompat.getColor(context, colorRes)
        )
    }

    /**
     * 刷新播放状态
     *
     * @param filePath 当前选中的文件路径，null表示没有选中文件
     * @param playing 是否正在播放
     */
    fun setPlayingState(filePath: String?, playing: Boolean) {
        if (playingPath == filePath && isPlaying == playing) return
        playingPath = filePath
        isPlaying = playing
        notifyDataSetChanged()
    }
}
