# Installing test builds

Every push to `main` and every pull request runs the **Android build** workflow (`.github/workflows/android.yml`). It builds a debug APK, runs lint, and uploads two artifacts for 14 days:
- `ideas-<commit>-debug.apk`: a zip containing the APK and its `.sha256` file.
- `lint-report`: the lint HTML report.

The run's summary page shows the APK's SHA-256 and the signing certificate.

## 1. One-time: set up a stable signing key

Android only installs an update if it is signed with the same key as the installed app. Without a stable key, each CI run uses a different temporary key, and you must uninstall before every update. Uninstalling deletes all recordings.

On a computer with a JDK (`keytool` ships with Java):

```
keytool -genkeypair -keystore ideas-test.jks -alias ideas \
  -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=Ideas test builds"
base64 -w0 ideas-test.jks > ideas-test.jks.b64     # macOS: base64 -i ideas-test.jks -o ideas-test.jks.b64
```

In GitHub, open **Settings → Secrets and variables → Actions → New repository secret** and add:

| Name | Value |
|---|---|
| `IDEAS_KEYSTORE_BASE64` | contents of `ideas-test.jks.b64` |
| `IDEAS_KEYSTORE_PASSWORD` | the store password you chose |
| `IDEAS_KEY_ALIAS` | `ideas` |
| `IDEAS_KEY_PASSWORD` | the key password (same as the store password if you pressed Enter) |

Keep `ideas-test.jks` and the password in a password manager, then delete the `.b64` file. Never commit either file: `.gitignore` already excludes `*.jks`.

This key is for test builds only. A Play Store release would use a separate upload key.

## 2. Download and check the APK

1. In GitHub, open **Actions → Android build**, then pick the run for the commit you want. A green run on `main` is the safe default.
2. Under **Artifacts**, download `ideas-<commit>-debug.apk`. You need to be signed in to GitHub.
3. Unzip it. On a computer, check that the hash matches the one on the run's summary page:
   - Linux: `sha256sum ideas-*.apk`
   - macOS: `shasum -a 256 ideas-*.apk`
   - Windows: `certutil -hashfile ideas-<commit>-debug.apk SHA256`
4. The summary page also shows the signing certificate's SHA-256. Once the stable key is set up, it is the same on every run. If it ever changes without you changing the secrets, do not install that build.

Only install APKs from this repository's Actions runs. Never install one sent through chat or email.

## 3. Install on the phone

### Option A: USB cable and ADB (recommended)
This route needs no "unknown apps" permission. It also keeps working when Google's developer verification rules apply to your country (see below).

1. On the phone, open **Settings → About phone → Software information** (Samsung) or **Settings → About phone** (Pixel), and tap **Build number** 7 times.
2. Open **Settings → Developer options**, then turn on **USB debugging**.
3. Connect the phone by USB and accept the "Allow USB debugging?" prompt for your computer.
4. On the computer, install [Android platform-tools](https://developer.android.com/tools/releases/platform-tools), then run:
   ```
   adb install -r ideas-<commit>-debug.apk
   ```
5. Turn **USB debugging** off again when you are done.

### Option B: on the phone only
1. Download the artifact in the phone's browser. Open the zip in **My Files** (Samsung) or **Files** (Pixel) and extract it.
2. **Samsung only:** if **Auto Blocker** is on, it blocks the install. Turn it off in **Settings → Security and privacy → Auto Blocker**, then turn it back on after installing.
3. Tap the APK. When Android asks, allow **Install unknown apps** for the Files app only.
4. Play Protect may warn that the app is from an unknown developer. This is expected because the app is not on the Play Store. Continue only if you checked the hash in step 2.
5. Turn **Install unknown apps** off again for the Files app: **Settings → Apps → My Files (or Files) → Install unknown apps**.

Option B does not let you check the hash on the phone itself. Prefer Option A, or check the hash on a computer first.

## Importing and sharing images (from M3)
- The library has Take photo, Pick images and Pick files. Camera asks for the camera permission the first time. The other pickers need no permission.
- From the gallery, a file manager or a tablet app, use **Share** and choose this app. It accepts images, PDFs and plain text, and makes one capture from everything shared.
- The composer combines several images or PDFs with an optional voice note into one card.
- Image reading is a cloud step: images and PDFs go to the provider you chose in Settings. It needs a key and the capability set to Cloud. Files over 14 MB cannot be read, and HEIC photos need Gemini.
- Not yet tested on a phone: camera, pickers, share target, composer recording and real provider calls.

## Google developer verification

Since 30 September 2026, certified Android phones in Brazil, Indonesia, Singapore and Thailand only install apps from registered developers. Google plans to extend this globally in 2027 ([Google support](https://support.google.com/android/answer/17065026)). This app is not registered.
- ADB installs (Option A) are exempt.
- Otherwise Android offers an "advanced flow" for unregistered apps. It is turned on once in developer settings and has a 24-hour waiting period ([Android Authority](https://www.androidauthority.com/google-android-advanced-flow-sideloading-rollout-begins-3700073/)).

## Updating
Install the new APK the same way. With the stable key, it replaces the old version and keeps your recordings. If Android says "App not installed" or reports a signature conflict, the new build used a different key. Do not uninstall until you have backed up (see below), because uninstalling deletes recordings.

## Back up before uninstalling, restore after installing
Uninstalling the app deletes all its data. If a build is signed with a different key, Android forces an uninstall first, so back up before.
1. In Google Drive, create a folder in My Drive (the root of Drive cannot be chosen).
2. In the app, open Settings > Sauvegarde et restauration, tap "Choisir un dossier" and pick that folder.
3. Tap "Sauvegarder maintenant" and wait for "Sauvegarde terminée". The backup is a plain ZIP and is not encrypted. API keys and downloaded models are not included, so enter the keys again and download the models again after a restore.
4. "Written to the folder" is not the same as "uploaded". Drive may still be syncing in the background. Open drive.google.com in a browser and check that the ZIP is there with the right size before you uninstall.
5. Uninstall, install the new APK, open Sauvegarde et restauration, pick the same Drive folder (or "Restaurer depuis un fichier" and choose the ZIP), tap Restaurer on the backup, confirm, then tap Restart when asked.
The restore replaces the whole library on the phone. Do not capture, record or edit while it runs: if the library changes during the preparation, the restore stops and nothing is replaced. A safety copy of the old library is kept until the app has restarted. If the restore is cut short (the phone dies, the app is killed), the old library is put back when the app starts again. The cloud provider choice (which provider and model) is not restored, so check it in the settings.
Not yet tested on a phone with Drive: the final rename of the backup file and the restore.
