# Sketchify — Design Specification

**Date:** 2026-12-25
**Status:** Approved
**Domain vocabulary:** See [GLOSSARY.md](../../../GLOSSARY.md) and ADRs in [docs/adr/](../../adr/).

---

## 1. Intent & Why

Sketchify is a personal study and note-taking application—primarily for studying mathematics with a graphics tablet—that combines three specific strengths from existing tools without their bloat:

1. **Notion's simple organization:** Nestable **Notes** (no separate folder concept), syntax-highlighted **Code Blocks**, and **Links** targeting specific **Sections** of other **Notes**.
2. **Obsidian's visual knowledge map:** An interactive **Graph** showing how **Notes** connect, enhanced with organic Euler-diagram **Blobs** so parent-child nesting is immediately visible alongside cross-links.
3. **Xournal++'s handwriting feel:** Natural, paper-like, pressure-sensitive ink with minimal smoothing (explicitly rejecting the heavy auto-smoothing and sluggish feel of Excalidraw and OneNote).

Study **Notes** sync seamlessly between a **Windows** desktop PC (where math handwriting and full authoring happen) and a standalone **Android** phone app (where **Notes**, text, LaTeX, and code can be read and edited on the go, and **Ink Canvases** are viewed and zoomed read-only).

---

## 2. Goals, Non-Goals & Anti-Goals

### Goals (v1)
- **Unified block-based Note:** Every **Note** is an ordered sequence of **Blocks**—headings (defining **Sections**), rich text with inline/display LaTeX, **Code Blocks**, **Image Blocks**, and inline **Ink Canvases**.
- **Hierarchical organization:** Any **Note** can contain child **Notes** directly, displayed in a collapsible sidebar tree.
- **Xournal++-grade Windows handwriting:** Raw, minimally smoothed (0% smoothing default), pressure-sensitive **Strokes** capturing full **233 PPS** history (1024 OS-normalized pressure levels via `WM_POINTER`) and barrel/eraser stylus flags from the Zinnia Momentum MT100.
- **Complete v1 Ink Canvas toolset:** Pressure-sensitive Pen (dark-paper-friendly light & vivid color + thickness presets), Highlighter, Stroke Eraser (whole stroke), Precision/Area Eraser (splits/clips strokes), Lasso select/move/delete, Vertical Space insert/drag tool, Pan/Zoom (in Focus mode), per-canvas Undo/Redo, and dark-mode paper backgrounds (blank, ruled, square grid, dot grid).
- **Fixed logical width, vertically expandable Ink Canvas:** Consistent A4-proportion coordinate width rendered inline fit-to-width inside the **Note** (so mouse-wheel scrolling always scrolls the **Note**), with one-click **Focus / Expand mode** for unrestricted zoom & pan (mirroring Android's tap-to-expand).
- **Dark-mode-only aesthetic:** Both the app chrome and **Ink Canvases** use a single canonical Dark Mode (dark paper with crisp light/colored ink), ensuring identical appearance across Windows, Android, and exports without color inversion.
- **Live Notion-style block editor with discoverable UI:** Block-level edit/render toggle (focused block edits Markdown/LaTeX/`[[Link]]` syntax in native `BasicTextField` with live `[[` and `/` popups; unfocused blocks render Skia LaTeX + clickable **Link** chips) paired with point-and-click UI (right-click context menu, `+` insert button, `/` menu, Android formatting toolbar) and an always-accessible **`?` Shortcuts & Commands panel**.
- **Resilient Section Linking & Backlinks:** `[[Note]]` and `[[Note#Section]]` autocomplete backed by stable IDs so renaming a **Note** or heading never breaks existing **Links**, plus a collapsible **Backlinks** panel on every **Note**.
- **Fluid Organic Euler-Blob Graph:** Parent **Notes** render as **fluid, gently moving organic Blobs** (living membrane motion + smooth morphing on collapse/expand, not static rigid shapes) enclosing child **Notes**, with curved edges for explicit **Links**, collapse/expand on **Blobs**, and Global + Local graph modes.
- **Daily study essentials:** `Ctrl+K` quick search across **Notes** & **Sections**, **Image Blocks** (paste/insert textbook screenshots), and soft-delete **Trash**.
- **Offline-first serverless sync:** Local SQLite cache on Windows & Android syncing directly with the user's personal Google Drive via **Google Drive API v3** (no custom backend server, \$0 recurring cost), plus one-click local export.

### Non-Goals (Deferred Beyond v1)
- Light Mode / theme switching (Sketchify is Dark Mode only, including dark **Ink Canvas** paper)
- PDF import and annotation
- Handwriting-to-text OCR
- Geometric shape auto-recognition/snapping
- Drawing/handwriting input on Android (Android is strictly view/zoom for **Ink Canvases**)
- macOS, Linux, iOS, or web browser clients
- Multi-user collaboration or real-time multiplayer editing
- Partial Venn overlaps / multi-parent notes or tag-based sets in the **Graph**
- Notion's advanced features (relational databases, formulas, Kanban boards, templates)

### Anti-Goals (Failure Conditions Even If Technically Working)
- **Over-smoothed or laggy ink:** Any ink pipeline that over-smooths strokes (Excalidraw/OneNote style) or drops packets below tablet fidelity fails the core purpose of Sketchify.
- **Shortcut-only hidden UI:** Requiring the user to remember Markdown or slash commands without point-and-click menus and the `?` reference panel.
- **Brittle links:** Renaming a **Note** or **Section** heading breaking existing **Links**.
- **Backend hosting costs or pausing free tiers:** Requiring a paid server or a free DB tier that pauses after inactivity.
- **Excluded stacks:** Using TypeScript/React, Flutter/Dart, or Electron.

---

## 3. Constraints

- **Target platforms:** Windows 10/11 (x64) desktop app and standalone sideloaded Android APK (Android 8.0+ / API 26+). No other platforms.
- **Stylus hardware benchmark:** Zinnia Momentum MT100 (5080 LPI, 8192 hardware pressure levels, 233 PPS report rate), captured via Windows Ink `WM_POINTER` / `GetPointerPenInfoHistory` (full 233 PPS, `0..1024` OS pressure resolution, barrel + eraser flags; Wintab fallback only if the M0 spike reveals a driver issue).
- **Theme:** **Catppuccin Mocha** (Dark Mode only — dark UI chrome + dark **Ink Canvas** paper).
  - Surfaces: `Base` `#1e1e2e` (editor), `Mantle` `#181825` (sidebar & **Ink Canvas** paper), `Crust` `#11111b` (**Graph** backdrop & **Code Block** bg), `Surface 0/1/2` `#313244` / `#45475a` / `#585b70` (cards, borders, paper grid/ruled/dot guides).
  - Text & accents: `Text` `#cdd6f4` (primary text & default pen ink), `Subtext 1/0` `#bac2de` / `#a6adc8`, `Overlay 2/1/0` `#9399b2` / `#7f849c` / `#6c7086`, `Mauve` `#cba6f7`, `Lavender` `#b4befe`, `Blue` `#89b4fa` (links), `Sapphire` `#74c7ec`, `Sky` `#89dceb`, `Teal` `#94e2d5`, `Green` `#a6e3a1`, `Yellow` `#f9e2af`, `Peach` `#fab387`, `Maroon` `#eba0ac`, `Red` `#f38ba8`, `Pink` `#f5c2e7`, `Flamingo` `#f2cdcd`, `Rosewater` `#f5e0dc`.
- **Tech stack exclusions:** No TypeScript/React, no Flutter/Dart, no Electron.
- **Cost & hosting:** \$0/month, no custom backend server. Uses personal Google Drive (15 GB free tier) via Google Drive REST API v3.
- **OAuth onboarding:** Requires a one-time personal Google Cloud Console OAuth setup; we will provide a step-by-step guided setup walkthrough during implementation.
- **Existing local tools:** `rustc`/`cargo` and `java`/`javac` are installed on the user's Windows machine; Gradle Wrapper + Android SDK command-line tools will be configured during setup.

---

## 4. Architectural Approaches Considered

| Approach | Summary | Trade-offs | Verdict |
|---|---|---|---|
| **1. Kotlin Multiplatform + Compose Multiplatform + native Win32 stylus bridge** | ~90%+ shared Kotlin codebase using Skia GPU rendering on Windows & native Jetpack Compose on Android, plus a small native Win32 `WM_POINTER` hook (`GetPointerPenInfoHistory`) for 233 PPS stylus capture. | Needs a dedicated ~150-line Win32 stylus bridge (validated early via spike) and JVM RAM baseline (~150–250 MB). Best balance of single-codebase velocity, native Android editing/APK/OAuth, shared Skia Ink & Blob Graph, and pure-KMP offline LaTeX. | **Chosen** ([ADR-0004](../../adr/0004-compose-multiplatform-with-win32-stylus-bridge.md)) |
| **2. Rust Core + Rust Windows UI + Compose Android UI (UniFFI)** | Shared Rust core (storage, sync, geometry, graph layout) with a pure-Rust GPU Windows UI (`egui`/`iced`) and a separate Kotlin/Compose Android UI via `UniFFI`. | Peak raw Windows ink speed and tiny memory footprint, but requires building and maintaining two separate UIs plus `cargo-ndk`/`UniFFI` glue, and custom Notion-like rich text editing in Rust UI toolkits is heavy. | Runner-up |
| **3. Pure Rust + Slint** | Single pure-Rust codebase targeting Windows & Android via Slint. | Single language and tiny binaries, but fighting Slint's widget model for a Notion-style inline LaTeX/code block editor, custom high-frequency ink canvas, and Android IME/OAuth glue is too high-friction. | Rejected |

*(Also ruled out upfront: C++ / Qt 6 due to heavy C++/QML/Android NDK toolchain overhead with none installed, and Rattle because R's Rattle moved to Flutter and Anthropic's Rattle is experimental without a desktop/Android UI ecosystem.)*

---

## 5. System Design (What's Decided)

### 5.1 Core Data Model

Every entity uses a client-generated UUIDv4 (or UUIDv7) so offline creation on both Windows and Android never causes ID collisions.

- **Note:**
  - `id`: UUID
  - `parentNoteId`: UUID? (`null` = top-level root **Note**)
  - `title`: String
  - `sortOrder`: Double (fractional indexing for reordering siblings)
  - `blocks`: Ordered list of **Blocks**
  - `createdAt`, `updatedAt`: ISO-8601 UTC timestamps
  - `deletedAt`: Timestamp? (non-null = in **Trash**; trashing a parent **Note** soft-deletes its subtree cleanly or restores it intact)
- **Block:**
  - `id`: UUID (for `heading` blocks, this `id` is the stable **Section** ID)
  - `type`: `heading` | `text` | `code` | `image` | `ink`
  - `updatedAt`: Timestamp (enables block-level conflict merging)
  - Payloads:
    - `heading`: `{ level: 1..3, content: RichInlineRuns }`
    - `text`: `{ style: paragraph | bullet | numbered | quote | callout, content: RichInlineRuns }`
    - `code`: `{ language: String, source: String }`
    - `image`: `{ imageId: UUID, mimeType: String, width: Int, height: Int, caption: String? }`
    - `ink`: `{ canvasId: UUID, logicalWidth: Float, logicalHeight: Float, background: blank | ruled | grid | dot }`
- **RichInlineRuns** (inside `heading` and `text` blocks):
  - Plain text with inline styling (bold, italic, inline code), inline LaTeX (`$...$`), display LaTeX (`$$...$$` as its own paragraph or dedicated math span), and **Links** `{ targetNoteId: UUID, targetSectionId: UUID?, displayOverride: String? }`.
  - When `displayOverride` is null, the rendered **Link** label resolves dynamically from the target **Note**'s current title (and target **Section**'s current heading text), guaranteeing renames never break or stale out links.
- **InkCanvas** (stored separately from the **Note** JSON):
  - `canvasId`: UUID
  - `logicalWidth`: Float (fixed A4-proportion coordinate width, e.g. `1000f`)
  - `logicalHeight`: Float (grows dynamically as strokes approach the bottom margin or via Vertical Space tool)
  - `background`: `blank` | `ruled` | `grid` | `dot` (with configurable grid/line spacing)
  - `strokes`: Ordered list of **Strokes**
  - `updatedAt`: Timestamp
- **Stroke:**
  - `id`: UUID
  - `tool`: `pen` | `highlighter`
  - `colorArgb`: Int — literal ARGB color designed for Sketchify's canonical dark paper background (default crisp off-white ink plus vivid dark-mode study accents; no theme-inversion logic needed)
  - `baseWidth`: Float (logical units)
  - `points`: Raw sequence of `(x, y, pressure, timestampOffsetMs)` where `x, y` are in canvas logical coordinates and `pressure` is normalized `0.0..1.0` (from `WM_POINTER`'s `0..1024` range)

### 5.2 Windows 233 PPS Stylus Bridge & Ink Canvas Engine

- **Win32 Input Bridge (Windows only):**
  - Hooks the Compose Desktop window's `HWND` to receive `WM_POINTERDOWN`, `WM_POINTERUPDATE`, `WM_POINTERUP`, and `WM_POINTERCAPTURECHANGED`.
  - For pen pointers (`PT_PEN`), calls `GetPointerPenInfoHistory` to drain **every coalesced packet** produced since the last message (capturing the full 233 PPS stream of the Zinnia MT100 instead of dropping packets down to the 60 Hz frame rate).
  - Extracts sub-pixel coordinates, `0..1024` Windows Ink pressure normalized to `0.0..1.0`, barrel button (`PEN_FLAG_BARREL`), and inverted-eraser (`PEN_FLAG_ERASER`) flags. *(Wintab `Wintab32.dll` is kept strictly as a fallback plan if the M0 spike hits a Zinnia driver snag; the MT100's second physical pen button can be mapped to any shortcut via the Zinnia tablet driver.)*
  - Suppresses Windows Ink's built-in press-and-hold right-click ring / flick gestures over the **Ink Canvas** so quick math taps and dots (`i`, `=`, `.`) register instantaneously without lag.
- **Inline vs. Focus Mode Layout (Windows):**
  - **Inline inside a Note:** Every **Ink Canvas** renders its full vertical height scaled fit-to-width in the editor column. You can write directly inline with the stylus, and the mouse wheel always scrolls the **Note** naturally (no nested scroll-wheel traps). As strokes approach the bottom margin, the canvas expands downward automatically (or via "+ Add space").
  - **Focus / Expanded Mode:** Clicking the **Expand / Focus** button (or pressing a shortcut) opens that **Ink Canvas** full-pane with unrestricted zoom & pan for fine subscripts and long proofs, mirroring Android's tap-to-expand viewer.
- **Dark-Paper Rendering & Feel:**
  - **0% smoothing default:** Renders raw high-frequency points with pressure-mapped variable stroke width (smooth variable-width polygon ribbon or closely interpolated pressure-scaled segments on Skia `Canvas`), matching Xournal++'s crisp paper feel.
  - Includes an optional smoothing slider defaulted to **0% (off)** in Ink Canvas settings.
  - **Dark paper surface:** Always renders on a dark charcoal/slate study surface with low-contrast ruled/grid/dot guides and literal `colorArgb` strokes (default crisp light/white ink + vivid dark-friendly color presets).
  - **Performance architecture:** Completed strokes render into cached offscreen Skia tiles/bitmaps per vertical band; the active in-progress stroke draws directly on top each frame, keeping draw latency low even on multi-page math proofs with thousands of strokes.
- **Ink Canvas Editing Tools (Windows):**
  - **Pen:** Pressure-sensitive variable width; quick-access light/vivid color & thickness presets on a compact top/floating ink toolbar.
  - **Highlighter:** Semi-transparent stroke rendered **behind** pen strokes using standard alpha / soft-additive blending suited for dark paper (never `Multiply`, which disappears on dark backgrounds) so light ink stays crisp and legible.
  - **Stroke Eraser:** Dragging across any part of a **Stroke** deletes the whole **Stroke** (uses bounding-box + segment spatial index for instant hit-testing).
  - **Precision/Area Eraser:** Erases only the points/segments intersected by the eraser radius, splitting a single **Stroke** into clean remaining sub-strokes.
  - **Lasso Select:** Draw a closed freehand loop to select enclosed **Strokes**, then drag to move them or press `Delete` to remove them.
  - **Vertical Space Tool:** Drag a horizontal divider line up or down; every **Stroke** starting below the line shifts vertically by `Δy`, and `logicalHeight` adjusts accordingly (preventing strokes from overlapping above).
  - **Pan & Zoom (Focus Mode):** Mouse wheel / `Ctrl+scroll` / stylus barrel-button pan; fixed logical width scales cleanly for fine subscripts/indices.
  - **Stylus Barrel Button:** Configurable mapping (default: hold barrel button = temporary Stroke Eraser; alternate = Pan in Focus mode).
  - **Undo / Redo:** Per-canvas command history covering stroke add, erase, lasso move/delete, vertical space shift, and background change.
- **Android Ink Canvas Viewer:**
  - Renders the exact same **Ink Canvas** vector strokes on Skia/Compose `Canvas` in read-only mode.
  - Supports tap-to-expand / pinch-to-zoom and pan so dense math derivations are comfortable to read on a phone screen; no drawing tools or accidental touch marks.

### 5.3 Block Editor, LaTeX, Code & Discoverability

- **Editing model:** Live Notion-style block list with a **block-level edit/render toggle** on both Windows and Android:
  - The currently focused `text` or `heading` block edits clean Markdown/LaTeX/link source in Compose's native `BasicTextField` (guaranteeing rock-solid Windows & Android keyboard/IME, text selection, and copy/paste) with live `[[` and `/` autocomplete popups.
  - The moment focus leaves that block, it renders natively with styled typography, inline/display LaTeX via pure-KMP `huarangmeng/latex` on Skia, and clickable `[[Link]]` chips. Tapping or arrowing back into the block returns it to edit mode.
  - Typing `# `, `## `, `### ` converts to Heading 1–3 (**Section**).
  - Typing ```` ```lang ```` opens a syntax-highlighted **Code Block** with a language dropdown and monospace font.
  - Typing `[[` opens a searchable autocomplete popup of **Notes**; typing `#` after selecting a **Note** lists its heading **Sections** to create a `[[Note#Section]]` **Link**. Clicking any rendered **Link** chip navigates to the target **Note** and scrolls smoothly to (and briefly highlights) the target **Section**.
  - Typing `/ink` (or `/code`, `/image`, `/math`, `/h1`, etc.) opens a filterable slash command menu.
  - Pasting an image from clipboard (`Ctrl+V` on Windows) or choosing from gallery/files inserts an **Image Block**.
- **Discoverability (Zero Memorization Required):**
  - **Windows:** Right-click context menu inside any **Note** + `+` insert button on block margins for inserting Heading, Text, Code Block, LaTeX Math, Image Block, Ink Canvas, or Link.
  - **Android:** Persistent contextual bottom toolbar above the keyboard with one-tap buttons for formatting, LaTeX `$...$`, Code Block, Image Block, and `[[Link]]` insertion.
  - **`?` Shortcuts & Commands Panel:** Always accessible from the sidebar/top bar on both Windows and Android—a clean categorized cheat sheet covering Markdown shortcuts, slash commands, keyboard shortcuts (`Ctrl+K`, undo/redo), and stylus tools/side buttons.
- **Backlinks Panel:** Collapsible section at the bottom of every **Note** showing all **Notes** linking to this **Note** or any of its **Sections**, with clickable navigation.

### 5.4 Organic Euler-Blob Graph

- **Shared Skia Canvas** across Windows & Android with smooth pan, zoom (mouse wheel / pinch), and tap/click hit-testing.
- **Visual representation:**
  - Top-level **Notes** with children render as **fluid, continuously undulating organic Blobs** (tinted translucent fills with crisp borders and a clickable title badge). Rather than rigid static polygons, each **Blob**'s membrane breathes/shifts smoothly at 60 fps using bounded low-frequency harmonics (constrained strictly within its padding margin so children never clip out and sibling **Blobs** never collide) and morphs smoothly on collapse/expand or drag interaction.
  - Child **Notes** sit inside their parent's **Blob**; if a child itself has children, it renders as a nested inner **Blob** (strict Euler tree hierarchy, no partial overlaps in v1).
  - Leaf **Notes** render as clean labeled nodes inside their parent **Blob** (or standalone if top-level with no children).
  - Explicit **Links** (Note-to-Note or Note-to-Section) render as curved Bezier edges with subtle arrowheads connecting the source and target **Notes** (highlighting connected nodes and edges on hover/selection).
- **Interactions & Scale Controls:**
  - Click a **Blob** title (or double-click its interior) to open that parent **Note**; click a leaf node to open it.
  - **Collapse / Expand toggle** on every **Blob**: collapses all descendants into a single compact node (showing a child-count badge) and aggregates cross-links to/from its descendants onto the collapsed node.
  - **Global / Local mode toggle:** Global shows the full vault (excluding **Trash**); Local focuses on the active **Note**, its ancestor/descendant **Blobs**, and its direct **Links** (1-hop neighbors).

### 5.5 Local Storage, Google Drive API v3 Sync & Export

- **Local-first SQLite (`SQLDelight`):**
  - Both Windows and Android read and write exclusively against local SQLite + local asset files (`ink/`, `images/`) for instant UI response and 100% offline capability.
  - Maintains SQLite `FTS5` index for instant `Ctrl+K` search across **Note** titles, **Section** headings, and text/code content, plus a normalized `links` table for instant **Backlinks** and **Graph** queries.
- **Google Drive v3 File Layout (`Sketchify/` folder via `drive.file` scope):**
  - `Sketchify/notes/<noteId>.json` — Note metadata + ordered **Blocks** (excluding stroke arrays and image bytes)
  - `Sketchify/ink/<canvasId>.json` — **Ink Canvas** metadata + **Strokes** (gzipped or compact JSON)
  - `Sketchify/images/<imageId>.<ext>` — immutable **Image Block** binary files
- **Sync Engine (`Ktor` + Google Drive REST API v3):**
  - **Push:** Dirty queue tracks modified Note IDs, Ink Canvas IDs, and new Image IDs locally; uploads changes on debounced save (e.g., 3–5 s after editing pauses), manual "Sync now" tap, and app focus/close.
  - **Pull:** Uses Google Drive's `changes.list` with a persisted `startPageToken` to fetch only files created/modified/trashed since the last sync, updating local SQLite and rebuilding FTS/link indexes incrementally.
  - **Conflict Resolution:**
    - Editing text/code on Android while drawing an **Ink Canvas** on Windows touches different files (`notes/<id>.json` vs `ink/<canvasId>.json`) -> **zero conflict**.
    - Concurrent edits to the same `notes/<noteId>.json` merge at the **Block** level using `block.id` and `block.updatedAt`. If the *exact same* text/code block was edited offline on both devices, the newer version wins and the conflicting version is inserted immediately below as a clearly labeled conflict block so nothing is ever lost.
    - Concurrent edits to the same `ink/<canvasId>.json` (rare, since only Windows draws) use last-write-wins while preserving the superseded file as a timestamped backup in `Sketchify/conflicts/`.
- **OAuth & Token Storage:**
  - OAuth 2.0 Authorization Code + PKCE using user's personal Google Cloud OAuth credentials (`drive.file` scope).
  - Windows: System browser sign-in with local loopback redirect (`http://127.0.0.1:<ephemeral-port>`); refresh token stored via Windows Credential Manager / DPAPI.
  - Android: Chrome Custom Tabs + redirect URI; refresh token stored via Android Keystore / EncryptedSharedPreferences.
- **Local Export:** One-click export of the entire vault to a local folder (Markdown `.md` files with LaTeX and `[[links]]`, rendered `.svg`/`.png` files for **Ink Canvases**, and copied images).

### 5.6 Navigation & Workspace Chrome

- **Windows:** Resizable collapsible left sidebar (nested **Note** tree with drag-and-drop reparenting/reordering, **Graph** button, **Trash** view, Sync status + manual Sync button, `?` Shortcuts panel, Settings) + main editor/graph pane + `Ctrl+K` quick-switcher/search modal.
- **Android:** Navigation drawer (nested **Note** tree, **Graph**, **Trash**, Sync status, `?` Shortcuts panel, Settings) + top search button + main editor/graph view + bottom formatting/block-insert bar when editing.

---

## 6. What's Left to the Builder

- **Gradle project structure & dependency versions:** Exact KMP module layout (e.g., `:shared`, `:desktopApp`, `:androidApp`, `:win32-stylus`), Kotlin/Compose Multiplatform, SQLDelight, Ktor, `huarangmeng/latex`, and syntax-highlighting library versions.
- **Win32 stylus bridge implementation detail:** Choosing JNA vs. Java FFM vs. a tiny Rust JNI/FFM DLL for the `WM_POINTER` / `GetPointerPenInfoHistory` hook—whichever cleanly delivers full 233 PPS + `0..1024` pressure + barrel/eraser flags with minimal latency. **Recommended first step:** a quick throwaway stylus spike tested directly on the user's Zinnia Momentum MT100 before building the full app.
- **Organic Blob contour algorithm:** Choosing the exact math for smooth nested **Blob** hulls (e.g., hierarchical packing/force layout + padded Chaikin/Catmull-Rom spline contours or metaball iso-contours), provided child nodes sit comfortably inside their parent **Blob**, sibling **Blobs** never overlap, and hit-testing + collapse/expand feel crisp.
- **Compact Stroke serialization format:** Choosing exact flat-array / quantized-int JSON (+ optional gzip) encoding for **Stroke** points to keep Google Drive files small and fast to parse.
- **Visual design polish:** Typography, icon set, and spacing tokens built strictly on the **Catppuccin Mocha** palette pinned in Section 3.
- **Implementation milestone order & Google Cloud OAuth walkthrough:** Breaking delivery into vertical slices (e.g., M0 Stylus Spike -> M1 Core Notes & Editor -> M2 Ink Canvas -> M3 Links, Search & Blob Graph -> M4 Google Drive Sync -> M5 Android Companion APK & polish) and guiding the user through the one-time Google Cloud Console OAuth setup.
