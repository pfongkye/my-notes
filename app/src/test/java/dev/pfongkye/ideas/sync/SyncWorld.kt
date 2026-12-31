package dev.pfongkye.ideas.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.data.BankTransactionEntity
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.expenses.ExpenseRepository
import dev.pfongkye.ideas.expenses.ReceiptLine
import dev.pfongkye.ideas.expenses.ReceiptQuantity
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals

/** A test phone: its own in-memory Room database with the sync triggers, a repository, a log, and its own fake clock. */
class SyncDevice(val name: String, private val world: SyncWorld) {
    val deviceId = "dev-$name"
    val db: IdeasDatabase = SyncTestDatabase.create(ApplicationProvider.getApplicationContext<Context>())
    val log = SyncLog(db, db.syncDao(), db.expenseDao())
    val repo = ExpenseRepository(db.expenseDao(), null, log) { "EUR" }
    val review = DuplicateReview(db, repo) { now }
    val dao get() = db.expenseDao()
    val sync get() = db.syncDao()
    val transport: SyncTransport = world.transport.attach(name, PeerEndpoint("ep-$name", SyncEndpointName.of(SyncCrypto.householdTag(world.key), deviceId)))
    val endpoint get() = PeerEndpoint("ep-$name", SyncEndpointName.of(SyncCrypto.householdTag(world.key), deviceId))

    /** This phone's time in ms. Edits are dated with it, and it moves 1 s after each edit so edits are ordered. */
    var now = BASE

    var key: ByteArray = world.key
    var protocol = SyncProtocol.PROTOCOL
    var minProtocol = SyncProtocol.MIN_PROTOCOL
    var maxRecords = SyncProtocol.MAX_RECORDS
    var maxBytes = SyncProtocol.MAX_BYTES
    var handshakeMs = 10_000L
    val restoreFlag = FakeRestoreFlag()

    fun session() = SyncSession(
        db, repo, log, key, deviceId, name, { now }, restoreFlag, protocol, minProtocol, maxRecords, maxBytes, handshakeMs,
        randomBytes = { n -> ByteArray(n) { (name[0].code * 3 + it).toByte() } },
    )

    /** Runs [block] as a user edit made at [now]: the trigger marks, dated with this phone's clock. */
    suspend fun <T> edit(block: suspend () -> T): T {
        val result = block()
        db.openHelper.writableDatabase.execSQL("UPDATE sync_record SET dirty_at = $now WHERE dirty_at IS NOT NULL")
        now += 1000
        return result
    }

    suspend fun add(
        title: String,
        amount: Long = 1000,
        day: Long = 20000,
        category: Long? = null,
        lines: List<String> = emptyList(),
        note: String = "",
    ): String = edit {
        val entity = ExpenseEntity(amountMinor = amount, currency = "EUR", categoryId = category, title = title, note = note, dateDay = day, createdAt = now)
        val id = repo.saveWithId(entity, lines.map { line(it) }.takeIf { it.isNotEmpty() }).first
        sync.recordForExpense(id)!!.syncId
    }

    fun line(name: String, total: Long = 100) = ReceiptLine(name, ReceiptQuantity(1000), total, total)

    suspend fun expense(syncId: String): ExpenseEntity? = sync.record(syncId)?.takeIf { !it.deleted }?.expenseId?.let { dao.expense(it) }

    suspend fun retitle(syncId: String, title: String) = edit { repo.saveWithId(expense(syncId)!!.copy(title = title)) }

    suspend fun remove(syncId: String) = edit { repo.delete(expense(syncId)!!) }

    suspend fun categoryNamed(name: String) = dao.categories().first { it.name == name }

    /** Every live expense as `syncId|amount|title|category|lines|day`, sorted: the comparison of two phones. */
    suspend fun snapshot(): List<String> = dao.allExpenses().map { e -> "${sync.recordForExpense(e.id)?.syncId}|${content(e)}" }.sorted()

    /** Like [snapshot] without the sync ids, to compare runs that generate their own ids. */
    suspend fun contents(): List<String> = dao.allExpenses().map { content(it) }.sorted()

    private suspend fun content(e: ExpenseEntity): String {
        val category = e.categoryId?.let { id -> dao.categories().first { it.id == id }.name }
        val lines = dao.receiptLines(e.id).joinToString(",") { "${it.name}:${it.totalMinor}" }
        return "${e.amountMinor}|${e.title}|$category|$lines|${e.dateDay}"
    }

    suspend fun draft(label: String, amount: Long, day: Long): Long = db.bankDao().insert(
        BankTransactionEntity(accountRef = "r", extKey = "k$label", fingerprint = "f$label", status = "BOOK", amountMinor = amount, currency = "EUR", dateDay = day, label = label, createdAt = 1, updatedAt = 1),
    )

    fun close() = db.close()

    companion object {
        const val BASE = 1_700_000_000_000L
    }
}

/** The restore flag outside the database, in memory. */
class FakeRestoreFlag : SyncRestoreFlag {
    var requested = false

    override fun request() {
        requested = true
    }

    override fun isRequested() = requested

    override fun clear() {
        requested = false
    }
}

/** What each phone said when a pair synced: the report, or the error that ended its session. */
class SyncOutcome(private val results: Map<String, Result<SyncReport>>) {
    fun of(device: SyncDevice): Result<SyncReport> = results.getValue(device.name)

    fun report(device: SyncDevice): SyncReport = of(device).getOrThrow()

    fun error(device: SyncDevice): SyncError = of(device).exceptionOrNull() as? SyncError ?: error("expected a SyncError on ${device.name}, got ${of(device)}")
}

/** A household of test phones sharing a key and a radio. */
class SyncWorld(val key: ByteArray = ByteArray(32) { (it * 7 + 1).toByte() }) {
    val transport = InMemoryTransport()
    private val devices = mutableListOf<SyncDevice>()

    fun device(name: String): SyncDevice = SyncDevice(name, this).also { devices += it }

    fun close() = devices.forEach { it.close() }

    /**
     * Syncs [x] with [y] through the in-memory radio, the way the app does: the phone with the smaller device id opens
     * the link and is the initiator. Both sessions run at the same time and every error is captured, not thrown.
     */
    suspend fun sync(x: SyncDevice, y: SyncDevice, fault: LinkFault? = null): SyncOutcome = coroutineScope {
        val (first, second) = if (x.deviceId < y.deviceId) x to y else y to x
        transport.nextFault = fault
        val channelFirst = first.transport.connect(second.endpoint)
        val channelSecond = second.transport.incoming().first()
        // A session that hangs is a bug: fail the test instead of waiting forever.
        val a = async { runCatching { withTimeout(TIMEOUT_MS) { first.session().run(channelFirst, SyncRole.INITIATOR) } } }
        val b = async { runCatching { withTimeout(TIMEOUT_MS) { second.session().run(channelSecond, SyncRole.RESPONDER) } } }
        SyncOutcome(mapOf(first.name to a.await(), second.name to b.await()))
    }

    /** Like [sync] but both sides must finish. */
    suspend fun syncOk(x: SyncDevice, y: SyncDevice): Pair<SyncReport, SyncReport> {
        val outcome = sync(x, y)
        return outcome.report(x) to outcome.report(y)
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
    }

    suspend fun assertConverged(vararg phones: SyncDevice) {
        val expected = phones.first().snapshot()
        for (p in phones.drop(1)) assertEquals("${phones.first().name} and ${p.name} differ", expected, p.snapshot())
    }
}
