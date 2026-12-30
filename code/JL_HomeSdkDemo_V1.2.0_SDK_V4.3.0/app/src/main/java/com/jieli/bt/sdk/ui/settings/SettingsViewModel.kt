package com.jieli.bt.sdk.ui.settings

import androidx.lifecycle.ViewModel
import com.jieli.bt.sdk.tool.configure.ConfigurationKit

/**
 * @author zqjasonZhong
 * @since 2024/12/27
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 设置页面逻辑实现
 */
class SettingsViewModel : ViewModel() {
    private val configurationKit = ConfigurationKit.getInstance()


    fun isUseTranslationDataTest(): Boolean = configurationKit.isUseTranslationDataTest()

    fun setEnableTranslationDataTest(enable: Boolean) =
        configurationKit.setUseTranslationDataTest(enable)

    fun isEnableAutoSendData(): Boolean = configurationKit.isEnableAutoSendData()

    fun setEnableAutoSendData(enable: Boolean) {
        configurationKit.setEnableAutoSendData(enable)
    }

    fun isEnableCallRecordOutputStereo(): Boolean {
        return configurationKit.isEnableCallRecordOutputStereo()
    }

    fun setEnableCallRecordOutputStereo(enable: Boolean) {
        configurationKit.setEnableCallRecordOutputStereo(enable)
    }

    fun isSaveTranslationAudio(): Boolean = configurationKit.isSaveTranslationAudio()

    fun setSaveTranslationAudio(enable: Boolean) {
        configurationKit.setSaveTranslationAudio(enable)
    }

}