package dev.pfongkye.ideas.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect

/** The notification permission as the card detail needs it: is it granted, ask for it, open the settings. */
class ReminderPermission(
    val allowed: Boolean,
    /** Called when the user sets a due date. Asks for the permission the first time it is missing. */
    val onDueSet: () -> Unit,
    val openSettings: () -> Unit,
) {
    companion object {
        fun isGranted(context: Context): Boolean =
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        /** The screen of the app's notification settings, where the user can allow them. */
        fun settingsIntent(context: Context): Intent =
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** Ask once per screen, and only while the permission is missing. The due date is saved either way. */
        fun shouldAsk(allowed: Boolean, alreadyAsked: Boolean): Boolean = !allowed && !alreadyAsked
    }
}

@Composable
fun rememberReminderPermission(): ReminderPermission {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(ReminderPermission.isGranted(context)) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    // Back from the system settings: read the permission again.
    LifecycleResumeEffect(Unit) {
        allowed = ReminderPermission.isGranted(context)
        onPauseOrDispose {}
    }
    return ReminderPermission(
        allowed = allowed,
        onDueSet = {
            if (ReminderPermission.shouldAsk(allowed, asked)) {
                asked = true
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        },
        openSettings = {
            try {
                context.startActivity(ReminderPermission.settingsIntent(context))
            } catch (e: android.content.ActivityNotFoundException) {
                // No settings screen to open: the hint stays and nothing else happens.
            }
        },
    )
}
