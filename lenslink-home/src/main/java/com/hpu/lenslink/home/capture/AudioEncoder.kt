package com.hpu.lenslink.home.capture

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import com.hpu.lenslink.common.utils.LogUtil
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 音频编码器
 *
 * 使用 MediaCodec 硬编码 AAC。
 * 接收来自 [AudioCapturer] 的 PCM 数据，编码后输出 AAC 数据，
 * 通过 [onEncodedFrame] 回调给 [MediaMuxerManager]。
 *
 * 编码参数：
 * - 编解码器：AAC
 * - 采样率：44100 Hz
 * - 声道数：单声道
 * - 码率：64 kbps（AAC-LC）
 *
 * @param sampleRate 采样率
 * @param channelCount 声道数
 * @param bitrate 码率（bps）
 */
class AudioEncoder(
    private val sampleRate: Int = 44_100,
    private val channelCount: Int = 1,
    private val bitrate: Int = 64_000 // 64kbps
) {
    private val tag = "AudioEncoder"

    private var encoder: MediaCodec? = null
    private val isEncoding = AtomicBoolean(false)

    /** 编码后的帧回调 */
    var onEncodedFrame: ((EncodedFrame) -> Unit)? = null

    /** 编码格式变更回调 */
    var onFormatChanged: ((MediaFormat) -> Unit)? = null

    private var outputThread: Thread? = null

    /**
     * 编码后的音频帧
     *
     * @property buffer  AAC 数据
     * @property presentationTimeUs 呈现时间戳（微秒）
     */
    data class EncodedFrame(
        val buffer: ByteArray,
        val presentationTimeUs: Long
    )

    /**
     * 启动编码器。
     */
    fun start() {
        if (isEncoding.get()) return

        try {
            val format = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                sampleRate,
                channelCount
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE,
                    MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 8192)
            }

            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            encoder!!.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder!!.start()

            isEncoding.set(true)
            outputThread = Thread(this::outputLoop, "AudioEncoder-Output")
            outputThread?.start()

            LogUtil.i(tag, "音频编码器已启动: ${sampleRate}Hz, ${bitrate / 1000}kbps")
        } catch (e: Exception) {
            LogUtil.e(tag, "音频编码器启动失败", e)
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
            LogUtil.w(tag, "音频编码器停止异常: ${e.message}")
        }
        encoder = null
        LogUtil.i(tag, "音频编码器已停止")
    }

    fun isEncoding(): Boolean = isEncoding.get()

    /**
     * 将 PCM 数据送入编码器输入缓冲区。
     */
    fun feedPcmData(pcm: ByteArray, presentationTimeUs: Long) {
        if (!isEncoding.get()) return

        val codec = encoder ?: return
        try {
            val inputIndex = codec.dequeueInputBuffer(10_000L)
            if (inputIndex >= 0) {
                val inputBuffer = codec.getInputBuffer(inputIndex) ?: return
                inputBuffer.clear()
                inputBuffer.put(pcm)

                codec.queueInputBuffer(
                    inputIndex,
                    0,
                    pcm.size,
                    presentationTimeUs,
                    0
                )
            }
        } catch (e: Exception) {
            LogUtil.e(tag, "送入 PCM 数据异常", e)
        }
    }

    /**
     * 编码输出循环。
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

                        val chunk = ByteArray(info.size)
                        buffer.position(info.offset)
                        buffer.get(chunk, 0, info.size)

                        val frame = EncodedFrame(
                            buffer = chunk,
                            presentationTimeUs = info.presentationTimeUs
                        )

                        onEncodedFrame?.invoke(frame)
                        codec.releaseOutputBuffer(outputIndex, false)
                    }
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFormat = codec.outputFormat
                        LogUtil.i(tag, "音频编码格式变更: $newFormat")
                        onFormatChanged?.invoke(newFormat)
                    }
                }
            } catch (e: Exception) {
                LogUtil.e(tag, "音频编码输出循环异常", e)
            }
        }
    }
}
