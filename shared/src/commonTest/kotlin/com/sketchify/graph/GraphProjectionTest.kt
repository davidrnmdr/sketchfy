package com.sketchify.graph

import com.sketchify.domain.model.Note
import com.sketchify.domain.model.NoteId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GraphProjectionTest {

    private fun note(
        id: String,
        title: String = id,
        parentId: String? = null,
        sortOrder: Double = 0.0,
        deletedAtEpochMs: Long? = null,
    ): Note = Note(
        id = NoteId(id),
        parentNoteId = parentId?.let(::NoteId),
        title = title,
        sortOrder = sortOrder,
        blocks = emptyList(),
        createdAtEpochMs = 1_000L,
        updatedAtEpochMs = 1_000L,
        deletedAtEpochMs = deletedAtEpochMs,
    )

    private fun collectIds(roots: List<LayoutTreeNode>): Set<NoteId> {
        val ids = mutableSetOf<NoteId>()
        fun visit(node: LayoutTreeNode) {
            ids += node.id
            node.children.forEach(::visit)
        }
        roots.forEach(::visit)
        return ids
    }

    @Test
    fun collapseFoldsDescendantsHidesInternalEdgeAndReanchorsExternalEdge() {
        val math = note("math", "Math", sortOrder = 1.0)
        val linearAlgebra = note("lin-alg", "Linear Algebra", parentId = "math", sortOrder = 1.0)
        val calculus = note("calc", "Calculus", parentId = "math", sortOrder = 2.0)
        val physics = note("physics", "Physics", sortOrder = 2.0)

        val edges = listOf(
            RawNoteEdge(NoteId("lin-alg"), NoteId("calc")),
            RawNoteEdge(NoteId("lin-alg"), NoteId("physics")),
        )

        val (expandedRoots, expandedEdges) = GraphProjection.project(
            activeNotes = listOf(math, linearAlgebra, calculus, physics),
            rawEdges = edges,
            mode = GraphMode.GLOBAL,
            focusNoteId = null,
            collapsedIds = emptySet(),
        )

        val expandedMath = expandedRoots.first { it.id == NoteId("math") }
        assertFalse(expandedMath.isCollapsed)
        assertEquals(0, expandedMath.hiddenChildCount)
        assertEquals(listOf(NoteId("lin-alg"), NoteId("calc")), expandedMath.children.map { it.id })
        assertEquals(
            listOf(
                ProjectedEdge(NoteId("lin-alg"), NoteId("calc"), linkCount = 1),
                ProjectedEdge(NoteId("lin-alg"), NoteId("physics"), linkCount = 1),
            ),
            expandedEdges,
        )

        val (collapsedRoots, collapsedEdges) = GraphProjection.project(
            activeNotes = listOf(math, linearAlgebra, calculus, physics),
            rawEdges = edges,
            mode = GraphMode.GLOBAL,
            focusNoteId = null,
            collapsedIds = setOf(NoteId("math")),
        )

        val collapsedMath = collapsedRoots.first { it.id == NoteId("math") }
        assertTrue(collapsedMath.isCollapsed)
        assertEquals(2, collapsedMath.hiddenChildCount)
        assertTrue(collapsedMath.children.isEmpty())
        assertEquals(
            listOf(ProjectedEdge(NoteId("math"), NoteId("physics"), linkCount = 1)),
            collapsedEdges,
        )
    }

    @Test
    fun omitsSelfLinksAndAggregatesMultipleSectionLinksBetweenSameNotes() {
        val a = note("a", "Note A", sortOrder = 1.0)
        val b = note("b", "Note B", sortOrder = 2.0)

        val (_, edges) = GraphProjection.project(
            activeNotes = listOf(a, b),
            rawEdges = listOf(
                RawNoteEdge(NoteId("a"), NoteId("a")),
                RawNoteEdge(NoteId("a"), NoteId("b")),
                RawNoteEdge(NoteId("a"), NoteId("b")),
                RawNoteEdge(NoteId("b"), NoteId("a")),
            ),
            mode = GraphMode.GLOBAL,
            focusNoteId = null,
            collapsedIds = emptySet(),
        )

        assertEquals(
            listOf(
                ProjectedEdge(NoteId("a"), NoteId("b"), linkCount = 2),
                ProjectedEdge(NoteId("b"), NoteId("a"), linkCount = 1),
            ),
            edges,
        )
    }

    @Test
    fun localModeIncludesFocusAncestorsAndOneHopNeighborsWithTheirAncestorsOnly() {
        val math = note("math", "Math", sortOrder = 1.0)
        val linearAlgebra = note("lin-alg", "Linear Algebra", parentId = "math", sortOrder = 1.0)
        val eigenvalues = note("eigenvalues", "Eigenvalues", parentId = "lin-alg", sortOrder = 1.0)
        val matrices = note("matrices", "Matrices", parentId = "lin-alg", sortOrder = 2.0)

        val science = note("science", "Science", sortOrder = 2.0)
        val physics = note("physics", "Physics", parentId = "science", sortOrder = 1.0)
        val quantum = note("quantum", "Quantum", parentId = "physics", sortOrder = 1.0)

        val geometry = note("geometry", "Geometry", sortOrder = 3.0)
        val topology = note("topology", "Topology", parentId = "geometry", sortOrder = 1.0)

        val history = note("history", "History", sortOrder = 4.0)
        val ancient = note("ancient", "Ancient", parentId = "history", sortOrder = 1.0)

        val (roots, edges) = GraphProjection.project(
            activeNotes = listOf(
                math, linearAlgebra, eigenvalues, matrices,
                science, physics, quantum,
                geometry, topology,
                history, ancient,
            ),
            rawEdges = listOf(
                RawNoteEdge(NoteId("eigenvalues"), NoteId("quantum")),
                RawNoteEdge(NoteId("topology"), NoteId("eigenvalues")),
                RawNoteEdge(NoteId("history"), NoteId("ancient")),
            ),
            mode = GraphMode.LOCAL,
            focusNoteId = NoteId("eigenvalues"),
            collapsedIds = emptySet(),
        )

        val visibleIds = collectIds(roots)
        assertEquals(
            setOf(
                NoteId("math"),
                NoteId("lin-alg"),
                NoteId("eigenvalues"),
                NoteId("science"),
                NoteId("physics"),
                NoteId("quantum"),
                NoteId("geometry"),
                NoteId("topology"),
            ),
            visibleIds,
        )
        assertFalse(NoteId("history") in visibleIds)
        assertFalse(NoteId("ancient") in visibleIds)
        assertFalse(NoteId("matrices") in visibleIds)
        assertEquals(
            listOf(
                ProjectedEdge(NoteId("eigenvalues"), NoteId("quantum"), linkCount = 1),
                ProjectedEdge(NoteId("topology"), NoteId("eigenvalues"), linkCount = 1),
            ),
            edges,
        )
    }

    @Test
    fun localModeOnContainerIncludesDescendantsAndMissingFocusReturnsEmpty() {
        val math = note("math", "Math", sortOrder = 1.0)
        val linearAlgebra = note("lin-alg", "Linear Algebra", parentId = "math", sortOrder = 1.0)
        val eigenvalues = note("eigenvalues", "Eigenvalues", parentId = "lin-alg", sortOrder = 1.0)
        val history = note("history", "History", sortOrder = 2.0)

        val (roots, _) = GraphProjection.project(
            activeNotes = listOf(math, linearAlgebra, eigenvalues, history),
            rawEdges = emptyList(),
            mode = GraphMode.LOCAL,
            focusNoteId = NoteId("math"),
            collapsedIds = emptySet(),
        )
        assertEquals(
            setOf(NoteId("math"), NoteId("lin-alg"), NoteId("eigenvalues")),
            collectIds(roots),
        )

        val (nullFocusRoots, nullFocusEdges) = GraphProjection.project(
            activeNotes = listOf(math, history),
            rawEdges = listOf(RawNoteEdge(NoteId("math"), NoteId("history"))),
            mode = GraphMode.LOCAL,
            focusNoteId = null,
            collapsedIds = emptySet(),
        )
        assertTrue(nullFocusRoots.isEmpty())
        assertTrue(nullFocusEdges.isEmpty())

        val (missingFocusRoots, missingFocusEdges) = GraphProjection.project(
            activeNotes = listOf(math, history),
            rawEdges = listOf(RawNoteEdge(NoteId("math"), NoteId("history"))),
            mode = GraphMode.LOCAL,
            focusNoteId = NoteId("missing"),
            collapsedIds = emptySet(),
        )
        assertTrue(missingFocusRoots.isEmpty())
        assertTrue(missingFocusEdges.isEmpty())
    }

    @Test
    fun nestedCollapsedBlobsReanchorToHighestCollapsedAncestorAndLeafNeverCollapses() {
        val math = note("math", "Math", sortOrder = 1.0)
        val linearAlgebra = note("lin-alg", "Linear Algebra", parentId = "math", sortOrder = 1.0)
        val eigenvalues = note("eigenvalues", "Eigenvalues", parentId = "lin-alg", sortOrder = 1.0)
        val calculus = note("calc", "Calculus", parentId = "math", sortOrder = 2.0)
        val physics = note("physics", "Physics", sortOrder = 2.0)

        val (roots, edges) = GraphProjection.project(
            activeNotes = listOf(math, linearAlgebra, eigenvalues, calculus, physics),
            rawEdges = listOf(
                RawNoteEdge(NoteId("eigenvalues"), NoteId("physics")),
                RawNoteEdge(NoteId("calc"), NoteId("physics")),
                RawNoteEdge(NoteId("eigenvalues"), NoteId("calc")),
            ),
            mode = GraphMode.GLOBAL,
            focusNoteId = null,
            collapsedIds = setOf(NoteId("math"), NoteId("lin-alg"), NoteId("physics")),
        )

        val mathNode = roots.first { it.id == NoteId("math") }
        assertTrue(mathNode.isCollapsed)
        assertEquals(3, mathNode.hiddenChildCount)
        assertTrue(mathNode.children.isEmpty())

        val physicsNode = roots.first { it.id == NoteId("physics") }
        assertFalse(physicsNode.isCollapsed)
        assertEquals(0, physicsNode.hiddenChildCount)

        assertEquals(
            listOf(ProjectedEdge(NoteId("math"), NoteId("physics"), linkCount = 2)),
            edges,
        )
    }

    @Test
    fun filtersTrashedNotesGuardsCyclesAndOrdersSiblingsDeterministically() {
        val trashedParent = note("trashed", "Trashed", deletedAtEpochMs = 2_000L)
        val promotedChild = note("promoted", "Promoted", parentId = "trashed", sortOrder = 2.0)
        val cycleA = note("cycle-a", "Cycle A", parentId = "cycle-b", sortOrder = 1.0)
        val cycleB = note("cycle-b", "Cycle B", parentId = "cycle-a", sortOrder = 1.0)
        val tieAlpha = note("id-2", "alpha", sortOrder = 0.0)
        val tieBeta = note("id-1", "Alpha", sortOrder = 0.0)

        val (roots, edges) = GraphProjection.project(
            activeNotes = listOf(trashedParent, promotedChild, cycleB, cycleA, tieAlpha, tieBeta),
            rawEdges = listOf(
                RawNoteEdge(NoteId("trashed"), NoteId("promoted")),
                RawNoteEdge(NoteId("promoted"), NoteId("trashed")),
                RawNoteEdge(NoteId("cycle-a"), NoteId("promoted")),
            ),
            mode = GraphMode.GLOBAL,
            focusNoteId = null,
            collapsedIds = emptySet(),
        )

        val visibleIds = collectIds(roots)
        assertFalse(NoteId("trashed") in visibleIds)
        assertTrue(NoteId("promoted") in visibleIds)
        assertTrue(NoteId("cycle-a") in visibleIds)
        assertTrue(NoteId("cycle-b") in visibleIds)

        assertEquals(
            listOf(NoteId("id-1"), NoteId("id-2"), NoteId("cycle-a"), NoteId("promoted")),
            roots.map { it.id },
        )
        assertEquals(
            listOf(ProjectedEdge(NoteId("cycle-a"), NoteId("promoted"), linkCount = 1)),
            edges,
        )
    }
}
