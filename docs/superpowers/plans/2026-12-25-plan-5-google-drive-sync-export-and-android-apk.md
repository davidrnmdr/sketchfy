# Sketchify Plan 5: Google Drive Sync, Vault Export & Standalone Android APK

> **For agentic workers:** REQUIRED SUB-SKILLS: Use `superpowers:subagent-driven-development` (recommended) or `superpowers:executing-plans` to implement this plan task-by-task, and read/apply `clean-code`, `design-patterns`, `ponytail`, and `karpathy-guidelines` on every task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Deliver serverless **Google Drive API v3** sync (OAuth 2.0 PKCE + incremental `changes.list` pull + debounced push + lossless per-Block conflict merging), one-click local Markdown/SVG vault export, a guided Google Cloud OAuth setup walkthrough, and the standalone sideloaded **Android APK** (create/edit text, LaTeX, code, images, links; read-only pinch/zoom **Ink Canvases**; **Graph**).

**Architecture:** Sync logic lives entirely in `:shared` (`commonMain`) behind two clean Adapter interfaces—`DriveTransport` (Ktor Google Drive v3 client in prod; in-memory fake in unit tests) and `TokenStore` (Windows DPAPI / Android EncryptedSharedPreferences). `:androidApp` reuses `:shared`'s Dark Mode theme, `NoteRepository`, `NoteEditorScreen`, `InlineInkCanvasBlock(readOnly = true)`, `InkFocusOverlay(readOnly = true)`, `BlobGraphScreen`, and `DriveSyncEngine`, adding only Android SQLite driver, navigation drawer, thumb-friendly bottom formatting bar, and Custom Tabs OAuth.

**Tech Stack:** Ktor 3.6.3 (`ktor-client-core`, `ktor-client-cio`/`okhttp`, `ktor-client-content-negotiation`), Google Drive REST API v3 (`drive.file` scope), SQLDelight Android driver, AndroidX Security Crypto + Browser (Custom Tabs), Compose Multiplatform 1.13.0, `kotlin.test`.

**Spec:** [2026-12-25-sketchify-design.md](../specs/2026-12-25-sketchify-design.md) · [ADR-0003](../../adr/0003-google-drive-serverless-sync.md)

## Global Constraints

- **Serverless \$0 sync:** Direct client-to-Google-Drive API v3 (`drive.file` scope) into a visible `Sketchify/` Drive folder:
  - `Sketchify/notes/<noteId>.json`
  - `Sketchify/ink/<canvasId>.json`
  - `Sketchify/images/<imageId>.<ext>`
- **Android scope:** Standalone sideloaded APK (Android 8.0+ / API 26+), Dark Mode only, full text/heading/LaTeX/code/image/link creation & editing, **read-only view/zoom for Ink Canvases** (never mutates strokes).
- **One-time OAuth walkthrough:** Include clear step-by-step setup guide (`docs/google-drive-oauth-setup.md`) so the user can configure personal Google Cloud OAuth credentials in ~5 minutes.

## Review Focus

1. **Same-block offline conflict preservation:** Concurrent offline edits to the *exact same* text or code **Block** on Windows and Android must keep the newer version and insert the older version immediately below as a clearly labeled `[Conflict Copy]` block—never silently losing notes. *(Pinned in Task 1)*
2. **Cross-device Note + Ink zero-conflict sync:** Editing text on Android while drawing an **Ink Canvas** on Windows on the same **Note** touches separate Drive files (`notes/<id>.json` vs `ink/<canvasId>.json`) and must merge with zero conflict copies. *(Pinned in Task 2)*
3. **Token refresh & mid-sync network failure:** HTTP `401` must trigger automatic refresh-token exchange and retry; a network failure mid-pull must **not** advance the saved `startPageToken` or clear unsynced dirty entries. *(Pinned in Task 2)*
4. **Missing/deleted remote ink or image asset:** If a synced `notes/<id>.json` references an `ink/<canvasId>.json` or `images/<imageId>` missing on Drive, sync must succeed and the UI must render a clean placeholder instead of aborting sync or crashing. *(Pinned in Task 2)*
5. **Android Ink Canvas touch isolation:** Single-finger vertical drag on an inline **Ink Canvas** on Android scrolls the **Note** normally, tapping opens Focus pinch/zoom viewer, and Android UI never exposes drawing tools or writes to `InkCanvasStore`. *(Pinned in Task 5)*

---

## File Structure

- `shared/src/commonMain/kotlin/com/sketchify/sync/NoteConflictMerger.kt` — deterministic per-Block merge for `Note` (`block.id` + `block.updatedAtEpochMs`) with `[Conflict Copy]` preservation.
- `shared/src/commonMain/kotlin/com/sketchify/sync/DriveContracts.kt` — `DriveTransport`, `TokenStore`, `OAuthTokens`, `DriveFileMeta`, `DriveChange`, `SyncResult`.
- `shared/src/commonMain/kotlin/com/sketchify/sync/DriveSyncEngine.kt` — folder bootstrap (`Sketchify/`, `notes/`, `ink/`, `images/`, `conflicts/`), dirty-queue push, incremental `changes.list` pull, automatic 401 token refresh, atomic `startPageToken` commit.
- `shared/src/commonMain/kotlin/com/sketchify/sync/KtorDriveTransport.kt` — Ktor implementation of `DriveTransport` + OAuth 2.0 PKCE token exchange/refresh.
- `shared/src/commonMain/kotlin/com/sketchify/export/VaultExporter.kt` — exports all active **Notes** to a local folder as `.md` files (with LaTeX & `[[Title#Section]]`), dark-paper `.svg` renders of **Ink Canvases**, and copied images.
- `desktopApp/src/jvmMain/kotlin/com/sketchify/desktop/auth/DesktopOAuthHelper.kt` — loopback `127.0.0.1:<ephemeral-port>` PKCE browser flow + Windows DPAPI (`CryptProtectData` via Java 25 FFM `crypt32.dll`) `TokenStore`.
- `androidApp/src/main/kotlin/com/sketchify/android/AndroidDriverFactory.kt` — Android SQLite driver + app-private asset dir.
- `androidApp/src/main/kotlin/com/sketchify/android/auth/AndroidOAuthHelper.kt` — Chrome Custom Tabs PKCE OAuth + `EncryptedSharedPreferences` `TokenStore`.
- `androidApp/src/main/kotlin/com/sketchify/android/MainActivity.kt` — Android Dark Mode shell: drawer (**Note** tree, **Graph**, **Trash**, Sync, `?` Shortcuts, Export/Settings), `NoteEditorScreen` with `readOnly = true` **Ink Canvases**, thumb-friendly bottom formatting/block toolbar, and tap-to-expand `InkFocusOverlay(readOnly = true)`.
- `docs/google-drive-oauth-setup.md` — concise 5-minute Google Cloud Console OAuth setup walkthrough (Desktop + Android OAuth client IDs, `drive.file` scope, publishing for personal use so refresh tokens don't expire every 7 days).

---

### Task 1: Lossless Per-Block Conflict Merger

**Files:**
- Create: `shared/src/commonMain/kotlin/com/sketchify/sync/NoteConflictMerger.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchify/sync/NoteConflictMergerTest.kt`

**Interfaces:**
- Consumes: `Note`, `Block`, `TextBlock`, `CodeBlock`, `BlockId`.
- Produces:
  - `data class MergeOutcome(val merged: Note, val hadConflictCopy: Boolean)`
  - `object NoteConflictMerger { fun merge(local: Note, remote: Note, lastSyncedAtMs: Long): MergeOutcome }`

- [ ] **Step 1: Write failing `NoteConflictMergerTest.kt` (Review Focus #1)**

Assert:
- Local edited Block 1, remote edited Block 2 (different blocks) -> both edits preserved cleanly, `hadConflictCopy == false`.
- **Review Focus #1:** Both local (`updatedAt = 200`) and remote (`updatedAt = 300`, both `> lastSyncedAt = 100`) modified the *same* `TextBlock(id = b-1)` with different text -> `merged.blocks` contains remote's text at `b-1` followed immediately by a new `TextBlock` prefixed with `"[Conflict Copy] "` containing local's text, and `hadConflictCopy == true`.
- Same test for `CodeBlock` conflict preserves conflicting code right below with a comment banner.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*NoteConflictMergerTest"`
Expected: FAIL.

- [ ] **Step 3: Implement `NoteConflictMerger.kt`**

Block-by-block merge keyed by `BlockId`: take whichever side changed since `lastSyncedAtMs`; if both sides changed with different content, keep the newer timestamp in place and append a labeled conflict copy block immediately after it.

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :shared:jvmTest --tests "*NoteConflictMergerTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchify/sync/NoteConflictMerger.kt shared/src/commonTest/kotlin/com/sketchify/sync/
git commit -m "feat: add lossless per-Block conflict merger for offline multi-device edits"
```

---

### Task 2: `DriveSyncEngine` (Push Queue, `changes.list` Pull, Token Refresh & Recovery)

**Files:**
- Create: `shared/src/commonMain/kotlin/com/sketchify/sync/DriveContracts.kt`
- Create: `shared/src/commonMain/kotlin/com/sketchify/sync/DriveSyncEngine.kt`
- Test: `shared/src/jvmTest/kotlin/com/sketchify/sync/DriveSyncEngineTest.kt`

**Interfaces:**
- Consumes: `NoteRepository`, `InkCanvasStore`, `ImageAssetStore`, `NoteConflictMerger`.
- Produces:
  - `interface DriveTransport` (`ensureFolder`, `uploadFile`, `downloadFile`, `listChanges`, `getStartPageToken`, `refreshAccessToken`)
  - `interface TokenStore { fun load(): OAuthTokens?; fun save(tokens: OAuthTokens); fun clear() }`
  - `class DriveSyncEngine(private val repo: NoteRepository, private val inkStore: InkCanvasStore, private val imageStore: ImageAssetStore, private val transport: DriveTransport, private val tokens: TokenStore)`
    - `suspend fun syncNow(): SyncResult` (`Success(pushed, pulled, conflicts)` | `AuthRequired` | `NetworkError(message)`)

- [ ] **Step 1: Write failing `DriveSyncEngineTest.kt` with in-memory `FakeDriveTransport` (Review Focus #2, #3, #4)**

Assert:
- **Review Focus #2:** Device A (Android) edits text on Note 1 (`notes/n-1.json`) and pushes; Device B (Windows) draws on Ink Canvas `c-1` (`ink/c-1.json`) inside Note 1 and syncs -> both text edit and new strokes appear on both devices with `conflicts == 0`.
- **Review Focus #3 (401 refresh + mid-pull drop):** Configure `FakeDriveTransport` to return `Unauthorized` on first call -> engine calls `refreshAccessToken`, persists updated tokens to `TokenStore`, and completes sync. Configure network failure mid-pull -> returns `NetworkError`, does **not** advance persisted `startPageToken`, and keeps local dirty queue intact.
- **Review Focus #4 (Missing remote ink file):** Pull a Note referencing `canvasId = c-missing` whose Drive file returns 404 -> sync succeeds, Note loads cleanly, and `inkStore.load(c-missing)` returns `null` without crashing.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*DriveSyncEngineTest"`
Expected: FAIL.

- [ ] **Step 3: Implement `DriveContracts.kt` and `DriveSyncEngine.kt`**

Bootstrap `Sketchify/{notes,ink,images,conflicts}` folders lazily on first sync (caching folder IDs in `sync_state`), pull changes via `changes.list` before pushing dirty queue (merging via `NoteConflictMerger`), commit `startPageToken` only after the full pull batch succeeds, and clear each dirty entry only after its upload returns 200.

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :shared:jvmTest --tests "*DriveSyncEngineTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchify/sync/ shared/src/jvmTest/kotlin/com/sketchify/sync/
git commit -m "feat: add DriveSyncEngine with incremental changes.list pull and 401 refresh recovery"
```

---

### Task 3: Ktor Google Drive v3 Client, Windows OAuth PKCE & Guided Setup Walkthrough

**Files:**
- Create: `shared/src/commonMain/kotlin/com/sketchify/sync/KtorDriveTransport.kt`
- Create: `desktopApp/src/jvmMain/kotlin/com/sketchify/desktop/auth/DesktopOAuthHelper.kt`
- Create: `docs/google-drive-oauth-setup.md`
- Modify: `desktopApp/src/jvmMain/kotlin/com/sketchify/desktop/SketchifyDesktopApp.kt` (add Sync status indicator, Settings Google Sign-In/Out, debounced 4s background push + manual `Sync Now`)

**Interfaces:**
- Consumes: `DriveTransport`, `TokenStore`, `DriveSyncEngine`.
- Produces:
  - `class KtorDriveTransport(private val http: HttpClient, private val clientConfig: GoogleOAuthConfig) : DriveTransport`
  - `class DesktopTokenStore(private val tokenFile: Path) : TokenStore` *(encrypts refresh token via Windows DPAPI `crypt32.dll` `CryptProtectData`/`CryptUnprotectData` using Java 25 FFM)*
  - `class DesktopOAuthHelper(private val clientConfig: GoogleOAuthConfig) { suspend fun signInWithBrowser(): Result<OAuthTokens> }`

- [ ] **Step 1: Implement `KtorDriveTransport.kt`, `DesktopOAuthHelper.kt`, and `docs/google-drive-oauth-setup.md`**

- `KtorDriveTransport` calls Google Drive API v3 (`https://www.googleapis.com/drive/v3/files`, multipart upload `https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart`, `https://www.googleapis.com/drive/v3/changes`, and OAuth token endpoint `https://oauth2.googleapis.com/token`).
- `DesktopOAuthHelper` generates PKCE `code_verifier`/`code_challenge` (S256), starts a one-shot `com.sun.net.httpserver.HttpServer` on `127.0.0.1:0`, opens the default browser via `Desktop.getDesktop().browse(...)`, exchanges the code for tokens, and shuts down the loopback server immediately.
- `docs/google-drive-oauth-setup.md` gives exact click-by-click steps: create Google Cloud project -> enable Google Drive API -> configure OAuth consent screen (`drive.file` scope, publish to Production for personal use so refresh tokens don't expire every 7 days) -> create Desktop + Android OAuth Client IDs -> paste Client ID into Sketchify Settings.

- [ ] **Step 2: Build and run tests**

Run: `.\gradlew.bat :shared:jvmTest :desktopApp:compileKotlinJvm`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 3: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchify/sync/KtorDriveTransport.kt desktopApp/src/ docs/google-drive-oauth-setup.md
git commit -m "feat: add Ktor Google Drive v3 client, Windows PKCE OAuth, and setup guide"
```

---

### Task 4: One-Click Local Vault Exporter (Markdown + Dark-Paper SVG Ink + Images)

**Files:**
- Create: `shared/src/commonMain/kotlin/com/sketchify/export/VaultExporter.kt`
- Test: `shared/src/jvmTest/kotlin/com/sketchify/export/VaultExporterTest.kt`

**Interfaces:**
- Consumes: `NoteRepository`, `InkCanvasStore`, `ImageAssetStore`, `orderStrokesForDarkPaper` (Plan 3).
- Produces:
  - `class VaultExporter(private val repo: NoteRepository, private val inkStore: InkCanvasStore, private val imageStore: ImageAssetStore)`
    - `fun exportToDirectory(outputDir: String): ExportSummary` (`notesExported`, `canvasesExported`, `imagesExported`)

- [ ] **Step 1: Write failing `VaultExporterTest.kt`**

Assert exporting a nested Note tree with LaTeX, a Code Block, a `[[Note#Section]]` Link, and an Ink Canvas produces:
- Valid `.md` files with resolved `[[Target Title#Heading]]` links and `![](ink/<canvasId>.svg)` embeds.
- A valid `<svg ...>` file with Catppuccin Mocha `Mantle` (`#181825`) paper background and `<path>` elements ordered Highlighters-before-Pens.
- Trashed notes are excluded.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*VaultExporterTest"`
Expected: FAIL.

- [ ] **Step 3: Implement `VaultExporter.kt` and wire "Export Vault…" button into Settings**

Render each **Ink Canvas** directly to standalone dark-paper SVG (reusing `orderStrokesForDarkPaper` and `StrokeGeometry.radiusForPressure`), sanitize filenames cleanly for Windows paths, and copy image assets into `<outputDir>/images/`.

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :shared:jvmTest --tests "*VaultExporterTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchify/export/ shared/src/jvmTest/kotlin/com/sketchify/export/ desktopApp/src/
git commit -m "feat: add one-click local vault exporter for Markdown, dark-paper SVG ink, and images"
```

---

### Task 5: Standalone Android Companion APK (`:androidApp`)

**Files:**
- Create: `shared/src/androidMain/kotlin/com/sketchify/data/AndroidDriverFactory.kt`
- Create: `androidApp/src/main/AndroidManifest.xml`
- Create: `androidApp/src/main/kotlin/com/sketchify/android/auth/AndroidOAuthHelper.kt`
- Create: `androidApp/src/main/kotlin/com/sketchify/android/ui/MobileFormattingBar.kt`
- Create: `androidApp/src/main/kotlin/com/sketchify/android/MainActivity.kt`
- Modify: `androidApp/build.gradle.kts` (configure APK signing/debug release config, `minSdk = 26`, Compose + AndroidX Browser + Security Crypto)
- Test: `shared/src/commonTest/kotlin/com/sketchify/ink/ui/ReadOnlyInkPolicyTest.kt`

**Interfaces:**
- Consumes: `SketchifyTheme`, `NoteTreeSidebar`, `NoteEditorScreen`, `InkInteractionPolicy`, `InlineInkCanvasBlock`, `InkFocusOverlay`, `BlobGraphScreen`, `QuickSearchModal`, `TrashScreen`, `ShortcutsHelpPanel`, `DriveSyncEngine`.
- Produces: Installable sideloaded Android APK (`androidApp/build/outputs/apk/release/androidApp-release.apk` or debug APK).

- [ ] **Step 1: Write failing `ReadOnlyInkPolicyTest.kt` (Review Focus #5)**

Assert that `InkInteractionPolicy(readOnly = true)`:
- Exposes `showDrawingToolbar == false`, `acceptsStylusDrawing == false`, `inlineTapAction == OPEN_FOCUS_VIEWER`, and `allowFocusPinchZoom == true`.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*ReadOnlyInkPolicyTest"`
Expected: FAIL.

- [ ] **Step 3: Implement `AndroidDriverFactory.kt`, `AndroidOAuthHelper.kt`, `MobileFormattingBar.kt`, and `MainActivity.kt`**

- **Navigation drawer:** Reuses `NoteTreeSidebar` + Graph + Trash + `?` Shortcuts + Sync status + Google Sign-In Settings.
- **Editor:** Reuses `NoteEditorScreen` with `InlineInkCanvasBlock(readOnly = true)` (vertical scroll passes through cleanly to the Note; tapping opens `InkFocusOverlay(readOnly = true)` with pinch-to-zoom & pan) + `MobileFormattingBar` docked above the soft keyboard (`H1/H2`, `$Math$`, `Code`, `Image` via Android Photo Picker, `[[Link]]`).
- **OAuth:** Chrome Custom Tabs PKCE flow with app-link/custom-scheme redirect URI and `EncryptedSharedPreferences` `TokenStore`.

- [ ] **Step 4: Run shared tests and build Android APK**

Run: `.\gradlew.bat :shared:jvmTest :androidApp:assembleDebug`
Expected: BUILD SUCCESSFUL, produces `androidApp/build/outputs/apk/debug/androidApp-debug.apk`.

- [ ] **Step 5: Commit**

```powershell
git add shared/src/ androidApp/
git commit -m "feat: add standalone Android companion APK with Drive sync, mobile editing, and read-only Ink viewer"
```

---

### Task 6: End-to-End Cross-Device Verification (Windows ↔ Google Drive ↔ Android)

**Files:**
- Modify: `docs/google-drive-oauth-setup.md` (add any real-world troubleshooting notes discovered during setup)

**Interfaces:**
- Consumes: Complete Windows desktop app + sideloaded Android APK + user's personal Google Drive.

- [ ] **Step 1: Walk user through Google Cloud OAuth setup (`docs/google-drive-oauth-setup.md`)**

Confirm sign-in works on both Windows (`DesktopOAuthHelper`) and Android (`AndroidOAuthHelper`).

- [ ] **Step 2: End-to-end verification checklist**

Verify live across Windows + Android:
1. On Windows: create `Math -> Linear Algebra`, write LaTeX + Python Code Block + `[[Link#Section]]` + dark-paper math proof with Zinnia MT100; press Sync.
2. On Android APK: press Sync -> verify nested Notes, LaTeX, Code Block, clickable Section Link, organic **Blob** **Graph**, and crisp pinch-to-zoom dark-paper **Ink Canvas** render identically.
3. On Android: edit a text block and add a new Code Block -> Sync. On Windows (offline before pulling): draw new strokes on the **Ink Canvas** -> reconnect and Sync -> verify both edits merge with **zero conflict copies**.
4. Offline conflict test: edit the exact same paragraph on both devices offline -> Sync -> verify `[Conflict Copy]` preserves both edits cleanly.
5. Run "Export Vault…" on Windows -> inspect exported `.md` + dark-paper `.svg` files.

- [ ] **Step 3: Final commit**

```powershell
git add docs/google-drive-oauth-setup.md
git commit -m "docs: finalize Google Drive OAuth setup walkthrough after cross-device verification"
```
