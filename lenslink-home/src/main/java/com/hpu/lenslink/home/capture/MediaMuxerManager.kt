package com.hpu.lenslink.home.capture

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import com.hpu.lenslink.common.utils.FileUtil
import com.hpu.lenslink.common.utils.LogUtil
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * MP4 混流器管理
 *
 * 将 [VideoEncoder] 和 [AudioEncoder] 输出的 H.264 + AAC 数据混流为 MP4 文件。
 * 一个 [MediaMuxer] 实例对应一个录像文件，支持多文件分段录制。
 *
 * 工作流程：
 * 1. 等待视频和音频编码器都输出格式变更通知
 * 2. 创建 MediaMuxer，添加视频和音频轨道
 * 3. 接收编码后的帧数据，写入 MP4
 * 4. [stopAndFinalize] 时完成混流，输出最终文件
 *
 * @param outputFile 输出 MP4 文件路径
 * @param orientationHint 视频旋转角度提示（0/90/180/270）
 */
class MediaMuxerManager(
    private val outputFile: File,
    private val orientationHint: Int = 0
) {
    private val tag = "MediaMuxerManager"

    private var muxer: MediaMuxer? = null

    /** 视频轨道 index */
    private var videoTrackIndex = -1

    /** 音频轨道 index */
    private var audioTrackIndex = -1

    /** 视频格式是否就绪 */
    @Volatile
    private var videoFormatReady = false

    /** 音频格式是否就绪 */
    @Volatile
    private var audioFormatReady = false

    /** 是否已启动 muxer */
    private val isStarted = AtomicBoolean(false)

    /** 是否已停止 */
    private val isStopped = AtomicBoolean(false)

    /**
     * 初始化 MediaMuxer。
     * 需在收到编码格式变更后调用 [startMuxerIfReady]。
     */
    fun prepare() {
        try {
            // 确保父目录存在
            outputFile.parentFile?.mkdirs()
            muxer = MediaMuxer(
                outputFile.absolutePath,
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            ).also { it.setOrientationHint(orientationHint) }
            LogUtil.i(tag, "MediaMuxer 已准备: ${outputFile.name}")
        } catch (e: Exception) {
            LogUtil.e(tag, "MediaMuxer 初始化失败", e)
        }
    }

    /**
     * 设置视频编码格式。
     * 由 [VideoEncoder] 的 onFormatChanged 回调调用。
     */
    fun setVideoFormat(format: MediaFormat) {
        if (isStarted.get()) {
            LogUtil.w(tag, "Muxer 已启动，无法再设置视频格式")
            return
        }
        videoTrackIndex = muxer?.addTrack(format) ?: -1
        videoFormatReady = true
        LogUtil.i(tag, "视频轨道已添加: index=$videoTrackIndex")
        startMuxerIfReady()
    }

    /**
     * 设置音频编码格式。
     * 由 [AudioEncoder] 的 onFormatChanged 回调调用。
     */
    fun setAudioFormat(format: MediaFormat) {
        if (isStarted.get()) {
            LogUtil.w(tag, "Muxer 已启动，无法再设置音频格式")
            return
        }
        audioTrackIndex = muxer?.addTrack(format) ?: -1
        audioFormatReady = true
        LogUtil.i(tag, "音频轨道已添加: index=$audioTrackIndex")
        startMuxerIfReady()
    }

    /**
     * 检查视频和音频格式是否都已就绪，就绪则启动 muxer。
     */
    private fun startMuxerIfReady() {
        if (videoFormatReady && audioFormatReady && !isStarted.get()) {
            muxer?.start()
            isStarted.set(true)
            LogUtil.i(tag, "MediaMuxer 已启动，开始写入数据")
        }
    }

    /**
     * 写入视频帧。
     */
    fun writeVideoFrame(frame: VideoEncoder.EncodedFrame) {
        if (!isStarted.get() || isStopped.get()) return
        try {
            val buffer = ByteBuffer.wrap(frame.buffer)
            val info = MediaCodec.BufferInfo().apply {
                offset = 0
                size = frame.buffer.size
                presentationTimeUs = frame.presentationTimeUs
                flags = if (frame.isKeyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            }
            muxer?.writeSampleData(videoTrackIndex, buffer, info)
        } catch (e: Exception) {
            LogUtil.e(tag, "写入视频帧失败", e)
        }
    }

    /**
     * 写入音频帧。
     */
    fun writeAudioFrame(frame: AudioEncoder.EncodedFrame) {
        if (!isStarted.get() || isStopped.get()) return
        try {
            val buffer = ByteBuffer.wrap(frame.buffer)
            val info = MediaCodec.BufferInfo().apply {
                offset = 0
                size = frame.buffer.size
                presentationTimeUs = frame.presentationTimeUs
            }
            muxer?.writeSampleData(audioTrackIndex, buffer, info)
        } catch (e: Exception) {
            LogUtil.e(tag, "写入音频帧失败", e)
        }
    }

    /**
     * 完成混流并关闭文件。
     *
     * @return 最终的 MP4 文件
     */
    fun stopAndFinalize(): File {
        if (isStopped.getAndSet(true)) return outputFile

        try {
            if (isStarted.get()) {
                muxer?.stop()
            }
            muxer?.release()
            LogUtil.i(tag, "MediaMuxer 已完成: ${outputFile.name}, " +
                    "大小=${FileUtil.formatFileSize(outputFile.length())}")
        } catch (e: Exception) {
            LogUtil.e(tag, "MediaMuxer 关闭失败", e)
        }
        muxer = null
        return outputFile
    }

    fun isStarted(): Boolean = isStarted.get()
}
