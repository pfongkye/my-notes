package dev.pfongkye.ideas.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.profile.PersonType
import dev.pfongkye.ideas.profile.ProfileAuthenticator
import dev.pfongkye.ideas.profile.ProfileEditor
import dev.pfongkye.ideas.profile.ProfilePhase
import dev.pfongkye.ideas.profile.ProfileUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Holds the [ProfileEditor] of the "Mes informations" screens. The values live in memory only while the screens are open. */
class ProfileViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as IdeasApp).container
    private val editor = ProfileEditor(container.profileStore, container.profileLock, container.standardFields)

    val state: StateFlow<ProfileUi> = editor.state
    val fields get() = container.standardFields

    /** Asks for the lock when it is on, then reads the file. Does nothing when the details are already open. */
    fun open(auth: ProfileAuthenticator) {
        if (editor.state.value.phase == ProfilePhase.READY) return
        viewModelScope.launch { withContext(Dispatchers.IO) { editor.open(auth) } }
    }

    /** The screens went to the background: pending edits are written and, with the lock on, the values leave memory. */
    fun onStop() {
        if (container.profileLock.enabled) editor.close() else editor.flush()
    }

    fun close() = editor.close()

    fun addPerson(type: PersonType, name: String) = editor.addPerson(type, name)
    fun openPerson(id: String) = editor.openPerson(id)
    fun closePerson() = editor.closePerson()
    fun rename(id: String, name: String) = editor.rename(id, name)
    fun setType(id: String, type: PersonType) = editor.setType(id, type)
    fun deletePerson(id: String) = editor.deletePerson(id)
    fun setField(id: String, key: String, text: String) = editor.setField(id, key, text)
    fun removeField(id: String, key: String) = editor.removeField(id, key)
    fun addCustom(id: String, label: String) = editor.addCustom(id, label)
    fun setCustom(id: String, index: Int, label: String, value: String) = editor.setCustom(id, index, label, value)
    fun removeCustom(id: String, index: Int) = editor.removeCustom(id, index)
    fun copyFrom(toId: String, fromId: String, keys: Set<String>) = editor.copyFrom(toId, fromId, keys)
    fun check(key: String, typed: String) = editor.check(key, typed)
    fun deleteAll() = editor.deleteAll()
    fun restoreBackup() = editor.restoreBackup()

    fun turnOffLock(auth: ProfileAuthenticator) {
        viewModelScope.launch { editor.turnOffLockAndOpen(auth) }
    }
    fun flush() = editor.flush()

    fun setLock(on: Boolean, auth: ProfileAuthenticator) {
        viewModelScope.launch { editor.setLock(on, auth) }
    }
}
