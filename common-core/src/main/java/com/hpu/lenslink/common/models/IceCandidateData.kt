package com.hpu.lenslink.common.models

import com.google.gson.Gson
import com.google.gson.JsonSyntaxException

/**
 * ICE Candidate 数据
 *
 * 对应 WebRTC ICE Candidate，包含候选地址、SDP m-line index 和 mid。
 * 用于在 Home 和 Viewer 之间通过网络传输 ICE 候选地址。
 *
 * @property candidate SDP candidate 文本
 * @property sdpMLineIndex SDP m-line index
 * @property sdpMid SDP media id
 */
data class IceCandidateData(
    val candidate: String,
    val sdpMLineIndex: Int,
    val sdpMid: String?
) {

    fun toJson(): String = Gson().toJson(this)

    companion object {
        private val gson = Gson()

        fun fromJson(json: String): IceCandidateData? {
            return try {
                gson.fromJson(json, IceCandidateData::class.java)
            } catch (e: JsonSyntaxException) {
                null
            }
        }
    }
}

/**
 * 录像文件信息 Bean
 *
 * 用于 HTTP API `/api/files` 的响应体。
 *
 * @property name 文件名（如 "20260802_140000.mp4"）
 * @property size 文件大小（字节）
 * @property time 可读时间字符串（如 "2026-08-02 14:00:00"）
 */
data class RecordFileInfo(
    val name: String,
    val size: Long,
    val time: String
)

/**
 * HTTP API 文件列表响应
 *
 * @property code 状态码（0 = 成功）
 * @property data 文件列表
 */
data class FileListResponse(
    val code: Int,
    val data: List<RecordFileInfo>
)
