package dev.pfongkye.ideas.sync

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Three phones with their own real in-memory databases, syncing through [InMemoryTransport]: LWW, relay, resume. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncEngineTest {
    private lateinit var world: SyncWorld
    private lateinit var a: SyncDevice
    private lateinit var b: SyncDevice
    private lateinit var c: SyncDevice

    @Before
    fun setUp() {
        world = SyncWorld()
        a = world.device("A")
        b = world.device("B")
        c = world.device("C")
    }

    @After
    fun tearDown() = world.close()

    @Test
    fun aNewExpenseReachesTheOtherPhonesWithItsLines() = runBlocking {
        val id = a.add("Carrefour", amount = 1250, lines = listOf("Milk", "Bread"))
        val (reportA, reportB) = world.syncOk(a, b)
        world.syncOk(a, c)
        assertEquals(1, reportB.added)
        assertEquals(0, reportA.added)
        assertEquals(1, reportB.sent + reportA.sent)
        for (p in listOf(b, c)) {
            val e = p.expense(id)!!
            assertEquals("Carrefour", e.title)
            assertEquals(1250L, e.amountMinor)
            assertEquals(listOf("Milk", "Bread"), p.dao.receiptLines(e.id).map { it.name })
        }
        world.assertConverged(a, b, c)
    }

    @Test
    fun aReachesCThroughBWhenTheyNeverMeet() = runBlocking {
        val id = a.add("Cinema", amount = 900)
        world.syncOk(a, b)
        assertNull(c.expense(id))
        val (_, reportC) = world.syncOk(b, c)
        assertEquals(1, reportC.added)
        assertEquals("Cinema", c.expense(id)!!.title)
        // B gave C what it had from A, and the record says where it came from.
        assertEquals(a.deviceId, b.sync.record(id)!!.fromPeer)
        assertEquals(b.deviceId, c.sync.record(id)!!.fromPeer)
        world.assertConverged(a, b, c)
    }

    @Test
    fun anEditAndADeletePropagate() = runBlocking {
        val id = a.add("Shop")
        world.syncOk(a, b)
        world.syncOk(b, c)
        a.retitle(id, "Shop edited")
        world.syncOk(a, b)
        world.syncOk(b, c)
        assertEquals("Shop edited", c.expense(id)!!.title)
        val (_, reportC) = run {
            a.remove(id)
            world.syncOk(a, b)
            world.syncOk(b, c)
        }
        assertEquals(1, reportC.deleted)
        assertNull(c.expense(id))
        assertNull(b.expense(id))
        assertTrue(c.sync.record(id)!!.deleted)
        world.assertConverged(a, b, c)
        assertEquals(emptyList<String>(), c.snapshot())
    }

    private suspend fun syncOrder(order: List<Pair<SyncDevice, SyncDevice>>, times: Int = 2) {
        repeat(times) { for ((x, y) in order) world.syncOk(x, y) }
    }

    private fun orders(): List<List<Pair<SyncDevice, SyncDevice>>> {
        val pairs = listOf(a to b, b to c, a to c)
        return listOf(
            listOf(pairs[0], pairs[1], pairs[2]), listOf(pairs[0], pairs[2], pairs[1]), listOf(pairs[1], pairs[0], pairs[2]),
            listOf(pairs[1], pairs[2], pairs[0]), listOf(pairs[2], pairs[0], pairs[1]), listOf(pairs[2], pairs[1], pairs[0]),
        )
    }

    @Test
    fun concurrentEditsGiveTheLatestVersionOnEveryPhoneInEverySyncOrder() = runBlocking {
        for ((n, order) in orders().withIndex()) {
            val w = SyncWorld()
            val x = w.device("A")
            val y = w.device("B")
            val z = w.device("C")
            try {
                val id = x.add("Original")
                w.syncOk(x, y)
                w.syncOk(y, z)
                x.now = SyncDevice.BASE + 10_000
                x.retitle(id, "From A")
                y.now = SyncDevice.BASE + 20_000
                y.retitle(id, "From B")
                val byName = mapOf("A" to x, "B" to y, "C" to z)
                for (round in 0 until 2) for ((p, q) in order) w.syncOk(byName.getValue(p.name), byName.getValue(q.name))
                for (p in listOf(x, y, z)) assertEquals("order $n on ${p.name}", "From B", p.expense(id)!!.title)
                w.assertConverged(x, y, z)
            } finally {
                w.close()
            }
        }
    }

    @Test
    fun deleteAfterEditDeletesAndEditAfterDeleteRevives() = runBlocking {
        for (deleteFirst in listOf(true, false)) {
            val w = SyncWorld()
            val x = w.device("A")
            val y = w.device("B")
            try {
                val id = x.add("Target")
                w.syncOk(x, y)
                if (deleteFirst) {
                    x.now = SyncDevice.BASE + 10_000
                    x.remove(id)
                    y.now = SyncDevice.BASE + 20_000
                    y.retitle(id, "Edited later")
                } else {
                    y.now = SyncDevice.BASE + 10_000
                    y.retitle(id, "Edited first")
                    x.now = SyncDevice.BASE + 20_000
                    x.remove(id)
                }
                w.syncOk(x, y)
                w.syncOk(x, y)
                w.assertConverged(x, y)
                if (deleteFirst) {
                    assertEquals("the later edit wins over the delete", "Edited later", x.expense(id)?.title)
                    assertEquals("Edited later", y.expense(id)?.title)
                } else {
                    assertNull("the later delete wins over the edit", x.expense(id))
                    assertNull(y.expense(id))
                }
            } finally {
                w.close()
            }
        }
    }

    @Test
    fun aSlowClockEditMadeAfterSeeingANewerVersionStillWins() = runBlocking {
        val id = a.add("Original")
        a.now = SyncDevice.BASE + 100_000
        a.retitle(id, "From A")
        world.syncOk(a, b)
        world.syncOk(a, c)
        // B's clock is far behind A's, but B edits after it saw A's version.
        b.now = SyncDevice.BASE - 500_000
        b.retitle(id, "From B after A")
        world.syncOk(a, b)
        world.syncOk(b, c)
        for (p in listOf(a, b, c)) assertEquals(p.name, "From B after A", p.expense(id)!!.title)
        val hlcA = Hlc.decode(a.sync.record(id)!!.hlc)!!
        assertTrue("the slow clock did not make the version older", hlcA.wall >= SyncDevice.BASE + 100_000)
    }

    @Test
    fun aDeleteReachesAPhoneThatSawNothingAndKeepsAnOlderVersionOut() = runBlocking {
        val id = a.add("Gone")
        world.syncOk(a, b)
        a.now = SyncDevice.BASE + 10_000
        a.remove(id)
        world.syncOk(a, c)
        assertNull(c.expense(id))
        // B still has the live, older version and offers it to C: the tombstone C kept wins.
        val (_, reportC) = world.syncOk(b, c)
        assertEquals(0, reportC.added)
        assertNull(c.expense(id))
        world.syncOk(a, b)
        assertNull(b.expense(id))
    }

    @Test
    fun rerunningAFinishedSyncChangesNothing() = runBlocking {
        a.add("One", lines = listOf("x"))
        b.add("Two")
        world.syncOk(a, b)
        world.syncOk(a, b)
        val before = listOf(a, b).map { it.sync.records() to it.sync.meta() }
        val peersBefore = listOf(a, b).map { it.sync.peers().map { p -> p.deviceId to p.pulledSeq } }
        val (reportA, reportB) = world.syncOk(a, b)
        val after = listOf(a, b).map { it.sync.records() to it.sync.meta() }
        assertEquals(before, after)
        assertEquals(peersBefore, listOf(a, b).map { it.sync.peers().map { p -> p.deviceId to p.pulledSeq } })
        for (r in listOf(reportA, reportB)) assertEquals(listOf(0, 0, 0, 0), listOf(r.added, r.updated, r.deleted, r.held))
        assertEquals(0, reportA.sent)
        assertEquals(0, reportB.sent)
    }

    @Test
    fun theSameVersionArrivingThroughAnotherPhoneIsIgnoredWithoutANewLogNumber() = runBlocking {
        val id = a.add("Shared", lines = listOf("x"))
        world.syncOk(a, b)
        world.syncOk(a, c)
        val recordC = c.sync.record(id)
        val metaC = c.sync.meta()
        val recordB = b.sync.record(id)
        val metaB = b.sync.meta()
        // B offers C the version C already has from A, and the other way round.
        val (reportB, reportC) = world.syncOk(b, c)
        assertEquals(listOf(0, 0, 0), listOf(reportC.added, reportC.updated, reportC.deleted))
        assertEquals(listOf(0, 0, 0), listOf(reportB.added, reportB.updated, reportB.deleted))
        assertEquals(1, reportB.sent)
        assertEquals(recordC, c.sync.record(id))
        assertEquals(metaC!!.seq, c.sync.meta()!!.seq)
        assertEquals(recordB, b.sync.record(id))
        assertEquals(metaB!!.seq, b.sync.meta()!!.seq)
    }

    @Test
    fun theCursorOfThePeerMovesWithEachBatch() = runBlocking {
        repeat(5) { a.add("Item $it", amount = 100L + it, day = 20000L + it * 10) }
        a.maxRecords = 2
        b.maxRecords = 2
        world.syncOk(a, b)
        assertEquals(5, b.dao.expenseCount())
        assertEquals(a.sync.meta()!!.seq, b.sync.peer(a.deviceId)!!.pulledSeq)
        assertEquals(a.sync.meta()!!.epoch, b.sync.peer(a.deviceId)!!.epoch)
    }

    @Test
    fun aBatchIsCutBySizeAndTheSessionStillCarriesEverything() = runBlocking {
        repeat(6) { a.add("Item $it with a long title ${"x".repeat(300)}", amount = 100L + it, day = 20000L + it * 10) }
        a.maxBytes = 700
        val (_, reportB) = world.syncOk(a, b)
        assertEquals(6, reportB.added)
        world.assertConverged(a, b)
    }

    /**
     * Both phones start from the same synced base, then diverge: A edits one expense, deletes another and adds one; B
     * adds one with lines and edits one of A's. Two records per batch, so each direction needs several batches.
     */
    private suspend fun diverge(w: SyncWorld, x: SyncDevice, y: SyncDevice) {
        x.maxRecords = 2
        y.maxRecords = 2
        val one = x.add("A one", amount = 100, lines = listOf("Milk"))
        val two = x.add("A two", amount = 200, day = 20010)
        x.add("A three", amount = 300, day = 20020)
        val bOne = y.add("B one", amount = 500, day = 20040)
        w.syncOk(x, y)
        x.retitle(one, "A one edited")
        x.remove(two)
        x.add("A four", amount = 400, day = 20030)
        y.now += 100_000
        y.add("B two", amount = 600, day = 20050, lines = listOf("Eggs", "Rice"))
        y.retitle(bOne, "B one edited")
        y.add("B three", amount = 700, day = 20060)
    }

    private suspend fun assertNoExpenseTwice(p: SyncDevice) {
        val ids = p.snapshot().map { it.substringBefore('|') }
        assertEquals(p.name, ids.size, ids.toSet().size)
    }

    @Test
    fun aSessionCutAfterAnyMessageResumesToTheSameResultAsAnUninterruptedOne() = runBlocking {
        val baseline = SyncWorld()
        val expected = try {
            val x = baseline.device("A")
            val y = baseline.device("B")
            diverge(baseline, x, y)
            baseline.syncOk(x, y)
            baseline.syncOk(x, y)
            assertEquals(x.snapshot(), y.snapshot())
            x.contents()
        } finally {
            baseline.close()
        }
        assertEquals(6, expected.size)
        assertTrue(expected.any { it.contains("A one edited") } && expected.none { it.contains("A two") })
        var interruptions = 0
        for (sender in listOf("A", "B")) {
            for (k in 1..10) {
                val w = SyncWorld()
                try {
                    val x = w.device("A")
                    val y = w.device("B")
                    diverge(w, x, y)
                    val outcome = w.sync(x, y, LinkFault(cutAfterSends = mapOf(sender to k)))
                    val cut = listOf(x, y).filter { outcome.of(it).isFailure }
                    if (cut.isNotEmpty()) interruptions++
                    for (p in cut) assertTrue("$sender/$k ${p.name}: ${outcome.error(p)}", outcome.error(p) is SyncError.Interrupted)
                    // What was applied before the cut is consistent, and the next run finishes the job.
                    assertNoExpenseTwice(x)
                    assertNoExpenseTwice(y)
                    w.syncOk(x, y)
                    w.syncOk(x, y)
                    assertEquals("cut after $k sends of $sender", x.snapshot(), y.snapshot())
                    assertEquals("cut after $k sends of $sender", expected, x.contents())
                    assertEquals(expected, y.contents())
                } finally {
                    w.close()
                }
            }
        }
        assertTrue("cuts really interrupted sessions ($interruptions)", interruptions >= 12)
    }

    @Test
    fun aRestoredPhoneStartsANewEpochAndItsPeersReadItFromTheStart() = runBlocking {
        val ids = (1..7).map { a.add("Old $it", amount = 100L * it, day = 20000L + it * 10) }
        world.syncOk(a, b)
        val oldEpoch = a.sync.meta()!!.epoch
        assertEquals(7L, b.sync.peer(a.deviceId)!!.pulledSeq)
        // A is restored from a backup made when only 5 expenses existed: its log is shorter.
        val raw = a.db.openHelper.writableDatabase
        a.sync.setGuard(1)
        for (id in ids.drop(5)) {
            a.dao.deleteExpense(a.dao.expense(a.sync.record(id)!!.expenseId!!)!!)
            raw.execSQL("DELETE FROM sync_record WHERE sync_id = '$id'")
        }
        a.sync.setGuard(0)
        raw.execSQL("UPDATE sync_meta SET seq = 5")
        a.restoreFlag.request()
        val fresh1 = a.add("After restore 1", amount = 11)
        val fresh2 = a.add("After restore 2", amount = 22)
        val (reportA, reportB) = world.syncOk(a, b)
        assertEquals(2, reportB.added)
        assertEquals("the 2 expenses the backup lost come back from B", 2, reportA.added)
        assertTrue(a.sync.meta()!!.epoch != oldEpoch)
        assertEquals("5 of the backup, 2 new ones and the 2 that came back", 9L, a.sync.meta()!!.seq)
        assertNotNull(b.expense(fresh1))
        assertNotNull(b.expense(fresh2))
        assertEquals(a.sync.meta()!!.epoch, b.sync.peer(a.deviceId)!!.epoch)
        // The 5 known expenses came again and were not duplicated; the 2 lost to the backup came back to A.
        assertEquals(9, b.dao.expenseCount())
        assertEquals(9, a.dao.expenseCount())
        assertNotNull(a.expense(ids[5]))
        assertNotNull(a.expense(ids[6]))
        world.assertConverged(a, b)
        // What A makes after that is not sent back to it again.
        a.add("Later", amount = 33)
        val (again, _) = world.syncOk(a, b)
        assertEquals(0, again.added)
        assertEquals(b.snapshot().size, b.snapshot().map { it.substringBefore('|') }.toSet().size)
        assertTrue(!a.restoreFlag.requested)
    }

    @Test
    fun aPhoneThatDeletedAllItsDataAndRejoinsGetsItsOwnExpensesBack() = runBlocking {
        val ids = (1..3).map { a.add("Mine $it", amount = 100L * it, day = 20000L + it * 10) }
        world.syncOk(a, b)
        // Delete all data on A: expenses and sync bookkeeping go, a new epoch starts, the key is forgotten and given again.
        a.sync.setGuard(1)
        a.dao.allExpenses().forEach { a.dao.deleteExpense(it) }
        a.sync.setGuard(0)
        a.log.clearAll()
        world.sync(a, b).report(a)
        assertEquals(3, a.dao.expenseCount())
        for (id in ids) assertNotNull(a.expense(id))
        world.assertConverged(a, b)
    }

    @Test
    fun aRecordTooBigForOneMessageIsSkippedAndTheRestStillSyncs() = runBlocking {
        val random = java.util.Random(7)
        val noise = String(CharArray(60_000) { ('a' + random.nextInt(26)) })
        val big = a.add("Huge", amount = 5, note = noise)
        val small = a.add("Small", amount = 6, day = 20100)
        val (reportA, reportB) = world.syncOk(a, b)
        assertEquals(1, reportA.skipped)
        assertEquals(1, reportA.sent)
        assertEquals(1, reportB.added)
        assertNull(b.expense(big))
        assertNotNull(b.expense(small))
        assertEquals("the cursor moved past the record that cannot travel", 2L, b.sync.peer(a.deviceId)!!.pulledSeq)
    }

    @Test
    fun aPeerWhoseLogIsShorterThanTheCursorIsReadFromTheStartEvenInTheSameEpoch() = runBlocking {
        repeat(3) { a.add("Old $it", amount = 100L + it, day = 20000L + it * 10) }
        world.syncOk(a, b)
        assertEquals(3L, b.sync.peer(a.deviceId)!!.pulledSeq)
        // A's log numbering went back (a copy of an older database under the same epoch).
        a.db.openHelper.writableDatabase.execSQL("UPDATE sync_meta SET seq = 0")
        a.db.openHelper.writableDatabase.execSQL("UPDATE sync_record SET seq = 0")
        val fresh = a.add("New", amount = 999)
        val (_, reportB) = world.syncOk(a, b)
        assertEquals(1, reportB.added)
        assertEquals("New", b.expense(fresh)!!.title)
        assertEquals(1L, b.sync.peer(a.deviceId)!!.pulledSeq)
    }

    @Test
    fun deletingEverythingOnOnePhoneDoesNotDeleteOnTheOthers() = runBlocking {
        a.add("Keep 1")
        a.add("Keep 2", amount = 2000, day = 20100)
        world.syncOk(a, b)
        world.syncOk(b, c)
        b.repo.deleteAll()
        assertEquals(0, b.dao.expenseCount())
        assertEquals(emptyList<Any>(), b.sync.records())
        world.syncOk(a, b)
        world.syncOk(b, c)
        assertEquals(2, a.dao.expenseCount())
        assertEquals(2, c.dao.expenseCount())
        assertTrue("no tombstone was made anywhere", a.sync.records().none { it.deleted } && c.sync.records().none { it.deleted })
    }

    @Test
    fun aFarFutureClockCannotPushTheOthersMoreThanADayAhead() = runBlocking {
        a.now = SyncDevice.BASE + 400L * 24 * 3600 * 1000
        a.add("Time traveller")
        b.now = SyncDevice.BASE
        world.syncOk(a, b)
        val meta = b.sync.meta()!!
        assertTrue("clock wall ${meta.hlcWall}", meta.hlcWall <= SyncDevice.BASE + Hlc.MAX_FUTURE_MS + 1000)
        assertEquals(1, b.dao.expenseCount())
    }
}
