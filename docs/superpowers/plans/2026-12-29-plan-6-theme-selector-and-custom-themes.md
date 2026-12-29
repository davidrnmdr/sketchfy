# Sketchify Plan 6: Theme Selector & Custom Themes Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILLS: Use `superpowers:subagent-driven-development` (recommended) or `superpowers:executing-plans` to implement this plan task-by-task, and read/apply `clean-code`, `design-patterns`, `ponytail`, and `karpathy-guidelines` on every task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a multi-**Theme** system with three built-in **Themes** (**Catppuccin Mocha**, **Default Dark**, **Default Light**), a full 22-color manual custom **Theme** editor with HSV/RGB sliders and JSON import/export shared across Windows and Android, **Theme**-bound **Ink Canvas** **Strokes** and SVG export, and Google Drive sync for custom **Themes**.

**Architecture:** A pure `:shared` **Theme** domain (`ThemePalette` with 22 semantic ARGB slots + `isDark`, `BuiltInThemes`, `ThemeJsonCodec`, `InkColorRole`) feeds a Compose `CompositionLocal` (`SketchifyTheme.colors`) and synchronized Material3 `ColorScheme`, replacing all hardcoded `CatppuccinMocha.*` call sites across `:shared`, `:desktopApp`, and `:androidApp`. Custom **Themes** persist in SQLite (`themes` table via SQLDelight `1.sqm` migration) and sync via `DriveSyncEngine` (`Sketchify/themes/<themeId>.json`, LWW + soft-delete tombstones), while the active **Theme** ID stays local per device (`ui.activeThemeId`, defaulting and falling back to **Catppuccin Mocha**).

**Tech Stack:** Kotlin Multiplatform (`2.5.0`), Compose Multiplatform (`1.13.0`) + Material3, SQLDelight (`2.4.1` with `1.sqm` migration), `kotlinx.serialization`, `latex-renderer` (`1.9.1`), Ktor (`3.6.3`), JUnit / `kotlin.test`.

**Spec:** Confirmed `/grill-with-docs` design · [GLOSSARY.md](../../../GLOSSARY.md) · [ADR-0005: Theme-bound Ink Canvas Stroke colors](../../adr/0005-theme-bound-ink-strokes.md)

## Global Constraints

- **Platforms & stack:** Windows 10/11 (x64) and Android APK (`minSdk = 26`, `targetSdk = 34`) only; Kotlin/Compose Multiplatform + SQLDelight + Ktor; zero new third-party dependencies and zero DI frameworks.
- **Canonical terminology (`GLOSSARY.md`):** Use **Theme**, **Note**, **Block**, **Code Block**, **Ink Canvas**, **Stroke**, **Graph**, **Blob** across code, UI copy, and docs (avoid *Color Scheme*, *Palette* in user-facing copy, *Skin*).
- **Exact 22-slot schema + polarity:** Every **Theme** defines exactly the 22 used color slots (`backdrop`, `panel`, `background`, `surface0`, `surface1`, `surface2`, `overlay0`, `overlay1`, `overlay2`, `text`, `subtext1`, `subtext0`, `primary`, `secondary`, `blue`, `sky`, `teal`, `success`, `warning`, `warm`, `pink`, `danger`) plus `isDark: Boolean`. Built-in **Catppuccin Mocha** preserves its exact 22 hex values verbatim.
- **Built-in Themes are immutable:** Built-in IDs (`catppuccin-mocha`, `default-dark`, `default-light`) can be selected, cloned, or copied as JSON, never edited or deleted.
- **Per-device active Theme, synced custom Themes:** Custom **Theme** definitions sync via Google Drive (`Sketchify/themes/<themeId>.json`); `ui.activeThemeId` is strictly local per device and never overwritten by sync.
- **Zero compiler warnings & full green builds:** `:shared:jvmTest`, `:desktopApp:jvmTest`, `:desktopApp:compileKotlinJvm`, `:androidApp:testDebugUnitTest`, and `:androidApp:assembleDebug` must all pass cleanly.
- **Unchanged boundaries:** Leave `StylusSpikeApp.kt` (standalone dev spike) and native Windows window decoration untouched.

## Review Focus

1. **Upgrading an existing v1 SQLite vault (`user_version = 1`) preserves data:** Re-opening an existing v1 vault with Notes and `sync_state` must run SQLDelight migration `1 → 2`, create `themes`, preserve all existing Notes/FTS/sync keys, and allow immediate custom **Theme** CRUD. *(Pinned in Task 2)*
2. **Remote deletion of the currently active custom Theme falls back safely:** If another device deletes the custom **Theme** currently active locally, syncing must fall back to **Catppuccin Mocha** without crashing; conversely, pulling new custom **Themes** from Drive must never overwrite the local device's active **Theme**. *(Pinned in Task 2 & Task 5)*
3. **Malformed, incomplete, or built-in-spoofing Theme JSON import:** Pasting invalid JSON, missing any of the 22 color slots, invalid hex (`#GGGGGG` / `#123`), blank name, or a built-in ID must return `Result.failure(...)` with a clear message (or assign a fresh custom `ThemeId`) and never crash or mutate a built-in **Theme**. *(Pinned in Task 1)*
4. **Switching Themes invalidates Ink Canvas caches and preserves legacy strokes:** `InkBandCache.sync` must evict all cached bands immediately when `SketchifyColors` changes (and stay O(1) when unchanged); new **Strokes** resolve dynamically via `colorRole`, while legacy **Strokes** (`colorRole = null`) still render safely via raw `colorArgb` both on screen and in exported SVGs. *(Pinned in Task 3)*
5. **Partial hex edits and degenerate HSV inputs in the 22-color editor:** Typing partial hex strings (`""`, `"#"`, `"#1a"`) must not throw or corrupt the draft palette, and achromatic HSV↔RGB conversions (`s = 0` or `v = 0` for black/gray/white) must produce finite, stable round-trip RGB values with no `NaN`. *(Pinned in Task 4)*

---

## File Structure

- **Task 1 — Theme Core & Compose Foundation (`:shared`):**
  - Create `shared/src/commonMain/kotlin/com/sketchify/domain/model/ThemeModels.kt` — `ThemeId`, `ThemePalette`, `SketchifyThemeDefinition`, `InkColorRole`, `ThemeColorSlot`, `BuiltInThemes`, `ThemeJsonCodec`.
  - Create `shared/src/commonMain/kotlin/com/sketchify/ui/theme/SketchifyColors.kt` — Compose `SketchifyColors`, `LocalSketchifyColors`, Material3 `darkColorScheme`/`lightColorScheme` mapping.
  - Modify `shared/src/commonMain/kotlin/com/sketchify/ui/theme/SketchifyTheme.kt` — `SketchifyTheme.colors` accessor and `SketchifyTheme(theme = ...)` composable provider.
  - Test `shared/src/commonTest/kotlin/com/sketchify/domain/model/ThemeModelsTest.kt`.
- **Task 2 — SQLite Migration, Persistence & Drive Sync (`:shared`):**
  - Create `shared/src/commonMain/sqldelight/com/sketchify/db/1.sqm` — v1 → v2 migration adding `themes` table and `idx_themes_deleted`.
  - Modify `shared/src/commonMain/sqldelight/com/sketchify/db/Sketchify.sq` — `themes` table + queries.
  - Modify `shared/src/commonMain/kotlin/com/sketchify/data/NoteRepository.kt` — custom **Theme** CRUD, soft-delete, local `activeThemeId`, and `resolveActiveTheme()` fallback.
  - Modify `shared/src/commonMain/kotlin/com/sketchify/sync/DriveSyncEngine.kt` — `ENTITY_TYPE_THEME` (`Sketchify/themes/<themeId>.json`) bootstrap, incremental pull, push, LWW, and removal.
  - Tests in `DesktopDriverFactoryTest.kt`, `NoteRepositoryTest.kt`, `DriveSyncEngineTest.kt`.
- **Task 3 — Theme-Bound Ink Strokes, Cache, Syntax, LaTeX & Vault Export (`:shared`):**
  - Modify `InkModels.kt`, `InkTool.kt`, `InkEngine.kt`, `InkCanvasRenderer.kt`, `InkCanvasComposable.kt`, `InkFocusOverlay.kt`, `CodeSyntaxHighlighter.kt`, `CodeBlockView.kt`, `RenderedBlockView.kt`, `VaultExporter.kt`.
  - Tests in `InkEngineTest.kt`, `InkRenderOrderTest.kt`, `LaTeXSafetyAndHighlighterTest.kt`, `VaultExporterTest.kt`.
- **Task 4 — Shared UI Migration, Graph Theming & Shared Appearance Settings / Custom Theme Editor (`:shared`):**
  - Modify `NoteEditorScreen.kt`, `ImageBlockView.kt`, `NoteTreeSidebar.kt`, `QuickSearchModal.kt`, `ShortcutsHelpPanel.kt`, `TrashScreen.kt`, `BlobGraphScreen.kt`.
  - Create `shared/src/commonMain/kotlin/com/sketchify/ui/theme/ThemeEditorState.kt` — pure draft state, HSV↔RGB helpers, hex/name validation.
  - Create `shared/src/commonMain/kotlin/com/sketchify/ui/theme/AppearanceSettingsPanel.kt` — Theme selector, clone/duplicate/delete, JSON import/export dialogs, live mini-preview card, 22-slot grouped hex + HSV slider editor.
  - Test `shared/src/commonTest/kotlin/com/sketchify/ui/theme/ThemeEditorStateTest.kt`.
- **Task 5 — Desktop & Android Wiring, Sectioned Settings Modal, Platform Chrome & Cleanup (`:desktopApp` & `:androidApp`):**
  - Modify `DesktopWorkspaceController.kt`, `SyncSettingsModal.kt`, `SketchifyDesktopApp.kt`, `DesktopOAuthHelper.kt`.
  - Modify `AndroidWorkspaceController.kt`, `MainActivity.kt`, `MobileFormattingBar.kt`, `AndroidOAuthHelper.kt`.
  - Modify `SketchifyTheme.kt` (remove public `CatppuccinMocha` escape hatch once zero UI callers remain).
  - Tests in `DesktopWorkspaceControllerTest.kt`, `DesktopWorkspaceSyncTest.kt`, `AndroidWorkspaceControllerTest.kt`.

---

### Task 1: Theme Domain Model, Built-in Palettes, JSON Codec & Compose `SketchifyTheme` Foundation

**Files:**
- Create: `shared/src/commonMain/kotlin/com/sketchify/domain/model/ThemeModels.kt`
- Create: `shared/src/commonMain/kotlin/com/sketchify/ui/theme/SketchifyColors.kt`
- Modify: `shared/src/commonMain/kotlin/com/sketchify/ui/theme/SketchifyTheme.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchify/domain/model/ThemeModelsTest.kt`

**Interfaces:**
- Consumes: `SketchifyJson` (`shared/src/commonMain/kotlin/com/sketchify/domain/model/NoteModels.kt`), `generateUuid()` (existing ID generator used by `NoteId.new()`).
- Produces:
  - `@Serializable @JvmInline value class ThemeId(val value: String)` with `companion object { val CATPPUCCIN_MOCHA = ThemeId("catppuccin-mocha"); val DEFAULT_DARK = ThemeId("default-dark"); val DEFAULT_LIGHT = ThemeId("default-light"); fun new(): ThemeId }`
  - `@Serializable enum class InkColorRole { TEXT, SKY, PRIMARY, WARM, SUCCESS, DANGER, WARNING, PINK, TEAL }`
  - `enum class ThemeSlotGroup { SURFACES, TEXT, ACCENTS }`
  - `@Serializable data class ThemePalette(val backdrop: Int, val panel: Int, val background: Int, val surface0: Int, val surface1: Int, val surface2: Int, val overlay0: Int, val overlay1: Int, val overlay2: Int, val text: Int, val subtext1: Int, val subtext0: Int, val primary: Int, val secondary: Int, val blue: Int, val sky: Int, val teal: Int, val success: Int, val warning: Int, val warm: Int, val pink: Int, val danger: Int)` with `fun argbFor(role: InkColorRole): Int`
  - `enum class ThemeColorSlot(val key: String, val label: String, val group: ThemeSlotGroup, val hint: String)` (all 22 slots) with `fun read(palette: ThemePalette): Int` and `fun withColor(palette: ThemePalette, argb: Int): ThemePalette`
  - `@Serializable data class SketchifyThemeDefinition(val id: ThemeId, val name: String, val isDark: Boolean, val palette: ThemePalette, val isBuiltIn: Boolean = false, val updatedAtEpochMs: Long = 0L, val deletedAtEpochMs: Long? = null)`
  - `object BuiltInThemes { val CatppuccinMocha: SketchifyThemeDefinition; val DefaultDark: SketchifyThemeDefinition; val DefaultLight: SketchifyThemeDefinition; val all: List<SketchifyThemeDefinition>; fun byId(id: ThemeId): SketchifyThemeDefinition?; fun isBuiltInId(id: ThemeId): Boolean }`
  - `object ThemeJsonCodec { fun formatHexRgb(argb: Int): String; fun parseHexArgb(raw: String): Int?; fun encodeForTransfer(theme: SketchifyThemeDefinition): String; fun decodeFromTransfer(rawJson: String, newId: () -> ThemeId = ThemeId::new, nowEpochMs: Long = 0L): Result<SketchifyThemeDefinition> }`
  - `data class SketchifyColors(...)` (22 `Color` properties + `val isDark: Boolean` + `fun colorFor(role: InkColorRole): Color` + `fun toMaterialColorScheme(): ColorScheme`), `fun ThemePalette.toComposeColors(isDark: Boolean): SketchifyColors`, `fun SketchifyThemeDefinition.toComposeColors(): SketchifyColors`
  - `val LocalSketchifyColors: ProvidableCompositionLocal<SketchifyColors>`
  - `object SketchifyTheme { val colors: SketchifyColors @Composable @ReadOnlyComposable get() = LocalSketchifyColors.current }`
  - `@Composable fun SketchifyTheme(theme: SketchifyThemeDefinition = BuiltInThemes.CatppuccinMocha, content: @Composable () -> Unit)`

- [ ] **Step 1: Write failing tests in `ThemeModelsTest.kt` (including Review Focus #3)**

Add tests asserting:
1. `BuiltInThemes.CatppuccinMocha` has `id == ThemeId.CATPPUCCIN_MOCHA`, `isDark == true`, `isBuiltIn == true`, and all 22 ARGB values match the existing `CatppuccinMocha` palette verbatim (`backdrop = 0xFF11111B`, `panel = 0xFF181825`, `background = 0xFF1E1E2E`, `surface0 = 0xFF313244`, `surface1 = 0xFF45475A`, `surface2 = 0xFF585B70`, `overlay0 = 0xFF6C7086`, `overlay1 = 0xFF7F849C`, `overlay2 = 0xFF9399B2`, `text = 0xFFCDD6F4`, `subtext1 = 0xFFBAC2DE`, `subtext0 = 0xFFA6ADC8`, `primary = 0xFFCBA6F7`, `secondary = 0xFFB4BEFE`, `blue = 0xFF89B4FA`, `sky = 0xFF89DCEB`, `teal = 0xFF94E2D5`, `success = 0xFFA6E3A1`, `warning = 0xFFF9E2AF`, `warm = 0xFFFAB387`, `pink = 0xFFF5C2E7`, `danger = 0xFFF38BA8`).
2. `BuiltInThemes.DefaultDark` (`isDark == true`) and `BuiltInThemes.DefaultLight` (`isDark == false`) are distinct, non-zero opaque (`alpha == 0xFF`) across all 22 slots, and `toComposeColors().toMaterialColorScheme()` produces matching `background`/`onBackground`/`primary` values.
3. `ThemeColorSlot.entries.size == 22` (9 `SURFACES`, 3 `TEXT`, 10 `ACCENTS`), all keys unique, and `slot.read(slot.withColor(palette, 0xFF123456.toInt())) == 0xFF123456.toInt()` for every slot.
4. `ThemePalette.argbFor(role)` resolves all 9 `InkColorRole` values to their matching slots (`TEXT -> text`, `SKY -> sky`, `PRIMARY -> primary`, `WARM -> warm`, `SUCCESS -> success`, `DANGER -> danger`, `WARNING -> warning`, `PINK -> pink`, `TEAL -> teal`).
5. **Review Focus #3 (`ThemeJsonCodec`):**
   - Round-trip `encodeForTransfer(BuiltInThemes.DefaultLight)` → `decodeFromTransfer(json, newId = { ThemeId("custom-1") }, nowEpochMs = 42L)` returns `isSuccess == true` with `id == ThemeId("custom-1")`, `isBuiltIn == false`, `updatedAtEpochMs == 42L`, identical `name`, `isDark`, and all 22 colors.
   - `parseHexArgb` accepts `"#1e1e2e"`, `"1E1E2E"`, `" #a6e3a1 "` and rejects `""`, `"#123"`, `"#1234567"`, `"#GGGGGG"`.
   - `decodeFromTransfer` returns `isFailure == true` on: malformed JSON, blank `name`, missing any 1 of the 22 color keys, invalid hex value on a slot, and JSON with `"id": "catppuccin-mocha"` never returns `ThemeId.CATPPUCCIN_MOCHA` or `isBuiltIn = true` (always mints a fresh custom `ThemeId` via `newId`).

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*ThemeModelsTest"`
Expected: FAIL (`ThemeId`, `ThemePalette`, `BuiltInThemes`, `ThemeJsonCodec` unresolved).

- [ ] **Step 3: Implement `ThemeModels.kt`, `SketchifyColors.kt`, and update `SketchifyTheme.kt`**

- Pin the exact neutral built-in palettes in `BuiltInThemes`:
  - **Default Dark** (`isDark = true`, neutral charcoal + classic blue): `backdrop = #0E0F12`, `panel = #14161A`, `background = #1A1C22`, `surface0 = #242730`, `surface1 = #2F3340`, `surface2 = #3D4252`, `overlay0 = #5A6072`, `overlay1 = #767D92`, `overlay2 = #9299AD`, `text = #E6E9F0`, `subtext1 = #C7CDD9`, `subtext0 = #9FA7B8`, `primary = #5B9BFF`, `secondary = #8AB4FF`, `blue = #4F94F9`, `sky = #56C2E6`, `teal = #3EC4B0`, `success = #57C983`, `warning = #E6B84C`, `warm = #E8935A`, `pink = #E27BB6`, `danger = #EE6B7B`.
  - **Default Light** (`isDark = false`, crisp off-white/white + classic blue, high-contrast ink/accents on `#F6F7FA` paper): `backdrop = #E5E8EE`, `panel = #F6F7FA`, `background = #FFFFFF`, `surface0 = #EBEEF4`, `surface1 = #DCE1EB`, `surface2 = #C5CCD9`, `overlay0 = #8A93A5`, `overlay1 = #6B7487`, `overlay2 = #555E70`, `text = #1B1F2A`, `subtext1 = #384052`, `subtext0 = #5A6376`, `primary = #2563EB`, `secondary = #4F46E5`, `blue = #1D4ED8`, `sky = #0284C7`, `teal = #0D9488`, `success = #15803D`, `warning = #B45309`, `warm = #C2410C`, `pink = #BE185D`, `danger = #DC2626`.
- In `ThemeJsonCodec`, serialize portable transfer JSON as `{ "version": 1, "name": "...", "isDark": true|false, "colors": { "<slot.key>": "#rrggbb", ... } }` using `kotlinx.serialization.json.JsonObject` so missing/bad slots report the exact slot name in `Result.failure(IllegalArgumentException(...))`. Reject payloads larger than 64 KiB and names longer than 60 chars.
- In `SketchifyTheme.kt`, keep existing `object CatppuccinMocha` temporarily (will be retired in Task 5 after all call sites migrate) so existing modules stay green, and expose `object SketchifyTheme { val colors ... }` + `@Composable fun SketchifyTheme(theme: SketchifyThemeDefinition = BuiltInThemes.CatppuccinMocha, content: @Composable () -> Unit)`.

- [ ] **Step 4: Run tests to verify GREEN**

Run: `.\gradlew.bat :shared:jvmTest --tests "*ThemeModelsTest"`
Expected: PASS (0 warnings).

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchify/domain/model/ThemeModels.kt shared/src/commonMain/kotlin/com/sketchify/ui/theme/SketchifyColors.kt shared/src/commonMain/kotlin/com/sketchify/ui/theme/SketchifyTheme.kt shared/src/commonTest/kotlin/com/sketchify/domain/model/ThemeModelsTest.kt
git commit -m "feat: add 22-slot Theme domain model, built-in palettes, JSON codec, and Compose Theme provider"
```

---

### Task 2: SQLite Migration (`v1 → v2`), Custom Theme Persistence & Google Drive Sync

**Files:**
- Create: `shared/src/commonMain/sqldelight/com/sketchify/db/1.sqm`
- Modify: `shared/src/commonMain/sqldelight/com/sketchify/db/Sketchify.sq`
- Modify: `shared/src/commonMain/kotlin/com/sketchify/data/NoteRepository.kt`
- Modify: `shared/src/commonMain/kotlin/com/sketchify/sync/DriveSyncEngine.kt`
- Test: `shared/src/jvmTest/kotlin/com/sketchify/data/DesktopDriverFactoryTest.kt`
- Test: `shared/src/jvmTest/kotlin/com/sketchify/data/NoteRepositoryTest.kt`
- Test: `shared/src/jvmTest/kotlin/com/sketchify/sync/DriveSyncEngineTest.kt`

**Interfaces:**
- Consumes: `ThemeId`, `ThemePalette`, `SketchifyThemeDefinition`, `BuiltInThemes` (Task 1), existing `sync_dirty` & `sync_state` tables.
- Produces:
  - SQLDelight `SketchifyDatabase.Schema.version == 2` with migration `1.sqm` (`themes` table + `idx_themes_deleted`).
  - `NoteRepository` methods:
    - `fun saveCustomTheme(theme: SketchifyThemeDefinition, markDirty: Boolean = true)`
    - `fun getCustomTheme(id: ThemeId): SketchifyThemeDefinition?`
    - `fun listActiveCustomThemes(): List<SketchifyThemeDefinition>`
    - `fun listAllAvailableThemes(): List<SketchifyThemeDefinition>` *(built-ins in order: Catppuccin Mocha, Default Dark, Default Light, followed by active custom themes sorted by name, then id)*
    - `fun softDeleteCustomTheme(id: ThemeId, markDirty: Boolean = true): Result<Unit>`
    - `fun getActiveThemeId(): ThemeId` *(reads `sync_state` key `KEY_ACTIVE_THEME_ID = "ui.activeThemeId"`, default `ThemeId.CATPPUCCIN_MOCHA`)*
    - `fun setActiveThemeId(id: ThemeId)` *(local-only, never marks `sync_dirty`)*
    - `fun resolveActiveTheme(): SketchifyThemeDefinition` *(resolves `getActiveThemeId()` from built-ins or non-deleted custom themes; falls back to `BuiltInThemes.CatppuccinMocha`)*
  - `DriveSyncEngine` constants & sync support:
    - `DriveSyncEngine.ENTITY_TYPE_THEME = "theme"`
    - `DriveSyncEngine.KEY_FOLDER_THEMES = "drive.folder.themes"`
    - Syncs custom themes as `Sketchify/themes/<themeId>.json` (bootstrap, incremental `changes.list`, push dirty, LWW by `updatedAtEpochMs`, tombstone/removal propagation, malformed-JSON safe skip, stale Drive ID 404 recovery).

- [ ] **Step 1: Write failing tests in `DesktopDriverFactoryTest.kt`, `NoteRepositoryTest.kt`, and `DriveSyncEngineTest.kt` (Review Focus #1 & #2)**

Add tests asserting:
1. **Review Focus #1 (`DesktopDriverFactoryTest`):** Open a fresh SQLite file with raw JDBC/driver, create the v1 schema (`notes`, `note_links`, `notes_fts`, `sync_dirty`, `sync_state` — NO `themes` table), insert a Note and a `sync_state` row, set `PRAGMA user_version = 1`, close it, then reopen via `DesktopDriverFactory.createDatabase(dbPath)`. Assert `PRAGMA user_version == 2`, the v1 Note and `sync_state` entry are intact, and `NoteRepository.saveCustomTheme` + `listActiveCustomThemes` succeed.
2. **`NoteRepositoryTest`:**
   - Fresh DB defaults `getActiveThemeId()` to `ThemeId.CATPPUCCIN_MOCHA` and `listAllAvailableThemes()` returns the 3 built-ins.
   - `saveCustomTheme` persists custom theme, marks `sync_dirty` with `ENTITY_TYPE_THEME`, and rejects built-in IDs (`IllegalArgumentException`).
   - `softDeleteCustomTheme` sets `deleted_at`, hides it from `listActiveCustomThemes()`, rejects built-in IDs, and `resolveActiveTheme()` falls back to `BuiltInThemes.CatppuccinMocha` when the active custom theme is deleted.
   - `setActiveThemeId` persists locally across repository instances without creating a `sync_dirty` entry.
3. **Review Focus #2 (`DriveSyncEngineTest`):**
   - Device A creates a custom **Theme**, syncs (`pushed == 1` to `Sketchify/themes/<themeId>.json`); Device B with local active theme `DEFAULT_LIGHT` bootstraps/pulls (`pulled == 1`), receives the custom **Theme**, and keeps `repoB.getActiveThemeId() == ThemeId.DEFAULT_LIGHT` untouched!
   - Device A edits the custom **Theme** with newer `updatedAtEpochMs`, Device B pulls via incremental `changes.list` and sees updated name/colors (LWW; older remote does not overwrite newer local).
   - Device B sets the custom **Theme** active, then Device A soft-deletes it and syncs; Device B syncs, receives the tombstone (`deletedAtEpochMs != null`), and `repoB.resolveActiveTheme().id == ThemeId.CATPPUCCIN_MOCHA`!
   - A malformed/corrupt JSON file in `Sketchify/themes/bad.json` is skipped without failing sync or wedging `startPageToken`; stale cached Drive file ID (404) recovers cleanly on push.

- [ ] **Step 2: Run tests to verify they fail**

Run: `.\gradlew.bat :shared:jvmTest --tests "*DesktopDriverFactoryTest" --tests "*NoteRepositoryTest" --tests "*DriveSyncEngineTest"`
Expected: FAIL (`themes` queries / `saveCustomTheme` / `ENTITY_TYPE_THEME` not defined).

- [ ] **Step 3: Implement `1.sqm`, `Sketchify.sq`, `NoteRepository.kt`, and `DriveSyncEngine.kt`**

- Create `shared/src/commonMain/sqldelight/com/sketchify/db/1.sqm` with `CREATE TABLE IF NOT EXISTS themes (...)` and `CREATE INDEX IF NOT EXISTS idx_themes_deleted ON themes(deleted_at);`. Add matching table & queries (`upsertTheme`, `selectThemeById`, `selectActiveCustomThemes`, `updateThemeDeletedAt`) to `Sketchify.sq`.
- In `NoteRepository.kt`: serialize `ThemePalette` via `SketchifyJson` into `palette_json`. Enforce `!BuiltInThemes.isBuiltInId(theme.id)` and `theme.name.isNotBlank()` on writes. Use `KEY_ACTIVE_THEME_ID = "ui.activeThemeId"` in `sync_state`.
- In `DriveSyncEngine.kt`: add `themesId` to `DriveFolders`, ensure `Sketchify/themes` folder, handle `PendingRemoteOp.UpsertTheme`, bootstrap `listFiles(token, folders.themesId)`, handle incremental upserts & Drive removals (respecting `isPendingDirty` / `lastSyncedAt` just like Notes), and push dirty `ENTITY_TYPE_THEME` rows using `uploadWithStaleIdRecovery`. Guard against remote JSON trying to write a built-in ID (`if (BuiltInThemes.isBuiltInId(theme.id)) skip`).

- [ ] **Step 4: Run tests to verify GREEN**

Run: `.\gradlew.bat :shared:jvmTest --tests "*DesktopDriverFactoryTest" --tests "*NoteRepositoryTest" --tests "*DriveSyncEngineTest"`
Expected: PASS (0 warnings).

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/sqldelight/com/sketchify/db/1.sqm shared/src/commonMain/sqldelight/com/sketchify/db/Sketchify.sq shared/src/commonMain/kotlin/com/sketchify/data/NoteRepository.kt shared/src/commonMain/kotlin/com/sketchify/sync/DriveSyncEngine.kt shared/src/jvmTest/kotlin/com/sketchify/data/DesktopDriverFactoryTest.kt shared/src/jvmTest/kotlin/com/sketchify/data/NoteRepositoryTest.kt shared/src/jvmTest/kotlin/com/sketchify/sync/DriveSyncEngineTest.kt
git commit -m "feat: add SQLite v2 themes migration, custom Theme persistence, and Google Drive theme sync"
```

---

### Task 3: Theme-Bound Ink Canvas Strokes, Cache Invalidation, Syntax Highlighting, LaTeX & Vault SVG Export

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/sketchify/domain/model/InkModels.kt`
- Modify: `shared/src/commonMain/kotlin/com/sketchify/ink/tools/InkTool.kt`
- Modify: `shared/src/commonMain/kotlin/com/sketchify/ink/InkEngine.kt`
- Modify: `shared/src/commonMain/kotlin/com/sketchify/ink/render/InkCanvasRenderer.kt`
- Modify: `shared/src/commonMain/kotlin/com/sketchify/ink/ui/InkCanvasComposable.kt`
- Modify: `shared/src/commonMain/kotlin/com/sketchify/ink/ui/InkFocusOverlay.kt`
- Modify: `shared/src/commonMain/kotlin/com/sketchify/ui/editor/CodeSyntaxHighlighter.kt`
- Modify: `shared/src/commonMain/kotlin/com/sketchify/ui/editor/CodeBlockView.kt`
- Modify: `shared/src/commonMain/kotlin/com/sketchify/ui/editor/RenderedBlockView.kt`
- Modify: `shared/src/commonMain/kotlin/com/sketchify/export/VaultExporter.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchify/ink/InkEngineTest.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchify/ink/render/InkRenderOrderTest.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchify/ui/editor/LaTeXSafetyAndHighlighterTest.kt`
- Test: `shared/src/jvmTest/kotlin/com/sketchify/export/VaultExporterTest.kt`

**Interfaces:**
- Consumes: `InkColorRole`, `ThemePalette`, `BuiltInThemes`, `SketchifyColors`, `SketchifyTheme.colors` (Task 1).
- Produces:
  - `Stroke(..., val colorRole: InkColorRole? = null)` *(default `null` preserves backward compatibility with existing JSON ink files)*
  - `InkEngineState(..., val penColorRole: InkColorRole = InkColorRole.TEXT, val highlighterColorRole: InkColorRole = InkColorRole.WARNING)`
  - `InkEngine.setPenColorRole(role: InkColorRole, fallbackArgb: Int)` and `InkEngine.setHighlighterColorRole(role: InkColorRole, fallbackArgb: Int)` *(existing `setPenColor`/`setHighlighterColor` clear `colorRole = null` only if explicitly called with arbitrary ARGB, or keep existing tests passing cleanly)*
  - `InkBandCache.sync(canvas: InkCanvasData, renderScale: Float, colors: SketchifyColors = BuiltInThemes.CatppuccinMocha.toComposeColors()): Set<Int>`
  - `drawInkCanvas(..., colors: SketchifyColors)`
  - `InkColorPreset(val name: String, val role: InkColorRole)` in `InkToolbarPresets` (`PenColors`: `TEXT`, `SKY`, `PRIMARY`, `WARM`, `SUCCESS`, `DANGER`, `WARNING`; `HighlighterColors`: `WARNING`, `PINK`, `TEAL`, `WARM`)
  - `highlightCode(source: String, language: String, colors: SketchifyColors = BuiltInThemes.CatppuccinMocha.toComposeColors()): AnnotatedString`
  - `VaultExporter.exportToDirectory(outputDir: String, themePalette: ThemePalette = BuiltInThemes.CatppuccinMocha.palette): ExportSummary` and `exportTo(writer: ExportFileWriter, themePalette: ThemePalette = BuiltInThemes.CatppuccinMocha.palette): ExportSummary` and `renderInkCanvasSvg(canvas: InkCanvasData, palette: ThemePalette = BuiltInThemes.CatppuccinMocha.palette): String`

- [ ] **Step 1: Write failing tests across `InkEngineTest`, `InkRenderOrderTest`, `LaTeXSafetyAndHighlighterTest`, and `VaultExporterTest` (Review Focus #4)**

Add tests asserting:
1. **`InkEngineTest`:** Drawing with default pen stamps `colorRole == InkColorRole.TEXT`; calling `setPenColorRole(InkColorRole.DANGER, ...)` stamps `colorRole == InkColorRole.DANGER`; drawing with highlighter stamps `colorRole == InkColorRole.WARNING`; deserializing a legacy `Stroke` JSON without `"colorRole"` yields `colorRole == null` and preserves `colorArgb`.
2. **Review Focus #4 (`InkRenderOrderTest`):**
   - `resolveStrokeColor(stroke, colors)` returns `colors.colorFor(role)` when `stroke.colorRole != null` (e.g., `TEXT` resolves to `#CDD6F4` in Catppuccin Mocha and `#1B1F2A` in Default Light), and falls back to `Color(stroke.colorArgb)` when `stroke.colorRole == null`.
   - `InkBandCache.sync(canvas, 1f, mochaColors)` → second call with same `mochaColors` returns `emptySet()` (O(1) hit); third call with `lightColors` invalidates all bands (`(0..maxBand).toSet()`)!
3. **`LaTeXSafetyAndHighlighterTest`:** Calling `highlightCode("val x = 1 // c", "kotlin", BuiltInThemes.DefaultLight.toComposeColors())` colors keyword with Default Light `primary`, number with `warm`, comment with `overlay1` (distinct from Catppuccin Mocha).
4. **`VaultExporterTest`:** Exporting a canvas with one `colorRole = InkColorRole.TEXT` stroke and one legacy `colorRole = null, colorArgb = 0xFF112233` stroke using `BuiltInThemes.DefaultLight.palette` writes SVG with `fill="#f6f7fa"` (Default Light paper), grid `stroke="#ebeef4"` (Default Light `surface0`), `#1b1f2a` for the role-bound stroke, and `#112233` for the legacy stroke. Existing Catppuccin Mocha export test remains green.

- [ ] **Step 2: Run tests to verify they fail**

Run: `.\gradlew.bat :shared:jvmTest --tests "*InkEngineTest" --tests "*InkRenderOrderTest" --tests "*LaTeXSafetyAndHighlighterTest" --tests "*VaultExporterTest"`
Expected: FAIL (`colorRole` / `colors` parameter / `themePalette` parameter not defined).

- [ ] **Step 3: Implement Ink, Syntax, LaTeX & VaultExporter theming**

- Add `val colorRole: InkColorRole? = null` to `Stroke` in `InkModels.kt`, propagate through `InkToolContext` & `BaseDrawingTool` in `InkTool.kt` and `InkEngine.kt`.
- Update `InkCanvasRenderer.kt`: add `resolveStrokeColor(stroke, colors)`, track `lastColors: SketchifyColors?` in `InkBandCache` (full invalidation when `lastColors != colors`), replace all 6 `CatppuccinMocha.*` calls with `colors.*` (`panel`, `surface0`, `surface1`, `warm`, `secondary`, `primary`).
- Update `InkCanvasComposable.kt` and `InkFocusOverlay.kt`: update `InkToolbarPresets` to use `InkColorRole`, pass `SketchifyTheme.colors` into `drawInkCanvas` and `InkBandCache.sync`, replace all `CatppuccinMocha.*` with `SketchifyTheme.colors.*`.
- Update `CodeSyntaxHighlighter.kt` and `CodeBlockView.kt`: pass `SketchifyTheme.colors` to `highlightCode`, key `remember(block.language, colors)` on `colors`, replace all `CatppuccinMocha.*`.
- Update `RenderedBlockView.kt`: in `SafeLatexView`, key `remember(fontSize, colors.text, colors.isDark)`, select `LatexTheme.dark` vs `LatexTheme.light`, pass `isDarkTheme = colors.isDark`, replace all `CatppuccinMocha.*`.
- Update `VaultExporter.kt`: accept `themePalette: ThemePalette = BuiltInThemes.CatppuccinMocha.palette` on `exportToDirectory`, `exportTo`, and `renderInkCanvasSvg`; emit `ThemeJsonCodec.formatHexRgb(palette.panel)` / `surface0` and `stroke.colorRole?.let(palette::argbFor) ?: stroke.colorArgb`.

- [ ] **Step 4: Run tests to verify GREEN**

Run: `.\gradlew.bat :shared:jvmTest --tests "*InkEngineTest" --tests "*InkRenderOrderTest" --tests "*LaTeXSafetyAndHighlighterTest" --tests "*VaultExporterTest"`
Expected: PASS (0 warnings).

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchify/domain/model/InkModels.kt shared/src/commonMain/kotlin/com/sketchify/ink shared/src/commonMain/kotlin/com/sketchify/ui/editor/CodeSyntaxHighlighter.kt shared/src/commonMain/kotlin/com/sketchify/ui/editor/CodeBlockView.kt shared/src/commonMain/kotlin/com/sketchify/ui/editor/RenderedBlockView.kt shared/src/commonMain/kotlin/com/sketchify/export/VaultExporter.kt shared/src/commonTest/kotlin/com/sketchify/ink shared/src/commonTest/kotlin/com/sketchify/ui/editor/LaTeXSafetyAndHighlighterTest.kt shared/src/jvmTest/kotlin/com/sketchify/export/VaultExporterTest.kt
git commit -m "feat: bind Ink Canvas strokes, cache, syntax highlighting, LaTeX, and SVG export to active Theme"
```

---

### Task 4: Migrate Remaining Shared UI & Graph + Build Shared Appearance Settings & Custom Theme Editor

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/sketchify/ui/editor/NoteEditorScreen.kt`
- Modify: `shared/src/commonMain/kotlin/com/sketchify/ui/editor/ImageBlockView.kt`
- Modify: `shared/src/commonMain/kotlin/com/sketchify/ui/tree/NoteTreeSidebar.kt`
- Modify: `shared/src/commonMain/kotlin/com/sketchify/ui/search/QuickSearchModal.kt`
- Modify: `shared/src/commonMain/kotlin/com/sketchify/ui/help/ShortcutsHelpPanel.kt`
- Modify: `shared/src/commonMain/kotlin/com/sketchify/ui/trash/TrashScreen.kt`
- Modify: `shared/src/commonMain/kotlin/com/sketchify/graph/BlobGraphScreen.kt`
- Create: `shared/src/commonMain/kotlin/com/sketchify/ui/theme/ThemeEditorState.kt`
- Create: `shared/src/commonMain/kotlin/com/sketchify/ui/theme/AppearanceSettingsPanel.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchify/ui/theme/ThemeEditorStateTest.kt`

**Interfaces:**
- Consumes: `ThemeId`, `ThemePalette`, `ThemeColorSlot`, `ThemeSlotGroup`, `SketchifyThemeDefinition`, `BuiltInThemes`, `ThemeJsonCodec`, `SketchifyTheme`, `SketchifyColors` (Task 1).
- Produces:
  - `data class HsvColor(val hue: Float, val saturation: Float, val value: Float)` + `argbToHsv(argb: Int): HsvColor` + `hsvToArgb(hsv: HsvColor): Int`
  - `data class ThemeEditorDraft(val editingId: ThemeId?, val name: String, val isDark: Boolean, val palette: ThemePalette, val hexInputs: Map<ThemeColorSlot, String>, val expandedSlot: ThemeColorSlot? = null)` with companion `fromTemplate(source: SketchifyThemeDefinition, newName: String): ThemeEditorDraft` and `fromExisting(theme: SketchifyThemeDefinition): ThemeEditorDraft`, plus `withHexInput(slot, raw)`, `withHsv(slot, hsv)`, `invalidSlots(): Set<ThemeColorSlot>`, `canSave(): Boolean`, and `toDefinition(newId, nowEpochMs): Result<SketchifyThemeDefinition>`
  - `@Composable fun AppearanceSettingsPanel(themes: List<SketchifyThemeDefinition>, activeThemeId: ThemeId, onSelectTheme: (ThemeId) -> Unit, onSaveCustomTheme: (SketchifyThemeDefinition) -> Unit, onDuplicateTheme: (ThemeId) -> Unit, onDeleteCustomTheme: (ThemeId) -> Unit, onImportThemeJson: (String) -> Result<SketchifyThemeDefinition>, onCopyThemeJson: (ThemeId) -> Unit, modifier: Modifier = Modifier)`

- [ ] **Step 1: Write failing tests in `ThemeEditorStateTest.kt` (Review Focus #5)**

Add tests asserting:
1. **Review Focus #5 (HSV↔RGB boundaries & stability):** `hsvToArgb(argbToHsv(argb))` round-trips within `±1` per RGB channel across primaries (`#FF0000`, `#00FF00`, `#0000FF`), Catppuccin Mauve (`#CBA6F7`), Default Light Blue (`#2563EB`), and degenerate achromatic values (`#000000`, `#808080`, `#FFFFFF`) with zero `NaN` or out-of-range HSV components (`hue in 0f..360f`, `s in 0f..1f`, `v in 0f..1f`).
2. **Review Focus #5 (Partial/invalid hex editing):** `draft.withHexInput(ThemeColorSlot.PRIMARY, "#1a")` keeps `draft.palette.primary` unchanged, marks `ThemeColorSlot.PRIMARY` in `invalidSlots()`, sets `canSave() == false`; subsequently calling `withHexInput(ThemeColorSlot.PRIMARY, "#2563eb")` clears `invalidSlots()`, updates `palette.primary`, and restores `canSave() == true`.
3. `ThemeEditorDraft.fromTemplate(BuiltInThemes.CatppuccinMocha, "My Theme")` produces `editingId == null` and `toDefinition` mints a fresh non-built-in `ThemeId`; blank name sets `canSave() == false` and `toDefinition` returns `Result.failure`.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*ThemeEditorStateTest"`
Expected: FAIL (`ThemeEditorDraft` / `argbToHsv` not defined).

- [ ] **Step 3: Migrate remaining 7 `:shared` composables & implement `ThemeEditorState.kt` + `AppearanceSettingsPanel.kt`**

- Replace every `CatppuccinMocha.*` reference in `NoteEditorScreen.kt`, `ImageBlockView.kt`, `NoteTreeSidebar.kt`, `QuickSearchModal.kt`, `ShortcutsHelpPanel.kt`, `TrashScreen.kt`, and `BlobGraphScreen.kt` with `val colors = SketchifyTheme.colors` (using `listOf(colors.primary, colors.blue, colors.teal, colors.warm, colors.pink, colors.success)` for `BlobGraphScreen`'s 6-color blob accents).
- Implement `ThemeEditorState.kt` with pure HSV↔RGB math, partial-hex safety, and draft validation.
- Implement `AppearanceSettingsPanel.kt`:
  - **List mode:** Compact built-in & custom **Theme** cards (5-dot swatch strip, Dark/Light badge, active border/checkmark, one-click apply, Duplicate & Copy JSON on every Theme, Edit & Delete on custom Themes), plus **+ New Theme** (opens template picker to clone Catppuccin Mocha / Default Dark / Default Light / any custom Theme) and **Import JSON** inline panel/dialog (multi-line paste box, inline validation error banner, Import button).
  - **Editor mode:** Name input, Dark/Light toggle pills, **Live Mini-Preview Card** wrapped in `SketchifyTheme(previewDefinition)` (showing sample heading/body/link, highlighted code snippet, mini ink stroke on paper grid, mini graph blob), and the **22 `ThemeColorSlot` rows** grouped under `Surfaces & Borders (9)`, `Text (3)`, `Accents (10)`. Clicking a row's swatch toggles inline H / S / V sliders right beneath it; `#RRGGBB` text input stays in sync with sliders and highlights red when invalid. Footer has **Cancel** and **Save Theme**.

- [ ] **Step 4: Run all `:shared:jvmTest` tests to verify GREEN**

Run: `.\gradlew.bat :shared:jvmTest`
Expected: PASS (0 warnings).

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchify/ui shared/src/commonMain/kotlin/com/sketchify/graph/BlobGraphScreen.kt shared/src/commonTest/kotlin/com/sketchify/ui/theme/ThemeEditorStateTest.kt
git commit -m "feat: migrate shared UI and Graph to SketchifyTheme and add shared Appearance & Custom Theme editor"
```

---

### Task 5: Desktop & Android Controller Wiring, Sectioned Settings Modal, Platform Chrome & Cleanup

**Files:**
- Modify: `desktopApp/src/jvmMain/kotlin/com/sketchify/desktop/DesktopWorkspaceController.kt`
- Modify: `desktopApp/src/jvmMain/kotlin/com/sketchify/desktop/SyncSettingsModal.kt`
- Modify: `desktopApp/src/jvmMain/kotlin/com/sketchify/desktop/SketchifyDesktopApp.kt`
- Modify: `desktopApp/src/jvmMain/kotlin/com/sketchify/desktop/auth/DesktopOAuthHelper.kt`
- Modify: `androidApp/src/main/kotlin/com/sketchify/android/AndroidWorkspaceController.kt`
- Modify: `androidApp/src/main/kotlin/com/sketchify/android/MainActivity.kt`
- Modify: `androidApp/src/main/kotlin/com/sketchify/android/ui/MobileFormattingBar.kt`
- Modify: `androidApp/src/main/kotlin/com/sketchify/android/auth/AndroidOAuthHelper.kt`
- Modify: `shared/src/commonMain/kotlin/com/sketchify/ui/theme/SketchifyTheme.kt`
- Test: `desktopApp/src/jvmTest/kotlin/com/sketchify/desktop/DesktopWorkspaceControllerTest.kt`
- Test: `desktopApp/src/jvmTest/kotlin/com/sketchify/desktop/DesktopWorkspaceSyncTest.kt`
- Test: `androidApp/src/test/kotlin/com/sketchify/android/AndroidWorkspaceControllerTest.kt`

**Interfaces:**
- Consumes: `NoteRepository` theme methods & `DriveSyncEngine` theme sync (Task 2), `VaultExporter` palette param (Task 3), `AppearanceSettingsPanel` & `SketchifyTheme` (Tasks 1 & 4).
- Produces:
  - `DesktopWorkspaceState` & `AndroidWorkspaceState` additions: `val availableThemes: List<SketchifyThemeDefinition> = BuiltInThemes.all`, `val activeTheme: SketchifyThemeDefinition = BuiltInThemes.CatppuccinMocha`
  - Controller methods on both `DesktopWorkspaceController` and `AndroidWorkspaceController`:
    - `fun selectTheme(id: ThemeId)`
    - `fun saveCustomTheme(theme: SketchifyThemeDefinition)`
    - `fun duplicateTheme(sourceId: ThemeId): SketchifyThemeDefinition?`
    - `fun deleteCustomTheme(id: ThemeId)`
    - `fun importThemeJson(rawJson: String): Result<SketchifyThemeDefinition>`
    - `fun exportThemeJson(id: ThemeId): String?`
  - Sectioned Settings modal (`Appearance` + `Sync & Export` on Desktop; `Appearance` + `Sync` on Android).
  - Dynamic Android system bars (`enableEdgeToEdge` dark/light polarity) & Chrome Custom Tab colors; themed Desktop OAuth HTML callback page.

- [ ] **Step 1: Write failing tests in `DesktopWorkspaceControllerTest.kt`, `DesktopWorkspaceSyncTest.kt`, and `AndroidWorkspaceControllerTest.kt` (Review Focus #2)**

Add tests asserting:
1. **`DesktopWorkspaceControllerTest`:**
   - Startup loads `availableThemes` (3 built-ins + any saved custom themes) and restores persisted `activeTheme` across controller restarts.
   - `selectTheme(ThemeId.DEFAULT_LIGHT)` updates `state.activeTheme` immediately; `saveCustomTheme` adds/updates and schedules sync; `duplicateTheme(ThemeId.CATPPUCCIN_MOCHA)` creates a non-built-in copy; `deleteCustomTheme` on the active custom theme falls back to `BuiltInThemes.CatppuccinMocha`; `importThemeJson` creates & selects valid custom theme and returns failure on invalid JSON; `exportVaultToDirectory` exports SVGs using `state.activeTheme.palette`.
2. **Review Focus #2 (`DesktopWorkspaceSyncTest`):**
   - Custom Theme created on Desktop pushes to Drive (`Sketchify/themes/<id>.json`), and pulling a remote deletion of the currently active custom Theme updates `state.activeTheme` to `BuiltInThemes.CatppuccinMocha` while pulling a new remote custom Theme never changes `state.activeTheme`.
3. **`AndroidWorkspaceControllerTest`:**
   - Mirrors startup restoration, `selectTheme`, `saveCustomTheme` (schedules Drive sync), `duplicateTheme`, `deleteCustomTheme` fallback, `importThemeJson`, and remote sync pull/delete fallback on `AndroidWorkspaceController`.

- [ ] **Step 2: Run tests to verify they fail**

Run:
```powershell
$env:ANDROID_HOME = "C:\Users\aaron\AppData\Local\Android\Sdk"
.\gradlew.bat :desktopApp:jvmTest --tests "*DesktopWorkspace*" :androidApp:testDebugUnitTest --tests "*AndroidWorkspaceControllerTest"
```
Expected: FAIL (`availableThemes` / `selectTheme` / `saveCustomTheme` not defined).

- [ ] **Step 3: Wire Desktop & Android controllers, sectioned Settings modals, platform chrome, and retire `CatppuccinMocha` direct usage**

- In `DesktopWorkspaceController.kt` & `AndroidWorkspaceController.kt`:
  - Load `availableThemes = repository.listAllAvailableThemes()` and `activeTheme = repository.resolveActiveTheme()` during initial load and after every sync reload (`reloadAfterSync`).
  - Implement `selectTheme`, `saveCustomTheme`, `duplicateTheme`, `deleteCustomTheme`, `importThemeJson`, `exportThemeJson`. Trigger `scheduleDebouncedSync()` on custom theme save/duplicate/delete/import (never on `selectTheme`).
  - Pass `state.value.activeTheme.palette` to `VaultExporter.exportToDirectory(...)` on Desktop.
- In `SyncSettingsModal.kt` (Desktop) and `MainActivity.kt` (Android):
  - Add top tab strip (**Appearance** | **Sync & Export** on Desktop; **Appearance** | **Sync** on Android) inside the Settings modal; embed `AppearanceSettingsPanel` on the Appearance tab, wiring `Copy JSON` to Compose `LocalClipboardManager` / platform clipboard + toast feedback.
  - Replace all `CatppuccinMocha.*` in `SyncSettingsModal.kt`, `SketchifyDesktopApp.kt`, `MainActivity.kt`, and `MobileFormattingBar.kt` with `SketchifyTheme.colors.*`.
- Platform chrome:
  - `SketchifyDesktopApp.kt`: wrap root in `SketchifyTheme(theme = state.activeTheme)` and pass `{ controller.state.value.activeTheme.palette }` into `DesktopOAuthHelper` so `sendHtmlResponse` renders CSS colors from the active **Theme**.
  - `MainActivity.kt`: wrap root in `SketchifyTheme(theme = state.activeTheme)`; add `LaunchedEffect(state.activeTheme.id, state.activeTheme.isDark, state.activeTheme.palette.panel)` calling `enableEdgeToEdge` with `SystemBarStyle.dark(panelArgb)` when `isDark` or `SystemBarStyle.light(panelArgb, panelArgb)` when `!isDark`.
  - `AndroidOAuthHelper.kt`: pass active `isDark` (`COLOR_SCHEME_DARK` vs `COLOR_SCHEME_LIGHT`) and `panelArgb` to `CustomTabsIntent.Builder`.
- Cleanup in `SketchifyTheme.kt`: remove the legacy public `object CatppuccinMocha` (or verify zero callers remain in `:shared`, `:desktopApp`, `:androidApp` outside `StylusSpikeApp.kt`).

- [ ] **Step 4: Run full verification suite across all 3 modules + grep check**

Run:
```powershell
$env:ANDROID_HOME = "C:\Users\aaron\AppData\Local\Android\Sdk"
.\gradlew.bat :shared:jvmTest :desktopApp:jvmTest :desktopApp:compileKotlinJvm :androidApp:testDebugUnitTest :androidApp:assembleDebug
Get-ChildItem -Path shared\src\commonMain, desktopApp\src\jvmMain, androidApp\src\main -Recurse -Filter *.kt | Select-String -Pattern "CatppuccinMocha\."
```
Expected: `BUILD SUCCESSFUL` with 0 Kotlin compiler warnings, all unit tests passing, APK assembled at `androidApp/build/outputs/apk/debug/androidApp-debug.apk`, and 0 `CatppuccinMocha.` hits outside `BuiltInThemes`!

- [ ] **Step 5: Commit**

```powershell
git add desktopApp androidApp shared/src/commonMain/kotlin/com/sketchify/ui/theme/SketchifyTheme.kt
git commit -m "feat: wire Theme selector, sectioned Settings modal, and platform chrome across Windows and Android"
```
