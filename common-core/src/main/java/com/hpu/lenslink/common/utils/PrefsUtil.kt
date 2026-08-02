package com.hpu.lenslink.common.utils

import android.content.Context
import android.content.SharedPreferences
import java.util.UUID

/**
 * 本地存储工具类
 *
 * 基于 SharedPreferences 封装，用于存储设备唯一 ID（UUID）、
 * 用户配置（如分辨率偏好、录像容量上限等）等轻量级数据。
 *
 * 所有读写操作均在调用方的线程中同步执行，适用于小数据量场景。
 */
class PrefsUtil private constructor(
    private val prefs: SharedPreferences
) {
    // ========== 设备唯一 ID ==========

    /**
     * 获取设备唯一 ID，若不存在则自动生成并持久化。
     * 首次启动调用此方法会生成 UUID，后续直接读取缓存值。
     */
    fun getDeviceId(): String {
        var id = prefs.getString(KEY_DEVICE_ID, null)
        if (id == null) {
            id = UUID.randomUUID().toString()
            prefs.edit().putString(KEY_DEVICE_ID, id).apply()
        }
        return id
    }

    // ========== 分辨率偏好 ==========

    /** 获取用户设置的分辨率档位：720p / 1080p */
    fun getResolution(): String {
        return prefs.getString(KEY_RESOLUTION, DEFAULT_RESOLUTION) ?: DEFAULT_RESOLUTION
    }

    fun setResolution(resolution: String) {
        prefs.edit().putString(KEY_RESOLUTION, resolution).apply()
    }

    // ========== 帧率偏好 ==========

    /** 获取用户设置的帧率：15 / 30 */
    fun getFps(): Int {
        return prefs.getInt(KEY_FPS, DEFAULT_FPS)
    }

    fun setFps(fps: Int) {
        prefs.edit().putInt(KEY_FPS, fps).apply()
    }

    // ========== 录像容量上限 ==========

    /** 获取录像总容量上限（字节），默认 50GB */
    fun getMaxStorageBytes(): Long {
        return prefs.getLong(KEY_MAX_STORAGE, DEFAULT_MAX_STORAGE_BYTES)
    }

    fun setMaxStorageBytes(bytes: Long) {
        prefs.edit().putLong(KEY_MAX_STORAGE, bytes).apply()
    }

    // ========== 信令服务器地址 ==========

    /** 获取信令服务器 WebSocket 地址 */
    fun getSignalServerUrl(): String {
        return prefs.getString(KEY_SIGNAL_SERVER_URL, DEFAULT_SIGNAL_SERVER_URL)
            ?: DEFAULT_SIGNAL_SERVER_URL
    }

    fun setSignalServerUrl(url: String) {
        prefs.edit().putString(KEY_SIGNAL_SERVER_URL, url).apply()
    }

    // ========== HTTP 端口 ==========

    /** 获取本地 HTTP 文件服务端口 */
    fun getHttpServerPort(): Int {
        return prefs.getInt(KEY_HTTP_PORT, DEFAULT_HTTP_PORT)
    }

    fun setHttpServerPort(port: Int) {
        prefs.edit().putInt(KEY_HTTP_PORT, port).apply()
    }

    companion object {
        private const val PREFS_NAME = "lenslink_prefs"

        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_RESOLUTION = "resolution"
        private const val KEY_FPS = "fps"
        private const val KEY_MAX_STORAGE = "max_storage_bytes"
        private const val KEY_SIGNAL_SERVER_URL = "signal_server_url"
        private const val KEY_HTTP_PORT = "http_port"

        private const val DEFAULT_RESOLUTION = "720p"
        private const val DEFAULT_FPS = 15
        private const val DEFAULT_MAX_STORAGE_BYTES: Long = 50L * 1024 * 1024 * 1024 // 50GB
        private const val DEFAULT_SIGNAL_SERVER_URL = "ws://192.168.1.100:8080/signal"
        private const val DEFAULT_HTTP_PORT = 8888

        @Volatile
        private var instance: PrefsUtil? = null

        /**
         * 获取单例实例。线程安全。
         * 必须在初始化时传入 [Context]。
         */
        fun getInstance(context: Context): PrefsUtil {
            return instance ?: synchronized(this) {
                instance ?: PrefsUtil(
                    context.applicationContext
                        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                ).also { instance = it }
            }
        }
    }
}
