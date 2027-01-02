# Tasks

Each milestone ends with something you can use on your phone.

Legend: [x] built and checked by build and lint. "Device test pending" means it has not run on a phone yet.

## M0 Project setup
- [x] Android project with Compose, Room and Gradle version catalog. Builds with `./gradlew assembleDebug`, lint passes.
- [x] README with build steps.
- [x] CI: build, lint and APK artifact on every push to `main` and every pull request (`.github/workflows/android.yml`). Signing secrets to be added by the repo owner (`docs/install.md`).
- [x] French and English UI strings, app language selector and stored speech language setting (A4). The speech language is used from M2. Device test pending.
- [x] Add a unit test setup when the first logic worth testing exists (M2).

## M1 Voice capture (tests the riskiest part first)
- [x] Foreground recording service, saves M4A. (R1.2, R1.3) Device test pending: screen-off recording.
- [x] App button, widget and quick-settings tile triggers. (R1.1) Device test pending.
- [x] Headset media-button trigger with a "last button event" display. (R1.1, R1.4a) Device test pending on the S23 and the Pixel 8 with real earbuds.
- [x] Start and stop cues (vibration and tone). (R1.4)
- [x] 30-minute split. (R1.5) Device test pending.
- [x] Capture list with play and delete. (R9.3 for audio)
- [ ] Measure start latency and 30-minute battery use. (N1, N6) Needs a phone.
- [ ] Device test checklist: run 20 minutes with the screen off and earbuds connected, with and without music playing, and write down which button events arrive.

## M1b Headset microphone (after M1 device tests)
- [ ] Option to record with the earbuds' microphone using a Bluetooth communication device. Compare transcript quality against the phone microphone while running.
- [ ] If the button conflicts with music, decide between a remapped gesture and a watch trigger.

## M2 Cloud processing and idea cards
- [x] Provider interfaces and `CloudGateway`. (R8)
- [x] Settings screen with API key entry in Keystore, provider, model and mode choice, and the on-device-only switch. (R8.2, R8.4) Device test pending.
- [x] Cloud speech-to-text and structuring. Pipeline with retries. (R3) Device test pending: only run against recorded fake replies, never against real Gemini or OpenAI.
- [x] Library list and card detail with raw vs structured view and editing. (R4.1 to R4.3) Device test pending. Not built: merge and split (R4.4).

## M3 Images
- [x] Camera (TakePicture and FileProvider), Photo Picker, document picker and share target for images, PDFs and text. (R2) Device test pending: camera, Photo Picker, document picker and share target (`ShareReceiverActivity`).
- [x] Cloud image reading, with Mermaid output for diagrams shown as copyable text. (R3.4) Device test pending: real Gemini and OpenAI image calls (only run against fake replies).
- [x] Render Mermaid diagrams offline in a hardened WebView with full-screen pinch-zoom, an error fallback, and no duplicate fence in the body. (R3.5 to R3.7) Device test pending: WebView rendering, zoom and the error path (not testable under Robolectric).
- [x] Mixed captures: voice plus images in one card, from a composer screen that records the voice note with VoiceRecorder (not RecordingService). (R2.3) Device test pending: recording in the composer.
- [x] In-app drawing with Jetpack Ink 1.0.0: canvas with pen, highlighter, eraser, colors, widths, undo, redo and clear, saved as a PNG through the IMAGE pipeline plus a `.ink` sidecar, also while a voice note records, and editable from the card with reprocessing that keeps user edits. (R2.4) Device test pending: canvas, finger and stylus, eraser, PNG export, rotation and background during a recording (Ink natives do not load on the JVM). Not built: pan and zoom.
- [x] Drawing screenshots in `docs/pr-screenshots/drawing/`: library, composer recording with a drawing, card with Edit drawing, and the canvas bars only. Not captured: the canvas with strokes and the real Ink rendering (Ink natives do not load under Robolectric).
- [x] Text tool in the drawing canvas: add, edit, move and delete text boxes, undo and redo, saved in the `.ink` file, exported into the PNG, restored on edit. (R2.5) Device test pending: keyboard, dragging, overlay alignment and PNG output. Export bounds use measured text width; hit areas are estimates. Screenshots in `docs/pr-screenshots/draw-text/` (en and fr): toolbar with the Text tool, and the editing state with the Delete text action. Not captured: text on the canvas (Ink natives do not load under Robolectric).
- [x] M3 screenshots in English and French in `docs/pr-screenshots/m3-images/` (`-PscreenshotDir`).
- Known limitations: card detail shows only the first capture, and the composer draft is lost if the process dies.
- Known limitation: HEIC/HEIF files are imported but only Gemini reads them. With OpenAI selected the capture fails with a clear "unsupported file type" error. Not converted on import because that needs Android bitmap decoding that cannot be tested on the JVM here; switching the image reading provider and retrying works.
- Known limitation: a 14 MB file is read into memory and base64 encoded, so several copies exist briefly. Not streamed or lowered because the request must be sent as one JSON body; check peak memory on a low-end device (device test pending).
- Known limitation: the composer recorder stops when the app goes to the background (ON_STOP, but not on a configuration change such as rotation, where the recorder in the ViewModel keeps running), keeps what was recorded so far and shows a message. The attach buttons are disabled while recording because the camera and pickers would trigger that stop. It does not use the foreground service.

## M4 Search
- [x] FTS keyword search. (R5.1) Device test pending.
- [x] Search screen with filters by status, tags, source and date. (R5.1) Device test pending.
- [x] Embeddings and semantic search, hybrid ranking. (R5.2, R5.3, R5.5, R5.6) Device test pending: the EMBEDDINGS step with its explicit choice dialog and indexing progress, vector store (schema 5) with background embedding and backfill, search by meaning fused with keywords (reciprocal rank fusion, filters, "Found by meaning", keyword fallback with a hint). See decisions.md.
- [x] Related-idea suggestions, link states, merge with undo, split by capture. (R6, R4.4) Device test pending (no embedding model can run in the build environment). Screenshots in `docs/pr-screenshots/semantic-search/`.
- [x] Ask my ideas. (R5.4) Built: the ANSWERING step (mode, provider, model, recommended models, providers row), the Ask screen (typed or dictated question, answer, cited cards as links, progress and Stop), a chip next to the search field and an entry on the Notes home. Device test pending, answer quality untested. See decisions.md "Ask my ideas".

Not testable without a device and real models (all M4 semantic items stay "device test pending" until these are done):
- [ ] French and English embedding quality of the on-device model and of each cloud model on real cards (do related French and English wordings find each other).
- [ ] The on-device embedding model: the file name, size, SHA-256 and licence of the EmbeddingGemma `.litertlm`, loading it with `EmbeddingEngine`, its memory use and its speed for a backfill of a few thousand cards.
- [ ] Tuning `MIN_SIMILARITY` (0.35) and `RELATED_MIN_SIMILARITY` (0.6) per model on real data; the values are starting points.
- [ ] Answer quality of Ask my ideas: staying inside the cards, correct citations, refusing when the cards do not hold the answer, speed of a 2B model (about 17 tokens per second measured earlier for other steps).
- [ ] Real calls to the Gemini, OpenAI and OpenRouter embeddings endpoints and their prices.
- [ ] Search latency on a phone with 5,000 cards (measured only on the JVM), and WorkManager behaviour of the background job (constraints, battery, process death).
- [ ] The look of the new screens on a phone (screenshots come from Robolectric).

## M5 Prototype
- [ ] Clarifying questions and Markdown spec generation. (R7)
- [ ] Spec versions, export and share.

## M6 On-device mode
Step 1: model manager and benchmark (built, device test pending: nothing has been downloaded or run on a phone, and Hugging Face was unreachable from the build sandbox).
- [x] Model catalogue, download with resume and hash check, storage in `noBackupFilesDir`. (R8.6, R8.7)
- [x] AI models screen with delete of one model, a partial download or all models, and space used. (R8.5, R8.8)
- [x] Device info and benchmark of Gemma models with LiteRT-LM. (R8.9)
- [x] Locale-aware size units (Go/Mo/Ko in French).

Later steps:
Step 2: on-device speech-to-text with Gemma audio (built, device test pending: nothing was run on a phone; LiteRT-LM natives do not load on the JVM, so the engine is only tested through fakes).
- [x] M4A decoding to 16 kHz mono, chunking at quiet points (28 s clips, 1 s overlap), overlap de-duplication. (R8.11)
- [x] `OnDeviceSpeechToText`, Settings enablement, never falls back to cloud, constraint selection in the scheduler. (R8.11, R8.12)
- [x] Test transcription on the AI models screen with real-time factor and word error rate against the cloud transcript. (R8.13, R8.14)
- [ ] Device test: Gemma 4 E2B audio limit, real word error rate, speed, memory headroom, MediaCodec decoding, foreground service behaviour.
- [x] Re-enqueue already queued work when the modes change or a model finishes downloading.
- [x] Whisper dropped (see decisions.md): Gemma handles audio and nothing can use Whisper files.
Step 3: on-device structuring and image reading with Gemma (built, device test pending: none of it has run on a phone; the engine is tested through fakes). (R8.15 to R8.19)
- [x] `OnDeviceStructurer`, `OnDeviceImageReader`, image downscale, PDF page rendering with a page cap, shared engine, lenient parsers, scheduler constraint per capability set.
- [x] Settings enables On-device for structuring and image reading, with the not-installed prompt, new disclosure texts and privacy-switch text. Screenshots in `docs/pr-screenshots/m6-ondevice-structuring/`.
- [x] Test transcription: model picker and per-chunk view.
- [ ] Device test: structuring and image reading quality and speed, vision on GPU, memory, PDF pages, the cause of the garbled sentence near the first chunk boundary (decisions.md).
Step 3b: on-device diagrams (built, device test pending: nothing ran on a phone; a first on-device test read text but built no Mermaid workflow). (R3.4, R3.8, R8.20, R8.21)
- [x] Two-pass reading, `MermaidValidator`, retry once, Raw view line when no diagram could be built.
- [x] Relire button with confirmation, keeping user edits.
- [x] Image-reading model choice in Settings (Automatic or an installed vision model) with fallback. Screenshots in `docs/pr-screenshots/ondevice-mermaid/` (en and fr).
- [x] On-device memory check from benchmark, hint and system flag, killed-load marker, honest final failure text, translated error keys (R8.22). Screenshots in `docs/pr-screenshots/ondevice-memory/`.
- [ ] Device test: E4B and E2B load from the pipeline on the S23 with 3.2 GB available, the killed-load marker after a real kill, the final message after 5 attempts.
- [ ] Device test: diagram quality of E2B and E4B on hand-drawn sketches (unproven), speed and memory of switching models.
Step 4:
- [ ] Compare cloud and on-device output on the fixture set and write down the findings.
- [ ] Embeddings on device.
- [ ] Pin Hugging Face revisions and fill in sizes and hashes in the catalogue after the first device download.

## M7 Hardening for a second user
- [ ] Full library export and per-capture delete. (R9)
- Backup plan in `docs/backup-design.md` (options compared, recommendation: system file picker first, Drive REST only if needed).
  - [x] PR 1 backup: full backup ZIP (database, media, PDF data, safe settings, manifest) to a chosen folder with progress, cancel, read-back verification and a 7 day reminder. Built, device test pending (R9.4, R9.5, R9.9, R9.10). Screenshots in `docs/pr-screenshots/backup-restore/`.
  - [x] PR 1 restore: from the folder or a picked ZIP, whole-ZIP check, newer schema refused, confirmation with counts, staged swap with rollback, restart button. Built, device test pending (R9.6 to R9.8).
  - [ ] PR 2: readable export (Markdown, media, JSON index) and share sheet. (R9.2)
  - [ ] PR 3: scheduled backup to a chosen folder with WorkManager, optional passphrase encryption.
  - [ ] Only if needed: incremental backup by content hash, Drive REST API (needs a stable signing key).
- [ ] Test on your partner's phone.
- [ ] Decide on commercial path: backend proxy, accounts, sync, billing, store listing.

## M8 Modules: PDF forms
Step 1: module framework and empty PDF screen (built, device test pending: only JVM tests and Robolectric screenshots ran, nothing on a phone). (R10)
- [x] Module registry, enabled flags in Settings, pure visibility and selection rules with JVM tests.
- [x] Settings > Modules with a switch per module, English and French, checked at font scale 1.3 and 360 dp. Screenshots in `docs/pr-screenshots/modules/`.
- [x] Bottom bar (Notes, PDF) only when a module is enabled and only on top-level screens, state kept per tab, back to Notes.
- [x] Empty PDF screen.
- [ ] Device test: bar insets with gesture and 3-button navigation, rotation, process death, back behaviour, TalkBack.
Step 2: open, fill, save and share (branch feat/pdf-forms-fill; built, device test pending: JVM tests and Robolectric screenshots only, nothing ran on a phone or emulator). Screenshots in `docs/pr-screenshots/pdf-forms/`.
- [x] Open a PDF from the picker or the share sheet, stored in app-private no-backup storage, list with thumbnail, date, pages and Filled/Original state, delete one.
- [x] Fill: text, date (dd/MM/yyyy), tick and cross on any PDF, with move, resize, undo and redo, saved to `overlay.json` after each change.
- [x] Fill AcroForm fields (text, checkbox, radio, combo box, list box) with the platform `PdfRenderer` on Android 15 or Android 14 with extension 13. XFA and older builds get a message and the flat tools.
- [x] Save a copy (`filled.pdf`, original untouched), share, save as.
- [x] Ask Notes or Forms when a single PDF is shared and the module is on.
- [x] Delete all PDF module data from Settings > Modules with the size shown, and the privacy statement.
- [x] PDF editor navigation (part 1 of pdf-editor-ux): one-finger scroll, pinch zoom and pan, double tap, page indicator, previous and next, slider, zoom and position kept through rotation and process death, tool returns to Move, 48 dp hit areas, nudge buttons, 9 pt default text. Device test pending: gestures, fling, pinch feel, rotation.
- [ ] Device test: opening real PDFs (password, scans, rotated pages, large files), AcroForm editing and `FormEditRecord` arguments, checkbox state, saved file opens in other apps, flatten size and quality at 150 dpi, share sheet, Save as, shared PDF while the app is closed, TalkBack, rotation and process death in the editor.
- [ ] Use page annotations (extension 18) so text stays selectable. Not done, see `docs/decisions.md`.
Later steps (not in this PR):
- [x] Freehand pen (part 4 of pdf-editor-ux): Stylo tool with widths, colours, eraser, undo, strokes in `overlay.json`, drawn in the saved copy; transforms, serialization, export wiring and the viewer gesture handler (one finger, two fingers, pen, quick second touch, cancellation) are tested with Robolectric touch input. Device test pending: real drawing feel, two-finger scroll and zoom while armed, rendering of the saved PDF.
- [x] Signature pad and signature placement (pdf-editor-ux part 3; device test pending: real finger drawing, pinch and handle feel, and the look of the saved PDF).
- [x] Voice filling of forms (R13; device test pending: JVM tests and Robolectric screenshots only). Fill target extraction from AcroForm fields and the text layer, a dictate tool, the form filling step (on-device by default, cloud only by choice), review sheet with quotes and "À vérifier", apply. Screenshots in `docs/pr-screenshots/pdf-voice-fill/`. The accuracy of a 2B on-device model for this is unproven, so the review sheet is the safety net.
- [ ] Device test of voice filling: the real text layer (granularity, bounds, coordinate space, rotated pages), AcroForm writes, microphone and permission, model accuracy on real forms, memory and time on the device, cloud provider run, a scanned PDF, the placement of flat texts on real forms.
- [x] "My details" profile used to fill forms (R14; device test pending: Keystore, biometric prompt and FLAG_SECURE were not run on a phone). Encrypted file outside backups, people and sections editor, optional lock, "Remplir avec mes informations" with "Pour qui ?", deterministic matcher, review with sources, swap parents and complete by voice (a conflict between a saved and a spoken value shows both, saved selected). Screenshots in `docs/pr-screenshots/form-profile/`.
- [ ] Device test of "My details": Keystore encryption across reboots, biometric and device code prompt, lock window, FLAG_SECURE in screenshots and recent apps, matching on real school and administrative forms.

## On-device long input (fix/ondevice-long-input)
Built, device test pending: only JVM tests and Robolectric screenshots ran. (R3.9 to R3.12)
- [x] Salvage of cut-off or sloppy structuring JSON, truncated-card note.
- [x] Retry with a brief prompt and less input, constrained JSON on the retry, diagnostics with a Technical details disclosure and Copy.
- [x] Token budget, condensing of long documents, hard maximum, PDF page limit setting. Screenshots in `docs/pr-screenshots/ondevice-long-input/`.
- [ ] Device test: a long PDF end to end, token estimate against real counts, constrained decoding on the retry (crash or hang), speed of condensing.

## Progress and Stop (fix/polish-progress-stop)
Built, device test pending: only JVM tests and Robolectric screenshots ran. (R3.13, R3.14) Screenshots in `docs/pr-screenshots/polish/`.
- [x] Step text and phone/cloud in the PROCESSING row, Stop button, Stopped error with Retry and Delete.
- [ ] Device test: Stop during a long PDF and a long recording, engine memory freed, Retry resumes.

## Polish (fix/polish-progress-stop)
Built, device test pending: only JVM tests and Robolectric screenshots ran. (R3.15 to R3.17) Screenshots in `docs/pr-screenshots/polish/`.
- [x] Card notes without Markdown emphasis, thumbnails not cropped (source files and composer).
- [x] Settings image-reading readiness checks for a vision model, image reading saved in one transaction, diagram reply logged under `OnDeviceImageReader`, PDF pages kept when one page fails, retry failure logged, no "No diagram could be built" on a near-empty non-diagram photo.
- [ ] Device test: a PDF with an unreadable page, a wide drawing thumbnail at large font scale.

## Providers and models (feat/providers-screen)
Built, device test pending: only JVM tests and Robolectric screenshots ran. (R12) Screenshots in `docs/pr-screenshots/providers/`.
- [x] OpenRouter provider: structuring, image reading and chunked WAV speech, key, `data_collection` setting.
- [x] Providers and models screen: keys with a test, provider and model per step, recommended models, custom id, warnings.
- [x] OpenRouter model browser with search, prices and an offline cache.
- [x] Docs: requirements R12, design, decisions (provider matrix, Bedrock dropped, recommendations and costs).
- [ ] Device test: a real key per provider, the key test with a bad key and offline, one capture per provider, OpenRouter speech on a recording over 5 minutes, the browser offline and with "on-device only" on, a model with no endpoint under `deny`.

## Expenses (M9, feat/expenses-module)
Built, device test pending: only JVM tests and Robolectric screenshots ran. (R15) Screenshots in `docs/pr-screenshots/expenses/`.
- [x] Module switch, Room v6 with migration, text parser (English and French), categories, budgets, alerts (banner and notification).
- [x] Overview charts: category donut, budget bars, daily line, six month bars, top items.
- [x] Voice entry through the system recogniser behind an interface, with an editable preview.
- [x] Receipt images: attach, thumbnail, full screen, delete with the expense, included in backup and restore.
- [x] Barcode scan with the Google code scanner behind an interface, remembered items, no network lookup.
- [x] Docs: README, requirements R15, design.
- [x] Receipt reading (R15.11): `ReceiptAnalyser` with the image reader of the providers settings, `ReceiptTextParser` with tests, automatic after attach plus a button, per-failure messages.
- [x] Fixes (R15.12, R15.13): Stop delivers the phrase, language and fallback for the speech recogniser, error mapping, discard confirmation and drag protection on the sheet, receipt files younger than 24 hours survive the cleanup.
- [x] Background receipt reading (R15.15): `pending_receipt` table (Room v7), `ReceiptAnalysisWorker` and scheduler, notification on ready or failed, "Receipts to check" list with Open, Try again and Discard, sweep protection, tests. Device test pending.
- [x] Editable categories (R15.16): Water removed from the defaults, Categories screen next to Budgets (add, rename, remove with confirmation), archive instead of delete so history keeps labels, Room v8 migration (Water archived), parsers on the active categories, restore of v7 backups (quick_check fix), tests. Device test pending.
- [x] PDF and text receipts (R15.17): kind by extension (no schema change), file picker, text files and text-layer PDFs parsed on the phone, scanned PDFs rendered (3 pages, 1600 px) to the image reading step, limits (14 MB, 5 text pages, 200 KB text), new error messages EN and FR, thumbnail, viewer and open with another app, tests. Device test pending.
- [ ] Device test of editable categories: update an install that has Water expenses (they still show "Eau" in French), add, rename and remove categories, a budget on a removed category is gone, the add sheet and the parsers with a custom label, backup then restore.
- [x] Receipt line items (R15.18 to R15.20): paid total fix, `receipt_line` tables (Room v9), editable lines with a live sum check, AI reading through the Answering step with retry and fallback to the offline parser, tests with fakes and the Intermarche fixture.
- [ ] Device test of receipt line items: a real supermarket PDF with a cloud and an on-device model, the warning when lines do not add up, "on-device only" with a cloud choice (offline lines stay).
- [x] Product inventory (R15.21): product identity and migration 9 to 10, SQL aggregation, forecast, Products screen with detail sheet, statistics and forecast charts, strings EN and FR, tests (ChartData, InventoryState, forecast, Robolectric empty month).
- [ ] Device test of the product inventory: a few receipts over two or three months, the list, rename, merge (then a new receipt with the merged name), category change, the charts and TalkBack descriptions, an empty month, the forecast badges and the overall budget note, backup then restore, French UI.
- [ ] Device test of PDF and text receipts: a text-layer PDF (Android 15 or newer) and the same on Android 14 (falls back to a scan), a scanned PDF with the on-device and a cloud image step, a UTF-8 and a Latin-1 text file, a password PDF, a damaged PDF, a file over 14 MB, `PdfRenderer` first page in the thumbnail and viewer, "Open with another app", backup then restore with a PDF and a text receipt, French UI.
- [ ] Device test of background reading: attach a receipt, leave the app at once and wait for the notification; tap it (app closed and open); a failed reading and Try again; the foreground service on Android 14; kill the app during a reading and restart; POST_NOTIFICATIONS refused (the list still shows the receipt); French UI.
- [ ] Device test of the fixes (Galaxy S23, French UI): Speak with the microphone permission granted, refused once and refused for good; Stop after a phrase; French with and without the on-device language pack; a receipt photo read with a Gemini key, with no key, with "on-device only" on and with an on-device image model; the sheet kept after the camera app returns (also with "Don't keep activities" on) and after a swipe down; the date shown on the day of the test.
- [ ] Device test: camera and photo picker for receipts, the microphone permission and the recogniser (on-device and fallback screen) in English and French, the Google code scanner (first use downloads the module through Play services; EAN-13, QR), the budget notification and the POST_NOTIFICATIONS prompt, the date picker and bottom sheet, backup then restore on another phone with receipts, TalkBack on the charts and the add sheet.

## Learn module (M10, docs/learn-module-spec)
Specified in `docs/learn.md`. Requirements R21 to R51 in `docs/requirements.md`. Nothing is built. All steps are not started, and every step is "device test pending". Screenshots for step N go in `docs/pr-screenshots/learn/<step>/`, and every step adds its EN and FR strings (R51).

- [ ] Step 1, module shell and scheduler (`docs/pr-screenshots/learn/step1-shell/`).
  - Goal: the module switch, learner profiles, Learn settings and an empty database, plus the FSRS-6 port.
  - Requirements: R21, R22, R23, R25, R26, R27, R28, R29, R51.
  - Build: module entry in `AppModules.kt`, tab, share target choice, `LearnDatabase` with `learner_profile` and `learn_settings`, profile picker, settings screen with per-step providers, the three-value on-device setting and its dialogs, FSRS-6 Kotlin code, licence notice entries.
  - JVM tests: FSRS-6 against py-fsrs reference values, precedence of the module privacy value over the global switch (all 3 values, both global states), defaults per adult and child, delete-all leaves `IdeasDatabase` unchanged, schema export.
  - Device test pending.
- [ ] Step 2, cards and review sessions (`docs/pr-screenshots/learn/step2-review/`).
  - Goal: a flat list of skills with cards, review sessions and XP.
  - Requirements: R30, R33, R51.
  - Build: `skill`, `card`, `review_state`, `review_log`, `xp_event` tables, session builder with daily caps, active-recall screen with confidence rating, XP and streak rules, break prompt.
  - JVM tests: session caps, due ordering, confidence calibration note, XP weighting and diminishing repeats, streak with and without a freeze, mastery unlock.
  - Device test pending.
- [ ] Step 3, skill detail screen (`docs/pr-screenshots/learn/step3-detail/`).
  - Goal: the detail screen with Contents, Quizzes, XP and Summary.
  - Requirements: R34, R51.
  - Build: the screen from learn.md section 2, item states, review and quiz buttons, quiz nudge, source and licence lines (empty until step 4).
  - JVM tests: item state derivation, due count, nudge rule, state survives rotation.
  - Device test pending.
- [ ] Step 4, ingestion (`docs/pr-screenshots/learn/step4-ingestion/`).
  - Goal: turn a PDF, image, text or URL into reviewed cards, with licences and attribution.
  - Requirements: R38, R39, R40, R51.
  - Build: share target, picker, camera, URL fetch with robots.txt, cleaning and splitting, preview step, generation with citations, review screen, `source` table with licence fields, attribution on the card detail.
  - JVM tests: splitting by heading, robots.txt handling, child profile blocks URL, pending cards stay out of sessions, unknown licence blocks export, flags for OCW and OpenStax, fake providers for generation failure and retry.
  - Device test pending.
- [ ] Step 5, wheel and domain map (`docs/pr-screenshots/learn/step5-navigation/`).
  - Goal: navigate the tree with the wheel, then the domain map.
  - Requirements: R35, R36, R51.
  - Build: wheel with sectors, fill levels, decay ring, outer rings, re-centering, breadcrumb and back gesture, then the domain map on Compose Canvas with perspective, parallax and fly-in, search and "jump to skill".
  - JVM tests: sunburst layout maths, hit testing, projection and depth scaling, navigation state restore, a 200-node layout test.
  - Decision gate: run the acceptance check of learn.md section 2 (smooth scrolling and rotation with 200 nodes on a Galaxy S23). If it passes, keep Compose Canvas. If it fails, open a new task for Filament or SceneView. The tree data and navigation state stay the same.
  - Device test pending.
- [ ] Step 6, interleaving and learning aids (`docs/pr-screenshots/learn/step6-sessions/`).
  - Goal: richer sessions.
  - Requirements: R31, R32, R44, R45, R46, R51.
  - Build: interleaving mix of 2 to 4 sibling skills, four difficulty levels with unlock rules, teach-back, the "I don't get this" button, "hard first", session counter, optional shutdown reminder.
  - JVM tests: mix size and fewer-sibling case, level unlock, hard-first order, flag clearing after two correct answers, grading step with a fake provider.
  - Device test pending.
- [ ] Step 7, curriculum, languages, PIN and backup (`docs/pr-screenshots/learn/step7-curriculum/`).
  - Goal: curriculum provided by the user or tutor (no assumed curriculum), scaffolding, translation, the parent PIN and backup.
  - Requirements: R24, R41, R42, R43, R50, R51, R52.
  - Build: pack loader and the bundled French pack JSON as an indicative example, import of a user or tutor pack, proposal of a tree from a document with approval and editing, a Curriculum screen per profile (import, propose, start empty, copy the example), field language and side-by-side translation review, parent PIN and biometric prompt, backup and restore of `LearnDatabase`.
  - JVM tests: pack validation (missing prerequisite, cycle), second sample pack loads with no code change, importer (invalid cases, size limit, id collision, delete), scaffolder with a fake provider (retry, privacy value), editor (cycle check, undo and redo, export round trip), translation accept and reject, only accepted translations in sessions, PIN hash and lockout, backup round trip with row counts.
  - Device test pending.
- [ ] Step 8, badges, challenges and polish (`docs/pr-screenshots/learn/step8-polish/`).
  - Goal: badges, boss quizzes, the daily log, the family challenge, the accessible list view and polish.
  - Requirements: R37, R47, R48, R49, R51.
  - Build: `badge` table and rules, boss quizzes, daily learning log, family challenge, list view of the map and wheel, reduced-motion setting, text descriptions. Decide here whether to move to real 3D.
  - JVM tests: badge rules, boss quiz unlock, log never passed to a provider, challenge with a child needs the PIN, list view has the same nodes as the tree.
  - Device test pending (including TalkBack).

## To-dos and notes (feat/todo-notes-calendar)
Built, device test pending.
- [x] Step 1 (R16): card kind (Idea, To-do, Note), checklist tasks with due dates, event dates, Room v11 with migration 10 to 11, kind selector in the composer and on the card, manual checklist UI, kind badge and progress in the library, search, merge and undo, backup of a v9 file, EN and FR strings, tests and screenshots in `docs/pr-screenshots/todo-notes/`.
- [ ] Device test: choose To-do in the composer with a voice note and with a photo, set the card status to Kept, add, tick, edit, reorder (also with TalkBack) and delete items, set a due date with and without a time (12 and 24 hour clocks), a late item in red, the event date row, change the kind on a card, update an install with existing cards (all stay Ideas), merge two cards with items and undo, search for an item text, backup then restore on another phone, French UI and font size 1.3.
- [x] Step 2 (R17): AI structuring for To-do and Note captures: prompts `structure.v3`, `structure-ondevice.v3`, `structure-ondevice-retry.v2`, schema with tasks and event, tolerant parser, `DateResolver` (ISO then English and French phrases, capture time and phone zone), pipeline wiring, fallback to a plain card, "Suggested by AI" line, EN and FR strings, tests. Ideas keep the v2 prompts.
- [ ] Device test (step 2): with a real Gemini, OpenAI and OpenRouter key, record "buy milk tomorrow and call the dentist next Tuesday at 3pm" as a To-do and as a Note, in English and in French, and check the tasks, dates and event; try a voice note with no task; try a photo of a handwritten list; with an on-device model (Gemma 2B) check how often tasks and dates are right and that a bad reply still gives a card; with "Privacy: on-device only" on, check that nothing is sent; change the phone time zone and capture near midnight.
- [x] Step 3 (R18): "Add to calendar" with the system insert intent (no calendar permission, snackbar when no calendar app), library chips All, Ideas, To-dos, Notes and Due soon, EN and FR strings, tests, screenshots in `docs/pr-screenshots/todo-notes/`.
- [ ] Device test (step 3): the calendar app opens prefilled from a timed task, a day-only task and a card event (also all-day with an end date); save and cancel there; a phone with no calendar app shows the snackbar; the calendar button is readable with TalkBack; the filters with a few kept and archived cards, after a rotation, and Due soon with a late task.

- [x] Step 4 (R19): reminders for task due dates with WorkManager (inexact, no exact-alarm permission), planner, worker with re-check, notifier, notification permission hint, tap opens the card, reschedule on every change, reconcile at app start, EN and FR strings, tests, screenshots `reminders-permission-off` and `reminders-inbox-hint`.
- [ ] Device test (step 4): a reminder arrives for a timed task and for a date-only task (09:00); delivery in Doze and with battery saver (late is expected); after a reboot; after a force stop (WorkManager work is cancelled until the app is opened again, then it is planned again); with the notification permission denied (hint and settings button) and then allowed; tapping the notification opens the card, also with the app closed and open; completing or deleting the task removes the notification; Samsung and other vendor battery optimisation; French UI.

- [x] Step 5 (R20): archived and completed cards hidden by default in the library (with "N hidden" and an "Archived and completed" chip) and in search (same chip), derived completion, Ask and reminders unchanged, EN and FR strings, tests, screenshots in `docs/pr-screenshots/hide-archived-completed/`.
- [ ] Device test (step 5): tick the last open task of a to-do and see it leave the home list and the hint count rise; untick it and see it return; archive a card; the chip shows both with their labels and survives a rotation; search with and without the chip, with the Archived and Kept status chips; Ask my ideas still cites an archived card; a related suggestion never shows a hidden card; French UI and font size 1.3.

### Not verified without a device (whole to-do and notes work)
- Notification delivery, timing, Doze, reboot, force stop, vendor battery limits, permission prompt and settings screen.
- The calendar app hand-off and the no-calendar-app message.
- Wiring with no test that fails if removed: the `reconcileSafely()` call in `IdeasApp.onCreate` and the manifest entry of `ClockChangeReceiver` (the function, the action filter and the re-plan after a zone change are tested), `MainActivity` handling of `EXTRA_CARD_ID` and `MainScreen` `openCardId`, `CardDetailViewModel.setKind` and `setEvent`, and the `ChecklistActions` bindings. `TaskReminderWorkerTest` checks the intent extra only.
- A reminder that fires while notifications are denied is dropped and not recovered when the permission is granted later (R19.4).
- Date and time picker dialogs, the inline edit flow, TalkBack, 12 and 24 hour clocks.
- Real Gemini, OpenAI and OpenRouter calls with the v3 prompts, and the accuracy of an on-device 2B model on tasks and dates.
- Hiding archived and completed cards (R20): the screens, rotation and TalkBack on the new chips, and real Ask answers that cite hidden cards.
- An upgrade of a real v9 install and a restore on another phone.

- [x] Receipt import and linking: share target, payment and store reading, link proposals, screens (Receipts to link, linked receipt details), `docs/receipt-import.md`. Screenshots in `docs/pr-screenshots/receipt-import-linking/`. Device test pending: Intermarche share, large PDFs.

## Open questions
1. Is a Markdown spec enough for "prototype" in v1 (A1)? Assumed yes until told otherwise.
2. Which Android version does the Pixel 8 run? Assumed 14 or newer.
3. Which earbuds will be used first? See `decisions.md`.

- [x] PDF editor layout (part 2 of pdf-editor-ux): slim top bar with icons and overflow menu, tool strip and landscape rail, floating item bar, snackbars, full screen toggle, layout classes with tests. Screenshots in `docs/pr-screenshots/pdf-editor-ux/`. Device test pending: rotation with a field dialog open, landscape on a Galaxy S23, TalkBack, insets.
