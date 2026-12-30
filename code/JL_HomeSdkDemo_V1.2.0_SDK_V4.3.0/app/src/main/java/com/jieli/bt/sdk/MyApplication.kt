package com.jieli.bt.sdk

import android.app.Application
import android.content.Context
import com.jieli.bluetooth.bean.BluetoothOption
import com.jieli.bluetooth.constant.BluetoothConstant
import com.jieli.bluetooth.impl.rcsp.RCSPController
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.feature.StreamingFeature
import com.jieli.bt.sdk.tool.configure.ConfigurationKit
import com.jieli.bt.sdk.ui.base.GlobalCoroutineScope

/**
 * MyApplication
 * @author zqjasonZhong
 * @since 2024/12/27
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 应用入口
 */
class MyApplication : Application() {

    companion object {
        lateinit var application: MyApplication
            private set
    }

    /**
     * 是否禁止请求电池优化-白名单
     */
    var isBanIgnoreBatteryOptimizations = false

    override fun onCreate() {
        super.onCreate()
        application = this

        initLog(this)
        ConfigurationKit.init(this)
        initBluetoothCore(this)
    }

    override fun onTerminate() {
        GlobalCoroutineScope.cancelAll()
        super.onTerminate()
    }

    /**
     * 初始化打印日志
     */
    private fun initLog(context: Context) {
        val isLog = BuildConfig.DEBUG
        JL_Log.configureLog(context, isLog, isLog)
    }

    /**
     * 初始化蓝牙库
     */
    private fun initBluetoothCore(context: Context) {
        val option = BluetoothOption.createDefaultOption().also {
            it.isUseMultiDevice = true
            it.isSkipNoNameDev = false
        }
        // 流媒体数据使用的 BLE 特征值与独立 SPP 通道（关闭流媒体时为空实现）
        StreamingFeature.registerBluetoothOption(option)
        // 优先协商2M PHY提升流媒体吞吐，设备不支持时自动回退1M
        option.bleConnectParam.preferredPhy =
            BluetoothConstant.PHY_LE_1M_MASK or BluetoothConstant.PHY_LE_2M_MASK
        RCSPController.init(context, option)
    }
}