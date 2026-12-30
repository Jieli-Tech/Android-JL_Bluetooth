package com.jieli.btsmart.demo.ai;

import android.bluetooth.BluetoothDevice;

import androidx.annotation.NonNull;

import com.jieli.bluetooth.bean.ai.AIChatConfig;
import com.jieli.bluetooth.bean.ai.AIChatState;
import com.jieli.bluetooth.bean.ai.AITextMessage;
import com.jieli.bluetooth.bean.ai.AITtsData;
import com.jieli.bluetooth.bean.ai.ActionState;
import com.jieli.bluetooth.bean.ai.AnswerResult;
import com.jieli.bluetooth.bean.ai.AsrResult;
import com.jieli.bluetooth.bean.av.ResourceMessage;
import com.jieli.bluetooth.bean.base.BaseError;
import com.jieli.bluetooth.bean.data.big_data.AICloudData;
import com.jieli.bluetooth.bean.record.RecordParam;
import com.jieli.bluetooth.bean.translation.AudioData;
import com.jieli.bluetooth.constant.Constants;
import com.jieli.bluetooth.impl.rcsp.RCSPController;
import com.jieli.bluetooth.impl.rcsp.RcspOpImpl;
import com.jieli.bluetooth.impl.rcsp.ai.chat.AIChatImpl;
import com.jieli.bluetooth.bean.command.ai.AIOperationCmd;
import com.jieli.bluetooth.interfaces.rcsp.ai.chat.AIChatCallback;
import com.jieli.bluetooth.interfaces.rcsp.ai.chat.IAIChatApi;
import com.jieli.bluetooth.interfaces.rcsp.ai.chat.OnAIChatCallback;
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback;

/**
 * AIChatFeatureDemo
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/10/28
 * note: AI对话示例
 */
public class AIChatFeatureDemo {

    private AIChatImpl aiChatOp;
    private BluetoothDevice device;

    private final CustomAIChatApi aiChatApi = new CustomAIChatApi();


    public void init() {
        final RcspOpImpl rcspOp = RCSPController.getInstance().getRcspOp();
        device = rcspOp.getConnectedDevice();
        if (null == device) {
            System.out.println("[init] >>> Device is not connected.");
            return;
        }
        //单例方式(推荐)
        aiChatOp = AIChatImpl.getInstance(rcspOp, aiChatApi, device);
        //普通方式
        //aiChatOp = new AIChatImpl(rcspOp, aiChatApi, device);
        if (!aiChatOp.isSupportAiChat()) {
            System.out.println("[init] >>> AI chat is not supported.");
            aiChatOp.destroy();
            aiChatOp = null;
            return;
        }
        aiChatOp.addAIChatCallback(aiChatCallback);
    }

    /**
     * 进入AI对话模式
     */
    public void enterAIChat() {
        if (null == aiChatOp || !aiChatOp.isSupportAiChat()) return;
        if (aiChatOp.isWorking()) {
            System.out.println("[enterAIChat] >>> AI chat is working.");
            return;
        }
        AIChatConfig config = new AIChatConfig(0x01, 30);
        aiChatOp.enterAIChatMode(config, new OnRcspActionCallback<Boolean>() {
            @Override
            public void onSuccess(BluetoothDevice device, Boolean message) {
                //进入成功，会话开始事件通过 OnAIChatCallback#onChatSessionStart 回调
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                //进入失败
            }
        });
    }

    /**
     * 退出AI对话模式
     */
    public void exitAIChat() {
        if (null == aiChatOp || !aiChatOp.isWorking()) return;
        aiChatOp.exitAIChatMode(AIOperationCmd.REASON_NORMAL, new OnRcspActionCallback<Boolean>() {
            @Override
            public void onSuccess(BluetoothDevice device, Boolean message) {
                //退出命令下发成功，会话结束事件通过 OnAIChatCallback#onChatSessionEnd 回调
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                //退出失败
            }
        });
    }

    /**
     * 同步AI对话状态
     */
    public void syncAiChatState() {
        if (null == aiChatOp) return;
        aiChatOp.getAiChatState(new OnRcspActionCallback<AIChatState>() {
            @Override
            public void onSuccess(BluetoothDevice device, AIChatState state) {
                //state.getSessionID() --- 会话ID
                //state.getState()     --- 对话状态
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                //查询失败
            }
        });
    }

    /**
     * 开始实时录音(纯传输模式需要手动控制)
     */
    public void startRecord() {
        if (null == aiChatOp) return;
        RecordParam param = new RecordParam(RecordParam.VOICE_TYPE_OPUS,
                RecordParam.SAMPLE_RATE_16K, RecordParam.VAD_WAY_DEVICE);
        aiChatOp.startRecord(param, new OnRcspActionCallback<Boolean>() {
            @Override
            public void onSuccess(BluetoothDevice device, Boolean message) {
                //开始录音成功
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                //开始录音失败
            }
        });
    }

    /**
     * 停止实时录音
     */
    public void stopRecord() {
        if (null == aiChatOp) return;
        aiChatOp.stopRecord(AIOperationCmd.REASON_NORMAL, null);
    }

    /**
     * 下发文本信息
     */
    public void sendTextMessage(String asrText, String answerText) {
        if (null == aiChatOp || !aiChatOp.isWorking()) return;
        AIChatConfig config = aiChatOp.getSessionConfig();
        if (null == config) return;
        AITextMessage textMessage = new AITextMessage();
        textMessage.setSessionID(config.getSessionID());
        textMessage.setPlatform(AICloudData.PLATFORM_DOUBAO)
                .setAsrText(asrText)
                .setResponseText(answerText)
                .setErrorText("");
        aiChatOp.writeTextMessage(textMessage, new OnRcspActionCallback<Boolean>() {
            @Override
            public void onSuccess(BluetoothDevice device, Boolean message) {
                //下发成功
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                //下发失败
            }
        });
    }

    /**
     * 下发TTS语音
     */
    public void sendTtsData(byte[] ttsData) {
        if (null == aiChatOp || !aiChatOp.isWorking()) return;
        AIChatConfig config = aiChatOp.getSessionConfig();
        if (null == config) return;
        AITtsData data = new AITtsData();
        data.setSessionID(config.getSessionID())
                .setAudioType(Constants.AUDIO_TYPE_OPUS)
                .setTtsData(ttsData);
        aiChatOp.writeTtsData(data, new OnRcspActionCallback<Boolean>() {
            @Override
            public void onSuccess(BluetoothDevice device, Boolean message) {
                //下发成功
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                //下发失败
            }
        });
    }

    /**
     * 主动拍照
     */
    public void takePhoto() {
        if (null == aiChatOp || !aiChatOp.isWorking()) return;
        aiChatOp.takePhoto(new OnRcspActionCallback<Boolean>() {
            @Override
            public void onSuccess(BluetoothDevice device, Boolean message) {
                //拍照命令下发成功，资源信息通过 OnAIChatCallback#onResourceChange 回调
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                //拍照失败
            }
        });
    }

    /**
     * 读取资源(纯传输模式)
     */
    public void readResource(ResourceMessage resource) {
        if (null == aiChatOp || null == resource) return;
        aiChatOp.readResource(resource, new OnRcspActionCallback<byte[]>() {
            @Override
            public void onSuccess(BluetoothDevice device, byte[] data) {
                //data --- 资源数据
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                //读取失败
            }
        });
    }

    /**
     * 同步行为状态
     */
    public void syncActionState(int action, int state) {
        if (null == aiChatOp || !aiChatOp.isWorking()) return;
        aiChatOp.syncActionState(new ActionState(action, state), null);
    }

    /**
     * 释放资源
     */
    public void release() {
        if (null == aiChatOp) return;
        aiChatOp.removeAIChatCallback(aiChatCallback);
        aiChatOp.destroy();
        aiChatOp = null;
    }


    private final OnAIChatCallback aiChatCallback = new OnAIChatCallback() {
        @Override
        public void onChatSessionStart(@NonNull BluetoothDevice device, @NonNull AIChatConfig config) {
            //会话开始
        }

        @Override
        public void onChatStateChange(@NonNull BluetoothDevice device, @NonNull AIChatState state) {
            //对话状态变化
        }

        @Override
        public void onReceiveAudioData(@NonNull BluetoothDevice device, @NonNull AudioData audioData) {
            //设备麦克风音频数据，纯传输模式下由应用层处理
        }

        @Override
        public void onResourceChange(@NonNull BluetoothDevice device, @NonNull ResourceMessage resource) {
            //资源信息变化(拍照、录像等)
        }

        @Override
        public void onRecordStop(@NonNull BluetoothDevice device, int reason) {
            //设备端录音停止
        }

        @Override
        public void onChatSessionEnd(@NonNull BluetoothDevice device, int reason) {
            //会话结束
        }

        @Override
        public void onError(BluetoothDevice device, BaseError error) {
            //对话错误
        }
    };


    /**
     * 自定义云端AI服务实现
     */
    private static class CustomAIChatApi implements IAIChatApi {

        private AIChatCallback callback;

        @Override
        public boolean isWorking() {
            return callback != null;
        }

        @Override
        public int getPlatform() {
            //返回当前接入的云端AI平台
            return AICloudData.PLATFORM_DOUBAO;
        }

        @Override
        public void startChat(@NonNull AIChatConfig config, @NonNull AIChatCallback callback) {
            this.callback = callback;
            //TODO: 启动云端AI对话会话
        }

        @Override
        public void writeAudio(@NonNull AudioData audioData) {
            //TODO: 将设备麦克风音频上行到云端
            //audioData.getType()      --- 音频编码格式
            //audioData.getAudioData() --- 音频数据
        }

        @Override
        public void finishAudio() {
            //TODO: 通知云端当前一句话结束
        }

        @Override
        public void executeImageUnderstanding(@NonNull ResourceMessage resourceMsg, @NonNull byte[] resourceData) {
            //TODO: 执行图片理解
        }

        @Override
        public void stopChat(int reason, String message) {
            callback = null;
            //TODO: 结束云端AI对话会话
        }

        /**
         * 云端识别结果示例
         */
        public void mockAsrResult(String text) {
            if (null == callback) return;
            AsrResult result = new AsrResult()
                    .setSessionID(0x01)
                    .setTurnID(0)
                    .setLanguage("zh-CN")
                    .setAsrText(text);
            callback.onAsrResult(result);
        }

        /**
         * 云端应答结果示例
         */
        public void mockAnswerResult(String content) {
            if (null == callback) return;
            AnswerResult result = new AnswerResult()
                    .setSessionID(0x01)
                    .setTurnID(0)
                    .setLanguage("zh-CN")
                    .setContent(content)
                    .setCode(0)
                    .setMessage("");
            callback.onAnswerResult(result);
        }
    }
}
