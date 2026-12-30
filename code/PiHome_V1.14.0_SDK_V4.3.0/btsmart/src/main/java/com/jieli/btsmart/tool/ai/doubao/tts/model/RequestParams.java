package com.jieli.btsmart.tool.ai.doubao.tts.model;

import com.google.gson.annotations.SerializedName;
import com.jieli.btsmart.tool.ai.doubao.basic.AIConfig;

/**
 * RequestParams
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc TTS V3 语音合成请求参数(req_params)
 * @since 2026/10/29
 */
public class RequestParams {
    /**
     * 输入文本
     */
    private final String text;
    /**
     * 发音人
     */
    private final String speaker;
    /**
     * 音频参数
     */
    @SerializedName("audio_params")
    private final AudioParams audioParams;
    /**
     * 用户自定义参数(JSON字符串)
     */
    private final String additions;

    public RequestParams(String text, String speaker) {
        this(text, speaker, new AudioParams(), null);
    }

    public RequestParams(String text, String speaker, AudioParams audioParams, String additions) {
        this.text = text;
        this.speaker = speaker;
        this.audioParams = audioParams;
        this.additions = additions;
    }

    public String getText() {
        return text;
    }

    public String getSpeaker() {
        return speaker;
    }

    public AudioParams getAudioParams() {
        return audioParams;
    }

    public String getAdditions() {
        return additions;
    }

    @Override
    public String toString() {
        return AIConfig.gson.toJson(this);
    }
}
