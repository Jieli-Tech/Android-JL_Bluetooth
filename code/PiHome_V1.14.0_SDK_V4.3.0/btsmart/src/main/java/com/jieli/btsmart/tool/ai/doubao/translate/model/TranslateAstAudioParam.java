package com.jieli.btsmart.tool.ai.doubao.translate.model;

import androidx.annotation.NonNull;

import com.jieli.bluetooth.annotation.AudioType;
import com.jieli.btsmart.data.model.translation.RoleInfo;
import com.jieli.btsmart.tool.ai.doubao.translate.model.request.Configuration;

/**
 * TranslateAstAudioParam
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 同声传译 AST v2.0 音频流参数(S2T字幕 -> 复用现有TTS/记录管线)
 * @since 2026/10/29
 */
public class TranslateAstAudioParam extends TranslateParam {

    /**
     * 配置信息
     */
    @NonNull
    private final Configuration configuration;
    /**
     * 音频类型
     */
    @AudioType
    private final int audioType;

    public TranslateAstAudioParam(@NonNull String mac, @NonNull RoleInfo roleInfo,
                                  @NonNull Configuration configuration, @AudioType int audioType) {
        this(mac, roleInfo, true, 0, configuration, audioType);
    }

    public TranslateAstAudioParam(@NonNull String mac, @NonNull RoleInfo roleInfo, boolean isIdAutoInc, int recordId,
                                  @NonNull Configuration configuration, @AudioType int audioType) {
        super(mac, roleInfo, isIdAutoInc, recordId);
        this.configuration = configuration;
        this.audioType = audioType;
    }

    @Override
    public int getTranslationWay() {
        return WAY_AST_AUDIO_STREAM;
    }

    @NonNull
    public Configuration getConfiguration() {
        return configuration;
    }

    @AudioType
    public int getAudioType() {
        return audioType;
    }

    @Override
    public String toString() {
        return "TranslateAstAudioParam{" +
                "mac='" + getMac() + '\'' +
                ", roleInfo=" + getRoleInfo() +
                ", isIdAutoInc=" + isIdAutoInc() +
                ", configuration=" + configuration +
                ", audioType=" + audioType +
                '}';
    }
}
