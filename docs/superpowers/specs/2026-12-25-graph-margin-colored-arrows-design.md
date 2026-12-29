# Sketchify — Margin-Anchored, Source-Colored Graph Arrows (Intermediate Design)

**Date:** 2026-12-25
**Status:** Approved
**Branch:** `feat/plan-4-blob-graph`
**Parent Spec:** [2026-12-25-sketchify-design.md](./2026-12-25-sketchify-design.md) · [ADR-0002](../../adr/0002-euler-blob-graph-visualization.md)

---

## 1. Problem & Root Cause

In Plan 4's Graph renderer:
1. `BlobGraphLayoutEngine.buildEdges` stored `start = source.center`, `end = target.center`, and dropped edges where `dist(source.center, target.center) < EDGE_MIN_LENGTH` (silently hiding 1-child parent ↔ child links).
2. `BlobGraphScreen.drawLinkEdge` drew every curve starting at `source.center`, only trimming the arrowhead tip to `target.radius` on separated Blobs. When a parent **Blob** enclosed nested child **Blobs**, arrows originating from the parent visibly shot out from inside its children, creating a false visual impression of which **Note** owned the link.
3. `BlobGraphScreen.drawLinkEdge` colored edges neutral grey (`Overlay1`) / generic `Lavender` / `Blue` instead of the source **Blob**'s Catppuccin Mocha accent color.

---

## 2. Goals & Non-Goals

- **Goals:**
  - Anchor every **Link** arrow tail directly on the **source Blob's live undulating contour margin** and every arrowhead tip cleanly on the **target Blob's live undulating contour margin** (staying glued to the 60 fps fluid membranes with zero floating gaps).
  - Support all spatial configurations cleanly: separated Blobs, adjacent siblings, and **nested Blobs** (parent → child and child → parent, including coincident-center 1-child chains).
  - Spread multiple outgoing edges leaving the same **Blob** in a similar direction by a subtle angular fan offset so tails and origin dots don't stack.
  - Color every arrow (shaft, arrowhead, origin anchor dot, and `linkCount` pill border) with its **source Blob's Catppuccin Mocha accent color** across normal (`alpha = 0.72f`), hovered/active (`alpha = 0.98f`, thicker stroke), and dimmed (`alpha = 0.16f`) states.
  - Render a small solid **origin anchor dot** (`~3 dp` radius) right on the source **Blob**'s margin so edge ownership is unambiguous at a glance.
- **Non-Goals:**
  - Manual user dragging of arrow attachment points along a Blob's rim.
  - Routing edges around intermediate unrelated Blobs (obstacle-avoidance splines).

---

## 3. Approaches Considered

| Approach | Summary | Trade-offs | Verdict |
|---|---|---|---|
| **A. Exact ray-vs-deformed-contour intersection on cached Pass-1 contour buffers** | Reuse each Blob's deformed `(xs, ys)` contour already computed in Pass 1 (`deformFluidBlobInto`) in reusable per-Blob scratch buffers; intersect directed rays directly against the live closed contour polygon for both `start` and `end`. | Zero floating gaps as Blobs breathe, zero extra fluid-deformation passes, handles nested/coincident Blobs cleanly, 100% pure-Kotlin unit-testable; tiny fixed scratch memory (~512 B per visible Blob). | **Chosen** |
| **B. Static circle-radius trim (`source.radius` / `target.radius`)** | Trim curve endpoints mathematically using each Blob's bounding circle radius. | Leaves visible floating gaps or overshoots because organic container contours hug children inside `radius` and breathe ±`8f` dynamically. | Rejected |

---

## 4. Design Details

### 4.1 Pure Margin-Anchoring Geometry (`BlobGraphLayoutEngine`)
- Keep `BlobGraphLayoutEngine.buildEdges` emitting edges even when `source` and `target` share the same center (1-child nested parent ↔ child!), only skipping `edge.sourceId == edge.targetId` or missing Blob IDs.
- Add pure, zero-allocation-friendly helpers in `BlobGraphLayoutEngine`:
  - `fun intersectRayWithClosedContour(origin: Point2D, angleRad: Float, xs: FloatArray, ys: FloatArray, count: Int, fallbackRadius: Float): Point2D` — finds exact ray-segment intersection with the closed deformed contour polygon (falls back to `origin + (cos, sin) * fallbackRadius` if degenerate).
  - `data class EdgeMarginAnchors(val start: Point2D, val control: Point2D, val end: Point2D)`
  - `fun resolveEdgeMarginAnchors(source: LaidOutBlob, target: LaidOutBlob, sourceXs: FloatArray, sourceYs: FloatArray, sourceCount: Int, targetXs: FloatArray, targetYs: FloatArray, targetCount: Int, fanAngleOffsetRad: Float = 0f): EdgeMarginAnchors`:
    - **Separated Blobs** (`dist >= abs(source.radius - target.radius) + NESTED_MARGIN` or neither encloses the other):
      - Base angle `θ = atan2(target.center.y - source.center.y, target.center.x - source.center.x)`.
      - `start` = ray from `source.center` at `θ + fanAngleOffsetRad` intersected with `source`'s live contour.
      - `end` = ray from `target.center` at `θ + π - fanAngleOffsetRad * 0.5f` intersected with `target`'s live contour (pulled back by `2f` logical units so the arrowhead tip touches the border cleanly without stabbing inside).
    - **Nested Blobs (Parent encloses Child, or Child encloses Parent):**
      - Let `outer` = larger radius Blob, `inner` = smaller radius Blob.
      - Direction `φ` = `atan2(inner.center.y - outer.center.y, inner.center.x - outer.center.x)` when centers differ by `>= 1f`, OR a deterministic non-top angle (`0.35f` rad ≈ +20° right-downward, safely away from the top title badge & bottom leaf label) when centers coincide!
      - Apply `fanAngleOffsetRad` to `φ`:
        - `outerRim` = ray from `outer.center` at `φ + fanAngleOffsetRad` intersected with `outer`'s live contour (the **nearest** rim of the outer Blob to the inner Blob!).
        - `innerRim` = ray from `inner.center` at `φ + fanAngleOffsetRad` intersected with `inner`'s live contour (facing directly toward `outerRim`!).
      - If `source === outer` (parent → child): `start = outerRim`, `end = innerRim`.
      - If `source === inner` (child → parent): `start = innerRim`, `end = outerRim`.
    - `control` = `computeEdgeControlPoint(start, end)` (gentle perpendicular bow using the actual margin-to-margin span, so short nested edges curve proportionally instead of wildly!).
- Fan-spread calculation (`computeEdgeFanOffsets(edges, blobsById)`): when multiple edges leave the same `sourceId` within a narrow angular sector (e.g., `< 0.35 rad`), distribute small symmetric offsets (e.g., `±0.14 rad` step, capped at `±0.45 rad`) so origin dots and shafts stay cleanly separated along the rim.

### 4.2 Source-Colored Rendering & Origin Dot (`BlobGraphScreen`)
- In Pass 1 (`drawFluidBlob`), store each Blob's deformed contour into reusable per-Blob `ContourScratchBuffers` keyed by `NoteId` (zero per-frame allocations) so Pass 2 (`drawLinkEdge`) reads the exact live contours already drawn on screen.
- In Pass 2 (`drawLinkEdge`):
  - Resolve `EdgeMarginAnchors` using `source` and `target`'s live deformed contours + precomputed `fanAngleOffsetRad`.
  - Use `sourceAccent = accentByNoteId[edge.sourceId] ?: CatppuccinMocha.Mauve`:
    - Connected to hovered/active Note: `sourceAccent.copy(alpha = 0.98f)`, thicker stroke (`2.4f / zoom`)
    - Unrelated while hovering another Note: `sourceAccent.copy(alpha = 0.16f)`, normal stroke (`1.5f / zoom`)
    - Normal state: `sourceAccent.copy(alpha = 0.72f)`, normal stroke (`1.6f / zoom`)
  - Draw quadratic Bezier curve from `anchors.start` → `anchors.control` → `anchors.end` (stopping shaft slightly before arrowhead base so rounded stroke cap never pokes past the sharp arrowhead tip!).
  - Draw solid **origin anchor dot** (`radius = (3.0f / zoom).coerceIn(2.2f, 4.5f)`) at `anchors.start` in `sourceAccent` (alpha matching edge), giving instant visual attribution to the owning Blob's margin.
  - Draw filled arrowhead at `anchors.end` aligned with the exact Bezier end tangent `anchors.end - anchors.control`, and `linkCount > 1` pill at `t = 0.5f` with `edgeColor` border.

---

## 5. Verification Plan (TDD / Feedback Loop)
1. **Unit tests in `BlobGraphLayoutEngineTest`:**
   - Separated Blobs: `anchors.start` lies on `source`'s deformed contour (distance to contour `< 1e-2f`, NOT at `source.center`), `anchors.end` lies on `target`'s deformed contour, and tracks contour movement across different `timeSec` values.
   - Nested parent → child & child → parent (including coincident 1-child centers!): `buildEdges` retains the edge (no longer dropped!), `anchors.start` lies strictly on `source`'s contour, `anchors.end` lies strictly on `target`'s contour, and `start` is NEVER inside a child when `source` is the parent.
   - Multi-edge fan spread: 3 outgoing edges from one Blob toward close targets receive distinct non-overlapping `start` points along `source`'s margin.
2. **Full Gradle check + visual verification in `:desktopApp:run`** on `feat/plan-4-blob-graph` before merging Plan 4 to `main`.
