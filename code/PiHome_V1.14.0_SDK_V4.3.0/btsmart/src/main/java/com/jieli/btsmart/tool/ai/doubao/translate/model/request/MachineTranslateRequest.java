package com.jieli.btsmart.tool.ai.doubao.translate.model.request;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.annotations.SerializedName;
import com.jieli.btsmart.tool.ai.doubao.basic.AIConfig;

import java.util.List;

/**
 * MachineTranslateRequest
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 机器翻译大模型文本翻译请求
 * @since 2026/10/29
 */
public class MachineTranslateRequest {
    /**
     * 源语言代码, 为空则自动检测源语言(由Gson忽略null字段)
     */
    @SerializedName("source_language")
    @Nullable
    private final String sourceLanguage;
    /**
     * 目标语言代码
     */
    @SerializedName("target_language")
    @NonNull
    private final String targetLanguage;
    /**
     * 待翻译文本列表(不超过16条, 单条不超过1024 Tokens)
     */
    @SerializedName("text_list")
    @NonNull
    private final List<String> textList;

    public MachineTranslateRequest(@Nullable String sourceLanguage, @NonNull String targetLanguage,
                                   @NonNull List<String> textList) {
        this.sourceLanguage = sourceLanguage;
        this.targetLanguage = targetLanguage;
        this.textList = textList;
    }

    @Nullable
    public String getSourceLanguage() {
        return sourceLanguage;
    }

    @NonNull
    public String getTargetLanguage() {
        return targetLanguage;
    }

    @NonNull
    public List<String> getTextList() {
        return textList;
    }

    @Override
    public String toString() {
        return AIConfig.gson.toJson(this);
    }
}
