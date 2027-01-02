package dev.pfongkye.ideas.ui

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.LocaleManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.LocaleList
import android.os.SystemClock
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.backup.RestartApp
import dev.pfongkye.ideas.capture.RecorderState
import dev.pfongkye.ideas.capture.RecordingService
import dev.pfongkye.ideas.data.LanguageChoice
import dev.pfongkye.ideas.modules.AppModule
import dev.pfongkye.ideas.modules.ModuleTabs
import kotlinx.coroutines.delay

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Hosts the three screens and the recording and permission plumbing they share. */
@Composable
fun MainScreen(
    viewModel: MainViewModel = viewModel(),
    /** A pending receipt a notification asked to open: shows the Expenses module with it. */
    openReceiptId: String? = null,
    onReceiptRequested: () -> Unit = {},
    /** A card a reminder notification asked to open: shows it in the Notes module. */
    openCardId: String? = null,
    onCardRequested: () -> Unit = {},
) {
    val context = LocalContext.current
    // A restore closed the database: nothing else may run until the process restarts.
    val restoreFinished by (context.applicationContext as IdeasApp).container.restoreFinished.collectAsStateWithLifecycle()
    restoreFinished?.let { finished ->
        RestoreFinishedScreen(finished) { RestartApp.restart(context) }
        return
    }
    val recoveryNotice by (context.applicationContext as IdeasApp).container.recoveryNotice.collectAsStateWithLifecycle()
    val recorder by RecorderState.state.collectAsStateWithLifecycle()
    val cards by viewModel.cards.collectAsStateWithLifecycle()
    val pending by viewModel.pendingCaptures.collectAsStateWithLifecycle()
    val dueSoonIds by viewModel.dueSoonCardIds.collectAsStateWithLifecycle()
    val searchViewModel: SearchViewModel = viewModel()
    val searchState by searchViewModel.state.collectAsStateWithLifecycle()
    val tagCounts by searchViewModel.tagCounts.collectAsStateWithLifecycle()
    val playingId by viewModel.playingId.collectAsStateWithLifecycle()
    val progress by viewModel.progress.collectAsStateWithLifecycle()

    var route by rememberSaveable(stateSaver = RouteSaver) { mutableStateOf<Route>(Route.Library) }
    BackHandler(enabled = route != Route.Library) {
        val current = route
        route = when (current) {
            Route.Providers -> Route.Settings
            Route.Models -> Route.Settings
            Route.Modules -> Route.Settings
            Route.LearnSettings -> Route.Modules
            Route.Backup -> Route.Settings
            Route.BankSync -> Route.Settings
            Route.Household -> Route.Settings
            Route.HouseholdDuplicates -> Route.Household
            is Route.CardDetail -> if (current.fromAsk) Route.Ask else Route.Library
            else -> Route.Library
        }
    }

    // The query of the search field, handed to Ask my ideas once.
    var askSeed by rememberSaveable { mutableStateOf<String?>(null) }
    var enabledModules by remember { mutableStateOf(viewModel.settings.enabledModuleIds) }
    var selectedModuleId by rememberSaveable { mutableStateOf(AppModule.default.id) }
    var openPdfId by rememberSaveable { mutableStateOf<String?>(null) }
    val pdfHome: PdfHomeViewModel = viewModel()
    val expensesViewModel: ExpensesViewModel = viewModel()
    // The Learn view model opens learn.db, so it exists only while the module is on or its settings are shown.
    val learnViewModel: dev.pfongkye.ideas.learn.ui.LearnViewModel? =
        if (AppModule.LEARN.id in enabledModules || route == Route.LearnSettings) viewModel() else null
    val learnState = learnViewModel?.state?.collectAsStateWithLifecycle()?.value
    // Cards and review sessions of the open profile (Learn step 2). The bar hides while a study screen is open.
    val studyViewModel: dev.pfongkye.ideas.learn.study.StudyViewModel? = if (learnViewModel != null) viewModel() else null
    val studyState = studyViewModel?.state?.collectAsStateWithLifecycle()?.value
    LaunchedEffect(learnState?.activeId, studyViewModel) { studyViewModel?.setProfile(learnState?.activeId) }
    // The "Add a source" screens of Learn replace its home. A share to Learn opens them (R21.4).
    var learnIngestOpen by rememberSaveable { mutableStateOf(false) }
    val learnShare by (context.applicationContext as IdeasApp).container.learnShare.collectAsStateWithLifecycle()
    LaunchedEffect(learnShare) {
        if (learnShare == null) return@LaunchedEffect
        learnIngestOpen = true
        selectedModuleId = AppModule.LEARN.id
    }
    val resources = LocalResources.current
    val pdfHomeState by pdfHome.state.collectAsStateWithLifecycle()
    // A PDF stored by the share receiver (answer "Forms") opens here, once.
    val pdfToOpen by (context.applicationContext as IdeasApp).container.pdfToOpen.collectAsStateWithLifecycle()
    LaunchedEffect(pdfToOpen) {
        val id = pdfToOpen ?: return@LaunchedEffect
        pdfHome.refresh()
        openPdfId = id
        selectedModuleId = AppModule.PDF_FORMS.id
        (context.applicationContext as IdeasApp).container.pdfToOpen.value = null
    }
    LaunchedEffect(openReceiptId) {
        val id = openReceiptId ?: return@LaunchedEffect
        expensesViewModel.requestOpenPending(id)
        selectedModuleId = AppModule.EXPENSES.id
        onReceiptRequested()
    }
    LaunchedEffect(openCardId) {
        val id = openCardId ?: return@LaunchedEffect
        selectedModuleId = AppModule.default.id
        route = Route.CardDetail(id)
        onCardRequested()
    }
    val tabs = ModuleTabs.visible(enabledModules)
    val selectedModule = ModuleTabs.resolveSelected(selectedModuleId, tabs)
    // From another module, back returns to Notes before the app closes.
    BackHandler(enabled = ModuleTabs.backTarget(selectedModule) != null) {
        ModuleTabs.backTarget(selectedModule)?.let { selectedModuleId = it.id }
    }

    var appLanguage by remember {
        mutableStateOf(
            LanguageChoice.fromTag(
                context.getSystemService(LocaleManager::class.java).applicationLocales.takeIf { !it.isEmpty }?.get(0)?.language,
            ),
        )
    }
    var speechLanguage by remember { mutableStateOf(viewModel.settings.speechLanguage) }
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var captureToDelete by remember { mutableStateOf<CaptureItem?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        if (result[Manifest.permission.RECORD_AUDIO] == true) pendingAction?.invoke()
        pendingAction = null
    }

    fun withMicPermission(action: () -> Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            action()
        } else {
            pendingAction = action
            permissionLauncher.launch(
                arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS),
            )
        }
    }

    val attach = rememberAttachActions(onDraw = { route = Route.Draw(DrawTarget.NewCapture) }) { uris ->
        viewModel.importUris(uris) { outcome ->
            Toast.makeText(context, importOutcomeText(outcome), Toast.LENGTH_LONG).show()
        }
    }

    // The service can only be re-armed while the app is visible (see RecordingService).
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (viewModel.settings.headsetTriggerEnabled && granted && !RecorderState.state.value.armed) {
            RecordingService.send(context, RecordingService.ACTION_ARM)
        }
    }

    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(recorder.recording) {
        while (recorder.recording) {
            now = SystemClock.elapsedRealtime()
            delay(500)
        }
    }

    ModuleHost(
        tabs = tabs,
        selected = selectedModule,
        showBar = ModuleTabs.showBar(tabs, selectedModule, notesAtTopLevel = route == Route.Library, pdfAtHome = openPdfId == null, learnAtTopLevel = (learnState?.atTopLevel ?: true) && studyState?.screen == null && !learnIngestOpen),
        onSelect = { selectedModuleId = it.id },
        expenses = { ExpensesModule(expensesViewModel) },
        learn = {
            if (learnViewModel != null && learnState != null) {
                val activeProfile = learnState.active
                if (learnIngestOpen && activeProfile != null) {
                    dev.pfongkye.ideas.learn.ingest.LearnIngestHost(activeProfile, onClose = { learnIngestOpen = false })
                } else {
                    dev.pfongkye.ideas.learn.ui.LearnModule(
                        learnState,
                        learnViewModel.actions(
                            onOpenSettings = { route = Route.LearnSettings; selectedModuleId = AppModule.default.id },
                            onAddSource = { learnIngestOpen = true },
                        ),
                        studyState ?: dev.pfongkye.ideas.learn.study.StudyState(),
                        studyViewModel?.actions() ?: dev.pfongkye.ideas.learn.study.StudyActions(),
                    )
                }
            }
        },
        pdf = {
            PdfModule(
                pdfHome, openPdfId,
                onOpenChange = { openPdfId = it },
                onOpenModels = { route = Route.Models; selectedModuleId = AppModule.default.id },
                onOpenProviders = { route = Route.Providers; selectedModuleId = AppModule.default.id },
            )
        },
        notes = {
    when (val current = route) {
        Route.Library -> LibraryScreen(
            recording = recorder.recording,
            elapsedMs = now - recorder.startedAtElapsedMs,
            recorderError = recorder.error,
            cards = cards,
            dueSoonIds = dueSoonIds,
            pending = pending,
            playingId = playingId,
            progress = progress,
            queuedReason = viewModel::queuedReason,
            attach = attach,
            onCompose = { route = Route.Composer },
            onToggleRecord = {
                withMicPermission { RecordingService.send(context, RecordingService.ACTION_TOGGLE) }
            },
            onOpenCard = { route = Route.CardDetail(it) },
            onAsk = { askSeed = null; route = Route.Ask },
            onOpenSettings = { route = Route.Settings },
            onPlay = viewModel::togglePlayback,
            onRetry = viewModel::retry,
            onStop = viewModel::stop,
            onDelete = { captureToDelete = it },
            search = SearchUi(
                state = searchState,
                tagCounts = tagCounts,
                onQuery = searchViewModel.controller::setQuery,
                onFilters = searchViewModel.controller::update,
                onClearAll = searchViewModel.controller::clearAll,
                scroll = searchViewModel.controller.scroll,
                onScroll = searchViewModel.controller::setScroll,
                onAsk = { question -> askSeed = question; route = Route.Ask },
            ),
            recoveryNotice = recoveryNotice,
            onDismissRecoveryNotice = { (context.applicationContext as IdeasApp).container.recoveryNotice.value = null },
        )

        Route.Settings -> {
            val settingsViewModel: SettingsViewModel = viewModel()
            val state by settingsViewModel.state.collectAsStateWithLifecycle()
            LaunchedEffect(Unit) { settingsViewModel.refresh() }
            SettingsScreen(
                state = state,
                headsetEnabled = recorder.armed,
                headsetLastKey = recorder.lastMediaKey,
                appLanguage = appLanguage,
                speechLanguage = speechLanguage,
                actions = SettingsActions(
                    onBack = { route = Route.Library },
                    onOpenModels = { route = Route.Models },
                    onOpenProviders = { route = Route.Providers },
                    onOpenModules = { route = Route.Modules },
                    onOpenBackup = { route = Route.Backup },
                    onOpenBank = { route = Route.BankSync },
                    onOpenHousehold = { route = Route.Household },
                    onOnDeviceOnly = settingsViewModel::setOnDeviceOnly,
                    onMode = settingsViewModel::setMode,
                    onImageModel = settingsViewModel::setImageModel,
                    onPdfPages = settingsViewModel::setPdfPages,
                    onHeadsetChange = { enable ->
                        if (enable) {
                            withMicPermission { RecordingService.send(context, RecordingService.ACTION_ARM) }
                        } else {
                            RecordingService.send(context, RecordingService.ACTION_DISARM)
                        }
                    },
                    onAppLanguage = { choice ->
                        appLanguage = choice
                        val locales = choice.tag?.let { LocaleList.forLanguageTags(it) } ?: LocaleList.getEmptyLocaleList()
                        context.getSystemService(LocaleManager::class.java).applicationLocales = locales
                    },
                    onSpeechLanguage = { choice ->
                        speechLanguage = choice
                        viewModel.settings.speechLanguage = choice
                    },
                ),
            )
        }

        Route.Providers -> {
            val providersViewModel: ProvidersViewModel = viewModel()
            val state by providersViewModel.state.collectAsStateWithLifecycle()
            ProvidersScreen(state, providersViewModel.actions { route = Route.Settings })
        }

        Route.Modules -> {
        LaunchedEffect(Unit) { pdfHome.refresh() }
        ModulesScreen(
            pdfBytes = pdfHomeState.totalBytes,
            onDeleteAllExpenses = {
                expensesViewModel.deleteAll {
                    Toast.makeText(context, R.string.expense_delete_all_done, Toast.LENGTH_LONG).show()
                }
            },
            onDeleteAllPdf = {
                pdfHome.deleteAll { freed ->
                    openPdfId = null
                    Toast.makeText(context, resources.getString(R.string.pdf_delete_all_done, Formatter.formatShortFileSize(context, freed)), Toast.LENGTH_LONG).show()
                }
            },
            onOpenLearnSettings = { route = Route.LearnSettings },
            enabledIds = enabledModules,
            onToggle = { module, enabled ->
                viewModel.settings.setModuleEnabled(module.id, enabled)
                enabledModules = viewModel.settings.enabledModuleIds
            },
            onBack = { route = Route.Settings },
        )
        }

        Route.LearnSettings -> {
            val vm = learnViewModel
            val learnSettingsState = learnState
            if (vm != null && learnSettingsState != null) {
                LaunchedEffect(Unit) { vm.refresh() }
                dev.pfongkye.ideas.learn.ui.LearnSettingsScreen(learnSettingsState, vm.settingsActions { route = Route.Modules })
            }
        }

        Route.Backup -> BackupRoute(onBack = { route = Route.Settings })

        Route.BankSync -> BankSyncRoute(onBack = { route = Route.Settings })

        Route.Household -> HouseholdRoute(
            onBack = { route = Route.Settings },
            onOpenDuplicates = { route = Route.HouseholdDuplicates },
        )

        Route.HouseholdDuplicates -> DuplicatesRoute(onBack = { route = Route.Household })

        Route.Models -> {
            val modelsViewModel: ModelsViewModel = viewModel()
            val modelsState by modelsViewModel.state.collectAsStateWithLifecycle()
            ModelsScreen(
                state = modelsState,
                actions = ModelsActions(
                    onBack = { route = Route.Settings },
                    onDownload = modelsViewModel::download,
                    onCancelDownload = modelsViewModel::cancelDownload,
                    onDelete = modelsViewModel::delete,
                    onDeleteAll = modelsViewModel::deleteAll,
                    onLicenseAccepted = modelsViewModel::setLicenseAccepted,
                    onSaveToken = modelsViewModel::saveToken,
                    onRemoveToken = modelsViewModel::removeToken,
                    onAllowMobileData = modelsViewModel::setAllowMobileData,
                    onBenchmark = modelsViewModel::benchmark,
                    onCancelBenchmark = modelsViewModel::cancelBenchmark,
                    onTestTranscribe = modelsViewModel::testTranscribe,
                    onCancelTest = modelsViewModel::cancelTestTranscription,
                    onCloseTest = modelsViewModel::clearTestTranscription,
                ),
            )
        }

        Route.Ask -> {
            val askViewModel: AskViewModel = viewModel()
            val askState by askViewModel.state.collectAsStateWithLifecycle()
            val seed = askSeed
            LaunchedEffect(seed) {
                if (seed != null) {
                    askViewModel.controller.begin(seed)
                    askSeed = null
                }
            }
            AskScreen(
                state = askState,
                dictation = askViewModel.dictation,
                dictationOpen = askViewModel.dictationOpen,
                actions = AskActions(
                    onBack = { route = Route.Library },
                    onQuestion = askViewModel.controller::setQuestion,
                    onAsk = askViewModel.controller::ask,
                    onStop = askViewModel.controller::stop,
                    onConfirm = askViewModel.controller::confirm,
                    onCancelConfirm = askViewModel.controller::cancelConfirm,
                    onOpenCard = { route = Route.CardDetail(it, fromAsk = true) },
                    onOpenSettings = { route = Route.Providers },
                    onOpenModels = { route = Route.Models },
                    onDictate = { withMicPermission { askViewModel.openDictation() } },
                    onDictationStart = askViewModel::dictationStart,
                    onDictationStop = askViewModel::dictationStop,
                    onDictationCancel = askViewModel::dictationCancel,
                ),
            )
        }

        Route.Composer -> {
            val composer: ComposerViewModel = viewModel()
            val composerState by composer.state.collectAsStateWithLifecycle()
            val composerAttach = rememberAttachActions(onDraw = { route = Route.Draw(DrawTarget.Composer()) }, onPicked = composer::add)
            BackHandler {
                composer.discardAll()
                route = Route.Library
            }
            ComposerScreen(
                state = composerState,
                attach = composerAttach,
                onToggleVoice = {
                    if (composerState.recording) {
                        composer.stopVoice()
                    } else {
                        withMicPermission { composer.startVoice() }
                    }
                },
                onDiscardVoice = composer::discardVoice,
                onRemove = composer::remove,
                onSave = { composer.save { route = Route.Library } },
                onStop = { composer.stopVoiceForBackground(context.findActivity()?.isChangingConfigurations == true) },
                onEditDrawing = { id -> route = Route.Draw(DrawTarget.Composer(id)) },
                onKindChange = composer::setKind,
                onBack = {
                    composer.discardAll()
                    route = Route.Library
                },
            )
        }

        is Route.CardDetail -> {
            val detailViewModel: CardDetailViewModel = viewModel(
                key = "card-${current.cardId}",
                factory = viewModelFactory {
                    initializer {
                        CardDetailViewModel(this[APPLICATION_KEY] as Application, current.cardId)
                    }
                },
            )
            val card by detailViewModel.card.collectAsStateWithLifecycle()
            val transcript by detailViewModel.transcript.collectAsStateWithLifecycle()
            val source by detailViewModel.source.collectAsStateWithLifecycle()
            val extras by detailViewModel.extras.collectAsStateWithLifecycle()
            val detailPlayingId by detailViewModel.playingId.collectAsStateWithLifecycle()
            val related by detailViewModel.related.collectAsStateWithLifecycle()
            val detailCaptures by detailViewModel.captures.collectAsStateWithLifecycle()
            val mergePreview by detailViewModel.mergePreview.collectAsStateWithLifecycle()
            val undoableMerge by detailViewModel.undoableMerge.collectAsStateWithLifecycle()
            val detailMessage by detailViewModel.message.collectAsStateWithLifecycle()
            CardDetailScreen(
                card = card,
                transcript = transcript,
                source = source,
                extras = extras,
                playingId = detailPlayingId,
                onBack = { route = if (current.fromAsk) Route.Ask else Route.Library },
                onSetStatus = detailViewModel::setStatus,
                onSave = { form, onDone -> detailViewModel.save(form, onDone) },
                onPlay = detailViewModel::togglePlayback,
                onDelete = { detailViewModel.delete { route = Route.Library } },
                onEditDrawing = { mediaId -> route = Route.Draw(DrawTarget.Card(current.cardId, mediaId)) },
                onReread = detailViewModel::reread,
                related = related,
                captures = detailCaptures,
                mergePreview = mergePreview,
                undoableMerge = undoableMerge,
                message = detailMessage,
                onOpenCard = { route = Route.CardDetail(it) },
                onLink = detailViewModel::setLink,
                onRequestMerge = detailViewModel::requestMerge,
                onConfirmMerge = detailViewModel::confirmMerge,
                onCancelMerge = detailViewModel::cancelMerge,
                onUndoMerge = detailViewModel::undoMerge,
                onMergeWindowEnded = detailViewModel::mergeWindowEnded,
                onSplit = detailViewModel::split,
                onMessageShown = detailViewModel::messageShown,
                onSetKind = detailViewModel::setKind,
                checklist = detailViewModel.checklist,
                onSetEvent = detailViewModel::setEvent,
            )
        }

        is Route.Draw -> {
            val target = current.target
            val draw: DrawViewModel = viewModel()
            // The composer's ViewModel is the same one the composer screen uses, so a voice note
            // that is recording there keeps recording while the canvas is open.
            val composer: ComposerViewModel? = if (target is DrawTarget.Composer) viewModel() else null
            val composerState = composer?.state?.collectAsStateWithLifecycle()?.value
            if (composer != null) {
                // The composer screen is not shown, so it cannot react to the app going to the background. Do it here.
                OnLifecycleStop { composer.stopVoiceForBackground(context.findActivity()?.isChangingConfigurations == true) }
            }
            val sessionKey = target.toString()
            val captures = remember { (context.applicationContext as IdeasApp).container.captures }
            LaunchedEffect(sessionKey) {
                draw.open(sessionKey) {
                    when (target) {
                        DrawTarget.NewCapture -> null
                        is DrawTarget.Composer ->
                            composerState?.attachments?.firstOrNull { it.id == target.attachmentId }?.drawing?.strokes
                        is DrawTarget.Card -> captures.drawingStrokes(target.mediaId)
                    }
                }
            }
            val returnTo: Route = when (target) {
                DrawTarget.NewCapture -> Route.Library
                is DrawTarget.Composer -> Route.Composer
                is DrawTarget.Card -> Route.CardDetail(target.cardId)
            }
            fun finish() {
                draw.close()
                route = returnTo
            }
            DrawScreen(
                state = draw.state,
                loading = draw.loading,
                saving = draw.saving,
                message = draw.message,
                editing = draw.editing,
                actions = DrawActions(
                    onTool = draw::setTool,
                    onColor = draw::setColor,
                    onThick = draw::setThick,
                    onUndo = draw::undo,
                    onRedo = draw::redo,
                    onClear = draw::clear,
                    onStrokesFinished = draw::onStrokesFinished,
                    onEraseStart = draw::beginErase,
                    onEraseAt = draw::eraseAt,
                    onSave = {
                        draw.save { pending ->
                            // The canvas closes only once the drawing is stored. On failure the strokes stay for another try.
                            fun stored(ok: Boolean, done: Int) {
                                if (ok) {
                                    Toast.makeText(context, done, Toast.LENGTH_LONG).show()
                                    finish()
                                } else {
                                    draw.saveFailed()
                                }
                            }
                            when (target) {
                                DrawTarget.NewCapture -> viewModel.importDrawing(pending) { outcome ->
                                    stored(outcome != ImportOutcome.FAILED, importOutcomeText(outcome))
                                }
                                is DrawTarget.Composer -> {
                                    composer?.addDrawing(pending, target.attachmentId)
                                    finish()
                                }
                                is DrawTarget.Card -> viewModel.replaceDrawing(target.mediaId, pending) { saved ->
                                    stored(saved, R.string.draw_saved_reprocessing)
                                }
                            }
                        }
                    },
                    onDiscard = ::finish,
                    onDismissMessage = draw::dismissMessage,
                    onTextTap = draw::tapText,
                    onTextEdit = draw::editText,
                    onTextCommit = draw::commitText,
                    onTextDelete = draw::deleteText,
                    onTextDragStart = draw::beginTextDrag,
                    onTextDrag = draw::dragText,
                    onTextDragEnd = draw::endTextDrag,
                ),
            )
        }
    }
        },
    )

    captureToDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { captureToDelete = null },
            title = { Text(stringResource(R.string.delete_title)) },
            text = { Text(stringResource(R.string.delete_message)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.delete(item)
                    captureToDelete = null
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { captureToDelete = null }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}
