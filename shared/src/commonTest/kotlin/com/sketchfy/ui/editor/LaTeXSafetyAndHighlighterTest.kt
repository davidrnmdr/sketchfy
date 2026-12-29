package com.sketchfy.ui.editor

import com.sketchfy.domain.model.BuiltInThemes
import com.sketchfy.ui.theme.CatppuccinMocha
import com.sketchfy.ui.theme.toComposeColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LaTeXSafetyAndHighlighterTest {

    @Test
    fun safePrepareLatexAcceptsValidFormulasAndEscapedBraces() {
        val frac = safePrepareLatex("\\frac{1}{2}")
        val okFrac = assertIs<LatexRenderResult.Ok>(frac)
        assertEquals("\\frac{1}{2}", okFrac.latex)

        val setNotation = safePrepareLatex("\\{a, b\\}")
        val okSet = assertIs<LatexRenderResult.Ok>(setNotation)
        assertEquals("\\{a, b\\}", okSet.latex)

        val env = safePrepareLatex("\\begin{matrix} 1 & 2 \\\\ 3 & 4 \\end{matrix}")
        assertIs<LatexRenderResult.Ok>(env)
    }

    @Test
    fun safePrepareLatexReturnsFallbackForUnbalancedBracesWithoutThrowing() {
        val unclosed = safePrepareLatex("\\frac{1{2}")
        val fallbackUnclosed = assertIs<LatexRenderResult.Fallback>(unclosed)
        assertEquals("\\frac{1{2}", fallbackUnclosed.rawText)
        assertTrue(fallbackUnclosed.reason.isNotBlank())

        val extraClose = safePrepareLatex("x + y}")
        val fallbackExtra = assertIs<LatexRenderResult.Fallback>(extraClose)
        assertEquals("x + y}", fallbackExtra.rawText)
    }

    @Test
    fun safePrepareLatexReturnsFallbackForBlankOrMismatchedDelimitersAndEnvironments() {
        assertIs<LatexRenderResult.Fallback>(safePrepareLatex("   "))
        assertIs<LatexRenderResult.Fallback>(safePrepareLatex("\\left( x + 1"))
        assertIs<LatexRenderResult.Fallback>(safePrepareLatex("x + 1 \\right)"))
        assertIs<LatexRenderResult.Fallback>(safePrepareLatex("\\begin{matrix} a & b \\end{cases}"))
        assertIs<LatexRenderResult.Fallback>(safePrepareLatex("\\begin{aligned} x = 1"))
    }

    @Test
    fun highlightCodeKotlinEmitsDistinctKeywordStringNumberAndCommentSpans() {
        val source = "fun main() { val x = \"hi\" // ok }"
        val highlighted = highlightCode(source, "kotlin")

        assertEquals(source, highlighted.text)

        val keywordColors = highlighted.spanStyles
            .filter { it.item.color == CatppuccinMocha.Mauve }
            .map { source.substring(it.start, it.end) }
        val stringColors = highlighted.spanStyles
            .filter { it.item.color == CatppuccinMocha.Green }
            .map { source.substring(it.start, it.end) }
        val commentColors = highlighted.spanStyles
            .filter { it.item.color == CatppuccinMocha.Overlay1 }
            .map { source.substring(it.start, it.end) }

        assertTrue("fun" in keywordColors && "val" in keywordColors, "Expected keyword spans, got $keywordColors")
        assertTrue("\"hi\"" in stringColors, "Expected string span, got $stringColors")
        assertTrue("// ok }" in commentColors, "Expected comment span, got $commentColors")

        val withNumbers = highlightCode("val n = 42 + 3.14", "kotlin")
        val numberTokens = withNumbers.spanStyles
            .filter { it.item.color == CatppuccinMocha.Peach }
            .map { withNumbers.text.substring(it.start, it.end) }
        assertEquals(listOf("42", "3.14"), numberTokens)
    }

    @Test
    fun highlightCodeSupportsPythonSqlAndPlainText() {
        val py = "def foo(): return 'bar' # comment"
        val pyHighlighted = highlightCode(py, "python")
        assertTrue(pyHighlighted.spanStyles.any { it.item.color == CatppuccinMocha.Mauve && py.substring(it.start, it.end) == "def" })
        assertTrue(pyHighlighted.spanStyles.any { it.item.color == CatppuccinMocha.Green && py.substring(it.start, it.end) == "'bar'" })
        assertTrue(pyHighlighted.spanStyles.any { it.item.color == CatppuccinMocha.Overlay1 && py.substring(it.start, it.end) == "# comment" })

        val sql = "SELECT id FROM notes -- query"
        val sqlHighlighted = highlightCode(sql, "sql")
        assertTrue(sqlHighlighted.spanStyles.any { it.item.color == CatppuccinMocha.Mauve && sql.substring(it.start, it.end) == "SELECT" })
        assertTrue(sqlHighlighted.spanStyles.any { it.item.color == CatppuccinMocha.Overlay1 && sql.substring(it.start, it.end) == "-- query" })

        val plain = highlightCode("fun main() // plain", "text")
        assertEquals("fun main() // plain", plain.text)
        assertTrue(plain.spanStyles.isEmpty())
    }

    @Test
    fun splitInlineTokensPreservesWhitespaceAndPunctuationWithoutExtraGaps() {
        assertEquals(emptyList(), splitInlineTokens(""))
        assertEquals(listOf("."), splitInlineTokens("."))
        assertEquals(listOf("Hello ", "world"), splitInlineTokens("Hello world"))
        assertEquals(listOf(" ", "equals ", "zero."), splitInlineTokens(" equals zero."))

        val sample = "  See  formula: "
        assertEquals(sample, splitInlineTokens(sample).joinToString(""))
    }

    @Test
    fun highlightCodeLatexDerivativeApostropheDoesNotColorRestOfLineAsString() {
        val tex = "\\frac{d}{dx} f'(x) = 2x % derivative"
        val highlighted = highlightCode(tex, "latex")

        val stringSpans = highlighted.spanStyles.filter { it.item.color == CatppuccinMocha.Green }
        assertTrue(stringSpans.isEmpty(), "Expected no string spans in LaTeX derivative, got $stringSpans")

        val keywordSpans = highlighted.spanStyles
            .filter { it.item.color == CatppuccinMocha.Mauve }
            .map { tex.substring(it.start, it.end) }
        assertTrue("\\frac" in keywordSpans, "Expected \\frac keyword span, got $keywordSpans")

        val commentSpans = highlighted.spanStyles
            .filter { it.item.color == CatppuccinMocha.Overlay1 }
            .map { tex.substring(it.start, it.end) }
        assertEquals(listOf("% derivative"), commentSpans)
    }

    @Test
    fun highlightCodeRustLifetimesDoNotColorRestOfLineWhileCharLiteralsStillHighlight() {
        val rust = "fn borrow<'a>(s: &'a str) -> char { let c = 'x'; let nl = '\\n'; c }"
        val highlighted = highlightCode(rust, "rust")

        val stringTokens = highlighted.spanStyles
            .filter { it.item.color == CatppuccinMocha.Green }
            .map { rust.substring(it.start, it.end) }
        assertEquals(listOf("'x'", "'\\n'"), stringTokens)

        val keywordTokens = highlighted.spanStyles
            .filter { it.item.color == CatppuccinMocha.Mauve }
            .map { rust.substring(it.start, it.end) }
        assertTrue("fn" in keywordTokens && "let" in keywordTokens, "Expected fn/let keywords, got $keywordTokens")
    }

    @Test
    fun highlightCodeUsesProvidedThemeColorsForKeywordsNumbersAndComments() {
        val lightColors = BuiltInThemes.DefaultLight.toComposeColors()
        val source = "val x = 1 // c"
        val highlighted = highlightCode(source, "kotlin", lightColors)

        val keywordSpans = highlighted.spanStyles
            .filter { it.item.color == lightColors.primary }
            .map { source.substring(it.start, it.end) }
        val numberSpans = highlighted.spanStyles
            .filter { it.item.color == lightColors.warm }
            .map { source.substring(it.start, it.end) }
        val commentSpans = highlighted.spanStyles
            .filter { it.item.color == lightColors.overlay1 }
            .map { source.substring(it.start, it.end) }

        assertEquals(listOf("val"), keywordSpans)
        assertEquals(listOf("1"), numberSpans)
        assertEquals(listOf("// c"), commentSpans)
        assertTrue(highlighted.spanStyles.none { it.item.color == CatppuccinMocha.Mauve })
        assertTrue(highlighted.spanStyles.none { it.item.color == CatppuccinMocha.Peach })
        assertTrue(highlighted.spanStyles.none { it.item.color == CatppuccinMocha.Overlay1 })
    }
}
