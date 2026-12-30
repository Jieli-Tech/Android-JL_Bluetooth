package com.jieli.btsmart.tool.ai.doubao.translate.model.response;

import com.google.gson.annotations.SerializedName;

/**
 * MachineTranslateUsage
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 机器翻译大模型Token用量
 * @since 2026/10/29
 */
public class MachineTranslateUsage {
    @SerializedName("prompt_tokens")
    private Integer promptTokens;
    @SerializedName("completion_tokens")
    private Integer completionTokens;
    @SerializedName("total_tokens")
    private Integer totalTokens;

    public Integer getPromptTokens() {
        return promptTokens;
    }

    public Integer getCompletionTokens() {
        return completionTokens;
    }

    public Integer getTotalTokens() {
        return totalTokens;
    }
}
