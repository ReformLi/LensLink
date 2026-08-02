package com.hpu.lenslink.common.network

import android.os.Handler
import android.os.Looper
import com.google.gson.Gson
import com.hpu.lenslink.common.models.DeviceInfo
import com.hpu.lenslink.common.models.DeviceRole
import com.hpu.lenslink.common.models.SignalData
import com.hpu.lenslink.common.models.SignalMessage
import com.hpu.lenslink.common.models.SignalType
import com.hpu.lenslink.common.utils.LogUtil
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * WebSocket 信令客户端
 *
 * 封装 WebSocket 连接管理、重连机制、心跳保活（Ping/Pong），
 * 以及统一的信令消息发送与回调接口。
 *
 * 核心功能：
 * - 连接信令服务器，支持自动重连（指数退避）
 * - 注册设备 UUID 和角色
 * - 发送 SDP Offer/Answer 和 ICE Candidate
 * - 心跳保活：每 [heartbeatIntervalMs] 发送 Ping，超时判定连接断开
 *
 * 使用方式：
 * ```kotlin
 * val client = SignalClient("ws://server:8080/signal", callback)
 * client.connect(deviceId, DeviceRole.HOME)
 * client.sendOffer(targetUuid, sdp)
 * ```
 *
 * @param serverUrl 信令服务器 WebSocket 地址
 * @param callback  信令回调
 */
class SignalClient(
    private val serverUrl: String,
    private val callback: SignalCallback
) {
    private val tag = "SignalClient"

    private val gson = Gson()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val isConnecting = AtomicBoolean(false)

    private var client: OkHttpClient? = null
    private var webSocket: WebSocket? = null

    /** 当前设备 UUID */
    private var deviceId: String? = null

    /** 当前设备角色 */
    private var deviceRole: DeviceRole? = null

    /** 心跳间隔（毫秒），默认 15 秒 */
    var heartbeatIntervalMs: Long = 15_000L

    /** 重连最大间隔（毫秒），默认 30 秒 */
    var maxReconnectIntervalMs: Long = 30_000L

    /** 当前重连次数 */
    private var reconnectCount = 0

    /** 是否已主动关闭（主动关闭不触发重连） */
    private var isManuallyClosed = false

    /** 心跳检查 Runnable */
    private val heartbeatRunnable = object : Runnable {
        override fun run() {
            val ws = webSocket
            if (ws != null) {
                val msg = SignalMessage(
                    type = SignalType.PING,
                    from = deviceId ?: "",
                    to = ""
                )
                ws.send(msg.toJson())
                LogUtil.d(tag, "发送心跳 Ping")
            }
            mainHandler.postDelayed(this, heartbeatIntervalMs)
        }
    }

    /**
     * 连接信令服务器。
     *
     * 连接成功后会自动发送 REGISTER 消息注册设备。
     *
     * @param deviceId 设备唯一 UUID
     * @param role     设备角色
     */
    fun connect(deviceId: String, role: DeviceRole) {
        if (isConnecting.get()) {
            LogUtil.w(tag, "正在连接中，忽略重复请求")
            return
        }

        this.deviceId = deviceId
        this.deviceRole = role
        this.isManuallyClosed = false
        this.reconnectCount = 0

        doConnect()
    }

    /**
     * 主动断开连接，不触发重连。
     */
    fun disconnect() {
        isManuallyClosed = true
        mainHandler.removeCallbacks(heartbeatRunnable)
        webSocket?.close(1000, "Normal closure")
        webSocket = null
        isConnecting.set(false)
    }

    /**
     * 是否已连接。
     */
    fun isConnected(): Boolean {
        return webSocket != null && !isConnecting.get()
    }

    // ========== 主动发送信令 ==========

    /**
     * 发送 SDP Offer。
     *
     * @param to   目标设备 UUID
     * @param sdp   SDP 描述文本
     */
    fun sendOffer(to: String, sdp: String) {
        send(SignalMessage(
            type = SignalType.OFFER,
            from = deviceId ?: "",
            to = to,
            data = SignalData(sdp = sdp, type = "offer")
        ))
    }

    /**
     * 发送 SDP Answer。
     *
     * @param to   目标设备 UUID
     * @param sdp   SDP 描述文本
     */
    fun sendAnswer(to: String, sdp: String) {
        send(SignalMessage(
            type = SignalType.ANSWER,
            from = deviceId ?: "",
            to = to,
            data = SignalData(sdp = sdp, type = "answer")
        ))
    }

    /**
     * 发送 ICE Candidate。
     *
     * @param to             目标设备 UUID
     * @param candidate      candidate 文本
     * @param sdpMLineIndex  m-line index
     * @param sdpMid         mid
     */
    fun sendCandidate(
        to: String,
        candidate: String,
        sdpMLineIndex: Int,
        sdpMid: String?
    ) {
        send(SignalMessage(
            type = SignalType.CANDIDATE,
            from = deviceId ?: "",
            to = to,
            data = SignalData(
                candidate = candidate,
                sdpMLineIndex = sdpMLineIndex,
                sdpMid = sdpMid
            )
        ))
    }

    /**
     * 发送离开消息。
     */
    fun sendLeave(to: String) {
        send(SignalMessage(
            type = SignalType.LEAVE,
            from = deviceId ?: "",
            to = to
        ))
    }

    /**
     * 发送配对请求。
     */
    fun sendPairRequest(to: String) {
        send(SignalMessage(
            type = SignalType.PAIR_REQUEST,
            from = deviceId ?: "",
            to = to
        ))
    }

    /**
     * 发送配对响应。
     *
     * @param to       目标设备 UUID
     * @param accepted 是否接受配对
     */
    fun sendPairResponse(to: String, accepted: Boolean) {
        send(SignalMessage(
            type = SignalType.PAIR_RESPONSE,
            from = deviceId ?: "",
            to = to,
            data = SignalData(sdp = accepted.toString())
        ))
    }

    // ========== 内部实现 ==========

    private fun doConnect() {
        isConnecting.set(true)

        if (client == null) {
            client = OkHttpClient.Builder()
                .pingInterval(heartbeatIntervalMs, TimeUnit.MILLISECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS) // WebSocket 不超时
                .build()
        }

        LogUtil.i(tag, "连接信令服务器: $serverUrl")

        val request = Request.Builder().url(serverUrl).build()
        client!!.newWebSocket(request, object : WebSocketListener() {

            override fun onOpen(webSocket: WebSocket, response: Response) {
                LogUtil.i(tag, "WebSocket 已连接")
                this@SignalClient.webSocket = webSocket
                isConnecting.set(false)
                reconnectCount = 0

                // 发送注册消息
                registerDevice(webSocket)

                // 启动心跳
                mainHandler.postDelayed(heartbeatRunnable, heartbeatIntervalMs)

                mainHandler.post { callback.onConnected() }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleTextMessage(text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                handleTextMessage(bytes.utf8())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                LogUtil.i(tag, "WebSocket 正在关闭: $code, $reason")
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                LogUtil.i(tag, "WebSocket 已关闭: $code, $reason")
                cleanup()
                mainHandler.post { callback.onDisconnected(code, reason) }
                tryReconnect()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                LogUtil.e(tag, "WebSocket 连接失败", t)
                cleanup()
                val errorMsg = t.message ?: "Unknown error"
                mainHandler.post { callback.onError(errorMsg) }
                tryReconnect()
            }
        })
    }

    /**
     * 发送 REGISTER 消息注册设备。
     */
    private fun registerDevice(ws: WebSocket) {
        val id = deviceId ?: return
        val role = deviceRole ?: return

        val msg = SignalMessage(
            type = SignalType.REGISTER,
            from = id,
            to = "",
            data = SignalData(
                sdp = DeviceInfo(
                    uuid = id,
                    name = android.os.Build.MODEL,
                    role = role,
                    online = true
                ).toJson()
            )
        )
        ws.send(msg.toJson())
        LogUtil.i(tag, "已发送注册: deviceId=$id, role=$role")
    }

    /**
     * 解析并分发收到的文本消息。
     */
    private fun handleTextMessage(text: String) {
        LogUtil.d(tag, "收到消息: $text")
        val message = SignalMessage.fromJson(text) ?: run {
            LogUtil.w(tag, "无法解析消息: $text")
            return
        }

        // PONG 是心跳响应，不回调上层
        if (message.type == SignalType.PONG) {
            LogUtil.d(tag, "收到心跳 Pong")
            return
        }

        mainHandler.post { dispatchMessage(message) }
    }

    /**
     * 将消息分发到对应回调。
     */
    private fun dispatchMessage(message: SignalMessage) {
        when (message.type) {
            SignalType.OFFER -> callback.onOffer(message)
            SignalType.ANSWER -> callback.onAnswer(message)
            SignalType.CANDIDATE -> callback.onCandidate(message)
            SignalType.LEAVE -> callback.onLeave(message)
            SignalType.PAIR_REQUEST -> callback.onPairRequest(message)
            SignalType.PAIR_RESPONSE -> callback.onPairResponse(message)
            SignalType.REGISTER -> {
                // 对端设备上线通知
                message.data?.sdp?.let { json ->
                    DeviceInfo.fromJson(json)?.let { callback.onDeviceOnline(it) }
                }
            }
            SignalType.PING -> {
                // 响应心跳
                val pong = SignalMessage(
                    type = SignalType.PONG,
                    from = deviceId ?: "",
                    to = message.from
                )
                webSocket?.send(pong.toJson())
            }
            else -> callback.onUnknownMessage(message)
        }
    }

    /**
     * 发送消息的统一入口。
     */
    private fun send(message: SignalMessage) {
        val ws = webSocket
        if (ws == null) {
            LogUtil.w(tag, "WebSocket 未连接，无法发送: ${message.type}")
            return
        }
        val json = message.toJson()
        val success = ws.send(json)
        if (!success) {
            LogUtil.w(tag, "消息发送失败: ${message.type}")
        }
    }

    /**
     * 清理连接状态。
     */
    private fun cleanup() {
        mainHandler.removeCallbacks(heartbeatRunnable)
        webSocket = null
        isConnecting.set(false)
    }

    /**
     * 自动重连（指数退避）。
     */
    private fun tryReconnect() {
        if (isManuallyClosed) {
            LogUtil.i(tag, "已主动关闭，不重连")
            return
        }

        reconnectCount++
        val delay = calculateBackoff(reconnectCount)
        LogUtil.i(tag, "将在 ${delay}ms 后重连（第 $reconnectCount 次）")

        mainHandler.postDelayed({
            if (!isManuallyClosed) {
                doConnect()
            }
        }, delay)
    }

    /**
     * 计算指数退避时间。
     * 1s, 2s, 4s, 8s, 16s, 30s, 30s, ...
     */
    private fun calculateBackoff(count: Int): Long {
        val base = 1000L * (1L shl (count - 1)) // 2^(n-1) 秒
        return minOf(base, maxReconnectIntervalMs)
    }
}
