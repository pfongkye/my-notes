package dev.pfongkye.ideas.ui

import android.app.Activity
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext

/**
 * Sets FLAG_SECURE on the window while it is in the composition: no screenshot, no screen recording, and the picture of the
 * app in the recent-apps list is blank. Used by the screens that show saved personal details. The flag is removed on the way out
 * only if this call set it. Dialogs are separate windows: they use `DialogProperties(securePolicy = SecureOn)`.
 */
@Composable
fun SecureWindow() {
    val activity = LocalContext.current.findActivity()
    DisposableEffect(activity) {
        val window = activity?.window
        val wasSecure = window != null && window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { if (!wasSecure) window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}
