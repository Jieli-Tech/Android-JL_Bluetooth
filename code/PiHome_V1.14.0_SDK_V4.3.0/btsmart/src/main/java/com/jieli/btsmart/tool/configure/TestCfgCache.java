package com.jieli.btsmart.tool.configure;


import com.jieli.btsmart.BuildConfig;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;

import com.jieli.btsmart.MainApplication;
import com.jieli.btsmart.constant.SConstant;
import com.jieli.component.utils.PreferencesHelper;

/**
 * TestCfgCache
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/4/2
 * note: 测试配置缓存
 */
public class TestCfgCache {

    private static final String KEY_ALLOW_SHOW_BT_DIALOG = "allow_show_bt_dialog";
    private static final String KEY_LOCAL_OTA_TEST = "local_ota_test";
    private static final String KEY_BLE_ADV_RSSI_LIMIT = "ble_adv_rssi";
    private static final String KEY_USE_DEVICE_AUTH = "use_device_auth";
    private static final String KEY_USE_SAVE_LOG = "use_save_log";

    private static volatile TestCfgCache instance;

    private final SharedPreferences sp;

    private TestCfgCache(@NonNull Context context) {
        sp = PreferencesHelper.getSharedPreferences(context.getApplicationContext());
    }

    public static TestCfgCache getInstance() {
        if (null == instance) {
            synchronized (TestCfgCache.class) {
                if (null == instance) {
                    instance = new TestCfgCache(MainApplication.getApplication());
                }
            }
        }
        return instance;
    }


    public boolean isUseSaveLog() {
        return sp.getBoolean(KEY_USE_SAVE_LOG, BuildConfig.DEBUG || SConstant.IS_USE_SAVE_LOG);
    }

    public void setUseSaveLog(boolean saveLog) {
        sp.edit().putBoolean(KEY_USE_SAVE_LOG, saveLog).apply();
    }

    public boolean isUseDeviceAuth() {
        return sp.getBoolean(KEY_USE_DEVICE_AUTH, SConstant.IS_USE_DEVICE_AUTH);
    }

    public void setUseDeviceAuth(boolean enable) {
        sp.edit().putBoolean(KEY_USE_DEVICE_AUTH, enable).apply();
    }

    public boolean isAllowShowBtDialog() {
        return sp.getBoolean(KEY_ALLOW_SHOW_BT_DIALOG, SConstant.ALLOW_SHOW_BT_DIALOG);
    }

    public void setAllowShowBtDialog(boolean enable) {
        sp.edit().putBoolean(KEY_ALLOW_SHOW_BT_DIALOG, enable).apply();
    }

    public int getBleAdvRssiLimit() {
        return sp.getInt(KEY_BLE_ADV_RSSI_LIMIT, SConstant.BLE_ADV_RSSI_LIMIT);
    }

    public void setBleAdvRssiLimit(int rssiLimit) {
        sp.edit().putInt(KEY_BLE_ADV_RSSI_LIMIT, rssiLimit).apply();
    }

    public boolean isLocalOtaTest() {
        return sp.getBoolean(KEY_LOCAL_OTA_TEST, SConstant.IS_LOCAL_OTA_TEST);
    }

    public void setLocalOtaTest(boolean enable) {
        sp.edit().putBoolean(KEY_LOCAL_OTA_TEST, enable).apply();
    }

}
