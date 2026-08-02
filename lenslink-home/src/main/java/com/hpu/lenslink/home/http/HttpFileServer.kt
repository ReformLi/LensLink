package com.hpu.lenslink.home.http

import com.google.gson.Gson
import com.hpu.lenslink.common.models.FileListResponse
import com.hpu.lenslink.common.models.RecordFileInfo
import com.hpu.lenslink.common.utils.FileUtil
import com.hpu.lenslink.common.utils.LogUtil
import com.hpu.lenslink.home.storage.RecordingManager
import fi.iki.elonen.NanoHTTPD
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile

/**
 * 本地 HTTP 文件服务
 *
 * 基于 NanoHTTPD 实现轻量级 HTTP Server，供 Viewer 端通过局域网（Wi-Fi Direct）
 * 访问录像文件。
 *
 * 提供 API：
 * - `GET /api/files`：返回录像文件列表（JSON）
 * - `GET /api/video/{filename}`：支持 HTTP Range 头，实现边下边播与拖拽
 *
 * @param port HTTP 服务端口（默认 8888）
 * @param recordingManager 录像管理器，用于获取文件列表
 */
class HttpFileServer(
    port: Int = 8888,
    private val recordingManager: RecordingManager
) : NanoHTTPD(port) {

    private val tag = "HttpFileServer"
    private val gson = Gson()

    /**
     * 启动 HTTP 服务。
     */
    fun startServer() {
        try {
            start(SOCKET_READ_TIMEOUT, false)
            LogUtil.i(tag, "HTTP 文件服务已启动，端口: $listeningPort")
        } catch (e: Exception) {
            LogUtil.e(tag, "HTTP 文件服务启动失败", e)
        }
    }

    /**
     * 停止 HTTP 服务。
     */
    fun stopServer() {
        stop()
        LogUtil.i(tag, "HTTP 文件服务已停止")
    }

    override fun serve(session: IHTTPSession): Response {
        val uri = session.uri
        LogUtil.d(tag, "收到请求: ${session.method} $uri")

        return when {
            uri == "/api/files" -> handleFileList()
            uri.startsWith("/api/video/") -> handleVideoStream(session, uri)
            uri == "/api/status" -> handleStatus()
            uri == "/" || uri == "/index" -> handleIndex()
            else -> newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not Found")
        }
    }

    // ========== API: 文件列表 ==========

    /**
     * 处理 `GET /api/files` 请求。
     * 返回录像文件列表的 JSON。
     */
    private fun handleFileList(): Response {
        val files = recordingManager.getRecordingFiles()
        val records = files.map { file ->
            RecordFileInfo(
                name = file.name,
                size = file.length(),
                time = FileUtil.parseFileTime(file.name)
            )
        }
        val response = FileListResponse(code = 0, data = records)
        val json = gson.toJson(response)

        return newFixedLengthResponse(Response.Status.OK, "application/json", json)
    }

    // ========== API: 视频流 ==========

    /**
     * 处理 `GET /api/video/{filename}` 请求。
     * 支持 HTTP Range 头，实现边下边播与拖拽。
     */
    private fun handleVideoStream(session: IHTTPSession, uri: String): Response {
        // 提取文件名
        val fileName = uri.removePrefix("/api/video/")
        if (fileName.isBlank()) {
            return newFixedLengthResponse(
                Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Missing filename"
            )
        }

        val file = File(recordingManager.storageDirectory(), fileName)
        if (!file.exists() || !file.isFile) {
            LogUtil.w(tag, "文件不存在: $fileName")
            return newFixedLengthResponse(
                Response.Status.NOT_FOUND, MIME_PLAINTEXT, "File not found: $fileName"
            )
        }

        // 解析 Range 请求头
        val rangeHeader = session.headers["range"]
        val totalSize = file.length()

        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
            return handleRangeRequest(file, rangeHeader, totalSize)
        }

        // 无 Range 头：返回完整文件
        LogUtil.d(tag, "完整传输: $fileName (${FileUtil.formatFileSize(totalSize)})")
        val fis = FileInputStream(file)
        return newChunkedResponse(Response.Status.OK, "video/mp4", fis)
    }

    /**
     * 处理 Range 请求（支持拖拽跳转）。
     */
    private fun handleRangeRequest(
        file: File,
        rangeHeader: String,
        totalSize: Long
    ): Response {
        // 解析 "bytes=START-END" 或 "bytes=START-"
        val rangeValue = rangeHeader.removePrefix("bytes=").trim()
        val parts = rangeValue.split("-")

        val start = parts[0].toLong()
        val end = if (parts.size > 1 && parts[1].isNotEmpty()) {
            parts[1].toLong()
        } else {
            totalSize - 1
        }

        val contentLength = end - start + 1
        LogUtil.d(tag, "Range 请求: ${file.name}, " +
                "bytes=$start-$end (${FileUtil.formatFileSize(contentLength)})")

        // 使用 RandomAccessFile 跳转到指定位置
        val raf = RandomAccessFile(file, "r")
        raf.seek(start)

        // 创建 InputStream 包装
        val inputStream = object : java.io.InputStream() {
            private var remaining = contentLength

            override fun read(): Int {
                if (remaining <= 0) return -1
                val b = raf.read()
                if (b >= 0) remaining--
                return b
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (remaining <= 0) return -1
                val toRead = minOf(len, remaining.toInt())
                val read = raf.read(b, off, toRead)
                if (read > 0) remaining -= read
                return read
            }

            override fun close() {
                raf.close()
            }
        }

        val response = newChunkedResponse(
            Response.Status.PARTIAL_CONTENT,
            "video/mp4",
            inputStream
        )
        response.addHeader("Content-Range", "bytes $start-$end/$totalSize")
        response.addHeader("Accept-Ranges", "bytes")
        response.addHeader("Content-Length", contentLength.toString())

        return response
    }

    // ========== API: 状态 ==========

    /**
     * 处理 `GET /api/status` 请求。
     * 返回当前设备状态信息。
     */
    private fun handleStatus(): Response {
        val status = mapOf(
            "code" to 0,
            "data" to mapOf(
                "recording" to recordingManager.isRecording(),
                "storageDir" to recordingManager.storageDirectory().absolutePath,
                "fileCount" to recordingManager.getRecordingFiles().size
            )
        )
        return newFixedLengthResponse(
            Response.Status.OK, "application/json", gson.toJson(status)
        )
    }

    /**
     * 首页（简单信息页面）。
     */
    private fun handleIndex(): Response {
        val html = """
            <html><body>
            <h2>LensLink Home Server</h2>
            <p>API:</p>
            <ul>
              <li><a href="/api/files">/api/files</a> - 录像文件列表</li>
              <li>/api/video/{filename} - 视频流（支持 Range）</li>
              <li><a href="/api/status">/api/status</a> - 设备状态</li>
            </ul>
            </body></html>
        """.trimIndent()
        return newFixedLengthResponse(Response.Status.OK, "text/html", html)
    }
}
