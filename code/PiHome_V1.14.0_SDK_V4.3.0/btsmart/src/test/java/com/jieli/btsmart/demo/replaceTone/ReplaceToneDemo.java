package com.jieli.btsmart.demo.replaceTone;

import android.bluetooth.BluetoothDevice;

import androidx.annotation.NonNull;

import com.jieli.bluetooth.bean.base.BaseError;
import com.jieli.bluetooth.bean.tone.ToneBlockInfo;
import com.jieli.bluetooth.impl.rcsp.RCSPController;
import com.jieli.bluetooth.impl.rcsp.RcspOpImpl;
import com.jieli.bluetooth.impl.rcsp.tone.ReplaceToneOpImpl;
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback;
import com.jieli.bluetooth.interfaces.rcsp.tone.OnToneStateCallback;
import com.jieli.filebrowse.bean.SDCardBean;

import java.io.File;

/**
 * ReplaceToneDemo
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/4/7
 * note: 替换提示音示例
 */
public class ReplaceToneDemo {

    private ReplaceToneOpImpl replaceToneOp;


    public void init() {
        final RcspOpImpl rcspOp = RCSPController.getInstance().getRcspOp();

        // 初始化并单例化(推荐方式)
        replaceToneOp = ReplaceToneOpImpl.instance(rcspOp);

        // 初始化，默认设备为当前操作设备
//        replaceToneOp = new ReplaceToneOpImpl(rcspOp);

        // 初始化，设置指定的操作设备(必须已连接)
//        BluetoothDevice targetDevice = BluetoothUtil.getRemoteDevice("目标设备地址");
//        replaceToneOp = new ReplaceToneOpImpl(rcspOp, targetDevice);

        if (replaceToneOp.isSupportReplaceTone()) {
            //设备支持替换提示音功能， 初始化成功
        } else {
            //设备不支持替换提示音功能， 初始化失败
        }
    }

    public void requestToneBlockInfo() {
        if (null == replaceToneOp || !replaceToneOp.isSupportReplaceTone()) {
            System.out.println("[requestToneBlockInfo] >>> Features not supported.");
            return;
        }
        //请求提示音区域信息
        replaceToneOp.requestToneBlockInfo(new OnRcspActionCallback<ToneBlockInfo>() {
            @Override
            public void onSuccess(BluetoothDevice device, ToneBlockInfo message) {
                //回调提示音区域信
                message.getFileName(); //提示音区域名称
                message.getBlockSize(); //提示音区域大小
                message.getMaxNum();    //提示音最大个数
                message.getTones();     //提示音文件列表
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                //回调请求异常
                //error -- 错误信息
            }
        });
    }

    public void replaceTone(@NonNull File cfgFile, @NonNull SDCardBean cardBean) {
        if (null == replaceToneOp || !replaceToneOp.isSupportReplaceTone()) {
            System.out.println("[replaceTone] >>> Features not supported.");
            return;
        }
        if (replaceToneOp.isReplacing()) { //正在替换中
            System.out.println("[replaceTone] >>> It is working.");
            return;
        }
        //替换提示音文件
        //inFile -- CFG格式文件
        //SDCardBean -- 存储器信息 (当前设备暂不要求输入，可以填写随意填写，但是isOnline必须为true)
        //isReboot -- 是否立即重启
        //OnToneStateCallback -- 替换提示音事件回调
        replaceToneOp.replaceToneFile(cfgFile, cardBean, true, new OnToneStateCallback() {
            @Override
            public void onStart(String filePath) {
                //回调替换开始
            }

            @Override
            public void onProgress(int progress) {
                //回调替换进度
            }

            @Override
            public void onStop() {
                //回调替换结束
            }

            @Override
            public void onError(BaseError error) {
                //回调替换失败
                //error -- 错误信息
            }
        });
    }

    public void cancelReplace() {
        if (null == replaceToneOp || !replaceToneOp.isSupportReplaceTone()) {
            System.out.println("[cancelReplace] >>> Features not supported.");
            return;
        }
        if (!replaceToneOp.isReplacing()) { //不处于替换提示音流程
            System.out.println("[cancelReplace] >>>The device is not in the replacement prompt process..");
            return;
        }
        // 需要固件端支持，非必要，不调用
        replaceToneOp.cancelReplaceTone(new OnRcspActionCallback<Boolean>() {
            @Override
            public void onSuccess(BluetoothDevice device, Boolean message) {
                // 回调操作成功
                // OnToneStateCallback#onError 将会回调取消操作的结果
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                // 回调操作失败
                // device --- 设备对象
                // error --- 错误信息
            }
        });
    }

    public void release() {
        if (null == replaceToneOp) {
            System.out.println("[release] >>> replaceToneOp is null.");
            return;
        }
        //目前正在替换提示音，不能进行销毁对象操作
        replaceToneOp.destroy();
        replaceToneOp = null;
    }
}
