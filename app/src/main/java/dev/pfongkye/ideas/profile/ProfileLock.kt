package dev.pfongkye.ideas.profile

import android.content.Context
import androidx.core.content.edit

/** What a request to the user for the device code, fingerprint or face ended with. */
enum class AuthResult { OK, CANCELLED, UNAVAILABLE }

/**
 * Asks the user to prove they hold the phone: device code (PIN, pattern, password) or biometrics. The real one is a system
 * prompt (`BiometricProfileAuthenticator`); tests give a fake.
 */
interface ProfileAuthenticator {
    /** False when the phone has no screen lock or biometrics set up: the lock cannot be asked for. */
    fun available(): Boolean

    suspend fun authenticate(): AuthResult
}

/** Remembers whether the user switched the lock on. Plain preference: it holds no personal data. */
interface ProfileLockSetting {
    var enabled: Boolean
}

/**
 * Until the user chooses, the lock is on when the phone has a screen lock ([defaultOn]) and off otherwise. The choice, once
 * made, is stored and kept. A phone whose screen lock is removed before any choice falls back to off.
 */
class PrefsProfileLockSetting(context: Context, private val defaultOn: () -> Boolean = { deviceIsSecure(context) }) : ProfileLockSetting {
    private val prefs = context.applicationContext.getSharedPreferences("profile_lock", Context.MODE_PRIVATE)

    override var enabled: Boolean
        get() = if (prefs.contains(KEY)) prefs.getBoolean(KEY, false) else defaultOn()
        set(value) = prefs.edit { putBoolean(KEY, value) }

    private companion object {
        const val KEY = "enabled"

        fun deviceIsSecure(context: Context): Boolean =
            (context.applicationContext.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager)?.isDeviceSecure == true
    }
}

/**
 * The optional lock of the saved details. It is a gate in the app: when it is on, the details are only shown, and only used
 * to fill a form, after the user has been asked for the device code or biometrics, then stay open for [windowMs].
 *
 * What it protects: someone who picks up the unlocked phone and opens the app. What it does not protect: the encrypted
 * file itself. The Keystore key is not tied to the lock, so this is not a defence against an attacker who can run code
 * inside the app (root, debugger). See docs/decisions.md.
 */
class ProfileLockGate(
    private val setting: ProfileLockSetting,
    private val clock: () -> Long = System::currentTimeMillis,
    private val windowMs: Long = DEFAULT_WINDOW_MS,
) {
    private var unlockedAt: Long? = null

    val enabled: Boolean get() = setting.enabled

    /** True when the details may be read now: the lock is off, or the user unlocked less than [windowMs] ago. */
    fun isOpen(): Boolean {
        if (!setting.enabled) return true
        val at = unlockedAt ?: return false
        return clock() - at in 0 until windowMs
    }

    /** Asks the user when the gate is closed. [AuthResult.OK] when the details may be used. */
    suspend fun ensureOpen(auth: ProfileAuthenticator): AuthResult {
        if (isOpen()) return AuthResult.OK
        if (!auth.available()) return AuthResult.UNAVAILABLE
        val result = auth.authenticate()
        if (result == AuthResult.OK) unlockedAt = clock()
        return result
    }

    /**
     * Switches the lock on or off. Both ask the user first, so a person who finds the phone unlocked cannot remove the lock.
     * A phone with no screen lock cannot ask: turning the lock on is refused, turning it off is allowed (nobody can be asked,
     * and the lock would otherwise lock the user out of their own details after the phone code was removed).
     */
    suspend fun setEnabled(on: Boolean, auth: ProfileAuthenticator): AuthResult {
        if (on == setting.enabled) return AuthResult.OK
        if (!auth.available()) {
            if (on) return AuthResult.UNAVAILABLE
            setting.enabled = false
            unlockedAt = null
            return AuthResult.OK
        }
        if (!isOpen()) {
            val result = auth.authenticate()
            if (result != AuthResult.OK) return result
        } else if (on) {
            // The lock is off: confirm once so that turning it on is proven to work on this phone.
            val result = auth.authenticate()
            if (result != AuthResult.OK) return result
        }
        setting.enabled = on
        unlockedAt = if (on) clock() else null
        return AuthResult.OK
    }

    /** Closes the gate now, for example when the user leaves the screen. */
    fun lock() {
        unlockedAt = null
    }

    companion object {
        /** Two minutes: long enough to choose people and review a form, short enough to ask again after a pause. */
        const val DEFAULT_WINDOW_MS = 120_000L
    }
}
