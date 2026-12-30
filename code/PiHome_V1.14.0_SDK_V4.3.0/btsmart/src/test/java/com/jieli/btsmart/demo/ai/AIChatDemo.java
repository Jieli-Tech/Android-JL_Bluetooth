package com.jieli.btsmart.demo.ai;

import android.bluetooth.BluetoothDevice;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;

import androidx.annotation.NonNull;

import com.jieli.bluetooth.bean.base.BaseError;
import com.jieli.bluetooth.bean.record.RecordParam;
import com.jieli.bluetooth.bean.record.RecordState;
import com.jieli.bluetooth.impl.rcsp.RCSPController;
import com.jieli.bluetooth.impl.rcsp.record.RecordOpImpl;
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback;
import com.jieli.bluetooth.interfaces.rcsp.record.OnRecordStateCallback;
import com.jieli.jl_audio_decode.callback.OnDecodeStreamCallback;
import com.jieli.jl_audio_decode.exceptions.OpusException;
import com.jieli.jl_audio_decode.opus.OpusManager;

/**
 * AIChatDemo
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/2/4
 * note: AI聊天示例代码
 */
public class AIChatDemo {

    private final static long TIMEOUT = 500;
    private final static int MSG_WAIT_DECODE_DATA_TIMEOUT = 1024;

    private RecordOpImpl mRecordOp;
    private OpusManager mOpusManager;

    private final Handler mUiHandler = new Handler(Looper.getMainLooper(), new Handler.Callback() {
        @Override
        public boolean handleMessage(@NonNull Message msg) {
            if (MSG_WAIT_DECODE_DATA_TIMEOUT == msg.what) {
                if (null != mOpusManager) {
                    mOpusManager.stopDecodeStream();
                }
            }
            return true;
        }
    });

    private final OnRecordStateCallback recordStateCallback = (device, state) -> {
        switch (state.getState()) {
            case RecordState.RECORD_STATE_IDLE:  //空闲或者结束
                int reason = state.getReason();  //结束原因
                if (reason == RecordState.REASON_NORMAL) { //录音完成
                    byte[] voiceData = state.getVoiceData(); //录音全部数据
                } else { //录音失败，错误码

                }
                if (null != mOpusManager && mOpusManager.isDecodeStream()) {
                    //触发延时停止解码
                    mUiHandler.removeMessages(MSG_WAIT_DECODE_DATA_TIMEOUT);
                    mUiHandler.sendEmptyMessageDelayed(MSG_WAIT_DECODE_DATA_TIMEOUT, TIMEOUT);
                }
                break;
            case RecordState.RECORD_STATE_START: //开始录音
                RecordParam param = state.getRecordParam(); //录音参数
                //param.getVoiceType(); //数据格式
                //param.getSampleRate(); //采样率
                //param.getVadWay();   //断句方
                if (null != mOpusManager) {
                    //开始解码OPUS数据流
                    mOpusManager.startDecodeStream(new OnDecodeStreamCallback() {
                        //回调解码后的PCM数据
                        @Override
                        public void onDecodeStream(byte[] bytes) {
                            if (mUiHandler.hasMessages(MSG_WAIT_DECODE_DATA_TIMEOUT)) { //等待数据解码完毕
                                mUiHandler.removeMessages(MSG_WAIT_DECODE_DATA_TIMEOUT);
                                mUiHandler.sendEmptyMessageDelayed(MSG_WAIT_DECODE_DATA_TIMEOUT, TIMEOUT);
                            }
                            //TODO : 将PCM数据上传到服务器
                        }

                        @Override
                        public void onStart() {
                            //回调解码流程开始
                        }

                        @Override
                        public void onComplete(String s) {
                            //回调解码流程完成
                        }

                        @Override
                        public void onError(int i, String s) {
                            //回调解码流程出错
                        }
                    });
                }
                break;
            case RecordState.RECORD_STATE_WORKING: //正在录音
                RecordParam recordParam = state.getRecordParam(); //录音参数
                byte[] data = state.getVoiceDataBlock(); //录音数据
                if (null != mOpusManager && mOpusManager.isDecodeStream()) {
                    mOpusManager.writeAudioStream(data);
                }
                break;
        }
    };

    public void init() {
        //获取录音功能操作对象
        mRecordOp = RecordOpImpl.getInstance(RCSPController.getInstance().getRcspOp());
        //注册录音事件回调
        mRecordOp.addOnRecordStateCallback(recordStateCallback);

        try {
            mOpusManager = new OpusManager();
        } catch (OpusException e) {
            System.out.println("初始化OPUS管理器失败。" + e.getMessage());
        }
    }

    public void startRecord() {
        if (null == mRecordOp) {
            System.out.println("还没有初始化！！！");
            return;
        }
        BluetoothDevice device = RCSPController.getInstance().getUsingDevice();
        if (mRecordOp.isRecording(device)) {
            System.out.println("正在录音中");
            return;
        }
        //录音参数
        //voiceType --- 数据格式 OPUS格式
        //sampleRate --- 采样率
        //vadWay --- 断句方
        RecordParam param = new RecordParam(RecordParam.VOICE_TYPE_OPUS, RecordParam.SAMPLE_RATE_16K, RecordParam.VAD_WAY_DEVICE);
        //执行录音功能
        mRecordOp.startRecord(device, param, new OnRcspActionCallback<Boolean>() {
            @Override
            public void onSuccess(BluetoothDevice device, Boolean message) {
                //回调操作成功
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                //回调操作失败
                //error --- 错误信息
            }
        });
    }

    public void stopRecord() {
        if (null == mRecordOp) {
            System.out.println("还没有初始化！！！");
            return;
        }
        mRecordOp.stopRecord(RCSPController.getInstance().getUsingDevice(), RecordState.REASON_NORMAL, new OnRcspActionCallback<Boolean>() {
            @Override
            public void onSuccess(BluetoothDevice device, Boolean message) {
                //回调操作成功
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                //回调操作失败
                //error --- 错误信息
            }
        });
    }


    public void release() {
        mUiHandler.removeCallbacksAndMessages(null);
        if (null != mRecordOp) {
            mRecordOp.removeOnRecordStateCallback(recordStateCallback);
            mRecordOp.destroy();
            mRecordOp = null;
        }
        if (null != mOpusManager) {
            mOpusManager.release();
            mOpusManager = null;
        }
    }
}
