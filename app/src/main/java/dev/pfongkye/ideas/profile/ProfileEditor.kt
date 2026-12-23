package dev.pfongkye.ideas.profile

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

/** Where the profile screens are. */
enum class ProfilePhase {
    /** Waiting for the device code or biometrics. Nothing of the profile is held in the state. */
    LOCKED,
    LOADING,
    READY,

    /** The file exists but cannot be read. Nothing was overwritten. The user can delete everything and start again. */
    UNREADABLE,

    /** The lock is on but the phone has no screen lock any more: the details stay closed. */
    LOCK_UNAVAILABLE,
}

/**
 * What the profile screens show. [openPersonId] is the person being edited, null on the list. [dirty] is true when
 * [profile] has changes not yet written. Holds personal data while [phase] is READY: never log it.
 */
data class ProfileUi(
    val phase: ProfilePhase = ProfilePhase.LOADING,
    val profile: Profile = Profile.EMPTY,
    val openPersonId: String? = null,
    val lockEnabled: Boolean = false,
    val dirty: Boolean = false,
    val reason: ProfileLoad.Reason? = null,
    /** The last change of the lock setting was refused (no screen lock on the phone). */
    val lockUnavailable: Boolean = false,
    /** In UNREADABLE: the safety copy can be read, so "Restore the previous copy" is offered. */
    val backupAvailable: Boolean = false,
) {
    val openPerson: Person? get() = openPersonId?.let { profile.person(it) }

    override fun toString(): String = "ProfileUi(phase=$phase, people=${profile.people.size}, open=${openPersonId != null}, dirty=$dirty)"
}

/** One line of the editor: the value as the user typed it, and how it was judged. Nothing here blocks saving. */
data class FieldCheck(val kind: FieldKind, val valid: Boolean, val warning: Boolean)

/**
 * The state machine of "Mes informations". Pure logic over a [ProfileStore] and a [ProfileLockGate], with no Android class,
 * so the JVM tests run all of it with fakes. Edits are held in [state] and written by [flush] (leaving the screen, switching
 * person, any structural change). Values are never logged.
 */
class ProfileEditor(
    private val store: ProfileStore,
    private val gate: ProfileLockGate,
    private val fields: StandardFields,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val _state = MutableStateFlow(ProfileUi(lockEnabled = gate.enabled))
    val state: StateFlow<ProfileUi> = _state

    private fun update(change: (ProfileUi) -> ProfileUi) = _state.update(change)

    /** Opens the profile: asks for the lock when it is on, then reads the file. */
    suspend fun open(auth: ProfileAuthenticator) {
        update { it.copy(phase = ProfilePhase.LOADING, lockEnabled = gate.enabled, lockUnavailable = false) }
        val opened = try {
            gate.ensureOpen(auth)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // A failing prompt must not close the app: the details stay closed.
            AuthResult.UNAVAILABLE
        }
        when (opened) {
            AuthResult.OK -> load()
            AuthResult.CANCELLED -> update { it.copy(phase = ProfilePhase.LOCKED, profile = Profile.EMPTY, openPersonId = null) }
            AuthResult.UNAVAILABLE -> update { it.copy(phase = ProfilePhase.LOCK_UNAVAILABLE, profile = Profile.EMPTY, openPersonId = null) }
        }
    }

    private fun load() {
        when (val loaded = store.load()) {
            ProfileLoad.Empty -> update { it.copy(phase = ProfilePhase.READY, profile = Profile.EMPTY, dirty = false, reason = null) }
            is ProfileLoad.Loaded -> update { it.copy(phase = ProfilePhase.READY, profile = loaded.profile, dirty = false, reason = null, backupAvailable = false) }
            is ProfileLoad.Unreadable -> update {
                it.copy(phase = ProfilePhase.UNREADABLE, profile = Profile.EMPTY, reason = loaded.reason, backupAvailable = store.hasReadableBackup())
            }
        }
    }

    /** Leaves the screens: writes pending edits, forgets the values and closes the lock gate. */
    fun close() {
        flush()
        gate.lock()
        update { ProfileUi(phase = ProfilePhase.LOCKED, lockEnabled = gate.enabled) }
    }

    // ---- people ----

    fun addPerson(type: PersonType, displayName: String): String {
        val current = ready() ?: return ""
        flush()
        var person = Person(newId(), type, displayName.trim())
        // A child lives with a parent: start with the address of the first adult.
        if (type == PersonType.CHILD) {
            val parent = current.profile.people.firstOrNull { it.type == PersonType.ME } ?: current.profile.people.firstOrNull { it.type == PersonType.PARTNER }
            if (parent != null) person = person.copy(fields = copyOf(parent, person, ADDRESS_KEYS))
        }
        update { it.copy(profile = it.profile.upsert(person), openPersonId = person.id, dirty = true) }
        flush()
        return person.id
    }

    fun openPerson(id: String) {
        val current = ready() ?: return
        if (current.profile.person(id) == null) return
        flush()
        update { it.copy(openPersonId = id) }
    }

    /** Back to the list. */
    fun closePerson() {
        flush()
        update { it.copy(openPersonId = null) }
    }

    fun rename(id: String, displayName: String) = change(id) { it.copy(displayName = displayName) }

    fun setType(id: String, type: PersonType) = change(id) { it.copy(type = type) }

    fun deletePerson(id: String) {
        ready() ?: return
        update { it.copy(profile = it.profile.remove(id), openPersonId = it.openPersonId?.takeIf { open -> open != id }, dirty = true) }
        flush()
    }

    // ---- fields ----

    /** Sets a standard field from what the user typed. A blank text removes it. The stored form follows [normalize]. */
    fun setField(personId: String, key: String, typed: String) {
        val field = fields[key] ?: return
        change(personId) { p ->
            val stored = normalize(field.kind, typed)
            p.copy(fields = if (stored.isEmpty()) p.fields - key else p.fields + (key to stored))
        }
    }

    /** Removes a standard field: its value goes and so does its line in the editor. */
    fun removeField(personId: String, key: String) = change(personId) { it.copy(fields = it.fields - key) }

    fun addCustom(personId: String, label: String, value: String = "") {
        if (label.isBlank()) return
        change(personId) { it.copy(custom = it.custom + CustomField(label.trim(), value.trim())) }
    }

    fun setCustom(personId: String, index: Int, label: String, value: String) = change(personId) { p ->
        if (index !in p.custom.indices) p else p.copy(custom = p.custom.mapIndexed { i, c -> if (i == index) CustomField(label.trim(), value.trim()) else c })
    }

    fun removeCustom(personId: String, index: Int) = change(personId) { p ->
        if (index !in p.custom.indices) p else p.copy(custom = p.custom.filterIndexed { i, _ -> i != index })
    }

    /**
     * Copies values from [fromId] to [toId]: [keys] (default [ADDRESS_KEYS]). A value already typed for the target is kept
     * unless [overwrite]. Returns how many values were copied.
     */
    fun copyFrom(toId: String, fromId: String, keys: Set<String> = ADDRESS_KEYS, overwrite: Boolean = false): Int {
        val current = ready() ?: return 0
        val from = current.profile.person(fromId) ?: return 0
        val to = current.profile.person(toId) ?: return 0
        val copied = copyOf(from, to, keys, overwrite)
        val count = copied.count { (k, v) -> to.fields[k] != v }
        if (count > 0) change(toId) { it.copy(fields = copied) }
        return count
    }

    private fun copyOf(from: Person, to: Person, keys: Set<String>, overwrite: Boolean = false): Map<String, String> {
        val out = to.fields.toMutableMap()
        keys.forEach { k ->
            val v = from.fields[k]?.takeIf { it.isNotBlank() } ?: return@forEach
            if (overwrite || out[k].isNullOrBlank()) out[k] = v
        }
        return out
    }

    /** What the editor shows under a field: valid, or to check. Never blocks saving. */
    fun check(key: String, typed: String): FieldCheck? {
        val field = fields[key] ?: return null
        if (typed.isBlank()) return FieldCheck(field.kind, valid = true, warning = false)
        val c = ProfileFormat.check(field.kind, typed)
        return FieldCheck(field.kind, c.valid, c.warning)
    }

    /** The standard fields of a section with no value for [person]: what "Ajouter un champ" offers. */
    fun missing(person: Person): List<StandardField> = fields.fields.filter { it.key !in person.fields }

    // ---- delete all and lock ----

    /** "Supprimer toutes mes informations": the file, its copy and the screen state. The lock setting stays. */
    fun deleteAll() {
        store.deleteAll()
        // With the lock stuck (no screen lock any more) the user stays on that screen and turns the lock off from there.
        val phase = if (_state.value.phase == ProfilePhase.LOCK_UNAVAILABLE) ProfilePhase.LOCK_UNAVAILABLE else ProfilePhase.READY
        update { it.copy(phase = phase, backupAvailable = false, profile = Profile.EMPTY, openPersonId = null, dirty = false, reason = null) }
    }

    /** "Restaurer la copie précédente": the readable `.bak` replaces the unreadable file, then the profile opens. */
    fun restoreBackup() {
        if (_state.value.phase != ProfilePhase.UNREADABLE) return
        if (store.restoreBackup()) load()
    }

    /** From the screen shown when the phone lost its screen lock: switches the lock off, then opens the details. */
    suspend fun turnOffLockAndOpen(auth: ProfileAuthenticator) {
        gate.setEnabled(false, auth)
        open(auth)
    }

    /** Turns the lock on or off. Asks the user first (see [ProfileLockGate.setEnabled]). */
    suspend fun setLock(on: Boolean, auth: ProfileAuthenticator) {
        val result = gate.setEnabled(on, auth)
        update { it.copy(lockEnabled = gate.enabled, lockUnavailable = result == AuthResult.UNAVAILABLE) }
    }

    // ---- writing ----

    /** Writes pending edits. */
    fun flush() {
        val current = _state.value
        if (current.phase != ProfilePhase.READY || !current.dirty) return
        store.save(current.profile)
        update { it.copy(dirty = false) }
    }

    private fun ready(): ProfileUi? = _state.value.takeIf { it.phase == ProfilePhase.READY }

    private fun change(personId: String, edit: (Person) -> Person) {
        val current = ready() ?: return
        val person = current.profile.person(personId) ?: return
        val next = edit(person)
        if (next == person) return
        update { it.copy(profile = it.profile.upsert(next), dirty = true) }
    }

    companion object {
        /** What a child shares with a parent. */
        val ADDRESS_KEYS = setOf("address", "postal_code", "city", "home_phone")

        /** The form stored for what was typed: digits for phones, ISO for dates, grouped for the social security number. */
        fun normalize(kind: FieldKind, typed: String): String {
            val t = typed.trim()
            if (t.isEmpty()) return ""
            return when (kind) {
                FieldKind.PHONE -> ProfileFormat.phoneDigits(t)
                FieldKind.DATE -> ProfileFormat.parseDate(t)?.let(ProfileFormat::toIso) ?: t
                FieldKind.SOCIAL_SECURITY -> ProfileFormat.formatSocialSecurity(t)
                else -> t
            }
        }

        /** The text shown in the editor for a stored value: grouped phone, `JJ/MM/AAAA` date. */
        fun display(kind: FieldKind, stored: String): String = when (kind) {
            FieldKind.PHONE -> ProfileFormat.formatPhone(stored)
            FieldKind.DATE -> ProfileFormat.formatDate(stored)
            else -> stored
        }
    }
}
