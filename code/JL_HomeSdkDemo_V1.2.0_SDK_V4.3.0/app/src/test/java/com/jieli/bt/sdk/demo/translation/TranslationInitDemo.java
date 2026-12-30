package com.jieli.bt.sdk.demo.translation;

import android.bluetooth.BluetoothDevice;

import androidx.annotation.NonNull;

import com.jieli.bluetooth.bean.base.BaseError;
import com.jieli.bluetooth.bean.translation.AudioData;
import com.jieli.bluetooth.bean.translation.TranslationMode;
import com.jieli.bluetooth.bean.translation.TranslationOption;
import com.jieli.bluetooth.bean.translation.TranslationResult;
import com.jieli.bluetooth.constant.Constants;
import com.jieli.bluetooth.impl.rcsp.RCSPController;
import com.jieli.bluetooth.impl.rcsp.RcspOpImpl;
import com.jieli.bluetooth.impl.rcsp.translation.TranslationImpl;
import com.jieli.bluetooth.interfaces.IActionCallback;
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback;
import com.jieli.bluetooth.interfaces.rcsp.translation.AITranslationCallback;
import com.jieli.bluetooth.interfaces.rcsp.translation.IAITranslationApi;
import com.jieli.bluetooth.interfaces.rcsp.translation.IReconnectDeviceProxy;
import com.jieli.bluetooth.interfaces.rcsp.translation.TranslationCallback;
import com.jieli.jl_audio_decode.callback.OnDecodeStreamCallback;
import com.jieli.jl_audio_decode.callback.OnEncodeStreamCallback;
import com.jieli.jl_audio_decode.exceptions.OpusException;
import com.jieli.jl_audio_decode.opus.OpusManager;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

/**
 * TranslationInitDemo
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译功能初始化示例代码
 * @since 2025/1/5
 */
class TranslationInitDemo {

    private TranslationImpl translationImpl = null;


    void init() {
        //获取RCSP基础操作对象(前提: RCSP初始化已完成）
        final RcspOpImpl rcspOp = RCSPController.getInstance().getRcspOp();
        //创建翻译功能对象，适合需要持有多个翻译功能对象的场景
        translationImpl = new TranslationImpl(rcspOp, //RCSP操作对象
                new CustomAITranslation(),            //云翻译代理实现(通知云翻译操作，杰理翻译流程。若是null，则需要用户自定义翻译流程)
                rcspOp.getConnectedDevice(),          //操作设备(可以指定不同的操作设备。若是null,则读取当前操作设备)
                new TranslationOption(),              //翻译功能选项(可以指定数据传输方式等)
                new IReconnectDeviceProxy() {
                    @Override
                    public void reconnectDevice(String address, long timeout, IActionCallback<BluetoothDevice> callback) {
                        //回连设备
                    }

                    @Override
                    public void disconnectDevice(String address, IActionCallback<Boolean> callback) {
                        //断开设备
                    }
                });   //回连设备代理实现
        // (用于面对面翻译(左耳右耳)模式)
        // (如果是自定义蓝牙实现，需要自行实现；反之，则使用内置实现即可，不需要实现)

        // SDK也提供单例创建方式，适合持有单个翻译功能对象的场景(推荐方式)
        // translationImpl = TranslationImpl.instance(rcspOp, new CustomAITranslation(), rcspOp.getConnectedDevice(),
        //        new TranslationOption());

        boolean isSupportTranslation = translationImpl.isSupportTranslation();
        if (!isSupportTranslation) { // 设备不支持翻译功能
            destroyTranslationImpl();
            return;
        }
        final TranslationCallback translationCallback = new TranslationCallback() {
            @Override
            public void onModeChange(@NonNull BluetoothDevice device, @NonNull TranslationMode mode) {
                //回调翻译模式改变
            }

            @Override
            public void onReceiveAudioData(@NonNull BluetoothDevice device, @NonNull AudioData audioData) {
                //回调接收到的音频数据
            }

            @Override
            public void onError(BluetoothDevice device, int code, String message) {
                //回调错误事件
            }
        };
        // 添加翻译事件回调
        translationImpl.addTranslationCallback(translationCallback);

        // 不再使用翻译功能，需要释放翻译功能对象
        // translationImpl.removeTranslationCallback(translationCallback);
        // destroyTranslationImpl();
    }

    void initByCustomAITranslation() {
        //获取RCSP基础操作对象(前提: RCSP初始化已完成）
        final RcspOpImpl rcspOp = RCSPController.getInstance().getRcspOp();
        translationImpl = TranslationImpl.instance(rcspOp, //RCSP操作对象
                new CustomAITranslation()); // 创建AI翻译代理实现
        boolean isSupportTranslation = translationImpl.isSupportTranslation();
        if (!isSupportTranslation) { // 设备不支持翻译功能
            destroyTranslationImpl();
            return;
        }
        final TranslationCallback translationCallback = new TranslationCallback() {
            @Override
            public void onModeChange(@NonNull BluetoothDevice device, @NonNull TranslationMode mode) {
                //回调翻译模式改变
            }

            @Override
            public void onReceiveAudioData(@NonNull BluetoothDevice device, @NonNull AudioData audioData) {
                //回调接收到的音频数据
            }

            @Override
            public void onError(BluetoothDevice device, int code, String message) {
                //回调错误事件
            }
        };
        //添加翻译事件回调
        translationImpl.addTranslationCallback(translationCallback);

        // 不再使用翻译功能，需要释放翻译功能对象
        // translationImpl.removeTranslationCallback(translationCallback);
        // destroyTranslationImpl();
    }

    void initByCustomTranslationFlow() {
        //获取RCSP基础操作对象(前提: RCSP初始化已完成）
        final RcspOpImpl rcspOp = RCSPController.getInstance().getRcspOp();
        translationImpl = TranslationImpl.instance(rcspOp,  //RCSP操作对象
                null); // 自定义AI翻译流程
        boolean isSupportTranslation = translationImpl.isSupportTranslation();
        if (!isSupportTranslation) { // 设备不支持翻译功能
            destroyTranslationImpl();
            return;
        }
        final TranslationCallback translationCallback = new TranslationCallback() {
            @Override
            public void onModeChange(@NonNull BluetoothDevice device, @NonNull TranslationMode mode) {
                // 回调翻译模式改变
                // 自行处理各种模式
                switch (mode.getMode()) {
                    case TranslationMode.MODE_IDLE: {
                        // 空闲模式
                        break;
                    }
                    case TranslationMode.MODE_RECORD: {
                        // 录音模式
                        // 进入录音模式成功，可以决定是设备端发起录音，还是APP端发起设备录音
                        break;
                    }
                    case TranslationMode.MODE_RECORDING_TRANSLATION: {
                        // 录音翻译模式
                        // 进入录音翻译模式成功，可以决定是设备端发起录音，还是APP端发起设备录音，还是APP端自行录音
                        break;
                    }
                    case TranslationMode.MODE_CALL_TRANSLATION: {
                        // 通话翻译模式
                        // 等待回调设备端上传的音频数据
                        break;
                    }
                    case TranslationMode.MODE_AUDIO_TRANSLATION: {
                        // 音视频翻译模式
                        // 等待回调设备端上传的音频数据
                        break;
                    }
                    case TranslationMode.MODE_FACE_TO_FACE_TRANSLATION: {
                        // 面对面翻译(手机耳机)模式
                        // 等待回调设备端上传的音频数据
                        break;
                    }
                    case TranslationMode.MODE_CALL_TRANSLATION_WITH_STEREO: {
                        // 通话翻译立体声模式
                        // 等待回调设备端上传的音频数据
                        break;
                    }
                    case TranslationMode.MODE_CALL_RECORD: {
                        // 通话录音模式
                        // 等待回调设备端上传的音频数据
                        break;
                    }
                    case TranslationMode.MODE_F2F_TRANSLATION_LEFT_AND_RIGHT_EAR: {
                        // 面对面翻译(左耳右耳)模式(类似 通话翻译流程 )
                        // 等待回调设备端上传的音频数据
                        break;
                    }
                }
            }

            @Override
            public void onReceiveAudioData(@NonNull BluetoothDevice device, @NonNull AudioData audioData) {
                // 回调接收到的音频数据
                final TranslationMode mode = translationImpl.getTranslationMode();
                if (null == mode || mode.getMode() == TranslationMode.MODE_IDLE) return;
                // 自行处理各种模式
                switch (mode.getMode()) {
                    case TranslationMode.MODE_IDLE: {
                        // 空闲模式，退出翻译流程
                        break;
                    }
                    case TranslationMode.MODE_RECORD: {
                        // 录音模式
                        // 1. 根据音频数据类型(audioData.getType())解码数据
                        // 2. 把解码后的音频数据保存成录音文件
                        break;
                    }
                    case TranslationMode.MODE_RECORDING_TRANSLATION: {
                        // 录音翻译模式
                        // 1. 根据音频数据类型(audioData.getType())解码数据
                        // 2. 把解码后的音频数据，送入云服务器进行翻译
                        // 3. 把翻译结果，合成语音，把合成的语音，编码成OPUS数据，下发到设备
                        break;
                    }
                    case TranslationMode.MODE_CALL_TRANSLATION: {
                        // 通话翻译模式
                        // 1. 根据音频数据类型(audioData.getType())解码数据
                        // 2. 把解码后的上行音频数据，送入云服务器进行翻译
                        // 2.1 把上行音频翻译结果，合成语音，把合成的语音，编码成OPUS/JLAV2数据，下发到设备
                        // 3. 把解码后的下行音频数据，送入云服务器进行翻译
                        // 3.1 把下行音频翻译结果，合成语音，把合成的语音，编码成OPUS/JLAV2数据，下发到设备
                        break;
                    }
                    case TranslationMode.MODE_AUDIO_TRANSLATION: {
                        // 音视频翻译模式
                        // 1. 根据音频数据类型(audioData.getType())解码数据
                        // 2. 把解码后的音频数据，送入云服务器进行翻译
                        // 3. 把翻译结果，显示字幕 或者 合成语音并播报
                        break;
                    }
                    case TranslationMode.MODE_FACE_TO_FACE_TRANSLATION: {
                        // 面对面翻译(手机耳机)模式
                        // 1. 根据音频数据类型(audioData.getType())解码数据
                        // 2. 把解码后的手机录音数据，送入云服务器进行翻译
                        // 2.1 把手机录音翻译结果，合成语音，把合成的语音，编码成OPUS数据，下发到设备
                        // 3. 把解码后的设备录音数据，送入云服务器进行翻译
                        // 3.1 把设备录音翻译结果，合成语音，把合成的语音，编码成OPUS数据，下发到设备
                        break;
                    }
                    case TranslationMode.MODE_CALL_TRANSLATION_WITH_STEREO: {
                        // 通话翻译立体声模式
                        // 1. 根据音频数据类型(audioData.getType())解码数据(立体声)
                        // 2. 把立体声分离成左右声道，左声道固定是上行数据，右声道固定是下行数据
                        // 3. 把上行音频数据，送入云服务器进行翻译
                        // 3.1 把上行音频翻译结果，合成语音，把合成的语音，编码成OPUS数据，下发到设备
                        // 4. 把下行音频数据，送入云服务器进行翻译
                        // 4.1 把下行音频翻译结果，合成语音，把合成的语音，编码成OPUS数据，下发到设备
                        break;
                    }
                    case TranslationMode.MODE_CALL_RECORD: {
                        // 通话录音模式
                        // 1. 根据音频数据类型(audioData.getType())解码数据(立体声)
                        // 2. 把立体声分离成左右声道，左声道固定是上行数据，右声道固定是下行数据
                        // 2.1 把上行音频数据，保存成左声道录音文件
                        // 2.2 把下行音频数据，保存成右声道录音文件
                        break;
                    }
                    case TranslationMode.MODE_F2F_TRANSLATION_LEFT_AND_RIGHT_EAR: {
                        // 面对面翻译(左耳右耳)模式
                        // 1. 根据音频数据类型(audioData.getType())解码数据
                        // 2. 把解码后的上行音频数据，送入云服务器进行翻译
                        // 2.1 把上行音频翻译结果，合成语音，把合成的语音，编码成OPUS数据，下发到设备
                        // 3. 把解码后的下行音频数据，送入云服务器进行翻译
                        // 3.1 把下行音频翻译结果，合成语音，把合成的语音，编码成OPUS数据，下发到设备
                        break;
                    }
                }
            }

            @Override
            public void onError(BluetoothDevice device, int code, String message) {
                // 回调错误事件
            }
        };

        // 添加翻译事件回调
        translationImpl.addTranslationCallback(translationCallback);

        // 进入翻译模式，比如：录音翻译模式
        TranslationMode translationMode = new TranslationMode(
                TranslationMode.MODE_RECORDING_TRANSLATION, //翻译模式
                Constants.AUDIO_TYPE_OPUS, //音频编码
                1,  //声道数
                16000); //采样率
        // 设置录音策略(仅非自定义翻译流程才有效)
        // TranslationMode.STRATEGY_CUSTOM_RECORDING --- 自定义录音流程 (比如APP自行录音)
        // TranslationMode.STRATEGY_DEVICE_ALWAYS_RECORDING --- 设备一直录音(APP端发起)
        // TranslationMode.STRATEGY_DEVICE_AUTO_RECORDING --- 设备自动录音(设备端发起，比如按键说话)
        translationMode.setRecordingStrategy(TranslationMode.STRATEGY_CUSTOM_RECORDING);
        translationImpl.enterMode(translationMode, translationCallback);

        //合适的时候调用
        //手机录音的PCM数据 ---> 编码成OPUS数据 ---> 构成AudioData ---> 下发给设备
        AudioData audioData = new AudioData(AudioData.SOURCE_PHONE_MIC,//音频来源: 手机麦克风
                Constants.AUDIO_TYPE_OPUS, // 音频编码: OPUS
                new byte[0]); // 音频数据
        translationImpl.writeAudioData(audioData, new OnRcspActionCallback<Boolean>() {
            @Override
            public void onSuccess(BluetoothDevice device, Boolean message) {
                // 回调操作成功
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                // 回调操作失败
                // error --- 错误信息
            }
        });

        // 判断是否处于翻译状态
        // translationImpl.isWorking();

        // 退出翻译模式
        translationImpl.exitMode(new OnRcspActionCallback<Integer>() {
            @Override
            public void onSuccess(BluetoothDevice device, Integer message) {
                // 回调操作成功
                // 操作成功后，会在 TranslationCallback#onModeChange 回调空闲模式
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                // 回调操作失败
                // error --- 错误信息
            }
        });

        // 不再使用翻译功能，需要释放翻译功能对象
        // translationImpl.removeTranslationCallback(translationCallback);
        // destroyTranslationImpl();
    }


    private void destroyTranslationImpl() {
        if (null != translationImpl) {
            translationImpl.destroy();
            translationImpl = null;
        }
    }

    /**
     * 自定义AI云翻译功能实现
     */
    public static class CustomAITranslation implements IAITranslationApi {

        private AITranslationCallback translationCallback;

        /**
         * OPUS解码器
         */
        private OpusManager opusDecoder;

        /**
         * OPUS编码器
         */
        private OpusManager opusEncoder;

        /**
         * 是否正在翻译
         */
        private boolean isWorking = false;

        /**
         * 当前翻译模式信息
         */
        private TranslationMode currentMode;

        @Override
        public boolean isWorking() {
            return isWorking;
        }

        @Override
        public void startTranslating(@NonNull TranslationMode mode, @NonNull AITranslationCallback callback) {
            //根据翻译模式信息，进行AI云翻译任务
            currentMode = mode;
            translationCallback = callback;
            isWorking = true;
            // 初始化OPUS编码器
            initOpusEncoder();
            // 开启OPUS解码流程
            startOpusDecode();
        }

        @Override
        public void stopTranslating() {
            //停止翻译
            // 释放OPUS编码器
            destroyOpusEncoder();
            //停止OPUS解码流程
            stopOpusDecode();
            currentMode = null;
            translationCallback = null;
            isWorking = false;
        }

        @Override
        public void writeAudio(@NonNull AudioData audioData) {
            //需要根据音频来源进行翻译任务
            //比如：通话翻译，有上行数据 和下行数据
            final TranslationMode mode = currentMode;
            if (mode == null) return;
            if (mode.getMode() == TranslationMode.MODE_CALL_TRANSLATION) {
                if (audioData.getSource() == AudioData.SOURCE_E_SCO_UP_LINK) { //上行数据
                    //解码上行数据
                    writeOpusData(audioData);
                } else if (audioData.getSource() == AudioData.SOURCE_E_SCO_DOWN_LINK) { //下行数据
                    // 解码下行数据
                    // 同理，创建下行数据解码器
                }
            } else {
                //解码数据
                writeOpusData(audioData);
            }
        }

        private void startOpusDecode() {
            if (null == opusDecoder) {
                try {
                    opusDecoder = new OpusManager();
                } catch (OpusException e) {
                    e.printStackTrace();
                    return;
                }
            }
            final OpusManager decoder = opusDecoder;
            if (decoder.isDecodeStream()) {
                decoder.stopDecodeStream();
            }
            decoder.startDecodeStream(new OnDecodeStreamCallback() {
                @Override
                public void onDecodeStream(byte[] bytes) {
                    //解码成功(流式)
                    //把流式的PCN数据上传的AI云端，进行语义分析和翻译
                    postPcmDataToService(AudioData.SOURCE_DEVICE_MIC, bytes);
                }

                @Override
                public void onStart() {
                    //解码开始
                }

                @Override
                public void onComplete(String path) {
                    //解码结束
                    //退出翻译流程
                    if (null != translationCallback) {
                        translationCallback.onStop(0, "Success");
                    }
                }

                @Override
                public void onError(int code, String message) {
                    //解码失败
                    //退出翻译流程
                    if (null != translationCallback) {
                        translationCallback.onStop(code, message);
                    }
                }
            });
        }

        private void writeOpusData(@NonNull AudioData data) {
            if (data.getType() != Constants.AUDIO_TYPE_OPUS) return;
            if (opusDecoder != null && opusDecoder.isDecodeStream()) {
                opusDecoder.writeAudioStream(data.getAudioData());
            }
        }

        private void postPcmDataToService(int source, byte[] audioData) {
            // 把PCM数据上传的AI云端，进行语义分析和翻译(NLP, Translation)
            // 把翻译结果合成语音(TTS)
            // 把合成语音进行OPUS编码(Decode)
            // 构建翻译结果，并回调到SDK，SDK会自动下发给设备
            long sessionId = System.currentTimeMillis(); //会话ID，保证翻译内容唯一码
            String nlp = "语音识别结果"; // 用于UI显示，可选
            String srcLang = "源语言";  // 用于UI显示，可选
            String translation = "翻译结果"; // 用于UI显示或者设备显示，可选
            String destLang = "目标语言"; // 用于UI显示，可选
            byte[] ttsData = new byte[0]; // 语音合成音频数据
            // 建议是把TTS数据先接收完整再下发，因为网络传输远比蓝牙传输快，所以先接收完也不会延时多少
            // 如果是边接收TTS数据边编码下发，反而会因为下发数据过小而导致蓝牙传输变慢
            // 把翻译结果推送给SDK
            pushTranslationResult(sessionId, nlp, srcLang, translation, destLang, source, ttsData);
        }

        private void stopOpusDecode() {
            final OpusManager decoder = opusDecoder;
            if (null == decoder) return;
            decoder.release();
            opusDecoder = null;
        }

        private void initOpusEncoder() {
            if (null == opusEncoder) {
                try {
                    opusEncoder = new OpusManager();
                } catch (OpusException e) {
                    e.printStackTrace();
                }
            }
        }

        private void destroyOpusEncoder() {
            if (null != opusEncoder) {
                opusEncoder.release();
            }
            opusEncoder = null;
        }

        private void pushTranslationResult(long id, String nlp, String srcLang, String translation, String destLang,
                                           int source, byte[] ttsData) {
            final OpusManager encoder = opusEncoder;
            if (null == encoder) return;
            //保存TTS数据为TTS文件，略
            String ttsFilePath = "你的TTS文件保存路径(xxx.pcm)";
            //ttsData --> ttsFile
            encoder.encodeFile(
                    ttsFilePath, //只接受PCM文件
                    "编码输出文件路径(xxx.opus)",
                    new OnEncodeStreamCallback() {
                        @Override
                        public void onEncodeStream(byte[] bytes) {
                            //回调编码数据(流式)
                        }

                        @Override
                        public void onStart() {
                            //回调编码开始
                        }

                        @Override
                        public void onComplete(String path) {
                            //回调编码成功
                            if (null == path) return;
                            byte[] opusData = readFileData(path);
                            if (opusData.length == 0) return;
                            // 构造下发音频数据
                            AudioData audioData = new AudioData(
                                    source,
                                    Constants.AUDIO_TYPE_OPUS,
                                    opusData
                            );
                            // 构建翻译结果
                            TranslationResult result = new TranslationResult()
                                    .setId(id)
                                    .setNlpText(nlp)
                                    .setSrcLanguage(srcLang)
                                    .setDestLanguage(destLang)
                                    .setTranslationText(translation)
                                    .setTranslationTTSData(audioData);
                            // 删除OPUS临时文件
                            File file = new File(ttsFilePath);
                            if (file.exists()) {
                                file.delete();
                            }
                            //通知SDK下发数据
                            if (null != translationCallback) {
                                translationCallback.onTranslateResult(result);
                            }
                        }

                        @Override
                        public void onError(int code, String message) {
                            //回调编码失败
                            // 删除OPUS临时文件
                            File file = new File(ttsFilePath);
                            if (file.exists()) {
                                file.delete();
                            }
                            if (null != translationCallback) {
                                translationCallback.onTranslateError(id, code, message);
                            }
                        }
                    });
        }

        private byte[] readFileData(String filePath) {
            byte[] output = new byte[0];
            try {
                InputStream input = new FileInputStream(filePath);
                output = new byte[input.available()];
                int size = input.read(output);
                input.close();
                return Arrays.copyOf(output, size);
            } catch (FileNotFoundException e) {
                e.printStackTrace();
            } catch (IOException e) {
                e.printStackTrace();
            }
            return output;
        }
    }


}