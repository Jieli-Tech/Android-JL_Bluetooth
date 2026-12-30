package com.jieli.btsmart.tool.ai.doubao.tts.model;

import com.google.gson.annotations.SerializedName;
import com.jieli.btsmart.tool.ai.doubao.basic.AIConfig;

/**
 * AudioParams
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc TTS V3 音频参数(req_params.audio_params)
 * @since 2026/10/29
 */
public class AudioParams {
    /**
     * PCM编码格式
     */
    public static final String FORMAT_PCM = "pcm";
    /**
     * MP3编码格式
     */
    public static final String FORMAT_MP3 = "mp3";
    /**
     * OGG_OPUS编码格式
     */
    public static final String FORMAT_OGG_OPUS = "ogg_opus";
    /**
     * 本地播放/编码链路固定使用16k采样率
     */
    public static final int SAMPLE_RATE = 16000;

    /**
     * 音频编码格式: mp3/ogg_opus/pcm
     */
    private final String format;
    /**
     * 音频采样率
     */
    @SerializedName("sample_rate")
    private final int sampleRate;

    public AudioParams() {
        this(FORMAT_PCM, SAMPLE_RATE);
    }

    public AudioParams(String format, int sampleRate) {
        this.format = format;
        this.sampleRate = sampleRate;
    }

    public String getFormat() {
        return format;
    }

    public int getSampleRate() {
        return sampleRate;
    }

    @Override
    public String toString() {
        return AIConfig.gson.toJson(this);
    }
}
