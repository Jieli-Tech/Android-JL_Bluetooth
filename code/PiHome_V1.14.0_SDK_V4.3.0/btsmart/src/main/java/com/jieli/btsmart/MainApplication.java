package com.jieli.btsmart;

import android.app.Application;

import com.github.gzuliyujiang.oaid.DeviceIdentifier;
import com.jieli.bluetooth.bean.BluetoothOption;
import com.jieli.bluetooth.constant.BluetoothConstant;
import com.jieli.bluetooth.impl.rcsp.RCSPController;
import com.jieli.bluetooth.tool.DeviceAddrManager;
import com.jieli.bluetooth.utils.CommonUtil;
import com.jieli.bluetooth.utils.JL_Log;
import com.jieli.btsmart.constant.SConstant;
import com.jieli.btsmart.tool.bluetooth.rcsp.RcspEventHandleTask;
import com.jieli.btsmart.tool.bluetooth.rcsp.ScanBleDeviceTask;
import com.jieli.btsmart.tool.bluetooth.rcsp.UploadDeviceInfoTask;
import com.jieli.btsmart.tool.configure.ConfigureKit;
import com.jieli.btsmart.tool.configure.TestCfgCache;
import com.jieli.btsmart.tool.network.NetworkDetectionHelper;
import com.jieli.btsmart.tool.product.ProductCacheManager;
import com.jieli.btsmart.tool.room.AppDatabase;
import com.jieli.btsmart.tool.room.DataRepository;
import com.jieli.btsmart.util.AppUtil;
import com.jieli.btsmart.util.BleScanMsgCacheManager;
import com.jieli.btsmart.util.CompatDiagUtil;
import com.jieli.btsmart.util.EqCacheUtil;
import com.jieli.btsmart.util.MultiLanguageUtils;
import com.jieli.btsmart.util.NetworkStateHelper;
import com.jieli.component.ActivityManager;
import com.jieli.component.Logcat;
import com.jieli.component.utils.FileUtil;
import com.jieli.component.utils.SystemUtil;
import com.jieli.component.utils.ToastUtil;
import com.jieli.component.utils.ValueUtil;
import com.jieli.jl_http.JL_HttpClient;
import com.jieli.jl_http.bean.AppInfo;
import com.jieli.jl_http.bean.LogResponse;
import com.jieli.jl_http.interfaces.IActionListener;
import com.jieli.jl_http.util.Constant;
import com.king.wechat.qrcode.WeChatQRCodeDetector;
import com.tencent.bugly.crashreport.CrashReport;

import org.opencv.OpenCV;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * 主程序入口
 *
 * <p>
 * 作用:主要完成库的初始化等操作。不需要耗时操作。
 * </p>
 *
 * @author zqjasonZhong
 * @date 2020/5/12
 */
public class MainApplication extends Application {
    private static final String TAG = MainApplication.class.getSimpleName();
    private static MainApplication sApplication;
    private LogResponse mLogResponse;

    public static String OAID;
    private boolean isNeedBanDialog = false; //是否需要禁止弹窗
    private boolean isOTA = false; //是否进行OTA

    /**
     * 是否禁止忽略电量优化
     */
    private boolean isBanIgnoreBatteryOptimizations = false;

    /**
     * SDK是否已初始化
     */
    private boolean isSDKInit = false;

    @Override
    public void onCreate() {
        super.onCreate();
        sApplication = this;
        init();
        // 前台服务退出会主动销毁进程，系统恢复Activity栈时不会经过LauncherActivity，
        // 而页面、适配器在构造时直接取SDK单例，未初始化会崩溃。
        // 已同意用户协议时在Application阶段补全初始化；未同意时仍由LauncherActivity在同意后初始化。
        if (ConfigureKit.getInstance().isAgreeAgreement()) {
            initSDK();
        }
        // Android 17兼容性诊断(仅debug): 内存限制器退出原因 + 隐式URI授权告警
        CompatDiagUtil.logRecentExitReasons(this);
        CompatDiagUtil.enableImplicitUriPermissionGrantCheck();
    }

    @Override
    protected void finalize() throws Throwable {
        super.finalize();
        handleLog(false, false);
    }

    public void init() {
        EqCacheUtil.clear();//暂时重新打开app时重置eq缓存，如有需要可以放开
        CommonUtil.setMainContext(this);
        ToastUtil.init(this);
        ActivityManager.init(this);
        NetworkDetectionHelper.init(this);

        registerActivityLifecycleCallbacks(MultiLanguageUtils.callbacks);
    }

    /**
     * 确保RCSP单例已初始化。
     * <p>
     * 前台服务退出会主动销毁进程({@code DevicePopDialog#onDestroy})，系统恢复Activity栈时
     * 不会经过LauncherActivity；而大量页面、适配器和ViewModel在构造时就缓存了
     * {@link RCSPController#getInstance()}。因此必须在Application启动阶段完成初始化，
     * 不能依赖LauncherActivity，否则恢复时拿到null单例会直接崩溃。
     */
    public void ensureRCSPInit() {
        if (RCSPController.isInit()) return;
        final BluetoothOption bluetoothOption = BluetoothOption.createDefaultOption()
                .setUseMultiDevice(true)
                .setPriority(BluetoothOption.PREFER_BLE)
                .setMandatoryUseBLE(SConstant.IS_USE_BLE_WAY)
                .setMtu(BluetoothConstant.BLE_MTU_MAX)
                .setUseDeviceAuth(TestCfgCache.getInstance().isUseDeviceAuth())
                .setBleScanMode(BluetoothConstant.SCAN_MODE_LOW_LATENCY);
        RCSPController.init(this, bluetoothOption);
    }

    public void initSDK() {
        if (isSDKInit) return;
        isSDKInit = true;
        JL_HttpClient.init(this);
        if (!DeviceAddrManager.isInit()) {
            DeviceAddrManager.init(this);
        }
        final TestCfgCache testCfgCache = TestCfgCache.getInstance();
        boolean isLog = testCfgCache.isUseSaveLog();
        Logcat.setIsLog(isLog);
        handleLog(isLog, isLog);

        DataRepository.getInstance(AppDatabase.getInstance(getApplicationContext()));
        AppUtil.getAllDeviceSupportSearchStatus();
        //init rcsp wrapper
        ensureRCSPInit();

        if (SConstant.CHANG_DIALOG_WAY) {

            NetworkStateHelper.getInstance();

            RCSPController controller = RCSPController.getInstance();
            controller.addBTRcspEventCallback(ProductCacheManager.getInstance());
            controller.addBTRcspEventCallback(new RcspEventHandleTask(controller));
            controller.addBTRcspEventCallback(new ScanBleDeviceTask(this, controller));
            controller.addBTRcspEventCallback(new UploadDeviceInfoTask());
            controller.addBTRcspEventCallback(BleScanMsgCacheManager.getInstance());
        }

        //初始化OpenCV
        OpenCV.initOpenCV();
        //初始化WeChatQRCodeDetector
        WeChatQRCodeDetector.init(this);

        printfSystemMsg();
    }

    public void uploadAppInfo() {
        if (TestCfgCache.getInstance().isLocalOtaTest()) {
            FileUtil.createFilePath(sApplication, sApplication.getPackageName(), SConstant.DIR_UPDATE);
        }
        if (mLogResponse == null) {
            AppInfo appInfo = new AppInfo();
            appInfo.setUuid(OAID);
            appInfo.setAppName(SystemUtil.getAppName(this));
            appInfo.setAppVersion(SystemUtil.getVersionName(this));
            appInfo.setPlatform(Constant.PLATFORM_ANDROID_L);
            appInfo.setBrand(SystemUtil.getDeviceBrand());
            appInfo.setSystem(SystemUtil.getDeviceManufacturer());
            appInfo.setVersion(SystemUtil.getSystemVersion());
            appInfo.setPhoneName(SystemUtil.getSystemModel());
            JL_Log.d(TAG, "uploadAppInfo", "---> " + appInfo);
            if (JL_HttpClient.isInit()) {
                JL_HttpClient.getInstance().uploadAppInfo(appInfo, new IActionListener<LogResponse>() {
                    @Override
                    public void onSuccess(LogResponse response) {
                        JL_Log.d(TAG, "uploadAppInfo", "onSuccess ---> " + response);
                        mLogResponse = response;
                    }

                    @Override
                    public void onError(int code, String message) {
                        JL_Log.w(TAG, "uploadAppInfo", "onError ---> code : " + code + ", " + message);
                    }
                });
            }
        }
    }

    public LogResponse getLogResponse() {
        return mLogResponse;
    }

    public static MainApplication getApplication() {
        return sApplication;
    }

    public boolean isNeedBanDialog() {
        return isNeedBanDialog;
    }

    public void setNeedBanDialog(boolean needBanDialog) {
        isNeedBanDialog = needBanDialog;
    }

    public boolean isOTA() {
        return isOTA;
    }

    public void setOTA(boolean OTA) {
        isOTA = OTA;
    }

    public boolean isBanIgnoreBatteryOptimizations() {
        return isBanIgnoreBatteryOptimizations;
    }

    public void setBanIgnoreBatteryOptimizations(boolean banIgnoreBatteryOptimizations) {
        isBanIgnoreBatteryOptimizations = banIgnoreBatteryOptimizations;
    }

    private void handleLog(boolean isLog, boolean isSaveLog) {
        JL_Log.setTagPrefix("home");
        JL_Log.configureLog(getApplicationContext(), isLog, isSaveLog);
        com.jieli.jl_bt_ota.util.JL_Log.setLog(isLog);
        com.jieli.jl_bt_ota.util.JL_Log.setLogOutput(JL_Log::addLogOutput);
//        com.jieli.jl_bt_ota.util.JL_Log.setIsSaveLogFile(getApplicationContext(), isSaveLog);
    }

    public static void privacyPolicyAgreed() {
        DeviceIdentifier.register(MainApplication.getApplication());
        CrashReport.initCrashReport(MainApplication.getApplication(), "71c9922361", true);
        String tempOAID = DeviceIdentifier.getOAID(MainApplication.getApplication());
        try {
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            md5.update(tempOAID.getBytes());
            OAID = ValueUtil.byte2HexStr(md5.digest());
            JL_Log.d(TAG, "privacyPolicyAgreed", "id : " + OAID);
        } catch (NoSuchAlgorithmException e) {
            e.printStackTrace();
        }
    }

    private void printfSystemMsg() {
        String version = "";
        try {
            version = System.getProperty("os.version", "");
        } catch (Exception ignore) {

        }
        JL_Log.d(TAG, "printfSystemMsg", "brand : " + SystemUtil.getDeviceBrand()
                + "\n Manufacturer : " + SystemUtil.getDeviceManufacturer()
                + "\n SystemVersion : " + SystemUtil.getSystemVersion()
                + "\n SystemModel : " + SystemUtil.getSystemModel()
                + "\n version : " + version);
    }
}
