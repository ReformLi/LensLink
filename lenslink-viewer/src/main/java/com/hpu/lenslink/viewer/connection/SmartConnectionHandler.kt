package com.hpu.lenslink.viewer.connection

import android.os.Handler
import android.os.Looper
import com.hpu.lenslink.common.utils.LogUtil
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 智能模式超时降级处理器
 *
 * 智能模式下先尝试 Wi-Fi Direct 连接，如果 [timeoutMs] 内未成功发现设备，
 * 自动降级到 WebRTC 远程模式。
 *
 * 工作流程：
 * 1. [start] 启动计时器
 * 2. 如果在超时前 [cancel] 被调用（Wi-Fi Direct 成功），取消降级
 * 3. 如果超时，触发 [onTimeout] 回调
 *
 * @param timeoutMs 超时时间（毫秒），默认 5 秒
 * @param onTimeout 超时回调
 */
class SmartConnectionHandler(
    private val timeoutMs: Long,
    private val onTimeout: () -> Unit
) {
    private val tag = "SmartHandler"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val isRunning = AtomicBoolean(false)

    private val timeoutRunnable = Runnable {
        if (isRunning.getAndSet(false)) {
            LogUtil.i(tag, "智能模式超时（${timeoutMs}ms），触发降级")
            onTimeout()
        }
    }

    /**
     * 启动超时计时器。
     */
    fun start() {
        if (isRunning.getAndSet(true)) return
        LogUtil.i(tag, "启动智能模式超时: ${timeoutMs}ms")
        mainHandler.postDelayed(timeoutRunnable, timeoutMs)
    }

    /**
     * 取消超时（Wi-Fi Direct 连接成功时调用）。
     */
    fun cancel() {
        if (isRunning.getAndSet(false)) {
            mainHandler.removeCallbacks(timeoutRunnable)
            LogUtil.d(tag, "智能模式超时已取消（Wi-Fi Direct 成功）")
        }
    }
}
