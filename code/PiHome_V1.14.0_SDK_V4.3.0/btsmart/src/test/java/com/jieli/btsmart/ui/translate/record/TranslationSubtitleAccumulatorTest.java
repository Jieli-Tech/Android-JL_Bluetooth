package com.jieli.btsmart.ui.translate.record;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * TranslationSubtitleAccumulatorTest
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 同声传译字幕重复显示的回归测试
 * <p>
 * 复现日志: D:\logcat\20261124\同声传译字幕重复显示.txt
 * 第一轮会话的回调序列中, "晴天也罢，"上屏后, "晴天也罢， 都是人生的一部分。"是同一记录的
 * 合并回调(只携带当前记录的文本)。旧实现用会话全量文本做前缀判断, 匹配失败,
 * 会把整条记录再追加一遍, 界面上同一句重复显示。
 * </p>
 * @since 2026/11/24
 */
public class TranslationSubtitleAccumulatorTest {

    /**
     * 第一轮会话的原文回调序列(按日志顺序, 已去掉不上屏的 postTtsFiles 回调)
     */
    private static final String[] SESSION1_SRC_CALLBACKS = {
            "一二三四五六七八九。",
            "晴天也罢，",
            "晴天也罢， 都是人生的一部分。",
            "晴天也罢， 都是人生的一部分。 不必焦急，",
            "按照自己的节奏继续前行，",
            "按照自己的节奏继续前行， 保持内心从容，",
            "珍惜眼前细碎的幸福。",
            "风雨也好，",
            "风雨也好， 晴天也罢，",
            "风雨也好， 晴天也罢， 都是人生的一部分。",
            "风雨也好， 晴天也罢， 都是人生的一部分。 不必焦急，",
            "风雨也好， 晴天也罢， 都是人生的一部分。 不必焦急， 按照自己的节奏",
            "风雨也好， 晴天也罢， 都是人生的一部分。 不必焦急， 按照自己的节奏 继续前行，",
            "风雨也好， 晴天也罢， 都是人生的一部分。 不必焦急， 按照自己的节奏 继续前行， 保持内心从容，"
    };

    /**
     * 第一轮会话的译文回调序列(按日志顺序)
     */
    private static final String[] SESSION1_DEST_CALLBACKS = {
            "One, two, three, four, five, six, seven, eight, nine. ",
            "Whether it's sunny, ",
            "Whether it's sunny, it's all part of life. ",
            "Whether it's sunny, it's all part of life. There's no need to rush; ",
            "just keep moving forward at your own pace, ",
            "just keep moving forward at your own pace, stay calm inside, ",
            "and cherish the small happinesses right in front of you. ",
            "Whether it's wind and rain, ",
            "Whether it's wind and rain, or sunny days, ",
            "Whether it's wind and rain, or sunny days, they are all part of life. ",
            "Whether it's wind and rain, or sunny days, they are all part of life. There's no need to rush; ",
            "Whether it's wind and rain, or sunny days, they are all part of life. There's no need to rush; follow your own pace ",
            "Whether it's wind and rain, or sunny days, they are all part of life. There's no need to rush; follow your own pace and keep moving forward. ",
            "Whether it's wind and rain, or sunny days, they are all part of life. There's no need to rush; follow your own pace and keep moving forward. Stay calm inside, "
    };

    @Test
    public void session1SubtitleMustNotRepeat() {
        final TranslationSubtitleAccumulator srcAccumulator = new TranslationSubtitleAccumulator();
        final TranslationSubtitleAccumulator destAccumulator = new TranslationSubtitleAccumulator();

        assertEquals(14, SESSION1_SRC_CALLBACKS.length);
        assertEquals(14, SESSION1_DEST_CALLBACKS.length);
        for (int i = 0; i < SESSION1_SRC_CALLBACKS.length; i++) {
            srcAccumulator.append(SESSION1_SRC_CALLBACKS[i]);
            destAccumulator.append(SESSION1_DEST_CALLBACKS[i]);
            switch (i) {
                case 0:
                    assertEquals("一二三四五六七八九。", srcAccumulator.getText());
                    break;
                case 2:
                    //"晴天也罢，"已经上屏, 合并回调不能再追加一次
                    assertEquals("一二三四五六七八九。晴天也罢， 都是人生的一部分。",
                            srcAccumulator.getText());
                    assertEquals("One, two, three, four, five, six, seven, eight, nine. " +
                            "Whether it's sunny, it's all part of life. ", destAccumulator.getText());
                    break;
                case 3:
                    assertEquals("一二三四五六七八九。晴天也罢， 都是人生的一部分。 不必焦急，",
                            srcAccumulator.getText());
                    break;
                case 8:
                    //新记录"按照自己的节奏继续前行，"上屏后再合并, 上一句不能重复
                    assertEquals("一二三四五六七八九。晴天也罢， 都是人生的一部分。 不必焦急，" +
                                    "按照自己的节奏继续前行， 保持内心从容，珍惜眼前细碎的幸福。" +
                                    "风雨也好， 晴天也罢，",
                            srcAccumulator.getText());
                    break;
                default:
                    break;
            }
        }

        assertEquals("一二三四五六七八九。" +
                        "晴天也罢， 都是人生的一部分。 不必焦急，" +
                        "按照自己的节奏继续前行， 保持内心从容，" +
                        "珍惜眼前细碎的幸福。" +
                        "风雨也好， 晴天也罢， 都是人生的一部分。 不必焦急， 按照自己的节奏 继续前行， 保持内心从容，",
                srcAccumulator.getText());
        assertEquals("One, two, three, four, five, six, seven, eight, nine. " +
                        "Whether it's sunny, it's all part of life. There's no need to rush; " +
                        "just keep moving forward at your own pace, stay calm inside, " +
                        "and cherish the small happinesses right in front of you. " +
                        "Whether it's wind and rain, or sunny days, they are all part of life. " +
                        "There's no need to rush; follow your own pace and keep moving forward. Stay calm inside, ",
                destAccumulator.getText());
    }

    @Test
    public void repeatCallbackMustNotGrow() {
        final TranslationSubtitleAccumulator accumulator = new TranslationSubtitleAccumulator();
        accumulator.append("晴天也罢，");
        accumulator.append("晴天也罢， 都是人生的一部分。");

        final String shown = accumulator.getText();
        accumulator.append("晴天也罢， 都是人生的一部分。");

        assertEquals(shown, accumulator.getText());
    }

    @Test
    public void emptyOrNullTextMustNotChange() {
        final TranslationSubtitleAccumulator accumulator = new TranslationSubtitleAccumulator();
        accumulator.append("晴天也罢，");
        final String shown = accumulator.getText();

        accumulator.append("");
        accumulator.append(null);

        assertEquals(shown, accumulator.getText());
    }
}
