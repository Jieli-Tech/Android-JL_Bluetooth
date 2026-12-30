package com.jieli.btsmart.util;

import android.content.Context;

import androidx.annotation.Nullable;

import com.jieli.btsmart.R;

/**
 * DialogSizeUtil
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 对话框大屏宽度限制
 * @since 2026/10/29
 */
public class DialogSizeUtil {

    /**
     * 获取对话框最大宽度(像素)
     * <p>
     * 宽屏设备(平板/折叠屏展开)上按屏宽比例算出的宽度会被拉伸, 用此值限制上限;
     * 0表示不限制。
     * </p>
     *
     * @param context Context 上下文
     * @return int 最大宽度(像素), 0表示不限制
     */
    public static int getDialogMaxWidth(@Nullable Context context) {
        if (null == context) return 0;
        return context.getResources().getDimensionPixelSize(R.dimen.dialog_max_width);
    }

    /**
     * 把对话框宽度限制在最大宽度以内
     *
     * @param context Context 上下文
     * @param width   int 期望宽度(像素)
     * @return int 限制后的宽度(像素)
     */
    public static int clampDialogWidth(@Nullable Context context, int width) {
        final int maxWidth = getDialogMaxWidth(context);
        return maxWidth > 0 ? Math.min(width, maxWidth) : width;
    }
}
