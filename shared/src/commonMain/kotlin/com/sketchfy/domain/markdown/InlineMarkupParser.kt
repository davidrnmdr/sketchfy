package com.sketchfy.domain.markdown

import com.sketchfy.domain.model.BlockId
import com.sketchfy.domain.model.NoteId

sealed interface RichInlineRun

data class PlainText(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
) : RichInlineRun

data class InlineMath(val latex: String) : RichInlineRun

data class DisplayMath(val latex: String) : RichInlineRun

data class NoteLink(
    val targetNoteId: NoteId,
    val targetSectionId: BlockId? = null,
    val displayOverride: String? = null,
) : RichInlineRun

object InlineMarkupParser {
    private const val NOTE_LINK_PREFIX = "[[note:"
    private const val LINK_INTERRUPTED = -2

    fun parse(raw: String): List<RichInlineRun> {
        if (raw.isEmpty()) return emptyList()

        val runs = mutableListOf<RichInlineRun>()
        val plain = StringBuilder()
        var i = 0
        val n = raw.length

        var noMoreDisplayMath = false
        var noMoreInlineMath = false
        var noMoreLinkClose = false
        var noMoreCode = false
        var noMoreBold = false
        var noMoreItalic = false

        fun flushPlain() {
            if (plain.isNotEmpty()) {
                runs += PlainText(plain.toString())
                plain.clear()
            }
        }

        while (i < n) {
            when {
                raw[i] == '\\' && i + 1 < n && raw[i + 1] == '$' -> {
                    plain.append('$')
                    i += 2
                }

                raw.startsWith("$$", i) -> {
                    val closeIdx = if (noMoreDisplayMath) -1 else findUnescaped(raw, "$$", i + 2)
                    if (closeIdx > i + 2) {
                        flushPlain()
                        runs += DisplayMath(raw.substring(i + 2, closeIdx))
                        i = closeIdx + 2
                    } else {
                        if (closeIdx == -1) noMoreDisplayMath = true
                        plain.append("$$")
                        i += 2
                    }
                }

                raw[i] == '$' -> {
                    val closeIdx = if (noMoreInlineMath) -1 else findUnescaped(raw, "$", i + 1)
                    if (closeIdx > i + 1) {
                        flushPlain()
                        runs += InlineMath(raw.substring(i + 1, closeIdx))
                        i = closeIdx + 1
                    } else {
                        if (closeIdx == -1) noMoreInlineMath = true
                        plain.append('$')
                        i += 1
                    }
                }

                !noMoreLinkClose && raw.startsWith(NOTE_LINK_PREFIX, i) -> {
                    val closeIdx = findLinkClose(raw, i + NOTE_LINK_PREFIX.length)
                    when {
                        closeIdx == -1 -> {
                            noMoreLinkClose = true
                            plain.append('[')
                            i += 1
                        }
                        closeIdx == LINK_INTERRUPTED -> {
                            plain.append('[')
                            i += 1
                        }
                        else -> {
                            val link = parseNoteLink(raw.substring(i + NOTE_LINK_PREFIX.length, closeIdx))
                            if (link != null) {
                                flushPlain()
                                runs += link
                                i = closeIdx + 2
                            } else {
                                plain.append('[')
                                i += 1
                            }
                        }
                    }
                }

                raw[i] == '`' -> {
                    val closeIdx = if (noMoreCode) -1 else raw.indexOf('`', i + 1)
                    if (closeIdx > i + 1) {
                        flushPlain()
                        runs += PlainText(raw.substring(i + 1, closeIdx), code = true)
                        i = closeIdx + 1
                    } else {
                        if (closeIdx == -1) noMoreCode = true
                        plain.append('`')
                        i += 1
                    }
                }

                raw.startsWith("**", i) -> {
                    val closeIdx = if (noMoreBold) -1 else raw.indexOf("**", i + 2)
                    if (closeIdx > i + 2) {
                        flushPlain()
                        runs += PlainText(raw.substring(i + 2, closeIdx), bold = true)
                        i = closeIdx + 2
                    } else {
                        if (closeIdx == -1) noMoreBold = true
                        plain.append("**")
                        i += 2
                    }
                }

                raw[i] == '*' -> {
                    val closeIdx = if (noMoreItalic) -1 else raw.indexOf('*', i + 1)
                    if (closeIdx > i + 1) {
                        flushPlain()
                        runs += PlainText(raw.substring(i + 1, closeIdx), italic = true)
                        i = closeIdx + 1
                    } else {
                        if (closeIdx == -1) noMoreItalic = true
                        plain.append('*')
                        i += 1
                    }
                }

                else -> {
                    plain.append(raw[i])
                    i += 1
                }
            }
        }

        flushPlain()
        return runs
    }

    fun extractLinks(raw: String): List<NoteLink> =
        parse(raw).filterIsInstance<NoteLink>()

    private fun findUnescaped(raw: String, delimiter: String, startIndex: Int): Int {
        var j = startIndex
        val n = raw.length
        while (j < n) {
            if (raw[j] == '\\' && j + 1 < n && (raw[j + 1] == '$' || raw[j + 1] == '\\')) {
                j += 2
            } else if (raw.startsWith(delimiter, j)) {
                return j
            } else {
                j += 1
            }
        }
        return -1
    }

    private fun findLinkClose(raw: String, startIndex: Int): Int {
        var j = startIndex
        val n = raw.length
        while (j < n) {
            when {
                raw.startsWith("]]", j) -> return j
                raw.startsWith("[[", j) || raw[j] == '\n' -> return LINK_INTERRUPTED
                else -> j += 1
            }
        }
        return -1
    }

    private fun parseNoteLink(body: String): NoteLink? {
        val pipeIdx = body.indexOf('|')
        val targetPart: String
        val displayOverride: String?
        if (pipeIdx != -1) {
            targetPart = body.substring(0, pipeIdx)
            val label = body.substring(pipeIdx + 1)
            if (label.isEmpty()) return null
            displayOverride = label
        } else {
            targetPart = body
            displayOverride = null
        }

        val hashIdx = targetPart.indexOf('#')
        val noteIdStr: String
        val sectionIdStr: String?
        if (hashIdx != -1) {
            noteIdStr = targetPart.substring(0, hashIdx)
            sectionIdStr = targetPart.substring(hashIdx + 1)
            if (sectionIdStr.isEmpty() || sectionIdStr.contains('#') || sectionIdStr.any(Char::isWhitespace)) {
                return null
            }
        } else {
            noteIdStr = targetPart
            sectionIdStr = null
        }

        if (noteIdStr.isEmpty() || noteIdStr.any(Char::isWhitespace)) return null

        return NoteLink(
            targetNoteId = NoteId(noteIdStr),
            targetSectionId = sectionIdStr?.let(::BlockId),
            displayOverride = displayOverride,
        )
    }
}
