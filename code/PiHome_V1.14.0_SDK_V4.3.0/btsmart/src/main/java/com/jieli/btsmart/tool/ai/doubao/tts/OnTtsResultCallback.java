package com.jieli.btsmart.tool.ai.doubao.tts;

import com.jieli.bluetooth.bean.translation.AudioData;
import com.jieli.bluetooth.bean.translation.TranslationResult;

/**
 * OnTtsResultCallback
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc TTS结果回调
 * @since 2025/6/30
 */
public interface OnTtsResultCallback {

    /**
     * 回调合成语音开始
     */
    void onStart();

    /**
     * 流式TTS音频包(边合成边编码, 逐包上抛用于下发设备)
     *
     * @param result    TranslationResult 翻译结果
     * @param audioData AudioData 编码后的音频数据包
     */
    default void onAudioData(TranslationResult result, AudioData audioData) {
    }

    /**
     * 回调合成语音结束
     *
     * @param result    TranslationResult 翻译结果
     * @param filePaths String[] 输出文件路径
     *                  <p>
     *                      String[0] --- 翻译文本WAV文件路径<br/>
     *                      String[1] --- 原始文本WAV文件路径
     *                      </p>
     */
    void onStop(TranslationResult result, String[] filePaths);

    /**
     * 回调合成语音失败
     *
     * @param result  TranslationResult 翻译结果
     * @param code    int 错误码
     * @param message String 错误描述
     */
    void onError(TranslationResult result, int code, String message);
}
