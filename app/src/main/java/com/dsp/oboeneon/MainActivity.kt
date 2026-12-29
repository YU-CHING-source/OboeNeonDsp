package com.dsp.oboeneon

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.dsp.oboeneon.streaming.PlaybackCaptureService
import com.dsp.oboeneon.ui.DspStudioScreen
import com.dsp.oboeneon.ui.DspViewModel
import com.dsp.oboeneon.youtube.SystemSessionDspManager
import com.dsp.oboeneon.youtube.YouTubeDspService

class MainActivity : ComponentActivity() {

    private val viewModel: DspViewModel by viewModels()

    private val audioPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchMediaProjectionPrompt()
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            val intent = Intent(this, PlaybackCaptureService::class.java).apply {
                action = PlaybackCaptureService.ACTION_START
                putExtra(PlaybackCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(PlaybackCaptureService.EXTRA_RESULT_DATA, result.data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 全螢幕橫向沉浸模式：隱藏系統狀態列以最大化 Pro-Q 4 頻響圖與旋鈕操作空間
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.statusBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                DspStudioScreen(
                    viewModel = viewModel,
                    onRequestExternalCapture = ::requestExternalAppCapture,
                    onStopExternalCapture = ::stopExternalAppCapture,
                    onToggleYouTubeSystemDsp = ::toggleYouTubeSystemDsp,
                    onLaunchYouTubeApp = ::launchYouTubeApp
                )
            }
        }
    }

    private fun toggleYouTubeSystemDsp(enable: Boolean, useGlobalMix: Boolean) {
        if (!enable) {
            val stopIntent = Intent(this, YouTubeDspService::class.java).apply {
                action = YouTubeDspService.ACTION_STOP
            }
            startService(stopIntent)
            SystemSessionDspManager.setEnabled(enabled = false, useGlobalMix = useGlobalMix)
            return
        }

        val startIntent = Intent(this, YouTubeDspService::class.java).apply {
            action = YouTubeDspService.ACTION_START
            putExtra(YouTubeDspService.EXTRA_USE_GLOBAL_MIX, useGlobalMix)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(startIntent)
        } else {
            startService(startIntent)
        }
    }

    private fun launchYouTubeApp(packageName: String) {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launchIntent)
        } else {
            val fallbackUrl = if (packageName.contains("music")) {
                "https://music.youtube.com"
            } else {
                "https://m.youtube.com"
            }
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)))
        }
    }

    private fun requestExternalAppCapture() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val hasAudioPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (hasAudioPerm) {
            launchMediaProjectionPrompt()
        } else {
            audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun launchMediaProjectionPrompt() {
        val mgr = getSystemService(MediaProjectionManager::class.java)
        projectionLauncher.launch(mgr.createScreenCaptureIntent())
    }

    private fun stopExternalAppCapture() {
        val intent = Intent(this, PlaybackCaptureService::class.java).apply {
            action = PlaybackCaptureService.ACTION_STOP
        }
        startService(intent)
    }
}
