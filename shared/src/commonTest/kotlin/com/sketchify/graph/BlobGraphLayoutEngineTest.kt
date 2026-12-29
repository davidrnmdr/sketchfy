package com.sketchify.graph

import com.sketchify.domain.model.NoteId
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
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

    private fun leaf(
        id: String,
        title: String = id,
        depth: Int = 0,
        isCollapsed: Boolean = false,
        hiddenChildCount: Int = 0,
    ): LayoutTreeNode =
        LayoutTreeNode(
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

    @Test
    fun adjacentSiblingLeavesAndCollapsedBlobsHaveNonOverlappingBadges() {
        val leafA = leaf("la", "Linear Algebra", depth = 1)
        val leafB = leaf("de", "Differential Equations", depth = 1)
        val parentWithLeaves = container("math", "Math", depth = 0, children = listOf(leafA, leafB))

        val collapsedA = leaf("ca", "Linear Algebra", depth = 0, isCollapsed = true, hiddenChildCount = 4)
        val collapsedB = leaf("cb", "Differential Equations", depth = 0, isCollapsed = true, hiddenChildCount = 12)

        val leafScene = BlobGraphLayoutEngine.layout(roots = listOf(parentWithLeaves), edges = emptyList())
        val blobLa = leafScene.blobs.first { it.id == NoteId("la") }
        val blobDe = leafScene.blobs.first { it.id == NoteId("de") }
        val rectLa = GraphHitTester.titleBadgeRect(blobLa)
        val rectDe = GraphHitTester.titleBadgeRect(blobDe)
        assertFalse(
            rectLa.intersects(rectDe),
            "Sibling leaf badges must not overlap: $rectLa vs $rectDe",
        )

        val collapsedScene = BlobGraphLayoutEngine.layout(
            roots = listOf(collapsedA, collapsedB),
            edges = emptyList(),
        )
        val blobCa = collapsedScene.blobs.first { it.id == NoteId("ca") }
        val blobCb = collapsedScene.blobs.first { it.id == NoteId("cb") }
        val caTitle = GraphHitTester.titleBadgeRect(blobCa)
        val caCollapse = assertNotNull(GraphHitTester.collapseBadgeRect(blobCa))
        val cbTitle = GraphHitTester.titleBadgeRect(blobCb)
        val cbCollapse = assertNotNull(GraphHitTester.collapseBadgeRect(blobCb))

        assertFalse(caTitle.intersects(cbTitle), "Collapsed sibling title badges overlap: $caTitle vs $cbTitle")
        assertFalse(caTitle.intersects(cbCollapse), "Collapsed sibling title & collapse overlap: $caTitle vs $cbCollapse")
        assertFalse(caCollapse.intersects(cbTitle), "Collapsed sibling collapse & title overlap: $caCollapse vs $cbTitle")
        assertFalse(caCollapse.intersects(cbCollapse), "Collapsed sibling collapse badges overlap: $caCollapse vs $cbCollapse")
    }

    @Test
    fun singleChildLeafBadgeCornersStayInsideParentDeformedContour() {
        val spectral = leaf("spectral", "Spectral Theorem", depth = 1)
        val eigenvalues = container("eigenvalues", "Eigenvalues", depth = 0, children = listOf(spectral))
        val scene = BlobGraphLayoutEngine.layout(roots = listOf(eigenvalues), edges = emptyList())

        val parentBlob = scene.blobs.first { it.id == NoteId("eigenvalues") }
        val leafBlob = scene.blobs.first { it.id == NoteId("spectral") }
        val badge = GraphHitTester.titleBadgeRect(leafBlob)
        val corners = listOf(
            Point2D(badge.left, badge.top),
            Point2D(badge.right, badge.top),
            Point2D(badge.right, badge.bottom),
            Point2D(badge.left, badge.bottom),
        )

        for (t in listOf(0f, 1.25f, 3.7f, 6.4f, 9.1f)) {
            val deformed = BlobGraphLayoutEngine.deformFluidBlob(parentBlob, t)
            val minContourRadius = deformed.minOf { pt -> dist(parentBlob.center, pt) }
            for (corner in corners) {
                val cornerRadius = dist(parentBlob.center, corner)
                assertTrue(
                    cornerRadius < minContourRadius - 4f,
                    "Leaf badge corner $corner (r=$cornerRadius) protrudes near/past parent contour (minR=$minContourRadius) at t=$t",
                )
            }
        }
    }

    @Test
    fun deformFluidBlobAndIntoClampAmplitudeStrictlyWithinMaxFluidAmplitude() {
        val spectral = leaf("spectral", "Spectral Theorem", depth = 1)
        val parent = container("eigenvalues", "Eigenvalues", depth = 0, children = listOf(spectral))
        val sibling = container("calculus", "Calculus", depth = 0, children = listOf(leaf("int", "Integrals", depth = 1)))
        val scene = BlobGraphLayoutEngine.layout(roots = listOf(parent, sibling), edges = emptyList())

        val eigBlob = scene.blobs.first { it.id == NoteId("eigenvalues") }
        val specBlob = scene.blobs.first { it.id == NoteId("spectral") }
        val calcBlob = scene.blobs.first { it.id == NoteId("calculus") }

        val xs = FloatArray(eigBlob.contour.size)
        val ys = FloatArray(eigBlob.contour.size)

        for (t in listOf(0f, 1.8f, 4.5f, 8.2f)) {
            val deformed = BlobGraphLayoutEngine.deformFluidBlob(eigBlob, t, maxAmplitude = 50f)
            val count = BlobGraphLayoutEngine.deformFluidBlobInto(eigBlob, t, maxAmplitude = 50f, outXs = xs, outYs = ys)
            assertEquals(eigBlob.contour.size, count)

            for (i in 0 until count) {
                val orig = eigBlob.contour[i]
                val pt = deformed[i]
                assertEquals(pt.x, xs[i], EPS)
                assertEquals(pt.y, ys[i], EPS)
                val displacement = dist(orig, pt)
                assertTrue(
                    displacement <= BlobGraphLayoutEngine.MAX_FLUID_AMPLITUDE + EPS,
                    "Expected displacement <= ${BlobGraphLayoutEngine.MAX_FLUID_AMPLITUDE}, got $displacement at t=$t",
                )
                assertTrue(dist(eigBlob.center, pt) <= eigBlob.radius + EPS)
                assertTrue(dist(specBlob.center, pt) > specBlob.radius)
                assertTrue(dist(calcBlob.center, pt) > calcBlob.radius)
            }
        }
    }

    private fun distanceToClosedPolyline(p: Point2D, xs: FloatArray, ys: FloatArray, count: Int): Float {
        var best = Float.POSITIVE_INFINITY
        for (i in 0 until count) {
            val j = (i + 1) % count
            val ax = xs[i]
            val ay = ys[i]
            val bx = xs[j]
            val by = ys[j]
            val abx = bx - ax
            val aby = by - ay
            val abLenSq = abx * abx + aby * aby
            val t = if (abLenSq <= 1e-12f) {
                0f
            } else {
                (((p.x - ax) * abx + (p.y - ay) * aby) / abLenSq).coerceIn(0f, 1f)
            }
            val projX = ax + t * abx
            val projY = ay + t * aby
            val d = hypot(p.x - projX, p.y - projY)
            if (d < best) best = d
        }
        return best
    }

    private fun blobAt(id: String, center: Point2D, radius: Float = BlobGraphLayoutEngine.LEAF_RADIUS): LaidOutBlob {
        val n = 32
        val contour = List(n) { i ->
            val theta = (2.0 * kotlin.math.PI * i / n).toFloat()
            Point2D(center.x + cos(theta) * radius, center.y + sin(theta) * radius)
        }
        return LaidOutBlob(
            id = NoteId(id),
            title = id,
            depth = 0,
            center = center,
            radius = radius,
            isContainer = false,
            isCollapsed = false,
            hiddenChildCount = 0,
            contour = contour,
        )
    }

    @Test
    fun separatedContainerToExternalAnchorsTrackUndulatingContourOutsideChildren() {
        val linearAlgebra = leaf("linear-algebra", "Linear Algebra", depth = 1)
        val calculus = leaf("calculus", "Calculus", depth = 1)
        val math = container("math", "Math", depth = 0, children = listOf(linearAlgebra, calculus))
        val physics = leaf("physics", "Physics", depth = 0)

        val scene = BlobGraphLayoutEngine.layout(
            roots = listOf(math, physics),
            edges = listOf(ProjectedEdge(NoteId("math"), NoteId("physics"), linkCount = 1)),
        )
        val byId = scene.blobs.associateBy { it.id }
        val mathBlob = assertNotNull(byId[NoteId("math")])
        val laBlob = assertNotNull(byId[NoteId("linear-algebra")])
        val calcBlob = assertNotNull(byId[NoteId("calculus")])
        val physicsBlob = assertNotNull(byId[NoteId("physics")])

        val mathXs = FloatArray(mathBlob.contour.size)
        val mathYs = FloatArray(mathBlob.contour.size)
        val physXs = FloatArray(physicsBlob.contour.size)
        val physYs = FloatArray(physicsBlob.contour.size)

        val sampledStarts = mutableListOf<Point2D>()
        for (timeSec in listOf(0f, 2.5f, 6.1f)) {
            val mathCount = BlobGraphLayoutEngine.deformFluidBlobInto(mathBlob, timeSec, outXs = mathXs, outYs = mathYs)
            val physCount = BlobGraphLayoutEngine.deformFluidBlobInto(physicsBlob, timeSec, outXs = physXs, outYs = physYs)

            val anchors = BlobGraphLayoutEngine.resolveEdgeMarginAnchors(
                source = mathBlob,
                target = physicsBlob,
                sourceXs = mathXs,
                sourceYs = mathYs,
                sourceCount = mathCount,
                targetXs = physXs,
                targetYs = physYs,
                targetCount = physCount,
            )

            assertFinitePoint(anchors.start)
            assertFinitePoint(anchors.control)
            assertFinitePoint(anchors.end)

            val startBoundaryDist = distanceToClosedPolyline(anchors.start, mathXs, mathYs, mathCount)
            assertTrue(
                startBoundaryDist < 1e-2f,
                "Expected start on Math deformed contour at t=$timeSec, boundary dist=$startBoundaryDist",
            )
            assertTrue(
                dist(anchors.start, mathBlob.center) > mathBlob.radius * 0.5f,
                "Expected start away from Math center at t=$timeSec",
            )
            assertTrue(
                dist(anchors.start, laBlob.center) > laBlob.radius,
                "Expected start strictly outside Linear Algebra circle at t=$timeSec",
            )
            assertTrue(
                dist(anchors.start, calcBlob.center) > calcBlob.radius,
                "Expected start strictly outside Calculus circle at t=$timeSec",
            )

            val endBoundaryDist = distanceToClosedPolyline(anchors.end, physXs, physYs, physCount)
            assertTrue(
                endBoundaryDist <= 3f,
                "Expected end within 3f of Physics deformed contour at t=$timeSec, got $endBoundaryDist",
            )

            sampledStarts.add(anchors.start)
        }

        assertTrue(
            dist(sampledStarts[0], sampledStarts[1]) > 0.05f,
            "Expected start anchor to shift as Math contour breathes between t=0f and t=2.5f",
        )
    }

    @Test
    fun singleChildCoincidentParentChildEdgesAreRetainedAndAnchoredAwayFromTopBadge() {
        val linearAlgebra = leaf("linear-algebra", "Linear Algebra", depth = 1)
        val math = container("math", "Math", depth = 0, children = listOf(linearAlgebra))

        val scene = BlobGraphLayoutEngine.layout(
            roots = listOf(math),
            edges = listOf(
                ProjectedEdge(NoteId("math"), NoteId("linear-algebra"), linkCount = 1),
                ProjectedEdge(NoteId("linear-algebra"), NoteId("math"), linkCount = 2),
                ProjectedEdge(NoteId("math"), NoteId("math"), linkCount = 1),
            ),
        )

        assertEquals(2, scene.edges.size, "Both parent->child and child->parent edges must be retained, self-link dropped")

        val byId = scene.blobs.associateBy { it.id }
        val mathBlob = assertNotNull(byId[NoteId("math")])
        val laBlob = assertNotNull(byId[NoteId("linear-algebra")])
        assertEquals(0f, dist(mathBlob.center, laBlob.center), EPS, "1-child container shares center with its child")

        val mathXs = FloatArray(mathBlob.contour.size)
        val mathYs = FloatArray(mathBlob.contour.size)
        val laXs = FloatArray(laBlob.contour.size)
        val laYs = FloatArray(laBlob.contour.size)
        val mathCount = BlobGraphLayoutEngine.deformFluidBlobInto(mathBlob, 1.0f, outXs = mathXs, outYs = mathYs)
        val laCount = BlobGraphLayoutEngine.deformFluidBlobInto(laBlob, 1.0f, outXs = laXs, outYs = laYs)

        val parentToChild = BlobGraphLayoutEngine.resolveEdgeMarginAnchors(
            source = mathBlob,
            target = laBlob,
            sourceXs = mathXs,
            sourceYs = mathYs,
            sourceCount = mathCount,
            targetXs = laXs,
            targetYs = laYs,
            targetCount = laCount,
        )
        val childToParent = BlobGraphLayoutEngine.resolveEdgeMarginAnchors(
            source = laBlob,
            target = mathBlob,
            sourceXs = laXs,
            sourceYs = laYs,
            sourceCount = laCount,
            targetXs = mathXs,
            targetYs = mathYs,
            targetCount = mathCount,
        )

        for (anchors in listOf(parentToChild, childToParent)) {
            assertFinitePoint(anchors.start)
            assertFinitePoint(anchors.control)
            assertFinitePoint(anchors.end)
        }

        assertTrue(
            distanceToClosedPolyline(parentToChild.start, mathXs, mathYs, mathCount) < 1e-2f,
            "parent->child start must lie on Math contour",
        )
        assertTrue(
            distanceToClosedPolyline(parentToChild.end, laXs, laYs, laCount) <= 3f,
            "parent->child end must lie near Linear Algebra contour",
        )
        assertTrue(
            parentToChild.start.y > -mathBlob.radius * 0.75f,
            "parent->child start must avoid top badge zone: y=${parentToChild.start.y}, radius=${mathBlob.radius}",
        )

        assertTrue(
            distanceToClosedPolyline(childToParent.start, laXs, laYs, laCount) < 1e-2f,
            "child->parent start must lie on Linear Algebra contour",
        )
        assertTrue(
            distanceToClosedPolyline(childToParent.end, mathXs, mathYs, mathCount) <= 3f,
            "child->parent end must lie near Math contour",
        )
        assertTrue(
            childToParent.start.y > -laBlob.radius * 0.75f,
            "child->parent start must avoid top badge zone: y=${childToParent.start.y}, radius=${laBlob.radius}",
        )
    }

    @Test
    fun computeEdgeFanOffsetsSpreadsClusteredOutgoingEdgesAcrossPiWraparound() {
        val source = blobAt("source", Point2D(0f, 0f), radius = 40f)
        val angles = listOf(3.10f, -3.12f, -3.05f)
        val targets = angles.mapIndexed { idx, angle ->
            blobAt("t$idx", Point2D(cos(angle) * 300f, sin(angle) * 300f), radius = 28f)
        }

        val blobsById = (listOf(source) + targets).associateBy { it.id }
        val edges = targets.map { target ->
            LaidOutEdge(
                sourceId = source.id,
                targetId = target.id,
                start = source.center,
                control = BlobGraphLayoutEngine.computeEdgeControlPoint(source.center, target.center),
                end = target.center,
                linkCount = 1,
            )
        }

        val offsets = BlobGraphLayoutEngine.computeEdgeFanOffsets(edges, blobsById)
        assertEquals(3, offsets.size)
        for (offset in offsets) {
            assertTrue(offset.isFinite(), "Expected finite offset, got $offset")
            assertTrue(abs(offset) <= 0.45f + EPS, "Expected |offset| <= 0.45f, got $offset")
        }

        // True circular order is +3.10 (idx 0) -> -3.12 (idx 1) -> -3.05 (idx 2)
        assertTrue(offsets[0] < -0.05f, "Expected negative offset for +3.10 rad, got ${offsets[0]}")
        assertEquals(0f, offsets[1], EPS, "Expected centered 0f offset for -3.12 rad, got ${offsets[1]}")
        assertTrue(offsets[2] > 0.05f, "Expected positive offset for -3.05 rad, got ${offsets[2]}")
        assertEquals(-offsets[0], offsets[2], EPS, "Expected symmetric fan offsets around center")

        val sourceXs = FloatArray(source.contour.size) { source.contour[it].x }
        val sourceYs = FloatArray(source.contour.size) { source.contour[it].y }
        val starts = targets.mapIndexed { idx, target ->
            val targetXs = FloatArray(target.contour.size) { target.contour[it].x }
            val targetYs = FloatArray(target.contour.size) { target.contour[it].y }
            BlobGraphLayoutEngine.resolveEdgeMarginAnchors(
                source = source,
                target = target,
                sourceXs = sourceXs,
                sourceYs = sourceYs,
                sourceCount = source.contour.size,
                targetXs = targetXs,
                targetYs = targetYs,
                targetCount = target.contour.size,
                fanAngleOffsetRad = offsets[idx],
            ).start
        }

        for (i in starts.indices) {
            for (j in i + 1 until starts.size) {
                assertTrue(
                    dist(starts[i], starts[j]) > 1f,
                    "Expected distinct start anchors along Source margin for edges $i and $j: ${starts[i]} vs ${starts[j]}",
                )
            }
        }
    }

    @Test
    fun edgeColorAlphaPreservesEmphasizedNormalAndDimmedStates() {
        assertEquals(0.98f, edgeColorAlpha(connectedToHover = true, connectedToActive = false, anyHovered = true), EPS)
        assertEquals(0.98f, edgeColorAlpha(connectedToHover = true, connectedToActive = true, anyHovered = true), EPS)
        assertEquals(0.98f, edgeColorAlpha(connectedToHover = false, connectedToActive = true, anyHovered = false), EPS)
        assertEquals(0.16f, edgeColorAlpha(connectedToHover = false, connectedToActive = false, anyHovered = true), EPS)
        assertEquals(0.16f, edgeColorAlpha(connectedToHover = false, connectedToActive = true, anyHovered = true), EPS)
        assertEquals(0.72f, edgeColorAlpha(connectedToHover = false, connectedToActive = false, anyHovered = false), EPS)
    }

    @Test
    fun nestedContainerToChildContainerBowIsProportionalToShortSpan() {
        val eigenvalues = leaf("eigenvalues", "Eigenvalues", depth = 2)
        val linearAlgebra = container("linear-algebra", "Linear Algebra", depth = 1, children = listOf(eigenvalues))
        val math = container("math", "Math", depth = 0, children = listOf(linearAlgebra))

        val scene = BlobGraphLayoutEngine.layout(
            roots = listOf(math),
            edges = listOf(ProjectedEdge(NoteId("math"), NoteId("linear-algebra"), linkCount = 1)),
        )
        val byId = scene.blobs.associateBy { it.id }
        val mathBlob = assertNotNull(byId[NoteId("math")])
        val laBlob = assertNotNull(byId[NoteId("linear-algebra")])

        val mathXs = FloatArray(mathBlob.contour.size)
        val mathYs = FloatArray(mathBlob.contour.size)
        val laXs = FloatArray(laBlob.contour.size)
        val laYs = FloatArray(laBlob.contour.size)
        val mathCount = BlobGraphLayoutEngine.deformFluidBlobInto(mathBlob, 0f, outXs = mathXs, outYs = mathYs)
        val laCount = BlobGraphLayoutEngine.deformFluidBlobInto(laBlob, 0f, outXs = laXs, outYs = laYs)

        val anchors = BlobGraphLayoutEngine.resolveEdgeMarginAnchors(
            source = mathBlob,
            target = laBlob,
            sourceXs = mathXs,
            sourceYs = mathYs,
            sourceCount = mathCount,
            targetXs = laXs,
            targetYs = laYs,
            targetCount = laCount,
        )

        assertFinitePoint(anchors.start)
        assertFinitePoint(anchors.control)
        assertFinitePoint(anchors.end)

        val dx = anchors.end.x - anchors.start.x
        val dy = anchors.end.y - anchors.start.y
        val span = hypot(dx, dy)
        assertTrue(span > 0f, "Expected positive span between nested containers, got $span")

        // Perpendicular distance from control point to the start..end chord
        val cross = abs((anchors.control.x - anchors.start.x) * dy - (anchors.control.y - anchors.start.y) * dx)
        val perpBow = cross / span
        assertTrue(perpBow.isFinite() && perpBow > 0f, "Expected positive finite perpendicular bow, got $perpBow")
        assertTrue(
            perpBow <= span * 0.25f,
            "Expected proportional bow <= ${span * 0.25f} for short span $span, got $perpBow",
        )
    }

    @Test
    fun computeEdgeFanOffsetsLeavesFullCircleHubUnfanned() {
        val source = blobAt("hub", Point2D(0f, 0f), radius = 40f)
        val count = 20
        val targets = (0 until count).map { idx ->
            val angle = (-PI + idx * (2.0 * PI / count)).toFloat()
            blobAt("t$idx", Point2D(cos(angle) * 300f, sin(angle) * 300f), radius = 28f)
        }
        val blobsById = (listOf(source) + targets).associateBy { it.id }
        val edges = targets.map { target ->
            LaidOutEdge(
                sourceId = source.id,
                targetId = target.id,
                start = source.center,
                control = BlobGraphLayoutEngine.computeEdgeControlPoint(source.center, target.center),
                end = target.center,
                linkCount = 1,
            )
        }

        val offsets = BlobGraphLayoutEngine.computeEdgeFanOffsets(edges, blobsById)
        assertEquals(count, offsets.size)
        for (i in offsets.indices) {
            assertEquals(0f, offsets[i], EPS, "Expected 0f offset for full-circle hub edge $i, got ${offsets[i]}")
        }
    }

    @Test
    fun computeEdgeFanOffsetsFansLargeSameDirectionClusterMonotonicallyWithoutStacking() {
        val source = blobAt("source", Point2D(0f, 0f), radius = 40f)
        val count = 10
        val targets = (0 until count).map { idx ->
            val angle = -0.05f + idx * 0.01f
            blobAt("t$idx", Point2D(cos(angle) * 300f, sin(angle) * 300f), radius = 28f)
        }
        val blobsById = (listOf(source) + targets).associateBy { it.id }
        val edges = targets.map { target ->
            LaidOutEdge(
                sourceId = source.id,
                targetId = target.id,
                start = source.center,
                control = BlobGraphLayoutEngine.computeEdgeControlPoint(source.center, target.center),
                end = target.center,
                linkCount = 1,
            )
        }

        val offsets = BlobGraphLayoutEngine.computeEdgeFanOffsets(edges, blobsById)
        assertEquals(count, offsets.size)
        for (i in offsets.indices) {
            assertTrue(offsets[i].isFinite(), "Expected finite offset at $i")
            assertTrue(abs(offsets[i]) <= 0.45f + EPS, "Expected |offset| <= 0.45f at $i, got ${offsets[i]}")
            if (i > 0) {
                assertTrue(
                    offsets[i] > offsets[i - 1] + 1e-4f,
                    "Expected strictly increasing offsets without stacking at $i: ${offsets[i - 1]} vs ${offsets[i]}",
                )
            }
        }
    }

    @Test
    fun computeEdgeFanOffsetsFansEighteenEdgeTightClusterWithoutFullCircleFalsePositive() {
        val source = blobAt("source", Point2D(0f, 0f), radius = 40f)
        val count = 18
        val targets = (0 until count).map { idx ->
            blobAt("t$idx", Point2D(300f, 0f), radius = 28f)
        }
        val blobsById = (listOf(source) + targets).associateBy { it.id }
        val edges = targets.map { target ->
            LaidOutEdge(
                sourceId = source.id,
                targetId = target.id,
                start = source.center,
                control = BlobGraphLayoutEngine.computeEdgeControlPoint(source.center, target.center),
                end = target.center,
                linkCount = 1,
            )
        }

        val offsets = BlobGraphLayoutEngine.computeEdgeFanOffsets(edges, blobsById)
        assertEquals(count, offsets.size)
        assertTrue(offsets.first() < -0.4f, "Expected tight 18-edge cluster to fan, got first=${offsets.first()}")
        assertTrue(offsets.last() > 0.4f, "Expected tight 18-edge cluster to fan, got last=${offsets.last()}")
        for (i in offsets.indices) {
            assertTrue(abs(offsets[i]) <= 0.45f + EPS, "Expected |offset| <= 0.45f at $i, got ${offsets[i]}")
            if (i > 0) {
                assertTrue(
                    offsets[i] > offsets[i - 1] + 1e-4f,
                    "Expected strictly increasing offsets at $i: ${offsets[i - 1]} vs ${offsets[i]}",
                )
            }
        }
    }

    @Test
    fun computeEdgeFanOffsetsSkipsSelfLinks() {
        val source = blobAt("source", Point2D(0f, 0f), radius = 40f)
        val target = blobAt("target", Point2D(300f, 0f), radius = 28f)
        val blobsById = mapOf(source.id to source, target.id to target)
        val edges = listOf(
            LaidOutEdge(source.id, source.id, source.center, source.center, source.center, linkCount = 1),
            LaidOutEdge(source.id, target.id, source.center, target.center, target.center, linkCount = 1),
        )

        val offsets = BlobGraphLayoutEngine.computeEdgeFanOffsets(edges, blobsById)
        assertEquals(0f, offsets[0], EPS, "Self-link offset must remain 0f")
        assertEquals(0f, offsets[1], EPS, "Single real outgoing edge must not fan against a self-link")
    }
}
