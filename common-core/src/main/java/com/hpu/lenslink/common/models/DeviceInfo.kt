package com.hpu.lenslink.common.models

import com.google.gson.Gson
import com.google.gson.JsonSyntaxException

/**
 * 设备信息 Bean
 *
 * 用于设备注册、配对和在线状态查询。
 * 信令服务器仅记录配对关系，不记录 IP 历史。
 *
 * @property uuid 设备唯一 ID
 * @property name 设备名称（如 "小米14 Pro"）
 * @property role 设备角色：home（摄像头端）/ viewer（观看端）
 * @property online 是否在线
 */
data class DeviceInfo(
    val uuid: String,
    val name: String,
    val role: DeviceRole,
    val online: Boolean = false
) {

    fun toJson(): String = Gson().toJson(this)

    companion object {
        private val gson = Gson()

        fun fromJson(json: String): DeviceInfo? {
            return try {
                gson.fromJson(json, DeviceInfo::class.java)
            } catch (e: JsonSyntaxException) {
                null
            }
        }
    }
}

/**
 * 设备角色
 */
enum class DeviceRole {
    /** 摄像头端（手机A） */
    HOME,
    /** 观看端（手机B） */
    VIEWER
}

/**
 * 配对关系信息
 *
 * 描述两个设备的绑定关系，信令服务器用于转发消息时的寻址。
 */
data class PairInfo(
    val homeUuid: String,
    val viewerUuid: String
) {

    fun toJson(): String = Gson().toJson(this)

    companion object {
        fun fromJson(json: String): PairInfo? {
            return try {
                Gson().fromJson(json, PairInfo::class.java)
            } catch (e: JsonSyntaxException) {
                null
            }
        }
    }
}
