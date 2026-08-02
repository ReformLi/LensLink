package com.hpu.lenslink.common.network

import com.hpu.lenslink.common.models.DeviceInfo
import com.hpu.lenslink.common.models.SignalMessage

/**
 * 信令回调接口
 *
 * 当 [SignalClient] 收到信令消息时，通过此接口回调上层。
 * 所有回调方法均在主线程执行（OkHttp 的 WebSocket 回调已在主线程）。
 */
interface SignalCallback {

    /**
     * WebSocket 连接成功。
     */
    fun onConnected()

    /**
     * WebSocket 连接断开。
     *
     * @param code 关闭码
     * @param reason 关闭原因
     */
    fun onDisconnected(code: Int, reason: String)

    /**
     * 收到 SDP Offer 请求。
     */
    fun onOffer(message: SignalMessage)

    /**
     * 收到 SDP Answer 回复。
     */
    fun onAnswer(message: SignalMessage)

    /**
     * 收到 ICE Candidate。
     */
    fun onCandidate(message: SignalMessage)

    /**
     * 收到对端离开消息。
     */
    fun onLeave(message: SignalMessage)

    /**
     * 收到配对请求。
     */
    fun onPairRequest(message: SignalMessage)

    /**
     * 收到配对响应。
     */
    fun onPairResponse(message: SignalMessage)

    /**
     * 收到对端设备上线通知（包含设备信息）。
     */
    fun onDeviceOnline(device: DeviceInfo)

    /**
     * 收到对端设备离线通知。
     */
    fun onDeviceOffline(deviceUuid: String)

    /**
     * 收到无法识别的消息类型。
     */
    fun onUnknownMessage(message: SignalMessage)

    /**
     * 连接发生错误。
     */
    fun onError(error: String)
}
