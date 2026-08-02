package com.hpu.lenslink.viewer.network

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pDeviceList
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.hpu.lenslink.common.utils.LogUtil

/**
 * Wi-Fi Direct 扫描器
 *
 * 负责在近程模式下扫描周围的 Wi-Fi Direct 设备，
 * 发现服务名为 "LensLink-Home-{DeviceID}" 的摄像头端。
 *
 * 核心功能：
 * - 初始化 WifiP2pManager 和 Channel
 * - 发起设备发现（discoverPeers）
 * - 监听扫描结果，筛选 LensLink-Home 设备
 * - 回调通知 [onDeviceFound]
 *
 * 注意：Android 12+ 扫描需要 ACCESS_FINE_LOCATION 权限。
 *
 * @param context 上下文
 */
class WifiDirectScanner(private val context: Context) {
    private val tag = "WifiDirectScanner"

    private var manager: WifiP2pManager? = null
    private var channel: WifiP2pManager.Channel? = null
    private var receiver: BroadcastReceiver? = null
    private var isInitialized = false

    /** 发现目标设备回调 */
    var onDeviceFound: ((WifiP2pDevice) -> Unit)? = null

    /** 扫描失败回调 */
    var onScanFailed: ((Int) -> Unit)? = null

    /**
     * 初始化 Wi-Fi Direct。
     */
    fun initialize(): Boolean {
        if (isInitialized) return true

        manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
        if (manager == null) {
            LogUtil.e(tag, "设备不支持 Wi-Fi Direct")
            return false
        }

        channel = manager!!.initialize(context, android.os.Looper.getMainLooper()) {
            LogUtil.w(tag, "P2P Channel 连接状态变化")
        }

        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        }

        receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                        manager?.requestPeers(channel!!) { peers: WifiP2pDeviceList ->
                            handlePeers(peers)
                        }
                    }
                    WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                        val state = intent.getIntExtra(
                            WifiP2pManager.EXTRA_WIFI_STATE,
                            WifiP2pManager.WIFI_P2P_STATE_DISABLED
                        )
                        val enabled = state == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                        LogUtil.i(tag, "Wi-Fi Direct: ${if (enabled) "已开启" else "已关闭"}")
                    }
                }
            }
        }

        ContextCompat.registerReceiver(
            context, receiver!!, filter, ContextCompat.RECEIVER_NOT_EXPORTED
        )

        isInitialized = true
        LogUtil.i(tag, "Wi-Fi Direct 扫描器已初始化")
        return true
    }

    /**
     * 开始扫描。
     */
    fun startScan() {
        if (!isInitialized) {
            LogUtil.w(tag, "未初始化，无法扫描")
            return
        }

        val mgr = manager ?: return
        val ch = channel ?: return

        try {
            mgr.discoverPeers(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    LogUtil.i(tag, "扫描已启动")
                }

                override fun onFailure(reason: Int) {
                    LogUtil.e(tag, "扫描失败: $reason")
                    onScanFailed?.invoke(reason)
                }
            })
        } catch (e: SecurityException) {
            LogUtil.e(tag, "扫描权限不足", e)
            onScanFailed?.invoke(-1)
        }
    }

    /**
     * 处理扫描到的设备列表，筛选 LensLink-Home 设备。
     */
    private fun handlePeers(peers: WifiP2pDeviceList) {
        val deviceList = peers.deviceList
        LogUtil.i(tag, "发现 ${deviceList.size} 个 Wi-Fi Direct 设备")

        for (device in deviceList) {
            // 筛选服务名包含 "LensLink-Home" 的设备
            if (device.deviceName.contains("LensLink-Home", ignoreCase = true) ||
                device.deviceName.contains("LensLink", ignoreCase = true)) {
                LogUtil.i(tag, "发现 LensLink 设备: ${device.deviceName} (${device.deviceAddress})")
                onDeviceFound?.invoke(device)
                return // 找到第一个即返回
            }
        }

        // 未发现目标设备，继续等待
        LogUtil.d(tag, "未发现 LensLink 设备，继续等待...")
    }

    /**
     * 连接到指定设备。
     */
    fun connectToDevice(device: WifiP2pDevice) {
        val mgr = manager ?: return
        val ch = channel ?: return

        val config = WifiP2pConfig().apply {
            this.deviceAddress = device.deviceAddress
        }

        try {
            mgr.connect(ch, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    LogUtil.i(tag, "连接请求已发送: ${device.deviceName}")
                }

                override fun onFailure(reason: Int) {
                    LogUtil.e(tag, "连接失败: $reason")
                }
            })
        } catch (e: SecurityException) {
            LogUtil.e(tag, "连接权限不足", e)
        }
    }

    /**
     * 释放资源。
     */
    fun release() {
        receiver?.let { context.unregisterReceiver(it) }
        receiver = null
        isInitialized = false
        LogUtil.i(tag, "Wi-Fi Direct 扫描器已释放")
    }
}
