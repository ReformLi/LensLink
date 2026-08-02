package com.hpu.lenslink.home.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import com.hpu.lenslink.common.models.DeviceRole
import com.hpu.lenslink.common.network.SignalCallback
import com.hpu.lenslink.common.network.SignalClient
import com.hpu.lenslink.common.utils.LogUtil
import com.hpu.lenslink.common.utils.PrefsUtil
import com.hpu.lenslink.common.webrtc.IceServerConfig
import com.hpu.lenslink.home.MainActivity
import com.hpu.lenslink.home.capture.CameraCapturer
import com.hpu.lenslink.home.http.HttpFileServer
import com.hpu.lenslink.home.network.NetworkBinder
import com.hpu.lenslink.home.network.WifiDirectManager
import com.hpu.lenslink.home.network.WebRtcManager
import com.hpu.lenslink.home.power.PowerManager
import com.hpu.lenslink.home.storage.RecordingManager

/**
 * LensLink 前台服务
 *
 * 手机A的核心常驻服务，24小时不间断运行。负责编排以下模块：
 *
 * 1. [CameraCapturer]    —— 摄像头采集
 * 2. [RecordingManager]   —— 循环录像存储
 * 3. [HttpFileServer]     —— 本地 HTTP 文件服务
 * 4. [WifiDirectManager]  —— Wi-Fi Direct 群组管理
 * 5. [WebRtcManager]      —— WebRTC 连接管理
 * 6. [NetworkBinder]      —— 双栈网络绑定
 * 7. [PowerManager]       —— 功耗与温控
 * 8. [SignalClient]        —— WebSocket 信令客户端
 *
 * 利用前台 Service 保活，确保 Wi-Fi Direct 和 WebRTC 同时常驻运行。
 *
 * 启动顺序：
 *   SignalClient → WifiDirectManager → WebRtcManager → CameraCapturer →
 *   RecordingManager → HttpFileServer → NetworkBinder → PowerManager
 *
 * 停止顺序（逆序）：
 *   PowerManager → NetworkBinder → HttpFileServer → RecordingManager →
 *   CameraCapturer → WebRtcManager → WifiDirectManager → SignalClient
 */
class LensLinkService : LifecycleService() {

    companion object {
        private const val TAG = "LensLinkService"
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "lenslink_home_service"

        /** 启动服务 */
        fun start(context: Context) {
            val intent = Intent(context, LensLinkService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        /** 停止服务 */
        fun stop(context: Context) {
            context.stopService(Intent(context, LensLinkService::class.java))
        }
    }

    // ========== 核心模块 ==========

    private lateinit var prefs: PrefsUtil
    private lateinit var signalClient: SignalClient
    private lateinit var wifiDirectManager: WifiDirectManager
    private lateinit var webRtcManager: WebRtcManager
    private lateinit var cameraCapturer: CameraCapturer
    private lateinit var recordingManager: RecordingManager
    private lateinit var httpServer: HttpFileServer
    private lateinit var networkBinder: NetworkBinder
    private lateinit var powerManager: PowerManager

    // ========== Service 生命周期 ==========

    override fun onCreate() {
        super.onCreate()
        LogUtil.i(TAG, "LensLinkService onCreate")

        prefs = PrefsUtil.getInstance(this)

        // 创建通知渠道
        createNotificationChannel()

        // 启动前台通知（必须在 5 秒内调用）
        startForegroundCompat()

        // 初始化各模块
        initializeModules()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        LogUtil.i(TAG, "LensLinkService onStartCommand")

        // 确保前台通知显示
        startForegroundCompat()

        // START_STICKY：被杀后自动重启
        return START_STICKY
    }

    override fun onBind(intent: Intent): IBinder? = null

    override fun onDestroy() {
        LogUtil.i(TAG, "LensLinkService onDestroy")
        releaseModules()
        super.onDestroy()
    }

    // ========== 模块初始化 ==========

    private fun initializeModules() {
        val deviceId = prefs.getDeviceId()
        val signalServerUrl = prefs.getSignalServerUrl()

        // 1. 初始化信令客户端
        signalClient = SignalClient(signalServerUrl, createSignalCallback())

        // 2. 初始化 Wi-Fi Direct
        wifiDirectManager = WifiDirectManager(this, deviceId)
        wifiDirectManager.initialize()

        // 3. 初始化 WebRTC
        webRtcManager = WebRtcManager(this, signalClient, IceServerConfig.default())
        webRtcManager.initialize()

        // 4. 初始化摄像头采集器
        cameraCapturer = CameraCapturer(this, this)

        // 5. 初始化录像管理器
        recordingManager = RecordingManager(this)

        // 6. 初始化 HTTP 文件服务
        httpServer = HttpFileServer(prefs.getHttpServerPort(), recordingManager)

        // 7. 初始化网络绑定器
        networkBinder = NetworkBinder(this)
        networkBinder.startListening()

        // 8. 初始化功耗管理器
        powerManager = PowerManager(this)
        powerManager.initialize()
        powerManager.acquireWakeLock()
        powerManager.onPowerSaveChanged = { isSaving ->
            if (isSaving) {
                // 进入省电模式：暂停采集和编码
                cameraCapturer.pause()
                recordingManager.pause()
            } else {
                // 退出省电模式：恢复
                cameraCapturer.resume()
                recordingManager.resume()
            }
        }

        // 启动各模块
        startModules()
    }

    private fun startModules() {
        // 连接信令服务器
        signalClient.connect(prefs.getDeviceId(), DeviceRole.HOME)

        // 创建 Wi-Fi Direct 群组
        wifiDirectManager.createGroup()

        // 启动摄像头
        cameraCapturer.start()

        // 启动录像
        recordingManager.start(cameraCapturer)

        // 启动 HTTP 服务
        httpServer.startServer()

        // 更新功耗状态
        powerManager.onRecordingStateChanged(true)

        LogUtil.i(TAG, "所有模块已启动")
    }

    // ========== 模块释放 ==========

    private fun releaseModules() {
        // 逆序释放
        powerManager.onRecordingStateChanged(false)
        powerManager.release()

        networkBinder.stopListening()

        httpServer.stopServer()

        recordingManager.stop()

        cameraCapturer.stop()

        webRtcManager.release()

        wifiDirectManager.release()

        signalClient.disconnect()

        LogUtil.i(TAG, "所有模块已释放")
    }

    // ========== 信令回调 ==========

    private fun createSignalCallback(): SignalCallback = object : SignalCallback {

        override fun onConnected() {
            LogUtil.i(TAG, "信令服务器已连接")
        }

        override fun onDisconnected(code: Int, reason: String) {
            LogUtil.w(TAG, "信令服务器断开: $code, $reason")
        }

        override fun onOffer(message: com.hpu.lenslink.common.models.SignalMessage) {
            LogUtil.i(TAG, "收到 Offer，来自: ${message.from}")
            webRtcManager.handleOffer(message)
            powerManager.onViewerConnectionChanged(true)
        }

        override fun onAnswer(message: com.hpu.lenslink.common.models.SignalMessage) {
            webRtcManager.handleAnswer(message)
        }

        override fun onCandidate(message: com.hpu.lenslink.common.models.SignalMessage) {
            webRtcManager.handleCandidate(message)
        }

        override fun onLeave(message: com.hpu.lenslink.common.models.SignalMessage) {
            LogUtil.i(TAG, "对端离开: ${message.from}")
            webRtcManager.handleLeave(message)
            powerManager.onViewerConnectionChanged(false)
        }

        override fun onPairRequest(message: com.hpu.lenslink.common.models.SignalMessage) {
            // Home 端自动接受配对请求
            signalClient.sendPairResponse(message.from, true)
            LogUtil.i(TAG, "配对请求已接受: ${message.from}")
        }

        override fun onPairResponse(message: com.hpu.lenslink.common.models.SignalMessage) {
            // Home 端不主动发起配对，通常不收到此消息
        }

        override fun onDeviceOnline(device: com.hpu.lenslink.common.models.DeviceInfo) {
            LogUtil.i(TAG, "设备上线: ${device.uuid} (${device.role})")
        }

        override fun onDeviceOffline(deviceUuid: String) {
            LogUtil.i(TAG, "设备离线: $deviceUuid")
        }

        override fun onUnknownMessage(message: com.hpu.lenslink.common.models.SignalMessage) {
            LogUtil.w(TAG, "未知消息类型: ${message.type}")
        }

        override fun onError(error: String) {
            LogUtil.e(TAG, "信令错误: $error")
        }
    }

    // ========== 前台通知 ==========

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "LensLink Home 服务",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "保持摄像头采集与网络服务运行"
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun startForegroundCompat() {
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("LensLink Home")
            .setContentText("摄像头服务运行中")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Android 14+ 需要指定 foregroundServiceType
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }
}
