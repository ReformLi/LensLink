package com.hpu.lenslink.viewer.preview

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.AudioTrack
import android.media.AudioManager
import com.hpu.lenslink.common.utils.LogUtil
import java.util.concurrent.atomic.AtomicBoolean

/**
 * AAC 音频解码器与播放器
 *
 * 接收来自 WebRTC 或 Wi-Fi Direct 传输的 AAC 数据，
 * 使用 MediaCodec 硬件解码为 PCM，然后通过 AudioTrack 播放。
 *
 * 参数：
 * - 采样率：44100 Hz
 * - 声道数：单声道
 * - 位深度：16 bit
 *
 * @param sampleRate 采样率
 * @param channelCount 声道数
 */
class AudioDecoderPlayer(
    private val sampleRate: Int = 44_100,
    private val channelCount: Int = 1
) {
    private val tag = "AudioDecoderPlayer"

    private var decoder: MediaCodec? = null
    private var audioTrack: AudioTrack? = null
    private val isDecoding = AtomicBoolean(false)
    private var outputThread: Thread? = null

    /** 最小缓冲区大小 */
    private val minBufferSize: Int by lazy {
        val channelConfig = if (channelCount == 1) {
            AudioFormat.CHANNEL_OUT_MONO
        } else {
            AudioFormat.CHANNEL_OUT_STEREO
        }
        AudioTrack.getMinBufferSize(
            sampleRate, channelConfig, AudioFormat.ENCODING_PCM_16BIT
        )
    }

    /**
     * 启动解码器和播放器。
     */
    fun start() {
        if (isDecoding.get()) return

        try {
            // 初始化 AudioTrack
            val channelConfig = if (channelCount == 1) {
                AudioFormat.CHANNEL_OUT_MONO
            } else {
                AudioFormat.CHANNEL_OUT_STEREO
            }
            audioTrack = AudioTrack(
                AudioManager.STREAM_MUSIC,
                sampleRate,
                channelConfig,
                AudioFormat.ENCODING_PCM_16BIT,
                minBufferSize * 2,
                AudioTrack.MODE_STREAM
            )
            audioTrack?.play()

            // 初始化 MediaCodec 解码器
            val format = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channelCount
            )
            decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            decoder!!.configure(format, null, null, 0)
            decoder!!.start()

            isDecoding.set(true)
            outputThread = Thread(this::outputLoop, "AudioDecoder-Output")
            outputThread?.start()

            LogUtil.i(tag, "音频解码器已启动: ${sampleRate}Hz, ${channelCount}ch")
        } catch (e: Exception) {
            LogUtil.e(tag, "音频解码器启动失败", e)
        }
    }

    /**
     * 停止解码器和播放器。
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
            audioTrack?.stop()
            audioTrack?.release()
        } catch (e: Exception) {
            LogUtil.w(tag, "音频停止异常: ${e.message}")
        }
        decoder = null
        audioTrack = null
        LogUtil.i(tag, "音频解码器已停止")
    }

    /**
     * 送入 AAC 数据进行解码。
     *
     * @param data AAC 数据
     * @param presentationTimeUs 呈现时间戳
     */
    fun feedEncodedData(data: ByteArray, presentationTimeUs: Long) {
        if (!isDecoding.get()) return

        val codec = decoder ?: return
        try {
            val inputIndex = codec.dequeueInputBuffer(10_000L)
            if (inputIndex >= 0) {
                val inputBuffer = codec.getInputBuffer(inputIndex) ?: return
                inputBuffer.clear()
                inputBuffer.put(data)
                codec.queueInputBuffer(inputIndex, 0, data.size, presentationTimeUs, 0)
            }
        } catch (e: Exception) {
            LogUtil.e(tag, "送入 AAC 数据异常", e)
        }
    }

    /**
     * 解码输出循环：从 MediaCodec 取出 PCM 数据写入 AudioTrack 播放。
     */
    private fun outputLoop() {
        val info = MediaCodec.BufferInfo()
        val codec = decoder ?: return

        while (isDecoding.get()) {
            try {
                val outputIndex = codec.dequeueOutputBuffer(info, 10_000L)
                if (outputIndex >= 0) {
                    val buffer = codec.getOutputBuffer(outputIndex) ?: continue
                    val chunk = ByteArray(info.size)
                    buffer.position(info.offset)
                    buffer.get(chunk, 0, info.size)

                    // 写入 AudioTrack 播放
                    audioTrack?.write(chunk, 0, chunk.size)
                    codec.releaseOutputBuffer(outputIndex, false)
                }
            } catch (e: Exception) {
                LogUtil.e(tag, "音频解码输出循环异常", e)
            }
        }
    }

    fun isDecoding(): Boolean = isDecoding.get()
}
