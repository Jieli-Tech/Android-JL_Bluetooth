package com.jieli.btsmart.ui.translate.record;

import androidx.annotation.Nullable;

/**
 * TranslationSubtitleAccumulator
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译字幕文本累积器
 * <p>
 * 实时翻译按2秒间隔把相邻分句合并成一条记录回调, 同一条记录每次回调的都是"当前记录"的完整文本。
 * 只有用当前记录已上屏的文本做前缀判断, 才能区分"同一记录变长"和"新的一句";
 * 直接用会话全量已显示文本判断, 新记录之后的每次合并都会把整条记录重复追加一遍。
 * </p>
 * @since 2026/11/24
 */
class TranslationSubtitleAccumulator {

    /**
     * 已封存的历史记录文本
     */
    private String committed = "";
    /**
     * 当前记录已上屏的文本
     */
    private String paragraph = "";

    /**
     * 追加一段回调文本
     *
     * @param text String 本次回调的文本, 可以为空
     * @return String 更新后的全量显示文本
     */
    String append(@Nullable String text) {
        if (null == text || text.isEmpty()) return getText();
        if (!paragraph.isEmpty() && text.startsWith(paragraph)) {
            //当前记录的分句合并/重复回调: 用完整文本替换当前段落, 不能追加。
            //取舍: 新一句恰好以上一条记录全文开头时会按合并处理(少显示一次前缀),
            //但不会像全量前缀判断那样每句都重复。
            paragraph = text;
        } else {
            //新记录: 上一段落封存为历史, 新文本作为当前段落
            committed += paragraph;
            paragraph = text;
        }
        return getText();
    }

    /**
     * 获取全量显示文本
     *
     * @return String 已显示文本
     */
    String getText() {
        return committed + paragraph;
    }
}
