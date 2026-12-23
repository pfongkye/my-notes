package dev.pfongkye.ideas.expenses

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.app.PendingIntent
import androidx.core.app.NotificationCompat
import dev.pfongkye.ideas.MainActivity
import dev.pfongkye.ideas.R
import java.util.Locale

/** Posts the budget alerts on the `expense_budget` channel. Does nothing without the notification permission. */
class ExpenseNotifier(private val context: Context) {
    fun hasPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Returns whether a notification was posted. [scopeName] is the category name, or null for the overall budget. */
    fun notify(event: BudgetAlertEvent, scopeName: String?, currency: String): Boolean {
        if (!hasPermission()) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.expense_channel_name), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val name = scopeName ?: context.getString(R.string.expense_budget_overall)
        val locale = Locale.getDefault()
        val spent = Money.format(event.status.spent, currency, locale)
        val limit = Money.format(event.status.limit, currency, locale)
        val title = context.getString(
            if (event.level == BudgetLevel.OVER) R.string.expense_alert_over_title else R.string.expense_alert_warning_title,
            name,
        )
        val body = context.getString(R.string.expense_alert_body, spent, limit, event.status.percent)
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tab_expenses)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        manager.notify((event.budget.id * 2 + event.level.ordinal).toInt(), notification)
        return true
    }

    companion object {
        const val CHANNEL_ID = "expense_budget"
    }
}
