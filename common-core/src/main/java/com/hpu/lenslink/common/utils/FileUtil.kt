package com.hpu.lenslink.common.utils

import java.io.File
import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 文件工具类
 *
 * 提供文件大小格式化、录像文件按时间排序、循环删除最旧文件等通用文件操作。
 * 主要服务于 [RecordingManager] 的循环存储策略。
 */
object FileUtil {

    private val sizeFormat = DecimalFormat("0.00")
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
    private val fileDateFormat = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())

    /**
     * 将字节大小格式化为人类可读字符串。
     * 例如：10485760 → "10.00 MB"
     */
    fun formatFileSize(bytes: Long): String {
        val kb = bytes.toDouble() / 1024
        val mb = kb / 1024
        val gb = mb / 1024
        return when {
            gb >= 1 -> "${sizeFormat.format(gb)} GB"
            mb >= 1 -> "${sizeFormat.format(mb)} MB"
            kb >= 1 -> "${sizeFormat.format(kb)} KB"
            else -> "$bytes B"
        }
    }

    /**
     * 获取目录下所有 MP4 文件，按文件名（时间戳）升序排列。
     * 文件名格式为 "yyyyMMdd_HHmmss.mp4"，最早录像排在最前。
     *
     * @param dir 目标目录
     * @return 排序后的文件列表，目录不存在时返回空列表
     */
    fun getVideoFilesSorted(dir: File): List<File> {
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".mp4") }
            ?.sortedBy { it.name }
            ?: emptyList()
    }

    /**
     * 计算目录下所有文件的总大小（字节）。
     */
    fun getDirTotalSize(dir: File): Long {
        if (!dir.exists() || !dir.isDirectory) return 0L
        return dir.listFiles { f -> f.isFile }
            ?.sumOf { it.length() }
            ?: 0L
    }

    /**
     * 循环删除最旧的文件，直到目录总大小低于 [maxBytes]。
     *
     * @param dir 目标目录
     * @param maxBytes 容量上限（字节）
     * @return 实际删除的文件数量
     */
    fun deleteOldestUntilFit(dir: File, maxBytes: Long): Int {
        var deletedCount = 0
        var totalSize = getDirTotalSize(dir)
        if (totalSize <= maxBytes) return 0

        val files = getVideoFilesSorted(dir) // 升序，最旧的在最前
        for (file in files) {
            if (totalSize <= maxBytes) break
            val size = file.length()
            if (file.delete()) {
                totalSize -= size
                deletedCount++
                LogUtil.i("FileUtil", "循环删除: ${file.name} (${formatFileSize(size)})")
            }
        }
        return deletedCount
    }

    /**
     * 生成录像文件名，格式为 "yyyyMMdd_HHmmss.mp4"。
     */
    fun generateRecordingFileName(): String {
        return "${fileDateFormat.format(Date())}.mp4"
    }

    /**
     * 将文件名中的时间戳解析为可读格式。
     * 例如：20260802_140000.mp4 → 2026-08-02 14:00:00
     */
    fun parseFileTime(fileName: String): String {
        return try {
            val nameWithoutExt = fileName.removeSuffix(".mp4")
            val parsed = fileDateFormat.parse(nameWithoutExt)
            parsed?.let { dateFormat.format(it) } ?: fileName
        } catch (e: Exception) {
            fileName
        }
    }

    /**
     * 格式化传输速率。
     * 例如：1024 → "1.00 KB/s"
     */
    fun formatSpeed(bytesPerSecond: Long): String {
        return "${formatFileSize(bytesPerSecond)}/s"
    }
}
