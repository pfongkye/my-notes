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
