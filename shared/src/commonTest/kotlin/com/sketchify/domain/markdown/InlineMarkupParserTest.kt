package com.sketchify.domain.markdown

import com.sketchify.domain.model.BlockId
import com.sketchify.domain.model.NoteId
import kotlin.test.Test
import kotlin.test.assertEquals

class InlineMarkupParserTest {

    @Test
    fun emptyInputReturnsEmptyList() {
        assertEquals(emptyList(), InlineMarkupParser.parse(""))
        assertEquals(emptyList(), InlineMarkupParser.extractLinks(""))
    }

    @Test
    fun parsesPlainTextAndInlineFormatting() {
        val runs = InlineMarkupParser.parse("Hello **bold** and *italic* and `code`!")
        assertEquals(
            listOf(
                PlainText("Hello "),
                PlainText("bold", bold = true),
                PlainText(" and "),
                PlainText("italic", italic = true),
                PlainText(" and "),
                PlainText("code", code = true),
                PlainText("!"),
            ),
            runs,
        )
    }

    @Test
    fun parsesInlineAndDisplayMath() {
        val inlineRuns = InlineMarkupParser.parse("Circle: \$x^2 + y^2 = r^2\$")
        assertEquals(
            listOf(
                PlainText("Circle: "),
                InlineMath("x^2 + y^2 = r^2"),
            ),
            inlineRuns,
        )

        val displayRuns = InlineMarkupParser.parse("\$\$\\int_0^1 f(x)\\,dx\$\$")
        assertEquals(
            listOf(
                DisplayMath("\\int_0^1 f(x)\\,dx"),
            ),
            displayRuns,
        )
    }

    @Test
    fun handlesEscapedDollarSignAsLiteralText() {
        val runs = InlineMarkupParser.parse("Cost is \\\$5 and \\\$10 total")
        assertEquals(
            listOf(PlainText("Cost is \$5 and \$10 total")),
            runs,
        )
    }

    @Test
    fun handlesBackslashesBeforeMathClosingDelimiters() {
        assertEquals(
            listOf(DisplayMath("a \\\\")),
            InlineMarkupParser.parse("\$\$a \\\\\$\$"),
        )
        assertEquals(
            listOf(InlineMath("a\\\\")),
            InlineMarkupParser.parse("\$a\\\\\$"),
        )
        assertEquals(
            listOf(InlineMath("\\text{price } \\\$5")),
            InlineMarkupParser.parse("\$\\text{price } \\\$5\$"),
        )
        assertEquals(
            listOf(InlineMath("a\\\\\\\$b")),
            InlineMarkupParser.parse("\$a\\\\\\\$b\$"),
        )
    }

    @Test
    fun parsesStableIdLinksWithOptionalSectionAndDisplayOverride() {
        val raw = "See [[note:n-1]], [[note:n-1#b-9]], [[note:n-1|Linear]], and [[note:n-1#b-9|Spectral]]."
        val runs = InlineMarkupParser.parse(raw)
        assertEquals(
            listOf(
                PlainText("See "),
                NoteLink(NoteId("n-1"), null, null),
                PlainText(", "),
                NoteLink(NoteId("n-1"), BlockId("b-9"), null),
                PlainText(", "),
                NoteLink(NoteId("n-1"), null, "Linear"),
                PlainText(", and "),
                NoteLink(NoteId("n-1"), BlockId("b-9"), "Spectral"),
                PlainText("."),
            ),
            runs,
        )

        assertEquals(
            listOf(
                NoteLink(NoteId("n-1"), null, null),
                NoteLink(NoteId("n-1"), BlockId("b-9"), null),
                NoteLink(NoteId("n-1"), null, "Linear"),
                NoteLink(NoteId("n-1"), BlockId("b-9"), "Spectral"),
            ),
            InlineMarkupParser.extractLinks(raw),
        )
    }

    @Test
    fun fallsBackToPlainTextOnUnclosedAndMalformedDelimiters() {
        val cases = listOf(
            "Unclosed \$x^2",
            "Unclosed \$\$x^2",
            "Malformed [[broken",
            "Empty note id [[note:]]",
            "Empty section id [[note:n-1#]]",
            "Missing note id [[note:#b-1]]",
            "Empty label [[note:n-1|]]",
            "Whitespace id [[note:n 1]]",
            "Unclosed **bold",
            "Unclosed *italic",
            "Unclosed `code",
        )
        for (input in cases) {
            assertEquals(listOf(PlainText(input)), InlineMarkupParser.parse(input), "Failed for input: $input")
            assertEquals(emptyList(), InlineMarkupParser.extractLinks(input), "Links should be empty for: $input")
        }
    }

    @Test
    fun handlesMalformedLinkFollowedByValidLink() {
        val runs = InlineMarkupParser.parse("[[note:bad [[note:n-1#b-2|Good]]")
        assertEquals(
            listOf(
                PlainText("[[note:bad "),
                NoteLink(NoteId("n-1"), BlockId("b-2"), "Good"),
            ),
            runs,
        )
    }

    @Test
    fun handlesRepeatedUnclosedDelimitersInLinearTime() {
        val repeatedLinks = "[[note:abc ".repeat(5_000)
        assertEquals(listOf(PlainText(repeatedLinks)), InlineMarkupParser.parse(repeatedLinks))

        val repeatedMath = "\$".repeat(1) + "a ".repeat(5_000)
        assertEquals(listOf(PlainText(repeatedMath)), InlineMarkupParser.parse(repeatedMath))

        val repeatedDisplayMath = "\$\$ ".repeat(5_000)
        val displayRuns = InlineMarkupParser.parse(repeatedDisplayMath)
        assertEquals(5_000, displayRuns.size)
        assertEquals(DisplayMath(" "), displayRuns.first())
        assertEquals(PlainText(" "), displayRuns.last())
    }

    @Test
    fun treatsEmptyDelimitersAsPlainText() {
        for (input in listOf("\$\$\$\$", "****", "``")) {
            assertEquals(listOf(PlainText(input)), InlineMarkupParser.parse(input), "Failed for empty delimiter: $input")
        }
    }

    @Test
    fun allowsHashInsideLinkDisplayOverride() {
        val runs = InlineMarkupParser.parse("[[note:n-1#b-9|Sec #1]]")
        assertEquals(
            listOf(NoteLink(NoteId("n-1"), BlockId("b-9"), "Sec #1")),
            runs,
        )
    }
}
