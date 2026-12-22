# Ideas

Android app to capture ideas by voice and image, organize them with AI, search them, and turn them into prototypes. Working title.

Status: M0 (project setup), M1 (voice capture), M2 (cloud processing and idea cards) and M3 (images and drawing) are implemented. M6 step 1 (on-device model manager), step 2 (on-device speech-to-text) and step 3 (on-device structuring and image reading) are built and device test pending. M2 and M3 have not been run against real Gemini or OpenAI, and the M3 camera, pickers, share target and composer recording are device test pending. M8 step 1 (modules framework) and step 2 (PDF forms: open, fill, save a copy, share) are built and device test pending. Search is not built yet. See `docs/tasks.md`.

## Documents
- `docs/requirements.md`: what the app does.
- `docs/design.md`: architecture and technical choices.
- `docs/tasks.md`: build order and progress.
- `docs/decisions.md`: provider and hardware recommendations.
- `docs/install.md`: how to download a test build from GitHub Actions and install it safely.

## What works now (M1 to M3)
- Record a voice note from the app, a home-screen widget, a quick-settings tile, or a headset button.
- Recording continues with the screen off. Files are saved on the phone as M4A, with a row in a local database.
- List, play and delete captures.
- Cloud processing: each recording is transcribed and turned into an idea card (title, summary, body, tags, open questions) by Gemini or OpenAI. You need your own API key, entered in Settings. Audio goes to the provider for speech-to-text, and the transcript text goes to it for structuring.
- Library of cards with a Structured and Raw view, editing, status (inbox, kept, archived) and Retry for failed captures.
- Images and files (M3): take a photo, pick images or PDFs, or share images, PDFs and text to the app from another app. Each import becomes one capture. A composer screen combines images or PDFs with a voice note into one card.
- Image reading: text in images and PDFs is read by Gemini or OpenAI (your key, set in Settings). Diagrams come back as Mermaid text you can copy, and are also drawn offline on your device (tap to enlarge and zoom). Images and PDFs go to the provider. Files over 14 MB cannot be read.
- Drawing (M3): draw on a canvas with finger or stylus (Jetpack Ink), save it as an image that is read like any other, add one while a voice note records, add text boxes you can move around, and edit it again from its card. Editing re-reads the image and refreshes the card without overwriting your own edits. Device test pending: the canvas and the text tool have not run on a device. The export crops to the measured text width; touch areas use an estimate (full-width characters count one em). Text screenshots are in `docs/pr-screenshots/draw-text/`. No pan or zoom. Screenshots are in `docs/pr-screenshots/drawing/`; they show the screens around the canvas and the canvas bars with an empty placeholder surface, not real Ink rendering.
- The only new permission is the camera. Screenshots are in `docs/pr-screenshots/m3-images/`.
- A "Privacy: on-device only" switch stops all cloud calls. A whole capture can finish on the phone when every step it needs (speech, image reading, structuring) is set to On-device and its Gemma model is installed. Otherwise it stays queued.
- AI models on this device (M6 step 1): Settings > "AI models on this device" lists Gemma models with size, licence and memory hint. Download (with resume and a hash check), cancel, benchmark an installed Gemma model, and remove one model, a partial download or all models to free space. Models live in app-private storage and are not backed up. Speech-to-text can use an installed Gemma 4 model (set Speech-to-text to On-device in Settings): recordings are transcribed on the phone and never sent to the cloud. The same screen has a "Test transcription" section that runs the model on one of your voice captures and shows time, real-time factor and, when a cloud transcript exists, the word error rate relative to it (not accuracy). Structuring and image reading can also run on the device with the same model (M6 step 3): images are shrunk to 1024 px, PDFs are read from their first 6 pages, and text over 24,000 characters is refused (longer text up to that is condensed). On-device image reading is two passes (text, then Mermaid), the Mermaid is validated and retried once, a "Read again" (Relire) button on a card re-reads its images with the current settings, and Settings lets you pick the image-reading model (Automatic or an installed model; E4B is slower and uses more memory but may read drawings better). Diagram quality of a 2B model on hand-drawn sketches is unproven and Gemini remains the reliable option for diagrams; a first on-device test read text but built no Mermaid workflow (device test pending). Screenshots are in `docs/pr-screenshots/ondevice-mermaid/`. Loading a model is checked against its benchmark here, the minimum memory hint and the system low-memory flag instead of a fixed margin, and a capture that cannot get memory ends with a message in your language that says how much is free and needed and what to do (`docs/pr-screenshots/ondevice-memory/`). Long on-device documents are condensed in chunks within the 8192-token window (hard maximum 24,000 characters), cut-off or sloppy model JSON is repaired, an unreadable reply is retried once with a shorter prompt and constrained JSON, a failed capture has a "Technical details" disclosure with a Copy button, and Settings has a PDF pages choice (1, 3 or 6); device test pending, screenshots in `docs/pr-screenshots/ondevice-long-input/`. Whisper was dropped and old Whisper folders are deleted at app start. Not verified on a device: step 3 has never run on a phone (no emulator or model download was possible), so quality, speed and memory of on-device structuring and image reading are unknown. Downloads are the only network use and send no content, so they work with "on-device only" on. Device test pending, and Hugging Face sizes, hashes and revisions are not verified (see `docs/decisions.md`). Screenshots are in `docs/pr-screenshots/m6-model-manager/`, `docs/pr-screenshots/m6-ondevice-stt/` and `docs/pr-screenshots/m6-ondevice-structuring/`. On-device speech-to-text is device test pending.

- Polish (fix/polish-progress-stop): a PROCESSING row shows its current step and a Stop button; card notes are plain text; image thumbnails show the whole image; a PDF with one unreadable page keeps the other pages. Device test pending, screenshots in `docs/pr-screenshots/polish/`.
- Modules (M8 step 1): Settings > Modules has a switch for optional modules, starting with "PDF forms". With none on, the app is unchanged. With one on, a bottom bar shows Notes and the module on top-level screens only. Recording, widget, tile, headset and share target stay with Notes. Screenshots in `docs/pr-screenshots/modules/`. Device test pending.
- PDF forms (M8 step 2): with the module on, the Forms tab lists your PDFs. Open one from the picker, or share a single PDF to the app and choose Forms (the app asks Notes or Forms each time). Add text, today's date (dd/MM/yyyy), ticks and crosses anywhere with undo and redo, and fill real form fields on Android 15 (or Android 14 with a recent system update). "Save a copy" never changes the original; the copy can be shared or saved elsewhere. Text added on top is drawn into the copy as a 150 dpi picture of each page, so that copy is larger and its text is not selectable; a copy with only form fields filled keeps the PDF as it is. Everything stays on the phone: no network, nothing sent to the AI. Settings > Modules deletes all PDF data. Navigation (pdf-editor-ux part 1): one finger scrolls the document, pinch zooms and pans, double tap zooms in and back to fit width, a page indicator with previous, next and a slider, zoom and position kept when you turn the phone; a tool is used once unless you long press it, items can be touched anywhere in a 48 dp square, arrow buttons nudge by 1 pt, new text is 9 pt (or your last size). Gestures not tried on a phone: device test pending. Layout (part 2): a slim top bar, a tool strip (a rail in landscape), a floating bar with smaller, larger, edit and delete next to the selected item only, snackbars and a Full screen toggle, screenshots in `docs/pr-screenshots/pdf-editor-ux/`. Not in this version: signature (the Signature and Pen buttons only arm the tool), voice filling, "My details". Screenshots in `docs/pr-screenshots/pdf-forms/`. Never run on a phone or emulator: device test pending.

- Backup and restore (M7 PR 1): Settings > "Sauvegarde et restauration" writes a plain, unencrypted ZIP (database, media, PDF forms data, safe settings; no API keys or models) to a folder you pick, with progress, cancel and a read-back check, and restores from that folder or from a ZIP file with a confirmation and a restart. On the Galaxy S23 a Google Drive folder worked in the earlier spike, but the root of Drive cannot be chosen (create a folder in My Drive) and a file written to the folder may not have reached Drive yet: check drive.google.com before uninstalling (`docs/install.md`). Built and tested on the JVM, device test pending (rename on Drive, restore, restart). Screenshots in `docs/pr-screenshots/backup-restore/`. Options and spike result in `docs/backup-design.md`.

## Build
Requirements: JDK 21 and the Android SDK with platform `android-37.1` and build-tools 37.

```
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleDebug      # APK at app/build/outputs/apk/debug/app-debug.apk
./gradlew lintDebug
```

Install on a phone with USB debugging: `adb install -r app/build/outputs/apk/debug/app-debug.apk`.

CI builds an APK for every push to `main` and every pull request. See `docs/install.md`.

## Secrets
This repository is public. Never commit API keys. Keys are entered in the app and stored in the Android Keystore (from M2).

## Third-party licences
Model licences are listed in `docs/decisions.md` (Gemma terms); the models are downloaded by the user, not bundled. LiteRT-LM runs the Gemma models (licence to be confirmed by the maintainer).

The app bundles [mermaid](https://github.com/mermaid-js/mermaid) 12.4.1 (MIT) to draw diagrams offline. The licence text is in `app/src/main/assets/licenses/mermaid-LICENSE.txt`.
