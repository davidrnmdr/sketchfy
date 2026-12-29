package com.sketchify.graph

import com.sketchify.domain.model.Note
import com.sketchify.domain.model.NoteId

/**
 * Pure, deterministic projection from domain notes and raw wiki-link edges into a
 * folded [LayoutTreeNode] forest and aggregated [ProjectedEdge] list for [GraphMode.GLOBAL]
 * or [GraphMode.LOCAL] graph views.
 */
object GraphProjection {

    private val NoteSiblingComparator: Comparator<Note> = compareBy(
        { it.sortOrder },
        { it.title.lowercase() },
        { it.id.value },
    )

    private data class CanonicalForest(
        val roots: List<Note>,
        val parentById: Map<NoteId, NoteId?>,
        val childrenById: Map<NoteId, List<Note>>,
    )

    /**
     * Projects [activeNotes] and [rawEdges] into a folded layout forest and aggregated edges.
     *
     * In [GraphMode.LOCAL], returns an empty projection when [focusNoteId] is null or not an
     * active (non-trashed) note.
     */
    fun project(
        activeNotes: List<Note>,
        rawEdges: List<RawNoteEdge>,
        mode: GraphMode,
        focusNoteId: NoteId?,
        collapsedIds: Set<NoteId>,
    ): Pair<List<LayoutTreeNode>, List<ProjectedEdge>> {
        val liveNotes = activeNotes.filter { it.deletedAtEpochMs == null }
        if (liveNotes.isEmpty()) return Pair(emptyList(), emptyList())

        val activeById = liveNotes.associateBy { it.id }
        val forest = buildCanonicalForest(liveNotes, activeById)

        val includedIds = when (mode) {
            GraphMode.GLOBAL -> activeById.keys
            GraphMode.LOCAL -> {
                if (focusNoteId == null || focusNoteId !in activeById) {
                    return Pair(emptyList(), emptyList())
                }
                collectLocalScope(focusNoteId, activeById.keys, forest, rawEdges)
            }
        }

        val anchorByNodeId = mutableMapOf<NoteId, NoteId>()
        val projectedRoots = buildFoldedRoots(
            forest = forest,
            includedIds = includedIds,
            collapsedIds = collapsedIds,
            anchorByNodeId = anchorByNodeId,
        )
        val projectedEdges = aggregateEdges(rawEdges, anchorByNodeId)
        return Pair(projectedRoots, projectedEdges)
    }

    private fun buildCanonicalForest(
        liveNotes: List<Note>,
        activeById: Map<NoteId, Note>,
    ): CanonicalForest {
        val rawChildrenByParent = liveNotes
            .groupBy { note ->
                val parentId = note.parentNoteId
                if (parentId != null && parentId in activeById && parentId != note.id) parentId else null
            }
            .mapValues { (_, siblings) -> siblings.sortedWith(NoteSiblingComparator) }

        val rootCandidates = buildList {
            addAll(rawChildrenByParent[null].orEmpty())

            val reachable = mutableSetOf<NoteId>()
            fun markReachable(noteId: NoteId) {
                if (!reachable.add(noteId)) return
                for (child in rawChildrenByParent[noteId].orEmpty()) {
                    markReachable(child.id)
                }
            }
            for (root in this) {
                markReachable(root.id)
            }

            // Promote one entry per disconnected parent cycle so no active note is dropped.
            for (note in liveNotes.sortedWith(NoteSiblingComparator)) {
                if (note.id !in reachable) {
                    add(note)
                    markReachable(note.id)
                }
            }
        }.sortedWith(NoteSiblingComparator)

        val visited = mutableSetOf<NoteId>()
        val parentById = mutableMapOf<NoteId, NoteId?>()
        val childrenById = mutableMapOf<NoteId, List<Note>>()
        val canonicalRoots = mutableListOf<Note>()

        fun dfs(note: Note, parentId: NoteId?) {
            if (!visited.add(note.id)) return
            parentById[note.id] = parentId
            val validChildren = rawChildrenByParent[note.id].orEmpty().filter { it.id !in visited }
            childrenById[note.id] = validChildren
            for (child in validChildren) {
                dfs(child, note.id)
            }
        }

        for (root in rootCandidates) {
            if (root.id !in visited) {
                canonicalRoots += root
                dfs(root, parentId = null)
            }
        }

        return CanonicalForest(
            roots = canonicalRoots,
            parentById = parentById,
            childrenById = childrenById,
        )
    }

    private fun collectLocalScope(
        focusNoteId: NoteId,
        activeIds: Set<NoteId>,
        forest: CanonicalForest,
        rawEdges: List<RawNoteEdge>,
    ): Set<NoteId> {
        val included = mutableSetOf<NoteId>()

        fun addAncestors(startId: NoteId) {
            var current: NoteId? = startId
            while (current != null && included.add(current)) {
                current = forest.parentById[current]
            }
        }

        fun addDescendants(nodeId: NoteId) {
            for (child in forest.childrenById[nodeId].orEmpty()) {
                if (included.add(child.id)) {
                    addDescendants(child.id)
                }
            }
        }

        addAncestors(focusNoteId)
        addDescendants(focusNoteId)

        for (edge in rawEdges) {
            if (edge.sourceId !in activeIds || edge.targetId !in activeIds) continue
            when {
                edge.sourceId == focusNoteId -> addAncestors(edge.targetId)
                edge.targetId == focusNoteId -> addAncestors(edge.sourceId)
            }
        }

        return included
    }

    private fun buildFoldedRoots(
        forest: CanonicalForest,
        includedIds: Set<NoteId>,
        collapsedIds: Set<NoteId>,
        anchorByNodeId: MutableMap<NoteId, NoteId>,
    ): List<LayoutTreeNode> {
        fun mapHiddenSubtree(node: Note, anchorId: NoteId): Int {
            anchorByNodeId[node.id] = anchorId
            var count = 1
            for (child in forest.childrenById[node.id].orEmpty()) {
                if (child.id in includedIds) {
                    count += mapHiddenSubtree(child, anchorId)
                }
            }
            return count
        }

        fun buildNode(note: Note, depth: Int): LayoutTreeNode {
            anchorByNodeId[note.id] = note.id
            val projectedChildren = forest.childrenById[note.id].orEmpty().filter { it.id in includedIds }
            if (note.id in collapsedIds && projectedChildren.isNotEmpty()) {
                val hiddenCount = projectedChildren.sumOf { child -> mapHiddenSubtree(child, anchorId = note.id) }
                return LayoutTreeNode(
                    id = note.id,
                    title = note.title,
                    depth = depth,
                    isCollapsed = true,
                    hiddenChildCount = hiddenCount,
                    children = emptyList(),
                )
            }
            return LayoutTreeNode(
                id = note.id,
                title = note.title,
                depth = depth,
                isCollapsed = false,
                hiddenChildCount = 0,
                children = projectedChildren.map { child -> buildNode(child, depth + 1) },
            )
        }

        return forest.roots
            .filter { it.id in includedIds }
            .map { root -> buildNode(root, depth = 0) }
    }

    private fun aggregateEdges(
        rawEdges: List<RawNoteEdge>,
        anchorByNodeId: Map<NoteId, NoteId>,
    ): List<ProjectedEdge> {
        val counts = mutableMapOf<Pair<NoteId, NoteId>, Int>()
        for (edge in rawEdges) {
            val mappedSource = anchorByNodeId[edge.sourceId] ?: continue
            val mappedTarget = anchorByNodeId[edge.targetId] ?: continue
            if (mappedSource == mappedTarget) continue
            val key = mappedSource to mappedTarget
            counts[key] = (counts[key] ?: 0) + 1
        }
        return counts.entries
            .map { (endpoints, count) ->
                ProjectedEdge(
                    sourceId = endpoints.first,
                    targetId = endpoints.second,
                    linkCount = count,
                )
            }
            .sortedWith(compareBy({ it.sourceId.value }, { it.targetId.value }))
    }
}
