package com.jieli.btsmart.tool.ai.doubao.tts;

import androidx.core.util.Consumer;

import com.jieli.bluetooth.constant.ErrorCode;
import com.jieli.btsmart.data.model.basic.StateResult;

import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

/**
 * TtsGeneratorStateTest
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc TtsGenerator会话状态回归测试
 * <p>
 * 重点覆盖"新会话不能携带上一会话PCM"这条约束: TtsManager会把首个WORKING回调里的data
 * 当成本句音频写入编码器, 一旦这里带上一条TTS的整段PCM, 设备侧每句都会叠加上一句的语音。
 * </p>
 * @since 2026/10/29
 */
public class TtsGeneratorStateTest {

    @Test
    public void newSessionMustNotReusePreviousPcm() throws Exception {
        final TtsGenerator generator = new TtsGenerator();
        final StateResult<byte[]> state = getWorkState(generator);
        // 模拟上一句TTS正常结束后的状态: FINISH + 整段PCM
        state.setState(StateResult.STATE_FINISH).setCode(ErrorCode.ERR_NONE);
        state.setData(new byte[]{1, 2, 3, 4, 5});

        final AtomicReference<StateResult<byte[]>> delivered = new AtomicReference<>();
        invokeBegin(generator, delivered::set);

        final StateResult<byte[]> result = delivered.get();
        assertNotNull("新会话必须回调WORKING", result);
        assertEquals(StateResult.STATE_WORKING, result.getState());
        assertNotNull(result.getData());
        assertEquals("首个WORKING回调不能带上一条TTS的PCM", 0, result.getData().length);
    }

    @Test
    public void chunkAfterFinishIsIgnored() throws Exception {
        final TtsGenerator generator = new TtsGenerator();
        final StateResult<byte[]> state = getWorkState(generator);
        state.setState(StateResult.STATE_FINISH).setCode(ErrorCode.ERR_NONE);

        final AtomicReference<StateResult<byte[]>> delivered = new AtomicReference<>();
        invokeChunk(generator, delivered::set, new byte[]{1, 2});

        assertNull("会话结束后迟到的PCM分片不能再上抛", delivered.get());
        assertEquals(StateResult.STATE_FINISH, state.getState());
    }

    @Test
    public void chunkDuringWorkingIsDelivered() throws Exception {
        final TtsGenerator generator = new TtsGenerator();
        final StateResult<byte[]> state = getWorkState(generator);
        state.setState(StateResult.STATE_WORKING).setCode(ErrorCode.ERR_NONE);

        final AtomicReference<StateResult<byte[]>> delivered = new AtomicReference<>();
        final byte[] pcm = new byte[]{7, 8, 9};
        invokeChunk(generator, delivered::set, pcm);

        assertNotNull(delivered.get());
        assertEquals(StateResult.STATE_WORKING, delivered.get().getState());
        assertArrayEquals(pcm, delivered.get().getData());
    }

    @SuppressWarnings("unchecked")
    private static StateResult<byte[]> getWorkState(TtsGenerator generator) throws Exception {
        final Field field = TtsGenerator.class.getDeclaredField("mWorkState");
        field.setAccessible(true);
        return (StateResult<byte[]>) field.get(generator);
    }

    @Test
    public void forceStopResetsStateSynchronouslyAndDropsPendingCallback() throws Exception {
        final TtsGenerator generator = new TtsGenerator();
        final StateResult<byte[]> state = getWorkState(generator);
        state.setState(StateResult.STATE_WORKING).setCode(ErrorCode.ERR_NONE);
        final AtomicInteger callbackCount = new AtomicInteger();
        setField(generator, "mActiveCallback",
                (Consumer<StateResult<byte[]>>) value -> callbackCount.incrementAndGet());

        generator.forceStop();

        assertFalse("超时强制停止后必须立即退出WORKING", generator.isWorking());
        assertEquals(StateResult.STATE_FINISH, state.getState());
        assertNull("旧任务回调必须被清掉", getField(generator, "mActiveCallback"));
        assertEquals("旧任务的迟到回调不能再驱动上层", 0, callbackCount.get());

        // 下一会话必须可以立即开始, 且不携带旧数据
        final AtomicReference<StateResult<byte[]>> delivered = new AtomicReference<>();
        invokeBegin(generator, delivered::set);
        assertNotNull(delivered.get());
        assertEquals(StateResult.STATE_WORKING, delivered.get().getState());
        assertEquals(0, delivered.get().getData().length);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        final Field field = TtsGenerator.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Object getField(Object target, String name) throws Exception {
        final Field field = TtsGenerator.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static void invokeBegin(TtsGenerator generator,
                                    Consumer<StateResult<byte[]>> callback) throws Exception {
        final Method method = TtsGenerator.class.getDeclaredMethod("callbackWorking", Consumer.class);
        method.setAccessible(true);
        method.invoke(generator, callback);
    }

    private static void invokeChunk(TtsGenerator generator, Consumer<StateResult<byte[]>> callback,
                                    byte[] data) throws Exception {
        final Method method = TtsGenerator.class.getDeclaredMethod("callbackWorking", Consumer.class, byte[].class);
        method.setAccessible(true);
        method.invoke(generator, callback, data);
    }
}
