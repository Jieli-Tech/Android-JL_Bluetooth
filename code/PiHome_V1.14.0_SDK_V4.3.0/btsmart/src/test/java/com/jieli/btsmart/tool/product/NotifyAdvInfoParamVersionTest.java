package com.jieli.btsmart.tool.product;

import com.jieli.bluetooth.bean.BleScanMessage;
import com.jieli.bluetooth.bean.parameter.NotifyAdvInfoParam;
import com.jieli.bluetooth.constant.ProductAction;
import com.jieli.btsmart.constant.SConstant;
import com.jieli.btsmart.util.UIHelper;
import com.jieli.jl_http.bean.ProductModel;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * NotifyAdvInfoParamVersionTest
 *
 * @author zqjasonZhong
 * @desc 设备通知命令(0xC2)版本号解析与离线弹窗图标场景回归测试
 * <p>
 * 复现日志: 20261120092046.541 RX C2 帧
 * FE DC BA 80 C2 00 13 18 05 D6 00 4D 00 E2 23 04 62 7B 35 C8 27 02 46 00 00 07 EF
 * <p>
 * 广播包 version=3(挂脖耳机), 但 NotifyAdvInfoParam.parseData 误写成 version = version & 0x0F,
 * 解析结果恒为 0, 导致 DevicePopDialogView 把挂脖耳机当成普通 TWS,
 * 离线时渲染左耳、右耳、充电仓三个位置, 右耳与充电仓回落默认图。
 * </p>
 */
public class NotifyAdvInfoParamVersionTest {

    /**
     * 日志 20261120092046.541 中 C2 命令的参数区(19 字节)
     */
    private static final String LOG_PAYLOAD = "05D6004D00E22304627B35C8270246000007";

    @Test
    public void parseLogPayload_shouldKeepNeckHeadsetVersion() {
        NotifyAdvInfoParam param = new NotifyAdvInfoParam();
        int size = param.parseData(hexStringToBytes(LOG_PAYLOAD));

        assertEquals(LOG_PAYLOAD.length() / 2, size);
        assertEquals(1494, param.getVid());
        assertEquals(77, param.getUid());
        assertEquals(226, param.getPid());
        assertEquals(2, param.getDeviceType());
        //低4位是协议版本, 修复前这里是 0
        assertEquals(SConstant.ADV_INFO_VERSION_NECK_HEADSET, param.getVersion());
        assertEquals("04:62:7B:35:C8:27", param.getEdrAddr());
        assertEquals(70, param.getLeftDeviceQuantity());
        assertEquals(0, param.getRightDeviceQuantity());
        assertEquals(0, param.getChargingBinQuantity());
    }

    @Test
    public void offlineDialog_shouldOnlyShowLeftDeviceScene() {
        NotifyAdvInfoParam param = new NotifyAdvInfoParam();
        param.parseData(hexStringToBytes(LOG_PAYLOAD));
        BleScanMessage message = UIHelper.convertBleScanMsgFromNotifyADVInfo(param);

        //离线: 经典蓝牙未连接, 不满足 DevicePopDialogView.refreshContent 的 showQuantity 条件
        message.setAction(ProductAction.DEVICE_ACTION_UNCONNECTED);

        assertEquals(1, collectScenes(message).size());
        assertEquals(ProductModel.MODEL_DEVICE_LEFT_IDLE.getValue(), collectScenes(message).get(0));
    }

    @Test
    public void offlineDialog_oldVersionZeroWouldShowThreeScenes() {
        NotifyAdvInfoParam param = new NotifyAdvInfoParam();
        param.parseData(hexStringToBytes(LOG_PAYLOAD));
        BleScanMessage message = UIHelper.convertBleScanMsgFromNotifyADVInfo(param);
        message.setAction(ProductAction.DEVICE_ACTION_UNCONNECTED);
        //模拟修复前的解析结果, 用于说明症状来源
        message.setVersion(0);

        assertEquals(3, collectScenes(message).size());
        assertTrue(collectScenes(message).contains(ProductModel.MODEL_DEVICE_RIGHT_IDLE.getValue()));
        assertTrue(collectScenes(message).contains(ProductModel.MODEL_DEVICE_CHARGING_BIN_IDLE.getValue()));
    }

    /**
     * 复刻 DevicePopDialogView.refreshContent 在离线(showQuantity == false)时的场景选择
     *
     * @param message 设备扫描信息
     * @return 需要请求产品设计图的场景列表
     */
    private List<String> collectScenes(BleScanMessage message) {
        List<String> scenes = new ArrayList<>();
        //与 DevicePopDialogView.java:220-221 保持一致
        boolean isHeadset = UIHelper.isHeadsetByDeviceType(message.getDeviceType());
        isHeadset = isHeadset && message.getVersion() != SConstant.ADV_INFO_VERSION_NECK_HEADSET;
        //离线时 action 为 DEVICE_ACTION_UNCONNECTED, showQuantity 恒为 false
        boolean showQuantity = false;
        assertFalse(showQuantity);
        if (isHeadset) {
            //DevicePopDialogView.java:279-283
            scenes.add(ProductModel.MODEL_DEVICE_LEFT_IDLE.getValue());
            scenes.add(ProductModel.MODEL_DEVICE_RIGHT_IDLE.getValue());
            scenes.add(ProductModel.MODEL_DEVICE_CHARGING_BIN_IDLE.getValue());
        } else {
            //DevicePopDialogView.java:274
            scenes.add(ProductModel.MODEL_DEVICE_LEFT_IDLE.getValue());
        }
        return scenes;
    }

    private byte[] hexStringToBytes(String hex) {
        int len = hex.length() / 2;
        byte[] data = new byte[len];
        for (int i = 0; i < len; i++) {
            data[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return data;
    }
}
