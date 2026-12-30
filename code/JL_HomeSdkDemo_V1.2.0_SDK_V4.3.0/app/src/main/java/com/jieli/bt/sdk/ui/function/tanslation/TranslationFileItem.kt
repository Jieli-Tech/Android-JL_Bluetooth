package com.jieli.bt.sdk.ui.function.tanslation

import java.io.File

/**
 * @author zqjasonZhong
 * @since 2026/11/24
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译音频文件
 *
 * 翻译文件管理页面的列表项数据，只包含录音文件夹/翻译文件夹下的WAV文件。
 */
data class TranslationFileItem(
    /**
     * 音频文件
     */
    val file: File,
    /**
     * 音频时长(ms)
     *
     * 无法解析时为0，界面按0处理
     */
    val durationMs: Long,
) {

    /**
     * 文件绝对路径
     */
    val filePath: String get() = file.absolutePath

    /**
     * 文件名
     */
    val fileName: String get() = file.name
}
