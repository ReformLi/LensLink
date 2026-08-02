package com.hpu.lenslink.home.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.hpu.lenslink.common.utils.LogUtil
import com.hpu.lenslink.common.utils.NetworkUtil

/**
 * 网络双栈绑定管理器
 *
 * 当手机A同时连接家庭路由器 Wi-Fi 和 Wi-Fi Direct 时，需正确处理双网络接口：
 * - Wi-Fi 接口用于访问互联网（信令通信）
 * - Wi-Fi Direct 接口用于与手机B直连
 *
 * 通过 [ConnectivityManager.bindProcessToNetwork] 区分各接口流量，
 * 并注册 NetworkCallback 监听网络变化。
 *
 * 使用方式：
 * ```kotlin
 * val binder = NetworkBinder(context)
 * binder.startListening { type, network -> ... }
 * binder.bindToWifi() // 绑定 Wi-Fi 接口
 * binder.bindToP2p(network) // 绑定 Wi-Fi Direct 接口
 * ```
 *
 * @param context 上下文
 */
class NetworkBinder(private val context: Context) {
    private val tag = "NetworkBinder"

    private var cm: ConnectivityManager? = null
    private var callback: ConnectivityManager.NetworkCallback? = null

    /** 网络变化回调 */
    var onNetworkChanged: ((NetworkType, Network?) -> Unit)? = null

    enum class NetworkType {
        WIFI,
        WIFI_DIRECT,
        CELLULAR,
        NONE
    }

    /**
     * 开始监听网络变化。
     */
    fun startListening() {
        cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) {
            LogUtil.e(tag, "ConnectivityManager 不可用")
            return
        }

        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val type = getNetworkType(network)
                LogUtil.i(tag, "网络可用: $type")
                onNetworkChanged?.invoke(type, network)
            }

            override fun onLost(network: Network) {
                val type = getNetworkType(network)
                LogUtil.w(tag, "网络丢失: $type")
                onNetworkChanged?.invoke(NetworkType.NONE, null)
            }

            override fun onCapabilitiesChanged(
                network: Network,
                capabilities: NetworkCapabilities
            ) {
                val type = getNetworkType(network)
                if (type == NetworkType.WIFI) {
                    LogUtil.d(tag, "Wi-Fi 能力变化")
                }
            }
        }

        cm?.registerNetworkCallback(request, callback!!)
        LogUtil.i(tag, "网络监听已启动")
    }

    /**
     * 获取指定 Network 的类型。
     */
    private fun getNetworkType(network: Network): NetworkType {
        val cm = cm ?: return NetworkType.NONE
        val caps = cm.getNetworkCapabilities(network) ?: return NetworkType.NONE
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkType.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkType.CELLULAR
            else -> NetworkType.NONE
        }
    }

    /**
     * 将进程绑定到 Wi-Fi 接口。
     * 用于确保信令通信走 Wi-Fi 接口（而非 Wi-Fi Direct）。
     */
    fun bindToWifi(): Boolean {
        val cm = cm ?: return false
        val activeNetwork = cm.activeNetwork
        return NetworkUtil.bindProcessToNetwork(context, activeNetwork)
    }

    /**
     * 将进程绑定到指定 Network（如 Wi-Fi Direct 接口）。
     *
     * @param network 目标 Network 对象
     */
    fun bindToNetwork(network: Network?): Boolean {
        return NetworkUtil.bindProcessToNetwork(context, network)
    }

    /**
     * 解除网络绑定，恢复系统默认行为。
     */
    fun unbind() {
        NetworkUtil.unbindProcessFromNetwork(context)
        LogUtil.d(tag, "已解除网络绑定")
    }

    /**
     * 停止监听。
     */
    fun stopListening() {
        callback?.let { cm?.unregisterNetworkCallback(it) }
        callback = null
        unbind()
        LogUtil.i(tag, "网络监听已停止")
    }
}
