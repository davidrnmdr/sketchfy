# Sketchify Plan 4b: Margin-Anchored, Source-Colored Graph Arrows

> **For agentic workers:** REQUIRED SUB-SKILLS: Use `superpowers:subagent-driven-development` (recommended) or `superpowers:executing-plans` to implement this plan task-by-task, and read/apply `clean-code`, `design-patterns`, `ponytail`, and `karpathy-guidelines` on every task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Fix Graph **Link** arrows so every arrow tail (plus a small solid origin dot) and arrowhead tip stay glued to each **Blob**'s live undulating fluid contour margin (never `source.center`), handle nested/coincident 1-child Blobs cleanly, fan clustered outgoing tails, and color every arrow with its **source Blob's** Catppuccin Mocha accent color.

**Architecture:** Pure, deterministic ray-vs-closed-contour intersection, nested parent↔child rim resolution, and angular fan-spread helpers live in `BlobGraphLayoutEngine.kt` (`:shared` `commonMain`). `BlobGraphScreen.kt` caches each visible **Blob**'s Pass-1 deformed `(xs, ys)` contour in reusable per-Blob scratch buffers (zero per-frame GC churn) and uses them in Pass 2 to render source-colored Bezier arrows, origin anchor dots, arrowheads, and `linkCount` pills.

**Tech Stack:** Kotlin Multiplatform, Compose Multiplatform Skia `Canvas`, `BlobGraphLayoutEngine` / `BlobGraphScreen` (Plan 4), `kotlin.test`.

**Spec:** [2026-12-25-graph-margin-colored-arrows-design.md](../specs/2026-12-25-graph-margin-colored-arrows-design.md) · [ADR-0002](../../adr/0002-euler-blob-graph-visualization.md)

## Global Constraints

- **Target branch:** `.worktrees/plan-4-blob-graph` (`feat/plan-4-blob-graph`).
- **Source Blob accent color everywhere:** Every arrow shaft, arrowhead, origin dot, and `linkCount` pill border uses `accentByNoteId[edge.sourceId]` (`alpha = 0.72f` normal, `0.98f` + thicker stroke when connected to hovered/active Note, `0.16f` when dimmed by another hovered Note) — never generic grey `Overlay1` or hardcoded `Lavender`/`Blue`.
- **Zero per-frame draw-loop allocations:** Reuse per-Blob `ContourScratchBuffers` across frames in `BlobGraphScreen`.
- Canonical vocabulary (`Graph`, `Blob`, `Note`, `Link`).

## Review Focus

1. **Coincident-center 1-child nested links (`Math -> Linear Algebra`):** `buildEdges` must retain parent ↔ child links even when both centers are `(0, 0)`, and `resolveEdgeMarginAnchors` must select a deterministic non-top angle (away from top title badge & bottom leaf label) yielding finite points strictly on both contours. *(Pinned in Task 1)*
2. **Container → external link never originates inside children:** When a parent **Blob** enclosing nested children links to an external **Blob**, `anchors.start` must lie strictly on the parent's deformed contour (distance `< 1e-2f`) and strictly outside every enclosed child's circle. *(Pinned in Task 1)*
3. **Ray intersection tracks undulating fluid contours across `timeSec`:** `intersectRayWithClosedContour` must return exact, finite points on the live deformed polygon across multiple animation phases (`0f`, `2.5f`, `6.1f`), moving dynamically as the membrane breathes (outermost intersection on outward rays, nearest intersection cleanly). *(Pinned in Task 1)*
4. **Clustered outgoing edges across `±π` wraparound:** Multiple outgoing edges from one Blob near `+3.10 rad` and `-3.10 rad` must be grouped using circular angular distance (`atan2(sin(d), cos(d))`) and fanned symmetrically so origin dots do not stack. *(Pinned in Task 1)*
5. **Sharp arrowhead without rounded stroke-cap poke-through:** Shortening the rendered Bezier shaft back from `anchors.end` by `ARROW_LENGTH * 0.65f` along the end tangent (guarded on short spans) prevents `StrokeCap.Round` from protruding past the arrowhead tip. *(Pinned in Task 2)*

---

## File Structure

- `shared/src/commonMain/kotlin/com/sketchify/graph/GraphModels.kt` — add `EdgeMarginAnchors(start, control, end)`.
- `shared/src/commonMain/kotlin/com/sketchify/graph/BlobGraphLayoutEngine.kt` — retain coincident-center edges in `buildEdges`; add `intersectRayWithClosedContour`, `resolveEdgeMarginAnchors`, and `computeEdgeFanOffsets`.
- `shared/src/commonTest/kotlin/com/sketchify/graph/BlobGraphLayoutEngineTest.kt` — TDD tests covering Review Focus #1–#4.
- `shared/src/commonMain/kotlin/com/sketchify/graph/BlobGraphScreen.kt` — cache Pass-1 deformed contours per `NoteId` in reusable scratch buffers; render margin-anchored, source-accent-colored Bezier arrows + origin dots + sharp arrowheads + `linkCount` pills.

---

### Task 1: Pure Contour Ray-Intersection, Nested Margin Anchoring & Angular Fan Spread

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/sketchify/graph/GraphModels.kt`
- Modify: `shared/src/commonMain/kotlin/com/sketchify/graph/BlobGraphLayoutEngine.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchify/graph/BlobGraphLayoutEngineTest.kt`

**Interfaces:**
- Consumes: `LaidOutBlob`, `LaidOutEdge`, `Point2D`, `deformFluidBlobInto`, `computeEdgeControlPoint`.
- Produces:
  - `data class EdgeMarginAnchors(val start: Point2D, val control: Point2D, val end: Point2D)`
  - `BlobGraphLayoutEngine.intersectRayWithClosedContour(origin: Point2D, angleRad: Float, xs: FloatArray, ys: FloatArray, count: Int, fallbackRadius: Float): Point2D`
  - `BlobGraphLayoutEngine.resolveEdgeMarginAnchors(source: LaidOutBlob, target: LaidOutBlob, sourceXs: FloatArray, sourceYs: FloatArray, sourceCount: Int, targetXs: FloatArray, targetYs: FloatArray, targetCount: Int, fanAngleOffsetRad: Float = 0f): EdgeMarginAnchors`
  - `BlobGraphLayoutEngine.computeEdgeFanOffsets(edges: List<LaidOutEdge>, blobsById: Map<NoteId, LaidOutBlob>): FloatArray` *(returns one angular offset in radians per edge index)*

- [ ] **Step 1: Write failing tests in `BlobGraphLayoutEngineTest.kt` (Review Focus #1–#4)**

Add tests asserting:
1. **Review Focus #2 & #3 (Separated container → external Blob across `timeSec`):** Layout `Math -> [Linear Algebra, Calculus]` + sibling `Physics` with edge `Math -> Physics`. Deform both contours at `timeSec = 0f`, `2.5f`, `6.1f`; call `resolveEdgeMarginAnchors`:
   - `anchors.start` lies on `Math`'s deformed contour polyline (point-to-polygon-boundary distance `< 1e-2f`), NOT at `Math.center`, and strictly outside `Linear Algebra` and `Calculus`'s circles.
   - `anchors.end` lies within `3f` of `Physics`'s deformed contour (2f pullback along incoming ray).
   - `anchors.start` shifts cleanly between `timeSec = 0f` and `timeSec = 2.5f` as `Math`'s membrane breathes.
2. **Review Focus #1 (1-child coincident-center parent ↔ child):** Layout `Math -> Linear Algebra` (single child sharing center `(0, 0)`) with edges `Math -> Linear Algebra` and `Linear Algebra -> Math`. Assert `scene.edges.size == 2` (neither dropped!), both `resolveEdgeMarginAnchors` calls return finite `start/control/end`, `start` lies on source's contour and `end` lies near target's contour, and the chosen anchor angle avoids the top badge zone (`anchors.start.y > -Math.radius * 0.75f`).
3. **Review Focus #4 (Angular fan spread including `±π` wraparound):** 3 outgoing edges from `Source` to 3 targets clustered around angle `±π` (`+3.10f`, `-3.12f`, `-3.05f` rad) produce 3 distinct, symmetrically spread `fanOffsets` (all finite, `abs(offset) <= 0.45f`), yielding 3 distinct `anchors.start` positions along `Source`'s margin.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*BlobGraphLayoutEngineTest"`
Expected: FAIL (`EdgeMarginAnchors` / `resolveEdgeMarginAnchors` not defined).

- [ ] **Step 3: Implement `EdgeMarginAnchors`, `buildEdges` coincident-center fix, `intersectRayWithClosedContour`, `resolveEdgeMarginAnchors`, and `computeEdgeFanOffsets`**

- In `buildEdges`: drop only `edge.sourceId == edge.targetId` or missing Blob IDs; when centers coincide (`dist < EDGE_MIN_LENGTH`), still emit `LaidOutEdge` using a deterministic fallback `control` point (actual rendering uses live `resolveEdgeMarginAnchors`).
- In `intersectRayWithClosedContour`: solve exact 2D parametric ray `origin + t * (cos, sin)` (`t > 0`) vs each closed contour segment `P_i -> P_{i+1}` (`u in [0, 1]`), selecting the outermost valid `t` (safe for slightly non-convex breathing contours); fall back to `origin + dir * fallbackRadius` if none found.
- In `resolveEdgeMarginAnchors`: detect nesting via `dist < abs(source.radius - target.radius) + NESTED_MARGIN (4f)`; for nested pairs use `φ = atan2(inner - outer)` (or deterministic `COINCIDENT_NESTED_ANGLE_RAD = 0.35f` when `dist < 1f`) + `fanAngleOffsetRad` to anchor `outer`'s nearest rim to `inner`'s facing rim, pulling the arrowhead end back by `TIP_PULLBACK (2f)` along the segment toward `start`; for separated pairs intersect facing rays `θ + fanAngleOffsetRad` and `θ + π - fanAngleOffsetRad * 0.5f`. Compute `control = computeEdgeControlPoint(start, end)`.
- In `computeEdgeFanOffsets`: group edges by `sourceId`, sort each group's base directions circularly, cluster edges within `FAN_CLUSTER_THRESHOLD_RAD (0.35f)` using circular angular difference `atan2(sin(d), cos(d))`, and assign centered offsets with `FAN_STEP_RAD (0.14f)` clamped to `±0.45f`.

- [ ] **Step 4: Run tests to verify GREEN**

Run: `.\gradlew.bat :shared:jvmTest --tests "*BlobGraphLayoutEngineTest"`
Expected: PASS (0 warnings).

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchify/graph/GraphModels.kt shared/src/commonMain/kotlin/com/sketchify/graph/BlobGraphLayoutEngine.kt shared/src/commonTest/kotlin/com/sketchify/graph/BlobGraphLayoutEngineTest.kt
git commit -m "feat: add live fluid contour margin anchoring and angular fan spread for Graph links"
```

---

### Task 2: Pass-1 Contour Caching, Source-Colored Arrows & Origin Anchor Dots in `BlobGraphScreen`

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/sketchify/graph/BlobGraphScreen.kt`
- Test: `shared/src/commonTest/kotlin/com/sketchify/graph/BlobGraphLayoutEngineTest.kt` *(or a small pure helper test for `resolveEdgeVisualStyle` if extracted)*

**Interfaces:**
- Consumes: `EdgeMarginAnchors`, `resolveEdgeMarginAnchors`, `computeEdgeFanOffsets`, `accentByNoteId` (Plan 4 Task 4).
- Produces: Zero-allocation Pass-1 contour cache (`MutableMap<NoteId, ContourScratchBuffers>`) + updated `drawLinkEdge` rendering margin-anchored source-colored curves, solid origin dots, sharp non-overshooting arrowheads, and source-accent-bordered `linkCount` pills.

- [ ] **Step 1: Write failing test for source-colored edge alpha/stroke helper (optional tiny pure helper)**

Add a concise test verifying `edgeColorAlpha(connectedToHover, connectedToActive, anyHovered)` returns `0.98f` when connected to hovered/active, `0.16f` when dimmed by another hovered Note, and `0.72f` in normal state (preserving the source Blob's RGB accent in all states!).

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :shared:jvmTest --tests "*BlobGraph*"`
Expected: FAIL.

- [ ] **Step 3: Update `BlobGraphScreen.kt`**

- Maintain a hoisted `remember { HashMap<NoteId, ContourScratchBuffers>() }` (plus `var count` field on `ContourScratchBuffers`) pruned to active `scene.blobs` IDs when `scene` changes.
- In Pass 1 (`drawFluidBlob`), populate each Blob's own `ContourScratchBuffers` via `deformFluidBlobInto` and record `buffer.count` so Pass 2 reads the exact on-screen fluid contour with zero extra deformation or allocations.
- Precompute `edgeFanOffsets = remember(scene) { BlobGraphLayoutEngine.computeEdgeFanOffsets(scene.edges, scene.blobs.associateBy { it.id }) }` (or recompute cheaply when `scene` changes).
- In Pass 2 (`drawLinkEdge`):
  - Resolve `anchors = BlobGraphLayoutEngine.resolveEdgeMarginAnchors(source, target, srcBuf.xs, srcBuf.ys, srcBuf.count, dstBuf.xs, dstBuf.ys, dstBuf.count, fanOffset)`.
  - Compute `edgeColor = sourceAccent.copy(alpha = edgeColorAlpha(...))` and `strokeWidth` (`(2.4f / zoom)` hovered/active vs `(1.6f / zoom)` normal, clamped `1.1f..4.0f`).
  - Draw quadratic Bezier shaft stopping cleanly at `shaftEnd` pulled back by `ARROW_LENGTH * 0.65f` along the end tangent (Review Focus #5, guarded when span `<= ARROW_LENGTH`) so rounded caps never poke past the sharp arrowhead tip!
  - Draw solid **origin anchor dot** (`drawCircle(color = edgeColor, radius = (3.0f / zoom).coerceIn(2.2f, 4.5f), center = Offset(anchors.start.x, anchors.start.y))`).
  - Draw filled arrowhead at `anchors.end` aligned with tangent `anchors.end - anchors.control` in `edgeColor`.
  - Draw `linkCount > 1` pill at midpoint `t = 0.5f` with `edgeColor` border and source-tinted/readable text.

- [ ] **Step 4: Run full test suite & compile check**

Run: `.\gradlew.bat :shared:jvmTest :desktopApp:jvmTest :desktopApp:compileKotlinJvm --rerun-tasks --console=plain`
Expected: BUILD SUCCESSFUL, all tests PASS, 0 compiler warnings.

- [ ] **Step 5: Commit**

```powershell
git add shared/src/commonMain/kotlin/com/sketchify/graph/BlobGraphScreen.kt shared/src/commonTest/kotlin/com/sketchify/graph/
git commit -m "feat: anchor Graph link arrows to live fluid Blob margins in source Blob accent color"
```
