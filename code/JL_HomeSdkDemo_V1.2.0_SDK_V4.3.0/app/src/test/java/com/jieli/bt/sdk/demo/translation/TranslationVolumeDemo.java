package com.jieli.bt.sdk.demo.translation;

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

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.jieli.bluetooth.bean.base.BaseError;
import com.jieli.bluetooth.bean.device.DeviceInfo;
import com.jieli.bluetooth.bean.device.voice.VolumeInfo;
import com.jieli.bluetooth.bean.translation.RoleInfo;
import com.jieli.bluetooth.bean.translation.TwsStatus;
import com.jieli.bluetooth.impl.rcsp.RCSPController;
import com.jieli.bluetooth.impl.rcsp.translation.TranslationImpl;
import com.jieli.bluetooth.interfaces.rcsp.callback.BTRcspEventCallback;
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback;
import com.jieli.bluetooth.utils.BluetoothUtil;
import com.jieli.bluetooth.utils.CommonUtil;
import com.jieli.bluetooth.utils.JL_Log;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * TranslationVolumeDemo
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 面对面翻译(左耳+右耳)模式音量同步示例代码
 *
 * 使用场景：
 * 1. 进入 TranslationMode.MODE_F2F_TRANSLATION_LEFT_AND_RIGHT_EAR 模式后调用 {@link #initEarVolume()}；
 * 2. 退出翻译模式或页面销毁时调用 {@link #release()}。
 *
 * 关键点：
 * 1. TWS 分离模式下左右耳音量不会自动同步，需要分别下发；
 * 2. 手机媒体音量只是输入值，实际音量以设备上报为准；
 * 3. 设备上报的音量可能包含 App 自己下发后的回声，需要过滤，避免左右耳来回覆盖。
 */
public class TranslationVolumeDemo {

    private static final String TAG = "TranslationVolumeDemo";

    /**
     * 手机媒体音量在 Settings 中的 key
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

    private final TranslationImpl translationImpl;

    private final RCSPController rcspController = RCSPController.getInstance();

    private final Context context;

    private BluetoothDevice leftDevice;
    private BluetoothDevice rightDevice;

    private ContentObserver phoneVolumeObserver;
    private BroadcastReceiver phoneVolumeReceiver;
    private boolean isPhoneVolumeReceiverRegistered;

    private float lastSyncedPercent = -1f;
    private long lastPhoneVolumeSyncTime;
    private final Map<String, CommandedVolume> lastCommandedVolumes = new ConcurrentHashMap<>();

    /**
     * 设备音量变化回调
     */
    private final BTRcspEventCallback rcspEventCallback = new BTRcspEventCallback() {
        @Override
        public void onVolumeChange(BluetoothDevice device, VolumeInfo volume) {
            handleEarVolumeChanged(device, volume);
        }
    };

    public TranslationVolumeDemo(@NonNull TranslationImpl translationImpl) {
        this.translationImpl = translationImpl;
        this.context = CommonUtil.getMainContext();
    }

    /**
     * 进入面对面翻译(左耳+右耳)模式后调用
     *
     * 初始化左右耳设备，监听手机音量变化，并把当前手机音量同步到左右耳。
     */
    public void initEarVolume() {
        if (null == context) {
            JL_Log.w(TAG, "initEarVolume", "Context is null.");
            return;
        }
        translationImpl.syncTwsStatus(new OnRcspActionCallback<TwsStatus>() {
            @Override
            public void onSuccess(BluetoothDevice device, TwsStatus message) {
                if (null == message) return;
                leftDevice = findDeviceByLocation(message, RoleInfo.LOCATION_LEFT);
                rightDevice = findDeviceByLocation(message, RoleInfo.LOCATION_RIGHT);
                if (null == leftDevice || null == rightDevice) {
                    JL_Log.w(TAG, "initEarVolume", "Failed to find left/right device. " + message);
                    return;
                }
                JL_Log.d(TAG, "initEarVolume", "left : " + leftDevice + ", right : " + rightDevice);
                rcspController.addBTRcspEventCallback(rcspEventCallback);
                startListenPhoneVolume();
                syncPhoneVolumeToEars();
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                JL_Log.w(TAG, "initEarVolume", "syncTwsStatus failed. " + error);
            }
        });
    }

    /**
     * 退出翻译模式或页面销毁时调用
     */
    public void release() {
        stopListenPhoneVolume();
        rcspController.removeBTRcspEventCallback(rcspEventCallback);
        leftDevice = null;
        rightDevice = null;
        lastSyncedPercent = -1f;
        lastPhoneVolumeSyncTime = 0L;
        lastCommandedVolumes.clear();
    }

    /**
     * 根据 TWS 状态中的耳朵位置找到对应的设备
     *
     * TwsStatus 只提供左右耳的 BLE 地址，需要和已连接设备的 BLE 地址做匹配。
     */
    @Nullable
    private BluetoothDevice findDeviceByLocation(TwsStatus twsStatus, int location) {
        final List<RoleInfo> roleInfos = twsStatus.getRoleInfos();
        if (null == roleInfos || roleInfos.isEmpty()) return null;
        final List<BluetoothDevice> deviceList = rcspController.getConnectedDeviceList();
        for (RoleInfo roleInfo : roleInfos) {
            if (roleInfo.getLocation() != location || !roleInfo.isSupportBle()) continue;
            final String bleAddress = roleInfo.getBleAddress();
            if (null == bleAddress || bleAddress.isEmpty()) continue;
            for (BluetoothDevice device : deviceList) {
                final DeviceInfo deviceInfo = rcspController.getDeviceInfo(device);
                if (null != deviceInfo && bleAddress.equalsIgnoreCase(deviceInfo.getBleAddr())) {
                    return device;
                }
            }
        }
        return null;
    }

    /**
     * 监听手机媒体音量变化
     *
     * Android 8.0 起媒体音量按输出设备分开存储，只监听 volume_music 不可靠，
     * 还需要监听系统的 VOLUME_CHANGED_ACTION 广播。
     */
    private void startListenPhoneVolume() {
        if (null == phoneVolumeObserver) {
            phoneVolumeObserver = new ContentObserver(new Handler(Looper.getMainLooper())) {
                @Override
                public void onChange(boolean selfChange) {
                    super.onChange(selfChange);
                    syncPhoneVolumeToEars();
                }
            };
            context.getContentResolver().registerContentObserver(
                    Settings.System.getUriFor(KEY_VOLUME_MUSIC), false, phoneVolumeObserver);
        }
        if (!isPhoneVolumeReceiverRegistered) {
            phoneVolumeReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (null == intent || !ACTION_VOLUME_CHANGED.equals(intent.getAction())) return;
                    int streamType = intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1);
                    if (streamType != AudioManager.STREAM_MUSIC) return;
                    syncPhoneVolumeToEars();
                }
            };
            ContextCompat.registerReceiver(context, phoneVolumeReceiver,
                    new IntentFilter(ACTION_VOLUME_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED);
            isPhoneVolumeReceiverRegistered = true;
        }
    }

    private void stopListenPhoneVolume() {
        if (null != context && null != phoneVolumeObserver) {
            context.getContentResolver().unregisterContentObserver(phoneVolumeObserver);
        }
        phoneVolumeObserver = null;
        if (null != context && isPhoneVolumeReceiverRegistered) {
            try {
                context.unregisterReceiver(phoneVolumeReceiver);
            } catch (IllegalArgumentException ignore) {
            }
        }
        phoneVolumeReceiver = null;
        isPhoneVolumeReceiverRegistered = false;
    }

    /**
     * 把手机媒体音量同步到左右耳
     */
    private void syncPhoneVolumeToEars() {
        if (null == context || null == leftDevice || null == rightDevice) return;
        final AudioManager audioManager =
                (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (null == audioManager) return;
        final int maxPhoneVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        final int phoneVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
        if (maxPhoneVolume <= 0) return;
        // 使用浮点百分比，避免 8/15 被截断成 53% 后算出 8（正确应为 9）
        final float percent = phoneVolume * 100f / maxPhoneVolume;
        if (percent == lastSyncedPercent) return;
        lastSyncedPercent = percent;
        lastPhoneVolumeSyncTime = System.currentTimeMillis();
        JL_Log.d(TAG, "syncPhoneVolumeToEars",
                "phone volume : " + phoneVolume + "/" + maxPhoneVolume + ", percent : " + percent);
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
        final BluetoothDevice targetDevice =
                location == RoleInfo.LOCATION_LEFT ? leftDevice : rightDevice;
        if (null == targetDevice) return;
        final int maxVolume = rcspController.getMaxVolume(targetDevice);
        if (maxVolume <= 0) return;
        final float safePercent = Math.max(0f, Math.min(100f, percent));
        final int volume = Math.round(maxVolume * safePercent / 100f);
        JL_Log.d(TAG, "adjustEarVolume",
                "device : " + targetDevice + ", location : " + location + ", volume : " + volume);
        setEarVolume(targetDevice, location, volume);
    }

    /**
     * 按绝对音量值下发到指定耳朵
     */
    private void setEarVolume(BluetoothDevice targetDevice, int location, int volume) {
        final int maxVolume = rcspController.getMaxVolume(targetDevice);
        if (maxVolume <= 0) return;
        final int targetVolume = Math.max(0, Math.min(maxVolume, volume));
        lastCommandedVolumes.put(targetDevice.getAddress(),
                new CommandedVolume(targetVolume, System.currentTimeMillis()));
        rcspController.adjustVolume(targetDevice, targetVolume, new OnRcspActionCallback<Boolean>() {
            @Override
            public void onSuccess(BluetoothDevice device, Boolean message) {
                JL_Log.d(TAG, "setEarVolume",
                        "device : " + device + ", location : " + location + ", volume : " + targetVolume);
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                JL_Log.w(TAG, "setEarVolume", "device : " + device + ", error : " + error);
            }
        });
    }

    /**
     * 处理设备上报的音量变化
     *
     * 面对面翻译(左右耳)模式下，手机 AVRCP 绝对音量通常只会到其中一只耳朵，
     * 需要把变化镜像到另一只，保证左右耳音量一致。
     */
    private void handleEarVolumeChanged(BluetoothDevice device, VolumeInfo volume) {
        if (null == device || null == volume) return;
        final long now = System.currentTimeMillis();
        // 手机音量同步期间，设备回报都是 App 自己下发的回声，直接忽略
        if (now - lastPhoneVolumeSyncTime <= VOLUME_ECHO_SUPPRESS_MS) return;
        // 忽略 App 下发后设备回报的音量（允许 1 级偏差，规避取整差异）
        final CommandedVolume commanded = lastCommandedVolumes.get(device.getAddress());
        if (null != commanded
                && Math.abs(commanded.volume - volume.getVolume()) <= 1
                && now - commanded.time <= VOLUME_ECHO_SUPPRESS_MS) {
            return;
        }
        final int peerLocation;
        if (BluetoothUtil.deviceEquals(device, leftDevice)) {
            peerLocation = RoleInfo.LOCATION_RIGHT;
        } else if (BluetoothUtil.deviceEquals(device, rightDevice)) {
            peerLocation = RoleInfo.LOCATION_LEFT;
        } else {
            return;
        }
        final BluetoothDevice peerDevice =
                peerLocation == RoleInfo.LOCATION_LEFT ? leftDevice : rightDevice;
        if (null == peerDevice) return;
        final int peerMaxVolume = rcspController.getMaxVolume(peerDevice);
        if (peerMaxVolume <= 0) return;
        final int targetVolume = Math.max(0, Math.min(peerMaxVolume, volume.getVolume()));
        // 对端已经是目标音量，或刚刚下发过相同音量时，不再重复下发
        final DeviceInfo peerInfo = rcspController.getDeviceInfo(peerDevice);
        if (null != peerInfo && peerInfo.getVolume() == targetVolume) return;
        final CommandedVolume peerCommanded = lastCommandedVolumes.get(peerDevice.getAddress());
        if (null != peerCommanded && peerCommanded.volume == targetVolume
                && now - peerCommanded.time <= VOLUME_ECHO_SUPPRESS_MS) {
            return;
        }
        JL_Log.d(TAG, "handleEarVolumeChanged",
                "mirror volume. device : " + peerDevice
                        + ", location : " + peerLocation + ", volume : " + targetVolume);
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
