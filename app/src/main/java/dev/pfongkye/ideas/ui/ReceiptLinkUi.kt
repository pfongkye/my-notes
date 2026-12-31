package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.ExpenseReceiptInfoEntity
import dev.pfongkye.ideas.expenses.Money
import dev.pfongkye.ideas.expenses.links.LinkLevel
import dev.pfongkye.ideas.expenses.links.LinkReason
import dev.pfongkye.ideas.expenses.links.ProposedBank
import dev.pfongkye.ideas.expenses.links.ReceiptFacts
import dev.pfongkye.ideas.expenses.links.ReceiptLinkSuggestion
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

private fun shortDay(day: Long, locale: Locale): String = LocalDate.ofEpochDay(day).format(DateTimeFormatter.ofPattern("d MMM", locale))

/** "Intermarche receipt, 12 Mar, 47.80 EUR": the receipt side of a proposal. */
@Composable
internal fun receiptSummaryText(facts: ReceiptFacts, currency: String): String {
    val locale = appLocale()
    val store = facts.merchant?.takeIf { it.isNotBlank() } ?: stringResource(R.string.receipt_link_generic_store)
    return stringResource(
        R.string.receipt_link_summary,
        store,
        facts.dateDay?.let { shortDay(it, locale) }.orEmpty(),
        facts.totalMinor?.let { Money.format(it, currency, locale) }.orEmpty(),
    )
}

/** "Bank line: CB INTERMARCHE 12/03, 12 Mar, 32.80 EUR": the bank side of a proposal. */
@Composable
internal fun bankLineText(bank: ProposedBank): String {
    val locale = appLocale()
    return stringResource(R.string.receipt_link_bank, bank.tx.label, shortDay(bank.tx.dateDay, locale), Money.format(bank.tx.amountMinor, bank.tx.currency, locale))
}

/** The text of one reason code, with the amounts of the receipt where the reason names one ("15.00 EUR paid by lunch card"). */
@Composable
internal fun reasonText(reason: LinkReason, bank: ProposedBank, facts: ReceiptFacts): String {
    val locale = appLocale()
    val currency = bank.tx.currency
    fun money(minor: Long?) = Money.format(minor ?: 0, currency, locale)
    return when (reason) {
        LinkReason.MERCHANT -> stringResource(R.string.receipt_link_reason_merchant)
        LinkReason.DATE_IN_LABEL -> stringResource(R.string.receipt_link_reason_date_in_label)
        LinkReason.SAME_DAY -> stringResource(R.string.receipt_link_reason_same_day)
        LinkReason.DAYS_AFTER -> pluralStringResource(R.plurals.receipt_link_reason_days_after, bank.proposal.dayGap, bank.proposal.dayGap)
        LinkReason.AMOUNT_CARD -> stringResource(R.string.receipt_link_reason_amount_card, money(facts.cardMinor ?: bank.tx.amountMinor))
        LinkReason.AMOUNT_AFTER_VOUCHERS ->
            if (facts.voucherMinor != null) stringResource(R.string.receipt_link_reason_amount_voucher, money(facts.voucherMinor))
            else stringResource(R.string.receipt_link_reason_amount_after_others)
        LinkReason.AMOUNT_TOTAL -> stringResource(R.string.receipt_link_reason_amount_total)
        LinkReason.AMOUNT_BELOW_TOTAL -> stringResource(R.string.receipt_link_reason_amount_below)
        LinkReason.SAME_TOWN -> stringResource(R.string.receipt_link_reason_same_town)
        LinkReason.SAME_POSTCODE -> stringResource(R.string.receipt_link_reason_same_postcode)
        LinkReason.TIME_CLOSE -> stringResource(R.string.receipt_link_reason_time_close)
    }
}

@Composable
private fun LevelChip(level: LinkLevel) {
    val label = when (level) {
        LinkLevel.PROBABLE -> R.string.receipt_link_level_probable
        LinkLevel.POSSIBLE -> R.string.receipt_link_level_possible
    }
    val color = if (level == LinkLevel.PROBABLE) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
    Surface(shape = MaterialTheme.shapes.small, color = color) {
        Text(stringResource(label), Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimary)
    }
}

/** One proposed movement: its line, the level chip, the reasons, and what the user can do with it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CandidateBlock(bank: ProposedBank, facts: ReceiptFacts, onLink: () -> Unit, onReject: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(bankLineText(bank), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            LevelChip(bank.proposal.level)
        }
        bank.proposal.reasons.forEach { reason ->
            Text("• " + reasonText(reason, bank, facts), style = MaterialTheme.typography.bodySmall)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onLink) { Text(stringResource(R.string.receipt_link_action)) }
            TextButton(onClick = onReject) { Text(stringResource(R.string.receipt_link_reject)) }
        }
    }
}

/**
 * A receipt and the movements that may be its payment. The best one is shown, the others (top 3 in all) open with
 * "Other candidates". Linking and refusing are the user's choice: nothing here links by itself.
 */
@Composable
fun ReceiptLinkCard(
    suggestion: ReceiptLinkSuggestion,
    currency: String,
    onLink: (bankTxId: Long) -> Unit,
    onReject: (bankTxId: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showOthers by rememberSaveable(suggestion.receipt.key) { mutableStateOf(false) }
    val facts = suggestion.receipt.facts
    Card(modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(receiptSummaryText(facts, currency), style = MaterialTheme.typography.titleSmall)
            CandidateBlock(suggestion.best, facts, onLink = { onLink(suggestion.best.tx.id) }, onReject = { onReject(suggestion.best.tx.id) })
            val others = suggestion.banks.drop(1)
            if (others.isNotEmpty()) {
                TextButton(onClick = { showOthers = !showOthers }) {
                    Text(if (showOthers) stringResource(R.string.receipt_link_others_hide) else stringResource(R.string.receipt_link_others, others.size))
                }
                if (showOthers) others.forEach { other ->
                    CandidateBlock(other, facts, onLink = { onLink(other.tx.id) }, onReject = { onReject(other.tx.id) })
                }
            }
        }
    }
}

/** The "Receipts to link" screen: one card per receipt that has proposals. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceiptLinksScreen(
    suggestions: List<ReceiptLinkSuggestion>,
    currency: String,
    onLink: suspend (ReceiptLinkSuggestion, Long) -> Boolean,
    onReject: (ReceiptLinkSuggestion, Long) -> Unit,
    onBack: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val done = stringResource(R.string.receipt_link_done)
    val gone = stringResource(R.string.receipt_link_gone)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.receipt_links_title)) },
                navigationIcon = { TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Text(stringResource(R.string.receipt_links_intro), style = MaterialTheme.typography.bodyMedium) }
            if (suggestions.isEmpty()) {
                item { Text(stringResource(R.string.receipt_links_empty), style = MaterialTheme.typography.bodyMedium) }
            }
            items(suggestions, key = { it.receipt.key }) { suggestion ->
                ReceiptLinkCard(
                    suggestion = suggestion,
                    currency = currency,
                    onLink = { txId ->
                        scope.launch {
                            val linked = onLink(suggestion, txId)
                            snackbar.currentSnackbarData?.dismiss()
                            snackbar.showSnackbar(if (linked) done else gone)
                        }
                    },
                    onReject = { txId -> onReject(suggestion, txId) },
                )
            }
        }
    }
}

/** The entry on the expenses overview. Shown only when there are proposals. */
@Composable
fun ReceiptLinksEntry(count: Int, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Card(
        onClick = onOpen,
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                pluralStringResource(R.plurals.receipt_links_entry, count, count),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onOpen) { Text(stringResource(R.string.receipt_links_review)) }
        }
    }
}

/**
 * The proposal shown on a pending receipt (its best movement) or on a bank draft (the best receipt): one line and a
 * Link button. [text] is the sentence, built by the caller from [receiptSummaryText] or [bankLineText].
 */
@Composable
fun LinkHint(text: String, reasons: List<String>, level: LinkLevel, onLink: () -> Unit, modifier: Modifier = Modifier) {
    Card(modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                LevelChip(level)
            }
            if (reasons.isNotEmpty()) Text(reasons.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = onLink) { Text(stringResource(R.string.receipt_link_action)) }
        }
    }
}

/** The hint of a pending receipt, or nothing when no movement is proposed for it. */
@Composable
internal fun PendingLinkHint(state: ExpensesState, pendingId: String?, onLink: (ReceiptLinkSuggestion, Long) -> Unit) {
    val suggestion = state.receiptLinks.firstOrNull { (it.receipt.ref as? dev.pfongkye.ideas.expenses.links.ReceiptRef.Pending)?.id == pendingId } ?: return
    val best = suggestion.best
    val facts = suggestion.receipt.facts
    LinkHint(
        text = stringResource(R.string.receipt_link_hint_pending, bankLineText(best)),
        reasons = best.proposal.reasons.map { reasonText(it, best, facts) },
        level = best.proposal.level,
        onLink = { onLink(suggestion, best.tx.id) },
    )
}

/** The hint of a bank draft: the best receipt proposed for this movement, or nothing. */
@Composable
internal fun DraftLinkHint(state: ExpensesState, bankTxId: Long, onLink: (ReceiptLinkSuggestion, Long) -> Unit) {
    val (suggestion, bank) = state.receiptLinks.firstNotNullOfOrNull { s -> s.banks.firstOrNull { it.tx.id == bankTxId }?.let { s to it } } ?: return
    val facts = suggestion.receipt.facts
    LinkHint(
        text = stringResource(R.string.receipt_link_hint_bank, receiptSummaryText(facts, bank.tx.currency)),
        reasons = bank.proposal.reasons.map { reasonText(it, bank, facts) },
        level = bank.proposal.level,
        onLink = { onLink(suggestion, bankTxId) },
    )
}

/**
 * "Receipt linked" on the expense details: what the receipt says next to the amount the card paid. The amount of the
 * expense is the card amount and stays so, the voucher, cash and discounts are shown here only. Unlink asks first.
 */
@Composable
fun ReceiptInfoBlock(info: ExpenseReceiptInfoEntity, currency: String, onUnlink: () -> Unit, modifier: Modifier = Modifier) {
    val locale = appLocale()
    var confirming by rememberSaveable { mutableStateOf(false) }
    fun money(minor: Long) = Money.format(minor, currency, locale)
    val rows = buildList {
        info.receiptTotalMinor?.let { add(R.string.receipt_info_total to money(it)) }
        info.payCardMinor?.let { add(R.string.receipt_info_card to money(it)) }
        info.payVoucherMinor?.let { add(R.string.receipt_info_voucher to money(it)) }
        info.payCashMinor?.let { add(R.string.receipt_info_cash to money(it)) }
        info.payOtherMinor?.let { add(R.string.receipt_info_other to money(it)) }
        info.discountMinor?.let { add(R.string.receipt_info_discount to money(it)) }
    }
    val store = listOfNotNull(info.storeName, info.storeTown).joinToString(", ")
    val whenText = listOfNotNull(
        info.receiptDay?.let { LocalDate.ofEpochDay(it).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)) },
        info.receiptMinute?.let { LocalTime.of(it / 60, it % 60).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)) },
    ).joinToString(", ")
    Card(modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(if (info.bankTxId != null) R.string.receipt_info_linked_title else R.string.receipt_info_title),
                style = MaterialTheme.typography.titleSmall,
            )
            if (store.isNotEmpty()) InfoRow(stringResource(R.string.receipt_info_store), store)
            if (whenText.isNotEmpty()) InfoRow(stringResource(R.string.receipt_info_date), whenText)
            rows.forEach { (label, value) -> InfoRow(stringResource(label), value) }
            Text(stringResource(R.string.receipt_info_note), style = MaterialTheme.typography.bodySmall)
            if (info.bankTxId != null) TextButton(onClick = { confirming = true }) { Text(stringResource(R.string.receipt_unlink)) }
        }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.receipt_unlink_title)) },
            text = { Text(stringResource(R.string.receipt_unlink_message)) },
            confirmButton = { TextButton(onClick = { confirming = false; onUnlink() }) { Text(stringResource(R.string.receipt_unlink)) } },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
