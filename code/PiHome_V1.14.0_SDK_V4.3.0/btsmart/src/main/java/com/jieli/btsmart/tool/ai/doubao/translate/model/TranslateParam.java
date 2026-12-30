package com.jieli.btsmart.tool.ai.doubao.translate.model;

import androidx.annotation.NonNull;

import com.jieli.btsmart.data.model.translation.RoleInfo;
import com.jieli.btsmart.data.model.translation.TranslationRecord;

import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * TranslationParam
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译参数
 * @since 2025/9/4
 */
public abstract class TranslateParam {

    /**
     * 翻译音频流方式
     */
    public static final int WAY_AUDIO_STREAM = 1;
    /**
     * 翻译文本方式
     */
    public static final int WAY_TEXT = 2;
    /**
     * 同声传译 AST v2.0 音频流方式
     */
    public static final int WAY_AST_AUDIO_STREAM = 3;
    /**
     * 内存记录ID基数
     * <p>
     * 实时翻译的记录先以内存ID上屏, 入库后由数据库回写真实主键。两者必须落在不同区间:
     * 数据库主键是递增的小整数, 若内存ID也从随机值开始自增, 就会在同一次会话里
     * 撞上其他记录的数据库ID, 界面按ID匹配时会把两条不同的记录当成同一条互相覆盖,
     * 表现为通话翻译界面与记录详情页(直接读数据库)内容不一致。
     * </p>
     */
    private static final int IN_MEMORY_ID_BASE = 100000000;
    /**
     * 内存记录ID自增器(进程内共享)
     * <p>
     * 通话翻译有两个角色, 各自持有一个TranslateParam; 按各自的recordId自增会让
     * 两个角色产出相同的内存记录ID, 同样会造成界面记录互相覆盖。
     * </p>
     */
    private static final AtomicInteger AUTO_INC_RECORD_ID = new AtomicInteger();

    /**
     * 设备地址
     */
    @NonNull
    private final String mac;
    /**
     * 角色信息
     */
    @NonNull
    private final RoleInfo roleInfo;
    /**
     * 是都记录ID自动增加
     */
    private final boolean isIdAutoInc;
    /**
     * 记录ID
     */
    private int recordId;
    /**
     * 翻译记录
     */
    private TranslationRecord translationRecord;
    /**
     * 已保存记录ID
     */
    private int saveRecordId = -1;
    /**
     * 已保存记录的最后更新时间
     * <p>
     * 面对面翻译里同一条记录会持续合并增长(记录ID不变), 只比对ID会把后续分句的更新全部拦掉;
     * 同时比对updateTime: 内容没变化才跳过, 内容增长时允许REPLACE更新。
     * </p>
     */
    private long saveRecordTime = -1;
    /**
     * 最近一次合并进记录尾部的原文分句
     * <p>
     * 用于合并幂等: 只有"同一分句被重复回调"才跳过append。
     * 不能用累积文本.endsWith(新分句)判断——"when"这类短句本身就是累积文本的后缀, 会被误判成重复。
     * </p>
     */
    private volatile String lastMergedSrcText = "";
    /**
     * 最近一次合并进记录尾部的译文分句
     */
    private volatile String lastMergedDestText = "";


    public TranslateParam(@NonNull String mac, @NonNull RoleInfo roleInfo, boolean isIdAutoInc, int recordId) {
        this.mac = mac;
        this.roleInfo = roleInfo;
        this.isIdAutoInc = isIdAutoInc;
        if (recordId < 0) {
            this.recordId = new Random().nextInt(256);
        } else {
            this.recordId = recordId;
        }
    }

    /**
     * 获取翻译方式
     *
     * @return int 翻译方式
     */
    public abstract int getTranslationWay();

    @NonNull
    public String getMac() {
        return mac;
    }

    @NonNull
    public RoleInfo getRoleInfo() {
        return roleInfo;
    }

    public boolean isIdAutoInc() {
        return isIdAutoInc;
    }

    public int getRecordId() {
        return recordId;
    }

    public int getNextRecordId() {
        if (!isIdAutoInc) return recordId;
        //全局自增 + 高位基数: 不同角色/不同翻译实例拿到的内存ID不会重复,
        //也不会与数据库主键(递增小整数)落在同一区间
        final int id = IN_MEMORY_ID_BASE + (AUTO_INC_RECORD_ID.incrementAndGet() & 0x0FFFFFFF);
        recordId = id;
        return id;
    }

    public TranslationRecord getTranslationRecord() {
        return translationRecord;
    }

    public void setTranslationRecord(TranslationRecord translationRecord) {
        this.translationRecord = translationRecord;
    }

    public int getSaveRecordId() {
        return saveRecordId;
    }

    public void setSaveRecordId(int saveRecordId) {
        this.saveRecordId = saveRecordId;
    }

    public long getSaveRecordTime() {
        return saveRecordTime;
    }

    public void setSaveRecordTime(long saveRecordTime) {
        this.saveRecordTime = saveRecordTime;
    }

    public String getLastMergedSrcText() {
        return lastMergedSrcText;
    }

    public void setLastMergedSrcText(String lastMergedSrcText) {
        this.lastMergedSrcText = null == lastMergedSrcText ? "" : lastMergedSrcText;
    }

    public String getLastMergedDestText() {
        return lastMergedDestText;
    }

    public void setLastMergedDestText(String lastMergedDestText) {
        this.lastMergedDestText = null == lastMergedDestText ? "" : lastMergedDestText;
    }

    public boolean isSaveRecord() {
        if (null == translationRecord) return false;
        return translationRecord.getId() == saveRecordId
                && translationRecord.getUpdateTime() == saveRecordTime;
    }

    @Override
    public String toString() {
        return "TranslationParam{" +
                "mac='" + mac + '\'' +
                ", roleInfo=" + roleInfo +
                ", translationWay=" + getTranslationWay() +
                ", isIdAutoInc=" + isIdAutoInc +
                ", recordId=" + recordId +
                ",\n translationRecord=" + translationRecord +
                ", saveRecordId=" + saveRecordId +
                '}';
    }
}
