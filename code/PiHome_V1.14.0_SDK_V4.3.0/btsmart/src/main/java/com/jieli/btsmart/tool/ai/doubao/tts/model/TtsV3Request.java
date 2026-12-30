package com.jieli.btsmart.tool.ai.doubao.tts.model;

import com.google.gson.annotations.SerializedName;
import com.jieli.btsmart.tool.ai.doubao.basic.AIConfig;

/**
 * TtsV3Request
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc TTS V3 单向流式请求(sendText帧负载)
 * @since 2026/10/29
 */
public class TtsV3Request implements ITtsRequest {
    /**
     * 用户信息
     */
    private final User user;
    /**
     * 请求参数
     */
    @SerializedName("req_params")
    private final RequestParams reqParams;

    public TtsV3Request(User user, RequestParams reqParams) {
        this.user = user;
        this.reqParams = reqParams;
    }

    public User getUser() {
        return user;
    }

    public RequestParams getReqParams() {
        return reqParams;
    }

    @Override
    public String toJson() {
        return toString();
    }

    @Override
    public String toString() {
        return AIConfig.gson.toJson(this);
    }
}
