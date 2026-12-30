package com.jieli.btsmart.tool.ai.doubao.tts.model;

/**
 * ITtsRequest
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc TTS请求体统一接口(兼容V1/V3两种协议)
 * @since 2026/10/29
 */
public interface ITtsRequest {

    /**
     * 序列化为JSON字符串
     */
    String toJson();
}
