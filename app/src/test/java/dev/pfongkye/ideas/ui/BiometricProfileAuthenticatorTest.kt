package dev.pfongkye.ideas.ui

import android.hardware.biometrics.BiometricManager
import android.os.Looper
import androidx.fragment.app.FragmentActivity
import dev.pfongkye.ideas.profile.AuthResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBiometricManager
import java.util.concurrent.Executor

/**
 * The real prompt needs biometric hardware and the Keystore, so Robolectric cannot show it. What is covered is the
 * contract the profile gate relies on: called from Dispatchers.IO it does not crash and always returns an AuthResult.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BiometricProfileAuthenticatorTest {
    private val scope = CoroutineScope(Dispatchers.IO)

    private fun settle() {
        // The authenticator hops to the main looper, which the test thread owns, so the looper is pumped.
        repeat(20) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private fun authenticator(activity: FragmentActivity) = BiometricProfileAuthenticator(activity, "Title", "Subtitle")

    @Test
    fun authenticateFromIoShowsThePromptWithoutCrashing() {
        val activity = Robolectric.buildActivity(FragmentActivity::class.java).setup().get()
        val result = scope.async { authenticator(activity).authenticate() }
        settle()
        // The prompt is up and waits for the user: no crash on the wrong thread, no result yet.
        assertFalse(result.isCompleted)
        result.cancel()
        settle()
        assertTrue(result.isCancelled)
    }

    @Test
    fun failureToShowThePromptCountsAsUnavailable() {
        class BrokenActivity : FragmentActivity() {
            override fun getMainExecutor(): Executor = throw IllegalStateException("no executor")
        }
        val activity = Robolectric.buildActivity(BrokenActivity::class.java).setup().get()
        val result = scope.async { authenticator(activity).authenticate() }
        settle()
        assertTrue(result.isCompleted)
        assertEquals(AuthResult.UNAVAILABLE, result.getCompleted())
    }

    @Test
    fun availableFollowsTheBiometricManager() {
        val activity = Robolectric.buildActivity(FragmentActivity::class.java).setup().get()
        val manager = Shadow.extract<ShadowBiometricManager>(activity.getSystemService(BiometricManager::class.java))
        manager.setCanAuthenticate(false)
        assertFalse(authenticator(activity).available())
        manager.setCanAuthenticate(true)
        assertTrue(authenticator(activity).available())
    }
}
