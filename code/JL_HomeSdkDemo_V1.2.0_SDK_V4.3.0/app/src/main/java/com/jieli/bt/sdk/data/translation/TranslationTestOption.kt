package com.jieli.bt.sdk.data.translation

/**
 * TranslationTestOption
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/6/2 10:44
 * note: 翻译功能测试选项
 */
data class TranslationTestOption(
    /**
     * 是否测试翻译数据
     */
    var isTestTranslation: Boolean = false,
    /**
     * 是否开启自动发送音频数据模式
     */
    var isEnableAudioSendAudioDataMode: Boolean = false,
    /**
     * 是否开启通话模式下输出立体声
     */
    var isEnableCallRecordOutputStereo: Boolean = false
)
