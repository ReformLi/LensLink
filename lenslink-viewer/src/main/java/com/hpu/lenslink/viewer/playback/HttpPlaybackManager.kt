package com.hpu.lenslink.viewer.playback

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.google.gson.Gson
import com.hpu.lenslink.common.models.FileListResponse
import com.hpu.lenslink.common.utils.LogUtil
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 近程 HTTP 回放管理器
 *
 * 近程模式下，直接通过 HTTP 协议访问手机A的局域网 IP，
 * 使用 ExoPlayer 实现录像文件的**极速拖拽播放**。
 *
 * 功能：
 * - 拉取录像文件列表（`GET /api/files`）
 * - 使用 ExoPlayer 播放指定录像（支持 Range 头拖拽跳转）
 * - 管理播放器的生命周期
 *
 * @param context 上下文
 * @param playerView ExoPlayer 渲染 View
 * @param homeBaseUrl 手机A 的 HTTP 基地址（如 "http://192.168.1.100:8888"）
 */
class HttpPlaybackManager(
    private val context: Context,
    private val playerView: PlayerView,
    private var homeBaseUrl: String
) {
    private val tag = "HttpPlayback"

    private var player: ExoPlayer? = null
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }
    private val gson = Gson()

    /** 录像文件列表 */
    data class RecordingFile(
        val name: String,
        val size: Long,
        val time: String
    )

    /** 文件列表回调 */
    var onFileListLoaded: ((List<RecordingFile>) -> Unit)? = null
    /** 文件列表加载失败 */
    var onFileListError: ((String) -> Unit)? = null

    /**
     * 初始化 ExoPlayer。
     */
    fun start() {
        if (player != null) return

        player = ExoPlayer.Builder(context).build().also {
            playerView.player = it
        }
        LogUtil.i(tag, "ExoPlayer 已初始化, baseUrl=$homeBaseUrl")
    }

    /**
     * 释放播放器。
     */
    fun stop() {
        player?.release()
        player = null
        LogUtil.i(tag, "ExoPlayer 已释放")
    }

    /**
     * 拉取录像文件列表。
     */
    fun fetchFileList() {
        val request = Request.Builder()
            .url("$homeBaseUrl/api/files")
            .get()
            .build()

        client.newCall(request).enqueue(object : okhttp3.Callback {
            override fun onResponse(call: Call, response: okhttp3.Response) {
                if (!response.isSuccessful) {
                    onFileListError?.invoke("HTTP ${response.code}")
                    return
                }
                val body = response.body?.string() ?: return
                val resp = try {
                    gson.fromJson(body, FileListResponse::class.java)
                } catch (e: Exception) {
                    onFileListError?.invoke("解析失败: ${e.message}")
                    return
                }
                val files = resp.data.map {
                    RecordingFile(it.name, it.size, it.time)
                }
                onFileListLoaded?.invoke(files)
            }

            override fun onFailure(call: Call, e: IOException) {
                onFileListError?.invoke(e.message ?: "网络错误")
            }
        })
    }

    /**
     * 播放指定录像文件。
     *
     * @param fileName 录像文件名（如 "20260802_140000.mp4"）
     */
    fun playFile(fileName: String) {
        val url = "$homeBaseUrl/api/video/$fileName"
        LogUtil.i(tag, "开始播放: $url")

        val mediaItem = MediaItem.fromUri(url)
        player?.setMediaItem(mediaItem)
        player?.prepare()
        player?.playWhenReady = true
    }

    /**
     * 更新手机A的 HTTP 基地址（Wi-Fi Direct 连接后 IP 可能变化）。
     */
    fun updateBaseUrl(url: String) {
        homeBaseUrl = url
        LogUtil.i(tag, "baseUrl 已更新: $url")
    }

    /**
     * 获取 ExoPlayer 实例（供 UI 层操作拖拽进度条等）。
     */
    fun getPlayer(): ExoPlayer? = player
}
