package com.sketchify.ui.tree

import com.sketchify.domain.model.Note
import com.sketchify.domain.model.NoteId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NoteTreeStateTest {

    private fun note(
        id: String,
        title: String,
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

    @Test
    fun buildVisibleTreeExpandsAndCollapsesNestedTreeInDepthFirstSortOrder() {
        val physics = note(id = "physics", title = "Physics", sortOrder = 2.0)
        val math = note(id = "math", title = "Math", sortOrder = 1.0)
        val algebra = note(id = "algebra", title = "Algebra", parentId = "math", sortOrder = 2.0)
        val calculus = note(id = "calculus", title = "Calculus", parentId = "math", sortOrder = 1.0)
        val integrals = note(id = "integrals", title = "Integrals", parentId = "calculus", sortOrder = 1.0)
        val notes = listOf(physics, integrals, algebra, math, calculus)

        // All collapsed: only roots in sortOrder
        val collapsed = buildVisibleTree(notes, expandedIds = emptySet())
        assertEquals(
            listOf(
                NoteTreeNode(math, depth = 0, hasChildren = true, isExpanded = false),
                NoteTreeNode(physics, depth = 0, hasChildren = false, isExpanded = false),
            ),
            collapsed,
        )

        // Expand Math only: Math -> Calculus, Algebra, then Physics
        val mathExpanded = buildVisibleTree(notes, expandedIds = setOf(math.id))
        assertEquals(
            listOf(
                NoteTreeNode(math, depth = 0, hasChildren = true, isExpanded = true),
                NoteTreeNode(calculus, depth = 1, hasChildren = true, isExpanded = false),
                NoteTreeNode(algebra, depth = 1, hasChildren = false, isExpanded = false),
                NoteTreeNode(physics, depth = 0, hasChildren = false, isExpanded = false),
            ),
            mathExpanded,
        )

        // Expand Math and Calculus: Math -> Calculus -> Integrals -> Algebra -> Physics
        val fullyExpanded = buildVisibleTree(notes, expandedIds = setOf(math.id, calculus.id))
        assertEquals(
            listOf(
                NoteTreeNode(math, depth = 0, hasChildren = true, isExpanded = true),
                NoteTreeNode(calculus, depth = 1, hasChildren = true, isExpanded = true),
                NoteTreeNode(integrals, depth = 2, hasChildren = false, isExpanded = false),
                NoteTreeNode(algebra, depth = 1, hasChildren = false, isExpanded = false),
                NoteTreeNode(physics, depth = 0, hasChildren = false, isExpanded = false),
            ),
            fullyExpanded,
        )
    }

    @Test
    fun buildVisibleTreeUsesTitleAndIdTieBreakersWhenSortOrderMatches() {
        val b = note(id = "id-2", title = "Beta", sortOrder = 1.0)
        val a2 = note(id = "id-2a", title = "Alpha", sortOrder = 1.0)
        val a1 = note(id = "id-1a", title = "alpha", sortOrder = 1.0)

        val result = buildVisibleTree(listOf(b, a2, a1), expandedIds = emptySet())
        assertEquals(listOf(a1.id, a2.id, b.id), result.map { it.note.id })
    }

    @Test
    fun canReparentRejectsSelfAndDescendantsAndAllowsMoveToRoot() {
        val math = note(id = "math", title = "Math")
        val calculus = note(id = "calculus", title = "Calculus", parentId = "math")
        val integrals = note(id = "integrals", title = "Integrals", parentId = "calculus")
        val physics = note(id = "physics", title = "Physics")
        val notes = listOf(math, calculus, integrals, physics)

        assertFalse(canReparent(notes, movingId = math.id, targetParentId = math.id))
        assertFalse(canReparent(notes, movingId = math.id, targetParentId = calculus.id))
        assertFalse(canReparent(notes, movingId = math.id, targetParentId = integrals.id))
        assertTrue(canReparent(notes, movingId = integrals.id, targetParentId = null))
        assertTrue(canReparent(notes, movingId = integrals.id, targetParentId = physics.id))
    }

    @Test
    fun canReparentRejectsMissingOrTrashedTargetOrMovingNote() {
        val active = note(id = "active", title = "Active")
        val trashed = note(id = "trashed", title = "Trashed", deletedAtEpochMs = 2_000L)
        val notes = listOf(active, trashed)

        assertFalse(canReparent(notes, movingId = active.id, targetParentId = NoteId("missing")))
        assertFalse(canReparent(notes, movingId = active.id, targetParentId = trashed.id))
        assertFalse(canReparent(notes, movingId = trashed.id, targetParentId = null))
        assertFalse(canReparent(notes, movingId = NoteId("missing"), targetParentId = null))
    }

    @Test
    fun buildVisibleTreeHandlesOrphanMissingTrashedParentsAndPreExistingCycles() {
        val trashedParent = note(id = "trashed", title = "Trashed", deletedAtEpochMs = 2_000L)
        val childOfTrashed = note(id = "child-trashed", title = "Orphan Trashed", parentId = "trashed", sortOrder = 1.0)
        val childOfMissing = note(id = "child-missing", title = "Orphan Missing", parentId = "does-not-exist", sortOrder = 2.0)
        val cycleA = note(id = "cycle-a", title = "Cycle A", parentId = "cycle-b", sortOrder = 3.0)
        val cycleB = note(id = "cycle-b", title = "Cycle B", parentId = "cycle-a", sortOrder = 4.0)
        val notes = listOf(trashedParent, childOfTrashed, childOfMissing, cycleA, cycleB)

        val visible = buildVisibleTree(notes, expandedIds = setOf(cycleA.id, cycleB.id))

        assertEquals(
            listOf(childOfTrashed.id, childOfMissing.id, cycleA.id, cycleB.id),
            visible.map { it.note.id },
        )
        assertEquals(0, visible[0].depth)
        assertEquals(0, visible[1].depth)
        assertEquals(0, visible[2].depth)
        assertEquals(1, visible[3].depth)
        assertFalse(visible[3].hasChildren)
    }
}
