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

### UI (M2)
Single activity with a small sealed `Route` (Library, Settings, CardDetail) saved with `rememberSaveable`, no navigation library. The library shows cards newest first plus captures without a card (queued, processing, failed with Retry). Card detail has a Structured and Raw toggle and an edit mode. Saving writes only the changed fields and records their names in `userEditedFields`. The headset and language cards moved from the home screen into Settings. Deleting a card also deletes its source recording (R9.3).

## Provider interfaces (core-ai)
```kotlin
interface SpeechToText { suspend fun transcribe(audio: File, lang: String?): Transcript }
interface ImageReader  { suspend fun read(image: File): ImageContent }   // text + optional Mermaid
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
| Speech-to-text | Cloud speech API or Whisper-class API | whisper.cpp via JNI, small or base model |
| Image reading | Vision-capable LLM | ML Kit Text Recognition for printed text. Diagrams and handwriting may need cloud quality |
| Structuring, spec, answers | LLM API | MediaPipe LLM Inference with a small open model, or Android's built-in Gemini Nano if the device supports it |
| Embeddings | Embedding API | MediaPipe text embedder or a small ONNX model |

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
- `embedding(card_id, model, dim, vector BLOB)`
- `spec(id, card_id, version, markdown, created_at)`
- `card_fts` (Room FTS4 virtual table over title, summary, body, extraction text)

Raw files live in app-private storage under `files/media/<capture_id>/`. Derived rows can be regenerated from raw files.

## Search
- Keyword: FTS4 query (Room supports FTS4 natively; FTS5 would need a bundled SQLite).
- Semantic: embeddings stored as BLOBs. Brute-force cosine similarity in Kotlin is enough for thousands of cards (N2). Revisit with a vector index only if measured to be too slow.
- Hybrid ranking: reciprocal rank fusion of the keyword and semantic result lists.
- "Ask my ideas": retrieve top-k cards by hybrid search, send them with the question to the Answerer, return the answer with card links.
- If the embedding model changes, re-embed in the background. Store the model name per vector.

## Capture service
- `RecordingService` is a foreground service with `foregroundServiceType="microphone"`. Android only lets a service use the microphone in the background if the service was started while the app was visible. So the service is started from the app screen or from `QuickCaptureActivity`, and it then keeps the microphone for later headset-button presses.
- Triggers: app button, `AppWidget` and `TileService` (both open the invisible `QuickCaptureActivity`, which starts the service and closes), and a `MediaSession` inside the service that handles headset media-button events when the "Headset button" switch is on.
- Headset button routing is the least certain part. Android sends media keys to the most recently active media session, so music or podcast apps can take the button from this app. This is tested on a real phone and earbuds in M1 (see `tasks.md`).
- M1 records with the phone microphone (`MediaRecorder`, mono, 16 kHz, 48 kbps AAC in M4A). Using the earbuds' microphone needs a Bluetooth communication device and is a separate task (M1b), because it lowers audio quality and must be tested on a device.
- Recordings longer than 30 minutes are split into separate captures.
- Whisper-class on-device models need 16 kHz PCM, so decode the M4A before use.
- Permissions: `RECORD_AUDIO` and `POST_NOTIFICATIONS` (asked at first record or arm), `CAMERA` from M3.

## Processing pipeline
- One unique WorkManager chain per capture, constrained by the settings (network required only if a step uses cloud).
- Steps are idempotent. Output of each step is stored, so a failure resumes at the failed step.
- Structuring prompt returns JSON validated against a schema: `{title, summary, body_md, tags[], open_questions[]}`. On invalid JSON, retry once, then mark failed.
- Prompts are versioned files in `app/src/main/assets/prompts/` (for example `structure.v1.txt`), not inline strings. The prompt version is stored on the card.
- Retryable errors (network, HTTP 408, 429, 5xx) are retried by WorkManager with exponential backoff, up to 5 attempts. Other errors mark the capture FAILED with a short message, and the user can retry it.
- A step set to on-device fails with a clear message until M6. It never falls back to the cloud silently.
- Creating a card from a capture never overwrites a card the user has edited (R4.3). Reprocessing creates a new draft that the user can accept per field.

## Privacy and security
- Every outbound call goes through one `CloudGateway` class. It checks the per-capability setting and the "on-device only" switch before sending anything (N4).
- Logs never contain transcripts, image content or keys.
- Android auto-backup is disabled for the media directory and the API key.
- Before commercial release: replace direct calls with a backend that holds provider keys, authenticates users and rate-limits.

## Testing approach
- JVM unit tests (`./gradlew testDebugUnitTest`): `CloudGateway` blocking rules and error mapping, the four providers against MockWebServer with recorded-style replies, the draft parser and the pipeline state machine with fakes (including unexpected exceptions, which fail the capture with a fixed message). Room runs on the JVM under Robolectric: `CardDaoTest` covers the never-overwrite guard and edit tracking, and `MigrationTest` builds a v1 database from `schemas/.../1.json` and opens it with the v2 class. Gemini audio above 14 MB is refused locally, because inline requests are capped at 20 MB in total after base64. UI state mappers (edit parsing, queued reasons) are unit tested. Planned: ranking tests.
- Screenshots: `./gradlew testDebugUnitTest -Pscreenshots --tests "*ScreenshotTest*"` renders the screens with Robolectric and Roborazzi into `docs/pr-screenshots/m2-cloud-processing/`. It is excluded from the normal test run.
- Instrumented tests for the capture service. They need an emulator or device.
- A manual device checklist for headset button triggers, screen-off recording and battery (N6).
- A small fixture set of voice notes and whiteboard photos used to compare cloud and on-device output quality.
