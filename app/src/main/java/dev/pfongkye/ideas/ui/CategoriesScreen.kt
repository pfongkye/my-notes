package dev.pfongkye.ideas.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import dev.pfongkye.ideas.expenses.CategoryResult

/** What the name editor does: add a category, or rename the one with [id]. */
private sealed interface NameDialog {
    data object Add : NameDialog

    data class Rename(val id: Long) : NameDialog
}

@Composable
private fun errorText(result: CategoryResult?): String? = when (result) {
    CategoryResult.EMPTY -> stringResource(R.string.expense_category_error_empty)
    CategoryResult.DUPLICATE -> stringResource(R.string.expense_category_error_duplicate)
    CategoryResult.LAST_ACTIVE -> stringResource(R.string.expense_category_error_last)
    else -> null
}

/**
 * Add, rename and remove expense categories. Removing hides a category from the choices only: the expenses that use it
 * keep its name. Each action reports its [CategoryResult] so the editor can show the validation error.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoriesScreen(
    state: ExpensesState,
    onAdd: (String, (CategoryResult) -> Unit) -> Unit,
    onRename: (Long, String, (CategoryResult) -> Unit) -> Unit,
    onRemove: (Long, (CategoryResult) -> Unit) -> Unit,
    onBack: () -> Unit,
) {
    var dialog by remember { mutableStateOf<NameDialog?>(null) }
    var removing by remember { mutableStateOf<ExpenseCategoryEntity?>(null) }
    var removeError by remember { mutableStateOf<CategoryResult?>(null) }
    val active = state.activeCategories
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.expense_categories)) },
                navigationIcon = { TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.expense_categories_intro), style = MaterialTheme.typography.bodyMedium)
            dialog?.let { current ->
                val start = (current as? NameDialog.Rename)?.let { r -> active.firstOrNull { it.id == r.id } }
                NameEditor(
                    key = current,
                    title = stringResource(if (current is NameDialog.Add) R.string.expense_category_add else R.string.expense_category_rename_title),
                    initial = start?.let { categoryName(it) } ?: "",
                    onSave = { name, done ->
                        val close: (CategoryResult) -> Unit = { r -> if (r == CategoryResult.OK) dialog = null; done(r) }
                        when (current) {
                            NameDialog.Add -> onAdd(name, close)
                            is NameDialog.Rename -> onRename(current.id, name, close)
                        }
                    },
                    onCancel = { dialog = null },
                )
            }
            errorText(removeError)?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            active.forEach { category ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(16.dp).background(Color(category.color), CircleShape))
                        Text(categoryName(category), Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.titleSmall)
                        TextButton(onClick = { removeError = null; dialog = NameDialog.Rename(category.id) }) {
                            Text(stringResource(R.string.expense_category_rename))
                        }
                        TextButton(onClick = { removeError = null; removing = category }, enabled = active.size > 1) {
                            Text(stringResource(R.string.expense_category_remove))
                        }
                    }
                }
            }
            Button(onClick = { removeError = null; dialog = NameDialog.Add }, Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.expense_category_add))
            }
        }
    }

    removing?.let { category ->
        val label = categoryName(category)
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.expense_category_remove_title, label)) },
            text = { Text(stringResource(R.string.expense_category_remove_message, label)) },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    onRemove(category.id) { r -> removeError = r.takeIf { it != CategoryResult.OK } }
                }) { Text(stringResource(R.string.expense_category_remove)) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/**
 * The name of a category being added or renamed, shown in the screen above the list. A plain card rather than a dialog:
 * it keeps the list visible and is reachable by tests.
 */
@Composable
private fun NameEditor(key: Any, title: String, initial: String, onSave: (String, (CategoryResult) -> Unit) -> Unit, onCancel: () -> Unit) {
    var name by rememberSaveable(key) { mutableStateOf(initial) }
    var result by remember(key) { mutableStateOf<CategoryResult?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(MAX_NAME); result = null },
                label = { Text(stringResource(R.string.expense_category_name)) },
                isError = result != null,
                supportingText = errorText(result)?.let { message -> { Text(message) } },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
                TextButton(onClick = { onSave(name) { r -> result = r.takeIf { it != CategoryResult.OK } } }) { Text(stringResource(R.string.action_save)) }
            }
        }
    }
}

private const val MAX_NAME = 30
