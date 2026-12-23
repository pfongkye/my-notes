package dev.pfongkye.ideas.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.profile.FieldKind
import dev.pfongkye.ideas.profile.FieldSection
import dev.pfongkye.ideas.profile.Person
import dev.pfongkye.ideas.profile.PersonType
import dev.pfongkye.ideas.profile.ProfileEditor
import dev.pfongkye.ideas.profile.ProfileFormat
import dev.pfongkye.ideas.profile.ProfilePhase
import dev.pfongkye.ideas.profile.ProfileUi
import dev.pfongkye.ideas.profile.StandardField
import dev.pfongkye.ideas.profile.StandardFields

/** What the "Mes informations" screens can ask for. Every default does nothing, so a screenshot test passes none. */
class ProfileActions(
    val onBack: () -> Unit = {},
    val onUnlock: () -> Unit = {},
    val onAddPerson: (PersonType, String) -> Unit = { _, _ -> },
    val onOpenPerson: (String) -> Unit = {},
    val onClosePerson: () -> Unit = {},
    val onRename: (String, String) -> Unit = { _, _ -> },
    val onSetType: (String, PersonType) -> Unit = { _, _ -> },
    val onDeletePerson: (String) -> Unit = {},
    val onSetField: (id: String, key: String, text: String) -> Unit = { _, _, _ -> },
    val onRemoveField: (id: String, key: String) -> Unit = { _, _ -> },
    val onAddCustom: (id: String, label: String) -> Unit = { _, _ -> },
    val onSetCustom: (id: String, index: Int, label: String, value: String) -> Unit = { _, _, _, _ -> },
    val onRemoveCustom: (id: String, index: Int) -> Unit = { _, _ -> },
    val onCopyFrom: (to: String, from: String, keys: Set<String>) -> Unit = { _, _, _ -> },
    val onDeleteAll: () -> Unit = {},
    val onRestoreBackup: () -> Unit = {},
    val onTurnOffLock: () -> Unit = {},
    val onToggleLock: (Boolean) -> Unit = {},
)

private fun typeLabel(type: PersonType) = when (type) {
    PersonType.ME -> R.string.profile_type_me
    PersonType.PARTNER -> R.string.profile_type_partner
    PersonType.CHILD -> R.string.profile_type_child
    PersonType.OTHER -> R.string.profile_type_other
}

private fun sectionLabel(section: FieldSection) = when (section) {
    FieldSection.IDENTITY -> R.string.profile_section_identity
    FieldSection.CONTACT -> R.string.profile_section_contact
    FieldSection.SCHOOL -> R.string.profile_section_school
    FieldSection.HEALTH -> R.string.profile_section_health
    FieldSection.ADMIN -> R.string.profile_section_admin
}

/** Fields shown for a new person before anything is added. The user can remove them or add others. */
internal fun defaultKeys(type: PersonType): Set<String> = when (type) {
    PersonType.CHILD -> setOf("last_name", "first_name", "birth_date", "birth_place", "address", "postal_code", "city", "school", "class", "allergies")
    else -> setOf("last_name", "first_name", "birth_date", "address", "postal_code", "city", "phone", "email", "social_security")
}

@Composable
private fun english(): Boolean = LocalConfiguration.current.locales[0].language == "en"

/** The display name of a person: what the user typed, or the role when it is empty. */
@Composable
internal fun personName(person: Person): String = person.displayName.ifBlank { stringResource(typeLabel(person.type)) }

/**
 * The "Mes informations" screens: the list of people, and the editor of one person. Stateless: the state is [ui], so a
 * screenshot test can show it. The window is secure while this is in the composition.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(ui: ProfileUi, fields: StandardFields, actions: ProfileActions) {
    SecureWindow()
    val person = ui.openPerson
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (person != null && ui.phase == ProfilePhase.READY) personName(person) else stringResource(R.string.profile_title), maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = if (person != null) actions.onClosePerson else actions.onBack) {
                        Icon(PdfIcons.Back, stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            when (ui.phase) {
                ProfilePhase.LOADING -> Unit
                ProfilePhase.LOCKED -> Message(R.string.profile_locked_title, R.string.profile_locked_body, R.string.profile_unlock, actions.onUnlock)
                ProfilePhase.LOCK_UNAVAILABLE -> LockGone(actions)
                ProfilePhase.UNREADABLE -> Unreadable(ui, actions)
                ProfilePhase.READY -> if (person == null) PeopleList(ui, actions) else PersonEditor(person, ui, fields, actions)
            }
        }
    }
}

@Composable
private fun Message(title: Int, body: Int, button: Int?, onClick: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(body), style = MaterialTheme.typography.bodyLarge)
        if (button != null) Button(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(stringResource(button)) }
    }
}

@Composable
private fun LockGone(actions: ProfileActions) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.profile_locked_title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.profile_lock_gone_body), style = MaterialTheme.typography.bodyLarge)
        Button(onClick = actions.onTurnOffLock, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.profile_lock_turn_off)) }
        OutlinedButton(onClick = { confirm = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.profile_delete_all)) }
    }
    if (confirm) DeleteAllDialog(onConfirm = { confirm = false; actions.onDeleteAll() }, onDismiss = { confirm = false })
}

@Composable
private fun Unreadable(ui: ProfileUi, actions: ProfileActions) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.profile_unreadable), style = MaterialTheme.typography.bodyLarge)
        if (ui.backupAvailable) {
            Button(onClick = actions.onRestoreBackup, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.profile_restore_backup)) }
        }
        OutlinedButton(onClick = { confirm = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.profile_delete_all)) }
    }
    if (confirm) DeleteAllDialog(onConfirm = { confirm = false; actions.onDeleteAll() }, onDismiss = { confirm = false })
}

// ---- the list of people ----

@Composable
private fun PeopleList(ui: ProfileUi, actions: ProfileActions) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var deleteAll by rememberSaveable { mutableStateOf(false) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Text(stringResource(R.string.profile_note), style = MaterialTheme.typography.bodyMedium)
        }
        if (ui.profile.people.isEmpty()) {
            item { Text(stringResource(R.string.profile_empty), style = MaterialTheme.typography.bodyLarge) }
        }
        items(ui.profile.people, key = { it.id }) { person ->
            Card(onClick = { actions.onOpenPerson(person.id) }, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(personName(person), style = MaterialTheme.typography.titleMedium)
                    val count = person.fields.size + person.custom.size
                    Text(
                        stringResource(typeLabel(person.type)) + " · " + pluralStringResource(R.plurals.profile_person_count, count, count),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        item { Button(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.profile_add_person)) } }
        item { HorizontalDivider(Modifier.padding(vertical = 4.dp)) }
        item { LockRow(ui, actions) }
        item { HorizontalDivider(Modifier.padding(vertical = 4.dp)) }
        item {
            OutlinedButton(
                onClick = { deleteAll = true },
                enabled = ui.profile.people.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.profile_delete_all), color = MaterialTheme.colorScheme.error) }
        }
    }
    if (adding) AddPersonDialog(onAdd = { type, name -> adding = false; actions.onAddPerson(type, name) }, onDismiss = { adding = false })
    if (deleteAll) DeleteAllDialog(onConfirm = { deleteAll = false; actions.onDeleteAll() }, onDismiss = { deleteAll = false })
}

@Composable
private fun LockRow(ui: ProfileUi, actions: ProfileActions) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.profile_lock_toggle), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Switch(checked = ui.lockEnabled, onCheckedChange = actions.onToggleLock)
        }
        Text(stringResource(R.string.profile_lock_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (ui.lockUnavailable) {
            Text(stringResource(R.string.profile_lock_unavailable), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun DeleteAllDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.profile_delete_all_title)) },
        text = { Text(stringResource(R.string.profile_delete_all_body), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddPersonDialog(onAdd: (PersonType, String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf(PersonType.CHILD) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.profile_add_person_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.profile_name_label)) }, singleLine = true)
                TypeChips(type) { type = it }
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(type, name) }) { Text(stringResource(R.string.profile_add_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TypeChips(selected: PersonType, onSelect: (PersonType) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.profile_type_label), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PersonType.entries.forEach { t ->
                FilterChip(selected = selected == t, onClick = { onSelect(t) }, label = { Text(stringResource(typeLabel(t))) })
            }
        }
    }
}

// ---- the editor of one person ----

@Composable
private fun PersonEditor(person: Person, ui: ProfileUi, fields: StandardFields, actions: ProfileActions) {
    // Fields shown beyond the ones with a value: the defaults of the role, those added, minus those removed. Keys hold no comma.
    var added by rememberSaveable(person.id) { mutableStateOf("") }
    var removed by rememberSaveable(person.id) { mutableStateOf("") }
    var addIn by rememberSaveable(person.id) { mutableStateOf<String?>(null) }
    var copying by rememberSaveable(person.id) { mutableStateOf(false) }
    var deleting by rememberSaveable(person.id) { mutableStateOf(false) }
    val extra = added.split(',').filter { it.isNotEmpty() }.toSet()
    val gone = removed.split(',').filter { it.isNotEmpty() }.toSet()
    val shown = (defaultKeys(person.type) + extra + person.fields.keys) - gone
    val others = ui.profile.people.filter { it.id != person.id }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                var name by rememberSaveable(person.id) { mutableStateOf(person.displayName) }
                OutlinedTextField(
                    name, { name = it; actions.onRename(person.id, it) }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.profile_name_label)) }, singleLine = true,
                )
                TypeChips(person.type) { actions.onSetType(person.id, it) }
                if (others.isNotEmpty()) {
                    OutlinedButton(onClick = { copying = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.profile_copy)) }
                }
            }
        }
        FieldSection.entries.forEach { section ->
            val keys = fields.inSection(section).filter { it.key in shown }
            item(key = "h-${section.name}") {
                Text(stringResource(sectionLabel(section)), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
            }
            items(keys, key = { "${person.id}-${it.key}" }) { field ->
                FieldRow(person, field, actions, onRemove = { removed = (gone + field.key).joinToString(","); added = (extra - field.key).joinToString(",") })
            }
            item(key = "a-${section.name}") {
                TextButton(onClick = { addIn = section.name }) { Text(stringResource(R.string.profile_add_field)) }
            }
        }
        item(key = "h-custom") {
            Text(stringResource(R.string.profile_section_custom), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
        }
        items(person.custom.size, key = { "${person.id}-custom-$it" }) { index ->
            CustomRow(person, index, actions)
        }
        item(key = "a-custom") {
            TextButton(onClick = { addIn = CUSTOM }) { Text(stringResource(R.string.profile_add_field)) }
        }
        item(key = "delete") {
            OutlinedButton(onClick = { deleting = true }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text(stringResource(R.string.profile_delete_person), color = MaterialTheme.colorScheme.error)
            }
        }
    }

    addIn?.let { where ->
        val section = FieldSection.entries.firstOrNull { it.name == where }
        val choices = if (section == null) emptyList() else fields.inSection(section).filter { it.key !in shown }
        AddFieldDialog(
            section = section,
            choices = choices,
            onStandard = { key -> added = (extra + key).joinToString(","); removed = (gone - key).joinToString(","); addIn = null },
            onCustom = { label -> actions.onAddCustom(person.id, label); addIn = null },
            onDismiss = { addIn = null },
        )
    }
    if (copying) {
        CopyDialog(others, fields, onCopy = { from, keys -> copying = false; actions.onCopyFrom(person.id, from, keys) }, onDismiss = { copying = false })
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(stringResource(R.string.profile_delete_person_title, personName(person))) },
            text = { Text(stringResource(R.string.profile_delete_person_body)) },
            confirmButton = { TextButton(onClick = { deleting = false; actions.onDeletePerson(person.id) }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.action_cancel)) } },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        )
    }
}

private const val CUSTOM = "custom"

private fun keyboard(kind: FieldKind) = when (kind) {
    FieldKind.PHONE -> KeyboardOptions(keyboardType = KeyboardType.Phone)
    FieldKind.EMAIL -> KeyboardOptions(keyboardType = KeyboardType.Email)
    FieldKind.POSTAL_CODE -> KeyboardOptions(keyboardType = KeyboardType.Number)
    FieldKind.SOCIAL_SECURITY -> KeyboardOptions(keyboardType = KeyboardType.Number)
    else -> KeyboardOptions.Default
}

/** The warning under a typed value, or null when it is fine. Never blocks saving. */
@Composable
internal fun warningFor(kind: FieldKind, typed: String): String? {
    if (typed.isBlank()) return null
    val c = ProfileFormat.check(kind, typed)
    return when {
        kind == FieldKind.SOCIAL_SECURITY -> if (c.warning) stringResource(R.string.profile_warn_ssn) else null
        c.valid -> null
        else -> when (kind) {
            FieldKind.PHONE -> stringResource(R.string.profile_warn_phone)
            FieldKind.POSTAL_CODE -> stringResource(R.string.profile_warn_postal)
            FieldKind.EMAIL -> stringResource(R.string.profile_warn_email)
            FieldKind.DATE -> stringResource(R.string.profile_warn_date)
            FieldKind.NAME -> stringResource(R.string.profile_warn_name)
            else -> null
        }
    }
}

@Composable
private fun FieldRow(person: Person, field: StandardField, actions: ProfileActions, onRemove: () -> Unit) {
    val label = if (english()) field.labelEn else field.labelFr
    val stored = person.fields[field.key].orEmpty()
    var text by rememberSaveable(person.id, field.key) { mutableStateOf(ProfileEditor.display(field.kind, stored)) }
    val warning = warningFor(field.kind, text)
    val remove = stringResource(R.string.profile_remove_field, label)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it; actions.onSetField(person.id, field.key, it) },
            modifier = Modifier.weight(1f).onFocusChanged { focus ->
                // Leaving the field shows it the way it is stored: phone in groups of two, date as day/month/year.
                if (!focus.isFocused && text.isNotBlank()) text = ProfileEditor.display(field.kind, ProfileEditor.normalize(field.kind, text))
            },
            label = { Text(label) },
            isError = warning != null && field.kind != FieldKind.SOCIAL_SECURITY,
            supportingText = {
                val hint = if (field.kind == FieldKind.TEXT || field.kind == FieldKind.NAME) "" else field.formatHint
                when {
                    warning != null -> Text(warning)
                    text.isBlank() && hint.isNotEmpty() -> Text(hint)
                }
            },
            keyboardOptions = keyboard(field.kind),
            singleLine = field.key != "allergies" && field.key != "treatments",
        )
        IconButton(onClick = { actions.onRemoveField(person.id, field.key); onRemove() }) { Icon(PdfIcons.Delete, remove) }
    }
}

@Composable
private fun CustomRow(person: Person, index: Int, actions: ProfileActions) {
    val custom = person.custom[index]
    var label by rememberSaveable(person.id, index) { mutableStateOf(custom.label) }
    var value by rememberSaveable(person.id, index) { mutableStateOf(custom.value) }
    val remove = stringResource(R.string.profile_remove_field, custom.label)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(
                label, { label = it; actions.onSetCustom(person.id, index, it, value) }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.profile_custom_label)) }, singleLine = true,
            )
            OutlinedTextField(
                value, { value = it; actions.onSetCustom(person.id, index, label, it) }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.profile_custom_value)) }, singleLine = true,
            )
        }
        IconButton(onClick = { actions.onRemoveCustom(person.id, index) }) { Icon(PdfIcons.Delete, remove) }
    }
}

@Composable
private fun AddFieldDialog(
    section: FieldSection?,
    choices: List<StandardField>,
    onStandard: (String) -> Unit,
    onCustom: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var custom by rememberSaveable { mutableStateOf(section == null) }
    var label by rememberSaveable { mutableStateOf("") }
    val en = english()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.profile_add_field_title, stringResource(section?.let(::sectionLabel) ?: R.string.profile_section_custom))) },
        text = {
            Column {
                if (custom) {
                    OutlinedTextField(label, { label = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.profile_custom_label)) }, singleLine = true)
                } else {
                    choices.forEach { f ->
                        TextButton(onClick = { onStandard(f.key) }, Modifier.fillMaxWidth()) {
                            Text(if (en) f.labelEn else f.labelFr, Modifier.fillMaxWidth())
                        }
                    }
                    TextButton(onClick = { custom = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.profile_custom_field), Modifier.fillMaxWidth()) }
                }
            }
        },
        confirmButton = {
            if (custom) TextButton(onClick = { onCustom(label) }, enabled = label.isNotBlank()) { Text(stringResource(R.string.profile_add_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
    )
}

@Composable
private fun CopyDialog(others: List<Person>, fields: StandardFields, onCopy: (String, Set<String>) -> Unit, onDismiss: () -> Unit) {
    var from by rememberSaveable { mutableStateOf(others.first().id) }
    var address by rememberSaveable { mutableStateOf(true) }
    var health by rememberSaveable { mutableStateOf(false) }
    val keys = (if (address) ProfileEditor.ADDRESS_KEYS else emptySet()) +
        (if (health) fields.inSection(FieldSection.HEALTH).map { it.key }.toSet() + fields.inSection(FieldSection.ADMIN).map { it.key }.toSet() else emptySet())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.profile_copy_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                others.forEach { p ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = from == p.id, role = Role.RadioButton, onClick = { from = p.id }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = from == p.id, onClick = null)
                        Text(personName(p), Modifier.padding(start = 8.dp, top = 10.dp, bottom = 10.dp))
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                CheckLine(address, R.string.profile_copy_address) { address = it }
                CheckLine(health, R.string.profile_copy_health) { health = it }
                Text(stringResource(R.string.profile_copy_note), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = { TextButton(onClick = { onCopy(from, keys) }, enabled = keys.isNotEmpty()) { Text(stringResource(R.string.profile_copy_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
    )
}

@Composable
private fun CheckLine(checked: Boolean, label: Int, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = null)
        Text(stringResource(label), Modifier.padding(start = 8.dp, top = 8.dp, bottom = 8.dp))
    }
}
