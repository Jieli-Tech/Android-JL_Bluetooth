package com.jieli.btsmart.ui.light;

import android.bluetooth.BluetoothDevice;

import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.jieli.bluetooth.bean.device.DeviceInfo;
import com.jieli.bluetooth.bean.device.light.LightControlInfo;
import com.jieli.bluetooth.constant.StateCode;
import com.jieli.bluetooth.impl.rcsp.RCSPController;
import com.jieli.bluetooth.interfaces.rcsp.callback.BTRcspEventCallback;
import com.jieli.bluetooth.utils.BluetoothUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * LightContainerViewModel
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/12/09
 * note: 灯光功能容器逻辑实现
 */
public class LightContainerViewModel extends ViewModel {

    /**
     * 设置成功
     */
    public static final int RESULT_SUCCESS = 0;
    /**
     * 设备未连接
     */
    public static final int RESULT_DISCONNECTED = 1;
    /**
     * 灯光信息未就绪
     */
    public static final int RESULT_NO_DATA = 2;

    /**
     * 支持的灯光模式回调
     */
    public final MutableLiveData<List<Integer>> supportedModesMLD = new MutableLiveData<>();
    /**
     * 灯光控制信息回调
     */
    public final MutableLiveData<LightControlInfo> lightControlInfoMLD = new MutableLiveData<>();
    /**
     * 设备断开/切换回调
     */
    public final MutableLiveData<Boolean> deviceDisconnectMLD = new MutableLiveData<>();

    private final RCSPController mRCSPController = RCSPController.getInstance();
    private final BluetoothDevice mDevice;

    private final BTRcspEventCallback mBTRcspEventCallback = new BTRcspEventCallback() {
        @Override
        public void onLightControlInfo(BluetoothDevice device, LightControlInfo lightControlInfo) {
            super.onLightControlInfo(device, lightControlInfo);
            if (null == lightControlInfo || !BluetoothUtil.deviceEquals(device, mDevice)) return;
            lightControlInfoMLD.postValue(lightControlInfo);
        }

        @Override
        public void onConnection(BluetoothDevice device, int status) {
            super.onConnection(device, status);
            if (!BluetoothUtil.deviceEquals(device, mDevice)) return;
            if (status == StateCode.CONNECTION_DISCONNECT || status == StateCode.CONNECTION_FAILED) {
                deviceDisconnectMLD.postValue(true);
            }
        }

        @Override
        public void onSwitchConnectedDevice(BluetoothDevice device) {
            super.onSwitchConnectedDevice(device);
            if (!BluetoothUtil.deviceEquals(device, mDevice)) {
                deviceDisconnectMLD.postValue(true);
            }
        }
    };

    public LightContainerViewModel() {
        mDevice = mRCSPController.getUsingDevice();
        mRCSPController.addBTRcspEventCallback(mBTRcspEventCallback);
        supportedModesMLD.setValue(getSupportedLightModes());
        requestLightControlInfo();
    }

    /**
     * 设置灯光开关
     *
     * @param isChecked boolean 开关状态
     * @return int 设置结果
     */
    public int setLightSwitch(boolean isChecked) {
        if (!mRCSPController.isDeviceConnected()) return RESULT_DISCONNECTED;
        DeviceInfo deviceInfo = mRCSPController.getDeviceInfo();
        if (null == deviceInfo) return RESULT_NO_DATA;
        LightControlInfo lightControlInfo = deviceInfo.getLightControlInfo();
        if (null == lightControlInfo) return RESULT_NO_DATA;
        lightControlInfo.setSwitchState(isChecked ? LightControlInfo.STATE_ON : LightControlInfo.STATE_OFF);
        mRCSPController.setLightControlInfo(mDevice, lightControlInfo, null);
        return RESULT_SUCCESS;
    }

    @Override
    protected void onCleared() {
        mRCSPController.removeBTRcspEventCallback(mBTRcspEventCallback);
        super.onCleared();
    }

    private void requestLightControlInfo() {
        if (null == mDevice) return;
        mRCSPController.getLightControlInfo(mDevice, null);
    }

    private List<Integer> getSupportedLightModes() {
        List<Integer> modes = new ArrayList<>();
        if (mRCSPController.isSupportColorfulMode(mDevice)) {
            modes.add(LightControlInfo.LIGHT_MODE_COLOURFUL);
        }
        if (mRCSPController.isSupportTwinkleMode(mDevice)) {
            modes.add(LightControlInfo.LIGHT_MODE_TWINKLE);
        }
        if (mRCSPController.isSupportSceneMode(mDevice)) {
            modes.add(LightControlInfo.LIGHT_MODE_SCENE);
        }
        if (modes.isEmpty()) {
            // 配置缺失或旧固件未上报时，保持原有三种模式，避免页面空白
            modes.add(LightControlInfo.LIGHT_MODE_COLOURFUL);
            modes.add(LightControlInfo.LIGHT_MODE_TWINKLE);
            modes.add(LightControlInfo.LIGHT_MODE_SCENE);
        }
        return modes;
    }
}
