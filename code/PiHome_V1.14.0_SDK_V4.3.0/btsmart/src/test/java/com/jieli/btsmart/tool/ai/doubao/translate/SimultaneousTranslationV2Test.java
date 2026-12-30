package com.jieli.btsmart.tool.ai.doubao.translate;

import androidx.annotation.NonNull;

import com.jieli.bluetooth.constant.ErrorCode;

import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * SimultaneousTranslationV2Test
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc AST v2握手看门狗回归测试
 * <p>
 * 覆盖"连接已建立但迟迟收不到SessionStarted"的场景: 必须上报网络错误并收尾,
 * 否则上层会一直停在翻译中, 且音频全部被静默丢弃。
 * </p>
 * @since 2026/10/29
 */
public class SimultaneousTranslationV2Test {

    @Test
    public void readyTimeoutReportsErrorAndStops() throws Exception {
        final SimultaneousTranslationV2 translation = new SimultaneousTranslationV2();
        final FakeAstCallback callback = new FakeAstCallback();
        setField(translation, "isWorking", true);
        setField(translation, "isReady", false);
        setField(translation, "mCallback", callback);

        invokeReadyTimeout(translation);

        assertEquals(1, callback.errorCount);
        assertEquals(ErrorCode.SUB_ERR_IO_EXCEPTION, callback.errorCode);
        assertEquals(1, callback.stopCount);
        assertFalse(translation.isWorking());
    }

    @Test
    public void readyTimeoutIgnoredAfterReady() throws Exception {
        final SimultaneousTranslationV2 translation = new SimultaneousTranslationV2();
        final FakeAstCallback callback = new FakeAstCallback();
        setField(translation, "isWorking", true);
        setField(translation, "isReady", true);
        setField(translation, "mCallback", callback);

        invokeReadyTimeout(translation);

        assertEquals(0, callback.errorCount);
        assertEquals(0, callback.stopCount);
        assertTrue(translation.isWorking());
    }

    @Test
    public void readyTimeoutIgnoredWhenNotWorking() throws Exception {
        final SimultaneousTranslationV2 translation = new SimultaneousTranslationV2();
        final FakeAstCallback callback = new FakeAstCallback();
        setField(translation, "isWorking", false);
        setField(translation, "isReady", false);
        setField(translation, "mCallback", callback);

        invokeReadyTimeout(translation);

        assertEquals(0, callback.errorCount);
        assertEquals(0, callback.stopCount);
    }

    private static void invokeReadyTimeout(SimultaneousTranslationV2 translation) throws Exception {
        final Method method = SimultaneousTranslationV2.class.getDeclaredMethod("onReadyTimeout");
        method.setAccessible(true);
        method.invoke(translation);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        final Field field = SimultaneousTranslationV2.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static class FakeAstCallback implements SimultaneousTranslationV2.AstCallback {

        private int errorCount;
        private int errorCode = Integer.MIN_VALUE;
        private int stopCount;

        @Override
        public void onReady() {
        }

        @Override
        public void onSourceSubtitleStart(int startTime, boolean spkChg) {
        }

        @Override
        public void onSourceSubtitleText(@NonNull String text) {
        }

        @Override
        public void onSourceSubtitleEnd(int startTime, int endTime, @NonNull String text) {
        }

        @Override
        public void onTranslationSubtitleStart(int startTime, boolean spkChg) {
        }

        @Override
        public void onTranslationSubtitleText(@NonNull String text) {
        }

        @Override
        public void onTranslationSubtitleEnd(int startTime, int endTime, @NonNull String text) {
        }

        @Override
        public void onError(int code, String message) {
            errorCount++;
            errorCode = code;
        }

        @Override
        public void onStop() {
            stopCount++;
        }
    }
}
