package com.jieli.btsmart.demo.bluetooth;

import android.bluetooth.BluetoothDevice;
import android.os.Build;

import com.jieli.bluetooth.constant.BluetoothConstant;
import com.jieli.bluetooth.constant.ErrorCode;
import com.jieli.bluetooth.impl.rcsp.RCSPController;
import com.jieli.bluetooth.interfaces.bluetooth.IBluetoothOperation;
import com.jieli.btsmart.util.HarmonyUtils;

/**
 * HarmonyConnectDemo
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/10/28
 * note: 纯血鸿蒙系统GATT Over BR/EDR适配示例
 */
public class HarmonyConnectDemo {

    /**
     * 连接设备
     *
     * @param device        目标设备
     * @param advertisedWay 广播信息或历史记录中记录的连接方式
     */
    public void connectDevice(BluetoothDevice device, int advertisedWay) {
        if (null == device) return;
        final IBluetoothOperation btOp = RCSPController.getInstance().getBtOperation();
        if (null == btOp) return;
        int way = getConnectWay(advertisedWay);
        int ret = btOp.connectBtDevice(device, way);
        if (ret != ErrorCode.ERR_NONE) {
            System.out.println("[connectDevice] >>> Connect failed, ret : " + ret
                    + ", way : " + BluetoothConstant.printProtocolType(way));
        }
    }

    /**
     * 根据系统类型修正连接方式
     * <p>
     * 纯血鸿蒙系统5.0~6.0不支持GATT Over BR/EDR，7.0及以上才支持；
     * 由于系统版本号难以准确判断，统一改为SPP连接。
     * </p>
     */
    public int getConnectWay(int advertisedWay) {
        int way = advertisedWay;
        boolean isHarmonyOSNext = HarmonyUtils.isHarmonyOSNext();
        //Android 9.0及以下系统也存在GATT Over BR/EDR连接失败的问题
        boolean isAndroid9System = Build.VERSION.SDK_INT <= Build.VERSION_CODES.P;
        System.out.println("[getConnectWay] >>> isHarmonyOSNext : " + isHarmonyOSNext
                + ", isAndroid9System : " + isAndroid9System);
        if (way == BluetoothConstant.PROTOCOL_TYPE_GATT_OVER_BR_EDR
                && (isHarmonyOSNext || isAndroid9System)) {
            //纯血鸿蒙暂不支持GATT Over BR/EDR，统一改为SPP方式连接
            way = BluetoothConstant.PROTOCOL_TYPE_SPP;
        }
        return way;
    }
}
