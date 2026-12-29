package com.sketchify.graph

import com.sketchify.domain.model.NoteId
import com.sketchify.ink.geometry.RectF
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GraphHitTesterTest {

    private companion object {
        const val EPS = 1e-3f
    }

    private fun leaf(
        id: String,
        title: String = id,
        depth: Int = 0,
        isCollapsed: Boolean = false,
        hiddenChildCount: Int = 0,
    ): LayoutTreeNode = LayoutTreeNode(
        id = NoteId(id),
        title = title,
        depth = depth,
        isCollapsed = isCollapsed,
        hiddenChildCount = hiddenChildCount,
        children = emptyList(),
    )

    private fun container(
        id: String,
        title: String = id,
        depth: Int = 0,
        children: List<LayoutTreeNode>,
    ): LayoutTreeNode = LayoutTreeNode(
        id = NoteId(id),
        title = title,
        depth = depth,
        isCollapsed = false,
        hiddenChildCount = 0,
        children = children,
    )

    private fun RectF.center(): Point2D = Point2D((left + right) * 0.5f, (top + bottom) * 0.5f)

    private fun assertFiniteCamera(camera: GraphCamera) {
        assertTrue(camera.panX.isFinite(), "Expected finite panX, got ${camera.panX}")
        assertTrue(camera.panY.isFinite(), "Expected finite panY, got ${camera.panY}")
        assertTrue(camera.zoom.isFinite(), "Expected finite zoom, got ${camera.zoom}")
    }

    @Test
    fun tappingChildLeafInsideParentBlobReturnsChildOpenNote() {
        val tree = container(
            id = "parent",
            title = "Parent Topic",
            depth = 0,
            children = listOf(
                leaf("child-a", "Child A", depth = 1),
                leaf("child-b", "Child B", depth = 1),
            ),
        )
        val scene = BlobGraphLayoutEngine.layout(roots = listOf(tree), edges = emptyList())
        val childA = scene.blobs.first { it.id == NoteId("child-a") }

        val hit = GraphHitTester.hitTest(scene, childA.center)

        assertEquals(GraphHit.OpenNote(NoteId("child-a")), hit)
        assertEquals(NoteId("child-a"), GraphHitTester.hitTestNodeForHover(scene, childA.center))
    }

    @Test
    fun deepestNestedBlobWinsAcrossThreeLevels() {
        val tree = container(
            id = "root",
            title = "Root",
            depth = 0,
            children = listOf(
                container(
                    id = "mid",
                    title = "Middle",
                    depth = 1,
                    children = listOf(
                        leaf("deep", "Deep Leaf", depth = 2),
                    ),
                ),
            ),
        )
        val scene = BlobGraphLayoutEngine.layout(roots = listOf(tree), edges = emptyList())
        val root = scene.blobs.first { it.id == NoteId("root") }
        val mid = scene.blobs.first { it.id == NoteId("mid") }
        val deep = scene.blobs.first { it.id == NoteId("deep") }

        assertEquals(GraphHit.OpenNote(NoteId("deep")), GraphHitTester.hitTest(scene, deep.center))

        val midRimInterior = Point2D(mid.center.x + mid.radius - 4f, mid.center.y)
        assertEquals(GraphHit.OpenNote(NoteId("mid")), GraphHitTester.hitTest(scene, midRimInterior))

        val rootRimInterior = Point2D(root.center.x + root.radius - 4f, root.center.y)
        assertEquals(GraphHit.OpenNote(NoteId("root")), GraphHitTester.hitTest(scene, rootRimInterior))
    }

    @Test
    fun parentBlobTitleBadgeOpensNoteAndCollapsePillTogglesCollapse() {
        val tree = container(
            id = "parent",
            title = "Architecture",
            depth = 0,
            children = listOf(leaf("child", "Details", depth = 1)),
        )
        val scene = BlobGraphLayoutEngine.layout(roots = listOf(tree), edges = emptyList())
        val parent = scene.blobs.first { it.id == NoteId("parent") }

        assertTrue(GraphHitTester.hasCollapseControl(parent))
        val titleRect = GraphHitTester.titleBadgeRect(parent)
        val collapseRect = assertNotNull(GraphHitTester.collapseBadgeRect(parent))

        assertFalse(
            titleRect.intersects(collapseRect),
            "Title badge $titleRect and collapse badge $collapseRect must not overlap",
        )

        assertEquals(
            GraphHit.OpenNote(NoteId("parent")),
            GraphHitTester.hitTest(scene, titleRect.center()),
        )
        assertEquals(
            GraphHit.ToggleCollapse(NoteId("parent")),
            GraphHitTester.hitTest(scene, collapseRect.center()),
        )
        assertEquals(
            NoteId("parent"),
            GraphHitTester.hitTestNodeForHover(scene, collapseRect.center()),
        )
    }

    @Test
    fun collapsedBlobHasCollapseControlAndNormalLeafDoesNot() {
        val collapsedRoot = leaf(
            id = "collapsed",
            title = "Collapsed Group",
            depth = 0,
            isCollapsed = true,
            hiddenChildCount = 3,
        )
        val plainLeaf = leaf(id = "plain", title = "Plain Note", depth = 0)
        val scene = BlobGraphLayoutEngine.layout(
            roots = listOf(collapsedRoot, plainLeaf),
            edges = emptyList(),
        )
        val collapsedBlob = scene.blobs.first { it.id == NoteId("collapsed") }
        val plainBlob = scene.blobs.first { it.id == NoteId("plain") }

        assertTrue(GraphHitTester.hasCollapseControl(collapsedBlob))
        val collapseRect = assertNotNull(GraphHitTester.collapseBadgeRect(collapsedBlob))
        assertEquals(
            GraphHit.ToggleCollapse(NoteId("collapsed")),
            GraphHitTester.hitTest(scene, collapseRect.center()),
        )
        assertEquals(
            GraphHit.OpenNote(NoteId("collapsed")),
            GraphHitTester.hitTest(scene, GraphHitTester.titleBadgeRect(collapsedBlob).center()),
        )

        assertFalse(GraphHitTester.hasCollapseControl(plainBlob))
        assertNull(GraphHitTester.collapseBadgeRect(plainBlob))
        assertEquals(
            GraphHit.OpenNote(NoteId("plain")),
            GraphHitTester.hitTest(scene, GraphHitTester.titleBadgeRect(plainBlob).center()),
        )
    }

    @Test
    fun tappingOutsideAllBlobsReturnsNone() {
        val scene = BlobGraphLayoutEngine.layout(
            roots = listOf(leaf("solo", "Solo")),
            edges = emptyList(),
        )
        val farAway = Point2D(scene.bounds.right + 500f, scene.bounds.bottom + 500f)

        assertEquals(GraphHit.None, GraphHitTester.hitTest(scene, farAway))
        assertNull(GraphHitTester.hitTestNodeForHover(scene, farAway))
    }

    @Test
    fun fitCameraOnEmptySceneAndInvalidViewportReturnsDefaultFiniteCamera() {
        val emptyScene = BlobGraphLayoutEngine.layout(roots = emptyList(), edges = emptyList())
        val defaultCam = GraphCamera(0f, 0f, 1f)

        val emptyResult = GraphHitTester.fitCamera(emptyScene, viewportWidth = 1280f, viewportHeight = 720f)
        assertFiniteCamera(emptyResult)
        assertEquals(defaultCam, emptyResult)

        val populatedScene = BlobGraphLayoutEngine.layout(
            roots = listOf(leaf("n1", "One")),
            edges = emptyList(),
        )
        assertEquals(defaultCam, GraphHitTester.fitCamera(populatedScene, viewportWidth = 0f, viewportHeight = 720f))
        assertEquals(defaultCam, GraphHitTester.fitCamera(populatedScene, viewportWidth = 1280f, viewportHeight = -10f))
        assertEquals(defaultCam, GraphHitTester.fitCamera(populatedScene, viewportWidth = Float.NaN, viewportHeight = 720f))
    }

    @Test
    fun fitCameraCentersPopulatedSceneAndClampsZoom() {
        val scene = BlobGraphLayoutEngine.layout(
            roots = listOf(
                container(
                    id = "p1",
                    title = "Project Alpha",
                    depth = 0,
                    children = listOf(
                        leaf("c1", "Note 1", depth = 1),
                        leaf("c2", "Note 2", depth = 1),
                    ),
                ),
            ),
            edges = emptyList(),
        )

        val cam = GraphHitTester.fitCamera(scene, viewportWidth = 1000f, viewportHeight = 800f)
        assertFiniteCamera(cam)
        assertTrue(cam.zoom in GraphHitTester.MIN_ZOOM..GraphHitTester.MAX_ZOOM)

        // All blob centers must land inside the viewport
        for (blob in scene.blobs) {
            val screen = GraphHitTester.worldToScreen(blob.center, cam, 1000f, 800f)
            assertTrue(screen.x in 0f..1000f, "Expected screen.x in viewport, got ${screen.x}")
            assertTrue(screen.y in 0f..800f, "Expected screen.y in viewport, got ${screen.y}")
        }

        // Tiny viewport -> clamps to MIN_ZOOM
        val hugeScene = GraphScene(
            blobs = listOf(
                LaidOutBlob(
                    id = NoteId("huge"),
                    title = "Huge",
                    depth = 0,
                    center = Point2D(0f, 0f),
                    radius = 10_000f,
                    isContainer = false,
                    isCollapsed = false,
                    hiddenChildCount = 0,
                    contour = emptyList(),
                ),
            ),
            edges = emptyList(),
            bounds = RectF(-10_000f, -10_000f, 10_000f, 10_000f),
        )
        val minClamped = GraphHitTester.fitCamera(hugeScene, viewportWidth = 400f, viewportHeight = 400f)
        assertFiniteCamera(minClamped)
        assertEquals(GraphHitTester.MIN_ZOOM, minClamped.zoom, EPS)

        // Huge viewport on single small leaf -> clamps to MAX_ZOOM
        val maxClamped = GraphHitTester.fitCamera(
            BlobGraphLayoutEngine.layout(roots = listOf(leaf("tiny", "T")), edges = emptyList()),
            viewportWidth = 8000f,
            viewportHeight = 8000f,
        )
        assertFiniteCamera(maxClamped)
        assertEquals(GraphHitTester.MAX_ZOOM, maxClamped.zoom, EPS)
    }

    @Test
    fun screenToWorldAndWorldToScreenRoundTripAndZoomAtPreservesAnchor() {
        val viewportW = 1280f
        val viewportH = 720f
        val camera = GraphCamera(panX = 145f, panY = -82f, zoom = 1.4f)
        val worldPt = Point2D(64.5f, -112.25f)

        val screenPt = GraphHitTester.worldToScreen(worldPt, camera, viewportW, viewportH)
        val roundTripped = GraphHitTester.screenToWorld(screenPt, camera, viewportW, viewportH)
        assertEquals(worldPt.x, roundTripped.x, EPS)
        assertEquals(worldPt.y, roundTripped.y, EPS)

        val anchor = Point2D(910f, 240f)
        val worldBefore = GraphHitTester.screenToWorld(anchor, camera, viewportW, viewportH)

        val zoomedIn = GraphHitTester.zoomAt(camera, anchor, viewportW, viewportH, zoomFactor = 1.5f)
        assertFiniteCamera(zoomedIn)
        assertEquals((camera.zoom * 1.5f).coerceIn(GraphHitTester.MIN_ZOOM, GraphHitTester.MAX_ZOOM), zoomedIn.zoom, EPS)
        val worldAfterIn = GraphHitTester.screenToWorld(anchor, zoomedIn, viewportW, viewportH)
        assertEquals(worldBefore.x, worldAfterIn.x, EPS)
        assertEquals(worldBefore.y, worldAfterIn.y, EPS)

        // Extreme zoom-in clamps at MAX_ZOOM and still preserves anchor
        val clampedHigh = GraphHitTester.zoomAt(camera, anchor, viewportW, viewportH, zoomFactor = 100f)
        assertEquals(GraphHitTester.MAX_ZOOM, clampedHigh.zoom, EPS)
        val worldAfterMax = GraphHitTester.screenToWorld(anchor, clampedHigh, viewportW, viewportH)
        assertEquals(worldBefore.x, worldAfterMax.x, EPS)
        assertEquals(worldBefore.y, worldAfterMax.y, EPS)

        // Extreme zoom-out clamps at MIN_ZOOM and still preserves anchor
        val clampedLow = GraphHitTester.zoomAt(camera, anchor, viewportW, viewportH, zoomFactor = 0.001f)
        assertEquals(GraphHitTester.MIN_ZOOM, clampedLow.zoom, EPS)
        val worldAfterMin = GraphHitTester.screenToWorld(anchor, clampedLow, viewportW, viewportH)
        assertEquals(worldBefore.x, worldAfterMin.x, EPS)
        assertEquals(worldBefore.y, worldAfterMin.y, EPS)
    }

    @Test
    fun fitCameraWithTopPaddingKeepsTopmostBadgeBelowTopBar() {
        val scene = BlobGraphLayoutEngine.layout(
            roots = listOf(
                container(
                    id = "root",
                    title = "Linear Algebra",
                    depth = 0,
                    children = listOf(
                        leaf("c1", "Eigenvalues", depth = 1),
                        leaf("c2", "Spectral Theorem", depth = 1),
                    ),
                ),
            ),
            edges = emptyList(),
        )

        val viewportW = 1000f
        val viewportH = 700f
        val topPadding = 88f
        val cam = GraphHitTester.fitCamera(
            scene = scene,
            viewportWidth = viewportW,
            viewportHeight = viewportH,
            topPaddingPx = topPadding,
        )
        assertFiniteCamera(cam)

        var topmostWorldY = Float.POSITIVE_INFINITY
        var bottommostWorldY = Float.NEGATIVE_INFINITY
        for (blob in scene.blobs) {
            val titleRect = GraphHitTester.titleBadgeRect(blob)
            topmostWorldY = minOf(topmostWorldY, titleRect.top, blob.center.y - blob.radius)
            bottommostWorldY = maxOf(bottommostWorldY, titleRect.bottom, blob.center.y + blob.radius)
            GraphHitTester.collapseBadgeRect(blob)?.let { collapseRect ->
                topmostWorldY = minOf(topmostWorldY, collapseRect.top)
                bottommostWorldY = maxOf(bottommostWorldY, collapseRect.bottom)
            }
        }

        val topmostScreenY = GraphHitTester.worldToScreen(Point2D(0f, topmostWorldY), cam, viewportW, viewportH).y
        val bottommostScreenY = GraphHitTester.worldToScreen(Point2D(0f, bottommostWorldY), cam, viewportW, viewportH).y

        assertTrue(
            topmostScreenY >= topPadding - EPS,
            "Expected topmost badge screen Y >= $topPadding, got $topmostScreenY",
        )
        assertTrue(
            bottommostScreenY <= viewportH - GraphHitTester.DEFAULT_FIT_PADDING_PX + EPS,
            "Expected bottommost badge screen Y <= ${viewportH - GraphHitTester.DEFAULT_FIT_PADDING_PX}, got $bottommostScreenY",
        )
    }

    @Test
    fun titleBadgeWidthMatchesUntitledForBlankTitleAndRespectsMaxWidth() {
        val blankScene = BlobGraphLayoutEngine.layout(
            roots = listOf(leaf("b", "   ")),
            edges = emptyList(),
        )
        val untitledScene = BlobGraphLayoutEngine.layout(
            roots = listOf(leaf("u", "Untitled")),
            edges = emptyList(),
        )
        val longScene = BlobGraphLayoutEngine.layout(
            roots = listOf(leaf("l", "An Exceptionally Long Note Title That Should Be Capped")),
            edges = emptyList(),
        )

        val blankRect = GraphHitTester.titleBadgeRect(blankScene.blobs.single())
        val untitledRect = GraphHitTester.titleBadgeRect(untitledScene.blobs.single())
        val longRect = GraphHitTester.titleBadgeRect(longScene.blobs.single())

        assertEquals(untitledRect.right - untitledRect.left, blankRect.right - blankRect.left, EPS)
        assertTrue(
            longRect.right - longRect.left <= 124f + EPS,
            "Expected title badge width <= 124f, got ${longRect.right - longRect.left}",
        )
    }
}
