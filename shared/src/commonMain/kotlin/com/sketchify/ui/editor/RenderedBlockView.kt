package com.sketchify.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hrm.latex.parser.LatexParser
import com.hrm.latex.renderer.Latex
import com.hrm.latex.renderer.model.LatexConfig
import com.hrm.latex.renderer.model.LatexTheme
import com.sketchify.data.ResolvedLink
import com.sketchify.domain.markdown.DisplayMath
import com.sketchify.domain.markdown.InlineMarkupParser
import com.sketchify.domain.markdown.InlineMath
import com.sketchify.domain.markdown.NoteLink
import com.sketchify.domain.markdown.PlainText
import com.sketchify.domain.markdown.RichInlineRun
import com.sketchify.domain.model.BlockId
import com.sketchify.domain.model.NoteId
import com.sketchify.ui.theme.SketchifyColors
import com.sketchify.ui.theme.SketchifyTheme

sealed interface LatexRenderResult {
    data class Ok(val latex: String) : LatexRenderResult
    data class Fallback(val rawText: String, val reason: String) : LatexRenderResult
}

fun safePrepareLatex(latex: String): LatexRenderResult {
    val trimmed = latex.trim()
    if (trimmed.isEmpty()) {
        return LatexRenderResult.Fallback(latex, "Empty LaTeX formula")
    }
    validateBraces(trimmed)?.let { return LatexRenderResult.Fallback(latex, it) }
    validateLeftRight(trimmed)?.let { return LatexRenderResult.Fallback(latex, it) }
    validateEnvironments(trimmed)?.let { return LatexRenderResult.Fallback(latex, it) }

    return try {
        val parseResult = LatexParser().parseWithDiagnostics(trimmed)
        val firstError = parseResult.errors.firstOrNull()
        if (firstError != null) {
            LatexRenderResult.Fallback(latex, firstError.message)
        } else {
            LatexRenderResult.Ok(trimmed)
        }
    } catch (t: Throwable) {
        LatexRenderResult.Fallback(latex, t.message ?: "LaTeX parse failure")
    }
}

private fun isEscaped(text: String, index: Int): Boolean {
    var backslashes = 0
    var j = index - 1
    while (j >= 0 && text[j] == '\\') {
        backslashes++
        j--
    }
    return backslashes % 2 == 1
}

private fun validateBraces(text: String): String? {
    var depth = 0
    for (i in text.indices) {
        if (isEscaped(text, i)) continue
        when (text[i]) {
            '{' -> depth++
            '}' -> {
                if (depth == 0) return "Unbalanced closing brace '}'"
                depth--
            }
        }
    }
    return if (depth != 0) "Unbalanced opening brace '{'" else null
}

private fun validateLeftRight(text: String): String? {
    var depth = 0
    var i = 0
    val n = text.length
    while (i < n) {
        if (text[i] == '\\' && !isEscaped(text, i)) {
            val start = i + 1
            var end = start
            while (end < n && text[end].isLetter()) end++
            when (text.substring(start, end)) {
                "left" -> depth++
                "right" -> {
                    if (depth == 0) return "Unmatched \\right delimiter"
                    depth--
                }
            }
            i = if (end > start) end else i + 1
        } else {
            i++
        }
    }
    return if (depth != 0) "Unmatched \\left delimiter" else null
}

private fun validateEnvironments(text: String): String? {
    val stack = ArrayDeque<String>()
    var i = 0
    val n = text.length
    while (i < n) {
        if (text[i] == '\\' && !isEscaped(text, i)) {
            val isBegin = text.startsWith("\\begin{", i)
            val isEnd = !isBegin && text.startsWith("\\end{", i)
            if (isBegin || isEnd) {
                val nameStart = i + if (isBegin) 7 else 5
                val close = text.indexOf('}', nameStart)
                if (close == -1) return "Unclosed environment name"
                val envName = text.substring(nameStart, close).trim()
                if (envName.isEmpty()) return "Empty environment name"
                if (isBegin) {
                    stack.addLast(envName)
                } else {
                    val expected = stack.removeLastOrNull()
                    if (expected != envName) {
                        return "Mismatched \\end{$envName} (expected ${expected ?: "none"})"
                    }
                }
                i = close + 1
                continue
            }
        }
        i++
    }
    return if (stack.isNotEmpty()) "Unclosed \\begin{${stack.last()}} environment" else null
}

@Composable
fun RenderedBlockView(
    rawText: String,
    isHeadingLevel: Int?,
    resolveLink: (NoteId, BlockId?) -> ResolvedLink,
    onClickLink: (NoteId, BlockId?) -> Unit,
    onRequestEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SketchifyTheme.colors
    val runs = remember(rawText) { InlineMarkupParser.parse(rawText) }
    val baseStyle = remember(isHeadingLevel, colors.text) { textStyleForHeading(isHeadingLevel, colors.text) }
    val interactionSource = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 24.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onRequestEdit,
            ),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (runs.isEmpty()) return@Column

        val segments = remember(runs) { partitionBlockSegments(runs) }
        segments.forEach { segment ->
            when (segment) {
                is BlockSegment.Display -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        SafeLatexView(
                            latex = segment.math.latex,
                            fontSize = (baseStyle.fontSize.value + 3f).sp,
                        )
                    }
                }

                is BlockSegment.Inline -> {
                    if (segment.runs.all { it is PlainText }) {
                        Text(
                            text = buildPlainAnnotatedString(segment.runs.filterIsInstance<PlainText>(), colors),
                            style = baseStyle,
                        )
                    } else {
                        FlowRow(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            segment.runs.forEach { run ->
                                when (run) {
                                    is PlainText -> InlinePlainTextRun(run = run, baseStyle = baseStyle)
                                    is InlineMath -> Box(modifier = Modifier.padding(horizontal = 2.dp)) {
                                        SafeLatexView(
                                            latex = run.latex,
                                            fontSize = baseStyle.fontSize,
                                        )
                                    }
                                    is NoteLink -> Box(modifier = Modifier.padding(horizontal = 2.dp)) {
                                        NoteLinkChip(
                                            link = run,
                                            resolved = resolveLink(run.targetNoteId, run.targetSectionId),
                                            onClick = { onClickLink(run.targetNoteId, run.targetSectionId) },
                                        )
                                    }
                                    is DisplayMath -> Unit
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private sealed interface BlockSegment {
    data class Display(val math: DisplayMath) : BlockSegment
    data class Inline(val runs: List<RichInlineRun>) : BlockSegment
}

private fun partitionBlockSegments(runs: List<RichInlineRun>): List<BlockSegment> {
    val result = mutableListOf<BlockSegment>()
    val inlineBuffer = mutableListOf<RichInlineRun>()
    fun flushInline() {
        if (inlineBuffer.isNotEmpty()) {
            result += BlockSegment.Inline(inlineBuffer.toList())
            inlineBuffer.clear()
        }
    }
    for (run in runs) {
        if (run is DisplayMath) {
            flushInline()
            result += BlockSegment.Display(run)
        } else {
            inlineBuffer += run
        }
    }
    flushInline()
    return result
}

private fun textStyleForHeading(level: Int?, textColor: Color): TextStyle = when (level) {
    1 -> TextStyle(color = textColor, fontSize = 26.sp, fontWeight = FontWeight.Bold, lineHeight = 34.sp)
    2 -> TextStyle(color = textColor, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, lineHeight = 28.sp)
    3 -> TextStyle(color = textColor, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, lineHeight = 25.sp)
    4, 5, 6 -> TextStyle(color = textColor, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp)
    else -> TextStyle(color = textColor, fontSize = 15.sp, fontWeight = FontWeight.Normal, lineHeight = 22.sp)
}

private fun buildPlainAnnotatedString(runs: List<PlainText>, colors: SketchifyColors): AnnotatedString = buildAnnotatedString {
    for (run in runs) {
        val start = length
        append(run.text)
        val end = length
        when {
            run.code -> addStyle(
                SpanStyle(
                    fontFamily = FontFamily.Monospace,
                    background = colors.surface0,
                    color = colors.warm,
                ),
                start,
                end,
            )
            run.bold -> addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, end)
            run.italic -> addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, end)
        }
    }
}

internal fun splitInlineTokens(text: String): List<String> {
    if (text.isEmpty()) return emptyList()
    val tokens = mutableListOf<String>()
    var i = 0
    val n = text.length
    if (text[0].isWhitespace()) {
        while (i < n && text[i].isWhitespace()) i++
        tokens += text.substring(0, i)
    }
    while (i < n) {
        val start = i
        while (i < n && !text[i].isWhitespace()) i++
        while (i < n && text[i].isWhitespace()) i++
        tokens += text.substring(start, i)
    }
    return tokens
}

@Composable
private fun InlinePlainTextRun(run: PlainText, baseStyle: TextStyle) {
    val colors = SketchifyTheme.colors
    if (run.code) {
        Text(
            text = run.text,
            style = baseStyle.copy(
                fontFamily = FontFamily.Monospace,
                color = colors.warm,
            ),
            modifier = Modifier
                .background(colors.surface0, RoundedCornerShape(4.dp))
                .padding(horizontal = 4.dp, vertical = 1.dp),
        )
    } else {
        val styled = baseStyle.copy(
            fontWeight = if (run.bold) FontWeight.Bold else baseStyle.fontWeight,
            fontStyle = if (run.italic) FontStyle.Italic else FontStyle.Normal,
        )
        val tokens = remember(run.text) { splitInlineTokens(run.text) }
        tokens.forEach { token ->
            Text(text = token, style = styled)
        }
    }
}

@Composable
private fun SafeLatexView(latex: String, fontSize: TextUnit) {
    val colors = SketchifyTheme.colors
    val prepared = remember(latex) { safePrepareLatex(latex) }
    when (prepared) {
        is LatexRenderResult.Ok -> {
            val config = remember(fontSize, colors.text, colors.isDark) {
                LatexConfig(
                    fontSize = fontSize,
                    theme = if (colors.isDark) {
                        LatexTheme.dark(
                            color = colors.text,
                            backgroundColor = Color.Transparent,
                        )
                    } else {
                        LatexTheme.light(
                            color = colors.text,
                            backgroundColor = Color.Transparent,
                        )
                    },
                )
            }
            Latex(
                latex = prepared.latex,
                config = config,
                isDarkTheme = colors.isDark,
            )
        }

        is LatexRenderResult.Fallback -> {
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = colors.danger.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, colors.danger.copy(alpha = 0.45f)),
            ) {
                Text(
                    text = prepared.rawText,
                    color = colors.danger,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun NoteLinkChip(
    link: NoteLink,
    resolved: ResolvedLink,
    onClick: () -> Unit,
) {
    val colors = SketchifyTheme.colors
    val label = link.displayOverride ?: resolved.title
    val textColor = if (resolved.isResolved) colors.blue else colors.danger
    val backgroundColor = if (resolved.isResolved) {
        colors.blue.copy(alpha = 0.14f)
    } else {
        colors.danger.copy(alpha = 0.12f)
    }
    val borderColor = if (resolved.isResolved) {
        colors.blue.copy(alpha = 0.35f)
    } else {
        colors.overlay1.copy(alpha = 0.5f)
    }

    Surface(
        shape = RoundedCornerShape(6.dp),
        color = backgroundColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}
