package com.jieli.btsmart.tool.ai.doubao.translate.model.response;

import com.jieli.btsmart.tool.ai.doubao.basic.AIConfig;

/**
 * MachineTranslateResponse
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 机器翻译大模型文本翻译响应
 * @since 2026/10/29
 */
public class MachineTranslateResponse {
    /**
     * 业务状态码, 20000000 表示成功
     */
    private int code;
    /**
     * 状态描述
     */
    private String message;
    /**
     * 翻译结果数据
     */
    private MachineTranslateData data;

    public int getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    public MachineTranslateData getData() {
        return data;
    }

    @Override
    public String toString() {
        return AIConfig.gson.toJson(this);
    }
}
