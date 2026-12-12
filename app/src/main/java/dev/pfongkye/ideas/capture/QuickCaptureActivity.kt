package dev.pfongkye.ideas.capture

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/**
 * Invisible activity behind the widget and the quick-settings tile.
 * Android only lets an app start a microphone service while the app is visible,
 * so the trigger opens this activity, which starts the service and closes itself.
 */
class QuickCaptureActivity : ComponentActivity() {

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (hasMicPermission()) toggleAndFinish() else finish()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (hasMicPermission()) toggleAndFinish() else permissionLauncher.launch(requiredPermissions())
    }

    private fun hasMicPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun toggleAndFinish() {
        RecordingService.send(this, RecordingService.ACTION_TOGGLE)
        finish()
    }

    private fun requiredPermissions(): Array<String> =
        arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
}
