package com.jieli.bt.sdk.data.result

/**
 * StateResult
 * @author zqjasonZhong
 * @since 2024/8/2
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 状态结果
 */
class StateResult<T>(
    op: Int,
    var state: Int = STATE_IDLE,
    code: Int = RES_FAILURE,
    message: String = "",
    data: T? = null
) :
    OpResult<T>(op, code, message, data) {
    companion object {
        const val STATE_IDLE = 0
        const val STATE_WORKING = 1
        const val STATE_FINISH = 2
    }

    var progress: Float = 0f
}
