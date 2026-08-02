package com.hpu.lenslink.home.storage

import android.content.Context
import com.hpu.lenslink.common.utils.FileUtil
import com.hpu.lenslink.common.utils.LogUtil
import com.hpu.lenslink.common.utils.PrefsUtil
import com.hpu.lenslink.home.capture.AudioCapturer
import com.hpu.lenslink.home.capture.AudioEncoder
import com.hpu.lenslink.home.capture.CameraCapturer
import com.hpu.lenslink.home.capture.MediaMuxerManager
import com.hpu.lenslink.home.capture.VideoEncoder
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 循环录像管理器
 *
 * 负责管理本地循环存储策略：
 * - 录像文件以 MP4 格式存储于手机内部存储
 * - 实现循环覆盖策略：设定总容量上限（默认 50GB），超出后自动删除最早文件
 * - 按时间段分段录制（默认每段 10 分钟），避免单文件过大
 *
 * 该类协调 [CameraCapturer]、[VideoEncoder]、[AudioCapturer]、[AudioEncoder]
 * 和 [MediaMuxerManager] 完成完整的采集 → 编码 → 混流 → 存储链路。
 *
 * @param context 上下文
 * @param segmentDurationMs 单段录像时长（毫秒），默认 10 分钟
 */
class RecordingManager(
    private val context: Context,
    private val segmentDurationMs: Long = 10 * 60 * 1000L // 10 分钟
) {
    private val tag = "RecordingManager"

    /** 录像存储目录 */
    private val storageDir: File by lazy {
        File(context.getExternalFilesDir(null) ?: context.filesDir, "recordings").apply {
            if (!exists()) mkdirs()
        }
    }

    /** 当前正在使用的 Muxer */
    private var currentMuxer: MediaMuxerManager? = null

    /** 视频编码器 */
    private var videoEncoder: VideoEncoder? = null

    /** 音频编码器 */
    private var audioEncoder: AudioEncoder? = null

    /** 音频采集器 */
    private var audioCapturer: AudioCapturer? = null

    /** 摄像头采集器 */
    private var cameraCapturer: CameraCapturer? = null

    /** 是否正在录像 */
    private val isRecording = AtomicBoolean(false)

    /** 是否处于暂停状态（省电模式） */
    @Volatile
    private var isPaused = false

    /** 最大存储容量（字节） */
    private val maxStorageBytes: Long by lazy {
        PrefsUtil.getInstance(context).getMaxStorageBytes()
    }

    /** 分段切换线程 */
    private var segmentThread: Thread? = null

    // ========== 生命周期 ==========

    /**
     * 启动录像。
     *
     * @param cameraCapturer 已初始化的摄像头采集器
     */
    fun start(cameraCapturer: CameraCapturer) {
        if (isRecording.get()) {
            LogUtil.w(tag, "已在录像中，忽略重复启动")
            return
        }

        this.cameraCapturer = cameraCapturer

        // 先执行一次循环清理
        cleanupOldFiles()

        // 开始新的一段录像
        startNewSegment()

        isRecording.set(true)
        LogUtil.i(tag, "录像已启动，存储目录: ${storageDir.absolutePath}, " +
                "上限: ${FileUtil.formatFileSize(maxStorageBytes)}")
    }

    /**
     * 停止录像。
     */
    fun stop() {
        if (!isRecording.getAndSet(false)) return

        isPaused = false

        // 完成当前段
        currentMuxer?.stopAndFinalize()
        currentMuxer = null

        // 释放编码器
        videoEncoder?.stop()
        audioEncoder?.stop()
        audioCapturer?.stop()

        videoEncoder = null
        audioEncoder = null
        audioCapturer = null
        cameraCapturer = null

        LogUtil.i(tag, "录像已停止")
    }

    /**
     * 暂停录像（进入省电模式）。
     * 保留编码器实例，仅暂停输出。
     */
    fun pause() {
        if (!isRecording.get()) return
        isPaused = true
        videoEncoder?.pause()
        audioCapturer?.pause()
        LogUtil.i(tag, "录像已暂停（省电模式）")
    }

    /**
     * 恢复录像。
     */
    fun resume() {
        if (!isRecording.get() || !isPaused) return
        isPaused = false
        videoEncoder?.resume()
        audioCapturer?.resume()
        LogUtil.i(tag, "录像已恢复")
    }

    fun isRecording(): Boolean = isRecording.get()

    // ========== 分段录像 ==========

    /**
     * 启动一段新的录像。
     */
    private fun startNewSegment() {
        val fileName = FileUtil.generateRecordingFileName()
        val outputFile = File(storageDir, fileName)

        // 创建新的 Muxer
        val muxer = MediaMuxerManager(outputFile, 0)
        muxer.prepare()
        currentMuxer = muxer

        // 创建视频编码器
        videoEncoder = VideoEncoder().apply {
            onEncodedFrame = { frame ->
                muxer.writeVideoFrame(frame)
                // TODO: 同时将 H.264 数据送入 WebRTC 管道
            }
            onFormatChanged = { format ->
                muxer.setVideoFormat(format)
            }
            start()
        }

        // 创建音频编码器
        audioEncoder = AudioEncoder().apply {
            onEncodedFrame = { frame ->
                muxer.writeAudioFrame(frame)
            }
            onFormatChanged = { format ->
                muxer.setAudioFormat(format)
            }
            start()
        }

        // 创建音频采集器
        audioCapturer = AudioCapturer().apply {
            onPcmData = { pcm, timestamp ->
                audioEncoder?.feedPcmData(pcm, timestamp)
            }
            start()
        }

        LogUtil.i(tag, "新录像段已启动: $fileName")

        // 启动分段计时器
        scheduleNextSegment()
    }

    /**
     * 定时切换到下一段录像。
     */
    private fun scheduleNextSegment() {
        segmentThread = Thread({
            try {
                Thread.sleep(segmentDurationMs)
                if (isRecording.get() && !isPaused) {
                    rotateSegment()
                }
            } catch (e: InterruptedException) {
                // 正常退出
            }
        }, "RecordingManager-Segment")
        segmentThread?.start()
    }

    /**
     * 切换到下一段录像。
     */
    @Synchronized
    private fun rotateSegment() {
        // 完成当前段
        currentMuxer?.stopAndFinalize()
        currentMuxer = null

        // 停止当前编码器
        videoEncoder?.stop()
        audioEncoder?.stop()
        audioCapturer?.stop()

        // 清理旧文件
        cleanupOldFiles()

        // 启动新段
        startNewSegment()
    }

    // ========== 循环清理 ==========

    /**
     * 清理旧文件，确保总大小不超过上限。
     */
    private fun cleanupOldFiles() {
        val deleted = FileUtil.deleteOldestUntilFit(storageDir, maxStorageBytes)
        if (deleted > 0) {
            val currentSize = FileUtil.getDirTotalSize(storageDir)
            LogUtil.i(tag, "清理完成: 删除 $deleted 个文件, " +
                    "当前总占用: ${FileUtil.formatFileSize(currentSize)}")
        }
    }

    // ========== 文件查询 ==========

    /**
     * 获取所有录像文件列表（按时间排序）。
     */
    fun getRecordingFiles(): List<File> {
        return FileUtil.getVideoFilesSorted(storageDir)
    }

    /**
     * 获取录像存储目录。
     */
    fun storageDirectory(): File = storageDir
}
