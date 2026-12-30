package com.jieli.btsmart.tool.ai.doubao.translate.model.response;

import com.google.gson.annotations.SerializedName;

import java.util.List;

/**
 * MachineTranslateData
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 机器翻译大模型翻译结果数据
 * @since 2026/10/29
 */
public class MachineTranslateData {
    /**
     * 翻译结果列表, 与请求中的 text_list 一一对应
     */
    @SerializedName("translation_list")
    private List<MachineTranslateItem> translationList;

    public List<MachineTranslateItem> getTranslationList() {
        return translationList;
    }
}
