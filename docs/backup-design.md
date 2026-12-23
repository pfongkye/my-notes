# Backup and export design

Status: PR 1 (manual backup and restore, `dev.pfongkye.ideas.backup`) is built and tested on the JVM, device test pending. The Drive spike ran on the Galaxy S23, see "Result of the Drive spike on the S23" below. The spike code has been removed. The options sections below are the original proposal, written before the spike ran, so the unknowns they list are kept as history.

## How to read this document

Every factual claim carries a tag:

- **[V: how]** verified in the sandbox, with the method.
- **[U]** unverified: from memory, common knowledge or reasoning. Check before relying on it.

Verification methods that worked from the sandbox: Google Maven and Maven Central metadata (`curl` of `maven-metadata.xml`), `javap` on `android-37.1/android.jar` and on a downloaded AAR, `developers.google.com` pages and `support.google.com/cloud` pages fetched with `curl`, GitHub raw READMEs. `developer.android.com` returned 403 or no answer, so Android documentation claims (Auto Backup limits, SAF behaviour) are mostly **[U]**. No emulator, no Google account, no device.

## What exists today

- Room database, schema version 3 at the time of writing (now 5) **[V: `IdeasDatabase.kt` `version = 3`, `app/schemas/.../1.json` to `3.json`]**. Migrations exist and are tested (`MigrationTest`).
- Media under app-private `files/media/<captureId>/`, drawings with `<mediaId>.ink` sidecars **[V: `data/MediaFiles.kt`, briefing]**. PDF module data will live in a separate folder later.
- Settings in SharedPreferences. API keys and the Hugging Face token are encrypted with an Android Keystore key. Model files are in `noBackupFilesDir/models` **[V: `docs/design.md`]**.
- Cloud backup is switched off on purpose: `res/xml/data_extraction_rules.xml` excludes `root`, `file`, `database`, `sharedpref` and `external` from `<cloud-backup>` **[V: file read]**. Nothing is excluded from `<device-transfer>` because that section is absent **[V: file read]**, so a phone-to-phone transfer is not blocked by the app (what Android then does is **[U]**).
- Requirement R9.2: "export the whole library as a ZIP of Markdown files, original media and a JSON index" **[V: `docs/requirements.md`]**. Milestone M7 lists it as open **[V: `docs/tasks.md`]**.
- Debug APKs are signed with a different temporary key on each CI run until the user sets up the keystore secrets **[V: `docs/install.md`]**. Android refuses to update an app with another key, so the user uninstalls between builds, which deletes all app data **[V: `docs/install.md`; the uninstall behaviour itself is standard Android, [U] here]**. This makes a backup outside the app's private storage the only thing that survives a test-build cycle.

## Two different things: backup and export

| | Full backup | Readable export (R9.2) |
|---|---|---|
| Purpose | Get the library back in the app, on this or a new phone | Own your data, read it in any tool |
| Content | Database, media, drawing sidecars, PDF module files, safe settings | Markdown per card, original media, `index.json` |
| Restorable by the app | Yes, must be exact | No, one way |
| Format | ZIP with `manifest.json` and a Room database copy | ZIP with `.md`, media, `index.json` |
| Encryption | Optional passphrase | None (it is meant to be read) |

They share code (walk the library, write a ZIP). They should stay two formats because a readable export cannot carry everything needed to restore exactly (IDs, extraction JSON, queue state), and a restorable backup is a poor thing to open by hand.

## Options compared

### (a) Storage Access Framework: file picker and folder picker

`ACTION_CREATE_DOCUMENT` (one file) or `ACTION_OPEN_DOCUMENT_TREE` (a folder) with persistable URI permissions. The user picks "Google Drive" (or Nextcloud, OneDrive, a USB drive, local storage) in the system picker. The app talks to a `DocumentsProvider`, never to Google.

Verified facts:
- The APIs exist on API 34+: `Intent.ACTION_CREATE_DOCUMENT`, `ACTION_OPEN_DOCUMENT_TREE`, `FLAG_GRANT_PERSISTABLE_URI_PERMISSION`, `ContentResolver.takePersistableUriPermission`, `persistedUriPermissions`, `DocumentsContract.createDocument`, `deleteDocument`, `renameDocument`, `buildChildDocumentsUriUsingTree`, `buildDocumentUriUsingTree`, `isTreeUri`, `Intent.EXTRA_INITIAL_URI` **[V: `javap` on android-37.1 `android.jar`]**.
- Providers can advertise per-document flags: `FLAG_SUPPORTS_WRITE`, `FLAG_SUPPORTS_DELETE`, `FLAG_SUPPORTS_RENAME`, `FLAG_DIR_SUPPORTS_CREATE`, `FLAG_VIRTUAL_DOCUMENT`, `FLAG_PARTIAL`, and sync-state flags `SYNC_STATE_FLAG_UPLOAD_PROGRESS`, `SYNC_STATE_FLAG_UPLOAD_ERROR`, `SYNC_STATE_FLAG_LOCAL_CHANGES` **[V: `javap`]**. So a provider can tell the app that an upload is pending or failed, if it fills those columns (whether Drive does is **[U]**).
- Needs no library, no Cloud project, no OAuth, no Play Services, no signing-key binding **[V: nothing to configure in the manifest for the picker; the spike uses none of these]**.

Unknowns the spike is built to answer on the S23 (all **[U]** today):
1. Does the Drive provider (authority commonly `com.google.android.apps.docs.storage`) offer a folder tree through `OPEN_DOCUMENT_TREE`, and can the app create files in it? Some providers hide folders or block the root of a tree (`FLAG_DIR_BLOCKS_OPEN_DOCUMENT_TREE` exists in the API **[V: `javap`]**, which is how a provider blocks a folder).
2. Does overwrite work (write mode `"w"` or `"wt"` on an existing document), or must the app delete and recreate? The spike deletes and recreates.
3. Speed and reliability for tens or hundreds of MB. Does `close()` return only after the upload, or earlier with a background upload? The spike times the write including close, and a read-back check catches silent loss.
4. Can a WorkManager worker write to the tree while the app is not on screen? The persisted permission should allow it, and Drive may need its own app to be allowed to run in the background. Not tested by the spike (it runs in the foreground). A second step would be a worker.
5. What happens when the Drive app is not signed in, or offline? Expected: the folder is not offered, or writes fail or queue. The spike shows the exception text.
6. Does the permission survive an app restart and a reboot? The screen re-checks `persistedUriPermissions` every time it opens. Android caps the number of persisted permissions per app (128 on recent versions is commonly cited **[U]**), irrelevant for one folder.
7. Does the folder permission survive an app update, and an uninstall plus reinstall? Reinstall: no, the grants are tied to the app install **[U]**. The user picks the folder again, then restores. That is acceptable.

| Criterion | Assessment |
|---|---|
| Effort | Low. About 300 lines for picker, ZIP writer and worker. No new dependency beyond what the app has. |
| Privacy | Best of the cloud options. Data goes to the provider the user chose, nothing to the developer, no Google API scopes. An optional passphrase can encrypt before leaving the phone. |
| Reliability | Unknown for Drive until the spike runs on a phone **[U]**. Reliable for local folders and USB. |
| Restore | Pick the ZIP (or folder) with `ACTION_OPEN_DOCUMENT`, read it, import. Works on a new phone with no Drive code. |
| Cost | None. Uses the user's 15 GB (see sizes below). |
| Needs from the user | Pick a folder once. Drive app installed and signed in if they want Drive. |
| Unstable signing key | No effect. No certificate is registered anywhere. The permission is lost on uninstall, the backup file is not. |
| Partner | Same steps on her Pixel 8, her own Drive. No setup by the developer. |

### (b) Drive REST API with OAuth

The app signs in to Google, asks for a Drive scope, and calls the Drive v3 REST API.

Scopes. The Drive docs list `drive.appdata` (and `drive.appfolder`), `drive.install` and `drive.file` under "Non-sensitive scopes", and `drive` and `drive.readonly` under "Restricted scopes" **[V: `developers.google.com/workspace/drive/api/guides/api-specific-auth` fetched]**. `drive.file` is described as creating files, or modifying files "that you open with an app or that the user shares with an app while using the Google Picker API or the app's file picker" **[V: same page]**. `appDataFolder` is a hidden per-app space in the user's Drive, separate from the visible `drive` space **[V: `developers.google.com/workspace/drive/api/guides/about-files` fetched]**. Consequence: with `drive.appdata` the user cannot see or manually copy the backup in the Drive UI **[U, follows from "hidden"]**. With `drive.file` the app creates visible files and later sees only the files it created **[V: description above]**, so a new install after an uninstall can see its earlier files only if Google counts them as the same app (same OAuth client) **[U]**.

Verification. The page says an app that uses scopes which permit access to certain user data "must complete a verification process", and that "unverified app" on the screen requires a verification request **[V: `.../oauth2/production-readiness/policy-compliance` fetched]**. Non-sensitive scopes do not need the heavier sensitive or restricted review **[V: scope tables above]**, but whether a published app with only non-sensitive scopes still shows an unverified-app warning until brand verification is **[U]**.

Testing mode. A project with an external consent screen in "Testing" is limited to 100 test users **[V: `support.google.com/cloud/answer/15549945` fetched]**. A refresh token expires after 7 days in Testing, unless the only scopes are name, email, profile or openid **[V: `developers.google.com/identity/protocols/oauth2` fetched]**. Drive scopes are not in that exception, so a Testing-mode app has to ask the user to sign in again every week. That alone makes unattended scheduled backup poor in Testing mode. "Apps that present the unverified app screen" have a 100 new user cap **[V: same support page]**. Moving to "In production" with non-sensitive scopes removes the 7-day expiry **[U]**.

Android client. The Authorization API of Google Play services (`play-services-auth` 22.0.0 exposes `Identity`, `AuthorizationClient.authorize(AuthorizationRequest)`, `AuthorizationResult.getAccessToken()`, `hasResolution()` and `getPendingIntent()`) **[V: `javap` on the downloaded AAR]**. It returns an access token, and `getServerAuthCode()` exists for a backend that wants a refresh token. There is no on-device refresh token in the API **[V: `javap` method list]**, so each background run asks Play services for a token. Whether that works silently from a worker, without an activity, after the first consent is **[U]**. If consent has to be shown again (`hasResolution()` true) a worker cannot do it. An OAuth client of type Android is bound to the package name and the signing certificate SHA-1 **[U: widely documented, not fetched]**. With a new debug key every CI run, the SHA-1 changes, and sign-in fails with a developer error until the SHA-1 is registered. One can register many SHA-1s, but not an unknown future one. A stable keystore fixes this, and it is the same fix `docs/install.md` already recommends.

Libraries, sizes and versions (all **[V: Maven metadata and Content-Length, fetched today]**):

| Artifact | Latest | Size on the repository |
|---|---|---|
| `androidx.credentials:credentials` | 1.7.0-alpha03 (latest stable 1.6.0) | AAR 665 KB. 7 declared dependencies in the 1.6.0 POM |
| `com.google.android.gms:play-services-auth` | 22.0.0 | AAR 195 KB, plus play-services-base, basement, tasks, fido, auth-base |
| `com.google.api-client:google-api-client-android` | 2.9.4 | JAR 12 KB, depends on google-api-client and google-http-client |
| `com.google.apis:google-api-services-drive` | v3-rev20261211-2.9.4 | JAR 249 KB |

The byte sizes of the transitive trees (Guava, Gson, http client, Play services base) were not measured. Order of magnitude for the "heavy" client route is a few MB after R8 **[U]**. Against a debug APK of about 72 MB **[V: briefing]**, most of which is native on-device AI code, the size is not the objection. The objections are the Play services dependency (sideloaded phones normally have it, a de-Googled phone does not **[U]**), the OAuth setup and the weekly sign-in in Testing mode.

A thin OkHttp client avoids Google's Java client: Drive v3 REST calls with a bearer token, resumable upload for files over 5 MB (the docs recommend resumable upload for files larger than 5 MB and for mobile networks **[V: `.../guides/manage-uploads` fetched]**). The token still comes from Play services, so Play services stays.

| Criterion | Assessment |
|---|---|
| Effort | High. Cloud project, consent screen, OAuth client per signing key, Authorization API flow, token handling in workers, resumable upload, retries, listing and download for restore. Roughly 5 to 10 times (a). **[U, estimate]** |
| Privacy | Data goes to Google (the user's own account). `drive.appdata` hides it from the user. The developer's Cloud project sees API usage counts, not content **[U]**. |
| Reliability | Good once working (REST, resumable). The weak point is auth in the background and Testing-mode expiry. |
| Restore | Needs the same OAuth setup on the new phone, then download. Works only if the signing key and client still match. |
| Cost | Free quota for the API (Drive API usage is free **[U]**). Storage uses the user's 15 GB. |
| Needs from the user | Google sign-in, consent, and as a test user (Testing mode) their email added by the developer in the Cloud console. |
| Unstable signing key | Breaks sign-in on every new key unless each SHA-1 is registered. |
| Partner | Must be added as a test user (limit 100, fine). Sees the unverified-app screen unless the app is verified. Weekly sign-in in Testing mode. |

### (c) Android Auto Backup

Auto Backup copies app data to the user's Google Drive (hidden app backup) and restores it on a new phone, driven by `android:allowBackup`, `dataExtractionRules` and `fullBackupContent`.

- The API surface is in the SDK: `BackupAgent.FLAG_CLIENT_SIDE_ENCRYPTION_ENABLED`, `FLAG_DEVICE_TO_DEVICE_TRANSFER`, `FLAG_CROSS_PLATFORM_DATA_TRANSFER_IOS`, `FullBackupDataOutput.getQuota()`, `BackupAgent.onQuotaExceeded` and `onEstimateFullBackupBytes(quotaBytes, ...)` **[V: `javap` and stub sources of android-37.1]**. A quota exists and is reported to the agent.
- The commonly cited limit is 25 MB per app **[U: developer.android.com not reachable, stub sources carry no documentation]**. With the library in Room plus voice notes, recordings would exceed it quickly: 25 MB is about 70 minutes of 48 kbps audio (arithmetic below), before any image or drawing. The database alone would fit **[U, size of the database not measured]**.
- Client-side encryption is tied to the device's screen lock (the flag name `FLAG_CLIENT_SIDE_ENCRYPTION_ENABLED` is verified, the screen-lock dependency is **[U]**). No passphrase the app controls.
- Interaction with today's rules: `<cloud-backup>` excludes everything **[V: file read]**, so nothing is backed up now. To back up only the database one would remove the `database` exclusion and keep the other four, but SQLite WAL files, Room's `-wal` and `-shm`, and Keystore-wrapped values (keys, tokens) do not restore on a new phone: the Keystore keys are not transferred, so encrypted API keys become unreadable **[U, standard Keystore behaviour]**. That is acceptable (the user re-enters keys) but the app must cope with undecryptable keys without crashing.
- Sideloaded builds: Auto Backup works for any installed app with `allowBackup` and Google backup enabled in system settings **[U]**. Restore on a new phone happens at install from Play Store (and for sideloads, at first install if backup data for that package name exists **[U]**). Restoring into an app signed with another key is **[U]**: the backup is keyed by package name and the data is delivered to whatever is installed, but the system may require matching signature for some transports. Not relied on.

| Criterion | Assessment |
|---|---|
| Effort | Very low to enable, high to make correct (Keystore, WAL, partial data, restore callbacks). |
| Privacy | Google-held, encrypted per the device lock **[U]**, invisible to the user, cannot be inspected or exported. Contradicts the current "nothing leaves the phone" promise unless stated. |
| Reliability | Runs when Android decides (idle, charging, Wi-Fi, about once a day **[U]**). No manual trigger worth using. Silent failures. |
| Restore | Automatic on a new phone setup, nothing to do, but only for what fits. |
| Cost | Does not count against the user's Drive quota **[U]**. |
| Needs from the user | Google backup on in system settings. |
| Unstable signing key | Unclear **[U]**. Uninstalling to switch keys also deletes the cloud backup for some setups **[U]**. Not a safe cushion for test builds. |
| Partner | Works automatically on her phone, under the same limits. |

Verdict: not a primary strategy. It cannot hold recordings. It is a free safety net for the database only, and only if the privacy statement is changed deliberately. Not recommended now.

### (d) Share-sheet ZIP export, and sync apps

**Share-sheet ZIP.** Build the ZIP in `cacheDir`, hand it to `ACTION_SEND` through the existing FileProvider, and the user chooses Drive, mail, Nextcloud or Files. Effort low, privacy depends on the target, restore by opening the ZIP in the app. Limits: a large ZIP in `cacheDir` needs free space equal to the library, and a share intent has no way to tell the app whether the upload succeeded. It is a decent fallback and costs almost nothing once the ZIP writer exists. Unaffected by the signing key. **[U]** for behaviour of target apps with a file of hundreds of MB.

**Sync apps (Syncthing, Nextcloud, Drive desktop, Dropsync-like).** They sync a folder. The app's private `files/` is not reachable by other apps, so the app would have to export to a shared folder first (or write there through SAF, which is option (a) again). Verified: the Syncthing-Android README says the app is discontinued, last release with the December 2024 Syncthing version **[V: `raw.githubusercontent.com/syncthing/syncthing-android/main/README.md`]**. Maintained forks exist **[U]**. Nextcloud Android is maintained **[V: README fetched, size 10 KB]** and exposes itself as a DocumentsProvider **[U]**, so it works through (a) with a self-hosted server. Google Drive for desktop only syncs a computer folder, no Android role.

| Criterion | Share-sheet ZIP | Sync apps |
|---|---|---|
| Effort | Low, on top of the ZIP writer | None in the app if (a) writes to a synced folder |
| Privacy | Chosen per share | Own server possible (Nextcloud) |
| Reliability | Manual, no feedback | Depends on the sync app |
| Restore | Open ZIP | Open ZIP from the synced folder |
| Cost | None | Own server or subscription |
| Unstable signing key | No effect | No effect |

## Comparison summary

| | (a) SAF | (b) Drive REST | (c) Auto Backup | (d) Share ZIP |
|---|---|---|---|---|
| Effort | Low | High | Low to enable, high to get right | Low |
| Setup by the developer | None | Cloud project, consent screen, OAuth clients | None | None |
| Works with unstable debug key | Yes | No (SHA-1) | Unclear | Yes |
| Automatic and scheduled | Yes if Drive provider allows background writes (unknown) | Yes, with auth caveats | Yes, not controllable | No |
| Holds recordings | Yes | Yes | No (about 25 MB, unverified) | Yes |
| Partner can use it | Yes | After test-user setup | Yes | Yes |
| Visible to the user | Yes (a file in Drive) | `drive.file` yes, `appdata` no | No | Yes |
| New dependency | None | Play services (and more) | None | None |

## Design topics

### What to back up, and what never

Back up in the full backup:
- Room database: all tables. Copy it consistently: use `SupportSQLiteDatabase` checkpoint (`PRAGMA wal_checkpoint(TRUNCATE)`) and copy the `.db` file, or `VACUUM INTO` a temp file in `cacheDir`, so the ZIP never contains a half-written WAL **[U: standard SQLite practice, not run]**.
- `files/media/<captureId>/**`: audio, images, PDFs, drawings and their `<mediaId>.ink` sidecars.
- PDF module files (a separate folder, location to be added when M8 data exists).
- Safe settings: language, processing mode per capability, selected modules, headset flag, PDF pages. These are listed by key (an allow-list), so a new secret setting is not exported by accident.
- `manifest.json`: backup format version, app version name and code, Room schema version, creation time, device model, file list with size and SHA-256.

Never back up:
- API keys and the Hugging Face token (Keystore ciphertext is useless on another phone and a plaintext copy would be a leak).
- Downloaded model files (`noBackupFilesDir/models`): large, re-downloadable, hash-checked.
- Queue state of WorkManager, caches, benchmark results, load markers (`LoadMarker`).
- The persisted SAF grant itself.

### Formats

- **Full backup**: `ideas-backup-YYYYMMDD-HHmm.zip` containing `manifest.json`, `db/ideas.db`, `media/<captureId>/...`, `settings.json`. ZIP with stored (uncompressed) entries for already compressed media (AAC, JPEG), deflate for JSON and the DB. One file is simplest for SAF and for people.
- **Readable export (R9.2)**: `index.json` (cards, tags, questions, captures, file paths), `cards/<date>-<title>.md`, `media/...`. Nothing else is needed to read it.
- Both written with `java.util.zip.ZipOutputStream` straight to the SAF output stream, so no second copy of the library sits in `cacheDir` **[U: ZipOutputStream does not need random access, so it can stream to a provider that offers only a sequential stream; the spike writes sequentially to SAF but does not build a ZIP]**.

### Incremental backup by content hash

A single ZIP per run re-uploads everything each time. Once the library is large, a folder layout is better: `blobs/<sha256>` for media (content-addressed, immutable) plus `snapshots/<time>.json` listing which blobs belong to the snapshot, and the DB copy. A run only uploads blobs the folder does not hold yet. Restore reads the newest snapshot and fetches its blobs. Costs: listing a SAF folder with many files is slow on some providers **[U]**, and deleting old snapshots needs garbage collection of blobs. Do not build this first. Phase 2 can keep a local table of `(path, size, mtime, sha256, uploadedAt)` to know what changed, and start with a ZIP of the DB plus new media per run only if Phase 1 measurements justify it. Because recordings and photos are never edited (drawings are re-saved under the same media ID, so use size and mtime plus hash), content hashing is safe.

### Scheduling

- `PeriodicWorkRequest` (daily, `setRequiresBatteryNotLow`, `NetworkType.UNMETERED`, optional `setRequiresCharging`) plus a manual "Sauvegarder maintenant" button that enqueues a `OneTimeWorkRequest` with expedited or foreground notification for long runs **[U for exact constraint semantics, standard WorkManager API; the app already uses WorkManager]**.
- A long ZIP write needs a foreground service type for data sync or `setForeground` so the system does not kill it. To be chosen in Phase 2.
- Write to a temporary name then rename in the folder (`renameDocument` exists **[V: `javap`]**), so a failed run never replaces the last good backup. Keep the last N (for example 3).
- The worker reads the folder URI from preferences and checks `persistedUriPermissions` first. If the permission is gone it stops and shows a notification that says to choose the folder again.

### Size estimates and quota

Assumptions (all **[U]**, the app's real averages are not measured): AAC at 48 kbps is 6,000 bytes per second, so 0.36 MB per minute (decimal MB) and 21.6 MB per hour. A photo is 3 MB (a phone camera JPEG, downscaled copies not counted). A drawing PNG is 0.2 MB. A PDF is 1 MB.

| Profile | Per year | Audio | Photos and others | Total per year |
|---|---|---|---|---|
| Light: 10 voice notes a week of 1 minute, 5 photos a week | 520 min, 260 photos | 187 MB | 780 MB | about 1.0 GB |
| Heavy: 5 voice notes a day of 2 minutes, 3 photos a day | 3,650 min, 1,095 photos | 1.3 GB | 3.3 GB | about 4.6 GB |

The Drive free quota is 15 GB shared with Gmail and Photos **[U: commonly stated by Google, not fetched]**. A full ZIP on each run multiplied by "keep last 3" triples the use: 3 GB for the light profile after a year, 14 GB for the heavy one. That is a real problem for the heavy profile, and a reason to prefer incremental (blobs) later, or to keep only the newest one or two full backups. The readable export and the full backup together double it again. Show the library size and the last backup size in the UI before the user schedules anything.

### Optional client-side encryption

- Passphrase to key with PBKDF2-HMAC-SHA256 (`SecretKeyFactory "PBKDF2WithHmacSHA256"`, at least 600,000 iterations is the current OWASP figure **[U]**, to be tuned on the S23 for about 0.5 s) and a random 16 byte salt, then AES-256-GCM. For large files encrypt in chunks (for example 1 MiB chunks, each with its own nonce derived from a counter and the final chunk flagged) so memory stays flat and tampering or truncation is detected. Salt, iteration count, nonce prefix and format version go in a clear header. Only JCA is needed, no new library **[U: standard `javax.crypto`, nothing run]**.
- Risk: a lost passphrase means a lost backup. The UI must say so plainly, ask for the passphrase twice, and offer a "verify this backup" action that decrypts a sample. Default off. Cloud-held plain ZIP is acceptable for personal notes if the user chooses so, but recordings of private thoughts are sensitive, so the option should be easy to find.
- The passphrase is never stored by default. Scheduled backups need it though. Options: store a key derived from it wrapped by a Keystore key (the phone can encrypt, a new phone needs the passphrase to restore), which fits scheduled runs. Decide in Phase 2.

### Restore

- **New phone, same package and key**: install the app, pick the ZIP (`ACTION_OPEN_DOCUMENT`), the app reads `manifest.json`, checks `backupFormat` and the schema version, then imports.
- **Schema compatibility**: the backup stores the Room schema version. Restoring an older backup into a newer app copies the DB to a temp path and opens it with Room's migration chain (`Room.databaseBuilder(...).createFromFile(...)` with the existing migrations), so v1 to v3 data is upgraded by the same tested path **[U: `createFromFile` is the documented Room route, not tried here; `MigrationTest` shows migrations are tested in this project]**. A backup newer than the app (higher schema version) is refused with a clear message. Restore replaces the library: ask for confirmation, and do it into a staging folder, swap only when complete, so a failed restore does not destroy the current data.
- **Different signing key**: the backup is just a file. The app restoring it can be signed with any key, because nothing in the backup is bound to the signature. Keystore secrets are not in it. This is the main advantage of (a) and (d) over (b) and (c).
- **Media paths**: the DB stores media by captureId and file name. Restore recreates `files/media/<captureId>/`. Verify each file's SHA-256 against the manifest before swapping.
- **Partial or interrupted backup**: the temp name and manifest listing detect it. A ZIP without a valid `manifest.json` (written last) is rejected.

### Partner's separate library

Each phone has its own library and its own backup folder, chosen on that phone. There is no sharing, no shared Drive folder and no account in the app. If the two ever share a Drive folder by accident, backups would not collide because file names include the creation time, but a device ID in the manifest (random per install, not hardware) should be added so each side can tell its own backups. Restoring one person's backup into the other's app is possible but must warn that it replaces the library.

## Recommendation

Confirmed shape, with one condition: **go with (a) as the foundation, and decide on Drive reliability after the spike runs on the S23.**

Why:
- (a) is the only option with no setup by the developer, no dependency, no OAuth and no breakage from the unstable signing key. The signing key problem alone rules out (b) for the current test phase.
- It covers Drive and other clouds by one code path, and serves the partner.
- It supports the restore story (a plain file), including after the uninstall that happens between test builds.
- (b) costs the most and is the least compatible with the current signing situation. Its Testing-mode weekly sign-in works against scheduled backup. Keep it only as a fallback if SAF with Drive proves unreliable.
- (c) cannot hold recordings. (d) is a useful free addition.

## Phased plan

**PR 0 (done).** This document and the experimental spike (since removed) "Sauvegarde (expérimental)". Not wired to the library. Device test pending: it answers unknowns 1 to 3 and 5 to 6 above.

**PR 1: manual full backup and restore.** Settings > Backup: "Sauvegarder maintenant" using `ACTION_CREATE_DOCUMENT` (no persisted tree needed), full backup ZIP with manifest, progress and a verify step (re-read and check SHA-256 against the manifest). Restore from `ACTION_OPEN_DOCUMENT` with staging and schema check. JVM tests for the manifest, the file walker and the allow-list of settings, a Robolectric test for the DB copy and restore with the existing migration fixtures. Also covers the unstable-key cycle: save before uninstall, restore after. Closes the restorable half of M7.

**PR 2: readable export (R9.2) and share-sheet.** Markdown plus `index.json` ZIP, "Share" through the FileProvider. Closes R9.2. Per-capture delete (R9.3) is separate in M7.

**PR 3: scheduled backup to a chosen folder.** `OPEN_DOCUMENT_TREE` with persistable permission, WorkManager periodic worker with constraints, keep last N, notification when the permission is lost or a run failed, optional passphrase encryption, size display. Only after the spike shows Drive tree writes work from the S23, or after choosing a local folder synced by another app.

**PR 4 (conditional): incremental blobs.** Only if the measured sizes make full ZIPs too heavy for the 15 GB quota.

**PR 5 (conditional): Drive REST.** Only if the spike shows Drive provider writes are unreliable or blocked from workers. Needs a stable signing key, a Cloud project, `drive.file` (visible, so the user can see and copy it) or `drive.appdata`, a thin OkHttp client with resumable upload, and the test-user and weekly sign-in constraints made explicit.

If the spike fails on Drive but works for another provider (local folder, Nextcloud), PR 3 still ships with that provider, and Drive is covered by PR 1 and the share sheet.

## Result of the Drive spike on the S23

The spike ran on the Galaxy S23 with Google Drive. Observed on the device:

- Provider authority `com.google.android.apps.docs.storage`, label "Drive".
- Access kept after picking: "Accès conservé : l'app peut encore écrire ici".
- The folder was listable.
- 20.0 MB written at 54.7 MB/s, read back at 35.6 MB/s, SHA-256 identical.
- The root "Drive" could not be selected: "Impossible d'utiliser ce dossier. Pour protéger votre vie privée, choisissez un autre dossier", and the select button was disabled. The user created a folder in My Drive and picked that.

What this does not show: the speeds are far above any upload speed, so Drive most likely wrote to its local cache and uploads in the background. Whether the file reached Drive on the web is **unconfirmed**. The app therefore says "written to the folder", and the install guide tells the user to check drive.google.com before uninstalling. Still untested on Drive: `renameDocument` (used by PR 1 for `.zip.part`), writes from a worker while the app is closed, and behaviour offline or signed out.

## Open questions for the user

1. Is a manual backup (PR 1) enough for now, or do you want it scheduled from the start?
2. Do you want the backup to be readable in Drive by you (a plain ZIP), or hidden and encrypted (passphrase)? Are you comfortable with a passphrase that, if lost, loses the backup?
3. Roughly how many minutes of voice notes and how many photos per week do you and your partner expect? This decides whether the 15 GB quota matters.
4. Will you set up the stable signing key from `docs/install.md`? It removes the uninstall step between builds and is required for option (b).
5. Is a commercial release likely? If yes, Drive REST (with verification) and an account-based sync become relevant later. If not, SAF is enough.
6. Please run the spike on the S23 with a Drive folder, then with a local folder, and report the speed, the provider shown, and any error text.

## What was not verified

- Any SAF behaviour of Google Drive, on any phone. The sandbox has no emulator, no device, no Google account. The spike is built and unit-tested for its pure parts (throughput maths, hash check, file generation), and screenshots are rendered by Robolectric from fixture data, not from a real provider.
- Auto Backup limits, screen-lock encryption and restore rules (developer.android.com unreachable).
- Whether a non-sensitive Drive scope still shows an unverified-app screen in production, the exact steps and limits of the Android OAuth client, silent token refresh from a worker.
- Drive free quota, library sizes after R8, real averages of audio and photo sizes.
