package dev.pfongkye.ideas.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.profile.PersonLine
import dev.pfongkye.ideas.profile.PersonType
import dev.pfongkye.ideas.profile.ProfileChoice
import dev.pfongkye.ideas.profile.WhoSelection

private fun typeLabelOf(type: PersonType) = when (type) {
    PersonType.ME -> R.string.profile_type_me
    PersonType.PARTNER -> R.string.profile_type_partner
    PersonType.CHILD -> R.string.profile_type_child
    PersonType.OTHER -> R.string.profile_type_other
}

/**
 * "Pour qui ?": the people of the saved details. Tapping puts a person in the order of the choice (child first, then the
 * parents); the number shows the place. [initial] is the order proposed. Names and roles only: no value is read here.
 * The window is secure because names of children are shown.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileWhoDialog(
    people: List<PersonLine>,
    initial: List<String>,
    onConfirm: (ProfileChoice) -> Unit,
    onEdit: () -> Unit,
    onCancel: () -> Unit,
) {
    var order by rememberSaveable(saver = listSaver(save = { it.value }, restore = { mutableStateOf(it) })) { mutableStateOf(initial) }
    val selection = WhoSelection(people, order)
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(dismissOnClickOutside = false, securePolicy = SecureFlagPolicy.SecureOn)) {
        Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 6.dp) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.profile_who_title), style = MaterialTheme.typography.titleLarge)
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (people.isEmpty()) {
                        Text(stringResource(R.string.profile_who_none))
                    } else {
                        Text(stringResource(R.string.profile_who_hint), style = MaterialTheme.typography.bodyMedium)
                        people.forEach { line ->
                            val place = selection.place(line.id)
                            Card(
                                Modifier.fillMaxWidth().toggleable(value = place != null, role = Role.Checkbox, onValueChange = { order = selection.toggle(line.id).order }),
                                colors = CardDefaults.cardColors(containerColor = if (place != null) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant),
                            ) {
                                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    val badge = stringResource(R.string.profile_who_place, place ?: 0)
                                    Box(
                                        Modifier.size(32.dp).semantics { if (place != null) contentDescription = badge }.then(
                                            if (place != null) Modifier.background(MaterialTheme.colorScheme.primary, CircleShape)
                                            else Modifier.border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                                        ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (place != null) Text(place.toString(), color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelLarge)
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text(line.name, style = MaterialTheme.typography.titleSmall)
                                        Text(stringResource(typeLabelOf(line.type)), style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                }
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
                    OutlinedButton(onClick = onEdit) { Text(stringResource(R.string.profile_who_edit)) }
                    if (people.isNotEmpty()) {
                        Button(onClick = { onConfirm(selection.choice()) }, enabled = selection.canConfirm) { Text(stringResource(R.string.profile_who_fill)) }
                    }
                }
            }
        }
    }
}
