package dev.pfongkye.ideas.tasks

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.text.format.DateUtils
import androidx.core.app.NotificationCompat
import dev.pfongkye.ideas.MainActivity
import dev.pfongkye.ideas.R

/** Posts the reminder of a task on the `task_reminder` channel. Does nothing without the notification permission. */
class TaskNotifier(private val context: Context) {
    fun hasPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Returns whether a notification was posted. Tapping it opens the card [cardId]. */
    fun notify(taskId: String, cardId: String, taskText: String, cardTitle: String, dueAt: Long, hasTime: Boolean): Boolean {
        if (!hasPermission()) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.task_channel_name), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val notificationId = notificationId(taskId)
        val flags = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or if (hasTime) DateUtils.FORMAT_SHOW_TIME else 0
        val due = DateUtils.formatDateTime(context, dueAt, flags)
        val body = if (cardTitle.isBlank()) due else context.getString(R.string.task_reminder_body, cardTitle, due)
        val open = PendingIntent.getActivity(
            context, notificationId, openCardIntent(context, cardId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tab_notes)
            .setContentTitle(taskText)
            .setContentText(body)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        manager.notify(notificationId, notification)
        return true
    }

    /** Removes the notification of a task that was completed or deleted. */
    fun cancel(taskId: String) {
        context.getSystemService(NotificationManager::class.java).cancel(notificationId(taskId))
    }

    companion object {
        const val CHANNEL_ID = "task_reminder"

        /** Intent extra of the notification: the id of the card to open. */
        const val EXTRA_CARD_ID = "dev.pfongkye.ideas.CARD_ID"

        /** Budget alerts use small ids and receipts 0x4... ids, so tasks take the 0x2... range. */
        fun notificationId(taskId: String): Int = 0x20000000 or (taskId.hashCode() and 0x1FFFFFFF)

        fun openCardIntent(context: Context, cardId: String): Intent =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(EXTRA_CARD_ID, cardId)
    }
}
