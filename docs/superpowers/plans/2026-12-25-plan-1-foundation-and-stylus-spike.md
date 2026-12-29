# Sketchify Plan 1: Foundation, Domain Core, SQLite & Windows Stylus Spike

> **For agentic workers:** REQUIRED SUB-SKILLS: Use `superpowers:subagent-driven-development` (recommended) or `superpowers:executing-plans` to implement this plan task-by-task, and read/apply `clean-code`, `design-patterns`, `ponytail`, and `karpathy-guidelines` on every task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Stand up the Kotlin Multiplatform Gradle workspace, core domain models, SQLite (`SQLDelight`) persistence with `FTS5` search and link indexing, and a runnable Windows Dark Mode stylus spike proving 233 PPS `WM_POINTER` capture on the Zinnia Momentum MT100.

**Architecture:** Three Gradle modules (`:shared`, `:desktopApp`, `:androidApp` stub) with plain constructor wiring (no DI framework). Domain entities use inline UUID value classes and separate **Note** structure from **Ink Canvas** stroke files; Windows stylus input uses Java 25's built-in Foreign Function & Memory API (`java.lang.foreign`) to call `comctl32.dll` (`SetWindowSubclass`) and `user32.dll` (`GetPointerPenInfoHistory`) behind a small `StylusInputSource` adapter.

**Tech Stack:** Kotlin 2.5.0, Compose Multiplatform 1.13.0, Gradle 9.7 (JDK 25 desktop / JVM 21 target bytecode), SQLDelight 2.4.1, `kotlinx.serialization`, Java 25 FFM (`java.lang.foreign`), JUnit 5 / `kotlin.test`.

**Spec:** [2026-12-25-sketchify-design.md](../specs/2026-12-25-sketchify-design.md) · [GLOSSARY.md](../../../GLOSSARY.md) · [ADR-0001](../../adr/0001-unified-block-note-model.md) · [ADR-0004](../../adr/0004-compose-multiplatform-with-win32-stylus-bridge.md)

## Global Constraints

- Target platforms: **Windows 10/11 (x64)** desktop and **Android 8.0+ (API 26+)** APK only.
- Excluded stacks: **No TypeScript/React, no Flutter/Dart, no Electron.**
- Theme: **Catppuccin Mocha** (Dark Mode only) across UI chrome (`Base` `#1e1e2e`, `Mantle` `#181825`, `Crust` `#11111b`, `Text` `#cdd6f4`) and **Ink Canvas** paper (`Mantle` `#181825` paper, `Surface 0` `#313244` grid, default `Text` `#cdd6f4` ink).
- Stylus hardware target: **Zinnia Momentum MT100** (233 PPS report rate, `WM_POINTER` / `GetPointerPenInfoHistory` `0..1024` OS pressure normalized to `0.0f..1.0f`, `PEN_FLAG_BARREL` + `PEN_FLAG_ERASER`, **0% smoothing** default).
- Use canonical vocabulary from `GLOSSARY.md`: `Note`, `Block`, `Section`, `Code Block`, `Image Block`, `Ink Canvas`, `Stroke`, `Link`, `Backlink`, `Graph`, `Blob`.
- Plain constructor injection only (no DI frameworks); no speculative abstractions (`ponytail` / YAGNI).

## Review Focus

1. **Subtree soft-delete & restore:** Trashing a parent **Note** with nested children must hide the entire subtree from active queries and `FTS5` search, and restoring the parent must restore the subtree cleanly without orphaned parent links. *(Pinned in Task 3)*
2. **Rename-resilient Section Links:** Renaming a target **Note** or heading **Section** must resolve existing **Links** by `(targetNoteId, targetSectionId)` to the updated title; deleting the target must report an unresolved link rather than throwing. *(Pinned in Task 3)*
3. **Chronological Win32 packet order:** `GetPointerPenInfoHistory` returns coalesced packets **newest-first**; decoding must reverse them to oldest-first chronological order so fast 233 PPS strokes never zig-zag backward. *(Pinned in Task 4)*
4. **Defensive pressure normalization:** Missing `PEN_MASK_PRESSURE` bit or out-of-range raw pressure (`0`, `>1024`) must clamp cleanly to `0.0f..1.0f` (defaulting to `0.5f` when mask absent) so strokes never render with `0` width or `NaN`. *(Pinned in Task 4)*
5. **`FTS5` query sanitization:** Searching for math/punctuation characters (`"`, `*`, `-`, `(`, `$`) in quick search must never throw a SQLite `FTS5` syntax exception. *(Pinned in Task 3)*

---

## File Structure

- `.gitignore` — ignore `.gradle/`, `build/`, `.idea/`, `local.properties`, `*.keystore`.
- `gradle/libs.versions.toml`, `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties` — Gradle 9.7 KMP build with `:shared`, `:desktopApp`, `:androidApp`.
- `shared/src/commonMain/kotlin/com/sketchify/domain/model/Ids.kt` — inline UUID value classes (`NoteId`, `BlockId`, `CanvasId`, `ImageId`, `StrokeId`).
- `shared/src/commonMain/kotlin/com/sketchify/domain/model/NoteModels.kt` — `Note`, `Block` sealed hierarchy (`HeadingBlock`, `TextBlock`, `CodeBlock`, `ImageBlock`, `InkCanvasBlock`), `RichInlineRun` (`PlainText`, `InlineMath`, `DisplayMath`, `NoteLink`), `PaperBackground`.
- `shared/src/commonMain/kotlin/com/sketchify/domain/model/InkModels.kt` — `InkCanvasData`, `Stroke`, `StrokeTool`, `StrokePoint`, `StylusSample`, `StylusAction`.
- `shared/src/commonMain/kotlin/com/sketchify/domain/markdown/InlineMarkupParser.kt` — deterministic parser/serializer between raw block text (`$...$`, `$$...$$`, `[[noteId|label]]`, `[[noteId#sectionId|label]]`, `**bold**`, `*italic*`, `` `code` ``) and `List<RichInlineRun>`.
- `shared/src/commonMain/sqldelight/com/sketchify/db/Sketchify.sq` — `notes`, `note_links`, `notes_fts` (`FTS5`), `sync_dirty`, `sync_state` tables & queries.
- `shared/src/commonMain/kotlin/com/sketchify/data/NoteRepository.kt` — CRUD, nesting with cycle guard, soft-delete/restore **Trash**, `FTS5` search across **Notes** & **Sections**, **Backlinks** query, dirty-queue recording.
- `shared/src/commonMain/kotlin/com/sketchify/data/InkCanvasStore.kt` — local file-backed read/write for `ink/<canvasId>.json` + `ImageAssetStore.kt` for `images/<imageId>.<ext>`.
- `shared/src/commonMain/kotlin/com/sketchify/ink/input/StylusInputSource.kt` — platform-agnostic `StylusInputSource` interface + `WinPointerPacketDecoder` pure decoder (chronological ordering + pressure normalization).
- `desktopApp/src/jvmMain/kotlin/com/sketchify/desktop/stylus/Win32PointerBridge.kt` — Java 25 FFM bridge (`SetWindowSubclass`, `DefSubclassProc`, `GetPointerPenInfoHistory`) binding Compose Desktop `HWND` to `StylusInputSource`.
- `desktopApp/src/jvmMain/kotlin/com/sketchify/desktop/spike/StylusSpikeApp.kt` — runnable dark-paper stylus test window displaying live PPS counter, raw pressure readout, barrel/eraser badge, and 0%-smoothed pressure-variable Skia strokes.

---

### Task 1: Gradle KMP Workspace & Domain Models

**Files:**
- Create: `.gitignore`, `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, `shared/build.gradle.kts`, `desktopApp/build.gradle.kts`, `androidApp/build.gradle.kts`
- Create: `shared/src/commonMain/kotlin/com/sketchify/domain/model/Ids.kt`
- Create: `shared/src/commonMain/kotlin/com/sketchify/domain/model/NoteModels.kt`
- Create: `shared/src/commonMain/kotlin/com/sketchify/domain/model/InkModels.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchify/domain/model/NoteModelsSerializationTest.kt`

**Interfaces:**
- Produces:
  - `NoteId`, `BlockId`, `CanvasId`, `ImageId`, `StrokeId` (`@Serializable @JvmInline value class` with `companion object { fun new(): ... }`)
  - `Note(id, parentNoteId, title, sortOrder, blocks, createdAtEpochMs, updatedAtEpochMs, deletedAtEpochMs)`
  - `sealed interface Block { val id: BlockId; val updatedAtEpochMs: Long }` with `HeadingBlock`, `TextBlock`, `CodeBlock`, `ImageBlock`, `InkCanvasBlock`
  - `InkCanvasData(canvasId, logicalWidth = 1000f, logicalHeight = 700f, background = PaperBackground.GRID, strokes, updatedAtEpochMs)`
  - `Stroke(id, tool, colorArgb, baseWidth, points)` and `StrokePoint(x, y, pressure, timeOffsetMs)`

- [ ] **Step 1: Scaffold Gradle KMP workspace and write failing serialization test**

Create `.gitignore`, Gradle Wrapper (Gradle 9.7), `libs.versions.toml` (Kotlin `2.5.0`, Compose Multiplatform `1.13.0`, SQLDelight `2.4.1`, Ktor `3.6.3`, `kotlinx-serialization-json`, `io.github.huarangmeng:latex-renderer:1.9.1`), and module build scripts (`:shared` JVM + Android targets; `:desktopApp` with `--enable-native-access=ALL-UNNAMED`; `:androidApp` stub with `minSdk = 26`).

Write `NoteModelsSerializationTest.kt`:
```kotlin
@Test
fun roundTripsNoteWithAllBlockTypesAndInkCanvas() {
    val note = Note(
        id = NoteId("n-1"), parentNoteId = null, title = "Linear Algebra",
        sortOrder = 1.0,
        blocks = listOf(
            HeadingBlock(BlockId("b-1"), 1, 100L, "Spectral Theorem"),
            TextBlock(BlockId("b-2"), TextStyle.PARAGRAPH, 100L, "See \$A = Q\\Lambda Q^T\$ and [[note:n-2#b-9]]"),
            CodeBlock(BlockId("b-3"), 100L, "python", "import numpy as np"),
            ImageBlock(BlockId("b-4"), 100L, ImageId("img-1"), "image/png", 800, 600, "Fig 1"),
            InkCanvasBlock(BlockId("b-5"), 100L, CanvasId("c-1"), 1000f, 700f, PaperBackground.GRID),
        ),
        createdAtEpochMs = 100L, updatedAtEpochMs = 100L, deletedAtEpochMs = null,
    )
    val decoded = SketchifyJson.decodeFromString<Note>(SketchifyJson.encodeToString(note))
    assertEquals(note, decoded)
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*NoteModelsSerializationTest"`
Expected: FAIL (unresolved symbols `Note`, `Block`, `SketchifyJson`).

- [ ] **Step 3: Implement `Ids.kt`, `NoteModels.kt`, and `InkModels.kt`**

Implement the value classes, `@Serializable` `Note`/`Block` models (`SketchifyJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }`), `PaperBackground` (`BLANK`, `RULED`, `GRID`, `DOT`), `StrokeTool` (`PEN`, `HIGHLIGHTER`), `InkCanvasData`, `Stroke`, `StrokePoint`, and `StylusSample(xPx, yPx, pressure, isBarrelPressed, isEraserTip, action, timestampUs)`.

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :shared:jvmTest --tests "*NoteModelsSerializationTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add .gitignore settings.gradle.kts build.gradle.kts gradle.properties gradle/ shared/ desktopApp/ androidApp/
git commit -m "feat: scaffold KMP workspace and core Sketchify domain models"
```

---

### Task 2: Inline Markup Parser (`$...$`, `$$...$$`, `[[Note#Section]]`, Inline Formatting)

**Files:**
- Create: `shared/src/commonMain/kotlin/com/sketchify/domain/markdown/InlineMarkupParser.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchify/domain/markdown/InlineMarkupParserTest.kt`

**Interfaces:**
- Consumes: `NoteId`, `BlockId` from Task 1.
- Produces:
  - `sealed interface RichInlineRun`: `PlainText(text, bold, italic, code)`, `InlineMath(latex)`, `DisplayMath(latex)`, `NoteLink(targetNoteId, targetSectionId, displayOverride)`
  - `object InlineMarkupParser { fun parse(raw: String): List<RichInlineRun>; fun extractLinks(raw: String): List<NoteLink> }`

- [ ] **Step 1: Write failing parser tests**

Test assertions covering:
- Plain text + `**bold**` + `*italic*` + `` `code` `` -> exact `PlainText` runs.
- Inline `$x^2 + y^2 = r^2$` -> `InlineMath("x^2 + y^2 = r^2")`; display `$$\int_0^1 f(x)\,dx$$` -> `DisplayMath("\\int_0^1 f(x)\\,dx")`.
- Stable-ID links `[[note:n-1]]`, `[[note:n-1#b-9]]`, and `[[note:n-1#b-9|Spectral]]` -> `NoteLink(NoteId("n-1"), BlockId("b-9"), "Spectral")`.
- Unclosed `$x^2` or malformed `[[broken` falls back to `PlainText` without throwing.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*InlineMarkupParserTest"`
Expected: FAIL (`InlineMarkupParser` not found).

- [ ] **Step 3: Implement `InlineMarkupParser.kt`**

Single-pass linear scanner (no catastrophic backtracking regexes) handling escaped `\$`, `$$...$$`, `$...$`, `[[note:<uuid>(#<uuid>)?(|<label>)?]]`, `` `...` ``, `**...**`, `*...*`.

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :shared:jvmTest --tests "*InlineMarkupParserTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchify/domain/markdown/ shared/src/commonTest/kotlin/com/sketchify/domain/markdown/
git commit -m "feat: add single-pass inline markup parser for LaTeX and stable-ID links"
```

---

### Task 3: SQLite (`SQLDelight`) Schema, `NoteRepository`, `FTS5` Search, Trash & Backlinks

**Files:**
- Create: `shared/src/commonMain/sqldelight/com/sketchify/db/Sketchify.sq`
- Create: `shared/src/commonMain/kotlin/com/sketchify/data/NoteRepository.kt`
- Create: `shared/src/commonMain/kotlin/com/sketchify/data/LocalFileStores.kt` (`InkCanvasStore`, `ImageAssetStore`)
- Create: `shared/src/jvmMain/kotlin/com/sketchify/data/DesktopDriverFactory.kt`
- Test: `shared/src/jvmTest/kotlin/com/sketchify/data/NoteRepositoryTest.kt`

**Interfaces:**
- Consumes: `Note`, `Block`, `NoteId`, `BlockId`, `CanvasId`, `ImageId`, `InkCanvasData`, `InlineMarkupParser`.
- Produces:
  - `class NoteRepository(private val db: SketchifyDatabase, private val clock: () -> Long)`
    - `fun saveNote(note: Note, markDirty: Boolean = true)`
    - `fun getNote(id: NoteId): Note?`
    - `fun listActiveNotes(): List<Note>` / `fun listTrashedNotes(): List<Note>`
    - `fun reparentNote(id: NoteId, newParentId: NoteId?, newSortOrder: Double): Result<Unit>` *(rejects self/descendant cycles)*
    - `fun softDeleteSubtree(id: NoteId)` / `fun restoreSubtree(id: NoteId)` / `fun purgeNote(id: NoteId)`
    - `fun search(query: String): List<SearchHit>` (`SearchHit(noteId, sectionId, title, snippet)`)
    - `fun getBacklinks(targetNoteId: NoteId): List<BacklinkRecord>`
    - `fun listActiveLinkEdges(): List<Pair<NoteId, NoteId>>`
    - `fun resolveLinkLabel(targetNoteId: NoteId, targetSectionId: BlockId?): ResolvedLink` (`ResolvedLink(title, isResolved)`)
  - `interface InkCanvasStore { fun load(canvasId: CanvasId): InkCanvasData?; fun save(canvas: InkCanvasData, markDirty: Boolean = true); fun delete(canvasId: CanvasId) }`
  - `interface ImageAssetStore { fun save(imageId: ImageId, ext: String, bytes: ByteArray): String; fun loadBytes(imageId: ImageId, ext: String): ByteArray? }`

- [ ] **Step 1: Write failing `NoteRepositoryTest.kt` (including Review Focus #1, #2, #5)**

Using an in-memory `JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)`, assert:
1. Saving a **Note** indexes its title, heading **Sections**, text/code content in `FTS5`, and extracts all `[[note:...]]` **Links** into `note_links`.
2. **Review Focus #1 (Subtree Trash & Restore):** Create `Math -> Linear Algebra -> Eigenvalues`; call `softDeleteSubtree(Math)`; assert `listActiveNotes()` is empty and `search("Eigenvalues")` returns empty; call `restoreSubtree(Math)`; assert all 3 notes return with intact `parentNoteId` links.
3. **Review Focus #2 (Rename-resilient Links):** Note A links to Note B's heading `b-1` ("Spectral Theorem"). Rename Note B to "Linear Algebra 2" and heading `b-1` to "Real Spectral Theorem"; assert `resolveLinkLabel(B, b-1)` returns `"Linear Algebra 2 › Real Spectral Theorem"` (`isResolved = true`), and after purging Note B returns `isResolved = false` without throwing.
4. **Review Focus #5 (`FTS5` sanitization):** Call `search("\"Eigen* - (A) $x^2$")` -> succeeds without SQLite exception.
5. Cycle guard: `reparentNote(Math, Eigenvalues, 0.0)` returns `Result.failure`.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*NoteRepositoryTest"`
Expected: FAIL.

- [ ] **Step 3: Implement `Sketchify.sq`, `NoteRepository.kt`, `LocalFileStores.kt`, `DesktopDriverFactory.kt`**

Schema includes `notes`, `note_links(source_note_id, target_note_id, target_section_id, snippet)`, `notes_fts` virtual `FTS5` table, `sync_dirty(entity_type, entity_id, updated_at)`, and `sync_state(key, value)`. Sanitize `FTS5` queries by stripping/quoting special operators and matching prefix tokens safely. `LocalFileStores` writes atomic temp-file + rename under `<vaultDir>/ink/<canvasId>.json` and `<vaultDir>/images/<imageId>.<ext>`.

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :shared:jvmTest --tests "*NoteRepositoryTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add shared/src/
git commit -m "feat: add SQLDelight schema, NoteRepository with FTS5 search, Trash, and Backlinks"
```

---

### Task 4: Win32 `WM_POINTER` Stylus Packet Decoder & Java 25 FFM Bridge

**Files:**
- Create: `shared/src/commonMain/kotlin/com/sketchify/ink/input/StylusInputSource.kt`
- Create: `shared/src/commonMain/kotlin/com/sketchify/ink/input/WinPointerPacketDecoder.kt`
- Create: `desktopApp/src/jvmMain/kotlin/com/sketchify/desktop/stylus/Win32PointerBridge.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchify/ink/input/WinPointerPacketDecoderTest.kt`

**Interfaces:**
- Consumes: `StylusSample`, `StylusAction` from Task 1.
- Produces:
  - `interface StylusInputSource { val samples: SharedFlow<List<StylusSample>> }`
  - `data class RawWinPenPacket(val xScreenPx: Float, val yScreenPx: Float, val pressureRaw: Int, val hasPressure: Boolean, val penFlags: Int, val timestampUs: Long)`
  - `object WinPointerPacketDecoder { fun decodeHistory(newestFirst: List<RawWinPenPacket>, action: StylusAction, originX: Float, originY: Float): List<StylusSample> }`
  - `class Win32PointerBridge : StylusInputSource { fun attach(window: java.awt.Window); fun detach() }`

- [ ] **Step 1: Write failing `WinPointerPacketDecoderTest.kt` (Review Focus #3 & #4)**

Assertions:
1. **Review Focus #3 (Chronological reversal):** Pass 4 `RawWinPenPacket` entries ordered newest-first (`t=4000, 3000, 2000, 1000`); assert output list is ordered oldest-first (`t=1000, 2000, 3000, 4000`) with coordinates translated by `(originX, originY)`.
2. **Review Focus #4 (Pressure clamping & missing mask):** `pressureRaw = 512, hasPressure = true` -> `0.5f`; `pressureRaw = 0, hasPressure = true` -> `0.0f`; `pressureRaw = 2000, hasPressure = true` -> `1.0f`; `hasPressure = false` -> `0.5f`.
3. Flags: `PEN_FLAG_BARREL (0x1)` sets `isBarrelPressed = true`; `PEN_FLAG_ERASER (0x4)` sets `isEraserTip = true`.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*WinPointerPacketDecoderTest"`
Expected: FAIL.

- [ ] **Step 3: Implement `StylusInputSource.kt`, `WinPointerPacketDecoder.kt`, and `Win32PointerBridge.kt`**

In `Win32PointerBridge.kt`, use Java 25 `java.lang.foreign` (`Linker.nativeLinker()`, `SymbolLookup.libraryLookup("user32.dll" / "comctl32.dll")`):
- Resolve the AWT window's native `HWND` via `sun.awt.AWTAccessor` / Win32 `FindWindowW` fallback (or JNA-free `GetActiveWindow` / window title lookup on attach).
- Call `SetWindowSubclass(hwnd, upcallStub, SUBCLASS_ID, 0)` and always forward unhandled messages to `DefSubclassProc`.
- Intercept `WM_POINTERDOWN (0x0246)`, `WM_POINTERUPDATE (0x0245)`, `WM_POINTERUP (0x0247)`: call `GetPointerType` -> if `PT_PEN (3)`, call `GetPointerPenInfoHistory(pointerId, &count, buffer)` (pre-allocated reusable native buffer in confined/shared `Arena` — zero per-packet heap allocation!), decode via `WinPointerPacketDecoder.decodeHistory`, emit to `MutableSharedFlow`, and return `0` when the pointer is over an active **Ink Canvas** region (suppressing Windows Ink press-and-hold lag).

- [ ] **Step 4: Run unit tests to verify they pass**

Run: `.\gradlew.bat :shared:jvmTest --tests "*WinPointerPacketDecoderTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add shared/src/ desktopApp/src/
git commit -m "feat: add Win32 WM_POINTER Java 25 FFM stylus bridge and packet decoder"
```

---

### Task 5: Runnable Milestone 0 Dark-Paper Stylus Spike Window (Zinnia MT100 Verification)

**Files:**
- Create: `desktopApp/src/jvmMain/kotlin/com/sketchify/desktop/spike/StylusSpikeApp.kt`
- Modify: `desktopApp/build.gradle.kts` (add `runStylusSpike` Gradle task)

**Interfaces:**
- Consumes: `Win32PointerBridge`, `StylusSample`, `StrokePoint` from Tasks 1 & 4.
- Produces: Runnable verification window (`.\gradlew.bat :desktopApp:runStylusSpike`) measuring live packet rate (PPS), pressure (`0.000..1.000`), barrel/eraser state, and 0%-smoothed pressure-sensitive Skia rendering on Catppuccin Mocha `Mantle` (`#181825`) paper with `Text` (`#cdd6f4`) ink.

- [ ] **Step 1: Implement `StylusSpikeApp.kt`**

Compose Desktop window in Catppuccin Mocha (`#181825` grid canvas, `#313244` grid lines, `#cdd6f4` ink):
- Attaches `Win32PointerBridge` to the `ComposeWindow` on startup, detaches on close.
- Draws live pressure-scaled capsules directly on Skia `Canvas` with **0% smoothing** (raw points).
- Displays compact HUD overlay: `PPS: <live>`, `Pressure: <0.000>`, `Barrel: ON/OFF`, `Eraser: ON/OFF`, `Clear` button.

- [ ] **Step 2: Build and verify compilation**

Run: `.\gradlew.bat :desktopApp:compileKotlinJvm`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 3: Manual hardware verification on Zinnia Momentum MT100**

Run: `.\gradlew.bat :desktopApp:runStylusSpike`
Verify physically with Zinnia Momentum MT100:
- Fast circles/equations report **~200–233 PPS** on the HUD.
- Light vs. heavy press varies stroke width smoothly with zero lag or press-and-hold ring.
- Holding the barrel button flips `Barrel: ON`.
*(If Windows Ink on Zinnia MT100 misbehaves, record the exact finding before starting Plan 3 and evaluate Wintab fallback per ADR-0004.)*

- [ ] **Step 4: Commit**

```powershell
git add desktopApp/
git commit -m "feat: add runnable dark-paper Win32 stylus spike for Zinnia MT100 verification"
```
