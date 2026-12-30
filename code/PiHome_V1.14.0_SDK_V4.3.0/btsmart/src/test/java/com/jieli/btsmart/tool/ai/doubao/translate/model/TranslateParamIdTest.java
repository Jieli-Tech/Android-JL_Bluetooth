package com.jieli.btsmart.tool.ai.doubao.translate.model;

import com.jieli.bluetooth.bean.translation.TranslationMode;
import com.jieli.bluetooth.constant.Constants;
import com.jieli.btsmart.data.model.translation.RoleInfo;
import com.jieli.btsmart.tool.ai.doubao.translate.model.request.Configuration;

import org.junit.Test;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * TranslateParamIdTest
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 内存记录ID回归测试(通话翻译界面记录被其他记录覆盖)
 * <p>
 * 复现日志: 通话翻译两个角色各自从随机值开始自增, 双方都会产出记录ID 16,
 * 后到的"Where are you?"以同一ID上屏, 把界面上的提示语记录覆盖掉,
 * 而数据库里两条记录分别存在, 导致通话翻译界面比记录详情页少一条且内容不同。
 * </p>
 * @since 2026/11/17
 */
public class TranslateParamIdTest {

    /**
     * 数据库自增主键是递增的小整数, 内存ID必须与它错开区间
     */
    private static final int DATABASE_ID_UPPER_BOUND = 1000000;

    @Test
    public void autoIncIdsAreUniqueAcrossParams() {
        final TranslateParam phone = newAstParam(RoleInfo.ROLE_PHONE, 13);
        final TranslateParam device = newAstParam(RoleInfo.ROLE_DEVICE, 14);
        final TranslateParam text = newTextParam(15);

        final Set<Integer> ids = new HashSet<>();
        for (TranslateParam param : new TranslateParam[]{phone, device, text}) {
            for (int i = 0; i < 20; i++) {
                assertTrue("内存记录ID不能重复", ids.add(param.getNextRecordId()));
            }
        }
    }

    @Test
    public void autoIncIdOutsideDatabaseIdRange() {
        final TranslateParam param = newAstParam(RoleInfo.ROLE_PHONE, 13);
        for (int i = 0; i < 20; i++) {
            assertTrue("内存记录ID不能落在数据库主键区间",
                    param.getNextRecordId() > DATABASE_ID_UPPER_BOUND);
        }
    }

    @Test
    public void fixedIdKeepsUnchanged() {
        final TranslateParam param = new TranslateAudioParam("E4:82:58:FA:1C:98",
                new RoleInfo(TranslationMode.MODE_FACE_TO_FACE_TRANSLATION, RoleInfo.ROLE_PHONE),
                false, 244,
                new Configuration("en", Collections.singletonList("zh")),
                Constants.AUDIO_TYPE_OPUS);
        for (int i = 0; i < 5; i++) {
            assertEquals("非自增模式必须返回固定记录ID", 244, param.getNextRecordId());
        }
    }

    private static TranslateParam newAstParam(int role, int recordId) {
        return new TranslateAstAudioParam("E4:82:58:FA:1C:98",
                new RoleInfo(TranslationMode.MODE_CALL_TRANSLATION, role),
                true, recordId,
                new Configuration("zh", Collections.singletonList("en")),
                Constants.AUDIO_TYPE_JLA_V2);
    }

    private static TranslateParam newTextParam(int recordId) {
        return new TranslateTextParam("E4:82:58:FA:1C:98",
                new RoleInfo(TranslationMode.MODE_CALL_TRANSLATION, RoleInfo.ROLE_PHONE),
                recordId, "zh", "en", Collections.singletonList("你好"));
    }
}
