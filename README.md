# Ideas

Android app to capture ideas by voice and image, organize them with AI, search them, and turn them into prototypes. Working title.

Status: M0 (project setup) and M1 (voice capture) are implemented. AI processing, images and search are not built yet. See `docs/tasks.md`.

## Documents
- `docs/requirements.md`: what the app does.
- `docs/design.md`: architecture and technical choices.
- `docs/tasks.md`: build order and progress.
- `docs/decisions.md`: provider and hardware recommendations.
- `docs/install.md`: how to download a test build from GitHub Actions and install it safely.

## What works now (M1)
- Record a voice note from the app, a home-screen widget, a quick-settings tile, or a headset button.
- Recording continues with the screen off. Files are saved on the phone as M4A, with a row in a local database.
- List, play and delete captures.

Nothing leaves the phone in this version.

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
