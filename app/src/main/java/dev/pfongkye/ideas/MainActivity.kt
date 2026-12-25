package dev.pfongkye.ideas

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import dev.pfongkye.ideas.expenses.ExpenseNotifier
import dev.pfongkye.ideas.tasks.TaskNotifier
import dev.pfongkye.ideas.ui.IdeasTheme
import dev.pfongkye.ideas.ui.MainScreen

/** A [FragmentActivity] (a ComponentActivity) because BiometricPrompt, used by the lock of the saved details, needs one. */
class MainActivity : FragmentActivity() {
    /** The pending receipt a notification asked to open, until the Expenses screen took it. */
    private var receiptToOpen by mutableStateOf<String?>(null)

    /** The card a reminder notification asked to open, until the main screen took it. */
    private var cardToOpen by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // A recreated activity keeps the intent of the first launch: the extra was already used then.
        if (savedInstanceState == null) receiptToOpen = intent?.getStringExtra(ExpenseNotifier.EXTRA_PENDING_RECEIPT_ID)
        if (savedInstanceState == null) cardToOpen = intent?.getStringExtra(TaskNotifier.EXTRA_CARD_ID)
        setContent {
            IdeasTheme {
                MainScreen(
                    openReceiptId = receiptToOpen,
                    onReceiptRequested = { receiptToOpen = null },
                    openCardId = cardToOpen,
                    onCardRequested = { cardToOpen = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(ExpenseNotifier.EXTRA_PENDING_RECEIPT_ID)?.let { receiptToOpen = it }
        intent.getStringExtra(TaskNotifier.EXTRA_CARD_ID)?.let { cardToOpen = it }
    }
}
