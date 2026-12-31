package dev.pfongkye.ideas.expenses.bank

import dev.pfongkye.ideas.data.BankDao
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/** What a sync did, without any account detail. */
data class SyncResult(val counts: ImportCounts, val accounts: Int, val skippedCardTotals: Int)

/**
 * Reads each account of the connection and imports its debits as drafts. An account is read from its last sync day minus
 * 7 days (a pending movement can change for days, and a late booking shows up with an older date), or from 30 days ago
 * the first time. Pure of Android: the client, the clock and the stores are injected.
 *
 * Deferred debit cards: with a deferred card the bank shows each payment on a `CARD` account and, once a month, one
 * total on the current account. When the connection has a CARD account its lines are imported and the monthly total is
 * skipped (see [DeferredCard]). Without a CARD account the total is a single debit the user sees as such, which is a known
 * limit: the per payment lines are not available from the bank.
 */
class BankSyncService(
    private val client: EnableBankingClient,
    private val store: BankConnectionStore,
    private val dao: BankDao,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val zone: ZoneId = ZoneId.systemDefault(),
    /** Runs once the movements are imported, for example to refresh the receipts that may now match a movement. */
    private val afterSync: suspend () -> Unit = {},
) {
    suspend fun sync(): SyncResult {
        val connection = store.load()
        if (!connection.connected) throw BankException.ConsentExpired()
        if (!connection.consentActive(clock.millis())) throw BankException.ConsentExpired()
        val today = LocalDate.now(clock.withZone(zone))
        val importer = BankImporter(dao) { clock.millis() }
        val fetched = connection.accounts.associateWith { account ->
            val since = connection.lastSyncDay[account.ref]?.let { LocalDate.ofEpochDay(it).minusDays(OVERLAP_DAYS) } ?: today.minusDays(FIRST_SYNC_DAYS)
            client.transactions(account.uid, since).mapNotNull(BankMapper::map)
        }
        val cardLines = fetched.filterKeys { it.isCard }.values.flatten()
        var counts = ImportCounts()
        var skipped = 0
        for ((account, txs) in fetched) {
            val kept = if (account.isCard || cardLines.isEmpty()) txs else txs.filterNot { DeferredCard.isMonthlyTotal(it, cardLines) }
            skipped += txs.size - kept.size
            counts += importer.import(account.ref, kept)
        }
        store.save(store.load().copy(lastSyncDay = connection.lastSyncDay + connection.accounts.associate { it.ref to today.toEpochDay() }))
        afterSync()
        return SyncResult(counts, connection.accounts.size, skipped)
    }

    private companion object {
        const val OVERLAP_DAYS = 7L
        const val FIRST_SYNC_DAYS = 30L
    }
}

/**
 * Recognises the single monthly debit that settles a deferred card, so it is not counted on top of the card's own
 * payments. Two signals, either is enough, and both only apply when a CARD account provided lines:
 * the label says it ("CARTE", "CB" or "VISA" with a word such as DIFFERE, RELEVE, ENCOURS, DEBIT DIFFERE), or the amount
 * equals the sum of at least two card lines of the 40 days up to that debit.
 * Heuristic: a bank that words it differently and a total that is not the sum of the fetched lines (a partial window) are
 * not recognised, and the user can dismiss that draft.
 */
object DeferredCard {
    private val settlement = Regex("""(?i)\b(?:differe|releve|encours|debit\s+differe)\b""")
    private val cardWord = Regex("""(?i)\b(?:carte|cb|visa|mastercard)\b""")
    private const val WINDOW_DAYS = 40L

    fun isMonthlyTotal(tx: BankTx, cardLines: List<BankTx>): Boolean {
        val raw = java.text.Normalizer.normalize(tx.rawLabel, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        if (cardWord.containsMatchIn(raw) && settlement.containsMatchIn(raw)) return true
        val lines = cardLines.filter { it.currency == tx.currency && it.dateDay in (tx.dateDay - WINDOW_DAYS)..tx.dateDay }
        // One card payment of the same amount is more likely a coincidence than a settlement.
        return lines.size >= 2 && lines.sumOf { it.amountMinor } == tx.amountMinor
    }
}
