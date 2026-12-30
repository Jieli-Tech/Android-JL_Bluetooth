package com.jieli.btsmart.demo.streaming;

import android.bluetooth.BluetoothDevice;

import androidx.annotation.NonNull;

import com.jieli.bluetooth.bean.base.BaseError;
import com.jieli.bluetooth.bean.command.streaming.StreamingCtrlCmd;
import com.jieli.bluetooth.bean.command.streaming.data.FrameData;
import com.jieli.bluetooth.bean.command.streaming.data.FrameError;
import com.jieli.bluetooth.bean.command.streaming.data.StreamingData;
import com.jieli.bluetooth.bean.command.streaming.peripheral.CameraInfo;
import com.jieli.bluetooth.bean.command.streaming.peripheral.LocalDeviceInfo;
import com.jieli.bluetooth.bean.command.streaming.peripheral.MicInfo;
import com.jieli.bluetooth.bean.command.streaming.peripheral.PeripheralInfo;
import com.jieli.bluetooth.bean.command.streaming.transfer.CameraParam;
import com.jieli.bluetooth.bean.command.streaming.transfer.MicParam;
import com.jieli.bluetooth.bean.command.streaming.transfer.PeripheralParam;
import com.jieli.bluetooth.bean.command.streaming.transfer.PeripheralResult;
import com.jieli.bluetooth.constant.BluetoothConstant;
import com.jieli.bluetooth.constant.Constants;
import com.jieli.bluetooth.constant.ErrorCode;
import com.jieli.bluetooth.impl.rcsp.RCSPController;
import com.jieli.bluetooth.impl.rcsp.RcspOpImpl;
import com.jieli.bluetooth.impl.rcsp.streaming.StreamingTransferImpl;
import com.jieli.bluetooth.interfaces.bluetooth.BluetoothCallbackImpl;
import com.jieli.bluetooth.interfaces.bluetooth.IBluetoothOperation;
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback;
import com.jieli.bluetooth.interfaces.rcsp.streaming.IStreamingDataProxy;
import com.jieli.bluetooth.interfaces.rcsp.streaming.OnStreamingDataListener;
import com.jieli.bluetooth.interfaces.rcsp.streaming.OnStreamingStateCallback;
import com.jieli.bluetooth.utils.CommonUtil;
import com.jieli.bluetooth.utils.CryptoUtil;
import com.jieli.bluetooth.utils.UuidUtil;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * StreamingTransferDemo
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/10/28
 * note: 流媒体传输示例
 */
public class StreamingTransferDemo {

    /**
     * 流媒体SPP通道(副通道)
     */
    public static final UUID UUID_SPP_STREAMING =
            UUID.fromString("fe020001-1234-5678-abcd-00805f9b34fb");
    /**
     * BLE流媒体写特征值
     */
    public static final UUID UUID_DATA_WRITE =
            UUID.fromString("0000ae03-0000-1000-8000-00805f9b34fb");
    /**
     * BLE流媒体通知特征值
     */
    public static final UUID UUID_DATA_NOTIFICATION =
            UUID.fromString("0000ae04-0000-1000-8000-00805f9b34fb");
    /**
     * 推送流媒体的虚拟外设编号
     */
    public static final int PUSH_VIDEO_STREAMING_ID = 0x81;

    private StreamingTransferImpl streamingTransfer;
    private BluetoothDevice device;
    private IBluetoothOperation btOp;
    private OnStreamingDataListener dataListener;
    private boolean isRegisterBtCallback;


    public void init() {
        final RcspOpImpl rcspOp = RCSPController.getInstance().getRcspOp();
        device = rcspOp.getConnectedDevice();
        if (null == device) {
            System.out.println("[init] >>> Device is not connected.");
            return;
        }
        btOp = RCSPController.getInstance().getBtOperation();
        try {
            //单例方式(推荐)
            streamingTransfer = StreamingTransferImpl.instance(rcspOp, dataProxy);
            //普通方式
            //streamingTransfer = new StreamingTransferImpl(rcspOp, dataProxy);
        } catch (RuntimeException e) {
            System.out.println("[init] >>> Create streaming transfer failed : " + e.getMessage());
            return;
        }
        if (!streamingTransfer.isSupportStreamTransfer()) {
            System.out.println("[init] >>> Streaming transfer is not supported.");
            streamingTransfer.destroy();
            streamingTransfer = null;
            return;
        }
        streamingTransfer.addOnStreamingStateCallback(streamingStateCallback);
        if (null != btOp) {
            isRegisterBtCallback = btOp.registerBluetoothCallback(btCallback);
        }
    }

    /**
     * 读取外设信息
     */
    public void readPeripheralInfos() {
        if (null == streamingTransfer) return;
        streamingTransfer.readPeripheralInfos(new OnRcspActionCallback<List<PeripheralInfo>>() {
            @Override
            public void onSuccess(BluetoothDevice device, List<PeripheralInfo> infos) {
                for (PeripheralInfo info : infos) {
                    if (info instanceof CameraInfo) {
                        CameraInfo cameraInfo = (CameraInfo) info;
                        System.out.println("[readPeripheralInfos] Camera : " + cameraInfo.getNumber()
                                + ", " + cameraInfo.getWidth() + "x" + cameraInfo.getHeight()
                                + ", maxFps : " + cameraInfo.getMaxFps());
                    } else if (info instanceof MicInfo) {
                        MicInfo micInfo = (MicInfo) info;
                        System.out.println("[readPeripheralInfos] Mic : " + micInfo.getNumber());
                    }
                }
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                //读取失败
            }
        });
    }

    /**
     * 请求设备音视频数据
     */
    public void startRequestStreaming(int micNumber) {
        if (null == streamingTransfer || !streamingTransfer.isSupportStreamTransfer()) return;
        int index = 0x01;
        MicParam micParam = new MicParam(index, micNumber,
                Constants.AUDIO_TYPE_OPUS, 16000);
        streamingTransfer.startStreamingTransfer(Collections.singletonList(micParam),
                new OnRcspActionCallback<List<PeripheralResult>>() {
                    @Override
                    public void onSuccess(BluetoothDevice device, List<PeripheralResult> results) {
                        //开始成功，帧数据通过 OnStreamingStateCallback#onReceiveFrame 回调
                    }

                    @Override
                    public void onError(BluetoothDevice device, BaseError error) {
                        //开始失败
                    }
                });
    }

    /**
     * 推送流媒体到设备
     */
    public void startPushStreaming() {
        if (null == streamingTransfer || !streamingTransfer.isSupportStreamTransfer()) return;
        int codec = Constants.VIDEO_TYPE_JPEG;
        int fps = 15;
        int width = 240;
        int height = 320;
        //优先使用设备端本机设备信息中的音视频能力
        for (PeripheralInfo info : streamingTransfer.getPeripheralInfos()) {
            if (info.getType() == Constants.DEVICE_TYPE_LOCAL) {
                LocalDeviceInfo localDeviceInfo = (LocalDeviceInfo) info;
                LocalDeviceInfo.VideoConfiguration videoCfg = localDeviceInfo.getVideoCfg();
                if (null != videoCfg) {
                    //优先H264，其次是JPEG
                    codec = CommonUtil.findArrayIndex(videoCfg.getCodecs(), Constants.VIDEO_TYPE_H264) != -1
                            ? Constants.VIDEO_TYPE_H264 : Constants.VIDEO_TYPE_JPEG;
                    fps = videoCfg.getFps();
                    width = videoCfg.getWidth();
                    height = videoCfg.getHeight();
                }
                break;
            }
        }
        int index = 0x02;
        CameraParam cameraParam = new CameraParam(index, PUSH_VIDEO_STREAMING_ID,
                codec, fps, width, height);
        streamingTransfer.startStreamingTransfer(StreamingCtrlCmd.WAY_PUSH_DATA,
                Collections.singletonList(cameraParam),
                new OnRcspActionCallback<List<PeripheralResult>>() {
                    @Override
                    public void onSuccess(BluetoothDevice device, List<PeripheralResult> results) {
                        if (null == results || results.isEmpty()) return;
                        //检查外设开启结果
                        int code = StreamingCtrlCmd.code2Error(results.get(0).getCode());
                        if (code != ErrorCode.ERR_NONE) return;
                        //开始推送成功，可以调用 pushFrame 下发帧数据
                    }

                    @Override
                    public void onError(BluetoothDevice device, BaseError error) {
                        //开始推送失败
                    }
                });
    }

    /**
     * 推送一帧数据
     */
    public void pushFrame(byte[] frameData, int seq) {
        if (null == streamingTransfer || !streamingTransfer.isTransferring()) return;
        List<PeripheralParam> params = streamingTransfer.getPeripheralParams(null);
        if (params.isEmpty()) return;
        PeripheralParam param = params.get(0);
        FrameData data = new FrameData()
                .setPeripheral(param)
                .setDataType(StreamingData.DATA_TYPE_FRAME)
                .setSeq(seq)
                .setFrameSize(frameData.length)
                .setTimestamp(System.currentTimeMillis())
                .setCrc(CryptoUtil.CRC16(frameData, (short) 0))
                .setData(frameData);
        streamingTransfer.writeFrameData(data, new OnRcspActionCallback<Boolean>() {
            @Override
            public void onSuccess(BluetoothDevice device, Boolean message) {
                //帧数据发送成功
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                //帧数据发送失败
            }
        });
    }

    /**
     * 停止流媒体传输
     */
    public void stopStreaming() {
        if (null == streamingTransfer || !streamingTransfer.isTransferring()) return;
        List<PeripheralParam> params = streamingTransfer.getPeripheralParams(null);
        if (params.isEmpty()) return;
        streamingTransfer.stopStreamingTransfer(params, new OnRcspActionCallback<Boolean>() {
            @Override
            public void onSuccess(BluetoothDevice device, Boolean message) {
                //停止命令下发成功，结果通过 OnStreamingStateCallback#onStopTransfer 回调
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                //停止失败
            }
        });
    }

    public void release() {
        if (null != streamingTransfer) {
            streamingTransfer.removeOnStreamingStateCallback(streamingStateCallback);
            streamingTransfer.destroy();
            streamingTransfer = null;
        }
        if (null != btOp && isRegisterBtCallback) {
            btOp.unregisterBluetoothCallback(btCallback);
            isRegisterBtCallback = false;
        }
        dataListener = null;
    }


    private final IStreamingDataProxy dataProxy = new IStreamingDataProxy() {
        @Override
        public BluetoothDevice getDevice() {
            return device;
        }

        @Override
        public void setOnStreamingDataListener(OnStreamingDataListener listener) {
            dataListener = listener;
        }

        @Override
        public void writeStreamingData(BluetoothDevice device, byte[] data,
                                       OnRcspActionCallback<Boolean> callback) {
            if (null == btOp) {
                if (null != callback) callback.onError(device,
                        new BaseError(com.jieli.bluetooth.constant.ErrorCode.SUB_ERR_OP_FAILED,
                                "Bluetooth operation is null."));
                return;
            }
            //优先使用SPP通道
            if (btOp.isConnectedSppDevice(device, UUID_SPP_STREAMING)) {
                if (btOp.writeDataToSppDevice(device, UUID_SPP_STREAMING, data)) {
                    if (null != callback) callback.onSuccess(device, true);
                } else {
                    if (null != callback) callback.onError(device,
                            new BaseError(com.jieli.bluetooth.constant.ErrorCode.SUB_ERR_WRITE_DATA,
                                    "Failed to write SPP data."));
                }
                return;
            }
            //回退BLE通道
            btOp.writeDataByBleAsync(device, BluetoothConstant.UUID_SERVICE, UUID_DATA_WRITE, data,
                    (device1, serviceUUID, characteristicUUID, result, data1) -> {
                        if (null == callback) return;
                        if (result) {
                            callback.onSuccess(device1, true);
                        } else {
                            callback.onError(device1,
                                    new BaseError(com.jieli.bluetooth.constant.ErrorCode.SUB_ERR_WRITE_DATA,
                                            "Failed to write BLE data."));
                        }
                    });
        }
    };

    private final BluetoothCallbackImpl btCallback = new BluetoothCallbackImpl() {
        @Override
        public void onBleDataNotification(BluetoothDevice device, UUID serviceUuid,
                                          UUID characteristicsUuid, byte[] data) {
            if (null == data || null == device) return;
            if (!BluetoothConstant.UUID_SERVICE.equals(serviceUuid)
                    || !UUID_DATA_NOTIFICATION.equals(characteristicsUuid)) {
                return;
            }
            //SPP通道已连接时以SPP数据为准
            if (null != btOp && btOp.isConnectedSppDevice(device, UUID_SPP_STREAMING)) return;
            if (null != dataListener) dataListener.onStreamingData(device, data);
        }

        @Override
        public void onSppChannelDataNotification(BluetoothDevice device, UUID sppUUID, byte[] data) {
            if (null == data || data.length == 0 || null == device) return;
            if (!UuidUtil.equalUUID(UUID_SPP_STREAMING, sppUUID)) return;
            if (null != dataListener) dataListener.onStreamingData(device, data);
        }

        @Override
        public void onSppChannelStatus(BluetoothDevice device, UUID uuid, int status) {
            //流媒体SPP通道状态变化
        }
    };

    private final OnStreamingStateCallback streamingStateCallback = new OnStreamingStateCallback() {
        @Override
        public void onPeripheralInfoChange(List<PeripheralInfo> peripheralInfos) {
            //外设信息变化
        }

        @Override
        public void onStartTransfer(int reason, List<PeripheralParam> params) {
            //开始传输，reason --- REASON_SDK / REASON_REMOTE
        }

        @Override
        public void onReceiveFrame(FrameData frameData) {
            //接收帧数据
            if (frameData.isVideoFrame()) {
                //视频帧
            } else if (frameData.isAudioFrame()) {
                //音频帧
            }
        }

        @Override
        public void onFrameLost(int reason, FrameError frameError) {
            //丢失帧
        }

        @Override
        public void onStopTransfer(int reason, boolean isFinish, List<PeripheralResult> results) {
            //停止传输
        }
    };
}
