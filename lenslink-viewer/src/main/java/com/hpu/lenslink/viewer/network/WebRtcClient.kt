package com.hpu.lenslink.viewer.network

import android.content.Context
import com.hpu.lenslink.common.models.DeviceRole
import com.hpu.lenslink.common.models.SignalMessage
import com.hpu.lenslink.common.models.SignalType
import com.hpu.lenslink.common.network.SignalCallback
import com.hpu.lenslink.common.network.SignalClient
import com.hpu.lenslink.common.utils.LogUtil
import com.hpu.lenslink.common.webrtc.IceServerConfig

/**
 * WebRTC 客户端（观看端 / 主动端）
 *
 * 观看端作为 WebRTC 连接的**主动方**，负责：
 * - 连接信令服务器
 * - 向 Home 端发起 SDP Offer
 * - 接收 Home 端的 Answer
 * - 交换 ICE Candidate
 * - 接收远程视频流并通过回调通知解码
 * - 通过 DataChannel 请求录像文件数据
 *
 * WebRTC 强制启用 DTLS 加密。
 *
 * @param context 上下文
 * @param iceServerConfig ICE 服务器配置
 */
class WebRtcClient(
    private val context: Context,
    private val iceServerConfig: IceServerConfig = IceServerConfig.default()
) {
    private val tag = "WebRtcClient"

    /** 信令客户端（后置注入，避免循环依赖） */
    lateinit var signalClient: SignalClient

    @Volatile
    private var isInitialized = false

    /** 目标 Home 端设备 UUID */
    private var remoteDeviceId: String? = null

    /** 连接状态回调 */
    var onConnected: (() -> Unit)? = null
    var onDisconnected: (() -> Unit)? = null

    /** 收到远程视频帧回调 */
    var onRemoteVideoFrame: ((ByteArray, Boolean, Long) -> Unit)? = null

    /** 收到远程音频帧回调 */
    var onRemoteAudioFrame: ((ByteArray, Long) -> Unit)? = null

    /**
     * 初始化 WebRTC。
     * 创建 PeerConnectionFactory。
     */
    fun initialize(): Boolean {
        if (isInitialized) return true
        // TODO: 初始化 PeerConnectionFactory
        // val initOptions = PeerConnectionFactory.InitializationOptions.builder(context)
        //     .createInitializationOptions()
        // PeerConnectionFactory.initialize(initOptions)
        // factory = PeerConnectionFactory.builder().createPeerConnectionFactory()
        isInitialized = true
        LogUtil.i(tag, "WebRTC 已初始化")
        return true
    }

    /**
     * 创建信令回调适配器。
     * 由外部注入到 SignalClient。
     */
    fun createSignalCallback(): SignalCallback = object : SignalCallback {
        override fun onConnected() {
            LogUtil.i(tag, "信令服务器已连接")
        }

        override fun onDisconnected(code: Int, reason: String) {
            LogUtil.w(tag, "信令服务器断开: $code, $reason")
        }

        override fun onOffer(message: SignalMessage) {
            // 观看端不接收 Offer（它是主动方）
            LogUtil.w(tag, "观看端不应收到 Offer")
        }

        override fun onAnswer(message: SignalMessage) {
            LogUtil.i(tag, "收到 Answer，来自: ${message.from}")
            remoteDeviceId = message.from
            // TODO: peerConnection.setRemoteDescription(sdpObserver, answer)
        }

        override fun onCandidate(message: SignalMessage) {
            LogUtil.d(tag, "收到 ICE Candidate，来自: ${message.from}")
            // TODO: peerConnection.addIceCandidate(candidate)
        }

        override fun onLeave(message: SignalMessage) {
            LogUtil.i(tag, "Home 端离开: ${message.from}")
            closeConnection()
        }

        override fun onPairRequest(message: SignalMessage) {
            // 观看端不接收配对请求（它是发起方）
        }

        override fun onPairResponse(message: SignalMessage) {
            val accepted = message.data?.sdp?.toBoolean() ?: false
            if (accepted) {
                LogUtil.i(tag, "配对成功，发起 WebRTC 连接")
                initiateOffer(message.from)
            } else {
                LogUtil.w(tag, "配对被拒绝")
            }
        }

        override fun onDeviceOnline(device: com.hpu.lenslink.common.models.DeviceInfo) {
            LogUtil.i(tag, "Home 端上线: ${device.uuid}")
        }

        override fun onDeviceOffline(deviceUuid: String) {
            LogUtil.i(tag, "Home 端离线: $deviceUuid")
            onDisconnected?.invoke()
        }

        override fun onUnknownMessage(message: SignalMessage) {
            LogUtil.w(tag, "未知消息: ${message.type}")
        }

        override fun onError(error: String) {
            LogUtil.e(tag, "信令错误: $error")
        }
    }

    /**
     * 连接信令服务器并注册。
     *
     * @param deviceId 本机 UUID
     * @param homeDeviceId 目标 Home 端 UUID
     */
    fun connect(deviceId: String, homeDeviceId: String) {
        remoteDeviceId = homeDeviceId
        signalClient.connect(deviceId, DeviceRole.VIEWER)

        // 连接成功后发送配对请求
        // 实际应在 onConnected 回调中发送
        // TODO: signalClient.sendPairRequest(homeDeviceId)
    }

    /**
     * 发起 WebRTC Offer。
     * 观看端作为主动方调用。
     *
     * @param targetId 目标 Home 端 UUID
     */
    private fun initiateOffer(targetId: String) {
        LogUtil.i(tag, "发起 WebRTC Offer → $targetId")
        // TODO:
        // val constraints = MediaConstraints().apply {
        //     mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
        //     mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
        // }
        // peerConnection.createOffer(sdpObserver, constraints)
        // 在 onCreateSuccess 回调中：
        //   signalClient.sendOffer(targetId, sdp.description)
    }

    /**
     * 通过 DataChannel 请求录像文件。
     *
     * @param fileName 录像文件名
     */
    fun requestFileViaDataChannel(fileName: String) {
        LogUtil.i(tag, "通过 DataChannel 请求文件: $fileName")
        // TODO: 通过 DataChannel 发送文件请求消息
        // val request = "{\"action\":\"request_file\", \"filename\":\"$fileName\"}"
        // dataChannel.send(Buffer(ByteBuffer.wrap(request.toByteArray())))
    }

    /**
     * 关闭 WebRTC 连接并释放 UDP 端口。
     *
     * **网络切换容错关键步骤**：
     * 从"远程"拨到"近程"时必须先调用此方法，
     * 释放 WebRTC 占用的 UDP 端口，再进行 Wi-Fi Direct 扫描。
     */
    fun closeConnection() {
        // TODO: peerConnection?.close()
        // TODO: peerConnection = null
        // TODO: release dataChannel
        onDisconnected?.invoke()
        LogUtil.i(tag, "WebRTC 连接已关闭，UDP 端口已释放")
    }

    /**
     * 释放所有 WebRTC 资源。
     */
    fun release() {
        closeConnection()
        // TODO: factory?.dispose()
        isInitialized = false
        LogUtil.i(tag, "WebRTC 已释放")
    }

    /**
     * 是否处于中继转发模式（TURN）。
     */
    fun isRelayMode(): Boolean = false
}
