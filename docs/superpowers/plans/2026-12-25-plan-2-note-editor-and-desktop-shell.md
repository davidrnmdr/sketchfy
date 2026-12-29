# Sketchify Plan 2: Desktop Shell, Block Editor, LaTeX, Code, Links & Discoverability

> **For agentic workers:** REQUIRED SUB-SKILLS: Use `superpowers:subagent-driven-development` (recommended) or `superpowers:executing-plans` to implement this plan task-by-task, and read/apply `clean-code`, `design-patterns`, `ponytail`, and `karpathy-guidelines` on every task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build Sketchify's runnable Dark Mode Windows workspace and shared Compose Multiplatform block editor: nested **Note** tree sidebar, block-level edit/render toggle with native Skia LaTeX (`huarangmeng/latex`), syntax-highlighted **Code Blocks**, **Image Blocks**, stable-ID `[[Note#Section]]` links + **Backlinks**, `Ctrl+K` search, right-click/`+`/`/` menus, and the `?` Shortcuts & Commands panel.

**Architecture:** All UI components live in `:shared` (`commonMain`) using unidirectional state (`NoteEditorState` + pure `NoteEditorReducer` for TDD testability) so Plan 5's Android APK reuses the same editor and sidebar logic directly. Only desktop clipboard/file-picker hooks live in `:desktopApp`.

**Tech Stack:** Compose Multiplatform 1.13.0, `io.github.huarangmeng:latex-renderer:1.9.1`, `NoteRepository` & `ImageAssetStore` (Plan 1), Kotlin Coroutines, `kotlin.test`.

**Spec:** [2026-12-25-sketchify-design.md](../specs/2026-12-25-sketchify-design.md) · [GLOSSARY.md](../../../GLOSSARY.md)

## Global Constraints

- **Catppuccin Mocha (Dark Mode only):** `Base` `#1e1e2e` (editor background), `Mantle` `#181825` (sidebar & ink paper), `Crust` `#11111b` (code block background), `Surface 0/1/2` `#313244`/`#45475a`/`#585b70` (elevated surfaces & borders), `Text` `#cdd6f4` (primary text), `Subtext 1/0` `#bac2de`/`#a6adc8` (secondary text), `Overlay 0` `#6c7086` (muted/placeholders), `Mauve` `#cba6f7` / `Lavender` `#b4befe` (brand/focus accent), `Blue` `#89b4fa` (links), `Red` `#f38ba8` (errors/trash), `Green` `#a6e3a1` (success), `Peach` `#fab387` / `Yellow` `#f9e2af` (warnings/code highlights). Define the full 26-color `CatppuccinMocha` palette object in `SketchifyTheme.kt`.
- **Block-level edit/render toggle:** Focused `text`/`heading` block uses native Compose `BasicTextField`; unfocused block renders styled typography, native Skia LaTeX, and clickable `[[Link]]` chips.
- **Zero memorization required:** Every Markdown/slash action is also reachable via right-click context menu, `+` block margin button, `/` menu, and documented in the persistent `?` Shortcuts & Commands panel.
- Canonical terms only (`Note`, `Block`, `Section`, `Code Block`, `Image Block`, `Ink Canvas`, `Link`, `Backlink`, `Trash`).

## Review Focus

1. **Deleted target Section resilience:** Deleting a heading **Block** in Note B that Note A links to must navigate to Note B with a subtle "Section removed" fallback rather than crashing. *(Pinned in Task 2)*
2. **Malformed LaTeX safety:** Unclosed or invalid LaTeX (e.g. `$\frac{1{2}$`) in an unfocused block must render an inline error pill showing the raw text instead of throwing inside Skia/Compose composition. *(Pinned in Task 3)*
3. **Drag-and-drop cycle prevention:** Attempting to reparent a **Note** onto itself or a descendant must be rejected cleanly with no tree corruption. *(Pinned in Task 1)*
4. **Invalid clipboard/image paste:** Pasting non-image clipboard data or an unreadable image file must be ignored safely without inserting a broken **Image Block**. *(Pinned in Task 4)*
5. **Autocomplete key arbitration:** Pressing `Up`/`Down`/`Enter`/`Escape` while the `[[` or `/` popup is open must select/dismiss inside the popup without inserting stray newlines or losing cursor position. *(Pinned in Task 2)*

---

## File Structure

- `shared/src/commonMain/kotlin/com/sketchify/ui/theme/SketchifyTheme.kt` — Dark Mode color tokens & typography.
- `shared/src/commonMain/kotlin/com/sketchify/ui/tree/NoteTreeState.kt` — pure tree builder, expand/collapse state, reparent/trash/restore actions.
- `shared/src/commonMain/kotlin/com/sketchify/ui/tree/NoteTreeSidebar.kt` — collapsible nested **Note** tree sidebar + Graph / Trash / `?` / Sync buttons.
- `shared/src/commonMain/kotlin/com/sketchify/ui/editor/BlockEditorReducer.kt` — pure state reducer for block insert/delete/reorder, `# ` heading conversion, ```` ```lang ```` code conversion, `/` slash & `[[Note#Section]]` autocomplete triggers and key handling.
- `shared/src/commonMain/kotlin/com/sketchify/ui/editor/RenderedBlockView.kt` — unfocused block renderer using `InlineMarkupParser` + `huarangmeng/latex` (with safe error fallback) + clickable **Link** chips.
- `shared/src/commonMain/kotlin/com/sketchify/ui/editor/CodeBlockView.kt` — lightweight keyword/string/comment syntax highlighter (`CodeSyntaxHighlighter.kt`) + language selector + monospace editor.
- `shared/src/commonMain/kotlin/com/sketchify/ui/editor/ImageBlockView.kt` — image loader & caption editor (with `PlatformImagePicker` adapter).
- `shared/src/commonMain/kotlin/com/sketchify/ui/editor/NoteEditorScreen.kt` — block list, block-level focus toggle, `+` insert button, right-click context menu, `[[` & `/` popups, collapsible **Backlinks** panel, and placeholder **Ink Canvas** slot (replaced by real engine in Plan 3).
- `shared/src/commonMain/kotlin/com/sketchify/ui/search/QuickSearchModal.kt` — `Ctrl+K` modal querying `NoteRepository.search` across **Notes** & **Sections**.
- `shared/src/commonMain/kotlin/com/sketchify/ui/help/ShortcutsHelpPanel.kt` — categorized `?` Shortcuts & Commands panel.
- `desktopApp/src/jvmMain/kotlin/com/sketchify/desktop/SketchifyDesktopApp.kt` — main Windows entry point wiring `NoteRepository`, sidebar, editor, `Ctrl+K`, and desktop clipboard image paste.

---

### Task 1: Dark Theme & Nested Note Tree State + Sidebar

**Files:**
- Create: `shared/src/commonMain/kotlin/com/sketchify/ui/theme/SketchifyTheme.kt`
- Create: `shared/src/commonMain/kotlin/com/sketchify/ui/tree/NoteTreeState.kt`
- Create: `shared/src/commonMain/kotlin/com/sketchify/ui/tree/NoteTreeSidebar.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchify/ui/tree/NoteTreeStateTest.kt`

**Interfaces:**
- Consumes: `NoteRepository`, `Note`, `NoteId` (Plan 1).
- Produces:
  - `data class NoteTreeNode(val note: Note, val depth: Int, val hasChildren: Boolean, val isExpanded: Boolean)`
  - `fun buildVisibleTree(notes: List<Note>, expandedIds: Set<NoteId>): List<NoteTreeNode>`
  - `fun canReparent(notes: List<Note>, movingId: NoteId, targetParentId: NoteId?): Boolean`
  - `@Composable fun NoteTreeSidebar(nodes, activeNoteId, trashedCount, onSelectNote, onCreateNote, onReparent, onTrashNote, onOpenGraph, onOpenTrash, onOpenHelp, onSyncNow)`

- [ ] **Step 1: Write failing `NoteTreeStateTest.kt` (including Review Focus #3)**

Assert:
- Nested tree `Math -> Calculus -> Integrals` expands/collapses cleanly in depth-first `sortOrder`.
- **Review Focus #3:** `canReparent(notes, movingId = Math, targetParentId = Math)` is `false`, and `canReparent(notes, movingId = Math, targetParentId = Integrals)` is `false`; `canReparent(notes, movingId = Integrals, targetParentId = null)` is `true`.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*NoteTreeStateTest"`
Expected: FAIL.

- [ ] **Step 3: Implement `SketchifyTheme.kt`, `NoteTreeState.kt`, and `NoteTreeSidebar.kt`**

Dark-mode-only `MaterialTheme` tokens + collapsible sidebar with nested indentation, hover `+` child-note button, reparent/trash context menu, and footer buttons (`Graph`, `Trash`, `? Shortcuts`, `Sync`).

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :shared:jvmTest --tests "*NoteTreeStateTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchify/ui/theme/ shared/src/commonMain/kotlin/com/sketchify/ui/tree/ shared/src/commonTest/kotlin/com/sketchify/ui/tree/
git commit -m "feat: add dark theme and nested Note tree state with cycle-safe reparenting"
```

---

### Task 2: Pure Block Editor Reducer, Markdown Shortcuts & `[[` / `/` Autocomplete

**Files:**
- Create: `shared/src/commonMain/kotlin/com/sketchify/ui/editor/BlockEditorReducer.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchify/ui/editor/BlockEditorReducerTest.kt`

**Interfaces:**
- Consumes: `Note`, `Block`, `BlockId`, `NoteId`, `CanvasId`, `NoteRepository.resolveLinkLabel`.
- Produces:
  - `data class BlockEditorState(val note: Note, val focusedBlockId: BlockId?, val highlightSectionId: BlockId?, val popup: EditorPopup?)`
  - `sealed interface EditorPopup`: `SlashMenu(query, selectedIndex)`, `LinkPicker(query, selectedNoteId, selectedIndex)`
  - `object BlockEditorReducer { fun reduce(state: BlockEditorState, action: EditorAction, allNotes: List<Note>, nowMs: Long): BlockEditorState }`

- [ ] **Step 1: Write failing `BlockEditorReducerTest.kt` (including Review Focus #1 & #5)**

Assert:
- Typing `"# "` in a `TextBlock` converts it in-place to `HeadingBlock(level = 1, text = "")`.
- Typing ```` "```python\n" ```` converts the block to `CodeBlock(language = "python", source = "")`.
- Typing `"/ink"` opens `SlashMenu("ink", 0)` and confirming inserts an `InkCanvasBlock(logicalWidth = 1000f, logicalHeight = 700f, background = PaperBackground.GRID)`.
- **Review Focus #5:** When `LinkPicker` is open, dispatching `MoveDown` / `Confirm` / `Dismiss` updates popup state or inserts `[[note:<id>#<sectionId>]]` cleanly without mutating unrelated text.
- **Review Focus #1:** Navigating to `(targetNoteId, missingSectionId)` opens the target **Note** with `highlightSectionId = null` and sets a non-crashing banner message `"Section was removed"`.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*BlockEditorReducerTest"`
Expected: FAIL.

- [ ] **Step 3: Implement `BlockEditorReducer.kt`**

Pure state transitions covering block insert/split/delete/move, `#`/`##`/`###` heading shortcuts, ```` ```lang ```` code conversion, `/` slash commands (`/h1`..`/h3`, `/code`, `/math`, `/image`, `/ink`), and two-step `[[Note]]` -> `#Section` picker.

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :shared:jvmTest --tests "*BlockEditorReducerTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchify/ui/editor/BlockEditorReducer.kt shared/src/commonTest/kotlin/com/sketchify/ui/editor/
git commit -m "feat: add pure BlockEditorReducer with Markdown shortcuts and link/slash autocomplete"
```

---

### Task 3: Rendered Block View (Native Skia LaTeX + Clickable Stable-ID Links) & Syntax-Highlighted Code Blocks

**Files:**
- Create: `shared/src/commonMain/kotlin/com/sketchify/ui/editor/RenderedBlockView.kt`
- Create: `shared/src/commonMain/kotlin/com/sketchify/ui/editor/CodeSyntaxHighlighter.kt`
- Create: `shared/src/commonMain/kotlin/com/sketchify/ui/editor/CodeBlockView.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchify/ui/editor/LaTeXSafetyAndHighlighterTest.kt`

**Interfaces:**
- Consumes: `InlineMarkupParser`, `RichInlineRun`, `NoteRepository.resolveLinkLabel`, `io.github.huarangmeng:latex-renderer`.
- Produces:
  - `fun safePrepareLatex(latex: String): LatexRenderResult` (`Ok(latex)` | `Fallback(rawText, reason)`)
  - `fun highlightCode(source: String, language: String): AnnotatedString`
  - `@Composable fun RenderedBlockView(rawText, isHeadingLevel, resolveLink, onClickLink, onRequestEdit)`
  - `@Composable fun CodeBlockView(block, onChangeLanguage, onChangeSource, onDelete)`

- [ ] **Step 1: Write failing `LaTeXSafetyAndHighlighterTest.kt` (Review Focus #2)**

Assert:
- **Review Focus #2:** `safePrepareLatex("\\frac{1}{2}")` returns `Ok`; `safePrepareLatex("\\frac{1{2}")` (unbalanced braces) returns `Fallback("\\frac{1{2}", ...)` without throwing.
- `highlightCode("fun main() { val x = \"hi\" // ok }", "kotlin")` emits distinct keyword, string, and comment spans.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*LaTeXSafetyAndHighlighterTest"`
Expected: FAIL.

- [ ] **Step 3: Implement `RenderedBlockView.kt`, `CodeSyntaxHighlighter.kt`, and `CodeBlockView.kt`**

Render unfocused blocks using `InlineMarkupParser` + `huarangmeng/latex` `Latex(...)` / `inlineContent()` wrapped in `safePrepareLatex` (unbalanced/unparseable formulas render as a subtle red-tinted monospace pill with the raw string). Keep `CodeSyntaxHighlighter` lean (~120 lines tokenizing comments, strings, numbers, and keywords for Kotlin, Python, Rust, C/C++, Java, JS/TS, SQL, Bash, Math/LaTeX).

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :shared:jvmTest --tests "*LaTeXSafetyAndHighlighterTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchify/ui/editor/ shared/src/commonTest/kotlin/com/sketchify/ui/editor/
git commit -m "feat: add Skia LaTeX rendered block view and syntax-highlighted code blocks"
```

---

### Task 4: Image Blocks, Clipboard Paste Validation & Right-Click / `+` Insert Menus

**Files:**
- Create: `shared/src/commonMain/kotlin/com/sketchify/ui/editor/ImageImportService.kt`
- Create: `shared/src/commonMain/kotlin/com/sketchify/ui/editor/ImageBlockView.kt`
- Create: `shared/src/commonMain/kotlin/com/sketchify/ui/editor/NoteEditorScreen.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchify/ui/editor/ImageImportServiceTest.kt`

**Interfaces:**
- Consumes: `ImageAssetStore` (Plan 1), `BlockEditorReducer`, `RenderedBlockView`, `CodeBlockView`.
- Produces:
  - `class ImageImportService(private val store: ImageAssetStore) { fun importImage(bytes: ByteArray, mimeType: String, width: Int, height: Int): Result<ImageBlock> }`
  - `@Composable fun NoteEditorScreen(state, backlinks, resolveLink, onAction, onNavigateLink, onPasteImage, inkCanvasSlot: @Composable (InkCanvasBlock) -> Unit)`

- [ ] **Step 1: Write failing `ImageImportServiceTest.kt` (Review Focus #4)**

Assert:
- **Review Focus #4:** Empty byte array, unsupported MIME (`text/plain`), invalid PNG/JPEG/WEBP magic bytes, or payload >15 MB returns `Result.failure` without writing to `ImageAssetStore`.
- Valid PNG header bytes + dimensions saves to `ImageAssetStore` and returns `Result.success(ImageBlock(...))`.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*ImageImportServiceTest"`
Expected: FAIL.

- [ ] **Step 3: Implement `ImageImportService.kt`, `ImageBlockView.kt`, and `NoteEditorScreen.kt`**

`NoteEditorScreen` renders the Note title, ordered blocks with block-level focus toggle (`BasicTextField` when focused, `RenderedBlockView` when unfocused), margin `+` insert button and Windows right-click context menu (`Insert Heading`, `Code Block`, `LaTeX Math`, `Image`, `Ink Canvas`, `Link`), live `[[` / `/` popups, and a collapsible **Backlinks** footer. Expose `inkCanvasSlot` so Plan 3 plugs the real **Ink Canvas** directly in with zero editor edits.

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :shared:jvmTest --tests "*ImageImportServiceTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchify/ui/editor/ shared/src/commonTest/kotlin/com/sketchify/ui/editor/
git commit -m "feat: add NoteEditorScreen with Image Blocks, right-click menus, and Backlinks"
```

---

### Task 5: `Ctrl+K` Quick Search Modal, Trash View & `?` Shortcuts Panel

**Files:**
- Create: `shared/src/commonMain/kotlin/com/sketchify/ui/search/QuickSearchModal.kt`
- Create: `shared/src/commonMain/kotlin/com/sketchify/ui/trash/TrashScreen.kt`
- Create: `shared/src/commonMain/kotlin/com/sketchify/ui/help/ShortcutsHelpPanel.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchify/ui/help/ShortcutsCatalogTest.kt`

**Interfaces:**
- Consumes: `NoteRepository.search`, `NoteRepository.listTrashedNotes`, `restoreSubtree`, `purgeNote`.
- Produces:
  - `@Composable fun QuickSearchModal(isOpen, onQuery, hits, onSelectHit, onDismiss)`
  - `@Composable fun TrashScreen(trashedNotes, onRestore, onPurge, onClose)`
  - `@Composable fun ShortcutsHelpPanel(isOpen, onDismiss)` backed by `ShortcutsCatalog.entries` (verified non-empty across Markdown, Slash Commands, Keyboard, and Stylus categories).

- [ ] **Step 1: Write failing `ShortcutsCatalogTest.kt`**

Assert `ShortcutsCatalog.entries` covers all four categories (`MARKDOWN`, `SLASH`, `KEYBOARD`, `STYLUS`) and includes `# `, ```` ``` ````, `$...$`, `[[`, `/ink`, `Ctrl+K`, and `Barrel Button`.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*ShortcutsCatalogTest"`
Expected: FAIL.

- [ ] **Step 3: Implement `QuickSearchModal.kt`, `TrashScreen.kt`, and `ShortcutsHelpPanel.kt`**

Keyboard-navigable `Ctrl+K` modal jumping directly to any **Note** or **Section**; **Trash** screen with Restore & Permanently Delete actions; categorized `?` Shortcuts & Commands drawer/dialog.

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :shared:jvmTest --tests "*ShortcutsCatalogTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchify/ui/search/ shared/src/commonMain/kotlin/com/sketchify/ui/trash/ shared/src/commonMain/kotlin/com/sketchify/ui/help/ shared/src/commonTest/kotlin/com/sketchify/ui/help/
git commit -m "feat: add Ctrl+K quick search, Trash view, and Shortcuts & Commands panel"
```

---

### Task 6: Runnable Windows Desktop Shell (`SketchifyDesktopApp`)

**Files:**
- Create: `desktopApp/src/jvmMain/kotlin/com/sketchify/desktop/SketchifyDesktopApp.kt`
- Create: `desktopApp/src/jvmMain/kotlin/com/sketchify/desktop/DesktopClipboard.kt`
- Modify: `desktopApp/build.gradle.kts` (set mainClass to `com.sketchify.desktop.SketchifyDesktopAppKt`)

**Interfaces:**
- Consumes: `DesktopDriverFactory`, `NoteRepository`, `LocalFileStores`, `NoteTreeSidebar`, `NoteEditorScreen`, `QuickSearchModal`, `TrashScreen`, `ShortcutsHelpPanel`.
- Produces: Complete runnable Windows app (`.\gradlew.bat :desktopApp:run`) with persisted local SQLite vault in `%LOCALAPPDATA%\Sketchify\`.

- [ ] **Step 1: Implement `DesktopClipboard.kt` and `SketchifyDesktopApp.kt`**

Wire `Ctrl+K` global shortcut, `Ctrl+V` clipboard PNG/BufferedImage paste into `ImageImportService`, sidebar collapse toggle, `NoteEditorScreen` with placeholder Ink Canvas card, Trash view, and `?` Shortcuts panel.

- [ ] **Step 2: Verify full build and test suite pass**

Run: `.\gradlew.bat :shared:jvmTest :desktopApp:compileKotlinJvm`
Expected: BUILD SUCCESSFUL, all tests PASS.

- [ ] **Step 3: Smoke test runnable Windows app**

Run: `.\gradlew.bat :desktopApp:run`
Verify: create nested notes, type headings/LaTeX/code/links, right-click insert menu, open `?` shortcuts panel, press `Ctrl+K`, restart app and confirm SQLite persistence.

- [ ] **Step 4: Commit**

```powershell
git add desktopApp/
git commit -m "feat: wire runnable Windows desktop shell for Sketchify"
```
