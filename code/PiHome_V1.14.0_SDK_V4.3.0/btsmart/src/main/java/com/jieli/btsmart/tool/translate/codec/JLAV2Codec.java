package com.jieli.btsmart.tool.translate.codec;

import com.jieli.bluetooth.bean.translation.AudioData;
import com.jieli.bluetooth.constant.Constants;
import com.jieli.bluetooth.utils.JL_Log;
import com.jieli.btsmart.util.AppUtil;
import com.jieli.lib.audio.v2.JLAudioV2Codec;
import com.jieli.lib.audio.v2.callback.OnStateCallback;
import com.jieli.lib.audio.v2.callback.OnStreamStateCallback;
import com.jieli.lib.audio.v2.constant.ErrorCode;
import com.jieli.lib.audio.v2.model.CodecParam;

/**
 * JLAV2Codec
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc JLA_V2音频编解码
 * @since 2025/7/1
 */
public class JLAV2Codec extends AudioCodec {

    /**
     * 通话翻译的JLA_v2参数
     */
    private static final CodecParam codecParam = new CodecParam()
            .setSampleRate(16000L).setBitRate(16000L).setFrameLenIdx(11);

    private final String tag = getClass().getSimpleName();

    /**
     * PCM文件编码成JLA_V2文件
     *
     * @param pcmFilePath String PCM文件路径
     * @param jlaFilePath String JLA_v2文件路径
     * @param callback    OnStateCallback 状态回调
     */
    public static void encodeFile(String pcmFilePath, String jlaFilePath, OnStateCallback callback) {
        try {
            final JLAudioV2Codec encoder = new JLAudioV2Codec();
            encoder.encodeFile(pcmFilePath, jlaFilePath, codecParam, new OnStateCallback() {
                @Override
                public void onStart() {
                    if (null != callback) {
                        callback.onStart();
                    }
                }

                @Override
                public void onStop(String s) {
                    encoder.release();
                    if (null != callback) {
                        callback.onStop(s);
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
        } catch (RuntimeException e) {
            if (null != callback) {
                callback.onError(ErrorCode.ERR_NOT_INIT, ErrorCode.printErrorCode(ErrorCode.ERR_NOT_INIT));
            }
        }
    }

    /**
     * JLA_v2解码器
     */
    private JLAudioV2Codec mDecoder;
    /**
     * JLA_v2流式编码器(与解码器实例分离，互不影响)
     */
    private JLAudioV2Codec mEncoder;
    /**
     * 是否已打印首包写入日志
     * <p>
     * 仅诊断用: 通话翻译需要上下行两路解码, 首包日志用于确认某一路是否被丢弃。
     * </p>
     */
    private boolean isLoggedFirstWrite;

    @Override
    public int getAudioType() {
        return Constants.AUDIO_TYPE_JLA_V2;
    }

    @Override
    public int getPcmFrameBytes() {
        // FRAME_LEN_ARRAY记录的是单帧采样点数, 16bit单声道 -> 采样点数 * 2字节
        return CodecParam.FRAME_LEN_ARRAY[codecParam.getFrameLenIdx()] * 2;
    }

    @Override
    public boolean isWorking() {
        if (null == mDecoder) return false;
        return mDecoder.isDecoding();
    }

    @Override
    public void startDecodeStream(OnAudioStreamCallback callback) {
        startDecodeStream(codecParam, callback);
    }

    @Override
    public void startDecodeStream(Object option, OnAudioStreamCallback callback) {
        if (!(option instanceof CodecParam)) {
            option = codecParam;
        }
        CodecParam param = (CodecParam) option;
        if (null == mDecoder) {
            try {
                mDecoder = new JLAudioV2Codec();
            } catch (RuntimeException e) {
                String message = AppUtil.formatString("Failed to init jla_v2 manager. " + e);
                if (null != callback) {
                    callback.onError(getAudioType(), ErrorCode.ERR_NOT_INIT, message);
                }
                return;
            }
        }
        mDecoder.startDecodeStream(param, new OnStreamStateCallback() {
            @Override
            public void onStreamData(byte[] bytes) {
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
            public void onStop(String s) {
                if (null != callback) {
                    callback.onStop(getAudioType(), s);
                }
            }

            @Override
            public void onError(int i, String s) {
                if (i == ErrorCode.ERR_SDK_RELEASE) {
                    if (null != callback) {
                        callback.onStop(getAudioType(), "");
                    }
                    return;
                }
                if (null != callback) {
                    callback.onError(getAudioType(), i, s);
                }
            }
        });
        //诊断: 通话翻译上下行各一路解码器, isDecoding 为 false 说明该路没有真正开始解码
        JL_Log.d(tag, "startDecodeStream", "codec : " + System.identityHashCode(this)
                + ", isDecoding : " + mDecoder.isDecoding());
    }

    @Override
    public boolean writeAudioData(AudioData audioData) {
        final boolean isWorking = isWorking();
        if (!isLoggedFirstWrite) {
            isLoggedFirstWrite = true;
            JL_Log.i(tag, "writeAudioData", "first audio. codec : " + System.identityHashCode(this)
                    + ", isWorking : " + isWorking
                    + ", source : " + (null == audioData ? "null" : AudioData.printfAudioSource(audioData.getSource()))
                    + ", type : " + (null == audioData ? -1 : audioData.getType())
                    + ", length : " + (null == audioData ? 0 : audioData.getAudioData().length));
        }
        if (null == audioData || !isWorking || audioData.getType() != getAudioType())
            return false;
        lastAudioData = audioData;
        mDecoder.writeDecodeData(audioData.getAudioData());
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
                mEncoder = new JLAudioV2Codec();
            } catch (RuntimeException e) {
                if (null != callback) {
                    callback.onError(getAudioType(), ErrorCode.ERR_NOT_INIT,
                            AppUtil.formatString("Failed to init jla_v2 encoder. " + e));
                }
                return;
            }
        }
        mEncoder.startEncodeStream(codecParam, new OnStreamStateCallback() {
            @Override
            public void onStreamData(byte[] bytes) {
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
            public void onStop(String s) {
                if (null != callback) {
                    callback.onStop(getAudioType(), s);
                }
            }

            @Override
            public void onError(int i, String s) {
                if (i == ErrorCode.ERR_SDK_RELEASE) {
                    if (null != callback) {
                        callback.onStop(getAudioType(), "");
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
        if (null == mEncoder || null == data || data.length == 0 || !mEncoder.isEncoding()) {
            return false;
        }
        return mEncoder.writeEncodeData(data);
    }

    @Override
    public boolean stopEncodeStream() {
        if (null == mEncoder || !mEncoder.isEncoding()) return false;
        return mEncoder.stopEncodeStream();
    }

    @Override
    public void release() {
        if (null != mDecoder) {
            mDecoder.release();
            mDecoder = null;
        }
        try {
            if (null != mEncoder) {
                mEncoder.release();
            }
        } catch (Exception ignored) {
        }
        mEncoder = null;
    }
}
