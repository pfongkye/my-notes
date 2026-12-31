package dev.pfongkye.ideas.sync

import androidx.room.withTransaction
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.data.SyncPeerEntity
import dev.pfongkye.ideas.expenses.BudgetAlertEvent
import dev.pfongkye.ideas.expenses.ExpenseRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.security.SecureRandom
import java.util.Base64

/**
 * What a finished session did on this phone. The counts are expenses received from [peerName]; [sent] is how many
 * records this phone gave and [skipped] the records it could not send because one alone is too big for a message. [held] expenses wait in the duplicate review. [alerts] are the budgets that crossed a
 * threshold because of what arrived: the caller posts them, as it does after a local save.
 */
data class SyncReport(
    val peerId: String,
    val peerName: String,
    val added: Int,
    val updated: Int,
    val deleted: Int,
    val held: Int,
    val categoriesCreated: Int,
    val sent: Int,
    val alerts: List<BudgetAlertEvent> = emptyList(),
    val skipped: Int = 0,
)

/**
 * One sync with one other phone over a [SyncChannel], the same code on both sides ([SyncRole] only says who opened the
 * link). It has no radio, no clock and no randomness of its own: the channel, [clock] and [randomBytes] are given, so a
 * test runs whole households in memory, step by step.
 *
 * Steps:
 * 1. Stamp local edits ([SyncLog.capture]), then exchange `Hello` in clear. A different household tag ends the session
 *    ([SyncError.WrongHousehold]) and so does a protocol range with nothing in common ([SyncError.UnsupportedProtocol]),
 *    before anything else is said.
 * 2. Exchange `Auth`: each side proves it knows the household key, over both nonces, the protocol and a hash of both
 *    Hello messages ([SyncCrypto.authMac]). A bad proof is [SyncError.AuthFailed], and no data has been sent yet.
 * 3. Every later message is sealed ([SyncCipher]). Each side pulls the other's log: `Pull(afterSeq)` is answered with
 *    one `Batch`, and while `more` is true the puller asks again from `upToSeq`. Both sides pull at the same time and
 *    answer each other's pulls in the same loop, so there is no turn taking. A side says `Bye` when it has all it wanted;
 *    the session ends when both did.
 * 4. Each received batch is applied and its cursor stored in one transaction ([SyncApplier.apply]). A session cut after
 *    any message therefore resumes where it stopped: nothing is lost or applied twice.
 *
 * The cursor of a peer is the highest log number of that peer, in that peer's epoch, already applied here. It restarts
 * at 0 when the peer's epoch changed (restored backup, new device) or when the peer's log is shorter than the cursor.
 *
 * Phones relay: what this phone applied from B gets a local log number and is offered to C (but never back to B), so A
 * reaches C through B although A and C never meet.
 *
 * Before authentication a peer is not trusted to take its time: the responder waits [handshakeMs] for each of the first
 * two messages (the initiator only connects once it holds its own turn, so it sends at once), and the initiator waits
 * that long for the proof after the Hello. The wait for the responder's Hello stays as long as the channel allows,
 * because the responder may still be busy with another phone.
 *
 * A session owns its channel and closes it when it ends. Run sessions one after another, not at the same time: they
 * share the sync tables, and relay needs the first to be finished before the second reads.
 */
class SyncSession(
    private val database: IdeasDatabase,
    repository: ExpenseRepository,
    private val log: SyncLog,
    private val key: ByteArray,
    private val deviceId: String,
    private val deviceName: String,
    private val clock: () -> Long,
    private val restoreFlag: SyncRestoreFlag = SyncRestoreFlag.None,
    private val protocol: Int = SyncProtocol.PROTOCOL,
    private val minProtocol: Int = SyncProtocol.MIN_PROTOCOL,
    private val maxRecords: Int = SyncProtocol.MAX_RECORDS,
    private val maxBytes: Int = SyncProtocol.MAX_BYTES,
    private val handshakeMs: Long = HANDSHAKE_MS,
    private val randomBytes: (Int) -> ByteArray = { n -> ByteArray(n).also { SecureRandom().nextBytes(it) } },
) {
    private val sync = database.syncDao()
    private val applier = SyncApplier(database, repository, clock)
    private val mapper = SyncWireMapper(repository.dao)

    /** @throws SyncError when the session could not finish; what was applied before stays applied. */
    suspend fun run(channel: SyncChannel, role: SyncRole): SyncReport {
        try {
            return exchange(channel, role)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SyncError) {
            throw e
        } catch (e: IOException) {
            throw SyncError.Interrupted(e)
        } finally {
            channel.close()
        }
    }

    private suspend fun SyncChannel.put(bytes: ByteArray) {
        try {
            send(bytes)
        } catch (e: IOException) {
            throw SyncError.Interrupted(e)
        }
    }

    private suspend fun SyncChannel.take(): ByteArray = receive() ?: throw SyncError.Interrupted()

    /** [take] with a deadline, for the messages before the peer proved it knows the key. */
    private suspend fun SyncChannel.takeQuickly(): ByteArray =
        withTimeoutOrNull(handshakeMs) { receive() } ?: throw SyncError.Interrupted()

    private suspend fun exchange(channel: SyncChannel, role: SyncRole): SyncReport {
        log.capture(deviceId, clock(), resetEpoch = restoreFlag.isRequested())
        restoreFlag.clear()
        val meta = checkNotNull(sync.meta())
        val tag = SyncCrypto.householdTag(key)

        // 1. Hello
        val myNonce = randomBytes(NONCE_SIZE)
        val myHelloBytes = SyncCodec.encode(Hello(protocol, minProtocol, deviceId, deviceName, meta.epoch, meta.seq, tag, b64(myNonce)))
        channel.put(myHelloBytes)
        val theirHelloBytes = if (role == SyncRole.RESPONDER) channel.takeQuickly() else channel.take()
        if (theirHelloBytes.size > MAX_HELLO) throw SyncError.Corrupt("hello too large")
        val their = SyncCodec.decode(theirHelloBytes) as? Hello ?: throw SyncError.Corrupt("hello expected")
        if (!SyncCrypto.equal(tag.toByteArray(), their.householdTag.toByteArray())) throw SyncError.WrongHousehold()
        val negotiated = minOf(protocol, their.protocol)
        if (negotiated < 1 || negotiated < maxOf(minProtocol, their.minProtocol)) throw SyncError.UnsupportedProtocol(protocol, their.protocol)
        if (their.deviceId.isEmpty() || their.deviceId == deviceId) throw SyncError.Corrupt("bad device id")
        val theirNonce = try {
            Base64.getDecoder().decode(their.nonce)
        } catch (e: IllegalArgumentException) {
            throw SyncError.Corrupt("bad nonce", e)
        }
        if (theirNonce.size != NONCE_SIZE) throw SyncError.Corrupt("bad nonce")

        // 2. Auth
        val initiator = role == SyncRole.INITIATOR
        val nonceI = if (initiator) myNonce else theirNonce
        val nonceR = if (initiator) theirNonce else myNonce
        val transcript = if (initiator) SyncCrypto.transcript(myHelloBytes, theirHelloBytes) else SyncCrypto.transcript(theirHelloBytes, myHelloBytes)
        channel.put(SyncCodec.encode(Auth(b64(SyncCrypto.authMac(key, role, nonceI, nonceR, negotiated, transcript)))))
        val authBytes = channel.takeQuickly()
        if (authBytes.size > MAX_HELLO) throw SyncError.Corrupt("auth too large")
        val auth = SyncCodec.decode(authBytes) as? Auth ?: throw SyncError.AuthFailed()
        val expected = SyncCrypto.authMac(key, role.other, nonceI, nonceR, negotiated, transcript)
        val given = try {
            Base64.getDecoder().decode(auth.mac)
        } catch (e: IllegalArgumentException) {
            throw SyncError.AuthFailed()
        }
        if (!SyncCrypto.equal(expected, given)) throw SyncError.AuthFailed()
        val cipher = SyncCipher(SyncCrypto.sessionKey(key, nonceI, nonceR), role)

        // 3. Pull both ways
        val now = clock()
        val previous = sync.peer(their.deviceId)
        val cursor = if (previous != null && previous.epoch == their.epoch && previous.pulledSeq <= their.maxSeq) previous.pulledSeq else 0L
        // A new epoch (restore, delete all, rejoin) or a first meeting: the peer may have lost what it gave us before, so
        // what we hold of it now goes back once (see SyncPeerEntity.resetSeq).
        val resetSeq = if (previous != null && previous.epoch == their.epoch) previous.resetSeq else checkNotNull(sync.meta()).seq
        sync.putPeer(SyncPeerEntity(their.deviceId, their.epoch, their.deviceName, lastSeen = now, lastSync = previous?.lastSync ?: 0, pulledSeq = cursor, resetSeq = resetSeq))

        suspend fun send(message: SyncMessage) = channel.put(cipher.seal(SyncCodec.encode(message)))

        var pullDone = cursor >= their.maxSeq
        if (pullDone) send(Bye) else send(Pull(cursor))
        var peerBye = false
        var added = 0
        var updated = 0
        var deleted = 0
        var held = 0
        var categories = 0
        var sent = 0
        var skipped = 0
        val alerts = mutableListOf<BudgetAlertEvent>()
        while (!(pullDone && peerBye)) {
            when (val message = SyncCodec.decode(cipher.open(channel.take()))) {
                is Pull -> answer(message.afterSeq, their.deviceId, ::send).let {
                    sent += it.first
                    skipped += it.second
                }
                is Batch -> {
                    if (pullDone || message.records.size > MAX_RECEIVED_RECORDS) throw SyncError.Corrupt("unexpected batch")
                    // An edit made while the session runs is stamped now, so it competes with what arrives by its own time.
                    log.capture(deviceId, clock())
                    val result = applier.apply(their.deviceId, their.epoch, message)
                    added += result.added
                    updated += result.updated
                    deleted += result.deleted
                    held += result.held
                    categories += result.categoriesCreated
                    alerts += result.alerts
                    if (message.more) {
                        send(Pull(message.upToSeq))
                    } else {
                        pullDone = true
                        send(Bye)
                    }
                }
                Bye -> peerBye = true
                else -> throw SyncError.Corrupt("unexpected message")
            }
        }
        sync.peer(their.deviceId)?.let { sync.putPeer(it.copy(lastSync = clock(), lastSeen = clock())) }
        val released = applier.releaseResolved()
        added += released.added
        alerts += released.alerts
        return SyncReport(their.deviceId, their.deviceName, added, updated, deleted, held, categories, sent, alerts, skipped)
    }

    /**
     * Sends the batch that follows [afterSeq] for the phone [peerId]. Returns how many records it holds. The batch is
     * cut at [maxRecords] or [maxBytes]; `upToSeq` is then the last record it holds and `more` is true. When the log is
     * read to its end `upToSeq` is the log's last number, which also covers the records skipped because they came from
     * the peer, so the peer's cursor does not stay behind.
     *
     * A record that alone does not fit in one sealed message ([SyncProtocol.MAX_SEALED]) would fail this session at the
     * same log position every time, so it is left out and counted. Returns how many records were sent and skipped.
     */
    private suspend fun answer(afterSeq: Long, peerId: String, send: suspend (SyncMessage) -> Unit): Pair<Int, Int> {
        val (changes, last) = database.withTransaction { log.changesAfter(maxOf(afterSeq, 0), peerId, maxRecords) to (sync.meta()?.seq ?: 0) }
        val sendable = changes.mapNotNull { change -> mapper.toWire(change)?.let { change to it } }
        val fit = SyncCodec.fit(sendable.map { it.second }, maxRecords, maxBytes)
        val tooBig = fit == 1 && SyncCodec.sealedSize(sendable[0].second) > SyncProtocol.MAX_SEALED
        val records = if (tooBig) emptyList() else sendable.take(fit)
        val cut = fit < sendable.size
        val more = cut || changes.size >= maxRecords
        val upTo = when {
            cut -> sendable[fit - 1].first.record.seq
            more -> changes.last().record.seq
            else -> maxOf(last, changes.lastOrNull()?.record?.seq ?: 0, afterSeq)
        }
        send(Batch(records.map { it.second }, upTo, more))
        return records.size to (if (tooBig) 1 else 0)
    }

    private companion object {
        const val NONCE_SIZE = 16
        const val MAX_HELLO = 8 * 1024
        const val MAX_RECEIVED_RECORDS = 1000
        const val HANDSHAKE_MS = 10_000L

        fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    }
}
