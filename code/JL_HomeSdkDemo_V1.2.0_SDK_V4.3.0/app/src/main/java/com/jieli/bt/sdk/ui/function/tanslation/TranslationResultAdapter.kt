package com.jieli.bt.sdk.ui.function.tanslation

import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.BaseViewHolder
import com.jieli.bluetooth.bean.translation.AudioData
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.tool.translation.AITranslationImpl
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * @author zqjasonZhong
 * @since 2026/11/23
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译字幕适配器
 */
class TranslationResultAdapter :
    BaseQuickAdapter<AITranslationImpl.TranslationTextResult, BaseViewHolder>(
        R.layout.item_translation_result
    ) {

    companion object {

        /**
         * 字幕时间格式
         */
        private val TIME_FORMAT = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())
    }

    override fun convert(holder: BaseViewHolder, item: AITranslationImpl.TranslationTextResult) {
        holder.setText(
            R.id.tv_result_source,
            CommonUtil.formatString("[%d] %s", item.id, item.sourceText)
        )
        holder.setText(
            R.id.tv_result_target,
            CommonUtil.formatString(
                "[%s] %s",
                TIME_FORMAT.format(Date(item.time)),
                item.targetText
            )
        )
        holder.setText(
            R.id.tv_result_audio,
            CommonUtil.formatString(
                "[%s][%s]",
                AudioData.printfAudioSource(item.audioSource),
                Constants.printAudioType(item.audioType)
            )
        )
    }
}
