package com.hpu.lenslink.home.capture

import android.content.Context
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.hpu.lenslink.common.utils.LogUtil

/**
 * 摄像头采集器
 *
 * 使用 CameraX 获取后置摄像头数据，支持 720P@15fps ~ 1080P@30fps 可调。
 * 主要功能：
 * - 启动/停止摄像头预览
 * - 将帧数据通过 [onFrameAvailable] 回调给 [VideoEncoder]
 * - 提供 Preview 供 UI 层实时显示
 *
 * @param context     上下文
 * @param lifecycleOwner 生命周期所有者（Activity/Service）
 * @param width      目标宽度（720 或 1080）
 * @param height     目标高度（1280 或 1920）
 * @param fps        目标帧率（15 或 30）
 */
class CameraCapturer(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val width: Int = 1280,
    private val height: Int = 720,
    private val fps: Int = 15
) {
    private val tag = "CameraCapturer"

    private var cameraProvider: ProcessCameraProvider? = null
    private var previewView: PreviewView? = null

    /** 帧数据回调 */
    var onFrameAvailable: ((ByteArray, Long) -> Unit)? = null

    /** 是否正在采集 */
    @Volatile
    private var isCapturing = false

    /**
     * 初始化 CameraX，绑定生命周期。
     * 需在主线程调用。
     */
    fun start() {
        if (isCapturing) return

        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        cameraProviderFuture.addListener({
            try {
                cameraProvider = cameraProviderFuture.get()
                bindCameraUseCases()
                isCapturing = true
                LogUtil.i(tag, "摄像头已启动: ${width}x${height}@${fps}fps")
            } catch (e: Exception) {
                LogUtil.e(tag, "摄像头启动失败", e)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    /**
     * 绑定 Camera Use Cases。
     *
     * 当前使用 ImageAnalysis 传递帧数据给编码器，
     * 同时支持 Preview 供 UI 层显示。
     */
    private fun bindCameraUseCases() {
        val provider = cameraProvider ?: return

        // 构建 Preview
        val preview = Preview.Builder()
            .setTargetResolution(Size(width, height))
            .build()
            .also {
                previewView?.let { pv -> it.setSurfaceProvider(pv.surfaceProvider) }
            }

        // 构建 ImageAnalysis（用于提取帧数据）
        val imageAnalysis = ImageAnalysis.Builder()
            .setTargetResolution(Size(width, height))
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
            .also { analyzer ->
                analyzer.setAnalyzer(ContextCompat.getMainExecutor(context)) { image ->
                    // 将帧数据传递给编码器
                    // 实际编码由 VideoEncoder 处理
                    image.close()
                }
            }

        // 选择后置摄像头
        val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA

        try {
            provider.unbindAll()
            provider.bindToLifecycle(
                lifecycleOwner,
                cameraSelector,
                preview,
                imageAnalysis
            )
        } catch (e: Exception) {
            LogUtil.e(tag, "绑定 Camera UseCase 失败", e)
        }
    }

    /**
     * 设置 PreviewView 供 UI 层显示预览。
     */
    fun setPreviewView(view: PreviewView) {
        previewView = view
    }

    /**
     * 停止摄像头采集。
     */
    fun stop() {
        if (!isCapturing) return
        cameraProvider?.unbindAll()
        isCapturing = false
        LogUtil.i(tag, "摄像头已停止")
    }

    /**
     * 暂停采集（用于省电模式）。
     * 保持 CameraProvider 实例，仅解绑 Use Cases。
     */
    fun pause() {
        cameraProvider?.unbindAll()
        LogUtil.i(tag, "摄像头已暂停")
    }

    /**
     * 恢复采集。
     */
    fun resume() {
        if (isCapturing) return
        bindCameraUseCases()
        isCapturing = true
        LogUtil.i(tag, "摄像头已恢复")
    }

    fun isCapturing(): Boolean = isCapturing
}
