package dev.pfongkye.ideas.ui

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import dev.pfongkye.ideas.profile.AuthResult
import dev.pfongkye.ideas.profile.ProfileAuthenticator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * The system prompt: fingerprint or face if the phone has them, otherwise the code, pattern or password of the phone.
 * It cannot be tested on the JVM (no Keystore or biometric hardware): the gate around it is tested with a fake.
 */
class BiometricProfileAuthenticator(
    private val activity: FragmentActivity,
    private val title: String,
    private val subtitle: String,
) : ProfileAuthenticator {
    private val allowed = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

    override fun available(): Boolean = BiometricManager.from(activity).canAuthenticate(allowed) == BiometricManager.BIOMETRIC_SUCCESS

    /**
     * BiometricPrompt registers lifecycle observers, which must happen on the main thread. The profile is opened from
     * Dispatchers.IO, so the prompt is built on the main thread here. Any failure to show it counts as unavailable
     * instead of crashing the app.
     */
    override suspend fun authenticate(): AuthResult = try {
        withContext(Dispatchers.Main.immediate) { prompt() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AuthResult.UNAVAILABLE
    }

    private suspend fun prompt(): AuthResult = suspendCancellableCoroutine { cont ->
        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (cont.isActive) cont.resume(AuthResult.OK)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    val unavailable = errorCode == BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL ||
                        errorCode == BiometricPrompt.ERROR_HW_NOT_PRESENT || errorCode == BiometricPrompt.ERROR_NO_BIOMETRICS
                    if (cont.isActive) cont.resume(if (unavailable) AuthResult.UNAVAILABLE else AuthResult.CANCELLED)
                }
            },
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(allowed)
            .build()
        prompt.authenticate(info)
        cont.invokeOnCancellation { prompt.cancelAuthentication() }
    }
}
