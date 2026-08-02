package com.hpu.lenslink.home.capture

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.hpu.lenslink.common.utils.LogUtil
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 音频采集器
 *
 * 使用 AudioRecord 采集麦克风音频（PCM），供 [AudioEncoder] 进行 AAC 编码。
 * 采集参数：
 * - 采样率：44100 Hz
 * - 声道数：单声道
 * - 位深度：16 bit
 *
 * 采集的 PCM 数据通过 [onPcmData] 回调给编码器。
 *
 * @param sampleRate 采样率（默认 44100）
 * @param channelCount 声道数（默认 1 = 单声道）
 */
class AudioCapturer(
    private val sampleRate: Int = 44_100,
    private val channelCount: Int = 1
) {
    private val tag = "AudioCapturer"

    private var audioRecord: AudioRecord? = null
    private var captureThread: Thread? = null
    private val isCapturing = AtomicBoolean(false)

    /** PCM 数据回调 */
    var onPcmData: ((ByteArray, Long) -> Unit)? = null

    /** 缓冲区大小 */
    private var bufferSize: Int = 0

    /**
     * 启动音频采集。
     */
    fun start() {
        if (isCapturing.get()) return

        val channelConfig = if (channelCount == 1) {
            AudioFormat.CHANNEL_IN_MONO
        } else {
            AudioFormat.CHANNEL_IN_STEREO
        }

        bufferSize = AudioRecord.getMinBufferSize(
            sampleRate,
            channelConfig,
            AudioFormat.ENCODING_PCM_16BIT
        ).let { if (it > 0) it * 2 else 8192 }

        try {
            audioRecord = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                channelConfig,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )

            if (audioRecord?.state != AudioRecord.STATE_INITIALIZED) {
                LogUtil.e(tag, "AudioRecord 初始化失败")
                return
            }

            audioRecord?.startRecording()
            isCapturing.set(true)

            captureThread = Thread(this::captureLoop, "AudioCapturer-Thread")
            captureThread?.start()

            LogUtil.i(tag, "音频采集已启动: ${sampleRate}Hz, ${channelCount}ch")
        } catch (e: Exception) {
            LogUtil.e(tag, "音频采集启动失败", e)
        }
    }

    /**
     * 停止音频采集。
     */
    fun stop() {
        if (!isCapturing.getAndSet(false)) return

        try {
            captureThread?.join(3000)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        captureThread = null

        try {
            audioRecord?.stop()
            audioRecord?.release()
        } catch (e: Exception) {
            LogUtil.w(tag, "音频采集停止异常: ${e.message}")
        }
        audioRecord = null
        LogUtil.i(tag, "音频采集已停止")
    }

    /**
     * 暂停采集（用于省电模式）。
     */
    fun pause() {
        isCapturing.set(false)
        LogUtil.i(tag, "音频采集已暂停")
    }

    /**
     * 恢复采集。
     */
    fun resume() {
        if (isCapturing.get()) return
        isCapturing.set(true)
        captureThread = Thread(this::captureLoop, "AudioCapturer-Thread")
        captureThread?.start()
        LogUtil.i(tag, "音频采集已恢复")
    }

    /**
     * 采集循环：持续从 AudioRecord 读取 PCM 数据。
     */
    private fun captureLoop() {
        val buffer = ByteArray(bufferSize)

        while (isCapturing.get()) {
            val read = audioRecord?.read(buffer, 0, buffer.size) ?: -1
            if (read > 0) {
                val data = buffer.copyOf(read)
                val timestamp = System.nanoTime() / 1000 // 转微秒
                onPcmData?.invoke(data, timestamp)
            }
        }
    }

    fun isCapturing(): Boolean = isCapturing.get()
}
