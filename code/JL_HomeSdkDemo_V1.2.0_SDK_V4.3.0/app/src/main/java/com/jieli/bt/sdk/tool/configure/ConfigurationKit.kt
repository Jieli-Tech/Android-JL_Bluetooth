package com.jieli.bt.sdk.tool.configure

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.edit
import com.google.gson.JsonSyntaxException
import com.jieli.bt.sdk.data.ai.AiAuthMessage
import com.jieli.bt.sdk.data.constant.HomeConstant
import com.jieli.bt.sdk.data.translation.TranslationTestOption
import com.jieli.bt.sdk.tool.ai.doubao.basic.AIConfig
import com.jieli.bt.sdk.util.ViewUtil

/**
 * ConfigurationKit
 * @author zqjasonZhong
 * @since 2025/1/21
 * @email zhongzhuocheng@zh-jieli.com
 * @desc
 */
class ConfigurationKit private constructor(context: Context) {

    companion object {

        const val FORCE_UPDATE_RESOURCE_VERSION = 28

        private const val KEY_RESOURCE_VERSION = "resource_version"

        /// 翻译功能测试配置

        private const val KEY_TRANSLATION_DATA_TEST = "translation_data_test"
        private const val KEY_ENABLE_AUTO_SEND_DATA = "enable_auto_send_data"
        private const val KEY_AI_AUTH_MESSAGE = "ai_auth_message"

        /**
         * 通话录音模式是否输出立体声
         *
         * 默认为false, 会分别输出左右声道的WAV
         *
         * 若设置为true, 会输出立体声的WAV
         */
        private const val KEY_ENABLE_CALL_RECORD_OUTPUT_STEREO = "enable_call_record_output_stereo"

        /**
         * 是否保存翻译上下行原始音频(调试用)
         *
         * 默认为false, 开启后翻译过程中会把上下行的原始码流保存到本地
         */
        private const val KEY_SAVE_TRANSLATION_AUDIO = "save_translation_audio"

        /// 替换提示音测试配置

        private const val KEY_SAVE_TONE_FILE: String = "save_tone_file"


        @Volatile
        private var instance: ConfigurationKit? = null

        fun init(context: Context) {
            if (null == instance) {
                instance = ConfigurationKit(context)
            }
        }

        fun getInstance(): ConfigurationKit {
            if (null == instance) {
                throw RuntimeException("Please call 'init' method at first.")
            }
            return instance!!
        }
    }

    private val sp: SharedPreferences =
        context.getSharedPreferences("jl_home_sdk_test.sp", Context.MODE_PRIVATE)

    fun isNeedUpdateResource(dirName: String): Boolean {
        val version = sp.getInt(getResourceVersionKey(dirName), 0)
        if (version <= 0) return true
        return version < FORCE_UPDATE_RESOURCE_VERSION
    }

    fun updateResourceVersion(context: Context, dirName: String) {
        val appVersion = ViewUtil.getAppVersion(context)
        val key = getResourceVersionKey(dirName)
        sp.edit { putInt(key, appVersion) }
    }

    /**
     * 是否开启测试翻译数据
     *
     * 测试翻译数据会把耳机音频返回
     */
    fun isUseTranslationDataTest(): Boolean = sp.getBoolean(KEY_TRANSLATION_DATA_TEST, false)

    fun setUseTranslationDataTest(enable: Boolean) {
        sp.edit { putBoolean(KEY_TRANSLATION_DATA_TEST, enable) }
    }

    /**
     * 是否开启自动发送数据测试
     *
     * 自动发送数据，是指APP端根据发送音频数据来计算延时，自动发送数据，无需与固件交互。
     *
     * 默认是数据流控交互流程，APP端与DEVICE端交互缓存信息，进行流控发送数据。
     */
    fun isEnableAutoSendData(): Boolean = sp.getBoolean(KEY_ENABLE_AUTO_SEND_DATA, false)

    fun setEnableAutoSendData(enable: Boolean) {
        sp.edit { putBoolean(KEY_ENABLE_AUTO_SEND_DATA, enable) }
    }

    fun getAiAuthMessage(): AiAuthMessage? {
        val json = sp.getString(KEY_AI_AUTH_MESSAGE, "") ?: return null
        try {
            return AIConfig.gson.fromJson(json, AiAuthMessage::class.java)
        } catch (_: JsonSyntaxException) {

        }
        return null
    }

    fun updateAiAuthMessage(authMessage: AiAuthMessage) {
        sp.edit { putString(KEY_AI_AUTH_MESSAGE, authMessage.toString()) }
    }

    fun isNeedUpdateToneFile(context: Context): Boolean {
        val currentVersion: Int = getVersion(context)
        val version = sp.getInt(KEY_SAVE_TONE_FILE, 0)
        return version < currentVersion
    }

    fun updateUpdateToneFileVersion(context: Context) {
        val currentVersion: Int = getVersion(context)
        sp.edit().putInt(KEY_SAVE_TONE_FILE, currentVersion).apply()
    }

    private fun getResourceVersionKey(dirName: String): String =
        "${KEY_RESOURCE_VERSION}#${dirName}"

    fun getVersion(context: Context): Int {
        val pm = context.packageManager
        try {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageInfo(context.packageName, 0).longVersionCode.toInt()
            } else {
                pm.getPackageInfo(context.packageName, 0).versionCode
            }
        } catch (e: PackageManager.NameNotFoundException) {
            e.printStackTrace()
        }
        return 0
    }

    fun isEnableCallRecordOutputStereo(): Boolean =
        sp.getBoolean(KEY_ENABLE_CALL_RECORD_OUTPUT_STEREO, false)

    fun setEnableCallRecordOutputStereo(enable: Boolean) {
        sp.edit { putBoolean(KEY_ENABLE_CALL_RECORD_OUTPUT_STEREO, enable) }
    }

    /**
     * 是否保存翻译上下行原始音频
     *
     * 保存的音频落在 [HomeConstant.DIR_TRANSLATION_AUDIO] 目录，仅用于定位问题
     */
    fun isSaveTranslationAudio(): Boolean = sp.getBoolean(KEY_SAVE_TRANSLATION_AUDIO, false)

    fun setSaveTranslationAudio(enable: Boolean) {
        sp.edit { putBoolean(KEY_SAVE_TRANSLATION_AUDIO, enable) }
    }


    fun buildTranslationTestOption(): TranslationTestOption =
        TranslationTestOption(
            isUseTranslationDataTest(),
            isEnableAutoSendData(),
            isEnableCallRecordOutputStereo()
        )

}