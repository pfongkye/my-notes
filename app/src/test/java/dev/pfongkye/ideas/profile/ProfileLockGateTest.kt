package dev.pfongkye.ideas.profile

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The lock gate with a fake authenticator: the system prompt itself (biometrics, device credential) needs a device. */
class ProfileLockGateTest {
    private class FakeAuth(var result: AuthResult = AuthResult.OK, var present: Boolean = true) : ProfileAuthenticator {
        var asked = 0
        override fun available() = present
        override suspend fun authenticate(): AuthResult { asked++; return result }
    }

    private class MemorySetting(override var enabled: Boolean = false) : ProfileLockSetting

    private var now = 1_000L
    private fun gate(setting: ProfileLockSetting = MemorySetting(), window: Long = 1_000L) = ProfileLockGate(setting, { now }, window)

    @Test
    fun withTheLockOffNothingIsAsked() = runTest {
        val auth = FakeAuth()
        assertEquals(AuthResult.OK, gate().ensureOpen(auth))
        assertEquals(0, auth.asked)
    }

    @Test
    fun withTheLockOnTheUserIsAskedOnceThenTheWindowStaysOpen() = runTest {
        val auth = FakeAuth()
        val g = gate(MemorySetting(true))
        assertFalse(g.isOpen())
        assertEquals(AuthResult.OK, g.ensureOpen(auth))
        assertEquals(AuthResult.OK, g.ensureOpen(auth))
        assertEquals(1, auth.asked)
        assertTrue(g.isOpen())
    }

    @Test
    fun theWindowRunsOutAndTheUserIsAskedAgain() = runTest {
        val auth = FakeAuth()
        val g = gate(MemorySetting(true), window = 1_000L)
        g.ensureOpen(auth)
        now += 1_000L
        assertFalse(g.isOpen())
        g.ensureOpen(auth)
        assertEquals(2, auth.asked)
    }

    @Test
    fun aRefusalKeepsTheGateClosed() = runTest {
        val auth = FakeAuth(AuthResult.CANCELLED)
        val g = gate(MemorySetting(true))
        assertEquals(AuthResult.CANCELLED, g.ensureOpen(auth))
        assertFalse(g.isOpen())
    }

    @Test
    fun lockClosesTheGateAtOnce() = runTest {
        val g = gate(MemorySetting(true))
        g.ensureOpen(FakeAuth())
        g.lock()
        assertFalse(g.isOpen())
    }

    @Test
    fun withNoScreenLockOnThePhoneTheLockCannotBeTurnedOn() = runTest {
        val setting = MemorySetting()
        val result = gate(setting).setEnabled(true, FakeAuth(present = false))
        assertEquals(AuthResult.UNAVAILABLE, result)
        assertFalse(setting.enabled)
    }

    @Test
    fun turningTheLockOnNeedsAProofAndLeavesTheGateOpen() = runTest {
        val setting = MemorySetting()
        val g = gate(setting)
        assertEquals(AuthResult.CANCELLED, g.setEnabled(true, FakeAuth(AuthResult.CANCELLED)))
        assertFalse(setting.enabled)
        assertEquals(AuthResult.OK, g.setEnabled(true, FakeAuth()))
        assertTrue(setting.enabled)
        assertTrue(g.isOpen())
    }

    @Test
    fun turningTheLockOffWhileLockedNeedsAProof() = runTest {
        val setting = MemorySetting(true)
        val g = gate(setting)
        assertEquals(AuthResult.CANCELLED, g.setEnabled(false, FakeAuth(AuthResult.CANCELLED)))
        assertTrue(setting.enabled)
        assertEquals(AuthResult.OK, g.setEnabled(false, FakeAuth()))
        assertFalse(setting.enabled)
    }

    @Test
    fun theLockCanBeTurnedOffWhenThePhoneLostItsScreenLock() = runTest {
        val setting = MemorySetting(true)
        val g = gate(setting)
        assertEquals(AuthResult.OK, g.setEnabled(false, FakeAuth(present = false)))
        assertFalse(setting.enabled)
        assertTrue(g.isOpen())
    }
}
