package com.hpu.lenslink.home.power

import android.content.Context
import android.os.Build
import com.hpu.lenslink.common.utils.LogUtil
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 功耗与温控管理器
 *
 * 当检测到无任何观看端连接，且不在录像状态下，
 * 自动暂停编码器，进入"待机省电"模式，仅保留 Service 与网络广播。
 *
 * 恢复条件：
 * - 有观看端连接（WebRTC PeerConnection 建立）
 * - 开始录像
 *
 * 使用 WakeLock 保持 CPU 运行，防止系统休眠导致服务中断。
 *
 * @param context 上下文
 */
class PowerManager(private val context: Context) {
    private val tag = "PowerManager"

    /** 系统 PowerManager */
    private val systemPowerManager: android.os.PowerManager? by lazy {
        context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
    }

    /** WakeLock：PARTIAL_WAKE_LOCK 保持 CPU 运行 */
    private var wakeLock: android.os.PowerManager.WakeLock? = null

    /** 是否处于省电模式 */
    private val isPowerSaving = AtomicBoolean(false)

    /** 是否有观看端连接 */
    @Volatile
    private var hasViewerConnected = false

    /** 是否正在录像 */
    @Volatile
    private var isRecording = false

    /** 暂停/恢复回调（通知外部暂停/恢复采集） */
    var onPowerSaveChanged: ((isSaving: Boolean) -> Unit)? = null

    /**
     * 初始化：获取 WakeLock。
     */
    fun initialize() {
        try {
            wakeLock = systemPowerManager?.newWakeLock(
                android.os.PowerManager.PARTIAL_WAKE_LOCK,
                "LensLink:Home::Service"
            )?.also { it.setReferenceCounted(false) }
            LogUtil.i(tag, "PowerManager 已初始化")
        } catch (e: Exception) {
            LogUtil.e(tag, "PowerManager 初始化失败", e)
        }
    }

    /**
     * 获取 WakeLock，保持 CPU 运行。
     */
    fun acquireWakeLock() {
        try {
            wakeLock?.let {
                if (!it.isHeld) {
                    it.acquire()
                    LogUtil.i(tag, "WakeLock 已获取")
                }
            }
        } catch (e: Exception) {
            LogUtil.e(tag, "获取 WakeLock 失败", e)
        }
    }

    /**
     * 释放 WakeLock。
     */
    fun releaseWakeLock() {
        try {
            wakeLock?.let {
                if (it.isHeld) {
                    it.release()
                    LogUtil.i(tag, "WakeLock 已释放")
                }
            }
        } catch (e: Exception) {
            LogUtil.e(tag, "释放 WakeLock 失败", e)
        }
    }

    /**
     * 通知观看端连接状态变化。
     *
     * @param connected true 表示有观看端连接，false 表示无观看端
     */
    fun onViewerConnectionChanged(connected: Boolean) {
        hasViewerConnected = connected
        LogUtil.i(tag, "观看端连接状态: $connected")
        evaluatePowerMode()
    }

    /**
     * 通知录像状态变化。
     *
     * @param recording true 表示正在录像
     */
    fun onRecordingStateChanged(recording: Boolean) {
        isRecording = recording
        LogUtil.i(tag, "录像状态: $recording")
        evaluatePowerMode()
    }

    /**
     * 评估是否应该进入/退出省电模式。
     *
     * 省电条件：无观看端连接 且 不在录像。
     */
    @Synchronized
    private fun evaluatePowerMode() {
        val shouldPowerSave = !hasViewerConnected && !isRecording

        if (shouldPowerSave && !isPowerSaving.get()) {
            isPowerSaving.set(true)
            LogUtil.i(tag, "=== 进入省电模式（无观看端 + 无录像）===")
            onPowerSaveChanged?.invoke(true)
        } else if (!shouldPowerSave && isPowerSaving.get()) {
            isPowerSaving.set(false)
            LogUtil.i(tag, "=== 退出省电模式 ===")
            onPowerSaveChanged?.invoke(false)
        }
    }

    /**
     * 是否处于省电模式。
     */
    fun isPowerSaving(): Boolean = isPowerSaving.get()

    /**
     * 检查是否在电池优化白名单中（免受电池优化影响）。
     * Android 6.0+ 需引导用户加入"允许后台活动"白名单。
     */
    fun isIgnoringBatteryOptimizations(): Boolean {
        val pm = systemPowerManager ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pm.isIgnoringBatteryOptimizations(context.packageName)
        } else {
            true
        }
    }

    /**
     * 释放资源。
     */
    fun release() {
        releaseWakeLock()
        isPowerSaving.set(false)
        LogUtil.i(tag, "PowerManager 已释放")
    }
}
