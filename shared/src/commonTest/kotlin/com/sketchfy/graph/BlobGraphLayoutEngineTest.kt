package com.sketchfy.graph

import com.sketchfy.domain.model.NoteId
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BlobGraphLayoutEngineTest {

    private companion object {
        const val EPS = 1e-3f
    }

    private fun leaf(id: String, title: String = id, depth: Int = 0): LayoutTreeNode =
        LayoutTreeNode(
            id = NoteId(id),
            title = title,
            depth = depth,
            isCollapsed = false,
            hiddenChildCount = 0,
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

    private fun dist(a: Point2D, b: Point2D): Float = hypot(b.x - a.x, b.y - a.y)

    private fun assertFinitePoint(p: Point2D) {
        assertTrue(p.x.isFinite(), "Expected finite x, got ${p.x}")
        assertTrue(p.y.isFinite(), "Expected finite y, got ${p.y}")
    }

    @Test
    fun emptyRootsReturnsEmptySceneWithFiniteBounds() {
        val scene = BlobGraphLayoutEngine.layout(roots = emptyList(), edges = emptyList())

        assertTrue(scene.blobs.isEmpty())
        assertTrue(scene.edges.isEmpty())
        assertTrue(scene.bounds.left.isFinite())
        assertTrue(scene.bounds.top.isFinite())
        assertTrue(scene.bounds.right.isFinite())
        assertTrue(scene.bounds.bottom.isFinite())
    }

    @Test
    fun singleRootIsCenteredAtOriginWithFinitePositiveRadius() {
        val root = leaf("solo", "Solo Note", depth = 0)
        val scene = BlobGraphLayoutEngine.layout(roots = listOf(root), edges = emptyList())

        assertEquals(1, scene.blobs.size)
        val blob = scene.blobs.single()
        assertEquals(NoteId("solo"), blob.id)
        assertEquals(0f, blob.center.x, EPS)
        assertEquals(0f, blob.center.y, EPS)
        assertTrue(blob.radius.isFinite() && blob.radius > 0f)
        assertFalse(blob.isContainer)
        assertTrue(blob.contour.size >= 16)
        blob.contour.forEach(::assertFinitePoint)
    }

    @Test
    fun disconnectedLinkFreeMultiRootGraphHasFiniteNonOverlappingBlobs() {
        val roots = listOf(
            leaf("n1", "Alpha"),
            leaf("n2", "Beta"),
            leaf("n3", "Gamma"),
            leaf("n4", "Delta"),
        )
        val scene = BlobGraphLayoutEngine.layout(roots = roots, edges = emptyList())

        assertEquals(4, scene.blobs.size)
        assertTrue(scene.edges.isEmpty())
        for (blob in scene.blobs) {
            assertFinitePoint(blob.center)
            assertTrue(blob.radius.isFinite() && blob.radius > 0f)
        }
        for (i in scene.blobs.indices) {
            for (j in i + 1 until scene.blobs.size) {
                val a = scene.blobs[i]
                val b = scene.blobs[j]
                val minRequired = a.radius + b.radius + 2f * BlobGraphLayoutEngine.MAX_FLUID_AMPLITUDE - EPS
                assertTrue(
                    dist(a.center, b.center) >= minRequired,
                    "Expected roots ${a.id} and ${b.id} to be separated by >= $minRequired, got ${dist(a.center, b.center)}",
                )
            }
        }
    }

    @Test
    fun fourLevelHierarchyAndSiblingRootEnforceContainmentSeparationAndFluidDeformation() {
        val spectral = leaf("spectral", "Spectral Theorem", depth = 3)
        val eigenvalues = container("eigenvalues", "Eigenvalues", depth = 2, children = listOf(spectral))
        val linearAlgebra = container("linear-algebra", "Linear Algebra", depth = 1, children = listOf(eigenvalues))
        val math = container("math", "Math", depth = 0, children = listOf(linearAlgebra))

        val integrals = leaf("integrals", "Integrals", depth = 1)
        val calculus = container("calculus", "Calculus", depth = 0, children = listOf(integrals))

        val scene = BlobGraphLayoutEngine.layout(
            roots = listOf(math, calculus),
            edges = listOf(
                ProjectedEdge(NoteId("spectral"), NoteId("integrals"), linkCount = 2),
            ),
        )

        val byId = scene.blobs.associateBy { it.id }
        assertEquals(6, byId.size)

        val parentChildPairs = listOf(
            "math" to "linear-algebra",
            "linear-algebra" to "eigenvalues",
            "eigenvalues" to "spectral",
            "calculus" to "integrals",
        )

        for ((parentKey, childKey) in parentChildPairs) {
            val parent = assertNotNull(byId[NoteId(parentKey)])
            val child = assertNotNull(byId[NoteId(childKey)])
            assertTrue(parent.isContainer, "Expected $parentKey to be a container")
            val requiredReach = dist(parent.center, child.center) + child.radius
            val maxAllowed = parent.radius - BlobGraphLayoutEngine.BLOB_PADDING + EPS
            assertTrue(
                requiredReach <= maxAllowed,
                "Child $childKey exceeds parent $parentKey padded bound: $requiredReach > $maxAllowed",
            )
        }

        val mathBlob = assertNotNull(byId[NoteId("math")])
        val calculusBlob = assertNotNull(byId[NoteId("calculus")])
        val rootDistance = dist(mathBlob.center, calculusBlob.center)
        val minRootDistance = mathBlob.radius + calculusBlob.radius + 2f * BlobGraphLayoutEngine.MAX_FLUID_AMPLITUDE - EPS
        assertTrue(
            rootDistance >= minRootDistance,
            "Sibling roots Math and Calculus too close: $rootDistance < $minRootDistance",
        )

        val childrenByParent = mapOf(
            NoteId("math") to listOf(assertNotNull(byId[NoteId("linear-algebra")])),
            NoteId("linear-algebra") to listOf(assertNotNull(byId[NoteId("eigenvalues")])),
            NoteId("eigenvalues") to listOf(assertNotNull(byId[NoteId("spectral")])),
            NoteId("calculus") to listOf(assertNotNull(byId[NoteId("integrals")])),
        )

        val phases = listOf(0f, 1.25f, 3.7f, 9.1f)
        for ((parentId, directChildren) in childrenByParent) {
            val blob = assertNotNull(byId[parentId])
            assertTrue(blob.contour.size >= 16, "Container ${blob.id} contour too small: ${blob.contour.size}")
            blob.contour.forEach(::assertFinitePoint)

            val deformedContours = phases.map { t -> BlobGraphLayoutEngine.deformFluidBlob(blob, t) }

            // Ensure contours genuinely move across sampled phases
            for (i in deformedContours.indices) {
                for (j in i + 1 until deformedContours.size) {
                    val maxDelta = deformedContours[i].zip(deformedContours[j]).maxOf { (p, q) -> dist(p, q) }
                    assertTrue(
                        maxDelta > 0.05f,
                        "Expected fluid contour of ${blob.id} to move between phases ${phases[i]} and ${phases[j]}",
                    )
                }
            }

            // Ensure every deformed point stays strictly outside child circles and within blob.radius
            for ((phaseIdx, contour) in deformedContours.withIndex()) {
                assertEquals(blob.contour.size, contour.size)
                for (pt in contour) {
                    assertFinitePoint(pt)
                    val fromCenter = dist(blob.center, pt)
                    assertTrue(
                        fromCenter <= blob.radius + EPS,
                        "Deformed point of ${blob.id} at t=${phases[phaseIdx]} crossed blob radius: $fromCenter > ${blob.radius}",
                    )
                    for (child in directChildren) {
                        val fromChild = dist(child.center, pt)
                        assertTrue(
                            fromChild > child.radius,
                            "Deformed point of ${blob.id} at t=${phases[phaseIdx]} encroached on child ${child.id}: $fromChild <= ${child.radius}",
                        )
                    }
                }
            }
        }

        // Verify sibling roots' deformed contours never collide at any sampled phase
        for (t in phases) {
            val mathPoints = BlobGraphLayoutEngine.deformFluidBlob(mathBlob, t)
            val calcPoints = BlobGraphLayoutEngine.deformFluidBlob(calculusBlob, t)
            for (p in mathPoints) {
                assertTrue(
                    dist(p, calculusBlob.center) > calculusBlob.radius,
                    "Math deformed contour entered Calculus radius at t=$t",
                )
            }
            for (q in calcPoints) {
                assertTrue(
                    dist(q, mathBlob.center) > mathBlob.radius,
                    "Calculus deformed contour entered Math radius at t=$t",
                )
            }
        }
    }

    @Test
    fun generatesValidCurvedEdgesAndSkipsMissingOrSelfEndpoints() {
        val roots = listOf(leaf("a", "A"), leaf("b", "B"))
        val edges = listOf(
            ProjectedEdge(NoteId("a"), NoteId("b"), linkCount = 3),
            ProjectedEdge(NoteId("a"), NoteId("a"), linkCount = 1),
            ProjectedEdge(NoteId("a"), NoteId("missing"), linkCount = 1),
            ProjectedEdge(NoteId("missing"), NoteId("b"), linkCount = 1),
        )

        val scene = BlobGraphLayoutEngine.layout(roots = roots, edges = edges)

        assertEquals(1, scene.edges.size)
        val edge = scene.edges.single()
        assertEquals(NoteId("a"), edge.sourceId)
        assertEquals(NoteId("b"), edge.targetId)
        assertEquals(3, edge.linkCount)
        assertFinitePoint(edge.start)
        assertFinitePoint(edge.control)
        assertFinitePoint(edge.end)

        // Control point should be offset from the straight midpoint so the edge is genuinely curved
        val midpoint = Point2D((edge.start.x + edge.end.x) * 0.5f, (edge.start.y + edge.end.y) * 0.5f)
        assertTrue(dist(edge.control, midpoint) > 1f, "Expected curved Bezier control point offset from midpoint")
        assertNotEquals(edge.start, edge.end)
    }

    @Test
    fun deformFluidBlobHandlesNonFiniteInputsSafely() {
        val root = container("parent", "Parent", depth = 0, children = listOf(leaf("child", "Child", depth = 1)))
        val scene = BlobGraphLayoutEngine.layout(roots = listOf(root), edges = emptyList())
        val parentBlob = scene.blobs.first { it.id == NoteId("parent") }

        val nanTime = BlobGraphLayoutEngine.deformFluidBlob(parentBlob, Float.NaN)
        val infTime = BlobGraphLayoutEngine.deformFluidBlob(parentBlob, Float.POSITIVE_INFINITY)
        val nanAmp = BlobGraphLayoutEngine.deformFluidBlob(parentBlob, 1.5f, Float.NaN)
        val zeroAmp = BlobGraphLayoutEngine.deformFluidBlob(parentBlob, 1.5f, 0f)

        nanTime.forEach(::assertFinitePoint)
        infTime.forEach(::assertFinitePoint)
        nanAmp.forEach(::assertFinitePoint)
        assertEquals(parentBlob.contour, zeroAmp)
        assertEquals(parentBlob.contour, nanAmp)
    }

    @Test
    fun multiChildContainerPacksSiblingsWithoutOverlapInsideFluidContour() {
        val children = listOf(
            leaf("c1", "Topic 1", depth = 1),
            leaf("c2", "Topic 2", depth = 1),
            leaf("c3", "Topic 3", depth = 1),
            leaf("c4", "Topic 4", depth = 1),
        )
        val root = container("hub", "Hub", depth = 0, children = children)
        val scene = BlobGraphLayoutEngine.layout(roots = listOf(root), edges = emptyList())
        val byId = scene.blobs.associateBy { it.id }

        val hub = assertNotNull(byId[NoteId("hub")])
        val childBlobs = children.map { assertNotNull(byId[it.id]) }

        // Pairwise child separation
        for (i in childBlobs.indices) {
            for (j in i + 1 until childBlobs.size) {
                val a = childBlobs[i]
                val b = childBlobs[j]
                val minGap = a.radius + b.radius + BlobGraphLayoutEngine.SIBLING_GAP - EPS
                assertTrue(
                    dist(a.center, b.center) >= minGap,
                    "Sibling children ${a.id} and ${b.id} overlap: ${dist(a.center, b.center)} < $minGap",
                )
            }
        }

        // Containment & fluid deformation clearance across all 4 children
        for (t in listOf(0f, 1.25f, 3.7f, 9.1f)) {
            val deformed = BlobGraphLayoutEngine.deformFluidBlob(hub, t)
            for (pt in deformed) {
                assertTrue(dist(hub.center, pt) <= hub.radius + EPS)
                for (child in childBlobs) {
                    assertTrue(dist(child.center, pt) > child.radius)
                }
            }
        }
    }
}
