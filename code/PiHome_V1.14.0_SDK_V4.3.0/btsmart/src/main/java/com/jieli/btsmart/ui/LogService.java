package com.jieli.btsmart.ui;

import android.app.Service;
import android.bluetooth.BluetoothDevice;
import android.content.Intent;
import android.graphics.BitmapFactory;
import android.os.IBinder;
import android.text.TextUtils;

import androidx.annotation.Nullable;

import com.jieli.bluetooth.bean.device.DeviceInfo;
import com.jieli.bluetooth.impl.rcsp.RCSPController;
import com.jieli.bluetooth.utils.CHexConver;
import com.jieli.bluetooth.utils.JL_Log;
import com.jieli.btsmart.MainApplication;
import com.jieli.btsmart.util.ProductUtil;
import com.jieli.jl_http.JL_HttpClient;
import com.jieli.jl_http.bean.ProductMessage;
import com.jieli.jl_http.interfaces.IActionListener;

/**
 * 打点服务
 *
 * @author zqjasonZhong
 * @since 2020/6/15
 */
public class LogService extends Service {
    private static final String TAG = LogService.class.getSimpleName();

    public static final String ACTION_UPLOAD_DEVICE_MSG = "com.jieli.btsmart.action.upload_device_msg";

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_STICKY;
        String action = intent.getAction();
        JL_Log.i(TAG, "action : " + action);
        if (!TextUtils.isEmpty(action)) {
            if (ACTION_UPLOAD_DEVICE_MSG.equals(action)) {
                uploadDeviceMsg();
            }
        }
        return START_STICKY;
    }

    @Override
    public void onTimeout(int startId, int fgsType) {
        stopSelf();
        super.onTimeout(startId, fgsType);
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public boolean onUnbind(Intent intent) {
        return super.onUnbind(intent);
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        stopSelf();
        BitmapFactory.decodeFile("", new BitmapFactory.Options());
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        stopSelf();
        super.onDestroy();
    }

    private void uploadDeviceMsg() {
        if (!RCSPController.isInit() || !JL_HttpClient.isInit()) return;
        final RCSPController rcspController = RCSPController.getInstance();
        if (!rcspController.isDeviceConnected()) return;
        final BluetoothDevice usingDevice = rcspController.getUsingDevice();
        final DeviceInfo deviceInfo = rcspController.getDeviceInfo(usingDevice);
        if (null == deviceInfo) return;
        com.jieli.jl_http.bean.DeviceInfo deviceMsg = new com.jieli.jl_http.bean.DeviceInfo();
        deviceMsg.setVid(deviceInfo.getUid());
        deviceMsg.setPid(deviceInfo.getPid());
        deviceMsg.setVersion(deviceInfo.getVersionName());
        deviceMsg.setPhoneUUID(MainApplication.OAID/*SystemUtil.getIMEI(getApplicationContext())*/);
        String address = deviceInfo.getEdrAddr();
        if (!CHexConver.checkBluetoothAddress(address)) {
            address = usingDevice.getAddress();
        }
        deviceMsg.setMac(address);
        ProductMessage.ChipBean chip = ProductUtil.getChipMessage(getApplicationContext(), deviceInfo.getVid(), deviceInfo.getUid(), deviceInfo.getPid());
        if (chip != null) {
            deviceMsg.setSeries(chip.getSeries());
            deviceMsg.setName(chip.getName());
            deviceMsg.setType(chip.getCipType());
        } else {
            deviceMsg.setSeries("");
            deviceMsg.setName("");
            deviceMsg.setType("");
        }
        JL_Log.d(TAG, "uploadDeviceInfo : " + deviceMsg);
        JL_HttpClient.getInstance().uploadDeviceInfo(deviceMsg, new IActionListener<Boolean>() {
            @Override
            public void onSuccess(Boolean response) {
                JL_Log.d(TAG, "uploadDeviceInfo :: onSuccess :  " + response);
            }

            @Override
            public void onError(int code, String message) {
                JL_Log.e(TAG, "uploadDeviceInfo :: onError :  " + code + ", " + message);
            }
        });
    }
}
