package dev.pfongkye.ideas.tasks

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.pfongkye.ideas.IdeasApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Plans the reminders again when the time zone or the clock changes. Both broadcasts are exempt from the limits on
 * implicit broadcasts and need no permission.
 */
class ClockChangeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!isClockChange(intent.action)) return
        val app = context.applicationContext as? IdeasApp ?: return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                app.container.reminders.reconcileSafely { android.util.Log.w("Reminders", "reconcile failed: $it") }
            } finally {
                pending.finish()
            }
        }
    }
}
