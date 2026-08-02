package com.hpu.lenslink.common.utils

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.net.Network
import android.os.Build

/**
 * 网络工具类
 *
 * 判断当前网络类型（Wi-Fi / 蜂窝 / 无连接），
 * 并提供关键方法 [isWifiConnected] 供各模块查询网络状态。
 *
 * 同时支持通过 [getWifiIpAddress] 获取本机 Wi-Fi 分配的 IP 地址，
 * 用于 HTTP 文件服务的局域网广播。
 */
object NetworkUtil {

    /**
     * 判断当前是否有网络连接。
     */
    fun isConnected(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * 判断当前是否通过 Wi-Fi 连接网络。
     */
    fun isWifiConnected(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    /**
     * 判断当前是否通过蜂窝网络连接。
     */
    fun isCellularConnected(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
    }

    /**
     * 获取网络类型描述字符串，用于 UI 显示。
     */
    fun getNetworkType(context: Context): String {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager ?: return "未知"
        val network = cm.activeNetwork ?: return "无连接"
        val caps = cm.getNetworkCapabilities(network) ?: return "无连接"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "蜂窝网络"
            else -> "其他"
        }
    }

    /**
     * 获取 Wi-Fi 接口分配的 IPv4 地址（如 "192.168.1.100"）。
     *
     * 注意：此方法返回的是 Wi-Fi 接口的 IP，不是 Wi-Fi Direct 接口的 IP。
     * 如果当前未连接 Wi-Fi，返回 null。
     */
    fun getWifiIpAddress(context: Context): String? {
        if (!isWifiConnected(context)) return null
        val wifiManager = context.applicationContext
            .getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null
        val ipInt = wifiManager.connectionInfo.ipAddress
        if (ipInt == 0) return null
        return formatIpAddress(ipInt)
    }

    /**
     * 将 int 形式的 IP 地址转换为 "x.x.x.x" 格式。
     */
    private fun formatIpAddress(ipInt: Int): String {
        return String.format(
            "%d.%d.%d.%d",
            ipInt and 0xff,
            (ipInt shr 8) and 0xff,
            (ipInt shr 16) and 0xff,
            (ipInt shr 24) and 0xff
        )
    }

    /**
     * 将进程绑定到指定网络。
     *
     * 用于双栈网络场景：当手机同时连接 Wi-Fi（信令通信）和 Wi-Fi Direct（P2P 直连）时，
     * 需要正确区分各接口流量。传入对应 [network] 即可绑定。
     *
     * @param context 上下文
     * @param network 目标 Network 对象，可通过 [ConnectivityManager.getActiveNetwork] 等获取
     * @return true 表示绑定成功
     */
    fun bindProcessToNetwork(context: Context, network: Network?): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            cm.bindProcessToNetwork(network)
        } else {
            // API 23 以下使用 deprecated 方法
            try {
                // ConnectivityManager.setProcessDefaultNetwork 在 API 23 以下可用
                val method = ConnectivityManager::class.java
                    .getMethod("setProcessDefaultNetwork", Network::class.java)
                method.invoke(cm, network) as? Boolean ?: false
            } catch (e: Exception) {
                LogUtil.e("NetworkUtil", "bindProcessToNetwork failed", e)
                false
            }
        }
    }

    /**
     * 解除进程的网络绑定，恢复系统默认行为。
     */
    fun unbindProcessFromNetwork(context: Context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            cm.bindProcessToNetwork(null)
        }
    }
}
