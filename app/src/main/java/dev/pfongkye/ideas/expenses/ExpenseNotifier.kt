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

    /**
     * Tells that the reading of a receipt is finished. [summary] is the merchant and the amount found, or null when
     * the reading found neither. Returns whether a notification was posted: without the permission nothing is posted
     * and the draft is still listed in the Expenses screen.
     */
    fun notifyReceiptReady(id: String, summary: String?): Boolean = postReceipt(
        id,
        context.getString(R.string.expense_receipt_ready_title),
        summary?.let { context.getString(R.string.expense_receipt_ready_body, it) } ?: context.getString(R.string.expense_receipt_ready_body_plain),
    )

    fun notifyReceiptFailed(id: String, message: String): Boolean =
        postReceipt(id, context.getString(R.string.expense_receipt_failed_title), message)

    /** Tells that the new reading of the receipt of the saved expense [expenseId] is finished, with [message] as the outcome. */
    fun notifyRereadDone(expenseId: Long, message: String): Boolean {
        if (!hasPermission()) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(RECEIPT_CHANNEL_ID, context.getString(R.string.expense_receipt_channel_name), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val notificationId = receiptNotificationId("expense-$expenseId")
        val open = PendingIntent.getActivity(
            context, notificationId, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.notify(
            notificationId,
            NotificationCompat.Builder(context, RECEIPT_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_tab_expenses)
                .setContentTitle(context.getString(R.string.expense_reread_title))
                .setContentText(message)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
        return true
    }

    /** Tells that the bank sync found [count] new movements waiting in the Expenses screen. Returns whether it was posted. */
    fun notifyBankDrafts(count: Int): Boolean = postBank(
        BANK_DRAFTS_ID,
        context.getString(R.string.bank_notice_new_title),
        context.resources.getQuantityString(R.plurals.bank_notice_new_body, count, count),
    )

    /** Tells that the bank consent has ended and the sync cannot run until the user connects again. */
    fun notifyBankReconnect(): Boolean =
        postBank(BANK_RECONNECT_ID, context.getString(R.string.bank_notice_reconnect_title), context.getString(R.string.bank_notice_reconnect_body))

    private fun postBank(notificationId: Int, title: String, body: String): Boolean {
        if (!hasPermission()) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(BANK_CHANNEL_ID, context.getString(R.string.bank_channel_name), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = PendingIntent.getActivity(
            context, notificationId, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.notify(
            notificationId,
            NotificationCompat.Builder(context, BANK_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_tab_expenses)
                .setContentTitle(title)
                .setContentText(body)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
        return true
    }

    /** Removes the notification of a draft that was opened, saved or discarded. */
    fun cancelReceipt(id: String) {
        context.getSystemService(NotificationManager::class.java).cancel(receiptNotificationId(id))
    }

    private fun postReceipt(id: String, title: String, body: String): Boolean {
        if (!hasPermission()) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(RECEIPT_CHANNEL_ID, context.getString(R.string.expense_receipt_channel_name), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val notificationId = receiptNotificationId(id)
        val open = PendingIntent.getActivity(
            context, notificationId,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(EXTRA_PENDING_RECEIPT_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, RECEIPT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tab_expenses)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        manager.notify(notificationId, notification)
        return true
    }

    companion object {
        const val CHANNEL_ID = "expense_budget"
        const val RECEIPT_CHANNEL_ID = "expense_receipt"
        const val BANK_CHANNEL_ID = "expense_bank"

        /** One notification of each kind: a new one replaces the previous. Not in the receipt range (0x40000000 and up). */
        const val BANK_DRAFTS_ID = 0x30000001
        const val BANK_RECONNECT_ID = 0x30000002

        /** Intent extra of the notification: the id of the pending receipt to open in the Expenses screen. */
        const val EXTRA_PENDING_RECEIPT_ID = "dev.pfongkye.ideas.PENDING_RECEIPT_ID"

        /** Budget alerts use small ids (budget id * 2 + level), receipts start high so they never meet. */
        fun receiptNotificationId(id: String): Int = 0x40000000 or (id.hashCode() and 0x3FFFFFFF)
    }
}
