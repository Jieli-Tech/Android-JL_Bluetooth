package com.jieli.btsmart.demo.translation;

import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import com.jieli.bluetooth.bean.base.BaseError;
import com.jieli.bluetooth.bean.device.DeviceInfo;
import com.jieli.bluetooth.bean.device.voice.VolumeInfo;
import com.jieli.bluetooth.bean.translation.AudioData;
import com.jieli.bluetooth.bean.translation.RoleInfo;
import com.jieli.bluetooth.bean.translation.TranslationMode;
import com.jieli.bluetooth.bean.translation.TwsStatus;
import com.jieli.bluetooth.constant.Constants;
import com.jieli.bluetooth.constant.ErrorCode;
import com.jieli.bluetooth.constant.StateCode;
import com.jieli.bluetooth.impl.rcsp.RCSPController;
import com.jieli.bluetooth.impl.rcsp.RcspOpImpl;
import com.jieli.bluetooth.impl.rcsp.translation.TranslationImpl;
import com.jieli.bluetooth.interfaces.rcsp.callback.BTRcspEventCallback;
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback;
import com.jieli.bluetooth.interfaces.rcsp.translation.TranslationCallback;
import com.jieli.bluetooth.utils.BluetoothUtil;
import com.jieli.btsmart.MainApplication;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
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

    /**
     * 手机媒体音量在Settings中的key
     */
    private static final String KEY_VOLUME_MUSIC = "volume_music";

    /**
     * 系统媒体音量变化广播
     *
     * AudioManager.VOLUME_CHANGED_ACTION 是隐藏常量，这里使用其实际值。
     */
    private static final String ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION";

    /**
     * 系统音量变化广播中的流类型 extra
     *
     * AudioManager.EXTRA_VOLUME_STREAM_TYPE 是隐藏常量，这里使用其实际值。
     */
    private static final String EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE";

    /**
     * 设备音量回报的抑制时间
     *
     * App 下发音量后设备会回报一次；手机音量连续调节时回报会滞后，
     * 需要在该窗口内忽略，避免左右耳用旧音量互相覆盖。
     */
    private static final long VOLUME_ECHO_SUPPRESS_MS = 1000L;

    private TranslationImpl translationImpl;

    /**
     * TWS状态(包含左右耳位置和BLE地址)
     */
    private TwsStatus mTwsStatus;
    /**
     * 左右耳设备
     */
    private BluetoothDevice mLeftDevice;
    private BluetoothDevice mRightDevice;
    /**
     * 手机音量变化监听器
     */
    private ContentObserver mPhoneVolumeObserver;

    /**
     * 手机媒体音量变化广播接收器
     */
    private BroadcastReceiver mPhoneVolumeReceiver;
    private boolean isPhoneVolumeReceiverRegistered;

    /**
     * 最近一次同步的手机音量百分比
     */
    private float mLastSyncedPercent = -1f;

    /**
     * 最近一次手机音量同步时间
     */
    private long mLastPhoneVolumeSyncTime;

    /**
     * 最近一次由 App 下发到设备的音量（设备地址 -> 音量/时间）
     */
    private final Map<String, CommandedVolume> mLastCommandedVolumes = new ConcurrentHashMap<>();

    private boolean isRcspEventCallbackAdded;

    /**
     * 设备音量变化回调
     */
    private final BTRcspEventCallback mRcspEventCallback = new BTRcspEventCallback() {
        @Override
        public void onVolumeChange(BluetoothDevice device, VolumeInfo volume) {
            handleEarVolumeChanged(device, volume);
        }
    };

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
        releaseEarVolume();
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
        translationImpl.isSupportFaceToFaceTranslationLeftAndRightEar(); //是否支持【面对面翻译左右耳模式】功能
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

    private void enterFaceToFaceTranslationLeftAndRightEarMode() {
        if (null == translationImpl || !translationImpl.isSupportTranslation()) { //未初始化 或 设备不支持翻译功能
            System.out.println("TranslationImpl is not initialized or the device does not support translation functionality.");
            return;
        }
        if (!translationImpl.isSupportFaceToFaceTranslationLeftAndRightEar()) { //设备不支持面对面翻译(左耳+右耳)模式
            System.out.println("The device does not support face-to-face translation with left and right ear.");
            return;
        }
        //进入面对面翻译(左耳+右耳)模式
        TranslationMode translationMode = new TranslationMode(
                TranslationMode.MODE_F2F_TRANSLATION_LEFT_AND_RIGHT_EAR, //翻译模式
                Constants.AUDIO_TYPE_OPUS, //音频编码
                1,  //声道数
                16000); //采样率
        translationImpl.enterMode(translationMode, new TranslationCallback() {
            @Override
            public void onModeChange(@NonNull BluetoothDevice device, @NonNull TranslationMode mode) {
                if (mode.getMode() == TranslationMode.MODE_F2F_TRANSLATION_LEFT_AND_RIGHT_EAR) {
                    //进入左右耳模式后，同步TWS状态，并监听手机音量来调节左右耳音量
                    initEarVolume();
                } else {
                    //退出左右耳模式，停止监听手机音量并释放音量状态
                    releaseEarVolume();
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

    /**
     * 初始化左右耳设备信息，并监听手机音量变化
     * <p>面对面翻译(左耳+右耳)模式是TWS分离模式，左右耳音量不会自动同步，需要分别下发。</p>
     */
    private void initEarVolume() {
        if (null == translationImpl) return;
        //同步TWS状态: TwsStatus中包含左右耳的位置(RoleInfo#getLocation)和BLE地址(RoleInfo#getBleAddress)
        translationImpl.syncTwsStatus(new OnRcspActionCallback<TwsStatus>() {
            @Override
            public void onSuccess(BluetoothDevice device, TwsStatus message) {
                if (null == message) return;
                mTwsStatus = message;
                //根据耳朵位置找到对应的设备
                mLeftDevice = findDeviceByLocation(mTwsStatus, RoleInfo.LOCATION_LEFT);
                mRightDevice = findDeviceByLocation(mTwsStatus, RoleInfo.LOCATION_RIGHT);
                if (null == mLeftDevice || null == mRightDevice) {
                    System.out.println("Failed to find the left or right device. twsStatus : " + mTwsStatus);
                    return;
                }
                final RCSPController controller = RCSPController.getInstance();
                if (!isRcspEventCallbackAdded) {
                    controller.addBTRcspEventCallback(mRcspEventCallback);
                    isRcspEventCallbackAdded = true;
                }
                //监听手机音量变化，并把手机音量同步到左右耳
                startListenPhoneVolume();
                syncPhoneVolumeToEars();
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                System.out.println("Failed to sync TWS status. error : " + error);
            }
        });
    }

    /**
     * 释放左右耳音量同步
     */
    private void releaseEarVolume() {
        stopListenPhoneVolume();
        if (isRcspEventCallbackAdded) {
            RCSPController.getInstance().removeBTRcspEventCallback(mRcspEventCallback);
            isRcspEventCallbackAdded = false;
        }
        mTwsStatus = null;
        mLeftDevice = null;
        mRightDevice = null;
        mLastSyncedPercent = -1f;
        mLastPhoneVolumeSyncTime = 0L;
        mLastCommandedVolumes.clear();
    }

    /**
     * 根据耳朵位置查找对应的设备
     * <p>TwsStatus只提供左右耳的BLE地址，需要和已连接设备的BLE地址(DeviceInfo#getBleAddr)做匹配。
     * 这里使用getConnectedDeviceList()返回的真实连接对象，避免设备走SPP(EDR地址与BLE地址不同)时匹配失败。</p>
     *
     * @param twsStatus TWS状态
     * @param location  RoleInfo.LOCATION_LEFT 或 RoleInfo.LOCATION_RIGHT
     * @return 设备对象
     */
    private BluetoothDevice findDeviceByLocation(@NonNull TwsStatus twsStatus, int location) {
        final RCSPController controller = RCSPController.getInstance();
        final List<BluetoothDevice> deviceList = controller.getConnectedDeviceList();
        if (null == deviceList || deviceList.isEmpty()) return null;
        final List<RoleInfo> roleInfos = twsStatus.getRoleInfos();
        if (null == roleInfos || roleInfos.isEmpty()) return null;
        for (RoleInfo roleInfo : roleInfos) {
            if (roleInfo.getLocation() != location || !roleInfo.isSupportBle()) continue;
            final String bleAddress = roleInfo.getBleAddress();
            if (TextUtils.isEmpty(bleAddress)) continue;
            for (BluetoothDevice device : deviceList) {
                final DeviceInfo deviceInfo = controller.getDeviceInfo(device);
                if (null != deviceInfo && !TextUtils.isEmpty(deviceInfo.getBleAddr())
                        && bleAddress.equalsIgnoreCase(deviceInfo.getBleAddr())) {
                    return device;
                }
            }
        }
        return null;
    }

    /**
     * 监听手机媒体音量变化
     * <p>说明: 翻译音频由设备播放，手机音量与设备音量不是同一条链路，
     * 这里把手机音量作为输入值按比例同步到左右耳；实际音量以设备上报的OnRcspEventListener#onVolumeChange为准。</p>
     */
    private void startListenPhoneVolume() {
        final Context context = MainApplication.getApplication();
        if (null == mPhoneVolumeObserver) {
            mPhoneVolumeObserver = new ContentObserver(new Handler(Looper.getMainLooper())) {
                @Override
                public void onChange(boolean selfChange) {
                    super.onChange(selfChange);
                    syncPhoneVolumeToEars();
                }
            };
            context.getContentResolver().registerContentObserver(
                    Settings.System.getUriFor(KEY_VOLUME_MUSIC), false, mPhoneVolumeObserver);
        }
        if (!isPhoneVolumeReceiverRegistered) {
            mPhoneVolumeReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (null == intent || !ACTION_VOLUME_CHANGED.equals(intent.getAction())) return;
                    int streamType = intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1);
                    if (streamType != AudioManager.STREAM_MUSIC) return;
                    syncPhoneVolumeToEars();
                }
            };
            ContextCompat.registerReceiver(context, mPhoneVolumeReceiver,
                    new IntentFilter(ACTION_VOLUME_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED);
            isPhoneVolumeReceiverRegistered = true;
        }
    }

    private void stopListenPhoneVolume() {
        final Context context = MainApplication.getApplication();
        if (null != mPhoneVolumeObserver) {
            context.getContentResolver().unregisterContentObserver(mPhoneVolumeObserver);
            mPhoneVolumeObserver = null;
        }
        if (isPhoneVolumeReceiverRegistered) {
            try {
                context.unregisterReceiver(mPhoneVolumeReceiver);
            } catch (IllegalArgumentException ignore) {
            }
            isPhoneVolumeReceiverRegistered = false;
        }
        mPhoneVolumeReceiver = null;
    }

    /**
     * 把手机媒体音量同步到左右耳
     */
    private void syncPhoneVolumeToEars() {
        final AudioManager audioManager = (AudioManager) MainApplication.getApplication()
                .getSystemService(Context.AUDIO_SERVICE);
        if (null == audioManager) return;
        final int maxPhoneVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        final int phoneVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
        if (maxPhoneVolume <= 0) return;
        // 使用浮点百分比，避免 8/15 被截断成 53% 后算出 8（正确应为 9）
        final float percent = phoneVolume * 100f / maxPhoneVolume;
        if (percent == mLastSyncedPercent) return;
        mLastSyncedPercent = percent;
        mLastPhoneVolumeSyncTime = System.currentTimeMillis();
        System.out.println("Sync phone volume to ears. phone volume : " + phoneVolume
                + "/" + maxPhoneVolume + ", percent : " + percent);
        adjustEarVolume(RoleInfo.LOCATION_LEFT, percent);
        adjustEarVolume(RoleInfo.LOCATION_RIGHT, percent);
    }

    /**
     * 调节指定耳朵的音量
     *
     * @param location RoleInfo.LOCATION_LEFT 或 RoleInfo.LOCATION_RIGHT
     * @param percent  音量百分比(0 ~ 100)
     */
    private void adjustEarVolume(int location, float percent) {
        final BluetoothDevice device = location == RoleInfo.LOCATION_LEFT ? mLeftDevice : mRightDevice;
        if (null == device) return;
        final RCSPController controller = RCSPController.getInstance();
        final int maxVolume = controller.getMaxVolume(device);
        if (maxVolume <= 0) return;
        final float safePercent = Math.max(0f, Math.min(100f, percent));
        final int volume = Math.round(maxVolume * safePercent / 100f);
        System.out.println("Adjust volume. device : " + device.getAddress()
                + ", location : " + RoleInfo.printLocation(location) + ", volume : " + volume);
        setEarVolume(device, location, volume);
    }

    /**
     * 按绝对音量值下发到指定耳朵
     */
    private void setEarVolume(BluetoothDevice device, int location, int volume) {
        final RCSPController controller = RCSPController.getInstance();
        final int maxVolume = controller.getMaxVolume(device);
        if (maxVolume <= 0) return;
        final int targetVolume = Math.max(0, Math.min(maxVolume, volume));
        mLastCommandedVolumes.put(device.getAddress(),
                new CommandedVolume(targetVolume, System.currentTimeMillis()));
        controller.adjustVolume(device, targetVolume, new OnRcspActionCallback<Boolean>() {
            @Override
            public void onSuccess(BluetoothDevice device, Boolean message) {
                System.out.println("Adjust volume success. device : " + device.getAddress()
                        + ", location : " + RoleInfo.printLocation(location) + ", volume : " + targetVolume);
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                System.out.println("Adjust volume failed. device : " + device.getAddress()
                        + ", location : " + RoleInfo.printLocation(location) + ", error : " + error);
            }
        });
    }

    /**
     * 处理设备上报的音量变化
     * <p>面对面翻译(左右耳)模式下，手机 AVRCP 绝对音量通常只会到其中一只耳朵，
     * 需要把变化镜像到另一只，保证左右耳音量一致。</p>
     */
    private void handleEarVolumeChanged(BluetoothDevice device, VolumeInfo volume) {
        if (null == device || null == volume) return;
        final long now = System.currentTimeMillis();
        // 手机音量同步期间，设备回报都是 App 自己下发的回声，直接忽略
        if (now - mLastPhoneVolumeSyncTime <= VOLUME_ECHO_SUPPRESS_MS) return;
        // 忽略 App 下发后设备回报的音量（允许 1 级偏差，规避取整差异）
        final CommandedVolume commanded = mLastCommandedVolumes.get(device.getAddress());
        if (null != commanded
                && Math.abs(commanded.volume - volume.getVolume()) <= 1
                && now - commanded.time <= VOLUME_ECHO_SUPPRESS_MS) {
            return;
        }
        final int peerLocation;
        if (BluetoothUtil.deviceEquals(device, mLeftDevice)) {
            peerLocation = RoleInfo.LOCATION_RIGHT;
        } else if (BluetoothUtil.deviceEquals(device, mRightDevice)) {
            peerLocation = RoleInfo.LOCATION_LEFT;
        } else {
            return;
        }
        final BluetoothDevice peerDevice =
                peerLocation == RoleInfo.LOCATION_LEFT ? mLeftDevice : mRightDevice;
        if (null == peerDevice) return;
        final RCSPController controller = RCSPController.getInstance();
        final int peerMaxVolume = controller.getMaxVolume(peerDevice);
        if (peerMaxVolume <= 0) return;
        final int targetVolume = Math.max(0, Math.min(peerMaxVolume, volume.getVolume()));
        // 对端已经是目标音量时，不再重复下发
        final DeviceInfo peerInfo = controller.getDeviceInfo(peerDevice);
        if (null != peerInfo && peerInfo.getVolume() == targetVolume) return;
        final CommandedVolume peerCommanded = mLastCommandedVolumes.get(peerDevice.getAddress());
        if (null != peerCommanded && peerCommanded.volume == targetVolume
                && now - peerCommanded.time <= VOLUME_ECHO_SUPPRESS_MS) {
            return;
        }
        System.out.println("Mirror volume. device : " + peerDevice.getAddress()
                + ", location : " + RoleInfo.printLocation(peerLocation) + ", volume : " + targetVolume);
        setEarVolume(peerDevice, peerLocation, targetVolume);
    }

    /**
     * App 最近一次下发的设备音量
     */
    private static class CommandedVolume {
        final int volume;
        final long time;

        CommandedVolume(int volume, long time) {
            this.volume = volume;
            this.time = time;
        }
    }
}
