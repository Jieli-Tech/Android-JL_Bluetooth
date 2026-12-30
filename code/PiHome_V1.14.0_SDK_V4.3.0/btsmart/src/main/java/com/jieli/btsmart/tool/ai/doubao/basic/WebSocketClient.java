package com.jieli.btsmart.tool.ai.doubao.basic;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.jieli.bluetooth.utils.CHexConver;
import com.jieli.bluetooth.utils.CommonUtil;
import com.jieli.bluetooth.utils.JL_Log;

import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/**
 * WebSocketClient
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc WebSocket客户端
 * @since 2025/6/24
 */
public class WebSocketClient {
    private final String tag = getClass().getSimpleName();
    /**
     * WebSocket对象
     */
    private volatile WebSocket mWebSocket;
    /**
     * 是否连接上服务器
     */
    private volatile boolean isConnected;

    public boolean isConnected() {
        return isConnected;
    }

    /**
     * 建立WebSocket连接
     *
     * @param request  Request 请求
     * @param listener WebSocketListener 监听器
     * @return WebSocket 本次连接对象
     */
    public WebSocket start(Request request, WebSocketListener listener) {
        stop();
        final WebSocket webSocket = AIConfig.httpClient.newWebSocket(request, new WebSocketListener() {
            @Override
            public void onClosed(@NonNull WebSocket webSocket, int code, @NonNull String reason) {
                JL_Log.w(tag, "onClosed", CommonUtil.formatString("code : %s, reason : %s",
                        CommonUtil.formatInt(code), reason));
                if (!isCurrentSocket(webSocket)) { //迟到的旧连接回调，不能影响当前会话
                    JL_Log.w(tag, "onClosed", "ignore stale socket callback.");
                    return;
                }
                isConnected = false; //连接已关闭
                if (null != listener) {
                    listener.onClosed(webSocket, code, reason);
                }
                //必须在回调之后清空: 上层还要用isCurrentSocket判断本次连接已物理断开,
                //提前清空会让收尾逻辑失效, 只能等1.5秒的关闭超时;
                //回调期间可能已start新连接, 只在仍是本连接时清空
                if (mWebSocket == webSocket) {
                    mWebSocket = null;
                }
            }

            @Override
            public void onClosing(@NonNull WebSocket webSocket, int code, @NonNull String reason) {
                JL_Log.i(tag, "onClosing", CommonUtil.formatString("code : %s, reason : %s",
                        CommonUtil.formatInt(code), reason));
                // 当服务端发送关闭连接的请求时触发
                webSocket.close(code, reason);
                if (null != listener) {
                    listener.onClosing(webSocket, code, reason);
                }
            }

            @Override
            public void onFailure(@NonNull WebSocket webSocket, @NonNull Throwable t, @Nullable Response response) {
                JL_Log.w(tag, "onFailure", "throwable : " + t.getMessage());
                // 发生错误时的操作
                if (!isCurrentSocket(webSocket)) {
                    JL_Log.w(tag, "onFailure", "ignore stale socket callback.");
                    return;
                }
                isConnected = false;
                if (null != listener) {
                    listener.onFailure(webSocket, t, response);
                }
                //同onClosed: 先回调再清空, 保证上层能识别当前连接
                if (mWebSocket == webSocket) {
                    mWebSocket = null;
                }
            }

            @Override
            public void onMessage(@NonNull WebSocket webSocket, @NonNull String text) {
                JL_Log.d(tag, "onMessage", "<<< text : " + text);
                // 收到消息时的操作
                if (!isCurrentSocket(webSocket)) return;
                if (null != listener) {
                    listener.onMessage(webSocket, text);
                }
            }

            @Override
            public void onMessage(@NonNull WebSocket webSocket, @NonNull ByteString bytes) {
                JL_Log.d(tag, "onMessage", CommonUtil.formatString("<<< data : [%s]",
                        CHexConver.byte2HexStr(bytes.toByteArray())));
                // 收到二进制消息时的操作
                if (!isCurrentSocket(webSocket)) return;
                if (null != listener) {
                    listener.onMessage(webSocket, bytes);
                }
            }

            @Override
            public void onOpen(@NonNull WebSocket webSocket, @NonNull Response response) {
                JL_Log.i(tag, "onOpen", "response : " + response);
                // 连接打开时的操作
                if (!isCurrentSocket(webSocket)) return;
                isConnected = true;
                if (null != listener) {
                    listener.onOpen(webSocket, response);
                }
            }
        });
        mWebSocket = webSocket;
        return webSocket;
    }

    /**
     * 当前连接是否为指定连接
     *
     * @param webSocket WebSocket 指定连接
     * @return boolean 结果
     */
    public boolean isCurrentSocket(@Nullable WebSocket webSocket) {
        return null != webSocket && webSocket == mWebSocket;
    }

    /**
     * 关闭指定连接
     * <p>
     * 通过持有本会话创建的连接引用关闭，避免快速连续 start() 时误关下一会话的新连接。
     * </p>
     *
     * @param webSocket WebSocket 指定连接
     */
    public void stopSocket(@Nullable WebSocket webSocket) {
        if (null == webSocket) return;
        // 不在这里清空 mWebSocket: 让本次 close 触发的 onClosed 仍被识别为“当前连接”，
        // 上层才能收到收尾回调；若期间已 start() 新连接，旧连接的回调会被 isCurrentSocket 过滤。
        try {
            webSocket.close(1000, "User Stop");
        } catch (Exception ignored) {
        }
    }

    public void stop() {
        final WebSocket webSocket = mWebSocket;
        mWebSocket = null;
        isConnected = false;
        if (null != webSocket) {
            try {
                webSocket.close(1000, "User Stop");
            } catch (Exception ignored) {
            }
        }
    }

    public boolean sendMessage(String message) {
        final WebSocket webSocket = mWebSocket;
        if (!isConnected || null == webSocket || null == message) return false;
        boolean ret = webSocket.send(message);
        JL_Log.d(tag, "sendMessage", CommonUtil.formatString(">>> %s, message : %s", ret, message));
        return ret;
    }

    public boolean sendData(ByteString data) {
        final WebSocket webSocket = mWebSocket;
        if (!isConnected || null == webSocket || null == data) return false;
        boolean ret = webSocket.send(data);
        JL_Log.d(tag, "sendData", CommonUtil.formatString(">>> %s, data : [%s]", ret,
                CHexConver.byte2HexStr(data.toByteArray())));
        return ret;
    }
}
