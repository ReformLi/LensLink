package com.hpu.lenslink.common.utils

import android.util.Log

/**
 * 统一日志工具类
 *
 * 支持分级（DEBUG / INFO / WARN / ERROR），并可通过 [isLoggable] 配置开关
 * 在 Release 包中自动剔除日志。
 *
 * 使用方式：
 *   LogUtil.d("CameraCapturer", "摄像头已启动")
 *   LogUtil.e("SignalClient", "连接失败", throwable)
 */
object LogUtil {

    /** 全局日志开关，Release 包可置为 false */
    var isLoggable: Boolean = true

    /** 是否在日志中打印线程名 */
    var showThread: Boolean = true

    private const val MAX_TAG_LENGTH = 23

    fun d(tag: String, msg: String) {
        if (isLoggable) Log.d(truncateTag(tag), buildMessage(msg))
    }

    fun i(tag: String, msg: String) {
        if (isLoggable) Log.i(truncateTag(tag), buildMessage(msg))
    }

    fun w(tag: String, msg: String) {
        if (isLoggable) Log.w(truncateTag(tag), buildMessage(msg))
    }

    fun w(tag: String, msg: String, tr: Throwable) {
        if (isLoggable) Log.w(truncateTag(tag), buildMessage(msg), tr)
    }

    fun e(tag: String, msg: String) {
        if (isLoggable) Log.e(truncateTag(tag), buildMessage(msg))
    }

    fun e(tag: String, msg: String, tr: Throwable) {
        if (isLoggable) Log.e(truncateTag(tag), buildMessage(msg), tr)
    }

    private fun truncateTag(tag: String): String {
        return if (tag.length > MAX_TAG_LENGTH) {
            tag.substring(0, MAX_TAG_LENGTH)
        } else {
            tag
        }
    }

    private fun buildMessage(msg: String): String {
        if (!showThread) return msg
        val threadName = Thread.currentThread().name
        return "[$threadName] $msg"
    }
}
