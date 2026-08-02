package com.hpu.lenslink.home.capture

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import com.hpu.lenslink.common.utils.LogUtil
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 视频编码器
 *
 * 使用 MediaCodec 硬编码 H.264。
 * 接收来自 [CameraCapturer] 的 NV21 帧数据，编码后输出 H.264 NAL 单元，
 * 通过 [onEncodedFrame] 回调给 [MediaMuxerManager] 和 WebRTC 管道。
 *
 * 编码参数：
 * - 编解码器：H.264 (AVC)
 * - 分辨率：720P 或 1080P
 * - 帧率：15 或 30 fps
 * - 码率：自适应（720P = 2Mbps, 1080P = 4Mbps）
 * - 关键帧间隔：2 秒（保证不丢帧）
 *
 * @param width   视频宽度
 * @param height  视频高度
 * @param fps     帧率
 * @param bitrate 目标码率（bps）
 */
class VideoEncoder(
    private val width: Int = 1280,
    private val height: Int = 720,
    private val fps: Int = 15,
    private val bitrate: Int = 2_000_000 // 2Mbps
) {
    private val tag = "VideoEncoder"

    private var encoder: MediaCodec? = null
    private val isEncoding = AtomicBoolean(false)

    /** 编码后的帧数据回调 */
    var onEncodedFrame: ((EncodedFrame) -> Unit)? = null

    /** 线程：用于从编码器输出缓冲区取数据 */
    private var outputThread: Thread? = null

    /**
     * 编码后的视频帧
     *
     * @property buffer  H.264 NAL 数据
     * @property isKeyFrame 是否为关键帧（I 帧）
     * @property presentationTimeUs 呈现时间戳（微秒）
     */
    data class EncodedFrame(
        val buffer: ByteArray,
        val isKeyFrame: Boolean,
        val presentationTimeUs: Long
    )

    /**
     * 启动编码器。
     */
    fun start() {
        if (isEncoding.get()) return

        try {
            val format = MediaFormat.createVideoFormat(
                MediaFormat.MIMETYPE_VIDEO_AVC,
                width,
                height
            ).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                // 关键帧间隔 ≤ 2 秒（帧为单位）
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                // 低延迟优化
                setInteger(MediaFormat.KEY_BITRATE_MODE,
                    MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            }

            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder!!.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder!!.start()

            isEncoding.set(true)

            // 启动输出线程
            outputThread = Thread(this::outputLoop, "VideoEncoder-Output")
            outputThread?.start()

            LogUtil.i(tag, "视频编码器已启动: ${width}x${height}@${fps}fps, ${bitrate / 1000}kbps")
        } catch (e: Exception) {
            LogUtil.e(tag, "视频编码器启动失败", e)
        }
    }

    /**
     * 停止编码器。
     */
    fun stop() {
        if (!isEncoding.getAndSet(false)) return

        try {
            outputThread?.join(3000)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        outputThread = null

        try {
            encoder?.stop()
            encoder?.release()
        } catch (e: Exception) {
            LogUtil.w(tag, "视频编码器停止异常: ${e.message}")
        }
        encoder = null
        LogUtil.i(tag, "视频编码器已停止")
    }

    /**
     * 暂停编码器（不释放资源，仅停止输出线程）。
     * 用于省电模式。
     */
    fun pause() {
        isEncoding.set(false)
        LogUtil.i(tag, "视频编码器已暂停")
    }

    /**
     * 恢复编码器。
     */
    fun resume() {
        if (isEncoding.get()) return
        isEncoding.set(true)
        outputThread = Thread(this::outputLoop, "VideoEncoder-Output")
        outputThread?.start()
        LogUtil.i(tag, "视频编码器已恢复")
    }

    fun isEncoding(): Boolean = isEncoding.get()

    /**
     * 编码输出循环。
     * 持续从 MediaCodec 输出缓冲区取出编码后的 H.264 数据。
     */
    private fun outputLoop() {
        val info = MediaCodec.BufferInfo()
        val codec = encoder ?: return

        while (isEncoding.get()) {
            try {
                val outputIndex = codec.dequeueOutputBuffer(info, 10_000L)
                when {
                    outputIndex >= 0 -> {
                        val buffer = codec.getOutputBuffer(outputIndex) ?: continue

                        // 提取 H.264 数据
                        val chunk = ByteArray(info.size)
                        buffer.position(info.offset)
                        buffer.get(chunk, 0, info.size)

                        // 判断是否为关键帧
                        val isKeyFrame = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0

                        val frame = EncodedFrame(
                            buffer = chunk,
                            isKeyFrame = isKeyFrame,
                            presentationTimeUs = info.presentationTimeUs
                        )

                        // 回调
                        onEncodedFrame?.invoke(frame)

                        codec.releaseOutputBuffer(outputIndex, false)
                    }
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFormat = codec.outputFormat
                        LogUtil.i(tag, "编码格式变更: $newFormat")
                        // 通知 MediaMuxer 添加视频轨道
                        onFormatChanged?.invoke(newFormat)
                    }
                }
            } catch (e: Exception) {
                LogUtil.e(tag, "编码输出循环异常", e)
            }
        }
    }

    /** 编码格式变更回调（用于通知 MediaMuxer 添加轨道） */
    var onFormatChanged: ((MediaFormat) -> Unit)? = null
}
