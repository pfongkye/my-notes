package dev.pfongkye.ideas.backup

import android.content.Context
import android.content.Intent
import android.os.Process

/**
 * Restarts the app process after a restore. Room was closed to swap the files, and the container, the
 * settings and the PDF store hold handles to the old state, so a fresh process is the safest way to
 * start clean. Not testable in the JVM.
 */
object RestartApp {
    fun restart(context: Context) {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
        if (launch != null) {
            context.startActivity(Intent.makeRestartActivityTask(launch.component))
        }
        Process.killProcess(Process.myPid())
    }
}
