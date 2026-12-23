package dev.pfongkye.ideas.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.profile.AuthResult
import dev.pfongkye.ideas.profile.ProfileAuthenticator

/** Used when the context is not a [FragmentActivity] (a preview or a test): the lock cannot be asked for. */
private object NoAuthenticator : ProfileAuthenticator {
    override fun available() = false
    override suspend fun authenticate() = AuthResult.UNAVAILABLE
}

/** The system prompt for the code, fingerprint or face, with the texts of the app. */
@Composable
fun rememberProfileAuthenticator(): ProfileAuthenticator {
    val context = LocalContext.current
    val title = stringResource(R.string.profile_auth_title)
    val subtitle = stringResource(R.string.profile_auth_subtitle)
    return remember(context, title, subtitle) {
        (context.findActivity() as? FragmentActivity)?.let { BiometricProfileAuthenticator(it, title, subtitle) } ?: NoAuthenticator
    }
}

/**
 * "Mes informations" with its view model: opens when shown (asking for the lock when it is on), writes the edits when the
 * app goes to the background, and closes the lock gate when it is left.
 */
@Composable
fun ProfileHost(onClose: () -> Unit, vm: ProfileViewModel = viewModel()) {
    val ui by vm.state.collectAsStateWithLifecycle()
    val auth = rememberProfileAuthenticator()
    LifecycleEventEffect(Lifecycle.Event.ON_START) { vm.open(auth) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.onStop() }
    val leave = { vm.close(); onClose() }
    BackHandler(onBack = if (ui.openPersonId != null) vm::closePerson else leave)
    ProfileScreen(
        ui, vm.fields,
        ProfileActions(
            onBack = leave,
            onUnlock = { vm.open(auth) },
            onAddPerson = vm::addPerson,
            onOpenPerson = vm::openPerson,
            onClosePerson = vm::closePerson,
            onRename = vm::rename,
            onSetType = vm::setType,
            onDeletePerson = vm::deletePerson,
            onSetField = vm::setField,
            onRemoveField = vm::removeField,
            onAddCustom = vm::addCustom,
            onSetCustom = vm::setCustom,
            onRemoveCustom = vm::removeCustom,
            onCopyFrom = vm::copyFrom,
            onDeleteAll = vm::deleteAll,
            onRestoreBackup = vm::restoreBackup,
            onTurnOffLock = { vm.turnOffLock(auth) },
            onToggleLock = { vm.setLock(it, auth) },
        ),
    )
}
