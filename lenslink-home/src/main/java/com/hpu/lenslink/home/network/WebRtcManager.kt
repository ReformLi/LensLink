package com.hpu.lenslink.home.network

import android.content.Context
import com.hpu.lenslink.common.models.SignalMessage
import com.hpu.lenslink.common.network.SignalClient
import com.hpu.lenslink.common.utils.LogUtil
import com.hpu.lenslink.common.webrtc.IceServerConfig

/**
 * WebRTC 连接管理器
 *
 * 管理手机A（摄像头端）作为 WebRTC 被动端的连接：
 * - 连接信令服务器，监听远程 Offer 请求
 * - 接收 Viewer 端的 Offer，创建 Answer 回复
 * - 交换 ICE Candidate
 * - 将本地 H.264 视频流推送给远端
 *
 * WebRTC 强制启用 DTLS 加密，防止公网抓包泄露画面。
 *
 * 注意：该类通过 [SignalClient] 与信令服务器通信，
 * 不直接处理网络底层，保持了与信令层解耦。
 *
 * @param context 上下文
 * @param signalClient 信令客户端
 * @param iceServerConfig ICE 服务器配置
 */
class WebRtcManager(
    private val context: Context,
    private val signalClient: SignalClient,
    private val iceServerConfig: IceServerConfig = IceServerConfig.default()
) {
    private val tag = "WebRtcManager"

    // TODO: 当引入 WebRTC 库后，补充 PeerConnectionFactory、VideoTrack 等实现
    // 当前为接口层，确保模块解耦和编译通过

    /** 是否已初始化 */
    @Volatile
    private var isInitialized = false

    /** 当前连接的远端设备 UUID */
    private var remoteDeviceId: String? = null

    /** WebRTC 连接状态回调 */
    var onConnectionStateChanged: ((Boolean) -> Unit)? = null

    /**
     * 初始化 WebRTC。
     * 创建 PeerConnectionFactory，配置音视频源。
     */
    fun initialize(): Boolean {
        if (isInitialized) return true

        // TODO: 初始化 PeerConnectionFactory
        // PeerConnectionFactory.initialize(...)
        // val factory = PeerConnectionFactory.builder().createPeerConnectionFactory()

        isInitialized = true
        LogUtil.i(tag, "WebRTC 已初始化，ICE 服务器: ${iceServerConfig.allUrls()}")
        return true
    }

    /**
     * 处理收到的 SDP Offer。
     * 由 SignalCallback 调用。
     *
     * 1. 设置远端 SDP
     * 2. 创建 Answer
     * 3. 通过信令发送 Answer 给对端
     */
    fun handleOffer(message: SignalMessage) {
        if (!isInitialized) {
            LogUtil.w(tag, "WebRTC 未初始化，忽略 Offer")
            return
        }

        remoteDeviceId = message.from
        LogUtil.i(tag, "收到 Offer，来自: ${message.from}")

        // TODO: 实现 SDP 交换
        // val remoteSdp = SessionDescription(SDP_OFFER, message.data?.sdp ?: "")
        // peerConnection.setRemoteDescription(sdpObserver, remoteSdp)
        // peerConnection.createAnswer(sdpObserver, constraints)
    }

    /**
     * 处理收到的 SDP Answer。
     */
    fun handleAnswer(message: SignalMessage) {
        LogUtil.i(tag, "收到 Answer，来自: ${message.from}")
        // TODO: peerConnection.setRemoteDescription(...)
    }

    /**
     * 处理收到的 ICE Candidate。
     */
    fun handleCandidate(message: SignalMessage) {
        LogUtil.i(tag, "收到 ICE Candidate，来自: ${message.from}")
        val data = message.data ?: return
        // TODO:
        // val candidate = IceCandidate(
        //     data.sdpMid ?: "",
        //     data.sdpMLineIndex,
        //     data.candidate ?: ""
        // )
        // peerConnection.addIceCandidate(candidate)
    }

    /**
     * 处理对端离开。
     * 关闭 PeerConnection，释放资源。
     */
    fun handleLeave(message: SignalMessage) {
        LogUtil.i(tag, "对端离开: ${message.from}")
        closePeerConnection()
    }

    /**
     * 创建本地 ICE Candidate 后，通过信令发送给远端。
     * 由 WebRTC 回调调用。
     */
    private fun sendLocalCandidate(
        to: String,
        candidate: String,
        sdpMLineIndex: Int,
        sdpMid: String?
    ) {
        signalClient.sendCandidate(to, candidate, sdpMLineIndex, sdpMid)
    }

    /**
     * 创建本地 Answer 后，通过信令发送给远端。
     * 由 WebRTC 回调调用。
     */
    private fun sendLocalAnswer(to: String, sdp: String) {
        signalClient.sendAnswer(to, sdp)
    }

    /**
     * 关闭当前 PeerConnection。
     */
    fun closePeerConnection() {
        // TODO: peerConnection?.close()
        // peerConnection = null
        remoteDeviceId = null
        onConnectionStateChanged?.invoke(false)
        LogUtil.i(tag, "PeerConnection 已关闭")
    }

    /**
     * 释放所有 WebRTC 资源。
     */
    fun release() {
        closePeerConnection()
        // TODO: factory.dispose()
        isInitialized = false
        LogUtil.i(tag, "WebRTC 已释放")
    }

    /**
     * 获取当前是否处于中继转发模式（TURN）。
     * UI 层据此提示用户。
     */
    fun isRelayMode(): Boolean {
        // TODO: 通过 PeerConnection 的 ICE 收集状态判断
        return false
    }
}
