package com.example.overlay

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.example.data.AssistantSessionStore

/**
 * Translucent helper Activity that presents the official Android screen-sharing
 * consent dialog whenever the user opts to enable live screen reading from the overlay.
 */
class ScreenCaptureConsentActivity : ComponentActivity() {

    private val captureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val serviceIntent = Intent(this, FloatChatOverlayService::class.java).apply {
                action = FloatChatOverlayService.ACTION_PROJECTION_GRANTED
                putExtra(FloatChatOverlayService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(FloatChatOverlayService.EXTRA_RESULT_DATA, data)
                putExtra(
                    FloatChatOverlayService.EXTRA_CAPTURE_IMMEDIATELY,
                    intent.getBooleanExtra(EXTRA_CAPTURE_IMMEDIATELY, true)
                )
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }
        } else {
            AssistantSessionStore.setCaptureNotice("Screen reading cancelled. You can enable it anytime.")
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            val projectionManager = getSystemService(MediaProjectionManager::class.java)
            if (projectionManager == null) {
                AssistantSessionStore.setCaptureNotice("Screen capture is unavailable on this device.")
                finish()
                return
            }
            captureLauncher.launch(projectionManager.createScreenCaptureIntent())
        }
    }

    companion object {
        const val EXTRA_CAPTURE_IMMEDIATELY = "extra_capture_immediately"

        fun createIntent(context: Context, captureImmediately: Boolean = true): Intent =
            Intent(context, ScreenCaptureConsentActivity::class.java).apply {
                putExtra(EXTRA_CAPTURE_IMMEDIATELY, captureImmediately)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
    }
}
