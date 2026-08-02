package com.hpu.lenslink.common.models

import com.google.gson.Gson
import com.google.gson.JsonSyntaxException

/**
 * 信令消息体
 *
 * 定义标准 WebSocket 信令协议，用于 Home 端与 Viewer 端通过信令服务器交换
 * SDP（Offer/Answer）和 ICE Candidate 文本数据。
 *
 * JSON 格式：
 * ```json
 * {
 *   "type": "offer|answer|candidate|leave",
 *   "from": "device_uuid_of_sender",
 *   "to": "device_uuid_of_receiver",
 *   "data": {
 *     "sdp": "...",
 *     "candidate": "...",
 *     "sdpMLineIndex": 0
 *   }
 * }
 * ```
 */
data class SignalMessage(
    /** 消息类型 */
    val type: SignalType,
    /** 发送方设备 UUID */
    val from: String,
    /** 接收方设备 UUID */
    val to: String,
    /** 消息数据体（SDP / ICE Candidate 等） */
    val data: SignalData? = null
) {

    /**
     * 将消息序列化为 JSON 字符串。
     */
    fun toJson(): String = Gson().toJson(this)

    companion object {
        private val gson = Gson()

        /**
         * 从 JSON 字符串反序列化为 [SignalMessage]。
         * 解析失败时返回 null。
         */
        fun fromJson(json: String): SignalMessage? {
            return try {
                gson.fromJson(json, SignalMessage::class.java)
            } catch (e: JsonSyntaxException) {
                null
            }
        }
    }
}

/**
 * 信令消息类型
 */
enum class SignalType {
    /** SDP Offer（主动发起连接） */
    OFFER,
    /** SDP Answer（回应 Offer） */
    ANSWER,
    /** ICE Candidate 交换 */
    CANDIDATE,
    /** 对端离开 */
    LEAVE,
    /** 设备上线注册 */
    REGISTER,
    /** 配对请求 */
    PAIR_REQUEST,
    /** 配对响应 */
    PAIR_RESPONSE,
    /** 心跳 Ping */
    PING,
    /** 心跳 Pong */
    PONG
}

/**
 * 信令数据体
 *
 * 包含 SDP 或 ICE Candidate 内容，两者根据消息类型选择填充。
 */
data class SignalData(
    /** SDP 描述文本（Offer/Answer 时填充） */
    val sdp: String? = null,
    /** SDP 类型：offer 或 answer */
    val type: String? = null,
    /** ICE Candidate 候选地址 */
    val candidate: String? = null,
    /** ICE Candidate 的 SDP m-line index */
    val sdpMLineIndex: Int = 0,
    /** ICE Candidate 的 SDP mid */
    val sdpMid: String? = null
)
