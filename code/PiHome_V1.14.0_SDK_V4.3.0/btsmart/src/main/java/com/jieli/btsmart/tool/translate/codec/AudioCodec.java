package com.jieli.btsmart.tool.translate.codec;

import com.jieli.bluetooth.annotation.AudioType;
import com.jieli.bluetooth.bean.translation.AudioData;

/**
 * AudioCodec
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 音频编解码
 * @since 2025/6/24
 */
public abstract class AudioCodec {
    /**
     * 上一包音频数据
     */
    protected AudioData lastAudioData;

    /**
     * 音频类型
     */
    @AudioType
    public abstract int getAudioType();

    public AudioData getLastAudioData() {
        return lastAudioData;
    }

    public abstract boolean isWorking();

    /**
     * 流式编码时每帧PCM的字节数
     * <p>
     * 流式编码器按帧消费PCM，整段一次性写入会导致只有首帧被编码。
     * 返回0表示不分帧，由实现方自行处理。
     * </p>
     */
    public abstract int getPcmFrameBytes();

    public abstract void startDecodeStream(OnAudioStreamCallback callback);

    public abstract void startDecodeStream(Object option, OnAudioStreamCallback callback);

    public abstract boolean writeAudioData(AudioData audioData);

    public abstract boolean stopDecodeStream();

    /**
     * 开启流式编码(PCM分片 -> 编码字节回调)
     */
    public abstract void startEncodeStream(OnEncodeStreamCallback callback);

    /**
     * 写入PCM分片进行编码
     */
    public abstract boolean writePcmData(byte[] data);

    /**
     * 结束流式编码(刷新最后帧并回调[OnEncodeStreamCallback.onStop])
     */
    public abstract boolean stopEncodeStream();

    public abstract void release();

    public interface OnAudioStreamCallback {

        void onStart(@AudioType int type);

        void onStop(@AudioType int type, String result);

        void onError(@AudioType int type, int code, String message);

        void onStream(@AudioType int srcType, @AudioType int audioType, byte[] data);
    }

    /**
     * 流式编码回调(TTS PCM -> 设备码流)
     */
    public interface OnEncodeStreamCallback {

        void onStart(@AudioType int type);

        void onEncodeStream(@AudioType int type, byte[] data);

        void onStop(@AudioType int type, String result);

        void onError(@AudioType int type, int code, String message);
    }
}
