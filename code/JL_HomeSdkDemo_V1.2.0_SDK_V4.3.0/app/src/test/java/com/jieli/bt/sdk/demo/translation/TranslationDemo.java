package com.jieli.bt.sdk.demo.translation;

import android.bluetooth.BluetoothDevice;
import android.text.TextUtils;

import androidx.annotation.NonNull;

import com.jieli.bluetooth.bean.base.BaseError;
import com.jieli.bluetooth.bean.translation.AudioData;
import com.jieli.bluetooth.bean.translation.TranslationMode;
import com.jieli.bluetooth.constant.Constants;
import com.jieli.bluetooth.constant.ErrorCode;
import com.jieli.bluetooth.constant.StateCode;
import com.jieli.bluetooth.impl.rcsp.RCSPController;
import com.jieli.bluetooth.impl.rcsp.RcspOpImpl;
import com.jieli.bluetooth.impl.rcsp.translation.TranslationImpl;
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback;
import com.jieli.bluetooth.interfaces.rcsp.translation.TranslationCallback;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * TranslationDemo
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译功能示例代码
 * @since 2025/1/5
 */
public class TranslationDemo {

    private TranslationImpl translationImpl;

    private void init() {
        //获取RCSP基础操作对象(前提: RCSP初始化已完成）
        final RcspOpImpl rcspOp = RCSPController.getInstance().getRcspOp();
        translationImpl = TranslationImpl.instance(rcspOp, //RCSP操作对象
                new TranslationInitDemo.CustomAITranslation()); // 创建AI翻译代理实现
        boolean isSupportTranslation = translationImpl.isSupportTranslation();
        if (!isSupportTranslation) { // 设备不支持翻译功能
            destroy();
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
    }

    private void destroy() {
        if (null != translationImpl) {
            translationImpl.destroy();
            translationImpl = null;
        }
    }

    private void isUseA2DPPlay(){
        if (null == translationImpl || !translationImpl.isSupportTranslation()) { //未初始化 或 设备不支持翻译功能
            System.out.println("TranslationImpl is not initialized or the device does not support translation functionality.");
            return;
        }
        translationImpl.isUseA2DPPlay(); //是否优先使用A2DP播放
    }

    private void isSupportCallTranslationWithStereo(){
        if (null == translationImpl || !translationImpl.isSupportTranslation()) { //未初始化 或 设备不支持翻译功能
            System.out.println("TranslationImpl is not initialized or the device does not support translation functionality.");
            return;
        }
        translationImpl.isSupportCallTranslationWithStereo(); //是否支持【通话翻译+立体声】功能
    }

    private void isPlayAudioInAVTranslation(){
        if (null == translationImpl || !translationImpl.isSupportTranslation()) { //未初始化 或 设备不支持翻译功能
            System.out.println("TranslationImpl is not initialized or the device does not support translation functionality.");
            return;
        }
        translationImpl.isPlayAudioInAVTranslation(); //音视频翻译是否下发报文音频
    }

    private void isSupportFaceToFaceTranslationLeftAndRightEar(){
        if (null == translationImpl || !translationImpl.isSupportTranslation()) { //未初始化 或 设备不支持翻译功能
            System.out.println("TranslationImpl is not initialized or the device does not support translation functionality.");
            return;
        }
        translationImpl.isSupportFaceToFaceTranslationLeftAndRightEar(); //是否支持【面对面翻译(左耳右耳)】功能
    }

    private void enterMode() {
        if (null == translationImpl || !translationImpl.isSupportTranslation()) { //未初始化 或 设备不支持翻译功能
            System.out.println("TranslationImpl is not initialized or the device does not support translation functionality.");
            return;
        }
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
        //执行进入模式操作
        translationImpl.enterMode(translationMode, new TranslationCallback() {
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
                if (code == ErrorCode.SUB_ERR_RESPONSE_BAD_RESULT) { //错误结果
                    if(message == null) return;
                    Pattern pattern = Pattern.compile("result : (\\d+),");
                    Matcher matcher = pattern.matcher(message);
                    if(matcher.find()){
                        String value = matcher.group(1);
                        if(TextUtils.isDigitsOnly(value)){
                            try {
                               int result =  Integer.parseInt(value);
                               switch (result){
                                   case StateCode.RESULT_IN_PROGRESS:
                                       break;
                                   case StateCode.RESULT_INVALID_PARAM:
                                       break;
                                   case StateCode.RESULT_DEVICE_IN_CALL:
                                       break;
                                   case StateCode.RESULT_DEVICE_IN_AUDIO_PLAYING:
                                       break;
                                   case StateCode.RESULT_DEVICE_IS_BUSY:
                                       break;
                                   case StateCode.RESULT_FAILED:
                                       break;
                               }
                            }catch (Exception e){
                                e.printStackTrace();
                            }
                        }
                    }
                }
            }
        });
    }

    /**
     * 面对面翻译(左耳+右耳)模式：进入模式并同步左右耳音量
     *
     * 注意：该模式是TWS分离模式，左右耳音量不会自动同步，需要APP分别下发。
     * 完整音量调节实现见 {@link TranslationVolumeDemo}。
     */
    private void enterFaceToFaceLeftAndRightEarMode() {
        if (null == translationImpl || !translationImpl.isSupportTranslation()) { //未初始化 或 设备不支持翻译功能
            System.out.println("TranslationImpl is not initialized or the device does not support translation functionality.");
            return;
        }
        TranslationMode translationMode = new TranslationMode(
                TranslationMode.MODE_F2F_TRANSLATION_LEFT_AND_RIGHT_EAR, //面对面翻译(左右耳)模式
                Constants.AUDIO_TYPE_OPUS, //音频编码
                1,  //声道数
                16000); //采样率
        translationMode.setRecordingStrategy(TranslationMode.STRATEGY_DEVICE_AUTO_RECORDING);

        final TranslationVolumeDemo volumeDemo = new TranslationVolumeDemo(translationImpl);
        translationImpl.enterMode(translationMode, new TranslationCallback() {
            @Override
            public void onModeChange(@NonNull BluetoothDevice device, @NonNull TranslationMode mode) {
                if (mode.getMode() == TranslationMode.MODE_F2F_TRANSLATION_LEFT_AND_RIGHT_EAR) {
                    // 进入模式成功后，初始化左右耳设备并同步手机音量
                    volumeDemo.initEarVolume();
                } else if (mode.getMode() == TranslationMode.MODE_IDLE) {
                    // 退出模式后释放音量同步监听
                    volumeDemo.release();
                }
            }

            @Override
            public void onReceiveAudioData(@NonNull BluetoothDevice device, @NonNull AudioData audioData) {
                //回调接收到的音频数据
            }

            @Override
            public void onError(BluetoothDevice device, int code, String message) {
                //回调错误事件
            }
        });
    }

    private void exitMode() {
        if (null == translationImpl || !translationImpl.isSupportTranslation()) { //未初始化 或 设备不支持翻译功能
            System.out.println("TranslationImpl is not initialized or the device does not support translation functionality.");
            return;
        }
        if (!translationImpl.isWorking()) { //不处于翻译模式
            System.out.println("Not in translation mode.");
            return;
        }
        //执行退出模式操作
        translationImpl.exitMode(new OnRcspActionCallback<Integer>() {
            @Override
            public void onSuccess(BluetoothDevice device, Integer message) {
                // 回调操作成功
                // 操作成功后，会在 TranslationCallback#onModeChange 回调空闲模式
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                // 回调操作失败
            }
        });
    }
}
