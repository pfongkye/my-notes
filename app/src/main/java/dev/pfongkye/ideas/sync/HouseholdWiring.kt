package dev.pfongkye.ideas.sync

import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.data.SyncDao
import dev.pfongkye.ideas.expenses.ExpenseRepository

/** [HouseholdData] on the sync tables. */
class RoomHouseholdData(private val log: SyncLog, private val dao: SyncDao) : HouseholdData {
    override suspend fun devices(): List<HouseholdDevice> =
        dao.peers().map { HouseholdDevice(it.deviceId, it.name, it.lastSync.takeIf { ms -> ms > 0 }) }

    override suspend fun leave() = log.leave()

    override suspend fun forgetPeers() = log.forgetPeers()
}

/** Runs each session as a [SyncSession] on the app database. [restoreFlag] makes the first session after a restore start a new epoch. */
class DatabaseSyncSessionRunner(
    private val database: IdeasDatabase,
    private val repository: ExpenseRepository,
    private val log: SyncLog,
    private val restoreFlag: SyncRestoreFlag,
    private val clock: () -> Long = System::currentTimeMillis,
) : SyncSessionRunner {
    override suspend fun run(channel: SyncChannel, role: SyncRole, key: ByteArray, deviceId: String, deviceName: String): SyncReport =
        SyncSession(database, repository, log, key, deviceId, deviceName, clock, restoreFlag).run(channel, role)
}
