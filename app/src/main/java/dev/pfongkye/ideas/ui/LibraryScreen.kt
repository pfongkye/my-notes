package dev.pfongkye.ideas.ui

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.ai.pipeline.Progress
import dev.pfongkye.ideas.backup.RecoveryOutcome
import dev.pfongkye.ideas.backup.RecoveryStatus
import dev.pfongkye.ideas.data.CaptureStatus
import dev.pfongkye.ideas.data.CaptureType
import dev.pfongkye.ideas.data.CardKind
import dev.pfongkye.ideas.data.CardStatus

/** Home screen: the Record button, idea cards, and captures that are not cards yet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    recording: Boolean,
    elapsedMs: Long,
    recorderError: String?,
    cards: List<CardListItem>,
    pending: List<CaptureItem>,
    playingId: String?,
    queuedReason: (CaptureItem) -> QueuedReason,
    attach: AttachActions,
    onCompose: () -> Unit,
    onToggleRecord: () -> Unit,
    onOpenCard: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onPlay: (CaptureItem) -> Unit,
    onRetry: (CaptureItem) -> Unit,
    onDelete: (CaptureItem) -> Unit,
    progress: Map<String, Progress> = emptyMap(),
    onStop: (CaptureItem) -> Unit = {},
    recoveryNotice: RecoveryOutcome? = null,
    onDismissRecoveryNotice: () -> Unit = {},
    search: SearchUi? = null,
    /** Opens Ask my ideas. Null hides the entry. */
    onAsk: (() -> Unit)? = null,
    /** Cards with an open task due within 7 days or overdue, for the Due soon filter. */
    dueSoonIds: Set<String> = emptySet(),
) {
    // The search icon expands into a field in the top bar: the home screen keeps its title and layout until the user asks for search.
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    val searching = search != null && search.state.active
    val showSearch = search != null && (searchOpen || searching)
    // Kept across rotation and process death. Independent of the search filters.
    var kindName by rememberSaveable { mutableStateOf<String?>(null) }
    var dueSoon by rememberSaveable { mutableStateOf(false) }
    var showHidden by rememberSaveable { mutableStateOf(false) }
    val filter = LibraryFilter(kindName?.let { name -> CardKind.entries.firstOrNull { it.name == name } }, dueSoon, showHidden)
    val shownCards = remember(cards, filter, dueSoonIds) { filterCards(cards, filter, dueSoonIds) }
    val hidden = remember(cards, filter, dueSoonIds) { if (showHidden) 0 else hiddenCount(cards, filter, dueSoonIds) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (showSearch && search != null) SearchField(search.state.query, search.onQuery)
                    else Text(stringResource(R.string.app_name))
                },
                actions = {
                    if (search != null) {
                        if (showSearch) {
                            IconButton(onClick = { search.onClearAll(); searchOpen = false }) {
                                Icon(SearchIcons.Close, contentDescription = stringResource(R.string.search_close))
                            }
                        } else {
                            IconButton(onClick = { searchOpen = true }) {
                                Icon(SearchIcons.Search, contentDescription = stringResource(R.string.search_open))
                            }
                        }
                    }
                    TextButton(onClick = onOpenSettings) { Text(stringResource(R.string.action_settings)) }
                },
            )
        },
    ) { padding ->
        if (search != null && showSearch) {
            SearchContent(search, cards, pending.isNotEmpty(), onOpenCard, Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp))
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { Spacer(Modifier.height(4.dp)) }
            if (recoveryNotice != null) item { RecoveryNoticeCard(recoveryNotice, onDismissRecoveryNotice) }
            item { RecordCard(recording, elapsedMs, recorderError, onToggleRecord) }
            item { ImportCard(attach, onCompose) }
            if (onAsk != null && cards.isNotEmpty()) {
                item {
                    OutlinedButton(onClick = onAsk, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.ask_entry), textAlign = TextAlign.Center)
                    }
                }
            }
            if (cards.isEmpty() && pending.isEmpty()) {
                item {
                    Text(stringResource(R.string.captures_empty), style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (cards.isNotEmpty()) {
                item { Text(stringResource(R.string.library_ideas_title), style = MaterialTheme.typography.titleMedium) }
                item(key = "library-filters") {
                    LibraryFilterChips(filter, onKind = { kindName = it?.name }, onDueSoon = { dueSoon = it }, onShowHidden = { showHidden = it })
                }
                if (hidden > 0) {
                    item(key = "library-hidden-hint") {
                        Text(
                            pluralStringResource(R.plurals.library_hidden_hint, hidden, hidden),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (shownCards.isEmpty()) {
                    item(key = "library-filter-empty") {
                        Text(stringResource(libraryFilterEmptyText(filter, hidden)), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                items(shownCards, key = { "card-${it.id}" }) { card -> CardRow(card, onClick = { onOpenCard(card.id) }) }
            }
            if (pending.isNotEmpty()) {
                item { Text(stringResource(R.string.captures_title), style = MaterialTheme.typography.titleMedium) }
                items(pending, key = { "capture-${it.id}" }) { item ->
                    CaptureRow(
                        item = item,
                        queuedReason = queuedReason(item),
                        progress = progress[item.id],
                        playing = playingId == item.id,
                        onPlay = { onPlay(item) },
                        onRetry = { onRetry(item) },
                        onStop = { onStop(item) },
                        onDelete = { onDelete(item) },
                    )
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

/** Kind chips (single choice), the Due soon toggle and the chip that shows archived and completed cards. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LibraryFilterChips(filter: LibraryFilter, onKind: (CardKind?) -> Unit, onDueSoon: (Boolean) -> Unit, onShowHidden: (Boolean) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
        FilterChip(selected = filter.kind == null, onClick = { onKind(null) }, label = { Text(stringResource(R.string.library_filter_all)) })
        for (kind in CardKind.entries) {
            FilterChip(
                selected = filter.kind == kind,
                onClick = { onKind(kind) },
                label = { Text(stringResource(libraryKindFilterLabel(kind))) },
            )
        }
        FilterChip(
            selected = filter.dueSoon,
            onClick = { onDueSoon(!filter.dueSoon) },
            label = { Text(stringResource(R.string.library_filter_due_soon)) },
        )
        FilterChip(
            selected = filter.showHidden,
            onClick = { onShowHidden(!filter.showHidden) },
            label = { Text(stringResource(R.string.filter_archived_completed)) },
        )
    }
}

internal fun libraryKindFilterLabel(kind: CardKind): Int = when (kind) {
    CardKind.IDEA -> R.string.library_filter_ideas
    CardKind.TODO -> R.string.library_filter_todos
    CardKind.NOTE -> R.string.library_filter_notes
}

/**
 * The message under the chips when the active filters match no card. [hiddenCount] is the number of archived or
 * completed cards that the chips would show: when it is above zero, they are the reason the list is empty.
 */
internal fun libraryFilterEmptyText(filter: LibraryFilter, hiddenCount: Int = 0): Int = when {
    hiddenCount > 0 && !filter.showHidden -> R.string.library_empty_all_hidden
    filter.kind != null && filter.dueSoon -> R.string.library_empty_filters
    filter.dueSoon -> R.string.library_empty_due_soon
    else -> when (filter.kind) {
        CardKind.IDEA -> R.string.library_empty_ideas
        CardKind.TODO -> R.string.library_empty_todos
        CardKind.NOTE -> R.string.library_empty_notes
        null -> R.string.library_empty_filters
    }
}

/** One-time notice after startup recovery rolled a restore back or failed to. */
@Composable
private fun RecoveryNoticeCard(outcome: RecoveryOutcome, onDismiss: () -> Unit) {
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (outcome.status == RecoveryStatus.FAILED_KEPT_SAFETY_COPY) {
                    stringResource(
                        R.string.recovery_failed,
                        android.text.format.Formatter.formatShortFileSize(context, outcome.safetySizeBytes),
                    )
                } else {
                    stringResource(R.string.recovery_rolled_back)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.recovery_dismiss)) }
        }
    }
}

@Composable
private fun RecordCard(recording: Boolean, elapsedMs: Long, error: String?, onToggle: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onToggle, modifier = Modifier.fillMaxWidth()) {
                Text(
                    if (recording) {
                        stringResource(R.string.record_stop_with_time, formatDuration(elapsedMs))
                    } else {
                        stringResource(R.string.action_record)
                    },
                )
            }
            if (error != null) {
                Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Import entry points: camera, Photo Picker, document picker, drawing canvas, and the mixed capture composer. */
@Composable
private fun ImportCard(attach: AttachActions, onCompose: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.import_title), style = MaterialTheme.typography.titleSmall)
            AttachButtons(attach)
            FilledTonalButton(onClick = onCompose, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.action_compose), textAlign = TextAlign.Center)
            }
        }
    }
}

/**
 * Filters and results. They replace the whole home list (record, import, ideas, captures), because
 * results placed under those cards would sit below the first screen.
 */
@Composable
private fun SearchContent(search: SearchUi, cards: List<CardListItem>, hasPending: Boolean, onOpenCard: (String) -> Unit, modifier: Modifier) {
    val state = search.state
    val byId = remember(cards) { cards.associateBy { it.id } }
    val shown = remember(state.results, byId) { state.results.filter { it.hit.cardId in byId } }
    val list = rememberResultsScroll(search)
    LazyColumn(modifier = modifier, state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "filters") { FilterChips(search) }
        if (search.onAsk != null && looksLikeQuestion(state.query)) {
            item(key = "ask") {
                AssistChip(
                    onClick = { search.onAsk.invoke(state.query) },
                    label = { Text(stringResource(R.string.ask_chip), maxLines = 2) },
                )
            }
        }
        if (state.active && state.semantic != SemanticPhase.IDLE && state.semantic != SemanticPhase.DONE) {
            item(key = "semantic") { SemanticStatus(state.semantic) }
        }
        if (state.active) {
            item(key = "clear") {
                TextButton(onClick = search.onClearAll) { Text(stringResource(R.string.search_clear_all)) }
            }
        }
        if (state.active && state.loaded) {
            if (shown.isEmpty()) item(key = "none") { NoResults() }
            items(shown, key = { "result-${it.hit.cardId}" }) { result ->
                val card = byId.getValue(result.hit.cardId)
                CardRow(
                    card,
                    onClick = { onOpenCard(card.id) },
                    snippet = result.snippet?.let { highlighted(it) },
                    matchedIn = matchedInText(result),
                )
            }
            if (hasPending) {
                item(key = "pending") { Text(stringResource(R.string.search_pending_hint), style = MaterialTheme.typography.bodySmall) }
            }
        }
        item(key = "end") { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun CardRow(card: CardListItem, onClick: () -> Unit, snippet: AnnotatedString? = null, matchedIn: String? = null) {
    val context = LocalContext.current
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                card.title.ifBlank { stringResource(R.string.library_card_untitled) },
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (snippet != null) {
                Text(snippet, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
            } else if (card.summary.isNotBlank()) {
                Text(card.summary, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (matchedIn != null) {
                Text(matchedIn, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
            }
            if (card.tags.isNotEmpty()) {
                Text(
                    card.tags.joinToString("  ") { "#$it" },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                cardMetaLine(
                    formatDate(context, card.createdAt),
                    stringResource(cardStatusLabel(card.status)),
                    kind = card.kind.takeIf { it != CardKind.IDEA }?.let { stringResource(kindLabel(it)) },
                    progress = DueDates.progress(card.tasksDone, card.tasksTotal).takeIf { card.tasksTotal > 0 },
                ),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

/** Date, status, then the kind badge of a to-do or note and the "2/5" checklist progress. An idea shows neither. */
internal fun cardMetaLine(date: String, status: String, kind: String? = null, progress: String? = null): String =
    listOfNotNull(date, status, kind, progress).joinToString(" · ")

@Composable
private fun CaptureRow(
    item: CaptureItem,
    queuedReason: QueuedReason,
    progress: Progress?,
    playing: Boolean,
    onPlay: () -> Unit,
    onRetry: () -> Unit,
    onStop: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                item.thumbnail?.let { file ->
                    val bitmap = rememberBitmap(file.path, 160) { file.takeIf { it.exists() }?.inputStream() }
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(48.dp),
                        )
                    }
                }
                Column {
                    Text(formatDate(context, item.createdAt), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(captureTypeLabel(item.type)), style = MaterialTheme.typography.labelSmall)
                }
            }
            Text(captureStatusText(item, queuedReason, context), style = MaterialTheme.typography.bodySmall)
            if (item.status == CaptureStatus.PROCESSING && progress != null) {
                Text(progressText(context, progress), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            item.error?.let {
                Text(storedErrorText(context, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                storedErrorDetails(context, it)?.let { details -> TechnicalDetails(details) }
            }
            // Buttons wrap to a second line at large font sizes and on narrow screens.
            FlowRow(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (item.status == CaptureStatus.PROCESSING) {
                    OutlinedButton(onClick = onStop) { Text(stringResource(R.string.action_stop_processing)) }
                }
                if (item.status == CaptureStatus.FAILED) {
                    Button(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
                }
                if (item.audioFile != null && item.durationMs != null) {
                    OutlinedButton(onClick = onPlay) {
                        Text(stringResource(if (playing) R.string.action_stop else R.string.action_play))
                    }
                }
                TextButton(onClick = onDelete) { Text(stringResource(R.string.action_delete)) }
            }
        }
    }
}

internal fun captureTypeLabel(type: CaptureType): Int = when (type) {
    CaptureType.VOICE -> R.string.capture_type_voice
    CaptureType.IMAGE -> R.string.capture_type_image
    CaptureType.PDF -> R.string.capture_type_pdf
    CaptureType.TEXT -> R.string.capture_type_text
    CaptureType.MIXED -> R.string.capture_type_mixed
}

internal fun cardStatusLabel(status: CardStatus): Int = when (status) {
    CardStatus.INBOX -> R.string.card_status_inbox
    CardStatus.KEPT -> R.string.card_status_kept
    CardStatus.ARCHIVED -> R.string.card_status_archived
}

private fun captureStatusText(item: CaptureItem, reason: QueuedReason, context: Context): String {
    val duration = item.durationMs?.let { formatDuration(it) }
    val status = context.getString(
        when (item.status) {
            CaptureStatus.RECORDING -> R.string.status_recording
            CaptureStatus.QUEUED -> when (reason) {
                QueuedReason.ON_DEVICE_ONLY -> R.string.status_queued_on_device_only
                QueuedReason.ON_DEVICE_MODE -> R.string.status_queued_on_device_mode
                QueuedReason.MISSING_KEY -> R.string.status_queued_missing_key
                QueuedReason.WAITING -> R.string.status_queued_waiting
            }
            CaptureStatus.PROCESSING -> R.string.status_processing
            CaptureStatus.DONE -> R.string.status_done
            CaptureStatus.FAILED -> R.string.status_failed
        },
    )
    return if (duration != null) "$duration · $status" else status
}

internal fun formatDate(context: Context, millis: Long): String =
    DateUtils.formatDateTime(
        context,
        millis,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
    )

internal fun formatDuration(ms: Long): String = DateUtils.formatElapsedTime(ms.coerceAtLeast(0) / 1000)

/** A disclosure with the technical details of a failure and a button that copies them. */
@Composable
private fun TechnicalDetails(details: String) {
    var open by rememberSaveable { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    Column {
        TextButton(onClick = { open = !open }) { Text(stringResource(R.string.error_details_title)) }
        if (open) {
            Text(details, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 4.dp))
            OutlinedButton(onClick = { clipboard.setText(AnnotatedString(details)) }) { Text(stringResource(R.string.error_details_copy)) }
        }
    }
}
