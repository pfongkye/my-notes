package dev.pfongkye.ideas.ui

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.MatchField
import dev.pfongkye.ideas.data.SearchSnippet
import dev.pfongkye.ideas.data.SearchSource
import dev.pfongkye.ideas.data.TagCount
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.snapshotFlow

/** What the search needs from the screen: the state and the ways to change it. */
class SearchUi(
    val state: SearchUiState,
    val tagCounts: List<TagCount>,
    val onQuery: (String) -> Unit,
    val onFilters: ((FilterState) -> FilterState) -> Unit,
    val onClearAll: () -> Unit,
    /** Scroll position of the results, kept so Back from a card returns to the same place. */
    val scroll: Pair<Int, Int> = 0 to 0,
    val onScroll: (Int, Int) -> Unit = { _, _ -> },
    /** Opens Ask my ideas with the query as the question. Null hides the chip. */
    val onAsk: ((String) -> Unit)? = null,
)

/** The query field that replaces the title in the top bar. */
@Composable
internal fun SearchField(query: String, onQuery: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (query.isEmpty()) runCatching { focus.requestFocus() } }
    TextField(
        value = query,
        onValueChange = onQuery,
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
        singleLine = true,
        placeholder = { Text(stringResource(R.string.search_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQuery("") }) {
                    Icon(SearchIcons.Close, contentDescription = stringResource(R.string.search_clear))
                }
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}

/** Filter chips that wrap onto several lines, so they stay reachable at large font sizes and on narrow screens. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilterChips(search: SearchUi) {
    val filters = search.state.filters
    var tagsOpen by rememberSaveable { mutableStateOf(false) }
    var customDateOpen by rememberSaveable { mutableStateOf(false) }
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        MenuChip(
            label = countLabel(stringResource(R.string.search_filter_status), filters.statuses.size),
            selected = filters.statuses.isNotEmpty(),
        ) { close ->
            CardStatus.entries.forEach { status ->
                CheckItem(stringResource(cardStatusLabel(status)), status in filters.statuses) {
                    search.onFilters { it.copy(statuses = it.statuses.toggle(status)) }
                }
            }
            if (filters.statuses.isNotEmpty()) ClearItem { search.onFilters { it.copy(statuses = emptySet()) }; close() }
        }
        FilterChip(
            selected = filters.tagIds.isNotEmpty(),
            onClick = { tagsOpen = true },
            label = { ChipText(countLabel(stringResource(R.string.search_filter_tags), filters.tagIds.size)) },
        )
        MenuChip(
            label = countLabel(stringResource(R.string.search_filter_source), filters.sources.size),
            selected = filters.sources.isNotEmpty(),
        ) { close ->
            SearchSource.entries.forEach { source ->
                CheckItem(stringResource(sourceLabel(source)), source in filters.sources) {
                    search.onFilters { it.copy(sources = it.sources.toggle(source)) }
                }
            }
            if (filters.sources.isNotEmpty()) ClearItem { search.onFilters { it.copy(sources = emptySet()) }; close() }
        }
        val hiddenDescription = stringResource(R.string.filter_archived_completed_description)
        FilterChip(
            selected = filters.includeHidden,
            onClick = { search.onFilters { it.copy(includeHidden = !it.includeHidden) } },
            label = { ChipText(stringResource(R.string.filter_archived_completed)) },
            modifier = Modifier.semantics { contentDescription = hiddenDescription },
        )
        MenuChip(label = dateLabel(filters), selected = filters.date != DatePreset.ANY) { close ->
            DatePreset.entries.forEach { preset ->
                DropdownMenuItem(
                    text = { Text(stringResource(presetLabel(preset)), fontWeight = if (preset == filters.date) FontWeight.Bold else null) },
                    onClick = {
                        close()
                        if (preset == DatePreset.CUSTOM) customDateOpen = true else search.onFilters { it.copy(date = preset, customFrom = null, customTo = null) }
                    },
                )
            }
        }
    }
    if (tagsOpen) TagPicker(search, onDismiss = { tagsOpen = false })
    if (customDateOpen) {
        DateRangeDialog(
            from = filters.customFrom,
            to = filters.customTo,
            onDismiss = { customDateOpen = false },
            onApply = { from, to ->
                customDateOpen = false
                search.onFilters { it.copy(date = DatePreset.CUSTOM, customFrom = from, customTo = to) }
            },
        )
    }
}

@Composable
private fun ChipText(text: String) = Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
private fun countLabel(name: String, count: Int) = if (count > 0) "$name ($count)" else name

@Composable
private fun dateLabel(filters: FilterState): String {
    if (filters.date != DatePreset.CUSTOM) {
        return if (filters.date == DatePreset.ANY) stringResource(R.string.search_filter_date) else stringResource(presetLabel(filters.date))
    }
    val from = filters.customFrom ?: return stringResource(R.string.search_filter_date)
    val to = filters.customTo ?: from
    return DateUtils.formatDateRange(
        LocalContext.current, from, to,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_UTC or DateUtils.FORMAT_ABBREV_ALL or DateUtils.FORMAT_NO_YEAR,
    )
}

/** A chip that opens a menu. [content] gets a function that closes the menu. */
@Composable
private fun MenuChip(label: String, selected: Boolean, content: @Composable (close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        FilterChip(selected = selected, onClick = { open = true }, label = { ChipText(label) })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) { content { open = false } }
    }
}

@Composable
private fun CheckItem(label: String, checked: Boolean, onToggle: () -> Unit) {
    DropdownMenuItem(
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = checked, onCheckedChange = null)
                Text(label, modifier = Modifier.padding(start = 12.dp))
            }
        },
        onClick = onToggle,
    )
}

@Composable
private fun ClearItem(onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(stringResource(R.string.search_clear_all)) }, onClick = onClick)
}

private fun <T> Set<T>.toggle(item: T): Set<T> = if (item in this) this - item else this + item

internal fun sourceLabel(source: SearchSource): Int = when (source) {
    SearchSource.VOICE -> R.string.search_source_voice
    SearchSource.PHOTO -> R.string.search_source_photo
    SearchSource.PDF -> R.string.search_source_pdf
    SearchSource.DRAWING -> R.string.search_source_drawing
    SearchSource.TEXT -> R.string.search_source_text
    SearchSource.MIXED -> R.string.search_source_mixed
}

internal fun presetLabel(preset: DatePreset): Int = when (preset) {
    DatePreset.ANY -> R.string.search_date_any
    DatePreset.TODAY -> R.string.search_date_today
    DatePreset.DAYS_7 -> R.string.search_date_7
    DatePreset.DAYS_30 -> R.string.search_date_30
    DatePreset.THIS_YEAR -> R.string.search_date_year
    DatePreset.CUSTOM -> R.string.search_date_custom
}

internal fun matchLabel(field: MatchField): Int = when (field) {
    MatchField.TITLE -> R.string.search_match_title
    MatchField.TAG -> R.string.search_match_tag
    MatchField.NOTE -> R.string.search_match_note
    MatchField.TRANSCRIPT -> R.string.search_match_transcript
    MatchField.IMAGE_TEXT -> R.string.search_match_image_text
    MatchField.DIAGRAM -> R.string.search_match_diagram
}

/** Every tag in use with its number of cards. The chosen tags must all be on a card. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TagPicker(search: SearchUi, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // Done sits next to the title and the list is capped, so both stay on screen in landscape and at large font sizes.
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.search_tags_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Button(onClick = onDismiss) { Text(stringResource(R.string.search_tags_done)) }
            }
            if (search.tagCounts.isEmpty()) {
                Text(stringResource(R.string.search_tags_empty), style = MaterialTheme.typography.bodyMedium)
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.5f).dp)) {
                    items(search.tagCounts, key = { it.id }) { tag ->
                        val checked = tag.id in search.state.filters.tagIds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { search.onFilters { it.copy(tagIds = it.tagIds.toggle(tag.id)) } },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Checkbox(checked = checked, onCheckedChange = null)
                            Text("#${tag.name}", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            Text("${tag.cards}", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateRangeDialog(from: Long?, to: Long?, onDismiss: () -> Unit, onApply: (Long, Long) -> Unit) {
    // The input mode needs far less height than the calendar, so landscape and small screens start with it.
    val compact = LocalConfiguration.current.screenHeightDp < 480
    val state = rememberDateRangePickerState(
        initialSelectedStartDateMillis = from,
        initialSelectedEndDateMillis = to,
        initialDisplayMode = if (compact) DisplayMode.Input else DisplayMode.Picker,
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = state.selectedStartDateMillis != null,
                onClick = {
                    val start = state.selectedStartDateMillis ?: return@TextButton
                    onApply(start, state.selectedEndDateMillis ?: start)
                },
            ) { Text(stringResource(R.string.search_date_apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.search_date_cancel)) } },
    ) {
        DateRangePicker(
            state = state,
            title = { Text(stringResource(R.string.search_date_title), modifier = Modifier.padding(start = 24.dp, top = 16.dp)) },
            modifier = Modifier.heightIn(max = if (compact) 360.dp else 560.dp),
        )
    }
}

/** The text under a result title: the match with the words highlighted, and where it was found. */
@Composable
internal fun highlighted(snippet: SearchSnippet): AnnotatedString {
    val color = MaterialTheme.colorScheme.tertiaryContainer
    return buildAnnotatedString {
        append(snippet.text)
        snippet.highlights.forEach { range ->
            if (range.first >= 0 && range.last < snippet.text.length) {
                addStyle(SpanStyle(fontWeight = FontWeight.Bold, background = color), range.first, range.last + 1)
            }
        }
    }
}

@Composable
internal fun matchedInText(result: SearchResult): String? {
    if (result.hit.bySense) return stringResource(R.string.search_found_by_meaning)
    val fields = result.hit.matchedIn
    if (fields.isEmpty()) return null
    val names = fields.map { stringResource(matchLabel(it)) }
    return stringResource(R.string.search_matched_in, names.joinToString(", "))
}

/** The advice shown when nothing matches. */
@Composable
internal fun NoResults() {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.search_no_results), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.search_no_results_advice), style = MaterialTheme.typography.bodyMedium)
    }
}

/** Keeps the scroll position of the results in the saved state and returns to the top when the search changes. */
@Composable
internal fun rememberResultsScroll(search: SearchUi): androidx.compose.foundation.lazy.LazyListState {
    val list = rememberLazyListState(search.scroll.first, search.scroll.second)
    LaunchedEffect(list) {
        snapshotFlow { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }.collect { (i, o) -> search.onScroll(i, o) }
    }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(search.state.query, search.state.filters) {
        if (first) first = false else list.scrollToItem(0)
    }
    return list
}

/** One line under the filters: a small progress indicator while meaning is added, or where to turn it on. */
@Composable
internal fun SemanticStatus(phase: SemanticPhase) {
    when (phase) {
        SemanticPhase.WORKING -> Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.search_semantic_working), style = MaterialTheme.typography.bodySmall)
        }
        SemanticPhase.UNAVAILABLE -> Text(stringResource(R.string.search_semantic_hint), style = MaterialTheme.typography.bodySmall)
        else -> Unit
    }
}
