# Decisions

Recorded 2026-12-12. Prices and model names change often, so re-check before relying on them.

## Cloud AI provider

**Decision:** implement both Gemini and OpenAI behind the provider interfaces. Gemini is the default, OpenAI is selectable per capability.

Reasons:
- One Gemini request can take audio, images and long text together. That fits a capture made of a voice note plus a whiteboard photo.
- Speech-to-text quality is close between the two. One third-party phone-audio test put OpenAI's transcription models at 5.5% word error rate and Gemini's at 5.9% to 6.0% ([stork.ai](https://www.stork.ai/blog/speech-to-text-phone-audio-test-2026)). That gap is too small to decide on.
- Cost does not decide either. A 2026 price survey lists about $0.15 to $0.36 per hour of audio on the main speech APIs ([mixpeek](https://mixpeek.com/guides/how-much-does-it-cost-to-transcribe-an-hour-of-audio)). Thirty minutes of ideas a day costs well under $10 a month on any of them.
- Having both lets us compare outputs on real captures (the fixture set in M6) and switch without code changes.

Rules that follow:
- Model names are settings with defaults, never constants in code. The defaults live in `app/src/main/res/values/ai_defaults.xml`: Gemini `gemini-3.8-flash` for both steps, OpenAI `gpt-transcribe` for speech-to-text and `gpt-5.4-mini` for structuring. The user can edit them in Settings.
- OpenAI's official OpenAPI spec lists `whisper-1`, `gpt-4o-transcribe`, `gpt-4o-mini-transcribe` and `gpt-4o-transcribe-diarize` with a shutdown date of 2027-02-26. This confirms the earlier report from a secondary source ([orcarouter](https://www.orcarouter.ai/blog/gemini-transcribe-live-1-vs-gpt-transcribe)), so the OpenAI default is `gpt-transcribe`.
- Gemini is called through `generateContent`, not the newer Interactions API. Google calls `generateContent` legacy but fully supported. Its REST shape is stable and could be checked here against the SDK source. The call sits behind the provider interface, so it can be swapped later.
- API keys are entered by the user and stored in the Android Keystore. The repository is public: no key or secret is ever committed.

## Languages

- Two selectors, each Auto / English / French: **App language** (UI) and **Speech language** (transcription). They are separate because a French phone user may want to dictate English ideas.
- App language uses the platform per-app language API (`LocaleManager`), so it also shows in Android system settings. Auto clears the override and follows the device.
- Speech language is stored in `Settings` now and consumed by the transcription step in M2. Auto means the provider detects the language.

## Earbuds

The headset-button trigger depends on how Android routes the button, not on a particular brand, so **first test with the earbuds you already own** (see M1 in `tasks.md`). If you buy new ones, pick physical buttons, not touch panels: they work with sweat, wind and gloves.

| Option | Why | Caveat |
|---|---|---|
| Shokz OpenRun Pro 2 (open-ear) | You hear traffic on roads and trails. Reviewers rate it the safer always-aware pick ([rottenwifi](https://blog.rottenwifi.com/best-running-earbuds-for-secure-fits-open-ear-safety-and-budget-picks/)). | Open-ear microphones are weak in wind. M1 uses the phone microphone, so this does not matter yet. |
| Beats Powerbeats Pro 2 (sealed in-ear) | Ear hooks, physical controls, noise cancelling. Reviewers call it the best traditional running earbud for most runners ([rottenwifi](https://rottenwifi.com/15-best-bluetooth-earbuds-for-running-in-2026/)). | Blocks road noise, which matters for safety. Roughly $180 in one listing ([productbible](https://productbible.com/blog/best-earbuds-for-running)). |
| Soundcore Sport X20 (budget) | About $60 in the same listing. Enough to test the trigger. | Same listing, not tested by us. |

These come from review sites, not our own testing. We have not verified that any of them deliver the button event to a third-party app on a Galaxy S23 or a Pixel 8.

Two limits to plan around:
- **The phone microphone records in M1.** Put the phone where the microphone port is not covered (armband or belt, not a tight pocket). Using the earbuds' microphone is task M1b.
- **The button also controls music.** While a podcast or music app is playing, it may keep the button. If that happens, options are: pause music before recording, remap a gesture in the earbuds' own app if it allows, or use a watch button (Galaxy Watch for the S23, Pixel Watch for the Pixel 8) with a small Wear OS app later.

## Image reading (M3)

- **Same providers, new capability.** Image reading is a separate capability (`IMAGE_READING`) with its own mode, provider and model, defaulting to Cloud and Gemini like the others. Defaults are in `ai_defaults.xml`: Gemini `gemini-3.8-flash`, OpenAI `gpt-5.4-mini`. Nothing is sent unless it is set to Cloud (N4).
- **Mermaid as text.** Diagrams come back as Mermaid source, stored as a DIAGRAM extraction and shown as selectable text with a Copy button. No rendering library: it would add weight for something the user can paste elsewhere.
- **Mixed capture design.** A composer screen collects images and PDFs plus an optional voice note and saves them as one MIXED capture. It records with `VoiceRecorder` directly rather than `RecordingService`, which is built for background, headset-triggered sessions. The cost is that a draft is lost if the process dies before Save, and recording stops when the app leaves the foreground.
- **Shared text as a file.** Shared text is saved as a `MediaKind.TEXT` file so every capture keeps its original on disk, and it skips reading.
- **Size limits.** Import and the read call share one cap of 14 MB per file (`MediaFiles.MAX_IMPORT_BYTES`), which keeps the base64 request under the 20 MB inline limit. A larger file is refused at import.
- **HEIC only on Gemini.** The OpenAI reader refuses HEIC and HEIF with an `UnsupportedFile` error.
- **Photo Picker and document picker, not storage permissions.** The pickers and the share target hand over URIs, so the app needs no `READ_EXTERNAL_STORAGE` or `READ_MEDIA_*`. `CAMERA` is the only permission added, and the camera writes through a `FileProvider`.
- **Room v3 by AutoMigration.** Only the extraction unique index changed, so Room derives the migration. Enums are stored as strings.
- **Prompt versions.** `structure.v2.txt` is the default and `structure.v1.txt` stays for old cards. `read-image.v1.txt` is new.

## Mermaid viewer (M3)

- **Bundled mermaid.js 12.4.1, MIT.** From npm (latest stable), file `dist/mermaid.min.js`, SHA-256 `9b5293fd4b93ee841010d1089147c585d2a29a7f9605070d2a0d8d3c32f90820`. Licence text in `assets/licenses/mermaid-LICENSE.txt` (SHA-256 `ec9fb67dcb25eccc416ed56e1aab819222c805a2a4bfe4cb19e7556bf2ffde80`). It supersedes the earlier "no rendering library" decision, because the user asked for a viewer. Never loaded from a CDN.
- **androidx.webkit 1.18.0** (latest stable; 1.19.0-alpha03 rejected as unstable) for `WebViewAssetLoader`.
- **APK size cost.** Debug 45,195,951 to 47,422,020 bytes (+2.2 MB).
- **Fence duplicate: option (b), strip at display time.** The body would otherwise show the same code twice. Rendering fences inside the body (option a) needs a Markdown renderer for one feature. Stripping is a pure function, applied only when a DIAGRAM extraction is shown, and `body_md` is never modified (user edit rules in `CardReconcile` stay intact).
- **CSP keeps `'unsafe-eval'`.** A search of the bundle found no `eval(` and no `new Function`, only 25 `Function("return this")` calls, the usual lodash global lookup. These are normally skipped because `self` exists in a WebView, but that cannot be confirmed without running it. With no emulator here, the directive stays. Try removing it on a device and check that diagrams still draw.
- **Zoom** uses the WebView's built-in pinch-zoom and pan.
- **Not verified:** actual rendering, zoom, the error path (device test pending).

## In-app drawing (M3)

- **Jetpack Ink 1.0.0.** Official AndroidX library with low-latency stroke input, brushes and a stroke renderer, stable since its 1.0.0 release. Used: `ink-authoring-compose`, `ink-rendering`, `ink-strokes`, `ink-brush`, `ink-geometry`, `ink-storage`.
- **Alternatives.**
  - Plain Compose `Canvas` with our own path smoothing: no dependency, but no wet-stroke low-latency rendering and more code to get right. Not chosen.
  - Third-party drawing libraries: rejected, the project only uses legitimate, well-known, stable libraries.
  - Ink 1.1.0-alpha13: rejected as unstable.
- **Own `.ink` container.** `ink-storage` only encodes stroke input batches and brush families, not whole strokes, so strokes are saved in `draw/StrokeRecords.kt` and the brush is rebuilt from stock brushes. Stored next to the PNG, so there is no Room schema change and no migration.
- **Text in the same `.ink` file, as a trailing section.** One file keeps strokes and text saved and deleted together, and old files and old readers are unaffected (no Room change, no migration). A separate sidecar would need its own cleanup and could get out of sync. Text is drawn with `android.graphics` because Ink has no text primitive; the export measures width with `Paint.measureText` (so wide glyphs are not cropped), while hit testing uses a per-character estimate that counts CJK and similar characters as one em, which keeps it pure and JVM-testable. Rejected: a third-party text library.
- **Edit reprocesses the card, never overwrites user edits.** See "Editing a saved drawing" in `design.md`.
- **APK size cost.** Debug 38,131,432 to 46,985,813 bytes (+8.9 MB). Release, unsigned and unminified, 28,824,184 to 36,053,673 bytes (+7.2 MB). Ink alone was +6.8 MB debug. Both include all ABIs. Minification and ABI splits are not set up.
- **Untested natively.** Ink's native library does not load on the host JVM, so the canvas has only been compiled, not run (device test pending).

## On-device model manager (M6 step 1)

- **Runtime: LiteRT-LM 0.20.1** (`com.google.ai.edge.litertlm:litertlm-android`, Google Maven). It is Google's official runtime for Gemma on Android, but it is a 0.x release, which goes against the rule to use only well-known stable libraries. Accepted for step 1 because it is the official route and the app only calls it from the benchmark. Revisit when a 1.0 appears. The real engine cannot load its native libraries under Robolectric, so it is untested on the JVM. The benchmark maths is tested with a fake engine. Device test pending.
- **whisper.cpp (MIT)** has no Maven AAR, so it needs the NDK and CMake. Its benchmark is deferred to step 2. Its models (tiny, base, small) are already listed and downloadable.
- **Catalogue in `assets/models/catalogue.json`.** A data file lets models be added or corrected without code changes, and a test validates it. Values come from the google-ai-edge/gallery allowlist (file names, approximate sizes) and the whisper.cpp model list.
- **Licences.**
  - Gemma 4 E2B and E4B: shown as "See the model page". The Gemma 4 terms were not re-verified.
  - Gemma 3n E2B: Gemma Terms of Use. The repository is gated, so a Hugging Face token and licence acceptance on the site are needed.
  - Whisper tiny, base, small (ggml): MIT.
- **Sizes, hashes and revisions are unknown.** huggingface.co is unreachable from the sandbox (HTTP 403), so none could be checked. The sizes in the catalogue are approximate. Size and SHA-256 are taken at download time from `Content-Length` and the `X-Linked-Etag` header, and a mismatch is refused. Revisions are NOT pinned yet (the URLs use `main`). The download now fails closed: with no catalogue hash and no valid `X-Linked-Etag` the download stops before the first body byte (an existing partial file is kept) and the screen says no checksum was available. Local file errors (disk full, failed move) fail at once as a storage error instead of retrying as network errors. The token is never sent on a redirect from https to http. The maintainer should pin them and fill in the hashes after the first device download.
- **ABI filter arm64-v8a.** The LiteRT-LM AAR ships arm64-v8a and x86_64 only. Keeping arm64 only, since there is no x86 target device. Debug APK size: 47,488,400 B before, 106,541,269 B with all ABIs, 71,438,024 B with arm64 only (+24 MB).
- **Fragment 1.9.1 pin.** LiteRT-LM brings Fragment 1.1.0 onto the classpath, which fails lint (`InvalidFragmentVersionForActivityResult`). androidx.fragment is pinned to 1.9.1.
- **Privacy switch.** Downloading is the only network use of this feature and sends no user content, so "Privacy: on-device only" does not block downloads. A blocked download would make on-device mode unusable.
- **Benchmark in a foreground service** of type `specialUse`, so the screen can be turned off during a long model load.
- **Storage** in `noBackupFilesDir/models`: private and excluded from backup.
- **Not verified:** the downloads, the hash check against real files, the benchmark, and the UI on a device. No emulator was available.

- **Known limits of the model manager (not verifiable here).** A GPU engine that loads and then fails in `generate` is not retried on CPU: whether LiteRT-LM compiles lazily on first inference needs a device check. The worker, view model and benchmark service have no unit tests (they need Android components); the https to http downgrade rule is tested as a pure function, not over TLS.
- **Known limit: delete during a download.** `cancelUniqueWork` is asynchronous, so a worker that hits the removed folder before cancellation arrives can still end as a storage error. Not verified on a device (none available); WorkManager may ignore the late result of work it already marked cancelled.

## On-device speech-to-text (M6 step 2)

- **Gemma audio instead of Whisper first.** Gemma 4 E2B takes audio input in LiteRT-LM, which is already a dependency and runs the benchmark, so no NDK, CMake or whisper.cpp build is needed (none is available here). Evidence from google-ai-edge/gallery: `MAX_AUDIO_CLIP_DURATION_SEC = 30`, audio sent as `Content.AudioBytes` of a WAV with PCM16 mono 16 kHz samples (`genByteArrayForWav`), `audioBackend` CPU in the engine config, and `model_allowlists/1_0_25.json` lists Gemma-4-E2B-it with `llmSupportAudio: true` and `minDeviceMemoryInGb: 8`. Whisper was kept as a fallback at first and dropped in step 3 (see below).
- **Chunking.** Clips of 28 s with 1 s overlap, cut at the quietest point near the limit, 2 s under the 30 s limit for safety. The overlap is removed when joining by matching repeated words. Silent clips are skipped.
- **Prompt.** `prompts/transcribe-ondevice.v1.txt`, with the language from the Settings language choice ("auto" lets the model detect it).
- **No cloud fallback.** A missing model, low memory or a busy model never sends audio to a cloud provider. Low memory and a busy model are retryable.
- **Word error rate is relative.** The test screen compares with the cloud transcript, which has its own errors. It is labelled as difference from the cloud transcript, not accuracy.
- **Gemma terms not re-checked.** The Gemma 4 licence text was not re-verified for this feature (see the licence note above).
- **Not verified on a device:** the real audio limit of Gemma 4 E2B, accuracy, speed, memory headroom (the 256 MiB margin was a guess, replaced in "On-device memory check"), MediaCodec decoding of real recordings, expedited and foreground behaviour. No emulator, no model download (huggingface.co blocked) and no LiteRT-LM natives on the JVM.
- **Queued work keeps its old constraints (fixed in step 3).** Settings changes and finished model downloads now re-enqueue pending captures.

## Whisper removal and requeue (M6 step 3)

- **Whisper models are removed from the catalogue and the `whisper.cpp` runtime is gone.** Gemma audio is the only on-device speech path.
- **Legacy Whisper folders are cleaned automatically at app start** (`ModelStore.removeLegacyModels`), not listed as an "unknown model" with a Delete button. Only the ids `whisper-tiny`, `whisper-base` and `whisper-small` are deleted, so a folder from a newer catalogue is never touched. Reason: the files are unusable and large (up to 488 MB), and an extra screen state for them would only ever be seen once. "Delete all models" still clears any other leftover folder.
- **Download completion requeues waiting captures** through `CaptureRepository.enqueuePending`, the same path as app start. A requeue failure does not fail the download.
- **Test transcription picks a model** among installed audio-capable catalogue models (Gemma 4 E2B, E4B and Gemma 3n if installed) and lists each clip with its time range, text, repeated words dropped and join position.

### Why Whisper was dropped
Gemma 4 handles audio through the same LiteRT-LM engine that structuring and image reading need, so one model and one engine serve all three steps. Nothing in the app can run Whisper files: the whisper.cpp runtime was never built (no NDK or CMake), so the catalogue entries could be downloaded but not used.

## Speech measurements on a device (M6 step 3 evidence)
Measured by the maintainer on a Samsung Galaxy S23, Android 16, French, with the test transcription screen. This is the only on-device data so far. Structuring and image reading have not been run on a device.
- Benchmark, Gemma 4 E2B on GPU: load 17.7 s, 17.4 tokens/s, peak memory 2.2 GB, thermal status normal. Gemma 4 E4B: 9.1 tokens/s, peak 3.9 GB, phone slightly warm.
- 6.6 s clip: 3.5 s, real-time factor (RTF) 0.53.
- 18.4 s clip: 8.8 s, RTF 0.48, word error rate 6% relative to the cloud transcript.
- 88.2 s French clip (a description of a running-tracker app), 4 chunks: 32.9 s including model load, RTF 0.37, word error rate 20% relative to the cloud transcript.
- Errors cluster on technical or unusual words: "plat" for "lap", "Talend" for "tel endroit", "sur améliorer" for "m'améliorer", "n'analyser" for "d'analyser", "Séquence qui se passe" for "séquences qui se passent".
- One sentence about splitting a run came out garbled where the cloud has "au niveau de chaque split". It lies about 20 to 35 s into the clip, near the first chunk boundary at about 28 s. Whether the cause is the join of the overlapping chunks or the model is unknown. The per-chunk view of the test screen (text of each clip before the join, repeated words dropped, join position) exists to find out. Not yet investigated.
- The word error rate is relative to the cloud text, which has its own errors, so these numbers are agreement, not accuracy.

## On-device diagrams: two passes, validator, model choice
- **Why two passes.** One prompt asking a 2B model for JSON with text and Mermaid mixed made it fail at both. Reading text first is easy and gives the labels, then a Mermaid-only prompt with those labels is a narrower task. Pass B can also fail alone without losing the text.
- **Why a validator instead of trusting the model.** Small models emit fenced code, unquoted parentheses, unbalanced brackets or prose. A bad diagram breaks the viewer, so the app checks it, repairs quoting, retries once with the error, and otherwise stores nothing and says so in the Raw view.
- **Model choice.** E4B may read drawings better but is slower and uses more memory, so the default stays automatic and the user can choose any installed vision model. A missing chosen model falls back to automatic. The runtime already closes the old engine before loading another path, so only one model is in memory.
- **Gate on little text.** The diagram pass used to run only with at least two short lines from pass A, which hid it for whiteboard photos where the text pass returned one long line or nothing. It now also runs when page 1 has 120 characters or fewer, and logs why it ran or was skipped. A text-heavy page still skips it, to save a model call.
- **Relire keeps the old reading.** Two extra extraction kinds hold the reading set aside, so no schema change is needed (the kind is stored as text). Deleting at the start would lose both readings when the model is missing.
- **Not fixed: blank DIAGRAM row as failure marker.** A typed field would be cleaner but needs a Room migration; the convention is documented in `RoomPipelineStore` and covered by tests.
- **Not proven.** Diagram quality of a 2B model on hand-drawn sketches is unproven. In first tests the on-device model read text acceptably but did not create a Mermaid workflow. Gemini remains the reliable option for diagrams. Device test pending.

## On-device structuring and image reading (M6 step 3)
- **Model choice.** One installed Gemma model that takes text and images serves both steps; a model with audio is preferred. A missing model leaves the capture queued, never sent to the cloud.
- **Image limits found.** Google AI Edge Gallery resizes pictures to fit 1024 px and sends bytes. LiteRT-LM maps each picture to a fixed visual token budget (about 280 for Gemma 4 with 2520 patches and pooling 3, 256 for Gemma 3n), so larger images only add memory and decode time. Chosen: long edge 1024 px. PDFs: first 6 pages at 1024 px, with a note in the text for skipped pages. Structurer input was capped at 16000 characters and refused beyond it (replaced, see "On-device long input").
- **Engine.** CPU for text and audio, GPU for vision (Gallery requires GPU for Gemma 3n vision), `maxNumTokens` 8192. If vision fails to load the engine reloads without it and image reading fails with a clear error.
- **Parsing.** Small models wrap or bend JSON, so the draft and image parsers accept fences, surrounding text, unquoted keys, lists given as strings and nulls. The pipeline retries invalid output once, then fails.
- **Privacy switch.** With it on, a whole capture can finish on the device when all its steps are on-device. The old text said cards were not written while structuring was cloud-only.
- **Not verified on a device:** everything in this section (engine load with vision, output quality of the small models for cards and Mermaid, speed, memory with images, PDF handling). Tests use fake engines because LiteRT-LM natives do not load on the JVM.

## On-device long input and unreadable structuring output
- **Problem.** A PDF capture on a phone ended with "invalid JSON". The cause is not confirmed on a device. Likely candidates are a reply cut off by the token limit or malformed small-model JSON on a long input (a 16,000 character input at a pessimistic 3 characters per token already takes about 5300 of the 8192 tokens, plus prompt and reply), and the failure gave no clue which. The changes therefore repair, shorten, retry and report.
- **Condense instead of a larger window or a failure.** A larger window needs more memory, and the memory policy already refuses loads on this phone class. Failing on length makes a normal PDF unusable. Condensing in chunks keeps the window at 8192, costs a few extra model calls (slow, but only for long documents) and loses detail, which the card says and the Raw view compensates for. A hard maximum of 24,000 characters (6 pages of 4000) keeps the number of calls bounded.
- **Budget basis.** 8192 tokens minus 900 for the reply minus 500 margin minus the prompt, at 3 characters per token. The usual rule is 4 characters per token for English. 3 is safer for French and for OCR text with numbers and symbols. It is an estimate: no tokenizer is available outside the engine, and the real count is unmeasured on a device. If real replies still end at the limit, lower the ratio constant.
- **PDF page setting.** 1, 3 or 6 pages, because each page is a vision call and pages dominate the time. The default stays 6.
- **Salvage, then one more try.** A cut-off reply usually holds a usable title and body, so the on-device structurer keeps it with a visible note instead of failing. It first makes one more attempt with the brief prompt and constrained decoding, and keeps that card only if it is complete (it costs one more model call). Salvage applies to on-device only (`allowTruncated`): cloud structurers keep strict parsing, and a cut-off cloud reply is invalid output that the pipeline retries as before.
- **Review follow-ups.** Condensed notes are cached on the structurer for the same body and language, so a retry does not run every chunk again. Diagrams are built from the input and kept whole when the retry shortens text. The reader stores each page's full text, so the Raw view is complete. `OnDeviceStructurer` cuts document text beyond `HARD_MAX_CHARS` for structuring only, keeps the unread-pages line, and flags the card as truncated so the usual note shows. A failing retry of a truncated first card (any error but cancellation) keeps the repaired first card. The retry prompt no longer claims the first try was cut off. Constrained decoding is still unverified on a device: the fallback covers Kotlin exceptions, not a native crash or hang.
- **Constrained decoding.** LiteRT-LM 0.20.1 exposes `ResponseFormat.json(schema)` and `ConversationConfig(enableResponseFormat = true)` publicly (not `@ExperimentalApi`). It is used only on the retry, so a native problem cannot affect the first attempt. A Kotlin exception falls back to plain generation. A native crash or hang cannot be caught from Kotlin, and the feature has not run on a device, so it is unverified. If it crashes, remove the call in `LiteRtLmEngineFactory`. `ExperimentalFlags.enableConversationConstrainedDecoding` exists and is not set.
- **Diagnostics.** Sizes, estimated tokens, the attempt and 150 characters at both ends of the reply are shown in a disclosure with a Copy button so a user can report what happened. Logcat (`IdeasStructure`) gets sizes only. The head and tail can contain document text, so they are shown to the owner on screen and are not logged. Stored in `capture.error` with the existing `ERR:` scheme, no migration.
- **Not verified on a device:** real token counts against the estimate, the effect of prompts v2 and retry, constrained decoding, whether the model keeps the skipped-pages sentence, time of a condensed 6-page PDF.

## Modules and bottom bar (M8 step 1)
- **Bottom bar over drawer or top switch.** Two to three top-level destinations used often fit a bottom bar, one tap away, and Material 3 provides it. A drawer hides them. A top switch crowds the Notes app bar. The bar appears only once a module is enabled, so the default app is unchanged.
- **Compiled-in modules, toggled in Settings.** Google Play dynamic feature delivery needs Play distribution, and the app is sideloaded. Modules ship in the one APK and a switch shows or hides them. Large module assets such as models can be downloaded on demand through the AI models infrastructure.
- **Navigation: small custom state, no Navigation Compose.** The app already uses a sealed `Route` with no library. Per-tab back stacks are not needed: only Notes has depth, and the bar is hidden on deeper screens, so a tab switch can only happen at the top level. A saved tab id plus `SaveableStateProvider` per module keeps scroll state. Adding Navigation Compose would be a new dependency and a rewrite for no gain today. Revisit if a module gets its own deep stack that must survive tab switches.
- **Disabled means hidden, not deleted.** Data deletion will be an explicit separate action.
- **Not verified on a device:** insets with gesture and 3-button navigation, rotation and process death, back behaviour.

## On-device memory check
- **Problem.** A PDF capture failed with "Not enough free memory for the on-device model, will retry" on a Galaxy S23 (7.5 GB total, 3.2 GB available when idle) although Gemma 4 E2B and E4B both completed the in-app benchmark there (peak 2.2 GB and 3.9 GB). The rule was `availMem >= model file + 256 MiB`, so it wanted about 2.65 and 3.65 GB. `availMem` counts only free and trivially reclaimable memory, while Android evicts cached apps when a process asks for more, so it understates what a load can use. The benchmark skips the check, so the same model ran there and was refused in the pipeline.
- **New policy** (`OnDeviceMemoryPolicy`, shared by speech, structuring and image reading, because they load the same engine the same way). Need = peak memory of the last successful benchmark on this device, else the file size (close to both measurements). Rules in order: (1) no successful benchmark and `minRamGb` above total memory with the existing 0.8 tolerance: refused for good, not retryable; (2) the last load was started and never finished and available memory is still below the need: refused; (3) `ActivityManager.MemoryInfo.lowMemory`: refused, even for a benchmarked model; (4) available memory below half the need: refused. Otherwise it loads. A benchmark is the measurement, the catalogue hint is the estimate, and `availMem` is only a signal of real pressure.
- **Killed while loading.** A model that does not fit can get the process killed with no exception. `LoadMarker` (a SharedPreferences key written with `commit`) holds the file path while a load runs and is cleared when it ends, normally or by exception. If it is still set at the next attempt, the process died during that load, so the model is refused until available memory reaches its need. The mark is not cleared by the refusal, so retries do not loop into another kill. Closing apps and tapping Réessayer works once memory has grown. If memory is high enough and the load kills the app again, each attempt can still cost one kill: not solved.
- **Failure states.** Retryable failures leave the capture PROCESSING with no error text. WorkManager retries up to 5 times with exponential backoff (30 s start). After that the capture is FAILED and keeps the final text. Réessayer replaces the work, so the attempt count starts again. A phone too small for the model fails at once.
- **Final message.** No "will retry". It names the model, available and needed memory, says to close other apps and tap Réessayer, and when a smaller installed image model passes the policy, says to choose it in Settings → Image and PDF reading. The suggestion is about the image-reading choice, so it appears for any step that loads a vision model, even though structuring and speech still pick their model automatically.
- **Localised errors without a migration.** `capture.error` stays a string. App errors are stored as `ERR:<key>|<arg>|...` (`StoredError`) and the UI maps keys to string resources (English, French), falling back to the raw text for unknown keys and provider messages. A new column would need a Room migration and a schema export for no gain, and the prefix is readable in old rows and logs. Keys: `low_memory`, `low_memory_device`, `input_too_long`, `vision_unavailable`, `model_not_installed`, `busy`, `audio_decode`, `empty_transcript`, `empty_content`, `missing_media`, `missing_audio`, `unexpected`. Not translated: provider and cloud messages, `InvalidOutput` texts, file type and size messages from providers, "Recording was interrupted".
- **Not verified on a device.** Whether 0.5 of the need is the right floor, whether `lowMemory` is set early enough on this phone, that the marker survives a real kill (LiteRT-LM natives and a phone are needed), and that E4B loads from the pipeline with 3.2 GB available. The benchmark peak is the larger of native heap and PSS of the app process.

## PDF forms module (M8 step 2)
- **Platform PdfRenderer, no new dependency.** `androidx.pdf` is beta and brings its own viewer; PdfBox-Android is a large library (about 10 MB of classes) and would be the fallback if the platform cannot edit forms. The platform renderer already renders pages and, on API 35 or extension 13, edits AcroForm fields and writes the result. With no form support the flat tools still work, so nothing needs the fallback yet. Revisit if device testing shows `PdfRenderer` form editing is unreliable.
- **Files and JSON, not Room.** One folder per PDF holds everything, so delete is one recursive delete and no migration or schema export is needed. A Room table would add a version 4 and relations nobody uses.
- **Flatten instead of annotations.** SDK 37.1 `api-versions.xml` shows `PdfRenderer.Page.addPageAnnotation` and the `FreeTextAnnotation` and `StampAnnotation` classes need API 36.1 or extension 18, which a Galaxy S23 on Android 16 may not have. Checked with `javap` on the 37.1 jar: `FreeTextAnnotation` has bounds, text, text colour and background colour only, with no font size or family, so the saved text would not match the preview. `PdfPageTextObject` has a size but only the standard fonts (Courier, Helvetica, Times, Symbol), and whether accented French characters render and which coordinate space the objects use cannot be checked without a device. The flat items are therefore always drawn into a new `PdfDocument` over a page picture at 150 dpi. Trade-offs: the text of the original pages stops being selectable, the file is larger, quality is 150 dpi, and all pages are pictures even when only one was edited. The picture keeps accents and the preview exactly. `PdfApiGate.annotations` and its tests are kept for a later change that adds a vector path after device tests. Form-only saves keep the PDF as it is.
- **Share through a cache copy.** Only `cache/pdf-share` is exposed by the `FileProvider`, never the module storage, and the previous shared copy is removed before the next.
- **No question memory for shared PDFs.** Each shared PDF asks again, so a choice cannot silently send a document to the AI pipeline.
- **Not verified on a device:** everything in this section. No emulator was available, so `PdfRenderer` (rendering, `getFormWidgetInfos`, `applyEdit`, `write`), `PdfDocument` output, `FormEditRecord.Builder(type, page, widgetIndex)` argument order, that a checkbox reports `"true"` in `getTextValue()`, the share sheet, the file dialog and the share-target flow have never run. Robolectric does not implement `PdfRenderer` or write real PDFs, so tests use fakes and `PdfStructureCheck` only checks the markers. A text field inside a dialog could not be screenshotted (Compose never gets idle under Robolectric), so the field dialog screenshot shows a choice field.

## PDF editor navigation (pdf-editor-ux part 1)
- **One finger scrolls, tools are explicit.** A real school form on a phone showed that drags often failed to scroll because every drag was a candidate for moving an item or placing something. Now a one-finger drag scrolls unless it starts on the selected item (or its 48 dp hit area). Placing needs an armed tool, and a tool disarms after one placement so a stray tap later does not add items. A long press keeps a tool armed for forms with many ticks. Alternative rejected: a separate "hand" mode, which costs a tap each time and is what made one-handed use hard.
- **Vertical scroll stays with `LazyColumn`, zoom and horizontal pan are ours.** A fully custom scroller would lose the platform fling and accessibility scrolling. The gesture handler runs in the Initial pass so it can consume item drags and pinches before the list sees them, and leaves other drags alone.
- **Zoom and scroll are stored as page, fraction of the page, zoom and pan in viewer widths.** Pixels would be wrong after rotation. They live in the view model (rotation) and a `SavedStateHandle` (process death, a few primitives, no file needed). The factory takes creation extras instead of the old constructor-only factory. Not stored with the document: reopening a PDF starts at the top.
- **Double tap waits only when needed.** A tap with an armed tool or on an item acts at once. Only a tap on an empty page or a field waits one double-tap timeout, so zoom does not place items twice. With a tool armed, double tap does not zoom (pinch does).
- **Default text 9 pt, remembered size.** Printed labels are 7 to 8 pt. The last size chosen with Smaller or Larger is kept in preferences.
- **Not verified on a device:** real touch behavior (slop, fling, pinch feel, double tap timing, repeat speed of the nudge buttons), rendering at zoom 4x, memory with large pages, rotation and process death. Only the pure math has JVM tests.

## Backup options
- **Direction.** Start with the Storage Access Framework (system file and folder pickers), not the Drive REST API, Android Auto Backup or a sync app. No Cloud project, no OAuth, no new library, works for the partner, and a backup is a plain file that restores whatever the signing key. Drive REST would be bound to the signing certificate, which changes on every CI build until the keystore secrets exist. Auto Backup is believed to cap at about 25 MB, too small for recordings (unverified).
- **Evidence and gaps.** Full comparison, sources and phased plan in `docs/backup-design.md`, each claim marked verified or unverified. The spike has since run on the S23 with Drive (result in `docs/backup-design.md` and the section Backup and restore below); the experimental screen was removed.

## Backup and restore (M7 PR 1)
- **SAF on Google Drive, tested on the S23.** The system folder picker with Drive works: the app keeps access, lists the folder and writes and reads files. The root "Drive" cannot be selected (Android shows "Impossible d'utiliser ce dossier" and disables the button), so the user must create a folder in My Drive and pick it. The screen explains this. Details and numbers in `docs/backup-design.md`.
- **No cloud claim.** The spike speeds (about 55 MB/s write) are far above any upload speed, so Drive probably wrote to a local cache and uploads later. Whether the file reached Drive on the web is unconfirmed. The app says "written to the folder", never "saved to Drive", and the docs tell the user to check drive.google.com before uninstalling.
- **`.zip.part` then `renameDocument`.** A backup is written under a temporary name and renamed on success, so a crash never leaves a truncated file that looks like a valid backup. If the rename fails (a provider may not support it), the partial file is deleted and the backup is reported as failed. No fallback to writing the final name directly, for the same reason. Not tested on Drive: the rename behaviour is the main open device test.
- **Snapshot with `VACUUM INTO`.** Gives a consistent, compact copy of the database while the app is open, without stopping writers or copying the WAL files by hand. `wal_checkpoint` plus a file copy was rejected because writes could land between the checkpoint and the copy.
- **Restart by button after restore.** The Room database, settings and PDF store hold open handles in `AppContainer`, so rebuilding them in place is risky. After a restore the app closes Room and shows a screen with a Restart button that restarts the task and kills the process. A button is used because Android 12 and later restrict starting activities from the background, and the user then sees that the restore finished. If the swap failed after Room was closed, the same screen is shown.
- **Plain ZIP by default.** Readable, restorable with any tool and independent of the signing key. Not encrypted, and the screen says so. Passphrase encryption stays in PR 3.
- **Two-pass hashing, manifest first.** Pass one computes size and SHA-256 per file, pass two writes the ZIP with `manifest.json` as the first entry. A reader can then check compatibility and counts from the first entry only (used by the restore confirmation) without reading the whole archive.
- **Verification by streaming read, not central directory.** After writing, the file is read back sequentially and compared with the manifest. `ZipFile` needs random access, which a SAF stream may not offer. Restore copies the source to app-private storage first, then verifies it with `ZipFile`.
- **Worker, not service.** An expedited WorkManager worker with a dataSync foreground notification matches `ProcessingWorker` and the model downloads, reuses the existing manifest declaration and gives a unique-work guard against backup and restore overlapping. Expedited quota and the Cancel action are not tested on a device.

### Review follow-ups (backup and restore)
- **Fence by comparison, not by blocking.** Gating every capture, note and share entry point on a restore flag touches many screens. Instead the worker takes a `LibraryStamp` (size and time of the database, its WAL and every media and PDF file) after stopping processing work, and `RestoreApplier` compares it right before closing Room. A difference refuses the restore with `LIBRARY_CHANGED` and nothing is moved, so no capture ever lands in the safety folder. Trade-off: an unrelated write (a processing run finishing) also refuses the restore, and the user retries. The confirmation text asks the user not to capture or edit meanwhile. Not covered: a write in the milliseconds between the comparison and `closeDatabase`.
- **Interrupted swap is repaired at startup.** `RestoreApplier` writes a `swap-in-progress` marker listing every live to safety move before the first one and removes it when the swap ended (done, or rolled back completely). `AppContainer` calls `RestoreRecovery.recover` before Room opens: each live item is replaced by its safety item. A swap that finished but died before the marker was removed is also reverted, which is safe (consistent old library) and rare. Settings that were already applied stay as restored.
- **Startup recovery never stops the app.** `RestoreRecovery.recoverSafely` catches everything, logs only the exception class under the tag `IdeasRestore`, and returns `NOTHING_TO_DO`, `OK`, `ROLLED_BACK` or `FAILED_KEPT_SAFETY_COPY` (with the path and size of the safety copy). A marker that cannot be read or parsed (bad line, safety path outside `safety/`, a directory) is renamed to `restore.marker.broken-<time>`, so it cannot crash or loop every launch. Neither the new files nor the safety copy are deleted. The safety cleanup is skipped after a failure and while a broken marker exists, so the old library stays on the phone until the user clears it. The library screen shows a dismissible notice once, for a rollback and for a failure. A retry is automatic at the next start while the marker exists. Not covered: a broken marker is reported only once, and its safety copy is not deleted by the app. Recovery separates "absent" from "cannot tell": it reads files through `RecoveryFs` (nio, which throws `AccessDeniedException` where `File.exists()` would quietly say false). A missing safety item is skipped, but an access error on the marker, the safety folder or a move keeps the marker and the safety copy and reports `FAILED_KEPT_SAFETY_COPY`; the safety cleanup also keeps the copy when it cannot tell. Tests inject a failing `RecoveryFs`, so they do not depend on running as a non-root user.
- **Safety copy is temporary.** No screen restores from it, so it is deleted at the next app start (on a background thread), unless a marker shows an unrepaired swap. The texts say the copy is kept until the app has restarted. Restoring from a safety copy by hand was rejected: it needs a screen, and the previous library is still in the backup folder the user restored from. The space check still ignores an old safety folder, which is removed at the start now.
- **Unknown size from a provider.** `SafDocumentTree.children` reports 0 when the size column is null. A real backup is never empty, so the read-back check accepts a listed size of 0 as unknown and relies on the full stream verification (CRC of every entry and the manifest). A wrong non-zero size still fails.
- **Partial files of other devices.** `cleanupPartials` only deletes `ideas-backup-*.zip.part` older than 24 hours. A partial with no modification date is kept. Stray partials are harmless, deleting another device's running backup is not.
- **Media and database are not one point in time (accepted).** The snapshot is taken first, then files are walked. New files are orphans, which is harmless. A file deleted in between leaves a row without a file, which the app already handles for missing media. A file changed while it is copied fails the backup with a clear message and a retry works. Quiescing the app during a backup was rejected as too intrusive for a manual backup.
- **Provider choice is not restored.** `ai_provider_*` and `ai_model_*` are out of the settings allow-list: a new phone may have no key for them. Old backups containing them are restored without them, and the phone keeps its own values. Mode, language, modules and licences are still restored.
- **Device test still open.** The full backup and restore on the S23 (rename on Drive, worker with the app closed, offline) cannot be run in the sandbox. The user's report that a created Drive folder accepted writes matches the spike result and does not exercise those paths. It stays on the list in `docs/backup-design.md` and must be run before merge.

## PDF editor layout (pdf-editor-ux part 2)

- Full screen toggle, not auto-hide on scroll. Bars that appear and disappear while scrolling change the page height under the finger, which moves the page while the user is placing an item, nudging or (later) drawing. A toggle is explicit and predictable, the state is saved, and an exit button stays over the page. Cost: one more tap to reach it (it is in the overflow menu).
- No `android:configChanges`. The overlay edits are in `PdfEditorSession` (saved to `overlay.json` 300 ms after a change and when the view model clears), and tool, selection, dialogs, zoom, scroll and full screen are in the view model or saved state, so recreating the activity loses nothing. The form field dialog now keeps its field in saved state. Adding configChanges to `MainActivity` would change behavior for the whole app (recording screens, settings) to save one re-composition. Not verified on a device.
- Signature and Pen buttons only arm the tool in this part, and a tap on the page with one armed does nothing. Their behavior comes in later parts.
- The usage hint is a one-time snackbar (Tips in the menu shows it again) so it takes no page space.

## Signatures (pdf-editor-ux part 3)

- **Signatures stay out of the backup.** The backup copies the PDF module folder in a plain ZIP, and a signature is sensitive. Signatures are stored in `noBackupFilesDir/pdf-signatures/`, a sibling of `noBackupFilesDir/pdf/`. The rule for the backup: it must exclude `noBackupFilesDir/pdf-signatures/` and any overlay data that embeds signature points. On `feat/backup-restore` the allow-list is the prefix `noBackupFilesDir/pdf/` (with the trailing slash), which does not match `pdf-signatures/`, so nothing needs to change there. If that allow-list is ever widened, keep this folder out. Android auto backup and device transfer skip `noBackupFilesDir` by definition, and `data_extraction_rules.xml` excludes the other domains too. Cost: a restored phone has no signatures and the user draws them again. The manager says so.
- **`overlay.json` holds only a signature id.** It lives in the folder the backup includes, so embedding points would put the signature in the backup. The item stores the id, colour, position, width, the aspect ratio and the name at placement time (to name it in an error). Cost: a signature deleted after placing leaves the item without ink. The preview shows a red dashed placeholder, and saving a copy fails with a message naming it, never a silent drop.
- **Never to the cloud or an AI.** `ai/` has no reference to signatures or the PDF module, and the PDF module has no network code. The signature store is read only by the editor.
- **Stored as point lists, authored with Ink.** Plain lists keep the stored form independent of the Ink version, JVM testable, and drawable with `android.graphics.Path`, so the preview and the flattened copy share `OverlayPainter`. Cost: no pressure or speed variation, only a constant-width line.
- **Flattening.** Same pipeline as text and marks: drawn on the 150 dpi page picture with a transparent background, so only ink is painted over the page.
- **Pinch on a selected signature scales it instead of zooming the page**, and a drag from the corner handle resizes it. Elsewhere pinch zooms as before.
- **Not verified on a device:** finger drawing and smoothness, the feel of the handle (24 dp touch radius) and pinch, rendering of the saved PDF.

## Freehand pen strokes as point lists (pdf-editor-ux part 4)

Decision: pen strokes are plain lists of points in page points inside `overlay.json`, drawn with `android.graphics.Path`, not Ink strokes in a binary blob. Why: they are testable on the JVM (Ink natives do not load under Robolectric), independent of resolution and zoom, human readable, and the preview and the export share one drawing function. Cost: no pressure or tilt, and a long stroke is a few kilobytes of text (points closer than 0.4 pt are dropped and values rounded to 0.1 pt). Unlike signatures, strokes are part of the document, so they are in `overlay.json` and in the backup.

Eraser reach: 24 dp radius (a 48 dp wide touch target) rather than 48 dp radius, because a radius of 48 dp would erase neighbouring strokes when crossing out text. Whole-stroke erase only; each erase is one undo step.

Two fingers scroll or zoom while the pen is armed (one finger draws), with a one-time hint kept in preferences (`pen_hint_shown`).

## PDF editor review follow-up (pdf-editor-ux)

- **The signature name stays in `overlay.json`.** `SignatureItem.label` is there to name a deleted signature in the error when saving a copy, since the store no longer has it. The name is chosen by the user (default "Signature" or "Initiales", 40 characters at most), not read from the ink. The risk is a user typing their own name into it, and then it travels in the backup. Not changed: looking the name up in the store would lose it exactly when it is needed.
- **The export never draws the placeholder.** `OverlayPainter.draw(..., strict = true)`, used by `PdfFlattener`, throws `MissingSignatureException` for a missing signature. The check in `saveCopy` stays as the early gate. The preview keeps the dashed placeholder.
- **A touch after a tap elsewhere starts its own gesture.** After a tap that waits for a double tap, a second touch that is not a double tap is handled as a new gesture instead of being dropped. Cost: a tap on a blank area still waits up to the double tap timeout before it acts.
- **Two fingers scroll vertically in every mode.** The pinch consumes the fingers, so the handler moves the list itself, as it already did for the pen.
- **Eraser pass before a second finger.** Not undone when a second finger lands: each erased stroke is a normal undo step, and erasing is a deliberate one-finger act. Undoing it automatically would also restore strokes the user meant to remove.
- **The signature pad keeps its strokes in a ViewModel** (`SignaturePadState`), cleared on save or cancel, so rotation does not lose the drawing. Not kept across process death (Ink strokes are not serializable here).
- **Gesture tests.** `ViewerGesturesTest` drives the real handler with touch input under Robolectric. Real finger feel, slop and fling still need a device.

## OpenRouter provider

Researched 2026-12-22 from the OpenRouter docs and OpenAPI file in [OpenRouterTeam/docs](https://github.com/OpenRouterTeam/docs) (commit of 2026-12-22 18:41 UTC). `openrouter.ai` itself was not reachable from the build sandbox (the proxy answers 403), so the live `GET /api/v1/models` catalogue was not read. Every model id below comes from the docs, not from the live list. The in-app model list reads the live catalogue at run time and marks an id that is missing from it.

**Decision:** add OpenRouter as a third provider, selectable per step like Gemini and OpenAI, with one key.

Wire format, as documented:
- Structuring and image reading use `POST https://openrouter.ai/api/v1/chat/completions`, the same body as OpenAI. The code is shared with the OpenAI classes (`ai/openai/ChatCompletionsWire.kt`).
- `response_format` with `type: json_schema` and `strict: true` is sent. Support depends on the model and on the endpoint that serves it, and a model that does not support it may ignore the field. So the reply goes through the same lenient parsers as the other providers (code fences and surrounding prose are tolerated). `require_parameters` is not set: it would turn an unsupported schema into a 404 instead of a usable reply.
- Images go as `image_url` with a data URI, PDFs as a `file` part with `file_data`. OpenRouter reads a PDF itself when the model has no native file input, so any model with image input can be chosen for both.
- `HTTP-Referer` and `X-OpenRouter-Title` identify the app in OpenRouter's analytics. `X-Title` is sent too, because the docs keep it for compatibility. They hold the repository URL and the name "Ideas", never user data.
- `GET /api/v1/models` is public and needs no key. Each entry has `id`, `name`, `context_length`, `pricing.prompt` and `pricing.completion` (US dollars per token, as strings, "-1" for routers) and `architecture.input_modalities` and `output_modalities`. Speech models only show with `?output_modalities=transcription`.
- `GET /api/v1/key` returns the key's label and limits, and 401 for a bad key. It is the key test for OpenRouter. OpenAI uses `GET /v1/models` and Gemini `GET /v1beta/models`.

**Speech-to-text: supported.** OpenRouter has a dedicated `POST /api/v1/audio/transcriptions` that takes JSON with base64 `input_audio` (`data`, `format`) and answers `{"text": ...}`. The documented `format` examples are `wav`, `mp3`, `flac`, `m4a`, `ogg`, `webm` and `aac`. Multipart uploads are capped at 25 MB, and the docs say a request that takes more than about a minute should be split because upstream providers time out after 60 seconds. So the app decodes the recording with `AudioDecoder`, cuts it into clips of 120 seconds with `AudioChunker`, sends each clip as WAV (`Wav.encode`, about 3.8 MB) and joins the texts with `TranscriptMerge`. Silent clips are not sent. It reuses the on-device decoder, so recordings longer than its 30 minute limit fail with the same "could not be decoded" message. The alternative, sending the m4a as it is, was rejected: a long recording would hit the 60 second timeout.

**Data collection:** OpenRouter's `provider.data_collection` is `allow` by default. With `deny`, only endpoints that do not store prompts non-transiently or train on them are used. The app sends `deny` on every OpenRouter request, controlled by a setting that is on by default. The cost is that some models have no endpoint that qualifies, and then the request fails with a 404 error. The setting lets the user accept that trade-off. `zdr: true` (Zero Data Retention endpoints only) is stricter and is not used, because it excludes more models. The account has its own data policy setting too, and the stricter of the two applies.

**N4:** all OpenRouter calls go through `CloudGateway`. Content requests are refused with no key, with "Privacy: on-device only" on, or when the step runs on the device. Two metadata paths were added. The model list (`sendPublic`) carries no key and no capture content. The key test (`sendKeyTest`) carries only the key. Both are refused while "Privacy: on-device only" is on, because that switch means nothing leaves the phone, and neither depends on a step mode. The model list is then served from its cache file.

**Recommended models** are in `assets/models/cloud-recommended.json` (id, name, step, provider, reason, date checked). The existing defaults stay the balanced picks: Gemini `gemini-3.8-flash`, OpenAI `gpt-transcribe` and `gpt-5.4-mini`, because nothing in the research contradicts them. For OpenRouter: structuring and image reading use `google/gemini-3.8-flash` (balanced), `google/gemini-3.1-flash-lite` (cheap) and `anthropic/claude-sonnet-5.5` (best). Speech uses `openai/whisper-large-v3` (balanced), `openai/whisper-1` (cheap) and `openai/gpt-4o-transcribe` (best). The reasons are the docs' own examples and the ordering of the model families, not a measurement on our captures. Re-check them against the live catalogue before relying on them.

Provider and model choices, the data collection setting and keys stay out of backups: `SettingsAllowList` is an allow-list and names none of them.

## Providers and models screen (R12)

**Provider matrix** (as built, 2026-12-22):

| Step | Gemini | OpenAI | OpenRouter |
|---|---|---|---|
| Speech-to-text | `generateContent` with inline audio | `/v1/audio/transcriptions` | `/api/v1/audio/transcriptions`, WAV clips of 120 s |
| Structuring | `generateContent`, JSON schema | chat completions, strict JSON schema | chat completions, `json_schema` (may be ignored by a model) |
| Image reading | `generateContent` | chat completions | chat completions |

No step is unsupported by any provider. `ProviderSupport` still holds the matrix, so a future provider that cannot do a step is greyed out in the UI without code changes there.

**AWS Bedrock: considered and dropped at the user's request.** Reason in one line: it has a different sign-in (request signing and a region instead of one key) and a different request format per model. OpenRouter reaches many of the same models with one key.

**Model list fetch versus on-device-only switch.** The OpenRouter catalogue is public and keyless, so fetching it sends no user data. It still counts as network use, so "Privacy: on-device only" blocks it, and the saved list is served instead. The key test is blocked the same way. Letting the model list through the switch would have been simpler for users, and was rejected because the switch is documented as "nothing leaves the phone".

**Models are settings.** The model id of each provider and step is stored per provider, with the old defaults when nothing is set. A model that does not fit the step warns and is still saved: the catalogue can be wrong or out of date, and blocking would trap a user whose model works.

**Recommendations** (source: `assets/models/cloud-recommended.json`; date checked 2026-12-22). `openrouter.ai` returned 403 through the proxy, so none of these ids was read from the live catalogue. They come from the OpenRouter docs repository and the earlier defaults. Re-check them in the in-app browser.

| Step | Provider | Balanced (default) | Cheap | Best |
|---|---|---|---|---|
| Structuring | OpenRouter | `google/gemini-3.8-flash` | `google/gemini-3.1-flash-lite` | `anthropic/claude-sonnet-5.5` |
| Image reading | OpenRouter | `google/gemini-3.8-flash` | `google/gemini-3.1-flash-lite` | `anthropic/claude-sonnet-5.5` |
| Speech-to-text | OpenRouter | `openai/whisper-large-v3` | `openai/whisper-1` | `openai/gpt-4o-transcribe` |
| All three | Gemini | `gemini-3.8-flash` | | |
| Speech-to-text | OpenAI | `gpt-transcribe` | | |
| Structuring, image reading | OpenAI | `gpt-5.4-mini` | | |

**Rough cost.** I could not read a live price list (Google and OpenAI pricing pages and `openrouter.ai` all refused the sandbox), so these are estimates from stated assumptions, not list prices of the ids above. Check the price shown in the model browser before relying on them.

- Speech, per hour of audio. The survey already cited above gives $0.15 to $0.36. OpenAI's whisper-1 and gpt-4o-transcribe were listed at $0.006 per minute, which is $0.36 per hour. Gemini counts audio as 32 tokens per second, which is 115,200 tokens per hour, so at an assumed $1.00 per million input tokens it is about $0.12 per hour. I have no price for `whisper-large-v3` on OpenRouter and expect it inside the survey range.
- Structuring, per typical card. Assumed 2,500 input tokens (prompt, schema and a transcript of about 700 words) and 500 output tokens. Image reading, per photo: 3,000 input tokens (an image of about 1,500 tokens plus the prompt) and 600 output tokens. Assumed prices per million tokens (input / output): cheap tier $0.10 / $0.40, balanced tier $0.30 / $2.50, best tier $3 / $15.

| Tier | Structuring per card | Image reading per photo |
|---|---|---|
| Cheap | $0.0005 | $0.0005 |
| Balanced | $0.002 | $0.002 |
| Best | $0.015 | $0.018 |

A two-minute voice note adds one thirtieth of the hourly speech cost, about $0.004 to $0.012. At 30 cards a month even the best tier costs under $1 for structuring, so the choice is about quality and privacy, not price.

## Keyword search engine: FTS4, FTS5 or Kotlin folding (R5.1)

**Decision.** Room FTS4 with the `unicode61 remove_diacritics=2` tokenizer, plus a small Kotlin fold (`SearchText`) applied to indexed text and to queries.

**Evidence.** A probe on Robolectric's SQLite 3.44.3 showed: `unicode61 remove_diacritics=2` folds accents (été matches ete) and case; the `porter` and `simple` tokenizers do not fold accents; `œ`, `æ` and `ß` are not decomposed by any tokenizer, so they need a Kotlin pre-fold (oe, ae, ss, and o, l, d for ø, ł, đ), done on both sides.

**Why not FTS5.** Room generates and validates FTS4 tables natively (`@Fts4`), while FTS5 needs a bundled SQLite and hand-written schema outside Room's checks. FTS5 would add bm25 ranking, but ranking here is done in Kotlin by field so it stays readable. The Android system SQLite on minSdk 34 has FTS5, but Room cannot declare it. **Why not Kotlin folding alone**, scanning all cards in memory: it would load every text on each keystroke, which scales badly toward 5,000 cards, and loses prefix matching by index. Measured with the chosen design: see the index maintenance section below.

**Backup interaction.** The backup snapshot (`VACUUM INTO`) includes `search_index`, so a schema 4 restore brings a ready index. The start check repairs a mismatch. A restore of an older backup goes through migration 3 to 4, which fills the index. Backup code did not change.

## Keyword search index maintenance (R5.1)

**Decision.** The FTS4 table `search_index` is kept in step by Kotlin, not by SQL triggers: `SearchIndexDao.reindexCard(cardId)` rebuilds the whole row of a card from the tables, and every writer of card text, tags, questions or readings (extractions) calls it inside its own transaction. In `CardDao`: `insertDraftAsCard`, `replaceTags`, `replaceQuestions`, `updateCardFields` (covers `refreshFromDraft` and the user's text edit), `deleteCard`, `upsertExtraction`, `deleteExtractionsOfKinds` (covers `replaceImageReading`). In `CaptureDao`: `markMediaReplaced`, `markVisualMediaForReread` and `deleteCapture`. The raw statements behind these (`writeCardFields`, `writeExtraction`, `deleteCardRow`, ...) are `protected`, so no caller can skip the reindex.

**Why not triggers.** The indexed text is Markdown-stripped and folded (œ to oe, accents, case) in Kotlin. SQLite triggers cannot do that, and a trigger on `extraction` would have to repeat the kind filter (OCR_PREVIOUS and DIAGRAM_PREVIOUS are not indexed) and the join to cards. One Kotlin function that rebuilds a row from the tables cannot drift from itself, and is idempotent, so calling it twice is harmless.

**Safety net.** At app start, `SearchRepository.ensureConsistentIndex()` compares the index with the cards (same count, no card missing, no row of a deleted card) and rebuilds on a difference. This is what repairs the index after a restore of a schema 4 backup. A restore of an older backup goes through the hand-written Room migration 3 to 4, which creates the table and fills it. The start check also compares the text (`SearchIndexSql.matchesCards`: it computes the row each card should have, reads the index, writes nothing), so a restored or hand-edited database with stale text is repaired too. The cheap id check (`isConsistent`) runs first.

**Other choices.** Migration 3 to 4 is written by hand, because an auto-migration cannot fill a table. All migrations are in `IdeasDatabase.MIGRATIONS` and every `Room.databaseBuilder` registers them, there is no destructive fallback. PDF module data and pending captures are not indexed. Match locations are found in Kotlin on the folded column texts, not with `matchinfo`, which keeps ranking readable. A drawing is stored as an IMAGE capture and is told from a photo by its `.ink` strokes file at search time (see design.md). Measured on Robolectric (SQLite 3.44.3) with 5,000 cards of about 60 words: rebuilding the index 0.7 s (676 ms), a two-term search 58 to 74 ms, a filtered search 43 ms. The JVM is not a phone: these are indicative, to be re-measured on a device.

## Keyword search review fixes (R5.1)

- **Readings being replaced stay searchable.** `OCR_PREVIOUS` and `DIAGRAM_PREVIOUS` are indexed as image text and diagram. The detail screen shows them until the new reading is saved, and a failed or stopped "Relire" keeps them, so search must find what the screen shows. Saving the new reading deletes them and reindexes.
- **Snippets in one pass.** `SearchRepository.snippets` reads the original text of all shown hits in a few queries (chunks of 500 ids) instead of four queries per hit.
- **Re-run trigger.** The search runs again on `SearchDao.observeChanges()`, a count over `search_index` and `card`. It also covers status changes, which touch only `card` but change the status filter. No card relation is loaded any more.
- **Source filter.** Only the capture types asked for are read (SQL `IN`), and `.ink` files are only looked up for pictures when Photo or Drawing is chosen. A card with no capture counts as Text. A card with several captures matches any source one of them has: it came from all of them.
- **Tokenizer match.** Kotlin splits words with `SearchText.isTokenChar` (letters, all numbers, private use), like unicode61, so `½`, `x²` and `Ⅳ` are ranked and highlighted. Supplementary-plane characters are not handled (UTF-16 units); the query side would then differ only for rare scripts, and the result is a hit without a snippet, not a wrong one.
- **Elision.** Dropped only before an apostrophe for the French articles (l, d, j, m, t, s, n, c, qu, jusqu, lorsqu, puisqu, quoiqu), and never inside a quoted phrase. `o'brien` searches `o* brien*`.
- **Custom date without dates** counts as no date filter.
- **Tag with no cards left.** Not shown in the picker at zero: the selection is pruned when the list of tags in use changes (`SearchController.retainTags`). A tag with no card cannot match anything, so keeping it selected only produces an empty list the user cannot explain.
- **Not changed.** The `insertCard`, `insertCardCapture`, `insertTagIgnore` and `insertCardTag` writers stay public: they are used by importers and tests that call `reindexCard` themselves or write rows with no text. The start check now catches a miss. `rebuild` still reads all extraction text into memory (about 0.7 s for 5,000 cards); acceptable for current sizes.

## Voice filling: reading the targets from the PDF (R13)

**Source of targets.** AcroForm fields come from `PdfEngine.fields`. A flat form is read from the text layer of `PdfRenderer` (`Page.getTextContents()`, API 35 or SDK extension 13, the same gate as form editing). A label is a short text that ends with a colon or is followed by dotted leaders (`NOM :`, `Adresse ......`). A line with a box glyph (`□ ☐ ▢ ❏ ❑`) is a group: `GARÇON □ FILLE □`, `RÉGIME SÉCURITÉ SOCIALE : GÉNÉRAL □ MARITIME □ MSA □ AUTRES □`. Each option keeps the rectangle of its glyph. The writing area of a label starts behind the colon and stops before the next label of its row, so a text item placed there does not cover it.

**Unverified on a device: granularity, bounds and coordinate space of the text layer.** The AOSP sources were not reachable from the build sandbox (android.googlesource.com answered 403, the GitHub mirror 404), and there is no emulator. `android.jar` only shows that a `PdfPageTextContent` has a `getText()` and a list of `RectF` bounds. The code therefore accepts every shape: one box per character (bounds as long as the text), one box per run (positions are then estimated across the run and the targets are marked APPROXIMATE), or no bounds (labels are found, nothing is positioned). A run with new lines is split into lines. Pieces on one row are joined, and a gap of more than 2.5 line heights starts a new item, since that gap is the writing space of the field before it. The bounds are assumed to be in displayed page points, like the form widget rectangles. Bounds that fall outside the page are dropped instead of being placed wrongly. `TextBounds.toDisplayed` maps user-space bounds (crop box origin, y up, before /Rotate) with `PageGeometry`, ready if a device turns out to report that space. Tested with fixtures only.

**Scans.** No fields and no text at all gives `ExtractionResult.NoTextLayer`: the editor stays with dictating into text items and says why. Only for a page with no text at all, a search of a short list of common French labels (`searchText`) is tried, and its hits are APPROXIMATE. A vision pass over the rendered page is not built.

**No new library.** PdfBox-Android would read the text layer on every device, but it adds several MB and is not needed on the Android versions that have the platform API.

## Voice filling: the FORM_FILLING step (R13)

**A fourth step, built like the others.** `Capability.FORM_FILLING` has its own mode, provider and model, a row on the providers screen, recommended models in `cloud-recommended.json` (same ids as structuring, checked on the same date and not against live catalogues) and defaults in `ai_defaults.xml`. It is not a step of a capture: `Capability.captureSteps` is what the pipeline, the scheduler and the "waiting" reasons use, so a new step cannot hold a capture back.

**Default: the device, never a silent cloud.** Nothing is written for the new step, so existing installs keep every other step as it was. `Settings.mode(FORM_FILLING)` reads ON_DEVICE until the user picks a mode (`hasChosenMode`). `FormFillingPolicy.readiness` turns that into one of: ready on the device (model installed), `NeedsChoice` (nothing chosen and no model: install one or pick a provider), `ModelMissing` (device chosen, no model), `ReadyCloud`, `PrivacyBlocked` (the "on-device only" switch) and `MissingKey`. The cloud is used only after an explicit choice, and `CloudGateway` still refuses it with the switch on, in on-device mode and with no key (tested with MockWebServer: zero requests). A restored backup brings `ai_mode_form_filling` with the other modes, which counts as the choice made on the old phone.

**What leaves the phone.** With a cloud provider: the transcript and, per target, an id, the kind and the label (and the option labels of a choice). No PDF, page, rectangle, current value or field index. This is stated on the providers screen. The first-run disclosure is built with the flow.

**One call per at most 30 targets of one page, fitted to the token budget.** On the device the transcript, the field lines, the prompt, 900 tokens of reply and the margin must fit 8192 tokens (`TokenBudget`, 3 characters per token). A reply that cannot be read is retried once: the list is split in two and each half is asked (a single target is asked again). A reply cut off is salvaged and its last entry, which may be cut, is dropped. The reply schema is `{fills:[{targetId,value,quote}]}`, asked as constrained JSON on the device (`generateJson`), and read leniently (text around the object, a code fence, a bare array, `id` for `targetId`).

**Nothing the model says is trusted.** `FillValidator` rejects ids that are not targets and ids given twice with different values. A value must be in the transcript, ignoring case, accents and punctuation, or be a normalisation of it (a spoken date or number as digits through the dictation normalisers, digits in groups, a spoken e-mail address). A choice must be one of the options and be said. A value that was not said but is plausible (the same words in another order, or sharing words with a quote that is in the transcript) is `NEEDS_CHECK`, shown as "à vérifier". A changed date or number is wrong, not plausible, and is dropped.

**Accuracy is unproven.** How well a 2B model maps speech to fields has not been measured: there is no device and no model here. The review sheet (next part) is the safety net, and nothing is applied without it. Not covered by tests: LiteRT-LM itself, the platform text layer, real prompts against real models.

## Voice filling: scope, privacy and what was left out (R13)

**API levels found.** From `android.jar` 37.1 (`javap`, `api-versions.xml`): `PdfRenderer.Page.getTextContents()`, `searchText(String)` and `selectContent(SelectionBoundary, SelectionBoundary)` exist since API 35 and SDK extension 13, the same gate as form editing (`PdfApiGate.formEditing`). Their behaviour on a device is unverified: the granularity of each `PdfPageTextContent` (run, line or page), whether the bounds are per character or per run, and their coordinate space. The AOSP sources could not be reached from the sandbox. The code handles every shape and is tested with fixtures only. On Android versions without the API, flat forms give no targets and the editor offers dictation only.

**No PdfBox.** PdfBox-Android would read the text layer on every device, but it adds several MB for a case the platform covers on the supported versions. The cost is that a device without the API cannot fill flat forms by voice. It is a reason to revisit if the device test shows the platform layer is unusable.

**No vision pass.** A scanned PDF is not read by an image model: the user is told at once and can dictate into text items. A vision step over a rendered page would send the page to a provider or need an on-device multimodal run on a large image. It was left out until the text path is tested on a phone.

**Why no profile.** A stored "My details" profile would keep names, addresses and numbers of the user, and perhaps of their children, in the app, and would need its own place in the backup rules, the cloud disclosure and the delete-all action. Speaking the values each time keeps nothing after the form is done. The profile stays open in `tasks.md`.

**What leaves the phone, per mode.**
- Everything on the device (speech-to-text and form filling On-device): nothing.
- Speech-to-text in the cloud: the recording of the statement goes to that provider, as for any voice note. This is the speech step's own mode, which still defaults to the cloud as for captures; reusing that capture-time choice was kept, so the form filling notice says the voice is transcribed by the speech step chosen in Settings, on the phone or by its provider, and does not claim the recordings stay on the phone.
- Form filling in the cloud: the transcript and, per target, an id, the kind, the label and the option labels. Not the PDF, the page, rectangles or current values. A disclosure names the provider the first time.
- "Privacy: on-device only" on, or a missing key: nothing, the request is refused before any I/O and the flow says so.
The step is on-device until the user chooses otherwise, and a model that is not installed leads to a choice prompt, not to a cloud call.

**Backup.** The mode of the step is stored as `ai_mode_form_filling`, so it matches the `ai_mode_` allow-list prefix and a restore brings it back. On a new phone it counts as a choice already made, so a cloud mode chosen before is kept (the key is not in the backup, so the flow then asks for one). The statements, targets, values and the audio are not stored anywhere that is backed up.

**Accuracy and what was not tested.** A 2B on-device model may map speech to the wrong field or invent a value. The checks against the transcript catch values that were not said, not a right value in the wrong field. The review sheet is the safety net: it shows what the user said next to each value, marks doubtful ones "À vérifier" and applies nothing unaccepted. Not run: LiteRT-LM, a real `PdfRenderer` text layer and AcroForm writes, a microphone and its permission dialog, a cloud provider, rotated real PDFs. Dialogs were checked in Robolectric at 360 dp, font scale 1.3 and 800 by 360 dp, where the platform dialog width may differ from a phone. The portrait entry is a popup menu line, which the screenshot tooling does not capture, so only the landscape rail button is shown.
