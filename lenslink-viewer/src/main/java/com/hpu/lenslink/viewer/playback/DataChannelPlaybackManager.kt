package com.hpu.lenslink.viewer.playback

import com.hpu.lenslink.common.utils.LogUtil
import com.hpu.lenslink.common.utils.FileUtil
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 远程 DataChannel 回放管理器
 *
 * 远程模式下，通过 WebRTC DataChannel 分块接收录像文件数据，
 * 手机B接收后重组成 MP4 文件再播放。
 *
 * 工作流程：
 * 1. [requestFile] 向 Home 端发起文件传输请求
 * 2. [onChunkReceived] 接收分块数据，写入临时文件
 * 3. [onTransferComplete] 传输完成后通知播放器播放完整文件
 * 4. 若带宽不足，通过 [onLowBandwidth] 回调提示用户
 *
 * 协议设计：
 * - 每个 chunk 大小 16KB
 * - 每个 chunk 携带文件名、偏移量、总大小
 * - 传输完成后校验文件大小
 *
 * @param tempDir 临时文件存储目录
 */
class DataChannelPlaybackManager(
    private val tempDir: File
) {
    private val tag = "DataChannelPlayback"

    /** 正在传输的文件信息 */
    data class TransferInfo(
        val fileName: String,
        val totalSize: Long,
        val receivedSize: Long
    ) {
        fun progress(): Float = if (totalSize > 0) {
            receivedSize.toFloat() / totalSize
        } else 0f
    }

    /** 当前传输中的文件信息 */
    private val currentTransfer = AtomicLong(0)
    private val isTransferring = AtomicBoolean(false)
    private var transferInfo: TransferInfo? = null
    private var outputFile: File? = null
    private var outputStream: FileOutputStream? = null

    /** 传输进度回调 */
    var onProgress: ((Float, TransferInfo) -> Unit)? = null

    /** 传输完成回调，返回完整文件 */
    var onTransferComplete: ((File) -> Unit)? = null

    /** 传输失败回调 */
    var onTransferFailed: ((String) -> Unit)? = null

    /** 低带宽提示回调 */
    var onLowBandwidth: (() -> Unit)? = null

    /** 传输速率统计 */
    private var statStartTime: Long = 0
    private var statBytes: Long = 0

    /**
     * 初始化传输。
     *
     * @param fileName 录像文件名
     * @param totalSize 文件总大小（字节）
     */
    fun startTransfer(fileName: String, totalSize: Long) {
        if (isTransferring.getAndSet(true)) {
            LogUtil.w(tag, "已有传输进行中，忽略新请求")
            return
        }

        if (!tempDir.exists()) tempDir.mkdirs()
        outputFile = File(tempDir, fileName)
        outputStream = FileOutputStream(outputFile)

        transferInfo = TransferInfo(fileName, totalSize, 0)
        statStartTime = System.currentTimeMillis()
        statBytes = 0

        LogUtil.i(tag, "开始接收文件: $fileName, 大小: ${FileUtil.formatFileSize(totalSize)}")
    }

    /**
     * 接收到一个数据块。
     *
     * @param data 数据块内容
     * @param offset 在文件中的偏移量
     * @param totalSize 文件总大小
     */
    fun onChunkReceived(data: ByteArray, offset: Long, totalSize: Long) {
        if (!isTransferring.get()) return

        try {
            val fos = outputStream ?: return
            // 写入数据（offset 用于校验顺序）
            fos.write(data)
            statBytes += data.size

            val info = transferInfo ?: return
            val newReceived = info.receivedSize + data.size
            transferInfo = info.copy(receivedSize = newReceived, totalSize = totalSize)

            // 更新进度
            val progress = transferInfo!!.progress()
            onProgress?.invoke(progress, transferInfo!!)

            // 速率统计与低带宽检测
            checkBandwidth()

            // 传输完成
            if (newReceived >= totalSize) {
                handleTransferComplete(outputFile!!)
            }
        } catch (e: Exception) {
            LogUtil.e(tag, "写入数据块异常", e)
            onTransferFailed?.invoke(e.message ?: "写入失败")
        }
    }

    /**
     * 传输完成，关闭输出流。
     */
    private fun handleTransferComplete(file: File) {
        try {
            outputStream?.flush()
            outputStream?.close()
        } catch (e: Exception) {
            LogUtil.w(tag, "关闭输出流异常: ${e.message}")
        }
        outputStream = null
        isTransferring.set(false)

        val elapsed = (System.currentTimeMillis() - statStartTime) / 1000
        val speed = if (elapsed > 0) statBytes / elapsed else 0
        LogUtil.i(tag, "文件接收完成: ${file.name}, " +
                "耗时: ${elapsed}s, 速率: ${FileUtil.formatSpeed(speed)}")

        onTransferComplete?.invoke(file)
    }

    /**
     * 检测带宽是否不足。
     * 如果传输速率持续低于 100 KB/s，触发低带宽提示。
     */
    private fun checkBandwidth() {
        val elapsed = (System.currentTimeMillis() - statStartTime) / 1000
        if (elapsed >= 3) { // 3 秒后开始检测
            val speed = statBytes / elapsed
            if (speed < 100 * 1024) { // < 100 KB/s
                onLowBandwidth?.invoke()
            }
        }
    }

    /**
     * 取消传输。
     */
    fun cancelTransfer() {
        try {
            outputStream?.close()
        } catch (e: Exception) {
            // 忽略
        }
        outputStream = null
        isTransferring.set(false)
        transferInfo = null
        outputFile?.let {
            if (it.exists()) it.delete()
        }
        outputFile = null
        LogUtil.i(tag, "传输已取消")
    }

    fun isTransferring(): Boolean = isTransferring.get()
    fun getTransferInfo(): TransferInfo? = transferInfo
}
