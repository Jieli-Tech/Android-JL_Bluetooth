package com.jieli.btsmart.ui.test;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.jieli.bluetooth.bean.configuration.DeviceConfiguration;
import com.jieli.bluetooth.bean.configuration.TwsHeadsetConfiguration;
import com.jieli.bluetooth.utils.JL_Log;
import com.jieli.btsmart.tool.configure.TestCfgCache;
import com.jieli.btsmart.viewmodel.base.BtBasicVM;

/**
 * TestConfigurationViewModel
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/4/2
 * note: 测试配置逻辑实现
 */
public class TestConfigurationViewModel extends BtBasicVM {


    private final TestCfgCache testCfgCache = TestCfgCache.getInstance();

    private final MutableLiveData<Boolean> saveCfgMLD = new MutableLiveData<>();

    public LiveData<Boolean> getSaveCfgMLD() {
        return saveCfgMLD;
    }


    public boolean isUseSaveLog() {
        return testCfgCache.isUseSaveLog();
    }

    public boolean isUseDeviceAuth() {
        return testCfgCache.isUseDeviceAuth();
    }

    public boolean isAllowShowBtDialog() {
        return testCfgCache.isAllowShowBtDialog();
    }

    public int getBleAdvRssiLimit() {
        return testCfgCache.getBleAdvRssiLimit();
    }

    public boolean isLocalOtaTest() {
        return testCfgCache.isLocalOtaTest();
    }

    public void saveTestConfig(boolean isUseSaveLog, boolean isUseDeviceAuth, boolean isAllowShowBtDialog,
                               int rssiLimit, boolean isLocalOtaTest) {
        boolean oldSaveLog = isUseSaveLog();
        boolean oldDeviceAuth = isUseDeviceAuth();
        boolean oldShowAllowBtDialog = isAllowShowBtDialog();
        int oldRssiLimit = getBleAdvRssiLimit();
        boolean oldLocalOtaTest = isLocalOtaTest();

        JL_Log.d(tag, "saveTestConfig", "isUseSaveLog : " + isUseSaveLog
                + ",\nisUseDeviceAuth = " + isUseDeviceAuth
                + ",\nisAllowShowBtDialog : " + isAllowShowBtDialog
                + ", rssiLimit = " + rssiLimit
                + ",\nisLocalOtaTest : " + isLocalOtaTest);

        boolean changeCfg = false;
        if (oldSaveLog != isUseSaveLog) {
            testCfgCache.setUseSaveLog(isUseSaveLog);
            changeCfg = true;
        }
        if (oldDeviceAuth != isUseDeviceAuth) {
            testCfgCache.setUseDeviceAuth(isUseDeviceAuth);
            changeCfg = true;
        }
        if (oldShowAllowBtDialog != isAllowShowBtDialog) {
            testCfgCache.setAllowShowBtDialog(isAllowShowBtDialog);
            changeCfg = true;
        }
        if (oldRssiLimit != rssiLimit) {
            testCfgCache.setBleAdvRssiLimit(rssiLimit);
            changeCfg = true;
        }
        if (oldLocalOtaTest != isLocalOtaTest) {
            testCfgCache.setLocalOtaTest(isLocalOtaTest);
            changeCfg = true;
        }
        JL_Log.d(tag, "saveTestConfig", "changeCfg : " + changeCfg);
        saveCfgMLD.postValue(changeCfg);
    }

    public boolean isDeviceConnected() {
        return mRCSPController.isDeviceConnected();
    }

    public boolean isSupportReplaceTone() {
        if (!isDeviceConnected()) return false;
        DeviceConfiguration configuration = mRCSPController.getDeviceConfiguration(mRCSPController.getUsingDevice());
        if (!(configuration instanceof TwsHeadsetConfiguration)) return false;
        TwsHeadsetConfiguration twsCfg = (TwsHeadsetConfiguration) configuration;
        return twsCfg.isSupportReplaceTone();
    }

}
