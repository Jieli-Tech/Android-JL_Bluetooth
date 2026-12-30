package com.jieli.btsmart.tool.ai.doubao.translate;

import com.jieli.bluetooth.bean.translation.TranslationMode;
import com.jieli.bluetooth.constant.Constants;
import com.jieli.btsmart.data.model.translation.RoleInfo;
import com.jieli.btsmart.data.model.translation.TranslationRecord;
import com.jieli.btsmart.tool.ai.doubao.translate.model.TranslateAstAudioParam;
import com.jieli.btsmart.tool.ai.doubao.translate.model.TranslateAudioParam;
import com.jieli.btsmart.tool.ai.doubao.translate.model.TranslateParam;
import com.jieli.btsmart.tool.ai.doubao.translate.model.request.Configuration;

import org.junit.Test;

import java.lang.reflect.Method;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * MachineTranslationMergeTest
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译记录合并回归测试(面对面翻译页面文本被短句覆盖的问题)
 * <p>
 * 复现日志: 累积原文 "vehicle where French well when" 的下一个分句是 "when",
 * 旧实现用 cacheText.endsWith(newText) 判重, 会把 "when" 误判成重复回调,
 * 并且合并结果沿用了只含新分句的 record, 导致整条记录被截成 "when"。
 * </p>
 * @since 2026/10/29
 */
public class MachineTranslationMergeTest {

    @Test
    public void suffixSentenceMustNotOverwriteAccumulatedText() throws Exception {
        final TranslateParam param = newParam();
        param.setLastMergedSrcText("well when");
        param.setLastMergedDestText("以及何时");
        final TranslationRecord cache = record("vehicle where French well when", "车辆 在哪里 法国 以及何时");
        final TranslationRecord next = record("when", "抵达");

        final TranslationRecord merged = merge(param, cache, next, false);

        assertEquals("vehicle where French well when when", merged.getSrcText());
        assertEquals("车辆 在哪里 法国 以及何时 抵达", merged.getDestText());
    }

    @Test
    public void duplicateSegmentKeepsFullText() throws Exception {
        final TranslateParam param = newParam();
        param.setLastMergedSrcText("b");
        param.setLastMergedDestText("乙");
        final TranslationRecord cache = record("a b", "甲 乙");
        final TranslationRecord duplicate = record("b", "乙");

        final TranslationRecord merged = merge(param, cache, duplicate, false);

        assertEquals("重复回调不能把记录截断成最后一个分句", "a b", merged.getSrcText());
        assertEquals("甲 乙", merged.getDestText());
    }

    @Test
    public void normalSegmentAppends() throws Exception {
        final TranslateParam param = newParam();
        param.setLastMergedSrcText("a");
        param.setLastMergedDestText("甲");

        final TranslationRecord merged = merge(param, record("a", "甲"), record("b", "乙"), false);

        assertEquals("a b", merged.getSrcText());
        assertEquals("甲 乙", merged.getDestText());
    }

    @Test
    public void shortGapSegmentsMerge() throws Exception {
        final TranslationRecord cache = record("我在珠海格力科技。", "I am at Zhuhai Gree Technology.");
        cache.setUpdateTime(1000L);
        final TranslationRecord next = record("股份有限公司，", "Co., Ltd.");
        next.setUpdateTime(2900L); //间隔1900ms, 阈值2000ms

        assertTrue(canMergeByShortGap(cache, next));
    }

    @Test
    public void longGapStartsNewRecord() throws Exception {
        final TranslationRecord cache = record("我在珠海格力科技。", "I am at Zhuhai Gree Technology.");
        cache.setUpdateTime(1000L);
        final TranslationRecord next = record("好的。", "Okay.");
        next.setUpdateTime(3201L); //间隔2201ms, 超过阈值

        assertFalse(canMergeByShortGap(cache, next));
    }

    @Test
    public void autoIncMergeKeepsCacheRecordId() throws Exception {
        final TranslationRecord cache = record("a", "甲");
        cache.setId(383);
        final TranslationRecord next = record("b", "乙");
        next.setId(225);

        final TranslationRecord merged = merge(newAstParam(), cache, next, false);

        assertEquals("合并后必须沿用原记录ID, 否则保存会REPLACE出新行", 383, merged.getId());
        assertEquals("a b", merged.getSrcText());
    }

    @Test
    public void autoIncSameDestAppendsBothSentences() throws Exception {
        final TranslateParam param = newAstParam();
        param.setLastMergedSrcText("Hello, ");
        param.setLastMergedDestText("你好，");

        final TranslationRecord merged = merge(param,
                record("Hello, ", "你好，"), record("hello, ", "你好，"), false);

        assertEquals("相邻两句译文相同也要完整拼接", "Hello, hello, ", merged.getSrcText());
        assertEquals("你好， 你好，", merged.getDestText());
    }

    @Test
    public void autoIncRepeatCallbackKeepsText() throws Exception {
        final TranslateParam param = newAstParam();
        param.setLastMergedSrcText("谢谢，");
        param.setLastMergedDestText("Thank you, ");

        final TranslationRecord merged = mergeRepeat(param,
                record("谢谢，", "Thank you, "), record("谢谢，", "Thank you, "));

        assertEquals("同一条结果的重复回调不能重复追加", "谢谢，", merged.getSrcText());
        assertEquals("Thank you, ", merged.getDestText());
    }

    private static TranslationRecord mergeRepeat(TranslateParam param, TranslationRecord cache,
                                                 TranslationRecord next) throws Exception {
        final Method method = MachineTranslation.class.getDeclaredMethod("mergeTranslationRecord",
                TranslateParam.class, TranslationRecord.class, TranslationRecord.class,
                boolean.class, boolean.class);
        method.setAccessible(true);
        return (TranslationRecord) method.invoke(new MachineTranslation(), param, cache, next, false, true);
    }

    private static boolean canMergeByShortGap(TranslationRecord cache, TranslationRecord next) throws Exception {
        final Method method = MachineTranslation.class.getDeclaredMethod("canMergeByShortGap",
                TranslationRecord.class, TranslationRecord.class);
        method.setAccessible(true);
        return (boolean) method.invoke(new MachineTranslation(), cache, next);
    }

    private static TranslateParam newAstParam() {
        return new TranslateAstAudioParam("E4:82:58:FA:1C:98",
                new RoleInfo(TranslationMode.MODE_CALL_TRANSLATION_WITH_STEREO, RoleInfo.ROLE_PHONE),
                true, 244,
                new Configuration("zh", Collections.singletonList("en")),
                Constants.AUDIO_TYPE_OPUS);
    }

    private static TranslateParam newParam() {
        return new TranslateAudioParam("E4:82:58:FA:1C:98",
                new RoleInfo(TranslationMode.MODE_FACE_TO_FACE_TRANSLATION, RoleInfo.ROLE_PHONE),
                false, 244,
                new Configuration("en", Collections.singletonList("zh")),
                Constants.AUDIO_TYPE_OPUS);
    }

    private static TranslationRecord record(String srcText, String destText) {
        final TranslationRecord record = new TranslationRecord();
        record.setId(244);
        record.setMac("E4:82:58:FA:1C:98");
        record.setSessionId(3);
        record.setRole(RoleInfo.ROLE_DEVICE);
        record.setSrcText(srcText);
        record.setSrcLanguage("en");
        record.setDestText(destText);
        record.setDestLanguage("zh");
        record.setUpdateTime(1L);
        return record;
    }

    private static TranslationRecord merge(TranslateParam param, TranslationRecord cache,
                                           TranslationRecord next, boolean isMergeAudio) throws Exception {
        final Method method = MachineTranslation.class.getDeclaredMethod("mergeTranslationRecord",
                TranslateParam.class, TranslationRecord.class, TranslationRecord.class, boolean.class);
        method.setAccessible(true);
        return (TranslationRecord) method.invoke(new MachineTranslation(), param, cache, next, isMergeAudio);
    }
}
