package com.hpu.lenslink.viewer.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.hpu.lenslink.common.utils.LogUtil
import com.hpu.lenslink.common.utils.PrefsUtil
import com.hpu.lenslink.common.network.SignalClient
import com.hpu.lenslink.viewer.connection.ConnectionListener
import com.hpu.lenslink.viewer.connection.ConnectionManager
import com.hpu.lenslink.viewer.connection.ConnectionMode
import com.hpu.lenslink.viewer.connection.ConnectionState
import com.hpu.lenslink.viewer.network.WifiDirectScanner
import com.hpu.lenslink.viewer.network.WebRtcClient
import com.hpu.lenslink.viewer.network.NetworkSwitchHandler
import kotlinx.coroutines.launch

/**
 * 主 ViewModel
 *
 * 观看端的核心状态管理器，协调以下模块：
 * - [ConnectionManager] —— 三档连接模式管理
 * - [WifiDirectScanner] —— Wi-Fi Direct 设备扫描
 * - [WebRtcClient] —— WebRTC 主动端连接
 * - [NetworkSwitchHandler] —— 网络切换容错
 *
 * 通过 LiveData 向 UI 层暴露状态变化：
 * - [connectionMode] —— 当前连接模式
 * - [connectionState] —— 当前连接状态
 * - [deviceOnline] —— 摄像头端在线状态
 * - [speedKbps] —— 实时传输速率
 * - [isRelayMode] —— 是否处于中继转发模式
 *
 * @param app Application
 */
class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val tag = "MainViewModel"
    private val prefs = PrefsUtil.getInstance(app)

    // ========== 核心模块 ==========
    private lateinit var wifiDirectScanner: WifiDirectScanner
    private lateinit var webRtcClient: WebRtcClient
    private lateinit var signalClient: SignalClient
    private lateinit var networkSwitchHandler: NetworkSwitchHandler

    /** 连接管理器 */
    val connectionManager: ConnectionManager by lazy {
        ConnectionManager(createConnectionListener())
    }

    // ========== LiveData ==========
    val connectionMode = MutableLiveData(ConnectionMode.SMART)
    val connectionState = MutableLiveData<ConnectionState>(ConnectionState.Idle)
    val deviceOnline = MutableLiveData(false)
    val speedKbps = MutableLiveData(0L)
    val isRelayMode = MutableLiveData(false)
    val toast = MutableLiveData<String>()

    init {
        initModules()
    }

    /**
     * 初始化各模块。
     */
    private fun initModules() {
        val context = getApplication<Application>()

        // 1. 先创建 WebRtcClient（不需要 signalClient 构造参数）
        webRtcClient = WebRtcClient(context)

        // 2. 创建 SignalClient，注入 WebRtcClient 的信令回调
        signalClient = SignalClient(prefs.getSignalServerUrl(), webRtcClient.createSignalCallback())

        // 3. 后置注入 signalClient 到 WebRtcClient
        webRtcClient.signalClient = signalClient

        // 4. 创建 Wi-Fi Direct 扫描器和网络切换处理器
        wifiDirectScanner = WifiDirectScanner(context)
        networkSwitchHandler = NetworkSwitchHandler(wifiDirectScanner, webRtcClient)

        wifiDirectScanner.initialize()
        webRtcClient.initialize()

        // 注入连接管理器回调
        connectionManager.onLocalModeStart = {
            wifiDirectScanner.startScan()
        }
        connectionManager.onRemoteModeStart = {
            val deviceId = prefs.getDeviceId()
            // TODO: 需要知道 Home 端的 UUID
            // webRtcClient.connect(deviceId, homeDeviceId)
            signalClient.connect(deviceId, com.hpu.lenslink.common.models.DeviceRole.VIEWER)
        }
        connectionManager.onWifiDirectDisconnect = {
            // wifiDirectScanner.stopScan()
        }
        connectionManager.onWebRtcDisconnect = {
            webRtcClient.closeConnection()
        }

        LogUtil.i(tag, "模块初始化完成")
    }

    /**
     * 创建连接状态监听器。
     */
    private fun createConnectionListener(): ConnectionListener = object : ConnectionListener {
        override fun onStateChanged(state: ConnectionState) {
            LogUtil.i(tag, "连接状态: $state")
            connectionState.postValue(state)
        }

        override fun onModeChanged(from: ConnectionMode, to: ConnectionMode) {
            LogUtil.i(tag, "模式切换: $from → $to")
            connectionMode.postValue(to)
        }

        override fun onSpeedUpdate(speed: Long) {
            speedKbps.postValue(speed)
        }

        override fun onDeviceOnlineChanged(online: Boolean) {
            deviceOnline.postValue(online)
        }
    }

    /**
     * 用户切换连接模式。
     */
    fun switchMode(mode: ConnectionMode) {
        if (mode == connectionMode.value) return

        // 远程→近程需要网络切换容错
        if (connectionMode.value == ConnectionMode.REMOTE && mode.usesWifiDirect()) {
            networkSwitchHandler.switchToWifiDirect()
        } else if (connectionMode.value != null && connectionMode.value!!.usesWifiDirect() && mode == ConnectionMode.REMOTE) {
            networkSwitchHandler.switchToWebRtc()
        }

        connectionManager.switchMode(mode)
        connectionMode.postValue(mode)
    }

    override fun onCleared() {
        super.onCleared()
        wifiDirectScanner.release()
        webRtcClient.release()
        signalClient.disconnect()
        LogUtil.i(tag, "ViewModel 已清理")
    }
}
