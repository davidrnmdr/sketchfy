package com.sketchify.domain.model

import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals

class NoteModelsSerializationTest {
    @Test
    fun roundTripsNoteWithAllBlockTypesAndInkCanvas() {
        val note = Note(
            id = NoteId("n-1"),
            parentNoteId = null,
            title = "Linear Algebra",
            sortOrder = 1.0,
            blocks = listOf(
                HeadingBlock(BlockId("b-1"), 1, 100L, "Spectral Theorem"),
                TextBlock(BlockId("b-2"), TextStyle.PARAGRAPH, 100L, "See \$A = Q\\Lambda Q^T\$ and [[note:n-2#b-9]]"),
                CodeBlock(BlockId("b-3"), 100L, "python", "import numpy as np"),
                ImageBlock(BlockId("b-4"), 100L, ImageId("img-1"), "image/png", 800, 600, "Fig 1"),
                InkCanvasBlock(BlockId("b-5"), 100L, CanvasId("c-1"), 1000f, 700f, PaperBackground.GRID),
            ),
            createdAtEpochMs = 100L,
            updatedAtEpochMs = 100L,
            deletedAtEpochMs = null,
        )
        val decoded = SketchifyJson.decodeFromString<Note>(SketchifyJson.encodeToString(note))
        assertEquals(note, decoded)
    }

    @Test
    fun roundTripsInkCanvasDataWithStrokes() {
        val canvas = InkCanvasData(
            canvasId = CanvasId("c-1"),
            strokes = listOf(
                Stroke(
                    id = StrokeId("s-1"),
                    tool = StrokeTool.PEN,
                    colorArgb = 0xFFCDD6F4L.toInt(),
                    baseWidth = 2.5f,
                    points = listOf(
                        StrokePoint(10f, 20f, 0.5f, 0),
                        StrokePoint(15f, 25f, 0.75f, 8),
                    ),
                ),
            ),
            updatedAtEpochMs = 200L,
        )
        val decoded = SketchifyJson.decodeFromString<InkCanvasData>(SketchifyJson.encodeToString(canvas))
        assertEquals(canvas, decoded)
    }
}
