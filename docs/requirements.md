# Requirements (working title: "Ideas")

Android app that captures ideas by voice and image, structures them with AI, makes them searchable, and helps turn them into prototypes.

## Scope and users
- v1 users: the author, then their partner. Each has their own local library. No shared library or accounts in v1.
- Commercial release is undecided. v1 must not block it (see "Design constraints for later").
- Platform: Android only. Native Kotlin.

## Assumptions (change if wrong)
- A1. "Prototype" in v1 means a generated Markdown spec (problem, user stories, requirements, open questions, rough design). Mockups and code are later milestones.
- A2. minSdk 34 (Android 14). Target phones: Samsung Galaxy S23 (Android 16) and Google Pixel 8.
- A3. For personal use, the user enters their own cloud API key in settings. A backend proxy is needed before any commercial release. Gemini is the default provider and OpenAI is the alternative (see `decisions.md`).
- A4. Languages: English and French. The app language (Auto, English, French) follows the device by default and can be overridden in the app. A separate speech language (Auto, English, French) is stored for transcription. Speech and structuring should not hard-code English.

## Functional requirements

### R1 Voice capture
- R1.1 A recording starts in one action from: app button, home-screen widget, quick-settings tile, and a Bluetooth headset media button.
- R1.2 Recording continues with the screen off and the phone in a pocket (foreground service with microphone type).
- R1.3 Recording works with no network. Audio is saved locally and processed later.
- R1.4 A short haptic or audio cue confirms start and stop.
- R1.4a The headset button trigger shares the play/pause button with music and podcasts. The user can turn the trigger off, and the app shows the last button event it received so problems can be diagnosed.
- R1.5 Maximum single recording length: 30 minutes. Longer recordings are split.

### R2 Image capture and import
M3 status: R2.1, R2.2 and R2.3 are built. Device test pending: camera, Photo Picker, document picker, share target and recording a voice note in the composer.

- R2.1 Take a photo in the app, or pick images and PDFs from the gallery.
- R2.2 The app is an Android share target for images, PDFs and plain text, so exports from a tablet app can be sent to it.
- R2.3 A capture may combine one voice note and several images (for example, a whiteboard photo with a spoken explanation).
- R2.4 Draw in the app on a full-screen canvas with finger or stylus (pen, highlighter, eraser, colors, two widths, undo, redo, clear). The drawing is saved as an image and processed like any other image (R3.1). A drawing can be attached while a voice note is recording in the composer, and the recording keeps going. A saved drawing can be edited again from its card, which re-reads it and refreshes the card without overwriting fields the user edited (R4.2). Device test pending: the canvas, stylus and finger input, and recording while drawing have not run on a device or emulator. No pan or zoom.
- R2.5 Add text to a drawing with a Text tool: tap the canvas to create a text box and type, tap a box to edit it, drag it to move it, delete it with a button. Text uses the selected colour and the Thin or Thick size, is covered by undo and redo, is saved in the `.ink` sidecar, reopens at the same place when the drawing is edited, and is drawn into the exported PNG so it is read like the rest of the image (R3.1). A drawing with only text can be saved. The export bounds use the measured text width. Touch areas use an estimate (0.6 em per character, 1 em for wide characters, 1.2 line height). Text that is typed but not yet committed counts as unsaved changes when leaving. Device test pending: keyboard, dragging, overlay alignment with the drawn text and the exported PNG have not run on a device or emulator.

### R3 Processing
M3 status: R3.1 (audio, images, PDFs and text), R3.2 and R3.3 are built. R3.4 is built as copyable Mermaid text, and R3.5 to R3.7 render it on the device (device test pending). Image reading has only run against fake replies (device test pending).

- R3.1 Each capture is queued and processed in the background: transcribe audio, read images (text and diagrams), then structure.
- R3.2 Processing retries on failure with backoff. A failed capture stays visible with its error and a retry button.
- R3.3 The original audio and images are never modified or deleted by processing.
- R3.4 Diagrams in images are converted to Mermaid when the model can do so. The image stays attached. On-device, a drawing or a picture is read in two passes (text, then Mermaid) and the Mermaid is checked and repaired before it is stored (R8.20). When no valid diagram can be built for an in-app drawing or after a failed attempt, the Raw view says so instead of hiding it.
- R3.5 A diagram is drawn from its Mermaid code on the device, offline, with no network request. Tapping it opens a full-screen view with pinch-zoom and pan.
- R3.6 If the code cannot be drawn, a clear error is shown and the code stays visible and copyable.
- R3.7 The card body does not repeat the Mermaid code block when the card shows a diagram. The stored body is never changed.
- R3.8 A card with images, drawings or PDFs has a "Read again" (Relire) button next to the source files. After a confirmation it sets the text and diagram read from those files aside, queues the capture, and reads them again with the current settings. The old reading is deleted only when the new one is saved, so a failed re-read (model missing, engine error) keeps it, and the Raw view shows it. Fields the user edited are kept and resolved questions stay resolved (R4.2). It does nothing for a capture without visual media or while the capture is queued or processing.
- R3.9 A long on-device document (a PDF of many pages, a long text) does not fail for its length. Its text is condensed in chunks into notes that fit the model window, then structured. The card says in its body that a long document was condensed and that the full text is in the Raw view, which keeps the full text. Only a text over the hard maximum of 24,000 characters is refused, with a message that says so.
- R3.10 Unreadable on-device structuring output is repaired when possible: JSON cut off by the token limit or bent by the model gives a card with the fields that were recovered, and the body says the card was cut short. When nothing can be recovered the capture is retried once with a briefer prompt, less input and, when the engine allows it, constrained JSON output, before it fails.
- R3.11 A capture that failed on unreadable output shows a message in the user's language and a "Technical details" (Détails techniques) disclosure with the reply size, the estimated tokens in and out, the input size, the attempt, the start and end of the reply, and a Copy button. Logcat gets one line of sizes only, never the content.
- R3.12 Settings > Image and PDF reading (on-device) has a "PDF pages to read" choice of 1, 3 or 6 pages (default 6).
- R3.13 While a capture is PROCESSING, its Library row shows the current step in the app language (Transcription, Reading page 2/6, Diagram, Summarising chunk 2/4, Creating the card) and whether it runs on the phone or in the cloud.
- R3.14 A PROCESSING row has a Stop button. Stop cancels the job and leaves the capture FAILED with the error "Stopped", with Retry (attempt count reset) and Delete. Nothing partial is saved as a card and media files are untouched.
- R3.15 The notes that the app adds to a card body (a long document was condensed, the card may be incomplete, pages were not read, a page could not be read) are plain text with no Markdown emphasis characters, because card bodies are shown as plain text. They are in the capture language.
- R3.16 Image thumbnails (the source files of a card, the attachments in the composer) show the whole image with its aspect ratio, inside a bounded box on a light background, never cropped to a square. Tapping a source image still opens it full screen.
- R3.17 On-device image reading counts as ready in Settings only when an installed model can read images. A PDF read keeps the pages that were read and adds a line saying that page N could not be read, and fails only when no page could be read. "No diagram could be built" shows for drawings made in the app, and for other images only when the page looked like a diagram (two or more short label lines) and the diagram pass failed.

### R4 Idea card
M2 status: R4.1 to R4.3 are built. R4.4 (merge and split) is built, see docs/decisions.md "Related ideas, merge and split"; split works on whole captures, not inside one capture. Cards have no `updated` display yet beyond storage.

- R4.1 A card has: title, summary, structured body, tags, open questions, source captures, status (inbox, kept, archived), created and updated times.
- R4.2 The card shows the raw transcript or extracted text next to the structured version.
- R4.3 The user can edit every field. User edits are never overwritten by reprocessing unless the user asks.
- R4.4 The user can merge two cards and split one card into two.

### R5 Search
- R5.1 Keyword search over titles, tags, summaries, bodies, open questions, transcripts, image text and diagram text. Built, device test pending. The search icon on the Notes home opens a field; typing lists cards ranked by where the words match (title and tags first). Case, accents and ligatures do not matter ("oeuvre" finds "œuvre", "ete" finds "été"). Words are matched as prefixes and all must be present; a quoted phrase must match as written; search operators typed by the user are treated as plain text and never cause an error. Each result shows a snippet with the matching words in bold and a "Found in" label. Nothing is stored as search history. Pending captures and PDF form data are not searched. An empty query with a filter lists the cards that match the filter, newest first.
- R5.1a The search index follows every change to a card without user action: new card, edit of any text field, tags, questions, a re-read of an image or drawing, a re-structuring, deletion of a card or capture.
- R5.1b The index is rebuilt by a schema migration when an older database is opened or an older backup is restored, and checked at app start; a missing or extra row is repaired without the user noticing.
- R5.1c Search works offline and needs no provider key.
- R5.2 Semantic search: a query matches by meaning. Built, device test pending: the query is embedded and compared with the stored vectors (cosine, brute force), added to the keyword results after a pause, with a similarity threshold. Cards found only by meaning say "Found by meaning". Without usable embeddings search stays on keywords with a one-line hint.
- R5.3 Results combine both, and can be filtered by tag, status, date and source type. Built for the keyword part, device test pending: filter chips for status, tags (a card must have all chosen tags), source (voice, photo, PDF, drawing, text, mixed; a drawing is told from a photo), and date (today, 7 days, 30 days, this year, custom range). Filters work with or without a query and "Clear all" resets them. Semantic results are fused with the keyword ranking (reciprocal rank fusion) and the same filters apply to both.
- R5.5 Embeddings. Each card has at most one vector, made from its text (title, tags, summary, body, questions, transcript, image text, diagram) by the model of the EMBEDDINGS step, on the device or in the cloud. Vectors are stored in the database with the id of the model that made them, are rebuilt in the background when a card changes or the model changes, and are included in the backup. A vector of another model is never compared with a query. Built, device test pending.
- R5.6 Privacy of meaning and answers. Indexing the library in the cloud sends the text of every card, so it needs an explicit choice first: the dialog shows the number of cards, the approximate tokens, who receives the text and the estimated cost, and a change of mode, provider or model asks again. Nothing is sent while "Privacy: on-device only" is on or the key is missing. A search query is sent only to the embeddings provider, a question and its few cards only to the answering provider. The progress of the background indexing shows on the embeddings row of Settings > Providers and models.
- R5.4 "Ask my ideas": a natural-language question is answered from the user's cards, with links to the cards used. Built, device test pending (answer quality is untested: no model can run in the build environment). One question, one answer, no chat history. Only the question and the text of the few retrieved cards reach a model, never the whole library, and in the cloud the user sees that text before the first use.

### R6 Related ideas
- R6.1 A card shows up to 5 related cards (cosine similarity of at least 0.6 from the stored vectors, computed on the phone, no network). Built, device test pending. A badge "N idées liées" says how many.
- R6.2 The user can link (the link shows on both cards), merge, or ignore a suggestion. An ignored suggestion is never offered again. Merge shows what it will do before it is applied and can be undone for about 10 seconds; split detaches one source capture into a card of its own (R4.4).

### R7 Prototype
- R7.1 From a card, "Generate spec" produces a Markdown spec document, saved and attached to the card.
- R7.2 The spec generator asks up to 5 clarifying questions before writing, if the card is unclear. The user can skip.
- R7.3 Specs can be exported or shared as Markdown.

### R8 Processing mode (hybrid)
M3 status: R8.2 and R8.4 are built, and R8.1 for speech-to-text, image reading, structuring, embeddings (R5.5) and answering (R5.4). Search by meaning, related ideas, merge and split and Ask my ideas are built and unit tested with fake clients and servers, device test pending: no embedding or answering model has run in the build environment. M6 step 1 builds the model manager (R8.5 to R8.10). M6 step 2 builds on-device speech-to-text with Gemma (R8.3 for speech-to-text, R8.11 to R8.14), device test pending. M6 step 3 builds on-device structuring and image reading (R8.15 to R8.19) and drops Whisper from the catalogue (R8.5), device test pending. Nothing in steps 2 and 3 has been run on a phone with a real model by the code in this repository, except the speech measurements recorded in decisions.md. Comparing cloud and on-device output (step 4) is not done.

- R8.1 Settings let the user choose, per capability, between On-device and Cloud: speech-to-text, image reading, structuring, embeddings and answering (Ask my ideas).
- R8.2 A "Privacy: on-device only" switch disables all cloud calls.
- R8.3 If a chosen on-device model is not installed, the app says so and offers to download it or switch to cloud. It never falls back to cloud silently.
- R8.4 The settings screen shows which data leaves the device for each choice.
- R8.5 A separate "AI models on this device" screen, opened from Settings, lists the on-device models (Gemma models for text, images and speech; Whisper was dropped in M6 step 3) with size, licence, minimum memory hint and state.
- R8.6 The user can download a model, see progress, cancel, and resume after an interruption. Downloads ask before using mobile data. Gated models need a Hugging Face token entered in the app, and a licence must be accepted before a download starts.
- R8.7 A downloaded model is checked against a SHA-256 hash after download. A mismatch is refused and the file is deleted.
- R8.8 The user can remove one downloaded model, a partial download, or all models from that screen, after a confirmation that shows the space freed. The screen shows the total space used.
- R8.9 The screen shows device memory, free storage and temperature, and can run a benchmark of an installed model. The result is plain language (load time, first token, tokens per second, peak memory, temperature) with a verdict against the 60 second target of N3.
- R8.10 Downloading a model is the only network use of this feature. It sends no user content, so the "Privacy: on-device only" switch does not block it.
- R8.11 With speech-to-text set to On-device and an audio-capable Gemma model installed, recordings are decoded, cut into clips shorter than the model's 30 second audio limit, transcribed on the phone and joined. The audio never leaves the device. If no such model is installed, the recording stays queued with a message that links to the AI models screen. It never falls back to the cloud.
- R8.12 The network constraint on processing work is dropped only when every step the capture needs is on-device: speech-to-text and structuring for a voice note, image reading and structuring for an image or PDF, all three for a mixed capture, structuring alone for text. Superseded in part by R8.18.
- R8.13 The AI models screen has a "Test transcription" section: the user picks a voice capture (date and duration) and runs the installed model on it as a cancellable foreground job. It shows progress per clip, the transcript, processing time and real-time factor (processing time divided by audio duration). The stored transcript is never changed. A test never runs together with a benchmark or another transcription.
- R8.14 When the capture also has a cloud transcript, the test shows both side by side with the word error rate of the on-device text relative to the cloud text. It is labelled as agreement with the cloud transcript, not accuracy, because the cloud text is not ground truth.
- R8.15 With structuring set to On-device and a LiteRT-LM Gemma model that takes text and images installed, the transcript or text is turned into a card on the phone, in the language of the text, with the same card fields as the cloud. Invalid JSON is retried once, then the capture fails. Input over the token budget is condensed (R3.9), and input over 24,000 characters is refused on the device with a clear message instead of being cut.
- R8.16 With image reading set to On-device and such a model installed, images are shrunk to 1024 px on the long edge and read on the phone. PDFs are rendered page by page with the first 6 pages read, and a note in the text says how many pages were skipped. Diagrams come back as Mermaid like the cloud reader. Plain and shared text skips image reading.
- R8.17 In Settings the On-device option of structuring and image reading is selectable. If no suitable model is installed, the card says so and links to the AI models screen, as for speech-to-text. A capture waiting for a model shows "Saved. Waiting because a step is set to on-device and its model is not installed". It never falls back to the cloud.
- R8.18 The "Privacy: on-device only" switch blocks every cloud call. A whole capture (card included) can complete on-device when all the steps it needs are on-device and their model is installed. Otherwise it stays queued.
- R8.19 Each capability card says what leaves the device: the cloud text names what is sent, the on-device text says nothing is sent in that step. Whisper folders left by an earlier version are deleted at app start.
- R8.20 On-device diagram reading: pass A reads the text of each page as plain lines. Pass B asks for Mermaid only, on the first page, when pass A found at least two short labels, little text (120 characters or fewer on page 1), or the picture is an in-app drawing; the decision is written to the device log (tag OnDeviceImageReader) (typed text boxes of a drawing are given as known labels). The answer must pass a validator (header, at least one edge or relation, balanced brackets and quotes, bounded size), with label quoting repaired. An invalid answer is retried once with the error. If it is still invalid, or the model answers NONE for a drawing, no diagram is stored. Nothing is sent to the cloud (N4). Diagram quality of a 2B model on hand-drawn sketches is unproven; Gemini remains the reliable option.
- R8.22 On-device memory. Loading a model is allowed from what the device measured, not from a guess: the last successful benchmark of that model here, else its size, with the minimum memory hint against total RAM, the system low-memory flag, and a persisted mark that refuses a model whose load killed the app until free memory has grown. A temporary lack of memory keeps the capture processing and is retried up to 5 times. The final failure says in the app language how much memory is available and needed, to close other apps and tap Retry, and, when a smaller installed model would fit, to choose it in Settings > Image and PDF reading. The failure text never promises a retry. Error texts for on-device failures (memory, input too long, vision unavailable, model not installed, busy) are translated; provider messages are shown as received.
- R8.21 Under the image-reading card, when On-device is selected and a model is installed, Settings offers "Automatic" (the current policy) or any installed vision-capable model (Gemma 4 E2B, E4B, Gemma 3n), with a hint that E4B is slower and needs more memory but may read drawings better. If the chosen model is no longer installed, reading falls back to automatic. The runtime loads a different model only when the path differs, closing the old engine first, so two multi-GB models are never held at once.

### R9 Data ownership
- R9.1 All data is stored locally first.
- R9.2 The user can export the whole library as a ZIP of Markdown files, original media and a JSON index.
- R9.3 The user can delete a capture and everything derived from it.
- R9.4 The user can back up the whole library (database, media, PDF forms data, safe settings) as one plain ZIP in a folder chosen with the system picker, for example a Google Drive folder. The backup runs in the background with progress and a cancel button, and is verified by reading it back.
- R9.5 A backup is never encrypted by default and never contains API keys, the Hugging Face token or downloaded models. The screen says so.
- R9.6 The user can restore from a backup in the chosen folder or from a ZIP picked as a file. Before anything changes, the app verifies the whole ZIP, refuses a backup made by a newer version, and shows the backup counts against the current ones for confirmation.
- R9.7 A failed restore leaves the current library in place. After a successful restore the app asks the user to restart it.
- R9.8 A backup and a restore never run at the same time. Restore is refused while a recording is in progress.
- R9.9 The screen reminds the user when the last backup is older than 7 days or missing.
- R9.10 The screen says that a file written to the folder is not proof that it reached the cloud, and tells the user to check in Drive before uninstalling.

### R10 Modules
- R10.1 Settings > Modules lists the optional modules, starting with "PDF forms", each with a switch and a one-line description. A module without features says it is coming soon (none does now).
- R10.2 With no optional module enabled, the app looks and behaves as before: no bottom bar.
- R10.3 With at least one enabled, a bottom bar shows Notes plus one tab per enabled module ("Formulaires" in French for PDF). Notes is selected by default and the app opens on it.
- R10.4 The bar shows only on the top-level screen of each module (Notes library, PDF home). It is hidden on card detail, drawing, composer, settings, AI models, modules and the full-screen Mermaid viewer.
- R10.5 The selected tab survives rotation and process death. Switching tabs keeps each module's scroll position. Back from another module goes to Notes before the app closes.
- R10.6 Recording, widget, quick-settings tile, headset button and share target belong to Notes and do not depend on any other module. A shared PDF goes to Notes import unless the PDF forms module is on (R11.7).
- R10.7 Switching a module off hides its tab and keeps its data. Deleting module data is a separate explicit action (R11.8).

### R11 PDF forms module
- R11.1 The PDF home lists stored PDFs (name, date, page count, first-page thumbnail, Filled or Original) with an "Open a PDF" button and an empty state. Each PDF can be deleted after a confirmation.
- R11.2 A PDF is opened from the system picker (PDFs reported with other MIME types are accepted when they start with `%PDF-`) and copied into app-private storage. Files over 50 MB, damaged or password-protected files are refused with a message.
- R11.3 Every PDF can be filled in flat mode: text, a date button that inserts today as dd/MM/yyyy, tick and cross marks; items can be moved, resized, edited, deleted, and changes undone and redone. Edits survive rotation and process death.
- R11.4 AcroForm fields (text, checkbox, radio, choice) are highlighted and editable where the platform allows it (Android 15, or Android 14 with SDK extension 13). XFA forms and older builds show a message and keep the flat tools.
- R11.5 "Save a copy" writes a new file and never changes the original. The copy can be shared or saved elsewhere with the system file dialog.
- R11.6 Everything stays on the phone: no network, nothing sent to the AI pipeline, nothing in cloud backup. Settings > Modules says so.
- R11.7 When a single PDF is shared to the app and the module is on, the app asks "Notes or Forms". The answer is not remembered. With the module off, or for other shares, import into Notes is unchanged.
- R11.8 Settings > Modules has "Delete all PDF module data" with a confirmation that shows the size, and reports the size freed. Switching the module off keeps the data.
- R11.9 The bottom bar shows on the PDF home only, not in the editor.
- R11.10 Not included in step 2: voice filling (R13) and "My details" (R14), built later.
- R11.11 One-handed navigation: a one-finger drag that does not start on the selected item scrolls the document, in every mode and tool except the armed Pen (R11.17: one finger draws, two fingers scroll and zoom). Pinch zooms (1x to 4x) and pans, a double tap zooms in on that spot and a second one fits the width. A page indicator ("Page 2/3"), previous and next buttons and a slider move through the document. Zoom and position survive rotation and process death.
- R11.12 A tap places an item only when a tool is armed, and the tool returns to Move after one placement unless it was armed with a long press. A tap on an item selects it, dragging the selected item moves it without scrolling the page. Items are drawn small but can be hit anywhere in a 48 dp square. Arrow buttons nudge the selected item by 1 pt (hold to repeat).
- R11.13 New text is 9 pt, or the size last chosen.
- R11.14 Editor layout (pdf-editor-ux part 2): the page gets the screen. A slim top bar has back, title, undo and redo as icons and an overflow menu (Save a copy, Share, Save as, Full screen, zoom, Tips). A tool strip of icon-plus-label buttons (Text, Date, Tick, Cross, Signature, Pen) sits under the page in portrait, in a left rail in landscape (two columns when one does not fit). Smaller, larger, a font size stepper, edit and delete show in a small floating bar next to the selected item, and only then. Status messages and the usage hint are snackbars. A Full screen toggle hides the bars. At 360 dp wide and font scale 1.3 the page keeps more than 70 percent of the height in portrait. All icons have content descriptions, labels are in English and French. Signature and Pen can be armed. Signature is specified in R11.15 and Pen in R11.17.
- R11.15 Signature (pdf-editor-ux part 3): the Signature tool opens a full-screen pad the first time (a baseline hint, undo, clear, save, a name defaulting to "Signature" or "Paraphe", finger or stylus). Saved signatures are reusable: tapping the tool with some saved shows a chooser with "Manage" and "New signature"; the manager lists, renames and deletes them. A tap on the page with a signature chosen places it (about 140 pt wide). The selected signature is moved by dragging, resized by a handle at its bottom right corner, by a pinch, or by the Smaller and Larger buttons, always with its aspect ratio locked, and is black or blue ink. The Date tool stamps the date next to it. A saved copy draws the signature on a transparent background in the same 150 dpi pipeline as the other items. A signature that is no longer stored shows a red dashed placeholder in the preview and the copy is not saved: the message names it.
- R11.16 Signatures stay on the phone: they live in `noBackupFilesDir/pdf-signatures/`, outside the PDF module folder, are not in the backup, and are never sent to the cloud or an AI call. `overlay.json` only holds a signature id, colour, position and width. The manager says so: "Les signatures restent sur ce téléphone et ne sont pas incluses dans la sauvegarde".
- R11.17 Freehand pen (pdf-editor-ux part 4): the Stylo (Pen) tool draws on the page with the finger: circle an option, cross out, write a short note, sign without a saved signature. A toolbar shows while it is armed: two widths, three colours (black, blue, red) and an eraser. While it is armed one finger draws and two fingers scroll or zoom (a one-time hint says so). A stroke is one undo step, and the eraser removes a whole stroke (one undo step) touched within about 24 dp of its line. Strokes are stored in page points in `overlay.json` (unlike signatures, which are kept outside it), so they stay on the same spot of the page when zooming or turning the phone, and a saved copy draws them with the other items. An `overlay.json` written before strokes existed loads unchanged.

### R12 Providers and models
Built, device test pending: only JVM tests and Robolectric screenshots ran, and nothing was run against the real OpenRouter, Gemini or OpenAI.

- R12.1 Settings > "Providers and models" is one screen for the cloud keys and for the provider and model of each cloud step (speech-to-text, structuring, image reading). A step set to On-device in Settings shows a note and no provider choice.
- R12.2 Each step can use Gemini, OpenAI or OpenRouter. No step is unsupported by a provider today. The screen reads the support matrix (`ProviderSupport`) and says so when a future provider cannot do a step.
- R12.3 The model of each step and provider is a setting. The screen lists a few recommended models first (balanced, cheap, best, with the date they were checked), a field for any other model id, and Reset to the default. The old defaults still apply when nothing is chosen.
- R12.4 A model that does not fit its step (no image input, not a text model, not a speech model, a speech-only model used for text) gets a warning. The choice is still saved and never blocked.
- R12.5 OpenRouter is a provider with its own key. Structuring and image reading use chat completions. Speech-to-text uses `/api/v1/audio/transcriptions`, with the recording cut into WAV clips of 120 seconds.
- R12.6 Each saved key has a "Test key" button. It sends one metadata request that carries no capture content and shows valid, rejected, offline or provider problem. It is refused while "Privacy: on-device only" is on.
- R12.7 For OpenRouter, "Browse models" lists the live catalogue for the step, with search, price per million tokens, context size and the time it was read. It is kept in a file, works offline from that file, and is refreshed on demand or after a day. While "Privacy: on-device only" is on, the saved list is shown and no request is made.
- R12.8 A setting, on by default, asks OpenRouter to use only endpoints that do not store or train on prompts (`data_collection: deny`). Some models then have no endpoint and fail with an error. The user can turn it off.
- R12.9 Provider and model choices, the data setting and keys are not in backups.
- R12.10 AWS Bedrock is not offered (see `decisions.md`).

### R13 Voice filling of forms
Built, device test pending: only JVM tests and Robolectric screenshots ran. Nothing ran against a real `PdfRenderer` text layer, the on-device model, a microphone or a cloud provider. The accuracy of a 2B on-device model for mapping speech to form fields is unproven. The review sheet (R13.5) is the safety net: nothing is written to the form before the user accepts it. Screenshots in `docs/pr-screenshots/pdf-voice-fill/`.

- R13.1 In the PDF editor, "Remplir en parlant" ("Voice filling") is in the overflow menu and, in landscape, the last button of the tool rail. A separate tool, "Dicter" (Dictate), speaks into one text item at a time.
- R13.2 The app reads the form before it records. AcroForm fields come from the engine. A flat form is read from the text layer (labels ending with a colon or dotted leaders, groups of options with a box glyph). A scanned PDF with no text says so at once and offers dictation into text items only.
- R13.3 The user may record one or several statements (each up to the dictation limit), then taps Fill. The audio is transcribed by the speech-to-text step as configured. A fourth step, "form filling", maps the transcript to the targets. It is on-device by default and never falls back to a cloud provider on its own.
- R13.4 When no model is installed and no provider was chosen, the app offers to install a model or choose a provider. Nothing is sent. The first time a cloud provider is used, a disclosure names the provider and what is sent.
- R13.5 A review sheet lists the proposed values per page, each with the words the user said. Values that were not found as said are marked "À vérifier" ("To check") and start skipped. Each item can be skipped, accepted or edited. "Tout appliquer" ("Apply all") accepts every unflagged item and leaves flagged ones as the user set them, and says so. A choice is flagged, not dropped, only when the words quoted share a word or the first four letters of a word with the option. Only accepted items are applied.
- R13.6 Applying writes AcroForm values through the engine and places flat values as text and tick items on the page in one undo step. Ticks whose box was not found, values with no writing area and values squeezed into a small space are listed in the result, in the language of the app. Texts and ticks can then be moved and edited like the others. "Undo all" takes back the texts and ticks only; values written into AcroForm fields stay, and the result says so.
- R13.7 The proposed values are checked against the transcript before they are shown (`FillValidator`). Ids that are not targets, duplicates, values that were not said and choices that are not options are dropped.
- R13.8 Privacy: the audio file lives in the cache folder and is deleted when the transcription ends, fails or is cancelled. The statements, targets and values stay in memory and are dropped on cancel or apply. They are not saved, logged, or put in a backup. With "Privacy: on-device only" on, or no key, a cloud request is refused before any network I/O (N4).
- R13.9 With a cloud provider, the transcript and, per target, an id, its kind, its label and its option labels are sent. The PDF, the page image, rectangles and existing values are not. With the device model, nothing leaves the phone. The speech step has its own mode: audio leaves the phone only when speech-to-text is set to Cloud.
- R13.10 All texts are in English and French and hold at 360 dp, font scale 1.3 and in landscape.
- R13.11 Not built: a vision pass over a rendered scanned page. The saved details of R14 are used by voice filling as names only (R14.9).

### R14 Saved details ("Mes informations") and their privacy rules
Built, device test pending: only JVM tests and Robolectric screenshots ran. The Android Keystore, the biometric prompt, the device credential and FLAG_SECURE on a real screen cannot run on the JVM. Screenshots in `docs/pr-screenshots/form-profile/`.

- R14.1 "Mes informations" ("My details") is in the PDF forms module, reachable from the PDF home and from "Pour qui ?" in the editor. It lists people (me, partner, child, other adult) with an add button.
- R14.2 The editor of a person has the sections Identité, Contact, École, Santé and Administratif with the standard fields of the catalogue (`assets/profile/standard-fields.json`, 40 fields). "Ajouter un champ" adds any other standard field of the section or a field of the user's own. A field and a person can be deleted. "Copier depuis une autre personne" copies the address and home phone (and optionally the health and administrative details) without replacing what is filled. A new child starts with the address of the first adult.
- R14.3 Gentle checks, never blocking: phone (10 digits, or +33, shown in groups of two), postal code (5 digits), email, date (day/month/year, stored ISO), name, and a social security number of 15 digits with a soft warning when it is not.
- R14.4 "Supprimer toutes mes informations" asks for confirmation and erases the file and its safety copy. When the file cannot be read and the safety copy can, "Restaurer la copie précédente" puts the copy in place (the unreadable file is kept as `profile.enc.unreadable` until "delete all").
- R14.5 Storage: one encrypted file on the phone, outside Room and outside every backup. The screen says that the details are not restored on a new phone and must be entered again.
- R14.6 The screens of the details, their dialogs, "Pour qui ?" and a review sheet with saved values use FLAG_SECURE: no screenshot, no screen recording, blank picture in recent apps.
- R14.7 Optional lock, on by default when the phone has a screen lock and off otherwise (until the user chooses): "Verrouiller avec le code ou l'empreinte de l'appareil". When on, the whole profile is behind the device code, fingerprint or face, both when the details are opened and when they are used to fill a form, with a 2 minute window. Turning the lock on or off asks first. A phone with no screen lock cannot turn it on. If the screen lock is removed after the lock was turned on, the details stay closed but the screen offers "Désactiver le verrouillage" and "Supprimer toutes mes informations".
- R14.8 "Remplir avec mes informations" is next to "Remplir en parlant" (overflow menu, landscape rail). "Pour qui ?" lets the user choose one or several people in order (the child, then parent 1 and parent 2). The labels of the form are matched on the phone, with no model and no network, and the values go to the review sheet with their source (`Mes informations › Léa › Nom`). Weak matches and an empty allergies field are "À vérifier" and start unticked. The sheet offers "Inverser les parents" (swap the columns) and "Compléter en parlant" (voice for what is left). When the voice and the saved details propose different values for the same label, the row shows both ("Enregistré : …" with its source, "Dit : …" with the quote) and "Ignorer ce champ"; the saved value is selected and ticked by default, so "Tout appliquer" and the Appliquer count use it, and the spoken value needs a deliberate tap. A weak saved match stays unticked. Values equal after ignoring case, accents, spacing and date or phone format are not a conflict: one row notes both sources. Exactly one value per field is written, in one undo step. This rule is for the saved-details versus voice conflict only.
- R14.9 No cloud use: the saved values are never sent to a provider. With an on-device form filling step, the model may be told the names and roles of the chosen people (`Léa (child)`), never a value or a field name. A cloud step gets nothing from the profile, and the review sheet says so.

### R15 Expenses
Built, device test pending: only JVM tests and Robolectric screenshots ran. Nothing ran with a real microphone, camera, Google code scanner or notification permission.
- R15.1 An optional module "Expenses" (Settings > Modules) follows the money spent each month: amount, title, category, date, quantity and where the entry came from (text, voice, barcode, receipt).
- R15.2 Text entry reads a line such as "coffee 1.50" or "hier pain 1,10" (English and French) into amount, title, quantity, category and date. The fields stay editable and a field changed by hand is not overwritten.
- R15.3 Voice entry uses the system speech recogniser behind a microphone button, asks for RECORD_AUDIO at first use, prefers the on-device recogniser, falls back to the system speech screen, and feeds the transcript to the same parser. It never uses the notes recording service. Nothing is saved before the user confirms.
- R15.4 What was bought is remembered (by barcode or name, last unit price, category, count) to suggest categories and prices and to match scanned barcodes. There is no "Bought before" list in the UI.
- R15.5 A monthly budget can be set overall and per category, with a warning percent. A budget at or above the warning percent, and a budget over its limit, each alert once per month: an in-app banner always, and a notification when POST_NOTIFICATIONS is granted.
- R15.6 An overview shows the spent total, a category donut, budget progress, a daily line, six month bars and top items. Charts have a text summary for TalkBack.
- R15.7 Barcode scan uses the Google code scanner (EAN-13, EAN-8, UPC-A, UPC-E, QR). A known code prefills name, last price and category. A new code asks for a name and a price once and remembers them when the expense is saved. There is no network product lookup.
- R15.7a The currency can only be changed while no expense and no budget exists. Amounts use the minor unit digits of the currency. When voice entry has no on-device recogniser, the sheet says the voice may be sent to the recogniser provider.
- R15.8 A receipt image (camera or picker) can be attached to an expense, kept in app-private storage `files/expenses/receipts`, shown as a thumbnail and full screen. The file is deleted with the expense once the undo time has passed, when it is replaced or removed in an edit, and by "delete all data".
- R15.9 The database rows and the receipt folder are part of the backup and restore (R11). Expense data is never sent to a cloud provider, with one exception: a receipt image is sent to the provider of the step "Read images" when that step is set to Cloud (R15.11, N4).
- R15.10 Not built: a network product lookup, multi-currency conversion, export to CSV.
- R15.11 A receipt image is read with the existing image reading step (`ProviderRegistry.imageReader()`), so the providers settings decide: on-device model, or the cloud provider with its key, never a silent fallback (N4). The reading runs in the background (R15.15), right after a new image is attached in the add sheet and again with the button "Read the receipt". A pure parser (English and French) takes the total (keywords such as total TTC, net à payer, amount due; subtotal, tax and change lines are skipped), the merchant as the title, the date and a category. Only the fields the user did not touch are filled, and the user confirms by saving. Each failure (no key, on-device only, no on-device model, network, file too large, unsupported type) shows its own message and leaves the form for manual entry.
- R15.12 The add sheet does not lose an entry by accident. A swipe down, a tap outside or Back with typed or read data asks first. A receipt that is attached and not yet saved survives the restart of the app that the camera app can cause (the cleanup of unused receipt files keeps files younger than 24 hours). The file of a pending receipt (R15.15) is never removed by the cleanup, whatever its age.
- R15.13 Voice entry: the Stop button ends the listening and still delivers the phrase heard. The recogniser language is the speech language of the settings, or the app language when it is on auto. When the on-device recogniser lacks the language, the default recogniser service is tried once, unless "on-device only" is on. Each failure (permission, no recogniser, network, language, nothing heard) has its own message.
- R15.14 The default date of a new expense is today's date on the phone (device time zone), and a typed word such as yesterday is relative to it.
- R15.15 Background reading of receipts. Reading a receipt with a local model can take minutes, so it does not depend on the screen. Attaching a new receipt creates a pending receipt (stored in the database, included in backup and restore) and queues the reading with WorkManager, which keeps running when the user leaves the app. A pending receipt is running, done or failed (with the same per-problem messages as R15.11, and a Try again action). When the reading ends the user gets a notification (when the notification permission is granted; the screen shows the pending receipt in any case). Tapping it opens the Expenses screen with the receipt prefilled. The Expenses screen lists the pending receipts in a "Receipts to check" section. The user opens one, edits the fields and saves it, which adds the expense to the others and removes the pending receipt, or discards it, which deletes the pending receipt and its file. Pending receipts survive a restart of the app or the phone (a reading cut short is queued again at the next start). The provider choice, on-device mode and "on-device only" apply as in R15.11. Status: built and unit tested, not verified on a device (foreground service on Android 14, notification, a real local model).
- R15.16 Editable categories. The default categories are general ones: Food, Groceries, Transport, Housing, Health, Leisure, Other (translated). "Water" is no longer a default.
  - R15.16a A Categories screen, opened from a button next to Budgets, lists the active categories. The user can add a category, rename any category (a default one then shows the typed text) and remove one after a confirmation that says past expenses keep the name.
  - R15.16b A name is trimmed and must not be empty or the same as another active category (ignoring case, accents and a plural "s"). The last active category cannot be removed. Each refusal shows its own message.
  - R15.16c Removing archives the category: it is no longer offered in the add sheet, the budgets screen or the parsers, and its budget is deleted. The expenses, the remembered purchased items and the charts that use it keep it and show its label. Adding a name equal to a removed category brings it back.
  - R15.16d The text and receipt parsers use the active categories: a word equal to a category label picks it, otherwise the default keywords of the default categories still active apply (also after a rename). The words for water (water, eau, Evian...) no longer pick a category.
  - R15.16e An update keeps every expense. The former "Water" category is archived, not deleted, so existing expenses still show "Water" or "Eau". Category changes are part of the backup, and a backup made before this version restores the same way.
- R15.17 PDF and text receipts. The receipt picker also takes a PDF or a plain text file (not only images). The kind comes from the file extension (`jpg`, `png`... image, `pdf`, `txt`); there is no schema change and old receipts count as images. A text file and a PDF with a text layer are read on the phone with `ReceiptTextParser`, and nothing is sent to a provider. A scanned PDF (no usable text) has its first 3 pages drawn at up to 1600 px and read with the image reading step (R15.11), so only then does the provider choice apply and the pages may go to the cloud when that step is Cloud (N4). Limits: 14 MB per file, 5 pages for the text layer, 3 pages for a scan, 200 KB of text. Password protected, damaged, empty, wrongly encoded or too large files each show their own message (EN and FR) and leave the form for manual entry. The thumbnail and the full screen view show the first page of a PDF or a text preview, and "Open with another app" hands the file to another app through the FileProvider. Backup, restore, the cleanup and the background reading (R15.15) work as for images. The PDF text layer needs Android 15 (API 35) or newer; on Android 14 every PDF is treated as a scan. Status: built and unit tested, not verified on a device (`PdfRenderer`, the text layer, the viewer and the external open).
- R15.18 Receipt total and line items. The total of a receipt is read from the paid line ("Montant du", "Net a payer", "Total TTC", card payment line), not from loyalty, balance, change or VAT lines, so a supermarket receipt gives the paid amount (14944 minor units, not a stray 30,40). Each product is recorded as a line: name, quantity (pieces, or a weight with its unit), unit price, line total and the discount that belongs to it with its printed percent (for example "2EME A -60%" on the second mascarpone). Lines are stored with the expense (Room v9, `receipt_line`) and with a pending receipt (`pending_receipt_line`), shown and editable in the add sheet, and included in the backup because the whole database is.
- R15.19 Sum check. A check in code (`ReceiptCheck`) tests that lines minus discounts equal the paid total (tolerance of 1 minor unit per discount and per weighed line for shop rounding), that quantity times unit price equals the line total, that a percent matches its amount, and, when the receipt prints them, that the VAT recap and the "articles vendus" count agree. The sheet shows the difference live so the user can fix the lines before saving.
- R15.20 AI reading of line items. When the user has chosen a mode for the step "Answering" in the providers settings, the receipt text (read from an image or scanned PDF by the image reader, or taken from a text file or a PDF text layer) is sent to that step's text model, cloud or on-device, to list the products as strict JSON. The reply is validated in Kotlin (integers in minor units, positive quantity, discount not above its line, percent 0 to 100); an invalid reply is retried once, then the offline parser's lines are kept. The check of R15.19 runs on the answer: on a mismatch the model gets one retry with the difference and the offending lines; if the lines still do not add up they are kept and the sheet shows the difference as a warning. "On-device only", a missing key, a missing model or no choice for the step never send the text anywhere and never fall back to the cloud: the offline lines stay.
- R15.21 Product inventory and forecast. A "Products" screen (button next to Categories and Budgets) keeps a monthly inventory of the products read from receipts, for statistics and a forecast of the next month. Interpretation: only receipt lines (`receipt_line`) are counted. An expense without lines, even with a quantity, adds nothing, and nothing is read from a title. The inventory is per month: for the selected month it lists each product and unit with the quantity (pieces and each weight unit such as kg are never added together), the number of purchases (receipts), what was spent after discounts, the average and the last unit price, the price change in percent between the two latest months with a purchase, and the discounts saved. A month without receipt lines shows an empty state. A product has a detail sheet with rename, merge into another product (later receipts with the merged name land on the target), category (a product category replaces the expense category in the figures, an archived category keeps its label), the linked barcode, and charts of quantity and spend of the last 6 months and of the unit price history. Statistics show the top products by spend and by quantity (one chart per unit). The forecast for the month after the selected one is, per product and unit, the weighted average of the quantity and the spend of the up to 6 months before it, the latest month weighing 6 and the oldest 1. A month without purchase counts as zero only once the product was first bought. A product with fewer than 3 months of history gets a "Low history" badge, and a product bought in at least half of its months (with at least 2 months) is listed as probably to buy. The expected spend per category is shown against the category budget. Deleting an expense removes its lines from every figure, and the data is part of the backup (the whole database). Not built: a product lookup on the network, stock levels (no consumption is recorded), prices per shop. The overall budget is not compared as if it were the real spend: the forecast covers receipt products only, so the bar against the overall budget is labelled as understating the real spending. Status: built and unit tested, not verified on a device.

- R16 Cards of kind idea, to-do and note, checklist and event date (step 1 of to-dos, notes and calendar).
  - R16.1 Every card has a kind: Idea, To-do or Note. Existing cards and every capture made without the composer (widget, tile, share, quick capture, recording service) are Ideas, so their behaviour does not change. The composer has a single choice selector (Idea, To-do, Note) before saving; the kind is stored with the capture and copied to the card the pipeline makes. The user can change the kind later on the card detail.
  - R16.2 Any card can have a checklist. The user adds, ticks, edits, deletes and reorders items by hand (up and down buttons, no drag), and can set or remove a due date per item, with or without a time. A date without a time counts for the whole day (stored at 09:00 local, the later reminder time). Done items are struck through and counted ("2/5"). A late item shows in the error colour. The checklist is open for a To-do and a collapsed "Add checklist" for an Idea or a Note without items.
  - R16.3 Any card can have an event date: start, optional end, all day.
  - R16.4 In step 1 the pipeline structured a To-do or a Note with the idea prompt and items were entered by hand; since R17 the AI suggests them. The card stays in the Inbox until the user sets its status to Kept (Gardée). Due dates only become reminders for kept cards (later step); the card detail says so.
  - R16.5 Task texts are searchable (a match shows as a note match). Merging moves the tasks of the absorbed card after those of the kept card, the kept card's kind wins, the kept card's event wins unless it has none, and undo restores everything. A re-read never removes or changes tasks, kind or event dates. The library shows the kind of a To-do or Note and the "2/5" progress.
  - R16.6 Backup copies the whole database, so tasks travel with it. A backup of schema 9 restores and is migrated to 11; a newer one is refused.
  - Status: built and unit tested, not verified on a device.
- R17 AI suggestions for tasks and dates (step 2 of to-dos, notes and calendar).
  - R17.1 For a To-do or a Note capture, the structuring step also returns tasks (text, optional due date) and, when the user names a meeting or occasion with a date, an event. A To-do lists every actionable item as a task. A Note gets tasks only for explicit follow-ups. An Idea is structured exactly as before, with the same prompt and schema.
  - R17.2 The model returns dates as ISO-8601 local text (a day, or a day and a time) plus the words the user used. The phone resolves the date in code against the capture time and the time zone of the phone, in English and French ("tomorrow", "demain", "next Tuesday at 3pm", "mardi prochain à 15h", "in 3 hours", "dans 2 jours", "24/06"). A model date more than one day before the capture is not trusted and the words are used instead. A date with no time is a whole-day date. The model is never asked to do date arithmetic and never gets a date it has to invent.
  - R17.3 Nothing about tasks or event can fail a capture. A reply with no tasks, malformed tasks or a malformed event gives a normal card. Small on-device models may answer with plain strings, one object instead of a list, or a cut-off reply: the parser reads what it can.
  - R17.4 The card stays in the Inbox. Tasks and dates are suggestions the user can edit, and the card detail says "Suggested by AI. Check the tasks and dates, then set the status to Kept." Reminders are only for kept cards, so nothing notifies before the user confirms.
  - R17.5 Privacy is unchanged. The same provider and mode as for ideas are used, "Privacy: on-device only" blocks the cloud as before, and the only extra data sent is the capture date, time and time zone of the phone. This is sent to the cloud provider with the content of a to-do or note capture (not an idea).
- R18 Add to calendar and library filters (step 3 of to-dos, notes and calendar).
  - R18.1 A task with a due date has an "Add to calendar" button, and so does the event date of a card. It opens the phone's calendar app on a new event with the title, start, end and a description (card title and summary, at most 500 characters). The user saves it there. A task with a time lasts one hour, a day-only task or an all-day event is an all-day event.
  - R18.2 The app asks for no calendar permission and never reads or writes the calendar data. It cannot know whether the user saved the event, so it stores nothing about the hand-off. With no calendar app the app shows "No calendar app found" and does not crash.
  - R18.3 The home list has chips All, Ideas, To-dos and Notes (one choice) and a "Due soon" toggle (an open task due within 7 days or already late, archived cards left out). They combine, each combination has its own empty message, they survive a rotation, and they do not change the search filters or the card status.
  - Status: built and unit tested with fake providers. Not run against a real Gemini, OpenAI or OpenRouter account, and the accuracy of an on-device 2B model on tasks and dates is not known.
- R19 Reminders for task due dates (step 4 of to-dos, notes and calendar).
  - R19.1 An open task with a due date on a card whose status is Kept (Gardée) gets a notification. A task with a time is reminded at that time, a task with a date only at 09:00 local time that day. Nothing is reminded for a card in the Inbox or Archived, a done task, a task without a date, or a date already in the past when it is saved (no notification for a task already overdue). The card detail says "Reminders start once you set the status of this card to Kept".
  - R19.2 Delivery is inexact. Reminders use WorkManager, not exact alarms. A reminder can arrive minutes late, and later in Doze or battery saver. The app does not declare SCHEDULE_EXACT_ALARM or USE_EXACT_ALARM and has no boot receiver of its own. This trade-off is accepted so the app needs no special permission. (WorkManager's own library manifest adds RECEIVE_BOOT_COMPLETED to the merged manifest so it can restore its work after a reboot. The app does not use it directly.)
  - R19.3 Every change plans the reminder again: setting, changing or removing a due date, ticking or unticking a task, deleting a task, deleting a card, changing the card status, merging cards and undoing a merge. A reminder that fires after its task changed does nothing, because the worker reads the task and the card again. All reminders are planned again at each app start (after a restore or a force stop) and when the phone reports a time zone or clock change (`TIMEZONE_CHANGED`, `TIME_SET`, no permission needed), so a date-only reminder fires at 09:00 in the new zone.
  - R19.4 Notifications need the POST_NOTIFICATIONS permission. The first time the user sets a due date without it, the app asks. If it is refused, the date is saved, nothing crashes, and the card detail shows "Reminders are off: notifications are not allowed for this app" with a button that opens the notification settings of the app. A reminder that fires while the permission is off is dropped, with no retry: allowing notifications later does not bring it back, and only reminders planned afterwards (a new date, an edit, the next app start for a date still in the future) are delivered.
  - R19.5 Tapping a reminder opens the card. Completing or deleting the task removes a notification already shown.
  - Status: built and unit tested (planner, worker, scheduler with the WorkManager test driver, repository calls). Not run on a device: see docs/tasks.md.

- R20 Hide archived and completed cards (library and search).
  - R20.1 A card is hidden when its status is Archived, or when it is a to-do with at least one task and no open task (completed). Ideas and notes are never completed, whatever their tasks. A to-do with no task is not completed. Completion is worked out from the tasks, so ticking a task again or adding one brings the card back at once.
  - R20.2 The home list leaves hidden cards out by default. When some are hidden it says "N hidden (archived or completed)", counting the hidden cards that match the kind and Due soon chips. An "Archived and completed" chip shows them, with their usual status label and progress. The chip survives a rotation. When every card is hidden the empty message says so instead of the first-use text.
  - R20.3 Search (keyword and by meaning, with or without a query) leaves hidden cards out by default and has an "Archived and completed" chip. The chip counts as an active filter and "Clear all" resets it. Choosing Archived in the Status chip shows archived cards without the new chip. Completed to-dos need the chip, so choosing only Kept shows kept cards that are not completed.
  - R20.4 "Ask my ideas" answers from the whole library, hidden cards included. Related suggestions skip hidden cards, and cards the user linked stay listed (and can be merged). Reminders and Due soon are unchanged: a completed card has only done tasks, and archived cards are not Kept.
  - R20.5 No stored flag, no new status and no database migration (version stays 11). Nothing leaves the phone because of this feature.
  - Status: built and unit tested. Not run on a device: see docs/tasks.md.

### Learn module (R21 to R52)
Specified in `docs/learn.md`. Status: not started. Nothing is built and nothing is tested on a device. Every requirement below is "device test pending" once built.

- R21 Module switch and tab (learn.md section 1).
  - R21.1 Settings > Modules lists "Learn" with a switch and a one-line description, like PDF forms and Expenses (R10.1).
  - R21.2 With the switch on, the bottom bar shows a Learn tab next to Notes. The bar shows only on the top-level Learn screen (R10.4).
  - R21.3 With the switch off, the tab is hidden, the app behaves as before, and the Learn data is kept (R10.7).
  - R21.4 The share target offers a third choice, "Learn", next to Notes and Forms, only while the module is on.
- R22 Own database and deletion (sections 1 and 10).
  - R22.1 Learn stores its data in `LearnDatabase`, a Room database separate from `IdeasDatabase`. Every table has a `profile_id`.
  - R22.2 Settings > Learn has a "Delete all Learn data" button. After a confirmation it deletes every Learn row and file, and leaves Notes, Forms and Expenses untouched.
  - R22.3 The database has exported schemas and a migration test for every version after the first.
- R23 Learner profiles (section 3).
  - R23.1 A profile has a name, avatar, level (school grade), XP, streak, review history and setting overrides. Each profile has its own skill trees.
  - R23.2 A profile picker opens with Learn. Switching profiles needs no password.
  - R23.3 A profile is separate from the encrypted "My details" profile of R14. A link between the two is optional and off by default.
  - R23.4 A child profile starts with: on-device only, simpler explanations, a daily time cap of 30 minutes (confirmed), no URL import, generated cards reviewed by a parent.
- R24 Parent PIN (section 3).
  - R24.1 A parent PIN, or the phone's biometric prompt, is required to open a profile marked adult, to change a child's settings and to delete a profile.
  - R24.2 The PIN is stored hashed with a salt and is never backed up or logged.
  - R24.3 Five wrong PINs in a row lock the prompt for 5 minutes.
- R25 Module settings per AI step (section 6).
  - R25.1 Settings > Modules > Learn > Settings is a separate screen. It has its own provider, model and key for each step: card and quiz generation, document reading, answer grading, tree scaffolding, tutor and hint, translation, embeddings.
  - R25.2 The screen never reads or changes the settings of Notes, Forms or Expenses. "Copy keys from Notes" is the one action that reads them, and it runs only when the user taps it.
  - R25.3 Keys use separate `SecretStore` aliases and are never backed up.
  - R25.4 Providers are on-device Gemma, OpenRouter, OpenAI and Gemini. OpenAI model ids are typed by the user. No model id is hard-coded: the OpenRouter list is read at run time, and `CloudRecommended.kt` holds the recommended ids per step with the review date in a comment.
  - R25.5 Defaults match the table in learn.md section 6. Embeddings are off.
- R26 On-device setting (section 6).
  - R26.1 The module has a setting with three values: Follow app setting, On-device only, Allow cloud. Adult profiles default to Follow app setting. Child profiles default to On-device only.
  - R26.2 The module value takes precedence over the global "Privacy: on-device only" switch in both directions. With On-device only, no Learn step reaches a cloud provider even when the global switch is off. With Allow cloud, Learn steps may reach a cloud provider even when the global switch is on.
  - R26.3 The value applies only to Learn. Notes, Forms and Expenses behave as before.
- R27 Privacy confirmations (section 6).
  - R27.1 Choosing Allow cloud while the global switch is on opens a dialog that names what is sent and to whom. Nothing changes until the user confirms.
  - R27.2 Before the first cloud use, a dialog shows what is sent, to whom and the estimated cost. It appears again when the provider changes.
  - R27.3 A child profile cannot choose Allow cloud without the parent PIN (R24.1).
- R28 Learning defaults (section 6).
  - R28.1 The defaults for adult and child profiles match the table in learn.md section 6: target retention, new cards per day, max reviews per day, session length, interleaving mix, quiz size, difficulty, generated cards review, reminders, streak freeze.
  - R28.2 Each value can be changed per profile. Reminders stay off until enabled.
- R29 FSRS-6 scheduler (section 13).
  - R29.1 The scheduler is our own Kotlin code, written from py-fsrs (MIT) or fsrs-rs (BSD-3-Clause). No code is copied from FSRS-Kotlin.
  - R29.2 It uses the 21 default parameters, four ratings (Again, Hard, Good, Easy) and a default desired retention of 0.9. Fuzz, the maximum interval and same-day short-term scheduling are settings.
  - R29.3 Each card stores stability, difficulty, due date and lapses.
  - R29.4 JVM tests replay recorded py-fsrs reference outputs and match them within 1e-6 on stability and difficulty.
  - R29.5 The copyright and licence notices are in `app/src/main/assets/licenses` and in the README "Third-party licences" section.
  - R29.6 There is no optimizer in v1.
- R30 Review sessions (section 7).
  - R30.1 The answer stays hidden until the user commits.
  - R30.2 The user rates confidence before the answer shows. An overconfident miss shows a calibration note.
  - R30.3 A session stops at the session length or the daily caps of R28. It then shows a break prompt. A review on the day after a session earns a bonus.
  - R30.4 Each skill has 5 to 9 atomic cards. A skill is mastered when its chunk is stable, and mastery unlocks the parent skill.
  - R30.5 A worked example shows only after the user submits an attempt.
  - R30.6 Scheduling, sessions and XP make no AI call.
- R31 Interleaving (section 7).
  - R31.1 The session builder mixes cards from 2 to 4 sibling skills. The default mix is 3 for adults and 2 for children.
  - R31.2 A session with fewer sibling skills than the mix uses the skills available.
  - R31.3 Interleaving can be turned off in the profile settings.
- R32 Difficulty levels (section 7).
  - R32.1 The levels are Recognition (multiple choice), Recall (free text), Apply (scenario) and Transfer (new context).
  - R32.2 A level unlocks on a success rate and a minimum stability. The values are constants in one place and are tuned after device use.
  - R32.3 With difficulty set to Auto the app picks the level. The user can fix a level.
- R33 XP and streaks (section 7).
  - R33.1 A review earns XP weighted by its difficulty level and by how overdue the card was.
  - R33.2 Repeating the same quiz on the same day gives diminishing XP. The third repeat earns less than the second.
  - R33.3 Skill levels run from 0 to 5.
  - R33.4 A streak counts days with at least one completed session. A missed day uses a streak freeze when one is left (1 per week for adults, 2 for children). Without a freeze the streak resets to 0.
- R34 Skill detail screen (section 2).
  - R34.1 A leaf skill opens a screen with Contents and Quizzes on the left, XP on the right and a summary at the bottom, in portrait on a phone.
  - R34.2 Each content item shows its state: done, in progress or locked.
  - R34.3 The screen shows "Review N due" and a Quiz button. The Summary lists the sources with their licence (R40.3).
  - R34.4 After a long read with no quiz, the screen nudges the user to start a quiz. There is no highlight tool.
- R35 Wheel navigation (section 2).
  - R35.1 A domain shows as a circle of sectors. Each sector shows mastery as a fill level and a decay ring when reviews are overdue.
  - R35.2 Deeper levels are outer rings. Tapping a sector with children re-centers the wheel on it. Tapping a leaf opens the detail screen (R34).
  - R35.3 A breadcrumb and the back gesture go up one level.
  - R35.4 The selected sector and level survive rotation and process death.
- R36 Domain map (section 2).
  - R36.1 The map is drawn with Compose Canvas and a perspective projection. Each domain is a shaded orb scaled by depth with an XP ring.
  - R36.2 Dragging rotates the map and layers move with parallax. Tapping an orb flies the camera in and opens the wheel (R35).
  - R36.3 Acceptance check: smooth scrolling and rotation with 200 nodes on a Galaxy S23. The 200-node threshold is a starting value to confirm. If the check fails, a new task opens for Filament or SceneView. The tree data and navigation state stay the same.
  - R36.4 Search and "jump to skill" reach any node without navigating the map.
- R37 Accessibility of the map (section 2).
  - R37.1 The map and the wheel have a list view with the same nodes, readable with TalkBack.
  - R37.2 A reduced-motion setting turns off the fly-in, the parallax and the rotation inertia. It follows the system animation setting by default.
  - R37.3 Charts and rings have a text description.
- R38 Ingestion (section 9).
  - R38.1 Inputs are: share target (PDF, image, text), file picker, camera scan (reusing the M3 camera code), pasted URL and pasted text.
  - R38.2 PDFs use `PdfImporter` and `PdfEngine`. On Android 14 a PDF is read as scans.
  - R38.3 A URL is fetched, its main text extracted, and robots.txt respected. The privacy setting and child profiles can block URL import.
  - R38.4 The pipeline is: extract, clean, split by heading, propose atomic facts, generate cards and quizzes, review screen.
  - R38.5 A preview step shows the headings and generated summary of a source before its cards are created.
  - R38.6 Every card keeps a citation to its source passage. The prompt forbids facts absent from the source.
  - R38.7 Uploads stay on the phone. Source text is not republished.
- R39 Review before cards go live (sections 6 and 9).
  - R39.1 Generated cards have the status "pending" and do not enter review sessions until accepted.
  - R39.2 The review screen lets the user accept, edit or reject each card, with "accept all".
  - R39.3 For a child profile, only a parent (PIN, R24.1) can accept.
  - R39.4 A failed generation leaves the source with an error and a retry button, and creates no card.
- R40 Source licences and attribution (section 12).
  - R40.1 Every source row stores: licence id, attribution text, URL, retrieval date, a "changed" note, a `share_alike` flag and a `non_commercial` flag.
  - R40.2 A source with an unknown licence makes its cards private to the profile, and they cannot be exported.
  - R40.3 The card detail shows the attribution and licence. Licences are read per source, and never assumed from the site.
  - R40.4 MDN code samples are never copied into cards.
  - R40.5 OCW-derived cards are flagged non-commercial. OpenStax-derived cards are flagged non-commercial and share-alike unless the book's own licence says otherwise.
  - R40.6 An exported deck from a CC BY-SA or CC BY-NC-SA source carries the same licence and the attribution list.
  - R40.7 No third-party text is bundled in the repository.
- R41 Field language and translation (section 5).
  - R41.1 Each field has a content language, French or English, that the user can change.
  - R41.2 After a language change, or an import in the other language, the AI proposes translations of titles, summaries, cards and quizzes with the Translation step.
  - R41.3 A side-by-side review shows the original and the translation. Each item is accepted, edited or rejected, with "accept all".
  - R41.4 The original is kept. A translated card links to it with `translation_of`. Only accepted translations enter review sessions, and review history is kept per card version.
  - R41.5 The privacy rules of R26 and R27 apply to translation.
- R42 Curriculum packs (section 4).
  - R42.1 A curriculum pack is a JSON file with an id, country, language, levels, subjects and skills with prerequisites and suggested difficulty levels. Its meta says where it comes from. `meta.kind` is optional. A pack without it loads.
  - R42.2 The French pack is an indicative example, not the French system. Its `meta.kind` is `indicative-example`, and the UI shows the label "Indicative example" wherever it is listed or chosen. It covers école élémentaire (cycles 2 and 3), collège (cycle 4) and lycée, with subjects as domains and chapters as skills.
  - R42.3 The bundled example holds only titles, cycle and grade, subject, prerequisites and suggested difficulty written by the project. No text is copied from official programmes.
  - R42.4 Adding another education system is importing a pack file, with no code change. A test loads a second sample pack to show this.
  - R42.5 A pack with a missing prerequisite or a cycle in its prerequisites is rejected with an error that names the skill.
  - R42.6 Not verified: the reuse terms of the official programmes (learn.md section 12). They do not block this requirement.
- R43 Tree scaffolding (section 9).
  - R43.1 For a new field, the Tree scaffolding step proposes a tree of skills with prerequisites over 3 to 4 levels, and reusable sources.
  - R43.2 Nothing is created until the user approves. The user can edit or remove any proposed node first.
  - R43.3 The tree can be proposed from a document text given by the user or tutor (R52.3). The prompt contains that text, the level, the subject and the language, and tells the model to add no structure that the document does not contain.
- R44 Teach-back (section 8).
  - R44.1 A "teach-back" prompt asks the user to explain a skill in their own words.
  - R44.2 The Answer grading step marks it, on-device by default, and the result feeds the skill's review state.
- R45 Confusion button (section 8).
  - R45.1 An "I don't get this" button on a card flags the card and opens the Tutor and hint step.
  - R45.2 A flagged card stays flagged until the user clears it or answers it correctly twice.
- R46 Session options (section 8).
  - R46.1 A "hard first" option puts the hardest skill first. It is on by default for adults.
  - R46.2 Lapsed and low-stability cards weigh more in the session builder.
  - R46.3 A per-day session counter is shown.
  - R46.4 An optional "shutdown time" reminder is off by default.
- R47 Daily learning log (section 8).
  - R47.1 An optional log per profile holds: what I learned today, what I recalled, sessions done, sleep hours and an optional place.
  - R47.2 The log is never sent to a cloud provider and is not shown to any AI step.
- R48 Family challenge (section 8).
  - R48.1 An optional challenge runs between profiles on the same phone as a shared quiz. There is no chat.
  - R48.2 A child profile joins only with the parent PIN (R24.1).
- R49 Badges and boss quizzes (section 7).
  - R49.1 Badges cover calibration accuracy, interleaved sessions and comebacks.
  - R49.2 A boss quiz covers a whole subtree and unlocks on the mastery of its leaves.
- R50 Backup inclusion (section 1).
  - R50.1 `LearnDatabase` is included in backup and restore, for all profiles.
  - R50.2 Keys and the parent PIN hash are not backed up (R25.3, R24.2). After a restore the user sets the PIN again.
  - R50.3 A test restores a backup taken with Learn data and compares row counts.
- R51 Translations (section 1).
  - R51.1 Every Learn UI string exists in English and French in the string resources.
  - R51.2 A test fails when a Learn string is missing in one language.
  - R51.3 Roborazzi screenshots exist in both languages in `docs/pr-screenshots/learn/`.
- R52 Curriculum provided by the user or tutor (section 4).
  - R52.1 A profile starts with no curriculum. No pack is applied unless the user, a parent or a tutor chooses one.
  - R52.2 Import: the user picks a JSON pack file. Files over 2 MB are rejected. A file that fails validation shows one message per problem and stores nothing. A valid pack is stored in `files/learn/curriculum/user/`, listed next to the bundled examples and can be deleted. A user pack id that equals a bundled id, or an id already used by another user pack, is rejected, and the stored id never collides with a bundled one.
  - R52.3 Propose from a document: given the extracted text of a document, a level, a subject and a language, the Tree scaffolding step (through `LearnAiGate`, so the module privacy value applies) returns a draft tree. An invalid reply (bad JSON, missing prerequisite, cycle, duplicate id) is retried once. A second invalid reply shows an error and creates nothing. The prompt holds only the document text and the three parameters, never data of another profile.
  - R52.4 Draft review: the user renames, moves, deletes and adds skills, adds or removes prerequisites (a cycle is refused), sets the level and the suggested difficulty, accepts all or rejects per node, and can undo and redo. Validation messages show on the screen. Approve creates the flat skill list and nothing earlier does.
  - R52.5 Export: an edited tree can be exported as a pack file that the importer of R52.2 accepts again, with the same skills.
  - R52.6 Start empty, and copy the indicative example as an editable starting point.
  - R52.7 Changing the curriculum of a child profile goes through the parent gate (R24.1).

## Non-functional requirements
- N1 Time from trigger to recording: under 2 seconds on a mid-range phone.
- N2 Search results appear in under 500 ms for 5,000 cards.
- N3 Cloud processing of a 2-minute voice note completes in under 60 seconds on a normal connection.
- N4 No audio, image or text is sent to a cloud service unless the matching capability (speech-to-text, image reading, structuring, embeddings, answering) is set to Cloud, the privacy switch is off and a key exists. Embeddings also need the explicit choice (R5.6).
- N5 API keys are stored in the Android Keystore, never in code or logs.
- N6 Battery: a 30-minute recording must not use more than 5% battery on a reference phone (to be measured).
- N7 Models are stored in app-private storage excluded from backup, and are never uploaded.

## Design constraints for later (do not build now)
- IDs are UUIDs and all records have updated-at timestamps, so sync or a shared library can be added.
- All AI calls go through provider interfaces, so a backend proxy can replace direct API calls.
- User-visible strings live in resources, for translation.

## Out of scope for v1
Wear OS or glasses capture, tablet ink import beyond share/PDF/image, collaboration, accounts, sync, mockup and code generation, iOS.
