package com.hpu.lenslink.viewer

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.SurfaceHolder
import android.view.View
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.hpu.lenslink.common.utils.LogUtil
import com.hpu.lenslink.viewer.connection.ConnectionMode
import com.hpu.lenslink.viewer.connection.ConnectionState
import com.hpu.lenslink.viewer.viewmodel.MainViewModel
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private val tag = "ViewerActivity"
    private val viewModel: MainViewModel by lazy {
        ViewModelProvider(this)[MainViewModel::class.java]
    }

    private val tvMode by lazy { findViewById<TextView>(R.id.tvMode) }
    private val tvDeviceStatus by lazy { findViewById<TextView>(R.id.tvDeviceStatus) }
    private val tvSpeed by lazy { findViewById<TextView>(R.id.tvSpeed) }
    private val tvRelayHint by lazy { findViewById<TextView>(R.id.tvRelayHint) }
    private val btnLocal by lazy { findViewById<MaterialButton>(R.id.btnLocal) }
    private val btnSmart by lazy { findViewById<MaterialButton>(R.id.btnSmart) }
    private val btnRemote by lazy { findViewById<MaterialButton>(R.id.btnRemote) }
    private val surfacePreview by lazy { findViewById<android.view.SurfaceView>(R.id.surfacePreview) }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = results.values.all { it }
        if (!allGranted) {
            showHint("部分权限未授予，近程扫描可能失败")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        initViews()
        checkPermissions()
        observeState()
        initSurface()
    }

    private fun initViews() {
        btnLocal.setOnClickListener {
            viewModel.switchMode(ConnectionMode.LOCAL)
            updateModeButtons(ConnectionMode.LOCAL)
        }

        btnSmart.setOnClickListener {
            viewModel.switchMode(ConnectionMode.SMART)
            updateModeButtons(ConnectionMode.SMART)
        }

        btnRemote.setOnClickListener {
            viewModel.switchMode(ConnectionMode.REMOTE)
            updateModeButtons(ConnectionMode.REMOTE)
        }

        findViewById<MaterialButton>(R.id.btnRefreshFiles).setOnClickListener {
            // TODO: 打开录像列表
        }

        findViewById<MaterialButton>(R.id.btnPlayback).setOnClickListener {
            // TODO: 打开历史回放
        }
    }

    private fun updateModeButtons(mode: ConnectionMode) {
        btnLocal.isChecked = mode == ConnectionMode.LOCAL
        btnSmart.isChecked = mode == ConnectionMode.SMART
        btnRemote.isChecked = mode == ConnectionMode.REMOTE
        tvMode.text = mode.displayName
    }

    private fun checkPermissions() {
        val permissions = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        val needRequest = permissions.any {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (needRequest) {
            permissionLauncher.launch(permissions.toTypedArray())
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.connectionMode.observe { mode ->
                        updateModeButtons(mode)
                    }
                }

                launch {
                    viewModel.connectionState.observe { state ->
                        updateConnectionState(state)
                    }
                }

                launch {
                    viewModel.deviceOnline.observe { online ->
                        tvDeviceStatus.text = if (online) "在线" else "离线"
                    }
                }

                launch {
                    viewModel.speedKbps.observe { speed ->
                        tvSpeed.text = "${speed} KB/s"
                    }
                }

                launch {
                    viewModel.isRelayMode.observe { relay ->
                        tvRelayHint.visibility = if (relay) View.VISIBLE else View.GONE
                    }
                }

                launch {
                    viewModel.toast.observe { msg ->
                        showHint(msg)
                    }
                }
            }
        }
    }

    private fun updateConnectionState(state: ConnectionState) {
        val text = when (state) {
            is ConnectionState.Idle -> "未连接"
            is ConnectionState.Scanning -> "搜索中..."
            is ConnectionState.Connecting -> "连接中..."
            is ConnectionState.Connected -> "已连接"
            is ConnectionState.Disconnected -> "已断开"
            is ConnectionState.Failed -> "连接失败"
        }
        LogUtil.d(tag, "状态: $text")
    }

    private fun initSurface() {
        surfacePreview.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                // TODO: 初始化 VideoDecoder，传入 holder.surface
            }

            override fun surfaceChanged(
                holder: SurfaceHolder, format: Int, width: Int, height: Int
            ) {}

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                // TODO: 停止 VideoDecoder
            }
        })
    }

    private fun showHint(message: String) {
        tvRelayHint.text = message
        tvRelayHint.visibility = View.VISIBLE
        tvRelayHint.postDelayed({
            tvRelayHint.visibility = View.GONE
        }, 3000)
    }

    /**
     * LiveData 扩展：简化 observe 调用。
     */
    private fun <T> androidx.lifecycle.LiveData<T>.observe(block: (T) -> Unit) {
        observe(this@MainActivity) { block(it) }
    }
}
