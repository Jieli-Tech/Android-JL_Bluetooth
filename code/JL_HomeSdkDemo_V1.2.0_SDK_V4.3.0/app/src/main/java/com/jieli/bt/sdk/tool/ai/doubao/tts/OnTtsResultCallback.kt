package com.jieli.bt.sdk.tool.ai.doubao.tts

import com.jieli.bluetooth.bean.translation.AudioData
import com.jieli.bluetooth.bean.translation.TranslationResult

/**
 * OnTtsResultCallback
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @since 2026/10/20
 * @desc TTS 结果回调
 */
interface OnTtsResultCallback {

    /**
     * 合成开始
     */
    fun onStart()

    /**
     * 流式 TTS 音频包（边合成边编码，逐包上抛用于下发设备）
     *
     * @param result 翻译结果
     * @param audioData 编码后的音频数据包
     */
    fun onAudioData(result: TranslationResult, audioData: AudioData) {}

    /**
     * 合成结束
     *
     * @param result 翻译结果（translationTTSData 已置空，避免 SDK 再收到整块大包）
     * @param filePaths 生成的 WAV 文件路径
     */
    fun onStop(result: TranslationResult, filePaths: Array<String>?)

    /**
     * 合成失败
     */
    fun onError(result: TranslationResult, code: Int, message: String)
}
