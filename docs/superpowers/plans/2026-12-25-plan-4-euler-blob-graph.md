# Sketchfy Plan 4: Organic Euler-Blob Graph Visualization

> **For agentic workers:** REQUIRED SUB-SKILLS: Use `superpowers:subagent-driven-development` (recommended) or `superpowers:executing-plans` to implement this plan task-by-task, and read/apply `clean-code`, `design-patterns`, `ponytail`, and `karpathy-guidelines` on every task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build Sketchfy's shared Skia **Graph** view rendering parent-child **Note** nesting as smooth nested organic **Blobs**, explicit **Links** as curved Bezier edges, per-**Blob** collapse/expand with aggregated links, and Global vs. Local graph modes.

**Architecture:** Pure deterministic Kotlin layout & contour generation in `:shared` (`commonMain`)—hierarchical bottom-up circle/hull packing -> organic smooth Chaikin/Catmull-Rom **Blob** contours -> deduplicated Bezier edges -> hit-testing—rendered on a single shared Skia/Compose `Canvas` used identically on Windows and Android.

**Tech Stack:** Kotlin Multiplatform, Compose Multiplatform Skia `Canvas`, `NoteRepository` (Plan 1), `SketchfyDesktopApp` (Plan 2), `kotlin.test`.

**Spec:** [2026-12-25-sketchfy-design.md](../specs/2026-12-25-sketchfy-design.md) · [GLOSSARY.md](../../../GLOSSARY.md) · [ADR-0002](../../adr/0002-euler-blob-graph-visualization.md)

## Global Constraints

- **Catppuccin Mocha (Dark Mode only):** `Crust` (`#11111b`) graph backdrop, depth-tinted translucent organic **Blobs** cycling Catppuccin Mocha accents (`Mauve` `#cba6f7`, `Blue` `#89b4fa`, `Teal` `#94e2d5`, `Peach` `#fab387`, `Pink` `#f5c2e7`, `Green` `#a6e3a1`) with crisp borders and `Text` (`#cdd6f4`) title badges, and `Overlay 1` (`#7f849c`) curved **Link** edges brightening to `Lavender` (`#b4befe`) / `Blue` (`#89b4fa`) on hover/selection.
- **Strict Euler hierarchy (v1):** **Blobs** reflect the single-parent **Note** tree (no partial Venn overlaps).
- **Trashed Notes excluded:** Notes with `deletedAtEpochMs != null` never appear in the **Graph**.
- Canonical terms only (`Graph`, `Blob`, `Note`, `Link`).

## Review Focus

1. **Deeply nested Blobs (4+ levels) without overlap:** Ancestor **Blobs** (`Math -> Linear Algebra -> Eigenvalues -> Spectral Theorem`) must strictly enclose all descendants with padding, and sibling **Blobs** must never overlap. *(Pinned in Task 1)*
2. **Collapsed Blob link aggregation:** Collapsing a **Blob** must hide internal child-to-child links and re-anchor external cross-links onto the collapsed **Blob** without stacked duplicate curves. *(Pinned in Task 2)*
3. **Degenerate vault sizes (0, 1, or link-free Notes):** Empty vaults, single-note vaults, and disconnected vaults must yield finite coordinates (`!isNaN() && !isInfinite()`) and center cleanly. *(Pinned in Task 1)*
4. **Self-links & duplicate cross-links:** A **Note** linking to its own **Section** must not produce NaN Bezier control points (filtered out), and multiple links from Note A to different **Sections** of Note B must aggregate into one curved edge carrying `linkCount`. *(Pinned in Task 2)*
5. **Local Graph scoping:** Local mode centered on a deep leaf **Note** must include the **Note**, its ancestor **Blobs** (for containment context), its direct children (if any), and 1-hop **Link** neighbors without pulling in unrelated branches. *(Pinned in Task 2)*

---

## File Structure

- `shared/src/commonMain/kotlin/com/sketchfy/graph/GraphModels.kt` — `GraphMode` (`GLOBAL`, `LOCAL`), `BlobNode`, `GraphEdge`, `GraphScene`, `Point2D`.
- `shared/src/commonMain/kotlin/com/sketchfy/graph/GraphProjection.kt` — Global/Local subgraph filtering, collapse/expand tree folding, link re-anchoring & deduplication (`linkCount`), self-link exclusion.
- `shared/src/commonMain/kotlin/com/sketchfy/graph/BlobGraphLayoutEngine.kt` — bottom-up hierarchical circle/disc packing + sibling separation + organic padded smooth **Blob** contour generation (Catmull-Rom / Chaikin subdivision around padded convex hull + slight deterministic organic perturbation) + Bezier curve control points.
- `shared/src/commonMain/kotlin/com/sketchfy/graph/GraphHitTester.kt` — screen-to-world transform, deepest-first **Blob**/leaf hit testing, collapse-button hit testing.
- `shared/src/commonMain/kotlin/com/sketchfy/graph/BlobGraphScreen.kt` — shared Skia/Compose interactive canvas (pan, wheel/pinch zoom, hover/selection highlighting, Global/Local toggle, Fit-to-View button, click **Blob** header/leaf to open **Note**).
- `desktopApp/src/jvmMain/kotlin/com/sketchfy/desktop/SketchfyDesktopApp.kt` — wire sidebar `Graph` toggle to `BlobGraphScreen`.

---

### Task 1: Hierarchical Packing & Organic Blob Contour Engine

**Files:**
- Create: `shared/src/commonMain/kotlin/com/sketchfy/graph/GraphModels.kt`
- Create: `shared/src/commonMain/kotlin/com/sketchfy/graph/BlobGraphLayoutEngine.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchfy/graph/BlobGraphLayoutEngineTest.kt`

**Interfaces:**
- Consumes: `NoteId`.
- Produces:
  - `data class Point2D(val x: Float, val y: Float)`
  - `data class LayoutTreeNode(val id: NoteId, val title: String, val depth: Int, val isCollapsed: Boolean, val hiddenChildCount: Int, val children: List<LayoutTreeNode>)`
  - `data class LaidOutBlob(val id: NoteId, val title: String, val depth: Int, val center: Point2D, val radius: Float, val isContainer: Boolean, val isCollapsed: Boolean, val hiddenChildCount: Int, val contour: List<Point2D>)`
  - `object BlobGraphLayoutEngine { fun layout(roots: List<LayoutTreeNode>, edges: List<ProjectedEdge>): GraphScene }`

- [ ] **Step 1: Write failing `BlobGraphLayoutEngineTest.kt` (Review Focus #1 & #3)**

Assert:
- **Review Focus #3:** Empty `roots` -> empty `GraphScene` with finite bounds; single root -> 1 node at `(0, 0)` with finite radius > 0.
- **Review Focus #1:** 4-level chain `Math -> Linear Algebra -> Eigenvalues -> Spectral Theorem` plus sibling `Calculus -> Integrals`:
  - Every child circle `(cx, cy, r)` lies strictly inside its parent circle (`dist(parent, child) + child.r <= parent.r - PADDING`).
  - Sibling roots `Math` and `Calculus` do not overlap (`dist(Math, Calculus) >= Math.r + Calculus.r`).
  - Every container **Blob** has a closed smooth `contour` (`contour.size >= 16`) with all points strictly outside its child circles and finite coordinates.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*BlobGraphLayoutEngineTest"`
Expected: FAIL.

- [ ] **Step 3: Implement `GraphModels.kt` and `BlobGraphLayoutEngine.kt`**

Bottom-up recursive packing: leaves get fixed radius `LEAF_RADIUS (28f)`; each parent packs its children using deterministic golden-angle spiral placement + iterative circle separation until zero sibling overlap, computes minimal enclosing circle + `BLOB_PADDING (36f)` + top label clearance, then generates an organic smooth closed contour by sampling padded hull/outer child points and applying 3 rounds of Chaikin corner-cutting (smooth organic blob silhouette, zero sharp corners).

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :shared:jvmTest --tests "*BlobGraphLayoutEngineTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchfy/graph/GraphModels.kt shared/src/commonMain/kotlin/com/sketchfy/graph/BlobGraphLayoutEngine.kt shared/src/commonTest/kotlin/com/sketchfy/graph/
git commit -m "feat: add hierarchical organic Blob packing and smooth contour layout engine"
```

---

### Task 2: Global/Local Graph Projection, Collapse Folding & Edge Aggregation

**Files:**
- Create: `shared/src/commonMain/kotlin/com/sketchfy/graph/GraphProjection.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchfy/graph/GraphProjectionTest.kt`

**Interfaces:**
- Consumes: `Note`, `NoteId`, `NoteRepository.listActiveLinkEdges()`, `LayoutTreeNode`.
- Produces:
  - `data class RawNoteEdge(val sourceId: NoteId, val targetId: NoteId)`
  - `data class ProjectedEdge(val sourceId: NoteId, val targetId: NoteId, val linkCount: Int)`
  - `object GraphProjection { fun project(activeNotes: List<Note>, rawEdges: List<RawNoteEdge>, mode: GraphMode, focusNoteId: NoteId?, collapsedIds: Set<NoteId>): Pair<List<LayoutTreeNode>, List<ProjectedEdge>> }`

- [ ] **Step 1: Write failing `GraphProjectionTest.kt` (Review Focus #2, #4, #5)**

Assert:
- **Review Focus #2:** `Math` contains `Linear Algebra` and `Calculus`; `Linear Algebra` links to `Calculus` (internal) and to `Physics` (external). When `collapsedIds = setOf(Math)`: `Math` has `children = emptyList()`, `hiddenChildCount = 2`; internal edge disappears; external edge re-anchors to `Math -> Physics` (`linkCount = 1`).
- **Review Focus #4:** Self-link `A -> A` is omitted; two section links `A -> B#s1` and `A -> B#s2` aggregate into a single `ProjectedEdge(A, B, linkCount = 2)`.
- **Review Focus #5:** In `GraphMode.LOCAL` focused on `Eigenvalues` (inside `Math -> Linear Algebra`) with link `Eigenvalues -> Quantum`, output contains `Math`, `Linear Algebra`, `Eigenvalues`, and `Quantum` (plus `Quantum`'s ancestors), excluding unrelated `History` branch.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*GraphProjectionTest"`
Expected: FAIL.

- [ ] **Step 3: Implement `GraphProjection.kt`**

Filter active notes, compute local scope (focus + ancestors + descendants + 1-hop link neighbors + their ancestors), fold `collapsedIds`, remap every edge endpoint to its highest collapsed ancestor, drop self-loops, and group by `(sourceId, targetId)` to sum `linkCount`.

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :shared:jvmTest --tests "*GraphProjectionTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchfy/graph/GraphProjection.kt shared/src/commonTest/kotlin/com/sketchfy/graph/GraphProjectionTest.kt
git commit -m "feat: add GraphProjection for Global/Local scoping, Blob collapse, and edge aggregation"
```

---

### Task 3: Graph Viewport Camera & Deepest-First Hit Testing

**Files:**
- Create: `shared/src/commonMain/kotlin/com/sketchfy/graph/GraphHitTester.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchfy/graph/GraphHitTesterTest.kt`

**Interfaces:**
- Consumes: `GraphScene`, `LaidOutBlob`, `Point2D`.
- Produces:
  - `data class GraphCamera(val panX: Float = 0f, val panY: Float = 0f, val zoom: Float = 1f)`
  - `sealed interface GraphHit`: `OpenNote(val noteId: NoteId)`, `ToggleCollapse(val noteId: NoteId)`, `None`
  - `object GraphHitTester { fun hitTest(scene: GraphScene, worldPoint: Point2D): GraphHit; fun fitCamera(scene: GraphScene, viewportWidth: Float, viewportHeight: Float): GraphCamera }`

- [ ] **Step 1: Write failing `GraphHitTesterTest.kt`**

Assert:
- Tapping inside a child leaf node nested inside a parent **Blob** returns `OpenNote(childId)` (deepest wins), not `parentId`.
- Tapping the parent **Blob**'s title badge returns `OpenNote(parentId)`; tapping its collapse pill returns `ToggleCollapse(parentId)`.
- `fitCamera` on an empty scene returns default `GraphCamera(0f, 0f, 1f)` with finite values.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*GraphHitTesterTest"`
Expected: FAIL.

- [ ] **Step 3: Implement `GraphHitTester.kt`**

Sort hits by descending `depth`, test collapse badge rect -> title badge rect -> leaf circle / blob interior, and compute clean bounding-box camera fit with `0.15f..3.0f` zoom clamp.

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :shared:jvmTest --tests "*GraphHitTesterTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchfy/graph/GraphHitTester.kt shared/src/commonTest/kotlin/com/sketchfy/graph/GraphHitTesterTest.kt
git commit -m "feat: add GraphHitTester and viewport camera fit logic"
```

---

### Task 4: Shared Skia `BlobGraphScreen` & Desktop Wiring

**Files:**
- Create: `shared/src/commonMain/kotlin/com/sketchfy/graph/BlobGraphScreen.kt`
- Modify: `desktopApp/src/jvmMain/kotlin/com/sketchfy/desktop/SketchfyDesktopApp.kt`

**Interfaces:**
- Consumes: `GraphProjection`, `BlobGraphLayoutEngine`, `GraphHitTester`, `NoteRepository`.
- Produces:
  - `@Composable fun BlobGraphScreen(activeNotes, rawEdges, activeNoteId, onOpenNote: (NoteId) -> Unit, onClose: () -> Unit)`

- [ ] **Step 1: Implement `BlobGraphScreen.kt` and wire into `SketchfyDesktopApp.kt`**

Render organic filled `Path` contours outer-to-inner (depth-based translucent dark-mode palettes), title badges + `−`/`+` collapse pills on parent **Blobs**, curved quadratic Bezier **Link** edges with subtle arrowheads (and edge count badge when `linkCount > 1`), hover highlight dimming non-neighbors, pan + wheel/pinch zoom, and floating top bar (`Global` / `Local` toggle, `Fit View`, `Close`).

- [ ] **Step 2: Build and run all tests**

Run: `.\gradlew.bat :shared:jvmTest :desktopApp:compileKotlinJvm`
Expected: BUILD SUCCESSFUL, all tests PASS.

- [ ] **Step 3: Smoke test Graph visually on Windows**

Run: `.\gradlew.bat :desktopApp:run`
Verify: create 3 levels of nested notes + cross-links, open **Graph**, verify smooth nested **Blobs**, curved links, collapse/expand on a parent **Blob**, Global/Local toggle, and clicking a **Blob** title or leaf opens that **Note**.

- [ ] **Step 4: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchfy/graph/BlobGraphScreen.kt desktopApp/src/
git commit -m "feat: add interactive Skia Euler-Blob Graph screen and wire into desktop app"
```
