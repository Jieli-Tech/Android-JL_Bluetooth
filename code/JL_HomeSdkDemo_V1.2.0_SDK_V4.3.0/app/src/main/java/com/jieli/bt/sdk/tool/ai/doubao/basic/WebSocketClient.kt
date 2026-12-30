package com.jieli.bt.sdk.tool.ai.doubao.basic

import com.jieli.bluetooth.utils.CHexConver
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/**
 * WebSocketClient
 * @author zqjasonZhong
 * @since 2025/3/21
 * @email zhongzhuocheng@zh-jieli.com
 * @desc WebSocket客户端
 */
class WebSocketClient {

    companion object {
        private const val TAG = "WebSocketClient"
    }

    private var webSocket: WebSocket? = null

    @Volatile
    private var isConnected: Boolean = false

    fun isConnected(): Boolean = isConnected

    /**
     * 建立连接
     *
     * @return 本次会话创建的 WebSocket 引用。调用方持有该引用后可用 [stopSocket] 精确关闭本会话，
     *         避免快速连续 start() 时误关下一次会话的新连接。
     */
    fun start(request: Request, listener: WebSocketListener): WebSocket? {
        stop() //断开上一次连接
        val ws = AIConfig.client.newWebSocket(request, object : WebSocketListener() {
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                JL_Log.i(
                    TAG,
                    "onClosed",
                    "code : ${CommonUtil.formatInt(code)}, reason : $reason"
                )
                isConnected = false
                if (webSocket === this@WebSocketClient.webSocket) {
                    this@WebSocketClient.webSocket = null
                }
                listener.onClosed(webSocket, code, reason)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                JL_Log.i(
                    TAG,
                    "onClosing",
                    "code : ${CommonUtil.formatInt(code)}, reason : $reason"
                )
                webSocket.close(code, reason)
                listener.onClosing(webSocket, code, reason)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                JL_Log.w(TAG, "onFailure", "t : $t")
                isConnected = false
                if (webSocket === this@WebSocketClient.webSocket) {
                    this@WebSocketClient.webSocket = null
                }
                listener.onFailure(webSocket, t, response)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                JL_Log.d(TAG, "onMessage", "text : $text")
                listener.onMessage(webSocket, text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                JL_Log.d(
                    TAG,
                    "onMessage", "bytes : ${CHexConver.byte2HexStr(bytes.toByteArray())}"
                )
                listener.onMessage(webSocket, bytes)
            }

            override fun onOpen(webSocket: WebSocket, response: Response) {
                JL_Log.i(TAG, "onOpen", "response : $response")
                isConnected = true
                listener.onOpen(webSocket, response)
            }
        })
        webSocket = ws
        return ws
    }

    /**
     * 关闭当前连接
     */
    fun stop() {
        webSocket?.let {
            JL_Log.d(TAG, "stop", "webSocket : $it")
            try {
                it.close(1000, "User Stop")
            } catch (_: Exception) {
            }
        }
        isConnected = false
        webSocket = null
    }

    /**
     * 仅关闭指定会话的连接（合成结束/会话收尾用）
     */
    fun stopSocket(ws: WebSocket?) {
        if (ws == null) return
        if (webSocket === ws) {
            isConnected = false
            webSocket = null
        }
        try {
            ws.close(1000, "User Stop")
        } catch (_: Exception) {
        }
    }

    fun sendMessage(message: String): Boolean {
        if (!isConnected || webSocket == null || message.isEmpty()) {
            JL_Log.i(TAG, "sendMessage", "Websocket is close. $message")
            return false
        }
        return (webSocket?.send(message) == true).also {
            JL_Log.d(TAG, "sendMessage", "---> $it, $message")
        }
    }

    fun sendData(data: ByteString): Boolean {
        if (!isConnected || webSocket == null) {
            JL_Log.i(
                TAG,
                "sendData",
                "Websocket is close. ${CHexConver.byte2HexStr(data.toByteArray())}"
            )
            return false
        }
        return (webSocket?.send(data) == true).also {
            JL_Log.d(TAG, "sendData", "---> $it, ${CHexConver.byte2HexStr(data.toByteArray())}")
        }
    }
}
