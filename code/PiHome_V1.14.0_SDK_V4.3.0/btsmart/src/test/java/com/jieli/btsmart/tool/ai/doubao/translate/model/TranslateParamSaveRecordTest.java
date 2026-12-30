package com.jieli.btsmart.tool.ai.doubao.translate.model;

import com.jieli.bluetooth.bean.translation.TranslationMode;
import com.jieli.bluetooth.constant.Constants;
import com.jieli.btsmart.data.model.translation.RoleInfo;
import com.jieli.btsmart.data.model.translation.TranslationRecord;
import com.jieli.btsmart.tool.ai.doubao.translate.model.request.Configuration;

import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * TranslateParamSaveRecordTest
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译记录落库幂等判断回归测试
 * <p>
 * 面对面翻译里同一条记录会持续合并增长(记录ID不变), 旧实现只比对ID,
 * 首次保存后所有后续分句都不会再落库, 历史记录因此缺少最后一句。
 * </p>
 * @since 2026/10/29
 */
public class TranslateParamSaveRecordTest {

    @Test
    public void growingRecordMustBeSavedAgain() {
        final TranslateParam param = new TranslateAudioParam("E4:82:58:FA:1C:98",
                new RoleInfo(TranslationMode.MODE_FACE_TO_FACE_TRANSLATION, RoleInfo.ROLE_PHONE),
                false, 244,
                new Configuration("en", Collections.singletonList("zh")),
                Constants.AUDIO_TYPE_OPUS);
        final TranslationRecord record = new TranslationRecord();
        record.setId(244);
        record.setSrcText("vehicle where French well when");
        record.setDestText("车辆 在哪里 法国 以及何时");
        record.setUpdateTime(1000L);
        param.setTranslationRecord(record);
        param.setSaveRecordId(record.getId());
        param.setSaveRecordTime(record.getUpdateTime());

        assertTrue("内容未变化时应跳过重复保存", param.isSaveRecord());

        // 合并了新分句: 记录ID不变, updateTime刷新
        record.setUpdateTime(2000L);

        assertFalse("记录内容增长后必须允许再次落库", param.isSaveRecord());
    }
}
