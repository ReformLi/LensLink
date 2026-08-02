package com.hpu.lenslink.home

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.hpu.lenslink.common.utils.NetworkUtil
import com.hpu.lenslink.common.utils.PrefsUtil
import com.hpu.lenslink.home.service.LensLinkService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 主 Activity
 *
 * 手机A的入口界面，负责：
 * - 申请相机、麦克风等权限
 * - 引导用户加入"允许后台活动"白名单
 * - 显示设备信息、运行状态
 * - 启动/停止前台服务
 *
 * 启动服务后，核心逻辑由 [LensLinkService] 接管，
 * Activity 仅负责 UI 展示和状态反馈。
 */
class MainActivity : AppCompatActivity() {

    private val tag = "MainActivity"

    private lateinit var prefs: PrefsUtil

    // View 引用
    private val tvDeviceId by lazy { findViewById<android.widget.TextView>(R.id.tvDeviceId) }
    private val tvDeviceName by lazy { findViewById<android.widget.TextView>(R.id.tvDeviceName) }
    private val tvIpAddress by lazy { findViewById<android.widget.TextView>(R.id.tvIpAddress) }
    private val tvServiceStatus by lazy { findViewById<android.widget.TextView>(R.id.tvServiceStatus) }
    private val tvNetworkType by lazy { findViewById<android.widget.TextView>(R.id.tvNetworkType) }
    private val tvRecordingStatus by lazy { findViewById<android.widget.TextView>(R.id.tvRecordingStatus) }
    private val tvViewerStatus by lazy { findViewById<android.widget.TextView>(R.id.tvViewerStatus) }
    private val tvPermissionHint by lazy { findViewById<android.widget.TextView>(R.id.tvPermissionHint) }
    private val btnStart by lazy { findViewById<android.widget.Button>(R.id.btnStartService) }
    private val btnStop by lazy { findViewById<android.widget.Button>(R.id.btnStopService) }

    /** 权限请求启动器 */
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = results.values.all { it }
        if (allGranted) {
            onPermissionsGranted()
        } else {
            showPermissionHint("部分权限未授予，服务可能无法正常运行")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        prefs = PrefsUtil.getInstance(this)

        initViews()
        checkPermissions()
        startStatusUpdateLoop()
    }

    /**
     * 初始化 UI 绑定和事件。
     */
    private fun initViews() {
        // 设备信息
        val deviceId = prefs.getDeviceId()
        tvDeviceId.text = deviceId
        tvDeviceName.text = android.os.Build.MODEL

        // 按钮
        btnStart.setOnClickListener {
            onPermissionsGranted()
        }

        btnStop.setOnClickListener {
            LensLinkService.stop(this)
            updateServiceStatus(false)
        }
    }

    /**
     * 检查并申请权限。
     */
    private fun checkPermissions() {
        val permissions = mutableListOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO
        )

        // Android 13+ 需要通知权限
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        // Android 10 及以下需要存储权限
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            permissions.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }

        val needRequest = permissions.any {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (needRequest) {
            permissionLauncher.launch(permissions.toTypedArray())
        } else {
            onPermissionsGranted()
        }
    }

    /**
     * 权限就绪后的处理。
     */
    private fun onPermissionsGranted() {
        // 更新 UI
        updateNetworkInfo()

        // 检查电池优化白名单
        val powerManager = com.hpu.lenslink.home.power.PowerManager(this)
        if (!powerManager.isIgnoringBatteryOptimizations()) {
            showPermissionHint("建议将应用加入电池优化白名单，以保证服务长期运行")
        }

        // 自动启动服务
        btnStart.setOnClickListener {
            LensLinkService.start(this)
            updateServiceStatus(true)
        }
    }

    /**
     * 更新网络信息。
     */
    private fun updateNetworkInfo() {
        val networkType = NetworkUtil.getNetworkType(this)
        tvNetworkType.text = networkType

        val ipAddress = NetworkUtil.getWifiIpAddress(this)
        tvIpAddress.text = ipAddress ?: "未连接 Wi-Fi"
    }

    /**
     * 更新服务状态显示。
     */
    private fun updateServiceStatus(running: Boolean) {
        tvServiceStatus.text = if (running) "运行中" else "已停止"
        tvRecordingStatus.text = if (running) "录像中" else "--"
        tvViewerStatus.text = if (running) "等待连接" else "无连接"
    }

    /**
     * 显示权限提示。
     */
    private fun showPermissionHint(message: String) {
        tvPermissionHint.text = message
        tvPermissionHint.visibility = android.view.View.VISIBLE
    }

    /**
     * 启动状态更新循环。
     * 每 3 秒刷新一次网络信息。
     */
    private fun startStatusUpdateLoop() {
        lifecycleScope.launch {
            while (true) {
                delay(3000)
                updateNetworkInfo()
            }
        }
    }
}
