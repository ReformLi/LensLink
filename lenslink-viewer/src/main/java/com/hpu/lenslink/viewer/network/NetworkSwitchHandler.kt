package com.hpu.lenslink.viewer.network

import com.hpu.lenslink.common.utils.LogUtil
import com.hpu.lenslink.viewer.connection.ConnectionMode

/**
 * 网络切换容错处理器
 *
 * 当用户从"远程"拨到"近程"时，必须**立即断开** WebRTC 连接
 * 并释放 UDP 端口，再调用 `WifiP2pManager` 扫描，
 * 避免 Socket 占用导致扫描失败。
 *
 * 处理流程：
 * 1. [switchToWifiDirect] —— 停止 WebRTC → 等待 UDP 端口释放 → 启动 Wi-Fi Direct 扫描
 * 2. [switchToWebRtc] —— 停止 Wi-Fi Direct → 启动 WebRTC
 *
 * 关键点：WebRTC 关闭后需要短暂等待（500ms）确保 UDP 端口释放，
 * 否则 Wi-Fi Direct 扫描可能因端口冲突失败。
 *
 * @param wifiDirectScanner Wi-Fi Direct 扫描器
 * @param webRtcClient WebRTC 客户端
 */
class NetworkSwitchHandler(
    private val wifiDirectScanner: WifiDirectScanner,
    private val webRtcClient: WebRtcClient
) {
    private val tag = "NetworkSwitch"

    /** 切换完成回调 */
    var onSwitchComplete: ((ConnectionMode) -> Unit)? = null

    /** 切换失败回调 */
    var onSwitchFailed: ((String) -> Unit)? = null

    /**
     * 从远程模式切换到近程模式。
     *
     * 步骤：
     * 1. 立即断开 WebRTC 连接（释放 PeerConnection）
     * 2. 等待 500ms 让 UDP 端口释放
     * 3. 启动 Wi-Fi Direct 扫描
     */
    fun switchToWifiDirect() {
        LogUtil.i(tag, "=== 远程→近程 切换开始 ===")

        // 1. 立即断开 WebRTC
        webRtcClient.closeConnection()
        LogUtil.i(tag, "WebRTC 已断开，等待 UDP 端口释放...")

        // 2. 延迟 500ms 确保端口释放
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            // 3. 启动 Wi-Fi Direct 扫描
            wifiDirectScanner.startScan()
            LogUtil.i(tag, "=== 远程→近程 切换完成 ===")
            onSwitchComplete?.invoke(ConnectionMode.LOCAL)
        }, PORT_RELEASE_DELAY_MS)
    }

    /**
     * 从近程模式切换到远程模式。
     *
     * 步骤：
     * 1. 停止 Wi-Fi Direct 扫描
     * 2. 启动 WebRTC 连接
     */
    fun switchToWebRtc() {
        LogUtil.i(tag, "=== 近程→远程 切换开始 ===")

        // Wi-Fi Direct 扫描停止（由 WifiDirectScanner.release 或 stop 处理）
        // WebRTC 连接启动
        webRtcClient.initialize()

        LogUtil.i(tag, "=== 近程→远程 切换完成 ===")
        onSwitchComplete?.invoke(ConnectionMode.REMOTE)
    }

    companion object {
        /** UDP 端口释放等待时间（毫秒） */
        const val PORT_RELEASE_DELAY_MS: Long = 500L
    }
}
