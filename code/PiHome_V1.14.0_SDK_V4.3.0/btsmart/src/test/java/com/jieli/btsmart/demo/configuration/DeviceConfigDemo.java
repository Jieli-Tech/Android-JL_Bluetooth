package com.jieli.btsmart.demo.configuration;

import android.bluetooth.BluetoothDevice;

import com.jieli.bluetooth.bean.configuration.BaseDeviceCfg;
import com.jieli.bluetooth.bean.configuration.DeviceConfiguration;
import com.jieli.bluetooth.bean.configuration.TwsHeadsetConfiguration;
import com.jieli.bluetooth.bean.configuration.WatchConfiguration;
import com.jieli.bluetooth.bean.configuration.function.AIFunction;
import com.jieli.bluetooth.bean.configuration.function.AudioFunction;
import com.jieli.bluetooth.bean.configuration.function.ChipInfo;
import com.jieli.bluetooth.bean.configuration.function.FileManagerFunction;
import com.jieli.bluetooth.bean.configuration.function.FunctionConfiguration;
import com.jieli.bluetooth.bean.configuration.function.VideoFunction;
import com.jieli.bluetooth.impl.rcsp.RCSPController;
import com.jieli.bluetooth.impl.rcsp.RcspOpImpl;

/**
 * DeviceConfigDemo
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/10/28
 * note: 设备配置示例
 */
public class DeviceConfigDemo {

    private RcspOpImpl rcspOp;
    private BluetoothDevice device;


    public void init() {
        //获取RCSP操作对象
        rcspOp = RCSPController.getInstance().getRcspOp();
        //获取当前操作设备
        device = rcspOp.getConnectedDevice();
    }

    /**
     * 读取设备配置
     */
    public void readDeviceConfiguration() {
        if (null == rcspOp || null == device) {
            System.out.println("[readDeviceConfiguration] >>> Device is not connected.");
            return;
        }
        //设备连接后，SDK会自动读取设备配置；这里获取的是SDK缓存的配置对象
        DeviceConfiguration configuration = rcspOp.getDeviceConfiguration(device);
        if (null == configuration) {
            System.out.println("[readDeviceConfiguration] >>> Device configuration is not ready.");
            return;
        }
        switch (configuration.getType()) {
            case DeviceConfiguration.FLAG_WATCH: {
                System.out.println("Device type : WATCH");
                WatchConfiguration watchCfg = (WatchConfiguration) configuration;
                break;
            }
            case DeviceConfiguration.FLAG_TWS_HEADSET: {
                System.out.println("Device type : TWS HEADSET");
                TwsHeadsetConfiguration twsCfg = (TwsHeadsetConfiguration) configuration;
                //TWS耳机通过 FunctionConfiguration 读取功能配置
                printFunctionConfiguration(twsCfg.getFunctionConfiguration());
                break;
            }
            case DeviceConfiguration.FLAG_SOUND_BOX: {
                System.out.println("Device type : SOUND BOX");
                printBaseDeviceCfg((BaseDeviceCfg) configuration);
                break;
            }
            case DeviceConfiguration.FLAG_DONGLE: {
                System.out.println("Device type : DONGLE");
                printBaseDeviceCfg((BaseDeviceCfg) configuration);
                break;
            }
            case DeviceConfiguration.FLAG_AI_GLASSES: {
                System.out.println("Device type : AI GLASSES");
                printBaseDeviceCfg((BaseDeviceCfg) configuration);
                break;
            }
            default:
                System.out.println("Device type : UNKNOWN");
                break;
        }
    }

    private void printBaseDeviceCfg(BaseDeviceCfg configuration) {
        if (null == configuration) return;
        printFunctionConfiguration(configuration.getFunctionConfiguration());
    }

    /**
     * 打印功能配置(与产品类型无关)
     */
    public void printFunctionConfiguration(FunctionConfiguration functionConfiguration) {
        if (null == functionConfiguration) return;
        //AI功能
        AIFunction aiFunction = functionConfiguration.getAiFunction();
        boolean isSupportAi = aiFunction != null && aiFunction.isSupport();
        System.out.println("AI : " + isSupportAi);
        if (isSupportAi) {
            System.out.println("  AI cloud : " + aiFunction.isSupportAICloud());
            System.out.println("  AI dial : " + aiFunction.isSupportAIDial());
            System.out.println("  AI chat : " + aiFunction.isSupportAiChat());
        }
        //音频功能
        AudioFunction audioFunction = functionConfiguration.getAudioFunction();
        boolean isSupportAudio = audioFunction != null && audioFunction.isSupportAudio();
        System.out.println("Audio : " + isSupportAudio);
        if (isSupportAudio) {
            System.out.println("  Record : " + audioFunction.isSupportRecord());
            System.out.println("  Record file : " + audioFunction.isSupportRecordFile());
            System.out.println("  ANC : " + audioFunction.isSupportANC());
        }
        //视频功能
        VideoFunction videoFunction = functionConfiguration.getVideoFunction();
        boolean isSupportVideo = videoFunction != null && videoFunction.isSupportVideo();
        System.out.println("Video : " + isSupportVideo);
        if (isSupportVideo) {
            System.out.println("  Take photo : " + videoFunction.isSupportTakePhoto());
            System.out.println("  Video record : " + videoFunction.isSupportVideoRecord());
            System.out.println("  Streaming transfer : " + videoFunction.isSupportStreamingTransfer());
        }
        //文件管理功能
        FileManagerFunction fileManagerFunction = functionConfiguration.getFileManagerFunction();
        boolean isSupportFileManager = fileManagerFunction != null && fileManagerFunction.isSupportFileManager();
        System.out.println("File manager : " + isSupportFileManager);
        if (isSupportFileManager) {
            System.out.println("  File browsing : " + fileManagerFunction.isSupportFileBrowsing());
            System.out.println("  Big file transfer : " + fileManagerFunction.isSupportBigFileTransfer());
            System.out.println("  Replace tone : " + fileManagerFunction.isSupportReplaceTone());
        }
        //芯片信息
        ChipInfo chipInfo = functionConfiguration.getChipInfo();
        if (null != chipInfo) {
            System.out.println("Chip : " + chipInfo.getName() + "(0x"
                    + Integer.toHexString(chipInfo.getId()) + ")");
        }
    }

    /**
     * 根据设备配置判断功能是否可用
     */
    public boolean isSupportAiChat() {
        BaseDeviceCfg deviceCfg = getBaseDeviceCfg();
        return deviceCfg != null && deviceCfg.isSupportAiChat();
    }


    private BaseDeviceCfg getBaseDeviceCfg() {
        if (null == rcspOp || null == device) return null;
        DeviceConfiguration configuration = rcspOp.getDeviceConfiguration(device);
        return configuration instanceof BaseDeviceCfg ? (BaseDeviceCfg) configuration : null;
    }
}
