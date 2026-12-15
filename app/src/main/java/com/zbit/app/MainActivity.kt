package com.zbit.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.zbit.app.sensors.ShakeDetector
import com.zbit.app.ui.ZBitFaceScreen
import com.zbit.app.vision.FaceTrackerManager
import com.zbit.app.viewmodel.ZBitViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: ZBitViewModel by viewModels()
    private var faceTracker: FaceTrackerManager? = null
    private var shakeDetector: ShakeDetector? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results[Manifest.permission.RECORD_AUDIO] == true) {
            viewModel.startAudioEngine()
        }
        if (results[Manifest.permission.CAMERA] == true) {
            startVision()
        } else {
            viewModel.updateCameraStatus("SIN PERMISO")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        shakeDetector = ShakeDetector(this) { gForce ->
            viewModel.onShakeDetected(gForce)
        }

        requestNeededPermissions()

        setContent {
            val state by viewModel.uiState.collectAsState()
            LaunchedEffect(state.showApiKeyDialog) {
                if (!state.showApiKeyDialog) {
                    hideSystemBars()
                }
            }
            ZBitFaceScreen(
                state = state,
                onPetting = { viewModel.onPettingDetected() },
                onTapInterrupt = { viewModel.onTapInterrupt() },
                onOpenConfig = { viewModel.openApiKeyDialog() },
                onSaveConfig = { key, model ->
                    viewModel.saveApiConfig(key, model)
                    hideSystemBars()
                },
                onClearApiKey = {
                    viewModel.clearApiKey()
                    hideSystemBars()
                },
                onDismissConfig = {
                    viewModel.dismissApiKeyDialog()
                    hideSystemBars()
                },
                onDismissInfoWindow = {
                    viewModel.dismissInfoWindow()
                }
            )
        }
    }

    private fun requestNeededPermissions() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed += Manifest.permission.RECORD_AUDIO
        } else {
            viewModel.startAudioEngine()
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            viewModel.updateCameraStatus("SIN PERMISO")
            needed += Manifest.permission.CAMERA
        } else {
            startVision()
        }

        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun startVision() {
        if (faceTracker != null) return
        val tracker = FaceTrackerManager(
            context = this,
            onFaceUpdated = { update -> viewModel.updateFace(update) },
            onCameraStatus = { status -> viewModel.updateCameraStatus(status) }
        )
        faceTracker = tracker
        viewModel.attachFrameProvider { tracker.getLatestFrameJpeg() }
        tracker.start(this)
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        shakeDetector?.start()
    }

    override fun onPause() {
        super.onPause()
        shakeDetector?.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        faceTracker?.release()
    }
}
