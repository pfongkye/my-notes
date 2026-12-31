package dev.pfongkye.ideas.sync

import kotlinx.coroutines.flow.first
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

private object SyncCodecTestKeys {
    fun key(title: String) = dev.pfongkye.ideas.expenses.SimilarExpenses.merchantKey(title)
}

/** The same purchase typed on two phones: held, reviewed, merged everywhere. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncDuplicateTest {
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

    /** A typed "Carrefour Market", B typed "Carrefour Market Lyon" the next day: the same shopping. */
    private suspend fun twoTypings(aLines: List<String> = emptyList(), bLines: List<String> = emptyList()): Pair<String, String> {
        val x1 = a.add("Carrefour Market", amount = 1250, day = 20000, lines = aLines)
        val x2 = b.add("Carrefour Market Lyon", amount = 1250, day = 20001, lines = bLines)
        return x1 to x2
    }

    private suspend fun liveIds(p: SyncDevice) = p.snapshot().map { it.substringBefore('|') }

    @Test
    fun aReceivedExpenseThatLooksLikeALocalOneIsHeldNotInserted() = runBlocking {
        val (x1, x2) = twoTypings()
        val (reportA, reportB) = world.syncOk(a, b)
        assertEquals(1, reportA.held)
        assertEquals(1, reportB.held)
        assertEquals(0, reportA.added)
        assertEquals(listOf(x1), liveIds(a))
        assertEquals(listOf(x2), liveIds(b))
        val held = a.sync.held(x2)!!
        assertEquals(x1, held.matchesSyncId)
        assertTrue(a.sync.record(x2)!!.held)
        assertEquals("Carrefour Market Lyon", SyncCodec.decodeExpense(held.payload).title)
        // Asking again does not hold it twice and does not insert it.
        world.syncOk(a, b)
        assertEquals(listOf(x1), liveIds(a))
        assertEquals(1, a.sync.heldRows().size)
        // A held expense is not offered to the other phones.
        val (_, reportC) = world.syncOk(a, c)
        assertEquals(1, reportC.added)
        assertNull(c.expense(x2))
    }

    @Test
    fun expensesThatDoNotLookAlikeAreInsertedNormally() = runBlocking {
        a.add("Carrefour Market", amount = 1250, day = 20000)
        b.add("Carrefour Market", amount = 1251, day = 20000) // other amount
        b.add("Carrefour Market", amount = 1250, day = 20003) // three days later
        b.add("Pharmacie", amount = 1250, day = 20000) // other merchant
        b.add("Carrefour City", amount = 1250, day = 20001) // one word in common only
        val (reportA, _) = world.syncOk(a, b)
        assertEquals(4, reportA.added)
        assertEquals(0, reportA.held)
        assertEquals(5, a.dao.expenseCount())
    }

    @Test
    fun theSameTitleTwoDaysApartIsHeldAndTitlesWithNothingToCompareOnlyMatchWhenIdentical() = runBlocking {
        a.add("Carrefour Market", amount = 1250, day = 20000)
        a.add("CB", amount = 500, day = 20000)
        b.add("Carrefour Market", amount = 1250, day = 20002)
        b.add("CB", amount = 500, day = 20001)
        b.add("PRLV", amount = 500, day = 20001)
        val (reportA, _) = world.syncOk(a, b)
        // "CB" and "PRLV" have no merchant key at all (payment words only): only the identical title is held.
        assertEquals("", SyncCodecTestKeys.key("CB") + SyncCodecTestKeys.key("PRLV"))
        assertEquals("PRLV is not a duplicate of CB", 1, reportA.added)
        assertEquals(2, reportA.held)
    }

    @Test
    fun keepBothInsertsTheHeldExpenseAndAskingAgainDoesNotHoldItAgain() = runBlocking {
        val (x1, x2) = twoTypings()
        world.syncOk(a, b)
        a.review.keepBoth(x2)
        assertEquals(setOf(x1, x2), liveIds(a).toSet())
        assertEquals(emptyList<Any>(), a.sync.heldRows())
        val record = a.sync.record(x2)!!
        assertTrue(!record.held && !record.deleted && record.seq > 0)
        assertEquals(b.deviceId, record.fromPeer)
        world.syncOk(a, b)
        assertEquals(setOf(x1, x2), liveIds(a).toSet())
        // B is still holding A's expense; the third phone gets both without a question: A already ruled on the pair.
        val (_, reportC) = world.syncOk(a, c)
        assertEquals(2, reportC.added)
        assertEquals(0, reportC.held)
        assertEquals(setOf(x1, x2), liveIds(c).toSet())
    }

    @Test
    fun theReviewListShowsBothSidesAndUpdates() = runBlocking {
        val (x1, x2) = twoTypings(aLines = listOf("Milk"), bLines = listOf("Milk", "Bread"))
        assertEquals(0, a.review.pending().first().size)
        world.syncOk(a, b)
        val pair = a.review.pending().first().single()
        assertEquals(x2, pair.syncId)
        assertEquals("Carrefour Market Lyon", pair.incoming.title)
        assertEquals("Carrefour Market", pair.local!!.title)
        assertEquals(2, pair.incomingLineCount)
        assertEquals(1, pair.localLineCount)
        assertEquals(1, a.review.count().first())
        a.review.keepBoth(x2)
        assertEquals(0, a.review.pending().first().size)
        assertEquals(0, a.review.count().first())
        assertNotNull(a.expense(x1))
    }

    @Test
    fun mergeKeepsTheExpenseWithMoreLinesAndTheMergeReachesAPhoneThatNeverSawTheLoser() = runBlocking {
        val (x1, x2) = twoTypings(aLines = emptyList(), bLines = listOf("Milk", "Bread"))
        world.syncOk(a, b)
        a.now += 10_000
        a.review.merge(x2)
        // B's typing has the receipt lines, so it wins, and A's own expense is the loser.
        assertEquals(listOf(x2), liveIds(a))
        assertEquals(2, a.dao.receiptLines(a.expense(x2)!!.id).size)
        assertEquals(x2, a.sync.record(x1)!!.mergedInto)
        assertTrue(a.sync.record(x1)!!.deleted)
        world.syncOk(a, c)
        assertEquals("C never shows the duplicate", listOf(x2), liveIds(c))
        assertEquals(x2, c.sync.record(x1)!!.mergedInto)
        // B held A's expense: the merge tombstone ends that, and nothing is left to review.
        world.syncOk(a, b)
        assertEquals(listOf(x2), liveIds(b))
        assertEquals(emptyList<Any>(), b.sync.heldRows())
        assertEquals(x2, b.sync.record(x1)!!.mergedInto)
        world.assertConverged(a, b, c)
    }

    @Test
    fun whenTheIncomingExpenseLosesItsRecordBecomesAMergeTombstoneThatTravels() = runBlocking {
        val (x1, x2) = twoTypings(aLines = listOf("Milk", "Bread"), bLines = emptyList())
        world.syncOk(a, b)
        a.review.merge(x2)
        assertEquals(listOf(x1), liveIds(a))
        assertEquals(x1, a.sync.record(x2)!!.mergedInto)
        assertTrue(a.sync.held(x2) == null)
        world.syncOk(a, b)
        // B had typed x2 itself: it is deleted there, and B takes the winner in.
        assertNull(b.expense(x2))
        assertEquals(listOf(x1), liveIds(b))
        world.syncOk(b, c)
        assertEquals(listOf(x1), liveIds(c))
        world.assertConverged(a, b, c)
    }

    @Test
    fun aTieGoesToTheSmallerSyncIdOnEveryPhoneNoMatterWhoDecides() = runBlocking {
        val (x1, x2) = twoTypings()
        world.syncOk(a, b)
        a.review.merge(x2)
        b.review.merge(x1)
        val winner = minOf(x1, x2)
        assertEquals(listOf(winner), liveIds(a))
        assertEquals(listOf(winner), liveIds(b))
        // Both phones merged the same pair on their own: neither deletes the copy the other kept.
        world.syncOk(a, b)
        world.syncOk(b, c)
        world.syncOk(a, c)
        for (p in listOf(a, b, c)) assertEquals(p.name, listOf(winner), liveIds(p))
    }

    @Test
    fun twoPhonesMergingTheSamePairInOppositeDirectionsEndWithTheSmallerSyncIdEverywhere() = runBlocking {
        val (x1, x2) = twoTypings(aLines = listOf("Milk"), bLines = emptyList())
        world.syncOk(a, b)
        // B adds lines to its copy before it decides, so the line count says B's x2 wins while A's says x1 wins.
        b.edit { b.repo.saveWithId(b.expense(x2)!!, listOf(b.line("Milk"), b.line("Eggs"))) }
        a.review.merge(x2)
        b.review.merge(x1)
        assertEquals(listOf(x1), liveIds(a))
        assertEquals(listOf(x2), liveIds(b))
        world.syncOk(a, b)
        world.syncOk(b, c)
        world.syncOk(a, c)
        world.syncOk(a, b)
        world.syncOk(b, c)
        val winner = minOf(x1, x2)
        for (p in listOf(a, b, c)) assertEquals(p.name, listOf(winner), liveIds(p))
        world.assertConverged(a, b, c)
        for (p in listOf(a, b, c)) assertEquals(p.name, maxOf(x1, x2).let { p.sync.record(it)!!.mergedInto }, winner)
    }

    @Test
    fun aMergeTombstoneIsFinalWhateverTheClocksSay() = runBlocking {
        val (x1, x2) = twoTypings(aLines = listOf("Milk"), bLines = emptyList())
        world.syncOk(a, b)
        a.review.merge(x2) // A's x1 wins, B's x2 loses
        // B edits its x2 later by its own clock, before it hears of the merge.
        b.now = SyncDevice.BASE + 500_000
        b.retitle(x2, "Carrefour Market Lyon edited")
        world.syncOk(a, b)
        world.syncOk(a, b)
        assertNull("A ignores the later edit of the merged expense", a.expense(x2))
        assertNull("B applies the merge over its later edit", b.expense(x2))
        assertEquals(x1, b.sync.record(x2)!!.mergedInto)
        assertEquals(listOf(x1), liveIds(a))
        assertEquals(listOf(x1), liveIds(b))
    }

    @Test
    fun oneKeepingBothAndAnotherMergingEndTheSameEverywhere() = runBlocking {
        val (x1, x2) = twoTypings(aLines = listOf("Milk"), bLines = emptyList())
        world.syncOk(a, b)
        a.review.merge(x2) // x2 loses
        b.review.keepBoth(x1) // B keeps both
        assertEquals(setOf(x1, x2), liveIds(b).toSet())
        world.syncOk(a, b)
        world.syncOk(b, c)
        world.syncOk(a, c)
        for (p in listOf(a, b, c)) assertEquals(p.name, listOf(x1), liveIds(p))
    }

    @Test
    fun aHeldExpenseIsReleasedWhenItsMatchGoesAway() = runBlocking {
        val (x1, x2) = twoTypings()
        world.syncOk(a, b)
        assertEquals(1, a.sync.heldRows().size)
        // The user deletes the expense the held one resembled; the end of the next session lets the held one in.
        a.remove(x1)
        world.syncOk(a, c)
        assertEquals(emptyList<Any>(), a.sync.heldRows())
        assertEquals(listOf(x2), liveIds(a))
        assertTrue(!a.sync.record(x2)!!.held)
    }

    @Test
    fun mergingAnExpenseWhoseMatchWasDeletedJustKeepsIt() = runBlocking {
        val (x1, x2) = twoTypings()
        world.syncOk(a, b)
        a.remove(x1)
        a.review.merge(x2)
        assertEquals(listOf(x2), liveIds(a))
    }
}
