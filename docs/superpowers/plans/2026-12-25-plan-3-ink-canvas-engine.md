# Sketchify Plan 3: Dark-Paper Xournal++-Grade Ink Canvas Engine

> **For agentic workers:** REQUIRED SUB-SKILLS: Use `superpowers:subagent-driven-development` (recommended) or `superpowers:executing-plans` to implement this plan task-by-task, and read/apply `clean-code`, `design-patterns`, `ponytail`, and `karpathy-guidelines` on every task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Implement Sketchify's complete dark-paper **Ink Canvas** engine (Pen with 0% raw smoothing + optional smoothing slider, dark-paper Highlighter, Stroke & Precision/Area Erasers, Lasso select/move/delete, Vertical Space tool, per-canvas Undo/Redo, offscreen Skia band tile cache, inline fit-to-width + Focus/Expand zoom & pan mode) and plug it into `NoteEditorScreen`.

**Architecture:** All stroke geometry, hit-testing, area splitting, lasso selection, vertical-space shifting, and `InkCommand` undo/redo live as pure, deterministic Kotlin in `:shared` (`commonMain`) with zero Skia/UI dependencies so every geometric edge case is unit-tested. Rendering uses a shared Skia/Compose `InkCanvasRenderer` (offscreen vertical band cache + immediate active stroke) used identically on Windows (interactive) and Android (read-only viewer in Plan 5).

**Tech Stack:** Kotlin Multiplatform, Compose Multiplatform Skia `Canvas` / `ImageBitmap`, `StylusInputSource` (Plan 1), `InkCanvasStore` (Plan 1), `NoteEditorScreen` (Plan 2), `kotlin.test`.

**Spec:** [2026-12-25-sketchify-design.md](../specs/2026-12-25-sketchify-design.md) · [GLOSSARY.md](../../../GLOSSARY.md)

## Global Constraints

- **Catppuccin Mocha dark paper only:** Canonical `Mantle` (`#181825`) paper, `Surface 0` (`#313244`) ruled/grid/dot guides, literal `colorArgb` strokes using Catppuccin Mocha pen presets: default `Text` (`#cdd6f4`), `Sky` (`#89dceb`), `Mauve` (`#cba6f7`), `Peach` (`#fab387`), `Green` (`#a6e3a1`), `Red` (`#f38ba8`), `Yellow` (`#f9e2af`).
- **Highlighter on dark paper:** Rendered in an under-ink pass **behind** pen strokes with translucent dark-compatible alpha (`alpha = 0.32f`, `BlendMode.SrcOver`—never `Multiply`), using Catppuccin Mocha presets: `Yellow` (`#f9e2af`), `Pink` (`#f5c2e7`), `Teal` (`#94e2d5`), `Peach` (`#fab387`).
- **0% smoothing default:** Raw coalesced points rendered with pressure-mapped variable width; optional smoothing slider (`0.0f..1.0f`) defaulted to `0.0f`.
- **Fixed logical width (`1000f` A4-proportion):** Inline inside a **Note** shows full vertical height fit-to-width (mouse wheel scrolls the **Note**); Focus/Expand mode opens full-pane zoom & pan.
- **Design patterns used only where earned:** `InkTool` (Strategy) + `InkCommand` (Command for Undo/Redo).

## Review Focus

1. **Single-point tap (dot on `i`, `.`, `=`):** A stroke with 1 point (or identical `DOWN`/`UP` coordinates) must render a pressure-scaled circular dot and be hit-testable by Stroke Eraser, never dropped as a zero-length segment. *(Pinned in Task 1 & Task 2)*
2. **Precision/Area Eraser multi-split & Undo:** Dragging the Precision Eraser across the same stroke multiple times (or grazing an endpoint) must split it cleanly into 0, 1, or N valid sub-strokes (each with >=1 point) and Undo must restore the exact original stroke. *(Pinned in Task 2 & Task 4)*
3. **Vertical Space upward clamp:** Dragging the Vertical Space divider upward must clamp so strokes below the divider never collide with or cross above strokes above the divider, and `logicalHeight` never shrinks below `MIN_CANVAS_HEIGHT (400f)`. *(Pinned in Task 3)*
4. **Degenerate Lasso polygon:** A self-intersecting lasso or lasso enclosing zero strokes must safely select 0 strokes without crashing or pushing a no-op Undo command. *(Pinned in Task 3)*
5. **Dark-paper Highlighter pass ordering:** Renderer must always draw Highlighter strokes **before** Pen strokes regardless of creation order so highlighting an existing white equation never washes out the ink. *(Pinned in Task 5)*

---

## File Structure

- `shared/src/commonMain/kotlin/com/sketchify/ink/geometry/StrokeGeometry.kt` — point-to-segment distance, bounding boxes, pressure-mapped stroke width, optional exponential/moving-average smoother (no-op at `0f`), point-in-polygon ray cast, stroke splitting for Precision Eraser.
- `shared/src/commonMain/kotlin/com/sketchify/ink/command/InkCommand.kt` — `InkCommand` sealed hierarchy (`AddStroke`, `RemoveStrokes`, `ReplaceStroke`, `MoveStrokes`, `ShiftVerticalSpace`, `ChangeBackground`) + `InkHistoryStack` (undo/redo).
- `shared/src/commonMain/kotlin/com/sketchify/ink/tools/InkTool.kt` — `InkTool` Strategy interface + `PenTool`, `HighlighterTool`, `StrokeEraserTool`, `AreaEraserTool`, `LassoTool`, `VerticalSpaceTool` + `InkEngine` orchestrating active tool, barrel-button override, auto-vertical growth, and dirty persistence trigger.
- `shared/src/commonMain/kotlin/com/sketchify/ink/render/InkCanvasRenderer.kt` — dark-paper background painter (blank/ruled/grid/dot), vertical band tile cache (`BAND_HEIGHT = 512f`), two-pass rendering (Highlighter pass -> Pen pass), active stroke + lasso/divider overlay.
- `shared/src/commonMain/kotlin/com/sketchify/ink/ui/InkCanvasComposable.kt` — inline fit-to-width **Ink Canvas** widget with compact floating toolbar (tool picker, color/width presets, smoothing slider, paper selector, Undo/Redo, `+ Add space`, `Expand / Focus`).
- `shared/src/commonMain/kotlin/com/sketchify/ink/ui/InkFocusOverlay.kt` — full-pane Focus/Expand view with unrestricted wheel/pinch zoom & pan (and read-only mode flag for Android in Plan 5).
- `desktopApp/src/jvmMain/kotlin/com/sketchify/desktop/SketchifyDesktopApp.kt` — wire `Win32PointerBridge` coordinates to the active inline or focused **Ink Canvas**.

---

### Task 1: Stroke Geometry, Optional Smoother & Variable-Width Ribbon Math

**Files:**
- Create: `shared/src/commonMain/kotlin/com/sketchify/ink/geometry/StrokeGeometry.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchify/ink/geometry/StrokeGeometryTest.kt`

**Interfaces:**
- Consumes: `Stroke`, `StrokePoint` (Plan 1).
- Produces:
  - `data class RectF(val left: Float, val top: Float, val right: Float, val bottom: Float)`
  - `object StrokeGeometry`:
    - `fun smoothPoints(points: List<StrokePoint>, amount: Float): List<StrokePoint>` *(returns exact input list unchanged when `amount <= 0f`)*
    - `fun radiusForPressure(baseWidth: Float, pressure: Float): Float`
    - `fun boundingBox(stroke: Stroke): RectF`
    - `fun hitTestStroke(stroke: Stroke, x: Float, y: Float, eraserRadius: Float): Boolean`
    - `fun splitStrokeByEraser(stroke: Stroke, eraserX: Float, eraserY: Float, eraserRadius: Float): List<Stroke>`
    - `fun isPointInPolygon(x: Float, y: Float, polygon: List<Pair<Float, Float>>): Boolean`

- [ ] **Step 1: Write failing `StrokeGeometryTest.kt` (Review Focus #1)**

Assert:
- `smoothPoints(pts, 0f)` returns the exact coordinates unchanged.
- **Review Focus #1 (Single-point dot):** A 1-point stroke at `(100f, 100f)` with `baseWidth = 4f`, `pressure = 0.5f` has non-zero bounding box and `hitTestStroke(stroke, 101f, 100f, eraserRadius = 3f) == true`.
- `radiusForPressure(4f, 0f) > 0f` (never invisible on light touch) and strictly increases with pressure up to `pressure = 1f`.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*StrokeGeometryTest"`
Expected: FAIL.

- [ ] **Step 3: Implement `StrokeGeometry.kt`**

Exact Euclidean point-to-segment distance, bounding box expansion by `baseWidth`, ray-casting point-in-polygon, and `splitStrokeByEraser` splitting a stroke cleanly around erased interior points while preserving `tool`, `colorArgb`, and `baseWidth` on resulting sub-strokes.

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :shared:jvmTest --tests "*StrokeGeometryTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchify/ink/geometry/ shared/src/commonTest/kotlin/com/sketchify/ink/geometry/
git commit -m "feat: add stroke geometry, 0%-default smoother, and hit-test utilities"
```

---

### Task 2: Erasers (Stroke + Precision/Area Split) Tests & Verification

**Files:**
- Create: `shared/src/commonMain/kotlin/com/sketchify/ink/tools/EraserOperations.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchify/ink/tools/EraserOperationsTest.kt`

**Interfaces:**
- Consumes: `StrokeGeometry`, `Stroke`, `StrokeId`.
- Produces:
  - `fun findHitStrokes(strokes: List<Stroke>, x: Float, y: Float, radius: Float): List<StrokeId>`
  - `fun eraseArea(strokes: List<Stroke>, x: Float, y: Float, radius: Float): AreaEraseDiff` (`removed: List<Stroke>`, `added: List<Stroke>`)

- [ ] **Step 1: Write failing `EraserOperationsTest.kt` (Review Focus #1 & #2)**

Assert:
- **Review Focus #1:** `findHitStrokes` detects a 1-point dot stroke.
- **Review Focus #2:** Horizontal 10-point stroke erased at two separate interior spots produces 3 valid sub-strokes (all with `points.size >= 1`); erasing the entire stroke produces `added = emptyList()`; grazing an endpoint trims cleanly without producing empty sub-strokes.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*EraserOperationsTest"`
Expected: FAIL.

- [ ] **Step 3: Implement `EraserOperations.kt`**

Bounding-box pre-filter followed by `StrokeGeometry.hitTestStroke` / `splitStrokeByEraser`.

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :shared:jvmTest --tests "*EraserOperationsTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchify/ink/tools/EraserOperations.kt shared/src/commonTest/kotlin/com/sketchify/ink/tools/
git commit -m "feat: add Stroke Eraser and Precision Area Eraser stroke-splitting operations"
```

---

### Task 3: Lasso Selection & Vertical Space Operations

**Files:**
- Create: `shared/src/commonMain/kotlin/com/sketchify/ink/tools/CanvasTransformOperations.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchify/ink/tools/CanvasTransformOperationsTest.kt`

**Interfaces:**
- Consumes: `StrokeGeometry`, `InkCanvasData`, `Stroke`, `StrokeId`.
- Produces:
  - `const val MIN_CANVAS_HEIGHT = 400f`
  - `fun selectStrokesInLasso(strokes: List<Stroke>, polygon: List<Pair<Float, Float>>): Set<StrokeId>`
  - `fun translateStrokes(strokes: List<Stroke>, selectedIds: Set<StrokeId>, dx: Float, dy: Float): List<Stroke>`
  - `fun computeClampedVerticalShift(canvas: InkCanvasData, dividerY: Float, requestedDeltaY: Float): VerticalShiftResult` (`appliedDeltaY: Float`, `affectedIds: Set<StrokeId>`, `newLogicalHeight: Float`)

- [ ] **Step 1: Write failing `CanvasTransformOperationsTest.kt` (Review Focus #3 & #4)**

Assert:
- **Review Focus #3 (Upward clamp):** Stroke A ends at `y = 200f`; divider is at `y = 260f`; Stroke B starts at `y = 300f`. Calling `computeClampedVerticalShift(canvas, dividerY = 260f, requestedDeltaY = -150f)` clamps `appliedDeltaY` so Stroke B's minimum `y` stays `>= 200f + MARGIN (8f)` (never colliding with Stroke A) and `newLogicalHeight >= MIN_CANVAS_HEIGHT`.
- **Review Focus #4 (Degenerate lasso):** Self-intersecting bowtie polygon or 2-point lasso enclosing no strokes returns `emptySet()` without throwing.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*CanvasTransformOperationsTest"`
Expected: FAIL.

- [ ] **Step 3: Implement `CanvasTransformOperations.kt`**

A stroke is selected by Lasso if a majority (>50%) of its points lie inside `polygon` (and `polygon.size >= 3`). Vertical Space moves every stroke whose `boundingBox.top >= dividerY`, clamping upward shift against `max(boundingBox.bottom)` of strokes above `dividerY` plus `8f` margin.

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :shared:jvmTest --tests "*CanvasTransformOperationsTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchify/ink/tools/CanvasTransformOperations.kt shared/src/commonTest/kotlin/com/sketchify/ink/tools/
git commit -m "feat: add Lasso selection and clamped Vertical Space shift operations"
```

---

### Task 4: `InkCommand` Undo/Redo Stack & `InkEngine` (Tools, Barrel Button, Auto-Growth)

**Files:**
- Create: `shared/src/commonMain/kotlin/com/sketchify/ink/command/InkCommand.kt`
- Create: `shared/src/commonMain/kotlin/com/sketchify/ink/tools/InkTool.kt`
- Create: `shared/src/commonMain/kotlin/com/sketchify/ink/InkEngine.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchify/ink/InkEngineTest.kt`

**Interfaces:**
- Consumes: `InkCanvasData`, `StylusSample`, `EraserOperations`, `CanvasTransformOperations`.
- Produces:
  - `sealed interface InkCommand` + `class InkHistoryStack(maxEntries = 100)`
  - `enum class ActiveToolKind { PEN, HIGHLIGHTER, STROKE_ERASER, AREA_ERASER, LASSO, VERTICAL_SPACE }`
  - `enum class BarrelAction { STROKE_ERASER, PAN }`
  - `class InkEngine(initial: InkCanvasData, onCommit: (InkCanvasData) -> Unit)`
    - `fun onStylusSamples(samples: List<StylusSample>, toCanvasCoords: (Float, Float) -> Pair<Float, Float>)`
    - `fun undo()`, `fun redo()`, `fun setTool(...)`, `fun setSmoothing(amount: Float)`, `fun setBackground(bg: PaperBackground)`, `fun addVerticalSpace(delta: Float = 350f)`

- [ ] **Step 1: Write failing `InkEngineTest.kt` (Review Focus #2 & #4)**

Assert:
- Drawing a stroke pushes `AddStroke`; `undo()` removes it; `redo()` restores it.
- **Review Focus #2:** Precision-erasing the middle of a stroke produces 2 sub-strokes; `undo()` restores the exact single original stroke.
- **Review Focus #4:** Empty lasso drag does NOT push a no-op command onto `InkHistoryStack`.
- Barrel button held (`isBarrelPressed = true`, `barrelAction = STROKE_ERASER`) temporarily erases strokes without switching the user's selected `PEN` tool; releasing resumes `PEN`.
- Drawing within `120f` of `logicalHeight` automatically extends `logicalHeight` by `350f`.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*InkEngineTest"`
Expected: FAIL.

- [ ] **Step 3: Implement `InkCommand.kt`, `InkTool.kt`, and `InkEngine.kt`**

Strategy implementations per tool (`PenTool`, `HighlighterTool`, `StrokeEraserTool`, `AreaEraserTool`, `LassoTool`, `VerticalSpaceTool`), immutable `InkCanvasData` state snapshots emitted via `StateFlow`, calling `onCommit` after each completed command so `InkCanvasStore` persists cleanly.

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :shared:jvmTest --tests "*InkEngineTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchify/ink/command/ shared/src/commonMain/kotlin/com/sketchify/ink/tools/ shared/src/commonMain/kotlin/com/sketchify/ink/InkEngine.kt shared/src/commonTest/kotlin/com/sketchify/ink/
git commit -m "feat: add InkEngine with tool strategies, Undo/Redo commands, and auto vertical growth"
```

---

### Task 5: Skia Dark-Paper Renderer & Offscreen Vertical Band Tile Cache

**Files:**
- Create: `shared/src/commonMain/kotlin/com/sketchify/ink/render/InkCanvasRenderer.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchify/ink/render/InkRenderOrderTest.kt`

**Interfaces:**
- Consumes: `InkCanvasData`, `Stroke`, `StrokeTool`, `PaperBackground`, `StrokeGeometry`.
- Produces:
  - `fun orderStrokesForDarkPaper(strokes: List<Stroke>): List<Stroke>` *(Highlighters first, then Pens — preserving relative order within each pass)*
  - `fun affectedBandIndices(bounds: RectF, bandHeight: Float = 512f): IntRange`
  - `class InkBandCache` *(invalidates only bands touched by added/erased/moved strokes)*
  - `fun DrawScope.drawInkCanvas(canvas, activeStroke, lassoPolygon, verticalDividerY, scale, bandCache)`

- [ ] **Step 1: Write failing `InkRenderOrderTest.kt` (Review Focus #5)**

Assert:
- **Review Focus #5:** Given `[Pen1, Highlighter1, Pen2, Highlighter2]`, `orderStrokesForDarkPaper` returns `[Highlighter1, Highlighter2, Pen1, Pen2]`.
- `affectedBandIndices(RectF(0f, 500f, 100f, 600f), 512f)` returns `0..1`.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*InkRenderOrderTest"`
Expected: FAIL.

- [ ] **Step 3: Implement `InkCanvasRenderer.kt`**

Render Catppuccin Mocha `Mantle` (`#181825`) paper + `Surface 0` (`#313244`) background pattern (blank, ruled, square grid, dot grid) + optional faint `Surface 1` (`#45475a`) A4 page-break dashes every `1414f` logical units. Cache completed strokes into `ImageBitmap` vertical bands (`512f` logical height each); draw Highlighters with `alpha = 0.32f` (`BlendMode.SrcOver`) before Pen strokes; draw pressure-mapped variable-width segments/capsules (and circles for 1-point dots); draw active stroke directly on top.

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :shared:jvmTest --tests "*InkRenderOrderTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchify/ink/render/ shared/src/commonTest/kotlin/com/sketchify/ink/render/
git commit -m "feat: add dark-paper Skia InkCanvasRenderer with vertical band tile cache"
```

---

### Task 6: Inline Fit-to-Width & Focus/Expand UI Integration in Desktop App

**Files:**
- Create: `shared/src/commonMain/kotlin/com/sketchify/ink/ui/InkCanvasComposable.kt`
- Create: `shared/src/commonMain/kotlin/com/sketchify/ink/ui/InkFocusOverlay.kt`
- Modify: `desktopApp/src/jvmMain/kotlin/com/sketchify/desktop/SketchifyDesktopApp.kt`

**Interfaces:**
- Consumes: `InkEngine`, `InkCanvasRenderer`, `InkCanvasStore`, `Win32PointerBridge`, `NoteEditorScreen.inkCanvasSlot`.
- Produces:
  - `data class InkInteractionPolicy(val readOnly: Boolean)` (`showDrawingToolbar`, `acceptsStylusDrawing`, `inlineTapAction`, `allowFocusPinchZoom`)
  - `@Composable fun InlineInkCanvasBlock(block, store, stylusSource, policy: InkInteractionPolicy, onExpandFocus: (CanvasId) -> Unit, onHeightChanged: (Float) -> Unit)`
  - `@Composable fun InkFocusOverlay(canvasId, store, stylusSource, policy: InkInteractionPolicy, onClose: () -> Unit)`

- [ ] **Step 1: Implement `InkCanvasComposable.kt` and `InkFocusOverlay.kt`**

- **Inline mode:** Fixed logical width `1000f` scaled to fit the editor column width; full vertical height rendered inline so mouse-wheel scrolling always scrolls the **Note**. Compact top toolbar (Windows only; hidden when `readOnly = true`) with Pen/Highlighter/Stroke Eraser/Area Eraser/Lasso/Vertical Space buttons, 7 Catppuccin Mocha pen presets (4 highlighter presets), 3 thickness presets, smoothing slider (0% default), paper selector, Undo/Redo, `+ Add space`, and `Expand` button.
- **Focus mode (`InkFocusOverlay`):** Full-pane dark canvas with unrestricted zoom (`0.5x..4.0x`) and pan (`Ctrl+scroll`/wheel/barrel-pan on Windows; pinch-to-zoom & drag pan on Android when `readOnly = true`).
- Register exact window-relative bounds via `onGloballyPositioned` so `Win32PointerBridge` maps screen pixels directly to canvas logical coordinates for whichever **Ink Canvas** (inline or focused) is under the stylus.

- [ ] **Step 2: Wire into `SketchifyDesktopApp.kt` and verify build + tests**

Run: `.\gradlew.bat :shared:jvmTest :desktopApp:compileKotlinJvm`
Expected: BUILD SUCCESSFUL, all tests PASS.

- [ ] **Step 3: Manual verification on Windows with Zinnia Momentum MT100**

Run: `.\gradlew.bat :desktopApp:run`
Verify: insert `/ink` block inside a Note, write a math proof inline (mouse wheel scrolls Note smoothly), test Highlighter behind white ink, Stroke & Precision Erasers, Lasso move, Vertical Space drag, Undo/Redo, open Focus mode and zoom in on subscripts, restart app and confirm strokes persist.

- [ ] **Step 4: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchify/ink/ui/ desktopApp/src/
git commit -m "feat: integrate inline and Focus-mode dark-paper Ink Canvas into desktop editor"
```
