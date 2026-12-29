package com.sketchify.ui.tree

import com.sketchify.domain.model.Note
import com.sketchify.domain.model.NoteId

data class NoteTreeNode(
    val note: Note,
    val depth: Int,
    val hasChildren: Boolean,
    val isExpanded: Boolean,
)

private val NoteSiblingComparator: Comparator<Note> = compareBy(
    { it.sortOrder },
    { it.title.lowercase() },
    { it.id.value },
)

fun buildVisibleTree(
    notes: List<Note>,
    expandedIds: Set<NoteId>,
): List<NoteTreeNode> {
    val activeNotes = notes.filter { it.deletedAtEpochMs == null }
    val activeById = activeNotes.associateBy { it.id }

    val childrenByParent = activeNotes
        .groupBy { note ->
            val parentId = note.parentNoteId
            if (parentId != null && parentId in activeById && parentId != note.id) parentId else null
        }
        .mapValues { (_, siblings) -> siblings.sortedWith(NoteSiblingComparator) }

    val roots = buildList {
        addAll(childrenByParent[null].orEmpty())

        val reachable = mutableSetOf<NoteId>()
        fun markReachable(noteId: NoteId) {
            if (!reachable.add(noteId)) return
            for (child in childrenByParent[noteId].orEmpty()) {
                markReachable(child.id)
            }
        }
        for (root in this) {
            markReachable(root.id)
        }

        // Promote one entry per disconnected cycle so no active note is silently dropped.
        for (note in activeNotes.sortedWith(NoteSiblingComparator)) {
            if (note.id !in reachable) {
                add(note)
                markReachable(note.id)
            }
        }
    }.sortedWith(NoteSiblingComparator)

    val visible = mutableListOf<NoteTreeNode>()
    val visited = mutableSetOf<NoteId>()

    fun visit(note: Note, depth: Int) {
        if (!visited.add(note.id)) return

        val children = childrenByParent[note.id].orEmpty().filter { it.id !in visited }
        val hasChildren = children.isNotEmpty()
        val isExpanded = hasChildren && note.id in expandedIds

        visible += NoteTreeNode(
            note = note,
            depth = depth,
            hasChildren = hasChildren,
            isExpanded = isExpanded,
        )

        if (isExpanded) {
            for (child in children) {
                visit(child, depth + 1)
            }
        }
    }

    for (root in roots) {
        visit(root, depth = 0)
    }

    return visible
}

fun canReparent(
    notes: List<Note>,
    movingId: NoteId,
    targetParentId: NoteId?,
): Boolean {
    val activeById = notes
        .filter { it.deletedAtEpochMs == null }
        .associateBy { it.id }

    if (movingId !in activeById) return false
    if (targetParentId == null) return true
    if (targetParentId == movingId) return false
    if (targetParentId !in activeById) return false

    val visited = mutableSetOf<NoteId>()
    var current: NoteId? = targetParentId
    while (current != null) {
        if (current == movingId) return false
        if (!visited.add(current)) break
        current = activeById[current]?.parentNoteId
    }
    return true
}
