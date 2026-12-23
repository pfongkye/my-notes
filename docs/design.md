# Design

## Stack
- Kotlin, Jetpack Compose, single-activity app, MVVM with unidirectional state.
- Room (SQLite) for data. WorkManager for the processing queue. Kotlin coroutines and Flow.
- Dependency injection: none. A hand-wired `AppContainer` in `IdeasApp` is enough at this size. Add Hilt only if the wiring becomes hard to follow.
- Networking: OkHttp plus kotlinx.serialization (from M2).
- Languages: the UI is translated through `values/` and `values-fr/` string resources. The app language uses `LocaleManager.setApplicationLocales` with `res/xml/locales_config.xml` (no AppCompat needed on minSdk 34). The speech language is a `LanguageChoice` (AUTO, EN, FR) in `Settings`; `tag` is the BCP-47 tag, null for AUTO. M2 reads it.
- Settings: SharedPreferences for flags. Secrets (API keys): Android Keystore.
- Build: AGP 9 with built-in Kotlin, Kotlin 2.5, KSP, Gradle 9, compileSdk 37.1, targetSdk 36, minSdk 34. Versions are pinned in `gradle/libs.versions.toml`.
- Modules: one Gradle module (`app`) with packages `data`, `capture`, `ui`, and later `ai`. Split into modules only when build time or boundaries justify it.

## Architecture

```
Triggers (widget, tile, headset button, share target)
        |
   Capture service (foreground, mic)  ->  files + Capture row (status=QUEUED)
        |
   WorkManager pipeline (per capture)
     1. Transcribe   (SpeechToText provider)
     2. Read images  (ImageReader provider)
     3. Structure    (Structurer provider) -> IdeaCard draft
     4. Embed        (Embedder provider)   -> vector
     5. Relate       (local similarity)    -> suggestions
        |
   Room DB  <->  UI (Library, Detail, Search, Prototype, Settings)
```

## AI package (M2)
Package `dev.pfongkye.ideas.ai`:
- `Types.kt`, `AiConfig.kt`: provider interfaces `SpeechToText` and `Structurer`, and a read-only view of the settings (implemented by `data/Settings`).
- `CloudGateway`: the only class that uses OkHttp. It refuses a request before any I/O when "on-device only" is on, when the capability is set to on-device, or when no key is stored.
- `SecretStore`: `KeystoreSecretStore` encrypts keys with an AES-256-GCM key held in the AndroidKeyStore. Ciphertext sits in a private preferences file excluded from backup. The UI only learns whether a key exists.
- `gemini/` and `openai/`: the four provider classes. Gemini uses `generateContent` with inline audio and a JSON response schema. OpenAI uses `/v1/audio/transcriptions` and chat completions with a strict JSON schema.
- `pipeline/`: `ProcessingPipeline` runs transcribe then structure, storing each result so a retry resumes at the failed step. `ProcessingScheduler` and the worker chain one unique WorkManager job per capture.
- Prompts are files `assets/prompts/*.txt`, and the prompt id is stored on the card (`promptVersion`).

Room schema v2 adds `card`, `card_capture`, `tag`, `card_tag`, `question` and `extraction` by auto-migration. Existing captures are kept.

Deviations from the model below: `capture.card_id` does not exist, the link is the `card_capture` table; `media.sha256` is not stored; `extraction` is keyed by capture and kind and holds the model name and language.

### Providers and models screen
`ui/ProvidersScreen.kt` (opened from Settings, `Route.Providers`), `ProvidersViewModel` and `ProvidersPresentation` (plain state classes, so the composable has no view model). Parts:
- **Keys.** One card per provider: save, remove and "Test key". `KeyTester` makes one request through `CloudGateway.sendKeyTest`: OpenRouter `GET /api/v1/key`, OpenAI `GET /v1/models`, Gemini `GET /v1beta/models?pageSize=1`. 401 and 403 (and 400 for Gemini) mean rejected. The result holds no key and no body.
- **Steps.** One card per cloud step with the provider choice, the current model, a picker and the disclosure of what leaves the phone. The picker lists the recommended models, the custom id field and Reset. A step set to on-device only shows a note.
- **Support matrix.** `ProviderSupport` maps each provider to the steps it can do. Today every provider does every step, because OpenRouter speech goes through `/api/v1/audio/transcriptions` (`OpenRouterSpeechToText`: `AudioDecoder`, `AudioChunker` clips of 120 s, `Wav.encode`, `TranscriptMerge`). A step with an unsupported provider would show "not available" in the UI.
- **Warnings.** `ModelKnowledge` checks the model against the step. For OpenRouter it uses the catalogue modalities, for Gemini and OpenAI it guesses from the id. A warning never blocks saving.
- **Recommended models.** `assets/models/cloud-recommended.json` (id, name, step, provider, reason, date checked), read by `CloudRecommended`. Unknown entries are dropped, so an older app reads a newer file. Ids are data, not constants.
- **Catalogue and cache.** `OpenRouterModelList` reads the public `GET /api/v1/models` (and `?output_modalities=transcription` for speech) through `CloudGateway.sendPublic`, and stores it in the app cache directory as `models-text.json` and `models-transcription.json` with the fetch time. It is served from the file when younger than 24 hours or when a refresh fails (the UI then says it may be out of date). While "Privacy: on-device only" is on, only the file is served.
- **Registry.** `SettingsProviderRegistry` picks Gemini, OpenAI or OpenRouter classes per step from `AiConfig.provider` and `AiConfig.model`. OpenRouter requests carry `provider.data_collection: deny` when the setting is on.

### UI (M2)
Single activity with a small sealed `Route` (Library, Settings, CardDetail) saved with `rememberSaveable`, no navigation library. The library shows cards newest first plus captures without a card (queued, processing, failed with Retry). Card detail has a Structured and Raw toggle and an edit mode. Saving writes only the changed fields and records their names in `userEditedFields`. The headset and language cards moved from the home screen into Settings. Deleting a card also deletes its source recording (R9.3).

## On-device models (M6 step 1)
Package `dev.pfongkye.ideas.ai.ondevice`:
- `ModelCatalogue` reads `assets/models/catalogue.json` (id, name, task, runtime, URL, file name, approximate size, licence, gating, minimum RAM hint, whether a benchmark is supported). A malformed catalogue fails loudly.
- `ModelStore` keeps files under `noBackupFilesDir/models`, so they are never copied to a cloud backup. It lists installed models and partial downloads, and deletes one model, one partial file, or all.
- `ModelDownloader` downloads with HTTP Range resume into a `.part` file. Size comes from `Content-Length` and the SHA-256 from the catalogue, or else from the Hugging Face `X-Linked-Etag` header; with neither, the file is refused (fail closed). After the download the file is hashed and a mismatch is refused and deleted. `ModelDownloadWorker` runs it in WorkManager, as a foreground job with a notification. The Hugging Face token is kept in `SecretStore` (named secret).
- `ModelBenchmarkRunner` and `ModelBenchmark`: load the model with LiteRT-LM (GPU or CPU backend), generate a fixed prompt, and compute load time, first token, tokens per second, peak memory and thermal level. The engine sits behind an interface so the maths is tested with a fake. It runs in `ModelBenchmarkService`, a foreground service of type `specialUse`.
- `DeviceInfo` reads total and available RAM, free storage and thermal status. `formatBytes` is locale aware (GB/MB/KB in English, Go/Mo/Ko in French).

### On-device speech-to-text (M6 step 2)
- `AudioDecoder` (`MediaCodecAudioDecoder`: MediaExtractor and MediaCodec) turns the M4A into mono 16 kHz samples. `AudioChunker` cuts them into clips of at most 28 s with 1 s overlap at the quietest point near the limit, skips silent clips, and `Wav.encode` writes each clip as WAV PCM16. `TranscriptMerge` joins clip texts and removes words repeated in the overlap.
- `OnDeviceSpeechRuntime` owns the single loaded engine and a mutex shared with the benchmark, so a benchmark and a transcription never hold the model together. Before loading it asks `OnDeviceMemoryPolicy` (see decisions.md, "On-device memory check") and sets a persisted `LoadMarker` (a Settings key) for the duration of the load. The engine is released when the queue is empty.
- `OnDeviceSpeechToText` implements `SpeechToText`. It throws `ModelNotInstalled` when no audio-capable Gemma is installed. Results are stored with provider `ON_DEVICE`. The pipeline keeps a capture QUEUED (outcome Waiting) while the speech model is missing, like a cloud-blocked step; the next app start or settings change queues it again. A settings change replaces waiting jobs so their constraints match the new mode.
- `TestTranscriptionRunner` and `TestTranscriptionService` serve the "Test transcription" section: same `specialUse` foreground service type and permission as the benchmark, cancel from the notification or the screen, state in memory only. `WordErrorRate` is a pure word-level edit distance (case and punctuation ignored). Only a transcript whose provider is not `ON_DEVICE` counts as the cloud reference. The capture and its stored transcript are only read.
- The section lists the 10 newest voice captures. The result puts the two transcripts in a `FlowRow`, so they stack when the font is large. UI holds at font scale 1.3 at 360 dp.

### Download flow
User taps Download, then: licence checkbox (if required), token (if gated), mobile data question (if not on Wi-Fi). WorkManager starts the worker. The worker sends a GET (a Range request when a `.part` file exists, started over if the server ignores Range), checks free space, streams to disk, hashes, compares, and renames atomically to the final file name. The token goes only to huggingface.co, never to the redirected CDN host. Cancel keeps the partial file so it can resume. Errors map to short messages on the card.

### Benchmark flow
Tap Benchmark on an installed model, the service starts in the foreground, loads the engine, runs the prompt, and stores the last report per model. `ModelsPresentation` turns the report into the lines shown on the card.

### ModelsScreen
`Route.Models`, reached from Settings ("AI models on this device"). Sections: device info (memory, storage, temperature, space used), Hugging Face token, one card per model (state, size, licence, download or progress, benchmark, Delete), and Delete all. Delete asks for confirmation and shows the freed size. UI holds at font scale 1.3 at 360 dp.

## Images and import (M3)
Everything below is built and unit tested where it is pure logic. Device test pending: camera, Photo Picker, document picker, share target, voice note in the composer, and real Gemini or OpenAI image calls (only MockWebServer replies so far).

### Data model v3
`CaptureType` gains IMAGE, PDF, TEXT and MIXED. `MediaKind` gains IMAGE, PDF and TEXT. `ExtractionKind` gains OCR and DIAGRAM. The unique index on `extraction` changed from `(captureId, kind)` to `(captureId, kind, mediaId)`, so each image keeps its own extraction. Room version 3 is an `AutoMigration(2, 3)`, with `app/schemas/.../3.json` committed. `MigrationTest` checks that v2 rows (capture, media, transcript extraction, card, tag, question) survive and that two images can then be attached. A capture with AUDIO plus IMAGE or PDF media is MIXED. The media MIME type comes from the stored file extension (`MediaFiles`), there is no column for it.

### Import
- `CaptureRepository.importCapture(uris, sharedText)` copies content URIs into `files/media/<captureId>/` on a background dispatcher and queues the capture. `attachMedia` adds media to an existing capture without queueing. Originals are never modified. Errors are `ImportException`.
- `planImport` (`data/ImportPlan.kt`) is a pure filter: supported MIME types only, at most 20 items, at most 14 MB each (`MediaFiles.MAX_IMPORT_BYTES`).
- Shared text is stored as a `MediaKind.TEXT` file (`<mediaId>.txt`). The pipeline puts it straight into the structuring input. It has no extraction row and no provider call. When a share carries both a stream and `EXTRA_TEXT`, the text is ignored.
- Entry points: `ShareReceiverActivity` (ACTION_SEND and ACTION_SEND_MULTIPLE for `image/*`, `application/pdf`, `text/plain`), and library buttons for Take photo (TakePicture), Pick images (PickMultipleVisualMedia) and Pick files (OpenMultipleDocuments). Picked items become one capture.
- Camera: `FileProvider` (`res/xml/file_paths.xml`) over `cache/camera`, cleared after import. `uses-feature camera` is `required=false`.
- Permissions: `CAMERA` is the only permission added in M3, requested at first use. There is no `READ_EXTERNAL_STORAGE` or `READ_MEDIA_*`, because the pickers hand over URIs.

### Composer (mixed capture)
`Route.Composer` with `ComposerViewModel`. The user attaches images and PDFs and may record one voice note. The composer records with `VoiceRecorder` directly, not through `RecordingService`, because the service is built for background, long, headset-triggered recording and its lifecycle is tied to the library. Nothing is written to the database until Save, which calls `registerVoiceCapture`, `attachMedia` and `finishVoiceCapture` (type MIXED) and queues the capture. Recording stops if the app leaves the foreground (the user sees a message), so the attach buttons are disabled while recording, and the record button is disabled while `RecordingService` is recording.

### Image reading
- `ImageReader.read(file, mimeType, lang): ImageContent(text, mermaid, provider, model)`, with the `IMAGE_READING` capability and `ProviderRegistry.imageReader()` under the same `requireCloud` rule as the other capabilities (N4). Default models are in `res/values/ai_defaults.xml`.
- `GeminiImageReader`: `generateContent` with inline base64 data and a JSON schema `{text, mermaid}`. Accepts JPEG, PNG, WebP, HEIC, HEIF and PDF. HEIC and HEIF work only on Gemini. `OpenAiImageReader` rejects them with `UnsupportedFile`.
- `OpenAiImageReader`: chat completions with an `image_url` data URI for images and a `file` content part (`file_data` data URI) for PDFs.
- Size guards: a file over 14 MB is refused locally with `FileTooLarge` (inline requests are capped at 20 MB after base64). Import uses the same 14 MB cap, so such a file is refused before it is stored.
- Prompt `read-image.v1.txt`: extract all text verbatim in its original language, put diagrams in `mermaid`, null otherwise.

### Pipeline changes
`ProcessingPipeline` transcribes the AUDIO media if any, reads each IMAGE and PDF media (one OCR extraction per media, and a separate DIAGRAM extraction when Mermaid is returned), then structures. Existing outputs are skipped on retry. The DIAGRAM row is written before the OCR row, so OCR marks the step as done. An empty OCR result is still saved. Silent audio next to images is tolerated. A voice-only capture with no speech fails with `EmptyTranscript`, and a capture where everything is empty fails with `EmptyContent`. `CaptureContent` gained `documents` and `diagrams`. `toPromptText()` sends the bare transcript for voice-only captures and labeled sections otherwise. The structuring prompt is now `structure.v2.txt`, which may put a fenced `mermaid` block in the body. `structure.v1.txt` stays for old cards, and `promptVersion` records which was used. `queuedReason` takes the capabilities a capture needs (`requiredCapabilities(kinds)`), so a keyless image-reading setting no longer blocks a voice capture.

### Card detail
Source images show as downsampled thumbnails (`ui/Thumbnails.kt`, no image library) and enlarge on tap. The Raw view lists OCR text beside the transcript. DIAGRAM extractions show as selectable Mermaid text with a Copy action. Each diagram is also drawn by a bundled mermaid.js (see "Mermaid viewer"). Deleting a card deletes its media files.

### On-device diagram reading (two passes)
- `OnDeviceImageReader` runs both passes inside one `OnDeviceRuntime.withEngine` block, so the model loads once. Pass A (`read-image-text-ondevice.v2`) returns plain text lines per page, parsed leniently by `ImageContentParser.parsePlainText` (never throws). Pass B (`read-diagram-ondevice.v1`, retry variant `read-diagram-retry-ondevice.v1`) returns Mermaid as plain text, on the first page only, given the labels of pass A and the typed text boxes of an in-app drawing (read from the `.ink` sidecar). When one page of a PDF fails with a non-retryable error, the other pages are kept and the page is named in the text; a retryable error (low memory, engine busy) fails the run so Retry reads the document again.
- `Prompt.render` fills placeholders in one pass, so text read from an image that contains `{{name}}` is not substituted. `MermaidValidator.check` takes a line as the header only when it is the type word alone (flowcharts: plus one direction word), and treats `end` as a directive only as a whole line. It strips fences and a leading `mermaid` word, requires a known header (flowchart, graph, sequenceDiagram, mindmap, classDiagram, stateDiagram-v2, erDiagram), at least one edge or relation for flowcharts and sequences, balanced brackets and quotes, a node and length cap, and quotes labels containing parentheses, brackets, colons or accents. It returns Valid(repaired source) or Invalid(reason).
- A failed attempt is stored as a blank DIAGRAM extraction, so the Raw view can show `card_raw_diagram_failed`. No schema change.
- Relire reuses the reconcile path: `CaptureDao.markVisualMediaForReread` renames the OCR and DIAGRAM extractions of image and PDF media to `OCR_PREVIOUS` and `DIAGRAM_PREVIOUS` and queues the capture. `RoomPipelineStore.saveImageContent` deletes the previous rows once the new reading is saved, and `extrasOf` shows them only for media without a new reading. `ProcessingPipeline.needsReading` then reads again and `refreshCard` (`CardReconcile`, `CardDao.refreshFromDraft`) keeps user edits.
- Image model choice: `Settings.onDeviceImageModelId` (null is automatic), `OnDeviceModelPolicy.pickImageModel` honours it when installed, else the automatic pick.

## Mermaid viewer (M3)
- **Offline.** `assets/mermaid/` holds mermaid 12.4.1 (`mermaid.min.js`), `viewer.html` and `viewer.js`. The page is served through `WebViewAssetLoader` (androidx.webkit 1.18.0). `shouldInterceptRequest` blocks anything not bundled, so there is no network use. The asset handler is scoped to `assets/mermaid/`. A render that does not report within 15 s, or a page load error, counts as a failure and shows the error line. Renders wait for the page to finish loading.
- **Untrusted code.** The Mermaid code comes from an LLM, so it is passed as data (JSON-escaped by a pure function, unit tested), never concatenated into HTML. Mermaid runs with `securityLevel: 'strict'` and `startOnLoad: false`. JS is enabled only in this WebView, with no JavaScript bridge. The page reports success or failure through `document.title`.
- **UI.** `DiagramSection` shows the drawing, the code and a Copy button. Tap opens a full-screen dialog using the WebView's own pinch-zoom and pan. On failure it shows an error and keeps the code.
- **Duplicate fence.** `MermaidFences.strip` removes a closed mermaid fence from the displayed body only when its code equals a shown DIAGRAM extraction (whitespace-trimmed). Fences nested in another fenced block are kept. Unterminated fences are kept. `body_md` in the database is untouched.
- **Testing.** WebView does not render under Robolectric, so JVM tests cover the escaping and fence functions only. Screenshots in `docs/pr-screenshots/mermaid-viewer` show the layout with a blank diagram area. Drawing and the error path need a device (device test pending).

## Drawing (M3)
Built and unit tested where the logic does not need Ink's native library. Device test pending: the canvas, finger and stylus input, eraser hit testing, PNG export, and recording while drawing. Ink's native library does not load on the host JVM (`UnsatisfiedLinkError: ink`), so none of that ran, including `InkDrawingTest` (stroke round trip), which is skipped under Robolectric.

### Library and canvas
Jetpack Ink 1.0.0 (stable): `InProgressStrokes` (Compose) handles pointer input and wet strokes, `CanvasStrokeRenderer` draws finished strokes and exports the PNG. World units are dp, so a drawing looks the same on every density. `DrawScreen` is a full-screen white canvas with a toolbar: pen, highlighter, eraser, 5 colors, thin and thick, undo, redo, clear. The eraser removes whole strokes (hit test with `PartitionedMesh.computeCoverageIsGreaterThan`). `DrawingState` and `DrawingHistory` (`draw/DrawingSession.kt`) are generic over the stroke type, so undo, redo and clear are tested on the JVM. `DrawViewModel` is activity scoped and keeps the strokes across rotation. The PNG is cropped to the drawing bounds on white, at most 2048 px on the long side.

### Storage
Saving writes `<mediaId>.png` and a sidecar `<mediaId>.ink` in `files/media/<captureId>/`. The PNG is a normal `MediaKind.IMAGE`, so it goes through the existing IMAGE pipeline (OCR, diagrams). `ink-storage` only serializes stroke input batches and brush families, not whole strokes, so the `.ink` file is our own container (`draw/StrokeRecords.kt`): magic, version, then per stroke the tool, color, width and a gzip-compressed input batch. The brush is rebuilt from the stock brushes. **No Room schema change**, so there is no v3 to v4 migration and `MigrationTest` is unchanged. Deleting a capture deletes its folder, so the sidecar goes with it. A drawing is editable only while its sidecar exists.
Text boxes (R2.5): Jetpack Ink has no text primitive, so text is Compose and `android.graphics`. `draw/TextBoxes.kt` holds the `TextBox` model (dp world units, like strokes) and the pure math: hit test, move, bounds estimate and merge into the export bounds used by `ExportLayout.of`. Texts live in the same `DrawingHistory` snapshots as strokes, so there is one undo stack. The `.ink` file gets an optional trailing `TXT1` v1 section; old files end after the strokes and load with no text, and a corrupt or truncated section fails the load like corrupt strokes (saving cannot overwrite). Caps: 200 boxes, 1000 characters, size 4 to 200 dp. `InkDrawing.drawTexts` uses the same canvas scale and translation as the strokes. Editing is a draft in `DrawViewModel` (`TextEdit`) shown in a `BasicTextField` overlay, committed as one undo step. The export bounds use the measured width (`InkDrawing.measuredWidth`); hit testing uses the estimate (0.6 em per character, 1 em for wide characters). Typing is committed when the field loses focus, and unfinished text counts as unsaved changes on Back. Device test pending: keyboard, drag, overlay vs drawn text alignment and PNG pixels; `drawTexts` and `exportPng` with text have no JVM test.

### Entry points and recording
- Library Import card: Draw saves a new IMAGE capture. Composer: Draw adds an attachment, with an Edit button on drawing attachments. Card detail: source images that have a sidecar show Edit drawing.
- Routes: `Route.Draw(DrawTarget.NewCapture | Composer(attachmentId?) | Card(cardId, mediaId))`, saved in `RouteSaver`.
- `ComposerViewModel` owns the `VoiceRecorder` and is activity scoped, so opening the canvas (a route change, no ON_STOP) and rotating keep recording. `ComposerScreen` leaves composition on the Draw route, so `MainScreen` registers `OnLifecycleStop` for the composer view model while on Draw(Composer). A real background still stops the note (`shouldStopVoiceOnStop` unchanged). `ComposerState.canDraw` is `!saving`, so drawing is allowed during recording, unlike attaching. The library `RecordingService` recording is independent.

### Editing a saved drawing: reprocessing rule
Saving an edited drawing replaces the PNG and sidecar, deletes that media's OCR and DIAGRAM extractions, sets the capture to QUEUED and calls `queue.retry`. The pipeline reprocesses a capture that already has a card when an IMAGE or PDF has no OCR extraction. It re-reads only that image, reuses the stored voice transcript and other readings, and re-structures with all content. `ProcessingPipeline` then calls `store.refreshCard` which calls `CardDao.refreshFromDraft` and `reconcileDraft` (`data/CardReconcile.kt`):
- Title, summary and body are regenerated unless their names are in `userEditedFields`.
- Tags and questions are replaced unless the user edited them.
- A question the user resolved stays resolved when the model asks it again.
- Card status and creation time are untouched.
- If reprocessing fails, the card stays as it was and the capture shows in the pending list as failed or queued with Retry, like any capture.

### Known limitations
- No pan or zoom. The page is one screen.
- Process death while on the canvas loses the unsaved strokes.
- WorkManager `REPLACE` can let an in-flight older read finish and write a stale OCR row. The next run is still correct, because extractions are keyed per media and are deleted on edit.
- The eraser and highlighter act per stroke.
- A drawing that fails to save (library or card detail) stays on the canvas and the screen shows an error. A drawing whose stored strokes failed to load cannot be saved, so it cannot overwrite the old one.
- A drawing edited while its capture is processing relies on the WorkManager `REPLACE` behaviour above: the older run can finish first, and the queued run then corrects the card.
- The highlighter is told from the pen by comparing the stored brush family. This is untested on a device. Check a save, reopen and compare.
- The composer drawing edit looks up its attachment in the shared composer state, so after process death a save adds an attachment instead of replacing one.
- Ink natives and the canvas are untested on a device and on the JVM.

### Known limitations (images)
- Card detail shows only the first capture of a card.
- The composer draft (attachments and recording) is lost if the process dies before Save.
- No device run yet for the items listed at the top of this section.

## Modules and bottom bar (M8)
- **Registry.** `modules/AppModules.kt`: enum `AppModule` (id, tab label, title, description, icon, `primary`, `comingSoon`). `NOTES` is primary and always on; `PDF_FORMS` is optional. Adding a module means one enum entry, strings, an icon and a branch in `ui/ModuleHost.kt`.
- **Persistence.** `Settings.enabledModuleIds` (string set in the `settings` SharedPreferences, empty by default) and `setModuleEnabled`.
- **Rules.** `ModuleTabs` holds the pure functions: `visible` (empty when no optional module is on, so no bar), `resolveSelected` (falls back to Notes when the saved tab is gone), `showBar` (tabs exist and the selected module is at its top level) and `backTarget`.
- **Navigation.** The `Route` stack stays Notes-only. The selected module id is a separate `rememberSaveable` in `MainScreen`. `ModuleHost` renders the selected module inside `SaveableStateProvider` keyed by module id, so each module keeps its scroll state while another is shown. A `BackHandler` returns to Notes from other modules. `Route.Modules` (Settings > Modules) returns to Settings.
- **Bar and insets.** Material 3 `NavigationBar` in a `Column` under the content. The bar pads for the system navigation bar itself, and the content box calls `consumeWindowInsets(NavigationBarDefaults.windowInsets)` while the bar is shown, so screens above do not pad twice. Icons are vector drawables (`ic_tab_notes`, `ic_tab_pdf`), no icon library.
- **Visibility.** Bar shown on Notes only when `route == Route.Library`; hidden on card detail, draw, composer, settings, models, modules. The Mermaid viewer is full screen inside card detail, so it is hidden too.
- **Share target.** Shared PDFs go to Notes import, except a single PDF with the PDF module on, which asks first (see PDF forms below).

## PDF forms module (M8 step 2)
- **Storage.** `pdf/PdfStore`: `noBackupFilesDir/pdf/<uuid>/` with `original.pdf`, `meta.json`, `overlay.json`, `filled.pdf`, `thumb.png`. No Room table: the module has no relations and deleting a folder removes a document, so there is no migration. `data_extraction_rules.xml` already excludes files from backup and the folder is in the no-backup directory anyway. Delete-all counts the bytes then removes every folder.
- **Engine.** `PdfEngine` interface (page count, form type, render, fields, apply, writeForm) with `PlatformPdfEngine` on `android.graphics.pdf.PdfRenderer`. One single-thread executor, a page is opened and closed inside each call. Tests use `FakePdfEngine`.
- **API gate.** `PdfApiGate(sdkInt, extension)`: form editing needs API 35 or SDK extension 13 of Android 14; page annotations need extension 18. The form calls sit in `PlatformPdfEngine` behind this gate. When the renderer cannot report the form type, `FormSniffer` looks for `/AcroForm` and `/XFA` in the file, which finds forms stored in plain objects only.
- **Coordinates.** Overlay items use page points with the origin at the top left of the displayed page (after /Rotate and crop box), the same space as `PdfRenderer.Page` sizes and widget rectangles. `PageGeometry` converts to and from PDF user space for every rotation and crop box, `ViewTransform` to pixels at any zoom.
- **Overlay.** `OverlayItem` (`TextItem`, `MarkItem`) in `Overlay.kt`, `OverlayEditor` (snapshot undo and redo, a drag is one step), `overlay.json` written 300 ms after the last change and on close, atomically. It also lists form edits, which are replayed on the engine when the document is opened again. Form edits are not part of undo.
- **Drawing.** `OverlayPainter` draws items with `android.graphics.Canvas` and is used by the Compose preview and by the saved PDF, so both look the same.
- **Save.** `SavePlan`: nothing changed copies the original; only form edits use `PdfRenderer.write`; flat items use `PdfFlattener` (each page rendered at 150 dpi into a new `PdfDocument` with the items on top); both write the form first and flatten that file. The result must pass `PdfStructureCheck` (header, `%%EOF`, `startxref`) before it replaces `filled.pdf`.
- **Share.** The copy is placed in `cache/pdf-share/` and sent with `ACTION_SEND` through the existing `FileProvider` (new `pdf_share` cache path), read permission only. Save as uses `CreateDocument`.
- **Screens.** `PdfHomeScreen`, `PdfModule` (home or editor, picker), `PdfEditorScreen` (`PdfEditorContent` is stateless for screenshots), `ShareTargetDialog`. `MainScreen` holds the open document id so `ModuleTabs.showBar(..., pdfAtHome)` hides the bar in the editor.
- **Share routing.** `capture/ShareRouting.decide` (pure). `ShareReceiverActivity` shows the dialog, imports with `PdfImporter`, sets `container.pdfToOpen` and starts `MainActivity`.

## Voice filling of forms (M8 step 3)
Built, device test pending. The accuracy of a 2B on-device model for mapping speech to fields is unproven, and the real `PdfRenderer` text layer was not run on a device.
- **Target extraction.** `pdf/voice/TargetExtractor.extract(engine)` returns `Found(targets, positioned)`, `NoTextLayer` or `NoTargets`. A `FillTarget` has an id (`p<page+1>t<n>`), a kind (`TEXT`, `CHECK_GROUP`, `CHOICE`), a label, options with their box, its rectangle and the rectangle of its label. AcroForm fields come from `PdfEngine.fields`. A flat form is read from `TextLayerSource` (`PdfEngine` extends it, `getTextContents` and `searchText`). Granularity and coordinate space of the text layer are unverified, so per-character, per-run and no bounds are all accepted (see `decisions.md`).
- **FORM_FILLING step.** `Capability.FORM_FILLING` with its own mode, provider and model, a card on the providers screen, `FormFiller` implementations on the device (`OnDeviceFormFiller`, `generateJson`, prompt `assets/prompts/fill-form-ondevice.v1.txt`, `fill-form.v1.txt` for the cloud) and in the cloud (through `CloudGateway`). It is outside `Capability.captureSteps`. `FormFillingPolicy.readiness` decides between ready, choose, model missing, blocked and missing key. One call covers at most 30 targets of one page, fitted to the 8192 token window, with one retry that splits the list.
- **Validation.** `FillValidator.validate(transcript, targets, raw, lang)` returns `Fill` items with status `OK` or `NEEDS_CHECK` and the option index of a choice, plus the rejected ones with a reason. Values must be in the transcript or a normalisation of it (dates `dd/MM/yyyy`, numbers, e-mail). Plausible but not said values are `NEEDS_CHECK`.
- **Flow.** `VoiceFillFlow` (no Android class, JVM tests with fakes): begin, readiness (choose prompt or cloud disclosure once), Preparing (reads the form), `DictationOnly(SCANNED or NO_FIELDS)` or Listening and Heard (several statements, its own `DictationRunner`), Filling(done, total) per chunk, Review, Applying, Done or Failed with retry that keeps the statements. Cancel is honoured at every step.
- **Review.** `ReviewState` is pure and reduced by `ReviewAction` (toggle, edit, accept all). Flagged items start skipped. An edit accepts the item and clears the flag. `VoiceFillHost(state, dictation, actions)` is stateless and renders every state, which is how the screenshots are made.
- **Apply.** `FillApplier` writes AcroForm values through the engine (text longer than `maxLength` is cut and counted as tight, ticks on approximate targets are skipped) and adds flat text items with `OverlayEditor.addAll`, one undo step. A flat text is placed behind its label, at 0.55 em per character and 1.2 em per line, shrunk to 6 pt before the next label. `ApplyReport` lists skipped ticks, values with no place, refused fields and tight values. AcroForm edits have no undo in the app, as before: `ApplyReport.fieldEdits` counts them and the result sheet says "Undo all" does not take them back.
- **Privacy.** Audio only in `cacheDir/dictation` (dictation into text items) and `cacheDir/dictation-voicefill` (voice filling), removed by the runner; separate folders because each runner sweeps its own at `start()`. Statements, targets and values only in the flow object. No `SavedStateHandle`, `rememberSaveable` or log. The one stored flag is the pref `voice_fill_cloud_notice_seen_<PROVIDER>` in `pdf_editor`, one per provider, outside the backup. A test asserts that the backup allow-lists carry nothing of it. The mode of the step (`ai_mode_form_filling`) is a setting and is restored with the others.

## Saved details for forms (R14)
Built, device test pending (Keystore, biometric prompt, FLAG_SECURE on a phone).
- **Storage.** `profile/ProfileStore` writes one file, `noBackupFilesDir/profile/profile.enc`, a sibling of `pdf/`, so the backup allow-list (only `noBackupFilesDir/pdf/`) never reaches it. The plain text is versioned JSON (`{"version":1,"profile":{"people":[...]}}`): a `Person` has an id, a type (`me`, `partner`, `child`, `other`), a display name, `fields` (standard key to value: ISO dates, phone digits, the rest as typed) and `custom` fields. It is sealed with AES-256-GCM by `KeystoreProfileCrypto` (key `dev.pfongkye.ideas.profile` in the AndroidKeyStore, 12 byte IV in front). Each write goes to a temporary file, the previous file is copied to `profile.enc.bak` only when it can be read (an unreadable file never replaces the good copy), then renamed. `restoreBackup()` puts a readable copy in place of an unreadable file. A file that cannot be decrypted, is malformed or comes from a newer version is reported (`ProfileLoad.Unreadable`) and never overwritten. `toString` of every type holds no value.
- **Editor.** `profile/ProfileEditor` is the state machine of the screens (no Android class, JVM tests): `open(auth)` (LOCKED, LOADING, READY, UNREADABLE, LOCK_UNAVAILABLE), people and fields edits held in memory and written by `flush()` (switching person, leaving, structural changes, the app going to the background), `copyFrom`, `deleteAll`, `setLock`, `restoreBackup`, `turnOffLockAndOpen` (the way out of LOCK_UNAVAILABLE), `close()` which writes, forgets the values and closes the lock gate. `ProfileFormat.check` gives the warnings shown under a field, never a refusal. `ui/ProfileScreens.kt` is stateless (`ProfileScreen(ui, fields, actions)`), `ui/ProfileHost.kt` wires it to `ProfileViewModel`. It is drawn over the PDF home or the open form, so the form is not lost.
- **Lock.** `ProfileLockGate(setting, clock, window = 2 min)` with a `ProfileAuthenticator`. The real one, `ui/BiometricProfileAuthenticator`, is `androidx.biometric` 1.4.0 `BiometricPrompt` with `BIOMETRIC_WEAK or DEVICE_CREDENTIAL` (MainActivity is a `FragmentActivity` for it). The gate is asked by `ProfileEditor.open` and by `PdfEditorViewModel.requestProfileFill` and `chooseProfile`; the flow's `profile` source reads nothing while the gate is closed. Tests use a fake authenticator.
- **FLAG_SECURE.** `ui/SecureWindow()` adds the flag to the activity window while the screens are shown and removes it after, if it set it. Dialogs are their own windows and use `DialogProperties(securePolicy = SecureOn)`; the review sheet does so only when it holds saved values. A Robolectric test checks the window flag.
- **Matcher.** `profile/ProfileMatcher` is deterministic and pure. A label is normalised and scored against the synonyms of every standard field (Dice overlap of tokens: 0.85 and above sure, 0.6 to 0.85 weak and "À vérifier", ties give nothing). The best field is chosen over the whole catalogue before the profile is read, so a missing employer address never falls back to the home address. Words such as `de l'enfant` or `responsable 2`, then the section titles, then the field decide the person. The n-th time a field comes in a block of adults, in reading order, is the n-th adult of `ProfileChoice.parentIds`. Groups of boxes are set from the saved value (sex, scheme, yes/no). Targets with a value are left alone.
- **"Pour qui ?" and the review.** `profile/WhoSelection` keeps the order of the taps (one child at most) and gives a `ProfileChoice(childId, parentIds)`. `VoiceFillFlow.beginProfile(choice)` goes straight to `Review(review, ProfileRun)` with `ReviewItem.source` set. The sheet shows the source instead of a quote, "Inverser les parents" (`swapParents()`, the matcher runs again with the adults reversed and what was ticked by the user is kept) and "Compléter en parlant" (`speakTheRest()`, the recording; `ReviewState.merge` takes the spoken value, which was said on purpose, and offers the saved one as "Use this one"; a spoken value flagged "À vérifier" does not replace a saved one). Labels with "père" or "mère" are assigned by the order of the adults and are always flagged "À vérifier".
- **Privacy rules.** The deterministic path calls no provider. The only profile data a model may see is the names and roles of the chosen people, and only an on-device step (`ProfileAwareFormFiller`). Cloud fillers do not implement it; `ProfileCloudLeakTest` scans the requests to Gemini, OpenAI and OpenRouter. The lock setting is the pref `enabled` in `profile_lock`, outside the backup allow-lists.

## Provider interfaces (core-ai)
```kotlin
interface SpeechToText { suspend fun transcribe(audio: File, lang: String?): Transcript }
interface ImageReader  { suspend fun read(file: File, mimeType: String, lang: String?): ImageContent }   // text + optional Mermaid
interface Structurer   { suspend fun structure(input: CaptureContent): IdeaDraft }
interface Embedder     { suspend fun embed(text: String): FloatArray }
interface SpecWriter   { suspend fun questions(card: IdeaCard): List<String>
                         suspend fun write(card: IdeaCard, answers: Map<String,String>): String }
interface Answerer     { suspend fun answer(question: String, cards: List<IdeaCard>): Answer }
```
Each interface has a cloud and an on-device implementation. A `ProviderRegistry` reads settings and returns the chosen one. If the on-device model is missing it throws `ModelNotInstalled`, which the UI turns into a prompt (R8.3).

### Implementation candidates (verify current versions and licences before use)
| Capability | Cloud | On-device |
|---|---|---|
| Speech-to-text | Cloud speech API or Whisper-class API | Gemma 4 audio through LiteRT-LM (Whisper was dropped, see decisions.md) |
| Image reading | Vision-capable LLM | Gemma 4 vision through LiteRT-LM (GPU vision backend). Quality on handwriting and diagrams is not measured |
| Structuring, spec, answers | LLM API | Gemma 4 text through LiteRT-LM (`OnDeviceStructurer`, prompt `structure-ondevice.v1.txt`) |
| Embeddings | Gemini `batchEmbedContents`, OpenAI and OpenRouter `/embeddings` (`EmbeddingClient`) | LiteRT-LM `EmbeddingEngine` with an EmbeddingGemma `.litertlm` (model file unverified), no extra library |

On-device quality will be lower than cloud, especially for handwriting, diagrams and long specs. The spec treats this as a user choice, not a hidden fallback.

## Data model (Room)
- `capture(id, type[VOICE|IMAGE|MIXED|TEXT|PDF], created_at, status[QUEUED|PROCESSING|DONE|FAILED], error, card_id?)`
- `media(id, capture_id, kind[AUDIO|IMAGE|PDF], path, duration_ms?, sha256)`
- `extraction(id, media_id, kind[TRANSCRIPT|OCR|DIAGRAM], text, provider, created_at)`
- `card(id, title, summary, body_md, status, created_at, updated_at, user_edited_fields)`
- `card_capture(card_id, capture_id)`
- `tag(id, name)`, `card_tag(card_id, tag_id)`
- `question(id, card_id, text, resolved)`
- `link(id, from_card_id, to_card_id, kind[RELATED|MERGED_FROM], state[SUGGESTED|ACCEPTED|DISMISSED])`
- `embedding(card_id, model_id, dim, vector BLOB, text_hash, updated_at)` (built, schema 5, see decisions.md "Vector store and background embedding"); `link(...)` is used by related ideas, merge and split (decisions.md "Related ideas, merge and split"). Only `from_card_id` is a foreign key, so a MERGED_FROM record can point to the absorbed card that was removed
- `spec(id, card_id, version, markdown, created_at)`
- `search_index` (Room FTS4 virtual table, one row per card, see Search)

Raw files live in app-private storage under `files/media/<capture_id>/`. Derived rows can be regenerated from raw files.

## Search
- Keyword: FTS4 query (Room supports FTS4 natively; FTS5 would need a bundled SQLite). Table `search_index`, one row per card, columns `title, tags, summary, body, questions, transcript, imageText, diagram` (`cardId` not indexed). Tokenizer `unicode61 remove_diacritics=2`. Text is Markdown-stripped and folded in Kotlin (`SearchText`) at index and query time, so ligatures (œ, æ, ß) match too. `SearchQuery` turns the input into a safe MATCH string: AND of prefix terms, quoted phrases kept, operators and special characters dropped. `SearchRepository` ranks hits in Kotlin (title and tags, then summary, then body and questions, then source text, then newest) and builds snippets from the original text. Filters: status, tags (all chosen), capture type, date range.
- Search UI (Notes home): a search icon in the top bar expands into a field that replaces the title. This is the least intrusive choice: the home screen is unchanged until the user asks for search, and a permanent field would take a line from a screen that already holds the record and import cards. While a query or a filter is on, the results replace the whole home list (record, import, ideas, captures), because results under those cards would start below the first screen. Filter chips (status, tags with counts in a bottom sheet, source, date with today, 7 days, 30 days, this year and a date range picker) wrap onto several lines, work without a query, and "Clear all" resets everything. Each result shows the snippet with the matching words in bold and "Found in: title, transcript...". Query and filters are in the `SavedStateHandle` of `SearchViewModel` (rotation, process death, Back from a card), as is the scroll position of the results. The query is debounced 150 ms, filters apply at once, nothing is stored as history. Pending captures are not searched; a one-line hint under the results says so when some exist.
- Index maintenance: `SearchIndexDao.reindexCard(cardId)` rebuilds one row from the tables and is called inside the transaction of every writer (listed in `docs/decisions.md`). `SearchRepository.ensureConsistentIndex()` checks the ids at app start. Migration 3 to 4 creates and fills the table.
- Performance (R5.1, N2): measured on the JVM with Robolectric (SQLite 3.44.3, not a phone, so indicative only) with 5,000 cards of about 60 words: full rebuild 676 ms, two-term search 58 to 74 ms, single term with 5,000 hits 56 ms, filtered search 43 ms. The test only asserts under 2,000 ms because machines differ. Re-measure on a device.
- Source filter: voice, photo, PDF, drawing, text, mixed. A drawing is an IMAGE capture, so it is told from a photo by the `.ink` strokes file next to its picture (`DrawingFiles.strokesOf`), checked when a source filter is on (`SearchRepository`, once per distinct image path). No schema change, so nothing can get out of step with the files. A card matches when it has any chosen source.
- Semantic: embeddings stored as BLOBs. Brute-force cosine similarity in Kotlin is enough for thousands of cards (N2). Revisit with a vector index only if measured to be too slow.
- Hybrid ranking: reciprocal rank fusion of the keyword and semantic result lists.
- "Ask my ideas" (R5.4): retrieve the best cards for the question (`AnswerRetriever`: each significant word searched on its own, fused with search by meaning when it is ready), cut them to the budget (`AnswerPrompt.build`: top 5 and the on-device token budget, up to 12 and 60,000 characters in the cloud), send only those cards and the question to the `Answerer` of the ANSWERING step, validate the citations and return the answer with the cards as links. Single turn, no history. Details in decisions.md "Ask my ideas".
- If the embedding model changes, re-embed in the background. The model id is stored per vector (`embedding.model_id`); vectors of another model are ignored until their card is embedded again, so search falls back to keywords meanwhile. `EmbeddingWorker` (WorkManager, unique work `embed-library`) embeds new, edited, merged and re-read cards by the hash of the Markdown-stripped text, and backfills the rest.

## Related ideas, merge and split (R6, R4.4)

- Related ideas: top 5 cards with cosine similarity of at least 0.6 (`SemanticTuning.RELATED_MIN_SIMILARITY`), from the stored vectors, no network. Actions on a suggestion: Lier (ACCEPTED), Fusionner, Ignorer (DISMISSED, never suggested again). Accepted links show on both cards and are not indexed. Badge "N idées liées" on the detail.
- Merge: the card on screen is kept, the suggested one is absorbed. Pure plan (`CardMerge.plan`), transactional apply (`CardDao.applyMerge`): captures moved, tags and questions unioned, bodies joined with `## title (date)` sections and a `---` line, kept title and summary win unless empty, MERGED_FROM link, absorbed card removed, index row and vector updated in the same transaction. Undo for about 10 seconds from an in-memory snapshot (`CardDao.undoMerge`).
- Split: `Séparer` detaches one source capture, queues it, and the normal pipeline makes a card of its own. It does not split inside one capture's text and does not edit the original card's text.
- Details, limits and reasons: decisions.md "Related ideas, merge and split".

## Capture service
(The M3 composer does not use this service. See "Composer (mixed capture)".)
- `RecordingService` is a foreground service with `foregroundServiceType="microphone"`. Android only lets a service use the microphone in the background if the service was started while the app was visible. So the service is started from the app screen or from `QuickCaptureActivity`, and it then keeps the microphone for later headset-button presses.
- Triggers: app button, `AppWidget` and `TileService` (both open the invisible `QuickCaptureActivity`, which starts the service and closes), and a `MediaSession` inside the service that handles headset media-button events when the "Headset button" switch is on.
- Headset button routing is the least certain part. Android sends media keys to the most recently active media session, so music or podcast apps can take the button from this app. This is tested on a real phone and earbuds in M1 (see `tasks.md`).
- M1 records with the phone microphone (`MediaRecorder`, mono, 16 kHz, 48 kbps AAC in M4A). Using the earbuds' microphone needs a Bluetooth communication device and is a separate task (M1b), because it lowers audio quality and must be tested on a device.
- Recordings longer than 30 minutes are split into separate captures.
- On-device speech needs 16 kHz mono PCM, so the M4A is decoded before use.
- Permissions: `RECORD_AUDIO` and `POST_NOTIFICATIONS` (asked at first record or arm), `CAMERA` from M3 (the only M3 permission).

## Processing pipeline
- One unique WorkManager chain per capture, constrained by the settings (network required only if a step uses cloud).
- Steps are idempotent. Output of each step is stored, so a failure resumes at the failed step.
- Structuring prompt returns JSON validated against a schema: `{title, summary, body_md, tags[], open_questions[]}`. On invalid JSON, retry once, then mark failed.
- Prompts are versioned files in `app/src/main/assets/prompts/` (for example `structure.v2.txt`, `read-image.v1.txt`), not inline strings. The prompt version is stored on the card.
- Retryable errors (network, HTTP 408, 429, 5xx) are retried by WorkManager with exponential backoff, up to 5 attempts. Other errors mark the capture FAILED with a short message, and the user can retry it. `capture.error` holds either the provider text or, for errors of the app, `ERR:<key>|<arg>|...` (`StoredError`, no schema change). The Library row translates known keys through `storedErrorText` (English and French, numbers formatted for the locale) and shows anything else as it is. A retryable error is not stored while retries remain: the capture stays PROCESSING, and the text is saved only when the 5 attempts are over or the error is final.
- A step set to on-device runs with an installed Gemma model (`OnDeviceStructurer`, `OnDeviceImageReader`, `OnDeviceSpeechToText`). Without one, `ModelNotInstalled` leaves the capture QUEUED. Nothing falls back to the cloud silently. The three share one LiteRT-LM engine and its lock per capture, released when the queue drains. The engine uses CPU for text and audio, GPU for vision, `maxNumTokens` 8192. If the vision encoder fails to initialise, the engine reloads without it and image reading fails with `OnDeviceVisionUnavailable`.
- Images: EXIF rotation applied, alpha drawn on white, long edge 1024 px, sent as PNG bytes. LiteRT-LM maps every picture to a fixed visual token budget (about 280 for Gemma 4, 256 for Gemma 3n), so more pixels only cost memory and time. PDFs: `PdfRenderer`, first 6 pages at 1024 px. Structurer input over the token budget is condensed, and over 24,000 characters it is refused (see below).
- The WorkManager network constraint is dropped by a pure function of the capture's media kinds and the three modes (`ProcessingConstraints`). The queued reason shown in the library checks whether the model of each on-device step is installed.
- Long input (`TokenBudget`, `OnDeviceStructurer`). The window is 8192 tokens. Tokens are estimated at 3 characters per token, on the pessimistic side for French and for text with symbols. Budget for the structuring input = (8192 minus 900 for the reply minus 500 margin minus the prompt estimate) times 3, about 18,000 characters with `structure-ondevice.v2`. The 16,000 character limit it replaces was not derived from the window. Text within the budget is structured as before. Longer text is split on paragraph or line boundaries into chunks of at most 6000 characters. Each chunk goes through `condense-ondevice.v1`, which returns plain `- ` lines, and the notes (at most 1200 characters per chunk, less when there are many chunks) are joined, then structured. Diagrams and the skipped-pages lines (`[Pages ... not read ...]`) are taken out before chunking and put back verbatim afterwards. The hard maximum is 24,000 characters. Document text beyond it is cut for structuring only (the stored text and Raw view stay complete) and the draft is flagged truncated; a transcript or typed text beyond it raises `OnDeviceInputTooLong` (`input_too_long`). The draft is flagged `condensed` and `ProcessingPipeline` appends `CondensedNote` in the capture language. The Raw view already shows the full text. Every call of the flow is checked by `LongInputTest` to fit the window with real prompt files.
- Salvage (`ModelJson.extractObjectLenient`, `IdeaDraftParser`). A state machine over the reply finds the last object that has a title or a body, accepting fences, text around it, unquoted keys, and strings cut off by the token limit (open strings and arrays are closed). A complete object needs a title and a body. A cut-off object needs one of them. A repaired draft is flagged `truncated` and gets `TruncationNote` in its body. Only `OnDeviceStructurer` passes `allowTruncated`; for Gemini and OpenAI a cut-off reply stays `InvalidOutput`, so the pipeline retries it. A cut inside a `\uXXXX` escape drops the partial escape. When an on-device reply is truncated, `structure` makes one more attempt with the retry request and keeps its card if it is complete.
- Retry. `Structurer.structureRetry` defaults to `structure`, so cloud structurers are unchanged. The on-device one uses `structure-ondevice-retry.v1` (shorter prompt, no questions), input limited to 8000 characters (a long input is condensed first, reusing the notes of the first try for the same capture; diagrams are never cut), and `OnDeviceEngine.generateJson` with the JSON schema of `IdeaDraftParser`. If that throws a Kotlin exception it falls back to plain generation. The last attempt's `StructuringDiagnostics` are stored in `capture.error` as `ERR:invalid_output|...` (`|` replaced, whitespace collapsed) and shown by `storedErrorDetails`.
- Not verified on a device: engine load, vision on the GPU, output quality of the 2B/4B models for structuring and diagrams, and memory with image plus text in one session.
- Creating a card from a capture never overwrites a card the user has edited (R4.3). Reprocessing creates a new draft that the user can accept per field.

### Progress and stop
`ProcessingProgress` (in `AppContainer`, no Room change) holds the current step per capture id as a StateFlow. The pipeline puts a `ProgressReporter` in the coroutine context, so `OnDeviceSpeechToText` (clips), `OnDeviceImageReader` (pages, diagram) and `OnDeviceStructurer` (condensing chunks, card) call `reportProgress` without new parameters. Cloud steps report text only. The pipeline clears the entry in a `finally`. `progressLabel` in `ui/ProgressText.kt` is the pure mapping to string resources.
Stop calls `ProcessingQueue.stop`, which cancels the unique work `process-<id>`, then marks the capture FAILED with `StoredError.STOPPED` only while it is QUEUED or PROCESSING (`CaptureDao.failIfActive`), so a capture that just finished keeps its status. The cancel result does not wait for the worker to unwind, so `RoomPipelineStore` writes DONE and creates the card only while the capture is PROCESSING, and the pipeline checks for cancellation before DONE and before handling any other exception, so a cancelled run that fails late writes no FAILED or QUEUED and asks for no retry. Progress entries carry the run that wrote them, and a run clears only its own entry, so a cancelled run that unwinds after Retry cannot erase the new run's step text. The cancelled pipeline writes no status or card, and the worker's `finally` releases the on-device engine under `NonCancellable`. Retry replaces the work with a new request, so the attempt count starts at 0.

### Polish notes
- `CondensedNote`, `TruncationNote` and `PageNotice` are plain text because the card body is shown as plain text. The condensing and cap steps keep the unread-page lines word for word (`OnDeviceStructurer.UNREAD_NOTICE`).
- `FitThumbnail` (ui/CardMedia.kt) draws the whole bitmap with `ContentScale.Fit` in a box limited to 192x96 dp (sources) or 96x56 dp (composer), on `surfaceVariant`.
- `RoomPipelineStore.saveImageContent` calls `CardDao.replaceImageReading`, one `@Transaction`, so the OCR, DIAGRAM and dropped previous readings change together. No schema change.
- `OnDeviceImageReader` keeps the pages it read when one fails (`PreparedImages.pageNumbers`, `unrenderable`) and throws only when none was read. It logs `Diagram reply: NONE | valid after N attempt(s) | failed after retry` under the tag `OnDeviceImageReader`, never content. `diagramFailed` is set for drawings, or when the first page had two or more short label lines.
- Settings readiness of image reading uses `onDeviceImageReady` (installed models from `OnDeviceModelPolicy.imageModels`), apart from structuring.

## Backup and restore (M7 PR 1)
Package `dev.pfongkye.ideas.backup`, screen `ui/BackupScreen.kt`. Full design and the S23 Drive spike result are in `docs/backup-design.md`.
- **Format.** Plain ZIP: `manifest.json` first, then `database/ideas.db`, `settings.json` (allow-list only), `files/media/**` and `noBackupFilesDir/pdf/**`. The manifest has format and schema versions, counts, and size plus SHA-256 of every other entry. Secrets, models and the benchmark and load-marker settings are never included.
- **Engine.** `DatabaseSnapshot` makes a consistent copy of the live database with `VACUUM INTO`. `BackupEngine` hashes in pass one and streams in pass two, so the manifest can be written first. A file that changes between the passes fails the backup. `BackupVerifier` reads the written file back as a stream (size, manifest equal, every entry CRC-read, sizes equal manifest).
- **Destination.** `BackupDestination` hides SAF. `SafFolder` writes `<name>.zip.part`, then `DocumentsContract.renameDocument`. Failure of the rename deletes the partial file and reports `RENAME_FAILED`.
- **Job.** One expedited `BackupWorker` for backup and restore (unique work `backup-job`, foreground type dataSync, notification with progress and Cancel). `BackupController` holds the screen logic without Android types and is tested with fakes.
- **Restore.** The worker stops processing and model-download work, checks free space, copies the source to `noBackupFilesDir/backup-work/incoming`, then `RestoreValidator` verifies the whole ZIP and `RestoreApplier` stages the files, moves the current library into `backup-work/safety/<ts>` by renames, swaps, and rolls back on failure. The app then shows `RestoreFinishedScreen` with a Restart button.

## Privacy and security
- Every outbound call goes through one `CloudGateway` class. It checks the per-capability setting and the "on-device only" switch before sending anything (N4).
- Model downloads are the one network use outside `CloudGateway`. They send no user content (only the model URL and an optional Hugging Face token), so the "on-device only" switch does not block them.
- Logs never contain transcripts, image content or keys.
- Android auto-backup is disabled for the media directory and the API key.
- Before commercial release: replace direct calls with a backend that holds provider keys, authenticates users and rate-limits.

## Testing approach
- JVM unit tests (`./gradlew testDebugUnitTest`): `CloudGateway` blocking rules and error mapping, the four providers against MockWebServer with recorded-style replies, the draft parser and the pipeline state machine with fakes (including unexpected exceptions, which fail the capture with a fixed message). Room runs on the JVM under Robolectric: `CardDaoTest` covers the never-overwrite guard and edit tracking, and `MigrationTest` builds a v1 database from `schemas/.../1.json` and opens it with the current class, and a v2 database from `2.json` to check the v3 migration. M3 adds MockWebServer tests for both image readers, an N4 test for image reading, pipeline tests (image, PDF, text, mixed, resume, empty, Mermaid) and `ImportPlanTest`. Gemini audio above 14 MB is refused locally, because inline requests are capped at 20 MB in total after base64. UI state mappers (edit parsing, queued reasons) are unit tested. Planned: ranking tests.
- Screenshots: `./gradlew testDebugUnitTest -Pscreenshots --tests "*ScreenshotTest*"` renders the screens with Robolectric and Roborazzi into `docs/pr-screenshots/m2-cloud-processing/` by default. `-PscreenshotDir=<dir>` overrides the folder, and M3 images are in `docs/pr-screenshots/m3-images/` (English and French). It is excluded from the normal test run.
- Instrumented tests for the capture service. They need an emulator or device.
- A manual device checklist for headset button triggers, screen-off recording and battery (N6).
- A small fixture set of voice notes and whiteboard photos used to compare cloud and on-device output quality.

### PDF editor viewer: gesture model (pdf-editor-ux part 1)
- **Pure core.** `pdf/ViewerMath` holds everything testable: `classify` (tap, drag of the selected item, scroll, from the total movement and the touch slop), `hitTest` (item bounds grown to 48 dp on screen), zoom clamping (1x to 4x), `zoomAbout` (keeps the point under the fingers fixed, found by page and offset because the gaps between pages do not scale), pan clamping, page and scroll offsets, `ViewPosition` (zoom, pan in viewer widths, page and fraction of the page, independent of screen size) and `newTextSize`.
- **One handler for the viewer** (`ui/PdfViewer.kt`, `viewerGestures`), not one per page. It watches the Initial pointer pass. One finger: a touch that starts on the selected item (padded) becomes a move once past the touch slop and is consumed, so the list under it does not scroll. Any other drag is not consumed: the `LazyColumn` scrolls vertically with its own fling, and the handler adds the horizontal pan when zoomed. Two fingers: pinch zoom and pan, all changes consumed. A tap is resolved by the editor (select, place with an armed tool, open a field, clear). When the tap does nothing at once (no tool, no item) it waits one double-tap timeout, and a second tap there zooms.
- **Layout.** `ViewerController` owns zoom and horizontal pan. The `LazyColumn` is measured at `viewport width x zoom` and placed at the pan offset with `layout`. Vertical scroll is the `LazyListState`. Zoom changes call `requestScrollToItem` with a computed position. Page pictures are asked at widths rounded up to 128 px so a pinch does not render at every frame.
- **Navigation composables** are separate so the layout can place them: `PageNavigator` (indicator, previous, next, slider) and `NudgeControls` (four repeat buttons). Both are driven by the controller and `EditorActions.onMove`.
- **Tools.** `PdfEditorViewModel.place` returns to `PdfTool.SELECT` unless `toolKept` (long press on the tool button, shown with a thick border and a dot).
- **Saved view.** `PdfEditorViewModel.view` reads and writes a `SavedStateHandle` (`Factory.create(modelClass, extras)` with `createSavedStateHandle()`). The last text size is in `SharedPreferences` `pdf_editor`.

### Signatures (pdf-editor-ux part 3)

- **Storage.** `SignatureStore` keeps one JSON file per signature in `noBackupFilesDir/pdf-signatures/` (written to a temporary file, then moved). A signature has an id, a name, an aspect ratio and strokes as flat x, y lists in the unit box. The folder is a sibling of `noBackupFilesDir/pdf/`, which is the only PDF folder the backup copies (`BackupManifest.PDF_PREFIX` on `feat/backup-restore`).
- **Overlay format.** `overlay.json` gets an item `{"type":"signature", id, page, x, y, size (width in points), signatureId, label, aspect, ink}`. No points. Old files load unchanged.
- **One transform.** The pad (Ink, `InkSignature.pointsDp`) reads dp positions, because the pad's pointer transform divides pixels by the density, and `SignatureGeometry.normalize` is the only conversion to stored points (bounding box plus a 4 percent margin). It does not depend on density or pad size and is tested on the JVM. Stored signatures are drawn by `OverlayPainter.drawSignature` with `android.graphics.Path`, with no Ink, in the screen preview, the thumbnails and the export (`PdfFlattener`, same scale argument as other items).
- **Lookup.** `OverlayPainter.draw`, `PdfFlattener.flatten` and `PdfEditorSession` take a `SignatureSource`, so tests use fakes. `saveCopy` checks every placed signature first and throws `MissingSignatureException` naming it.
- **Pad.** `SignaturePadScreen` takes its drawing surface as a slot (Ink cannot load under Robolectric). A pad in progress is not kept when the activity is recreated.

### PDF editor layout classes (pdf-editor-ux part 2)

`ui/EditorLayout.kt` holds pure functions. `layoutClassFor(width, height, fontScale)` returns `PORTRAIT_COMPACT` (top bar 48 dp, page, tool strip under it) or `LANDSCAPE_RAIL` (top bar 48 dp, rail on the left, page full height). Width greater than height gives the rail; a portrait window also gets it when bar plus strip would leave the page under 70 percent of the height (short split-screen window, big font). `pageHeightShare` estimates the share left to the page (the strip height grows with the font scale because of the labels) and `railColumns` uses two columns when the six tools do not fit in one. `floatingBarPlacement` puts the item bar above the selected item, centered, flips it below near the top and clamps it to the edges. The floating bar, nudge buttons, page indicator and snackbar are drawn over the page and take no height. The editor state (tool, selection, zoom, scroll, full screen, edits) lives in `PdfEditorViewModel` and its saved state, so a rotation keeps it. Icons are local `ImageVector`s in `ui/PdfIcons.kt` because the app has no material-icons dependency.

### Freehand pen (pdf-editor-ux part 4)

- Overlay format: `overlay.json` items gain `{"type":"pen","id","page","points":[x0,y0,x1,y1,...],"color":"BLACK|BLUE|RED","width":1.2}`. Points are page points in displayed page space (top left origin, y down, after /Rotate, see `PageGeometry`), rounded to 0.1 pt, so strokes do not depend on zoom, screen size or rotation. `color` and `width` have defaults and `OverlayFile` is unchanged, so an older file without pen items loads as before. Signature items stay `{"type":"signature", ... "signatureId"}` and never hold strokes.
- Coordinate model: `ViewerMath.screenToPage` turns a viewer pixel into page, x and y in points from the zoom, horizontal pan, scroll and the displayed page sizes. `screenToPagePoint` does the same for a given page (a stroke continues outside its page) and `pageToScreen` is the inverse. The view model clamps points to the page.
- Gestures: with the pen armed, `viewerGestures` consumes a one-finger touch that starts on a page (so the list does not scroll) and sends it to the pen. `ViewerMath.penRole(pressedCount, navigating)` decides: one finger draws, two or more navigate, and once a second finger has touched the gesture stays navigation until all fingers are up. A second finger cancels the stroke before it is added, so a pinch leaves no dot. Two fingers also scroll vertically (the list cannot, the touches are consumed).
- Painting: `OverlayPainter` draws strokes with round caps and joins and quadratic curves through the midpoints of samples, with the same `scale` for the screen and `PdfFlattener`, so the preview and the copy agree. The stroke being drawn is a draft held by the view model and painted by the same code.
- Eraser: `PenGeometry.hitStroke` takes the topmost stroke whose polyline is within 24 dp (converted to points with the current scale) plus half its width. Strokes are not selectable by a tap, so they never hide a form field.
- Pen toolbar: a floating pill over the top of the page, so the portrait height budget of `pageHeightShare` is unchanged.
