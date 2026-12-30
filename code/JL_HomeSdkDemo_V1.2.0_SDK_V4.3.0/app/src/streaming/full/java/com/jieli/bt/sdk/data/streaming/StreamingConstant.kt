package com.jieli.bt.sdk.data.streaming

import com.jieli.bluetooth.constant.Command
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.utils.CommonUtil
import java.util.UUID

/**
 * StreamingConstant
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 流媒体功能常量
 */
object StreamingConstant {

    /**
     * 用于发送媒体数据到设备
     */
    val UUID_DATA_WRITE: UUID = UUID.fromString("0000ae03-0000-1000-8000-00805f9b34fb")

    /**
     * 用于接收设备发送的媒体数据
     */
    val UUID_DATA_NOTIFICATION: UUID = UUID.fromString("0000ae04-0000-1000-8000-00805f9b34fb")

    /**
     * 用于SPP 接收和推送流媒体数据
     */
    val UUID_SPP_STREAMING: UUID = UUID.fromString("fe020001-1234-5678-abcd-00805f9b34fb")

    /**
     * 推送媒体流设备ID（虚拟设备ID，用于区分APP侧的数据来源）
     */
    const val PUSH_VIDEO_STREAMING_ID = 0x81

    /// 操作码

    const val OP_READ_PERIPHERAL_INFO = 0x3701
    const val OP_START_STREAMING_TRANSFER = 0x3702
    const val OP_STOP_STREAMING_TRANSFER = 0x3703

    /// 流媒体状态

    /**
     * 传输结束
     */
    const val STATE_TRANSMISSION_STOP = 0

    /**
     * 传输开始
     */
    const val STATE_TRANSMISSION_START = 1

    /**
     * 接收到帧数据
     */
    const val STATE_RECEIVE_FRAME = 2

    /**
     * 帧丢失
     */
    const val STATE_FRAME_LOST = 3

    /**
     * 处理视频数据
     */
    const val STATE_PROCESSING_VIDEO = 4

    /**
     * 打印流媒体操作码
     *
     * @param op 操作码
     * @return 打印内容
     */
    fun printStreamingOp(op: Int): String {
        return when (op) {
            OP_READ_PERIPHERAL_INFO -> "OP_READ_PERIPHERAL_INFO(${CommonUtil.formatInt(op)})"
            OP_START_STREAMING_TRANSFER -> "OP_START_STREAMING_TRANSFER(${CommonUtil.formatInt(op)})"
            OP_STOP_STREAMING_TRANSFER -> "OP_STOP_STREAMING_TRANSFER(${CommonUtil.formatInt(op)})"
            else -> "OP_UNKNOWN(${CommonUtil.formatInt(op)})"
        }
    }

    /**
     * 打印视频编码格式
     */
    fun printVideoType(codec: Int): String = Constants.printVideoType(codec)

    /**
     * 数据是否属于当前指令
     */
    fun isStreamingCommand(commandId: Int): Boolean = commandId == Command.CMD_STREAMING_CTRL
}
