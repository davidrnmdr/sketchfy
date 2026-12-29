package com.sketchify.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val SketchifyJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

@Serializable
data class Note(
    val id: NoteId,
    val parentNoteId: NoteId?,
    val title: String,
    val sortOrder: Double,
    val blocks: List<Block>,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
    val deletedAtEpochMs: Long? = null,
)

@Serializable
sealed interface Block {
    val id: BlockId
    val updatedAtEpochMs: Long
}

@Serializable
enum class TextStyle {
    PARAGRAPH,
    BULLET,
    NUMBERED,
    CHECKLIST,
    QUOTE,
}

@Serializable
@SerialName("heading")
data class HeadingBlock(
    override val id: BlockId,
    val level: Int,
    override val updatedAtEpochMs: Long,
    val text: String,
) : Block

@Serializable
@SerialName("text")
data class TextBlock(
    override val id: BlockId,
    val style: TextStyle,
    override val updatedAtEpochMs: Long,
    val text: String,
) : Block

@Serializable
@SerialName("code")
data class CodeBlock(
    override val id: BlockId,
    override val updatedAtEpochMs: Long,
    val language: String,
    val code: String,
) : Block

@Serializable
@SerialName("image")
data class ImageBlock(
    override val id: BlockId,
    override val updatedAtEpochMs: Long,
    val imageId: ImageId,
    val mimeType: String,
    val widthPx: Int,
    val heightPx: Int,
    val caption: String? = null,
) : Block

@Serializable
@SerialName("ink_canvas")
data class InkCanvasBlock(
    override val id: BlockId,
    override val updatedAtEpochMs: Long,
    val canvasId: CanvasId,
    val logicalWidth: Float = 1000f,
    val logicalHeight: Float = 700f,
    val background: PaperBackground = PaperBackground.GRID,
) : Block
