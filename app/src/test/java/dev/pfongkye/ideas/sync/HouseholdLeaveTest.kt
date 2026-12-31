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

/** Leaving a household drops the peers and the held expenses and keeps the records, so rejoining does not duplicate. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HouseholdLeaveTest {
    private lateinit var world: SyncWorld
    private lateinit var a: SyncDevice
    private lateinit var b: SyncDevice

    @Before
    fun setUp() {
        world = SyncWorld()
        a = world.device("A")
        b = world.device("B")
    }

    @After
    fun tearDown() = world.close()

    @Test
    fun leaveClearsPeersAndHeldButKeepsTheRecords() = runBlocking {
        val x1 = a.add("Carrefour Market", amount = 1250, day = 20000)
        val x2 = b.add("Carrefour Market Lyon", amount = 1250, day = 20001)
        val shared = a.add("Bakery", amount = 300, day = 20005)
        world.syncOk(a, b)
        assertTrue(a.sync.peers().isNotEmpty())
        assertNotNull(a.sync.held(x2))

        a.log.leave()

        assertTrue(a.sync.peers().isEmpty())
        assertTrue(a.sync.heldRows().isEmpty())
        assertNull(a.sync.record(x2))
        assertNotNull(a.sync.record(x1))
        assertNotNull(a.sync.record(shared))
        assertEquals(2, a.dao.allExpenses().size)
    }

    @Test
    fun forgetPeersKeepsTheHeldExpenses() = runBlocking {
        a.add("Carrefour Market", amount = 1250, day = 20000)
        val x2 = b.add("Carrefour Market Lyon", amount = 1250, day = 20001)
        world.syncOk(a, b)

        a.log.forgetPeers()

        assertTrue(a.sync.peers().isEmpty())
        assertNotNull(a.sync.held(x2))
    }
}
