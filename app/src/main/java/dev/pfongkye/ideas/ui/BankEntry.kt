package dev.pfongkye.ideas.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.expenses.bank.BankMessage
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * What the Expenses screen knows about the bank link: enough for [BankEntryCard], nothing secret (no session, no IBAN).
 * [message] is the result of a "Sync now" started from the card, shown once as a snackbar.
 */
data class BankEntryState(
    val connected: Boolean = false,
    val lastSyncAt: Long? = null,
    val syncing: Boolean = false,
    val message: BankMessage? = null,
)

/** The status line of the bank card. Pure, so the three cases are unit tested without Android. */
sealed interface BankStatus {
    /** No bank linked yet: the card invites to set it up. */
    data object NotSetUp : BankStatus

    /** A bank is linked. [lastSyncDay] is null until the first sync, [drafts] are the movements waiting for the user. */
    data class Connected(val lastSyncDay: LocalDate?, val drafts: Int) : BankStatus

    companion object {
        fun of(entry: BankEntryState, drafts: Int, zone: ZoneId = ZoneId.systemDefault()): BankStatus =
            if (!entry.connected) NotSetUp
            else Connected(entry.lastSyncAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }, drafts)
    }
}

/**
 * The entry to Bank sync on the Expenses screen. A plain text button hid the feature, so this card says whether the bank
 * is linked, when it last synced and how many drafts wait. The whole card opens the Bank sync screen, "Sync now" only
 * shows once a bank is linked.
 */
@Composable
fun BankEntryCard(status: BankStatus, syncing: Boolean, onOpen: () -> Unit, onSyncNow: () -> Unit, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth().clickable(onClick = onOpen),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(BankIcons.Bank, contentDescription = null, modifier = Modifier.size(28.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.bank_title), style = MaterialTheme.typography.titleSmall)
                Text(bankStatusText(status), style = MaterialTheme.typography.bodySmall)
            }
            if (status is BankStatus.Connected) {
                Button(onClick = onSyncNow, enabled = !syncing) {
                    if (syncing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Text(stringResource(R.string.bank_sync_now))
                }
            }
        }
    }
}

@Composable
internal fun bankStatusText(status: BankStatus): String = when (status) {
    BankStatus.NotSetUp -> stringResource(R.string.bank_entry_not_set_up)
    is BankStatus.Connected -> {
        val sync = status.lastSyncDay?.let {
            stringResource(R.string.bank_entry_last_sync, it.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(appLocale())))
        } ?: stringResource(R.string.bank_entry_never_synced)
        if (status.drafts > 0) sync + " · " + pluralStringResource(R.plurals.bank_entry_drafts, status.drafts, status.drafts) else sync
    }
}

/** The bank icon, drawn as a 24 x 24 vector because the app does not depend on material-icons. */
object BankIcons {
    val Bank: ImageVector = ImageVector.Builder("bank", 24.dp, 24.dp, 24f, 24f).apply {
        addPath(
            addPathNodes("M4,10h3v7H4zM10.5,10h3v7h-3zM2,19h20v3H2zM17,10h3v7h-3zM12,1L2,6v2h20V6z"),
            fill = SolidColor(Color.Black),
        )
    }.build()
}
