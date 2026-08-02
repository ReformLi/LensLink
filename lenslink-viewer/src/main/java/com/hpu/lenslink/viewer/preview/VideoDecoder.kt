package com.hpu.lenslink.viewer.preview

import android.media.MediaCodec
import android.media.MediaFormat
import android.view.Surface
import com.hpu.lenslink.common.utils.LogUtil
import java.util.concurrent.atomic.AtomicBoolean

/**
 * H.264 视频解码器
 *
 * 接收来自 WebRTC 或 Wi-Fi Direct 传输的 H.264 NAL 数据，
 * 使用 MediaCodec 硬件解码后渲染到指定 [Surface]。
 *
 * 性能目标：
 * - 近程延迟 < 200ms
 * - 远程延迟 < 500ms
 *
 * @param width 视频宽度
 * @param height 视频高度
 * @param surface 渲染目标 Surface（来自 SurfaceView/TextureView）
 */
class VideoDecoder(
    private val width: Int = 1280,
    private val height: Int = 720,
    private val surface: Surface
) {
    private val tag = "VideoDecoder"

    private var decoder: MediaCodec? = null
    private val isDecoding = AtomicBoolean(false)
    private var outputThread: Thread? = null

    /** 实时码率回调（字节/秒） */
    var onBitrateUpdate: ((Long) -> Unit)? = null

    /** 累计接收的字节数 */
    private var totalBytes: Long = 0
    private var lastStatTime: Long = 0

    /**
     * 启动解码器。
     */
    fun start() {
        if (isDecoding.get()) return

        try {
            val format = MediaFormat.createVideoFormat(
                MediaFormat.MIMETYPE_VIDEO_AVC, width, height
            )

            decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            decoder!!.configure(format, surface, null, 0)
            decoder!!.start()

            isDecoding.set(true)
            lastStatTime = System.currentTimeMillis()

            outputThread = Thread(this::outputLoop, "VideoDecoder-Output")
            outputThread?.start()

            LogUtil.i(tag, "视频解码器已启动: ${width}x${height}")
        } catch (e: Exception) {
            LogUtil.e(tag, "视频解码器启动失败", e)
        }
    }

    /**
     * 停止解码器。
     */
    fun stop() {
        if (!isDecoding.getAndSet(false)) return

        try {
            outputThread?.join(3000)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        outputThread = null

        try {
            decoder?.stop()
            decoder?.release()
        } catch (e: Exception) {
            LogUtil.w(tag, "解码器停止异常: ${e.message}")
        }
        decoder = null
        LogUtil.i(tag, "视频解码器已停止")
    }

    /**
     * 送入 H.264 NAL 数据进行解码。
     *
     * @param data H.264 NAL 单元数据
     * @param presentationTimeUs 呈现时间戳（微秒）
     * @param isKeyFrame 是否为关键帧（I 帧）
     */
    fun feedEncodedData(data: ByteArray, presentationTimeUs: Long, isKeyFrame: Boolean) {
        if (!isDecoding.get()) return

        val codec = decoder ?: return

        try {
            val inputIndex = codec.dequeueInputBuffer(10_000L)
            if (inputIndex >= 0) {
                val inputBuffer = codec.getInputBuffer(inputIndex) ?: return
                inputBuffer.clear()
                inputBuffer.put(data)

                val flags = if (isKeyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                codec.queueInputBuffer(
                    inputIndex, 0, data.size, presentationTimeUs, flags
                )

                // 码率统计
                totalBytes += data.size
                updateBitrate()
            }
        } catch (e: Exception) {
            LogUtil.e(tag, "送入解码数据异常", e)
        }
    }

    /**
     * 解码输出循环：持续从 MediaCodec 输出缓冲区取解码后的帧并渲染到 Surface。
     */
    private fun outputLoop() {
        val info = MediaCodec.BufferInfo()
        val codec = decoder ?: return

        while (isDecoding.get()) {
            try {
                val outputIndex = codec.dequeueOutputBuffer(info, 10_000L)
                if (outputIndex >= 0) {
                    // true 表示渲染到 Surface
                    codec.releaseOutputBuffer(outputIndex, true)
                }
            } catch (e: Exception) {
                LogUtil.e(tag, "解码输出循环异常", e)
            }
        }
    }

    /**
     * 更新码率统计。
     */
    private fun updateBitrate() {
        val now = System.currentTimeMillis()
        val elapsed = now - lastStatTime
        if (elapsed >= 1000) { // 每秒更新一次
            val bytesPerSecond = (totalBytes * 1000) / elapsed
            onBitrateUpdate?.invoke(bytesPerSecond)
            totalBytes = 0
            lastStatTime = now
        }
    }

    fun isDecoding(): Boolean = isDecoding.get()
}
