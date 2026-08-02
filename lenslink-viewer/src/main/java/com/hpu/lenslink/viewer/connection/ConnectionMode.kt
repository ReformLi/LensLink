package com.hpu.lenslink.viewer.connection

/**
 * 连接模式枚举
 *
 * 对应观看端三档手动连接开关：
 * - [LOCAL]：近程模式，强制扫描 Wi-Fi Direct，禁用 WebRTC
 * - [REMOTE]：远程模式，强制发起 WebRTC 信令，禁用 Wi-Fi Direct 扫描
 * - [SMART]：智能模式（默认），先尝试 Wi-Fi Direct，超时 5 秒后自动降级至远程
 *
 * @property displayName UI 层显示的名称
 */
enum class ConnectionMode(val displayName: String) {
    /** 近程模式：Wi-Fi Direct 直连 */
    LOCAL("近程模式"),

    /** 远程模式：WebRTC 信令连接 */
    REMOTE("远程模式"),

    /** 智能模式：先 Wi-Fi Direct，超时降级 */
    SMART("智能模式");

    /**
     * 当前模式是否使用 Wi-Fi Direct。
     */
    fun usesWifiDirect(): Boolean = this == LOCAL || this == SMART

    /**
     * 当前模式是否使用 WebRTC。
     */
    fun usesWebRtc(): Boolean = this == REMOTE || this == SMART
}
