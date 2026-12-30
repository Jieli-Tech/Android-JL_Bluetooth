package com.jieli.btsmart.tool.translate.codec;

import com.jieli.bluetooth.bean.translation.AudioData;
import com.jieli.bluetooth.constant.Constants;
import com.jieli.btsmart.util.AppUtil;
import com.jieli.jl_audio_decode.callback.OnDecodeStreamCallback;
import com.jieli.jl_audio_decode.callback.OnStateCallback;
import com.jieli.jl_audio_decode.constant.ErrorCode;
import com.jieli.jl_audio_decode.exceptions.OpusException;
import com.jieli.jl_audio_decode.opus.OpusManager;
import com.jieli.jl_audio_decode.opus.model.OpusOption;

/**
 * OpusCodec
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc OPUS音频编解码
 * @since 2025/6/24
 */
public class OpusCodec extends AudioCodec {

    /**
     * 单帧PCM大小: 16KHz、16bit、单声道、40ms
     * <p>
     * 与OpusOption默认的packetSize(40ms)保持一致。
     * </p>
     */
    private static final int PCM_FRAME_BYTES = 16000 * 2 * 40 / 1000;

    /**
     * 编码文件
     *
     * @param pcmFilePath  String PCM文件路径
     * @param opusFilePath String OPUS文件路径
     * @param callback     OnStateCallback 状态回调
     */
    public static void encodeFile(String pcmFilePath, String opusFilePath, OnStateCallback callback) {
        try {
            final OpusManager encoder = new OpusManager();
            encoder.encodeFile(pcmFilePath, opusFilePath, new OnStateCallback() {
                @Override
                public void onStart() {
                    if (null != callback) {
                        callback.onStart();
                    }
                }

                @Override
                public void onComplete(String s) {
                    encoder.release();
                    if (null != callback) {
                        callback.onComplete(s);
                    }
                }

                @Override
                public void onError(int i, String s) {
                    encoder.release();
                    if (null != callback) {
                        callback.onError(i, s);
                    }
                }
            });
        } catch (OpusException e) {
            if (null != callback) {
                callback.onError(ErrorCode.ERR_NONE_INIT, ErrorCode.getErrorMsg(ErrorCode.ERR_NONE_INIT));
            }
        }
    }

    /**
     * OPUS解码器
     */
    private OpusManager mDecoder;
    /**
     * OPUS流式编码器(与解码器实例分离，互不影响)
     */
    private OpusManager mEncoder;

    @Override
    public int getAudioType() {
        return Constants.AUDIO_TYPE_OPUS;
    }

    @Override
    public int getPcmFrameBytes() {
        return PCM_FRAME_BYTES;
    }

    @Override
    public boolean isWorking() {
        if (null == mDecoder) return false;
        return mDecoder.isDecodeStream();
    }

    @Override
    public void startDecodeStream(OnAudioStreamCallback callback) {
        startDecodeStream(new OpusOption(), callback);
    }

    @Override
    public void startDecodeStream(Object option, OnAudioStreamCallback callback) {
        if (!(option instanceof OpusOption)) {
            option = new OpusOption();
        }
        OpusOption opusOption = (OpusOption) option;
        if (null == mDecoder) {
            try {
                mDecoder = new OpusManager();
            } catch (OpusException e) {
                String message = AppUtil.formatString("Failed to init opus manager.\n" +
                        "message : %s", e.getMessage());
                if (null != callback) {
                    callback.onError(getAudioType(), ErrorCode.ERR_NONE_INIT, message);
                }
                return;
            }
        }
        mDecoder.startDecodeStream(opusOption, new OnDecodeStreamCallback() {
            @Override
            public void onDecodeStream(byte[] bytes) {
                if (null != callback) {
                    callback.onStream(getAudioType(), Constants.AUDIO_TYPE_PCM, bytes);
                }
            }

            @Override
            public void onStart() {
                if (null != callback) {
                    callback.onStart(getAudioType());
                }
            }

            @Override
            public void onComplete(String s) {
                if (null != callback) {
                    callback.onStop(getAudioType(), s);
                }
            }

            @Override
            public void onError(int i, String s) {
                //释放时库会以ERR_SDK_RELEASE上抛"本轮流程被终止": 对上层等同停止, 不能当翻译失败处理
                if (i == ErrorCode.ERR_SDK_RELEASE) {
                    if (null != callback) {
                        callback.onStop(getAudioType(), s);
                    }
                    return;
                }
                if (null != callback) {
                    callback.onError(getAudioType(), i, s);
                }
            }
        });
    }

    @Override
    public boolean writeAudioData(AudioData audioData) {
        if (null == audioData || !isWorking() || audioData.getType() != getAudioType())
            return false;
        lastAudioData = audioData;
        mDecoder.writeAudioStream(audioData.getAudioData());
        return true;
    }

    @Override
    public boolean stopDecodeStream() {
        if (!isWorking()) return false;
        mDecoder.stopDecodeStream();
        return true;
    }

    @Override
    public void startEncodeStream(OnEncodeStreamCallback callback) {
        if (null == mEncoder) {
            try {
                mEncoder = new OpusManager();
            } catch (OpusException e) {
                if (null != callback) {
                    callback.onError(getAudioType(), ErrorCode.ERR_NONE_INIT,
                            AppUtil.formatString("Failed to init opus encoder. message : %s", e.getMessage()));
                }
                return;
            }
        }
        mEncoder.startEncodeStream(new com.jieli.jl_audio_decode.callback.OnEncodeStreamCallback() {
            @Override
            public void onEncodeStream(byte[] bytes) {
                if (null != callback) {
                    callback.onEncodeStream(getAudioType(), bytes);
                }
            }

            @Override
            public void onStart() {
                if (null != callback) {
                    callback.onStart(getAudioType());
                }
            }

            @Override
            public void onComplete(String s) {
                if (null != callback) {
                    callback.onStop(getAudioType(), s);
                }
            }

            @Override
            public void onError(int i, String s) {
                //释放时库会以ERR_SDK_RELEASE上抛"本轮流程被终止": 对上层等同停止, 不能当失败处理
                if (i == ErrorCode.ERR_SDK_RELEASE) {
                    if (null != callback) {
                        callback.onStop(getAudioType(), s);
                    }
                    return;
                }
                if (null != callback) {
                    callback.onError(getAudioType(), i, s);
                }
            }
        });
    }

    @Override
    public boolean writePcmData(byte[] data) {
        if (null == mEncoder || null == data || data.length == 0 || !mEncoder.isEncodeStream()) {
            return false;
        }
        mEncoder.writeEncodeStream(data);
        return true;
    }

    @Override
    public boolean stopEncodeStream() {
        if (null == mEncoder || !mEncoder.isEncodeStream()) return false;
        mEncoder.stopEncodeStream();
        return true;
    }

    @Override
    public void release() {
        stopDecodeStream();
        if (null != mDecoder) {
            mDecoder.release();
            mDecoder = null;
        }
        try {
            if (null != mEncoder) {
                mEncoder.stopEncodeStream();
                mEncoder.release();
            }
        } catch (Exception ignored) {
        }
        mEncoder = null;
    }
}
