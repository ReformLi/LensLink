package com.hpu.lenslink.common.webrtc

import com.hpu.lenslink.common.utils.LogUtil

/**
 * ICE 服务器配置
 *
 * 统一管理 STUN/TURN 服务器配置，供 Home 和 Viewer 两端的 WebRTC 连接使用。
 * 默认使用 Google 公开 STUN 服务器，可选配置 TURN 服务器用于穿透保底。
 *
 * 使用方式：
 * ```kotlin
 * val config = IceServerConfig.Builder()
 *     .addStunServer("stun:stun.l.google.com:19302")
 *     .addTurnServer("turn:turn.example.com:3478", "username", "credential")
 *     .build()
 * ```
 *
 * 注意：TURN 服务器必须配置最大转发带宽（如 2Mbps），防止恶意流量攻击。
 */
data class IceServerConfig(
    /** STUN 服务器列表 */
    val stunServers: List<String>,
    /** TURN 服务器列表 */
    val turnServers: List<TurnServerConfig>
) {
    /**
     * 判断是否配置了 TURN 服务器。
     */
    fun hasTurnServer(): Boolean = turnServers.isNotEmpty()

    /**
     * 返回所有服务器地址（STUN + TURN）。
     */
    fun allUrls(): List<String> {
        val urls = mutableListOf<String>()
        urls.addAll(stunServers)
        urls.addAll(turnServers.map { it.url })
        return urls
    }

    companion object {
        private const val TAG = "IceServerConfig"

        /** 默认 Google 公开 STUN 服务器 */
        const val DEFAULT_STUN = "stun:stun.l.google.com:19302"

        /**
         * 返回默认配置（仅 STUN，无 TURN）。
         */
        fun default(): IceServerConfig = IceServerConfig(
            stunServers = listOf(DEFAULT_STUN),
            turnServers = emptyList()
        )

        /**
         * 从 SharedPreferences 读取配置（通过 PrefsUtil 调用）。
         * 如果没有配置 TURN，则只使用 STUN。
         */
        fun fromPrefs(
            stunUrls: String?,
            turnUrl: String?,
            turnUsername: String?,
            turnCredential: String?
        ): IceServerConfig {
            val builder = Builder()
            // 添加 STUN
            if (stunUrls.isNullOrEmpty()) {
                builder.addStunServer(DEFAULT_STUN)
            } else {
                stunUrls.split(",").forEach { builder.addStunServer(it.trim()) }
            }
            // 添加 TURN（可选）
            if (!turnUrl.isNullOrEmpty() && !turnUsername.isNullOrEmpty()) {
                builder.addTurnServer(turnUrl, turnUsername, turnCredential ?: "")
                LogUtil.i(TAG, "已配置 TURN: $turnUrl")
            }
            return builder.build()
        }
    }

    /**
     * TURN 服务器配置
     *
     * @property url     TURN 地址（如 "turn:turn.example.com:3478"）
     * @property username 用户名
     * @property credential 凭据
     */
    data class TurnServerConfig(
        val url: String,
        val username: String,
        val credential: String
    )

    /**
     * 构建器
     */
    class Builder {
        private val stunServers = mutableListOf<String>()
        private val turnServers = mutableListOf<TurnServerConfig>()

        fun addStunServer(url: String): Builder {
            stunServers.add(url)
            return this
        }

        fun addTurnServer(url: String, username: String, credential: String): Builder {
            turnServers.add(TurnServerConfig(url, username, credential))
            return this
        }

        fun build(): IceServerConfig = IceServerConfig(
            stunServers = stunServers.ifEmpty { listOf(DEFAULT_STUN) },
            turnServers = turnServers
        )
    }
}
