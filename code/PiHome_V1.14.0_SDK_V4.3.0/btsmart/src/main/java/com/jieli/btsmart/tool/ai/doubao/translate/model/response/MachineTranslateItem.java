package com.jieli.btsmart.tool.ai.doubao.translate.model.response;

import com.google.gson.annotations.SerializedName;

/**
 * MachineTranslateItem
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 机器翻译大模型单条翻译结果
 * @since 2026/10/29
 */
public class MachineTranslateItem {
    /**
     * 翻译结果文本
     */
    private String translation;
    /**
     * 自动检测到的源语言代码(仅未指定 source_language 时返回)
     */
    @SerializedName("detected_source_language")
    private String detectedSourceLanguage;
    /**
     * Token 用量统计
     */
    private MachineTranslateUsage usage;

    public String getTranslation() {
        return translation;
    }

    public String getDetectedSourceLanguage() {
        return detectedSourceLanguage;
    }

    public MachineTranslateUsage getUsage() {
        return usage;
    }
}
