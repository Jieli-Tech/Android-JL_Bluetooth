package com.jieli.btsmart.demo.audioVideo;

import android.bluetooth.BluetoothDevice;

import androidx.annotation.NonNull;

import com.jieli.bluetooth.bean.av.Duration;
import com.jieli.bluetooth.bean.av.RecordAudioSettings;
import com.jieli.bluetooth.bean.av.RecordVideoSettings;
import com.jieli.bluetooth.bean.av.RecordingAudioState;
import com.jieli.bluetooth.bean.av.RecordingState;
import com.jieli.bluetooth.bean.av.RecordingVideoState;
import com.jieli.bluetooth.bean.av.ResourceMessage;
import com.jieli.bluetooth.bean.base.BaseError;
import com.jieli.bluetooth.bean.command.av.AudioVideoCtrlCmd;
import com.jieli.bluetooth.impl.rcsp.RCSPController;
import com.jieli.bluetooth.impl.rcsp.RcspOpImpl;
import com.jieli.bluetooth.impl.rcsp.av.AudioVideoCtrlImpl;
import com.jieli.bluetooth.interfaces.rcsp.av.OnAudioVideoEventCallback;
import com.jieli.bluetooth.interfaces.rcsp.av.OnRecordingStateCallback;
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback;

/**
 * AudioVideoCtrlDemo
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/10/28
 * note: 音视频控制示例
 */
public class AudioVideoCtrlDemo {

    private AudioVideoCtrlImpl audioVideoCtrl;
    private BluetoothDevice device;


    public void init() {
        final RcspOpImpl rcspOp = RCSPController.getInstance().getRcspOp();
        device = rcspOp.getConnectedDevice();
        if (null == device) {
            System.out.println("[init] >>> Device is not connected.");
            return;
        }
        //单例方式(推荐)
        audioVideoCtrl = AudioVideoCtrlImpl.getInstance(rcspOp, device);
        //普通方式
        //audioVideoCtrl = new AudioVideoCtrlImpl(rcspOp, device);
        if (!audioVideoCtrl.isSupportVideoControl()) {
            System.out.println("[init] >>> Audio video control is not supported.");
            audioVideoCtrl.destroy();
            audioVideoCtrl = null;
            return;
        }
        audioVideoCtrl.addOnAudioVideoEventCallback(audioVideoEventCallback);
    }

    /**
     * 拍照
     */
    public void takePhoto() {
        if (null == audioVideoCtrl || !audioVideoCtrl.isSupportTakePhoto()) return;
        int sessionID = 0x01;
        //deviceNumber为null时使用设备默认外设
        audioVideoCtrl.takePhoto(sessionID, null, new OnRcspActionCallback<Boolean>() {
            @Override
            public void onSuccess(BluetoothDevice device, Boolean message) {
                //拍照命令下发成功，资源信息通过 OnAudioVideoEventCallback#onResourceMessageChange 回调
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                //拍照失败
            }
        });
    }

    /**
     * 读取/设置录像配置
     */
    public void readVideoSettings() {
        if (null == audioVideoCtrl || !audioVideoCtrl.isSupportRecordingVideo()) return;
        audioVideoCtrl.readRecordVideoSettings(new OnRcspActionCallback<RecordVideoSettings>() {
            @Override
            public void onSuccess(BluetoothDevice device, RecordVideoSettings settings) {
                //settings.getDuration()           --- 录制时长范围
                //settings.getDirection()          --- 视频方向
                //settings.getRecordLocationInfo() --- 是否记录位置信息
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                //读取失败
            }
        });
    }

    public void setVideoSettings() {
        if (null == audioVideoCtrl || !audioVideoCtrl.isSupportRecordingVideo()) return;
        RecordVideoSettings settings = new RecordVideoSettings();
        settings.setDuration(new Duration(1, 600))
                .setDirection(RecordVideoSettings.DIRECTION_HORIZONTAL)
                .setRecordLocationInfo(false);
        audioVideoCtrl.setRecordVideoSettings(settings, new OnRcspActionCallback<Boolean>() {
            @Override
            public void onSuccess(BluetoothDevice device, Boolean message) {
                //设置成功
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                //设置失败
            }
        });
    }

    /**
     * 开始/暂停/停止录像
     */
    public void startVideoRecord() {
        if (null == audioVideoCtrl || !audioVideoCtrl.isSupportRecordingVideo()) return;
        audioVideoCtrl.startRecodingVideo(0x01, null, videoStateCallback);
    }

    public void pauseVideoRecord() {
        if (null == audioVideoCtrl || !audioVideoCtrl.isVideoRecording()) return;
        audioVideoCtrl.pauseRecordingVideo(0x01, new OnRcspActionCallback<Boolean>() {
            @Override
            public void onSuccess(BluetoothDevice device, Boolean message) {
                //暂停成功
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                //暂停失败
            }
        });
    }

    public void stopVideoRecord() {
        if (null == audioVideoCtrl || !audioVideoCtrl.isVideoRecording()) return;
        audioVideoCtrl.stopRecordingVideo(0x01, AudioVideoCtrlCmd.REASON_STOP,
                new OnRcspActionCallback<Boolean>() {
                    @Override
                    public void onSuccess(BluetoothDevice device, Boolean message) {
                        //停止命令下发成功，结果通过 OnRecordingStateCallback#onStop 回调
                    }

                    @Override
                    public void onError(BluetoothDevice device, BaseError error) {
                        //停止失败
                    }
                });
    }

    public void syncVideoState() {
        if (null == audioVideoCtrl || !audioVideoCtrl.isSupportRecordingVideo()) return;
        audioVideoCtrl.syncRecordingVideoState(new OnRcspActionCallback<RecordingVideoState>() {
            @Override
            public void onSuccess(BluetoothDevice device, RecordingVideoState state) {
                //state.getState()    --- 录像状态
                //state.getDuration() --- 录像时长(秒)
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                //同步失败
            }
        });
    }

    /**
     * 读取/设置录音配置
     */
    public void readAudioSettings() {
        if (null == audioVideoCtrl || !audioVideoCtrl.isSupportRecordingAudio()) return;
        audioVideoCtrl.readRecordAudioSettings(new OnRcspActionCallback<RecordAudioSettings>() {
            @Override
            public void onSuccess(BluetoothDevice device, RecordAudioSettings settings) {
                //settings.getDuration() --- 录制时长范围
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                //读取失败
            }
        });
    }

    public void setAudioSettings() {
        if (null == audioVideoCtrl || !audioVideoCtrl.isSupportRecordingAudio()) return;
        RecordAudioSettings settings = new RecordAudioSettings();
        settings.setDuration(new Duration(1, 300));
        audioVideoCtrl.setRecordAudioSettings(settings, new OnRcspActionCallback<Boolean>() {
            @Override
            public void onSuccess(BluetoothDevice device, Boolean message) {
                //设置成功
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                //设置失败
            }
        });
    }

    /**
     * 开始/停止录音
     */
    public void startAudioRecord() {
        if (null == audioVideoCtrl || !audioVideoCtrl.isSupportRecordingAudio()) return;
        //录音会产生录音文件，请确认设备存储器剩余空间充足
        audioVideoCtrl.startRecordingAudio(0x02, null, audioStateCallback);
    }

    public void stopAudioRecord() {
        if (null == audioVideoCtrl || !audioVideoCtrl.isAudioRecording()) return;
        audioVideoCtrl.stopRecordingAudio(0x02, AudioVideoCtrlCmd.REASON_STOP,
                new OnRcspActionCallback<Boolean>() {
                    @Override
                    public void onSuccess(BluetoothDevice device, Boolean message) {
                        //停止命令下发成功
                    }

                    @Override
                    public void onError(BluetoothDevice device, BaseError error) {
                        //停止失败
                    }
                });
    }

    public RecordingState getRecordingState() {
        return null == audioVideoCtrl ? null : audioVideoCtrl.getRecordingState();
    }

    public void release() {
        if (null == audioVideoCtrl) return;
        audioVideoCtrl.removeOnAudioVideoEventCallback(audioVideoEventCallback);
        audioVideoCtrl.destroy();
        audioVideoCtrl = null;
    }


    private final OnRecordingStateCallback videoStateCallback = new OnRecordingStateCallback() {
        @Override
        public void onStart(int op, int sessionID, Integer deviceNumber) {
            //录像开始
        }

        @Override
        public void onProgress(int op, int sessionID, int duration) {
            //录像进度(秒)
        }

        @Override
        public void onPause(int op, int sessionID, int duration) {
            //录像暂停
        }

        @Override
        public void onStop(int op, int sessionID, int reason) {
            //录像停止，reason参考 AudioVideoCtrlCmd.REASON_*
        }

        @Override
        public void onError(int op, int sessionID, int code, String message) {
            //录像异常
        }
    };

    private final OnRecordingStateCallback audioStateCallback = new OnRecordingStateCallback() {
        @Override
        public void onStart(int op, int sessionID, Integer deviceNumber) {
            //录音开始
        }

        @Override
        public void onProgress(int op, int sessionID, int duration) {
            //录音进度(秒)
        }

        @Override
        public void onPause(int op, int sessionID, int duration) {
            //录音不支持暂停
        }

        @Override
        public void onStop(int op, int sessionID, int reason) {
            //录音停止
        }

        @Override
        public void onError(int op, int sessionID, int code, String message) {
            //录音异常
        }
    };

    private final OnAudioVideoEventCallback audioVideoEventCallback = new OnAudioVideoEventCallback() {
        @Override
        public void onResourceMessageChange(@NonNull BluetoothDevice device, @NonNull ResourceMessage resource) {
            //资源信息变化(拍照、录像等)
        }

        @Override
        public void onRecordVideoSettingsChange(@NonNull BluetoothDevice device, @NonNull RecordVideoSettings settings) {
            //录像配置变化
        }

        @Override
        public void onRecordingVideoStateChange(@NonNull BluetoothDevice device, @NonNull RecordingVideoState state) {
            //录像状态变化
        }

        @Override
        public void onRecordAudioSettingsChange(@NonNull BluetoothDevice device, @NonNull RecordAudioSettings settings) {
            //录音配置变化
        }

        @Override
        public void onRecordingAudioStateChange(@NonNull BluetoothDevice device, @NonNull RecordingAudioState state) {
            //录音状态变化
        }
    };
}
