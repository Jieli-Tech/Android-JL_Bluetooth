package com.jieli.btsmart.tool.ai.doubao.tts.model;

import android.text.TextUtils;

import androidx.annotation.NonNull;

import com.jieli.bluetooth.annotation.AudioType;
import com.jieli.bluetooth.bean.translation.AudioData;
import com.jieli.bluetooth.bean.translation.TranslationMode;
import com.jieli.bluetooth.bean.translation.TranslationResult;
import com.jieli.bluetooth.constant.Constants;
import com.jieli.bluetooth.utils.JL_Log;
import com.jieli.btsmart.data.model.translation.RoleInfo;
import com.jieli.btsmart.data.model.translation.ai_auth.AIAuthMessage;
import com.jieli.btsmart.data.model.translation.ai_auth.DoubaoTTSMessage;
import com.jieli.btsmart.tool.ai.doubao.basic.AiKeys;
import com.jieli.btsmart.tool.ai.doubao.translate.model.language.Language;
import com.jieli.btsmart.tool.ai.doubao.tts.OnTtsResultCallback;import com.jieli.btsmart.tool.configure.ConfigureKit;

import java.util.UUID;

/**
 * TtsTask
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc TTS任务
 * @since 2025/6/30
 */
public class TtsTask {

    /**
     * 中文/英文的音色(V1)
     */
    public static final String DEFAULT_VOICE_TYPE = "zh_female_cancan_mars_bigtts";
    /**
     * 日语的音色(V1)
     */
    public static final String JP_VOICE_TYPE = "multi_zh_male_youyoujunzi_moon_bigtts";
    /**
     * 其他语种的音色(V1)
     */
    public static final String OTHER_VOICE_TYPE = "multi_female_maomao_conversation_wvae_bigtts";

    /**
     * 中文/英文的音色(V3 seed-tts-2.0)
     */
    public static final String V3_DEFAULT_VOICE_TYPE = "zh_female_cancan_uranus_bigtts";
    /**
     * 日语的音色(V3 seed-tts-2.0)
     */
    public static final String V3_JP_VOICE_TYPE = "ja_female_bv522_uranus_bigtts";
    /**
     * 西班牙语的音色(V3 seed-tts-2.0)
     */
    public static final String V3_ES_VOICE_TYPE = "es_female_bv084_uranus_bigtts";
    /**
     * 印尼语的音色(V3 seed-tts-2.0)
     */
    public static final String V3_ID_VOICE_TYPE = "id_female_bv161_uranus_bigtts";
    /**
     * 巴葡语的音色(V3 seed-tts-2.0)
     */
    public static final String V3_PT_BR_VOICE_TYPE = "pt_female_bv173_uranus_bigtts";

    /**
     * 设备地址
     */
    @NonNull
    private final String mac;
    /**
     * 是否使用A2DP播报
     */
    private final boolean isUseA2DP;
    /**
     * 所属翻译会话ID
     * <p>
     * 新一轮开始后, 旧会话的TTS任务可以继续合成并入库, 但只记录、不播报/不下发设备。
     * </p>
     */
    private final long sessionId;
    /**
     * 角色信息
     */
    @NonNull
    private final RoleInfo roleInfo;
    /**
     * 翻译结果
     */
    @NonNull
    private final TranslationResult translationResult;
    /**
     * 当前翻译模式的音频类型(TranslationMode#getAudioType)
     * <p>
     * 文本翻译(提示语/键盘输入)没有输入音频可继承类型, 用该值决定TTS下发编码格式。
     * </p>
     */
    @AudioType
    private final int audioType;
    /**
     * 结果回调
     */
    private final OnTtsResultCallback callback;

    public TtsTask(@NonNull String mac, @NonNull RoleInfo roleInfo, boolean isUseA2DP, long sessionId,
                   @NonNull TranslationResult translationResult, @AudioType int audioType,
                   OnTtsResultCallback callback) {
        this.mac = mac;
        this.roleInfo = roleInfo;
        this.isUseA2DP = isUseA2DP;
        this.sessionId = sessionId;
        this.translationResult = translationResult;
        this.audioType = audioType;
        this.callback = callback;
    }

    @NonNull
    public String getMac() {
        return mac.replaceAll(":", "_");
    }

    public boolean isUseA2DP() {
        return isUseA2DP;
    }

    public long getSessionId() {
        return sessionId;
    }

    /**
     * 是否本地播报(A2DP或扬声器)
     */
    public boolean isLocalPlay() {
        return isUseA2DP || roleInfo.isUseSpeaker();
    }

    /**
     * 下发设备时的音频来源
     */
    public int getAudioSource() {
        final AudioData audioData = translationResult.getTranslationTTSData();
        if (null != audioData) return audioData.getSource();
        // 文本翻译没有输入音频可继承来源, 按模式取默认值:
        // 通话模式(含立体声)与面对面左右耳模式下TTS需要走上行, 其他模式固定为手机麦克风。
        // 注: 设备端只区分下行(通道1)与其他来源(通道0), 上行与手机麦克风播放效果一致,
        //    此处主要贴合业务语义; 左右耳模式还会由SDK用该来源做主从路由(上行=对侧耳机播报)。
        final int mode = roleInfo.getTranslationMode();
        if (mode == TranslationMode.MODE_CALL_TRANSLATION
                || mode == TranslationMode.MODE_CALL_TRANSLATION_WITH_STEREO
                || mode == TranslationMode.MODE_F2F_TRANSLATION_LEFT_AND_RIGHT_EAR) {
            //通话翻译（含提示语）统一走上行: 由设备注入通话, 让对端听到翻译后的语音
            return AudioData.SOURCE_E_SCO_UP_LINK;
        }
        return AudioData.SOURCE_PHONE_MIC;
    }

    /**
     * 是否为通话翻译提示语任务
     * <p>
     * 原文等于当前源语言的提示语文案时才算, 用于区分提示语与普通文本翻译。
     * </p>
     */
    public boolean isCallTranslationTips() {
        final int mode = roleInfo.getTranslationMode();
        if (mode != TranslationMode.MODE_CALL_TRANSLATION
                && mode != TranslationMode.MODE_CALL_TRANSLATION_WITH_STEREO) {
            return false;
        }
        final String tips = Language.getCallTranslationTips(translationResult.getSrcLanguage());
        return !TextUtils.isEmpty(tips) && TextUtils.equals(tips, translationResult.getNlpText());
    }

    /**
     * 下发设备时的音频类型(OPUS/JLA_V2)
     * <p>
     * 文本翻译(提示语/键盘输入)没有输入音频可继承类型, 使用 TranslationMode#getAudioType();
     * 通话翻译可能是JLA_V2也可能是OPUS, 不能按模式写死。
     * </p>
     */
    public int getAudioType() {
        final AudioData audioData = translationResult.getTranslationTTSData();
        return null == audioData ? audioType : audioData.getType();
    }

    @NonNull
    public RoleInfo getRoleInfo() {
        return roleInfo;
    }

    @NonNull
    public TranslationResult getTranslationResult() {
        return translationResult;
    }

    public OnTtsResultCallback getCallback() {
        return callback;
    }

    public String getVoiceType(String language) {
        return getVoiceType(language, false);
    }

    /**
     * 按语种获取音色
     *
     * @param language String 语种
     * @param isV3     boolean 是否V3协议
     * @return String 音色ID
     */
    public static String getVoiceType(String language, boolean isV3) {
        if (isV3) {
            if (TextUtils.isEmpty(language)) return V3_DEFAULT_VOICE_TYPE;
            if (language.equalsIgnoreCase(Language.LANG_JA)) {
                return V3_JP_VOICE_TYPE;
            } else if (language.equalsIgnoreCase(Language.LANG_ES)) {
                return V3_ES_VOICE_TYPE;
            } else if (language.equalsIgnoreCase(Language.LANG_ID)) {
                return V3_ID_VOICE_TYPE;
            } else if (language.equalsIgnoreCase(Language.LANG_PT_BR)) {
                return V3_PT_BR_VOICE_TYPE;
            }
            return V3_DEFAULT_VOICE_TYPE;
        }
        if (TextUtils.isEmpty(language)) return DEFAULT_VOICE_TYPE;
        if (language.equalsIgnoreCase(Language.LANG_JA)) {
            return JP_VOICE_TYPE;
        } else if (language.equalsIgnoreCase(Language.LANG_ES) || language.equalsIgnoreCase(Language.LANG_ID)
                || language.equalsIgnoreCase(Language.LANG_PT_BR)) {
            return OTHER_VOICE_TYPE;
        }
        return DEFAULT_VOICE_TYPE;
    }

    /**
     * 构建TTS请求
     * <p>
     * 有语音侧apiKey时走V3(seed-tts-2.0)，旧版二维码回退V1(appId/accessToken)。
     * </p>
     */
    public ITtsRequest buildTtsRequest(String language, String text) {
        if (TextUtils.isEmpty(text)) return null;
        final String apiKey = AiKeys.speech();
        if (!TextUtils.isEmpty(apiKey)) {
            return new TtsV3Request(new User(mac),
                    new RequestParams(text, getVoiceType(language, true)));
        }
        final AIAuthMessage authMessage = ConfigureKit.getInstance().getAIAuthMessage();
        final DoubaoTTSMessage ttsMessage = null == authMessage ? null : authMessage.getDoubaoTTSMessage();
        if (null == ttsMessage || !authMessage.isValid()) {
            String msg = null == ttsMessage ? "NO Doubao TTS Message" : "Auth Message is expired.";
            JL_Log.w(TtsTask.class.getSimpleName(), "buildTtsRequest", msg);
            return null;
        }
        String appId = ttsMessage.getAppId();
        if (TextUtils.isEmpty(appId)) return null;
        return new TtsRequest(new App(appId, ""),
                new User(mac), new Audio(getVoiceType(language, false)),
                new Request(UUID.randomUUID().toString(), text));
    }

    @Override
    public String toString() {
        return "TtsTask{" +
                "mac='" + mac + '\'' +
                ", isUseA2DP=" + isUseA2DP +
                ", translationResult=" + translationResult +
                ", callback=" + callback +
                '}';
    }
}
