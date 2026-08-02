package com.hpu.lenslink.viewer.connection

import com.hpu.lenslink.common.utils.LogUtil

/**
 * 连接状态
 *
 * 描述观看端与摄像头端的连接状态流转。
 */
sealed class ConnectionState {

    /** 空闲，未发起连接 */
    object Idle : ConnectionState()

    /** 正在搜索 Wi-Fi Direct 设备 */
    data class Scanning(val timeoutMs: Long) : ConnectionState()

    /** 正在建立 WebRTC 连接 */
    object Connecting : ConnectionState()

    /** 已连接 */
    data class Connected(val mode: ConnectionMode) : ConnectionState()

    /** 连接断开 */
    data class Disconnected(val reason: String) : ConnectionState()

    /** 连接失败 */
    data class Failed(val error: String) : ConnectionState()
}

/**
 * 连接事件回调
 *
 * 由 [ConnectionManager] 产生，通知 UI 层更新状态。
 */
interface ConnectionListener {

    /**
     * 连接状态变化。
     */
    fun onStateChanged(state: ConnectionState)

    /**
     * 连接模式切换（主要用于智能模式降级）。
     */
    fun onModeChanged(from: ConnectionMode, to: ConnectionMode)

    /**
     * 实时传输速率更新（KB/s）。
     */
    fun onSpeedUpdate(speedKbps: Long)

    /**
     * 摄像头端在线状态。
     */
    fun onDeviceOnlineChanged(online: Boolean)
}

/**
 * 连接管理器
 *
 * 观看端的核心调度器，管理三档连接模式的切换与状态流转。
 *
 * 职责：
 * - 接收用户的三档开关操作（近程/远程/智能）
 * - 协调 [WifiDirectScanner] 和 [WebRtcClient] 的启停
 * - 智能模式下执行超时降级（5 秒 Wi-Fi Direct 无响应 → WebRTC）
 * - 处理网络切换容错（远程→近程时先断开 WebRTC 再扫描）
 *
 * @param listener 状态回调
 */
class ConnectionManager(
    private val listener: ConnectionListener
) {
    private val tag = "ConnectionManager"

    /** 当前连接模式 */
    @Volatile
    private var currentMode: ConnectionMode = ConnectionMode.SMART

    /** 当前连接状态 */
    @Volatile
    private var currentState: ConnectionState = ConnectionState.Idle

    /** 摄像头端是否在线 */
    @Volatile
    private var deviceOnline: Boolean = false

    /** 智能模式降级处理器 */
    private var smartHandler: SmartConnectionHandler? = null

    /**
     * 切换连接模式。
     *
     * 用户操作三档开关时调用。切换前会先断开当前连接，
     * 确保模式互斥。对于"远程→近程"的切换，会执行
     * 网络切换容错流程。
     *
     * @param mode 目标模式
     */
    @Synchronized
    fun switchMode(mode: ConnectionMode) {
        LogUtil.i(tag, "切换模式: $currentMode → $mode")

        // 先断开当前连接
        disconnectCurrent()

        // 记录旧模式（用于容错判断）
        val oldMode = currentMode
        currentMode = mode

        // 远程→近程：需要执行网络切换容错
        if (oldMode == ConnectionMode.REMOTE && mode.usesWifiDirect()) {
            LogUtil.i(tag, "远程→近程，执行网络切换容错")
            // 由 NetworkSwitchHandler 处理，这里通过 listener 通知
            // 实际的 WebRTC 断开和 Wi-Fi Direct 扫描由各自模块处理
        }

        // 启动新模式
        when (mode) {
            ConnectionMode.LOCAL -> startLocalMode()
            ConnectionMode.REMOTE -> startRemoteMode()
            ConnectionMode.SMART -> startSmartMode()
        }
    }

    /**
     * 启动近程模式：仅 Wi-Fi Direct。
     */
    private fun startLocalMode() {
        updateState(ConnectionState.Scanning(0))
        // WifiDirectScanner 由外部注入调用
        onLocalModeStart?.invoke()
    }

    /**
     * 启动远程模式：仅 WebRTC。
     */
    private fun startRemoteMode() {
        updateState(ConnectionState.Connecting)
        onRemoteModeStart?.invoke()
    }

    /**
     * 启动智能模式：先 Wi-Fi Direct，5 秒超时后降级。
     */
    private fun startSmartMode() {
        updateState(ConnectionState.Scanning(SMART_TIMEOUT_MS))
        smartHandler = SmartConnectionHandler(SMART_TIMEOUT_MS) {
            // 超时回调：降级到远程模式
            LogUtil.i(tag, "智能模式超时，降级到远程")
            listener.onModeChanged(ConnectionMode.SMART, ConnectionMode.REMOTE)
            currentMode = ConnectionMode.REMOTE
            updateState(ConnectionState.Connecting)
            onRemoteModeStart?.invoke()
        }
        smartHandler?.start()
        onLocalModeStart?.invoke()
    }

    /**
     * 断开当前连接。
     */
    private fun disconnectCurrent() {
        smartHandler?.cancel()
        smartHandler = null

        when (currentState) {
            is ConnectionState.Connected -> {
                val connected = currentState as ConnectionState.Connected
                if (connected.mode.usesWebRtc()) {
                    onWebRtcDisconnect?.invoke()
                }
                if (connected.mode.usesWifiDirect()) {
                    onWifiDirectDisconnect?.invoke()
                }
            }
            is ConnectionState.Scanning -> {
                onWifiDirectDisconnect?.invoke()
                onSmartCancel?.invoke()
            }
            is ConnectionState.Connecting -> {
                onWebRtcDisconnect?.invoke()
            }
            else -> {}
        }

        updateState(ConnectionState.Idle)
    }

    /**
     * 通知 Wi-Fi Direct 扫描发现设备。
     * 由 [WifiDirectScanner] 在发现 Home 端后调用。
     */
    fun onWifiDirectDeviceFound() {
        LogUtil.i(tag, "Wi-Fi Direct 发现设备")
        smartHandler?.cancel() // 智能模式下取消超时
        updateState(ConnectionState.Connected(ConnectionMode.LOCAL))
    }

    /**
     * 通知 WebRTC 连接建立成功。
     * 由 [WebRtcClient] 在 PeerConnection 建立后调用。
     */
    fun onWebRtcConnected() {
        LogUtil.i(tag, "WebRTC 连接成功")
        updateState(ConnectionState.Connected(ConnectionMode.REMOTE))
    }

    /**
     * 通知连接断开。
     */
    fun onDisconnected(reason: String) {
        LogUtil.w(tag, "连接断开: $reason")
        updateState(ConnectionState.Disconnected(reason))
    }

    /**
     * 通知连接失败。
     */
    fun onFailed(error: String) {
        LogUtil.e(tag, "连接失败: $error")
        updateState(ConnectionState.Failed(error))
    }

    /**
     * 更新设备在线状态。
     */
    fun setDeviceOnline(online: Boolean) {
        if (deviceOnline != online) {
            deviceOnline = online
            listener.onDeviceOnlineChanged(online)
        }
    }

    /**
     * 更新传输速率。
     */
    fun updateSpeed(kbps: Long) {
        listener.onSpeedUpdate(kbps)
    }

    private fun updateState(state: ConnectionState) {
        currentState = state
        listener.onStateChanged(state)
    }

    fun getCurrentMode(): ConnectionMode = currentMode
    fun getCurrentState(): ConnectionState = currentState
    fun isDeviceOnline(): Boolean = deviceOnline

    companion object {
        /** 智能模式 Wi-Fi Direct 超时时间（5 秒） */
        const val SMART_TIMEOUT_MS: Long = 5_000L
    }

    // ========== 外部模块回调注入点 ==========
    // 这些回调由 Activity/ViewModel 注入，实际调用 WifiDirectScanner 和 WebRtcClient

    /** 近程模式启动回调（启动 Wi-Fi Direct 扫描） */
    var onLocalModeStart: (() -> Unit)? = null

    /** 远程模式启动回调（发起 WebRTC 信令） */
    var onRemoteModeStart: (() -> Unit)? = null

    /** Wi-Fi Direct 断开回调 */
    var onWifiDirectDisconnect: (() -> Unit)? = null

    /** WebRTC 断开回调 */
    var onWebRtcDisconnect: (() -> Unit)? = null

    /** 智能模式取消回调 */
    var onSmartCancel: (() -> Unit)? = null
}
