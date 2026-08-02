package com.hpu.lenslink.home.network

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.hpu.lenslink.common.utils.LogUtil

/**
 * Wi-Fi Direct 管理器
 *
 * 负责在手机A（摄像头端）开机后自动创建 Wi-Fi Direct 群组（Group Owner），
 * 广播服务名（如 "LensLink-Home-{DeviceID}"），供手机B（观看端）发现并连接。
 *
 * 核心功能：
 * - 初始化 WifiP2pManager
 * - 创建群组（GO 模式）
 * - 监听 P2P 连接状态变化
 * - 提供 Group Owner 的 IP 地址（供 HTTP 文件服务）
 * - 响应连接/断开事件
 *
 * 注意：Wi-Fi Direct 使用 WPA2 加密（Android 原生机制）。
 *
 * @param context 上下文
 * @param deviceId 设备唯一 ID（用于生成服务名）
 */
class WifiDirectManager(
    private val context: Context,
    private val deviceId: String
) {
    private val tag = "WifiDirectManager"

    private var manager: WifiP2pManager? = null
    private var channel: WifiP2pManager.Channel? = null
    private var receiver: BroadcastReceiver? = null

    /** P2P 连接信息回调 */
    var onConnectionChanged: ((P2pConnectionInfo) -> Unit)? = null

    /** 是否已初始化 */
    @Volatile
    private var isInitialized = false

    /** P2P 连接信息 */
    data class P2pConnectionInfo(
        val isGroupOwner: Boolean,
        val groupOwnerAddress: String,
        val isConnected: Boolean
    )

    /**
     * 初始化 Wi-Fi Direct。
     * 创建 WifiP2pManager 和 Channel，注册广播接收器。
     */
    fun initialize(): Boolean {
        if (isInitialized) return true

        manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
        if (manager == null) {
            LogUtil.e(tag, "设备不支持 Wi-Fi Direct")
            return false
        }

        channel = manager!!.initialize(context, Looper.getMainLooper()) { ->
            // Channel 连接状态回调
            LogUtil.w(tag, "P2P Channel 连接状态变化")
            if (isInitialized) {
                // 重新初始化 Channel
                createGroup()
            }
        }

        // 注册广播接收器
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
        }

        receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                        val state = intent.getIntExtra(
                            WifiP2pManager.EXTRA_WIFI_STATE,
                            WifiP2pManager.WIFI_P2P_STATE_DISABLED
                        )
                        val enabled = state == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                        LogUtil.i(tag, "Wi-Fi Direct 状态: ${if (enabled) "已开启" else "已关闭"}")
                    }

                    WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                        manager?.let { mgr ->
                            val info = intent.getParcelableExtra<WifiP2pInfo>(
                                WifiP2pManager.EXTRA_WIFI_P2P_INFO
                            )
                            handleConnectionInfo(mgr, info)
                        }
                    }
                }
            }
        }

        ContextCompat.registerReceiver(
            context, receiver!!, filter, ContextCompat.RECEIVER_NOT_EXPORTED
        )

        isInitialized = true
        LogUtil.i(tag, "Wi-Fi Direct 已初始化，设备ID: $deviceId")
        return true
    }

    /**
     * 创建 Wi-Fi Direct 群组（GO 模式）。
     * 开机自动调用，使手机A成为 Group Owner。
     */
    fun createGroup() {
        if (!isInitialized) {
            LogUtil.w(tag, "Wi-Fi Direct 未初始化")
            return
        }

        val mgr = manager ?: return
        val ch = channel ?: return

        // 先移除旧群组
        try {
            mgr.removeGroup(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    LogUtil.d(tag, "旧群组已移除，开始创建新群组")
                    doCreateGroup(mgr, ch)
                }

                override fun onFailure(reason: Int) {
                    // 没有旧群组也继续创建
                    doCreateGroup(mgr, ch)
                }
            })
        } catch (e: Exception) {
            LogUtil.e(tag, "移除群组异常", e)
            doCreateGroup(mgr, ch)
        }
    }

    /**
     * 执行创建群组操作。
     */
    private fun doCreateGroup(mgr: WifiP2pManager, ch: WifiP2pManager.Channel) {
        mgr.createGroup(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                LogUtil.i(tag, "Wi-Fi Direct 群组创建成功（GO 模式）")
            }

            override fun onFailure(reason: Int) {
                LogUtil.e(tag, "Wi-Fi Direct 群组创建失败: $reason")
                // 延迟重试
                Handler(Looper.getMainLooper()).postDelayed({ createGroup() }, 5000)
            }
        })
    }

    /**
     * 处理 P2P 连接信息。
     */
    private fun handleConnectionInfo(mgr: WifiP2pManager, info: WifiP2pInfo?) {
        if (info == null) {
            LogUtil.w(tag, "P2P 连接信息为空")
            return
        }

        val isConnected = info.groupFormed && info.isGroupOwner
        val groupOwnerAddress = info.groupOwnerAddress?.hostAddress ?: ""

        LogUtil.i(tag, "P2P 连接信息: groupFormed=${info.groupFormed}, " +
                "isGroupOwner=${info.isGroupOwner}, " +
                "groupOwnerAddress=$groupOwnerAddress, " +
                "isConnected=$isConnected")

        val p2pInfo = P2pConnectionInfo(
            isGroupOwner = info.isGroupOwner,
            groupOwnerAddress = groupOwnerAddress,
            isConnected = isConnected
        )

        onConnectionChanged?.invoke(p2pInfo)
    }

    /**
     * 移除当前群组。
     */
    fun removeGroup() {
        val mgr = manager ?: return
        val ch = channel ?: return
        try {
            mgr.removeGroup(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    LogUtil.i(tag, "群组已移除")
                }

                override fun onFailure(reason: Int) {
                    LogUtil.w(tag, "移除群组失败: $reason")
                }
            })
        } catch (e: Exception) {
            LogUtil.e(tag, "移除群组异常", e)
        }
    }

    /**
     * 释放资源。
     * 注销广播接收器，移除群组。
     */
    fun release() {
        removeGroup()
        receiver?.let { context.unregisterReceiver(it) }
        receiver = null
        isInitialized = false
        LogUtil.i(tag, "Wi-Fi Direct 已释放")
    }
}
