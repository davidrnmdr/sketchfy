package com.sketchify.ui.editor

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import com.sketchify.domain.model.BuiltInThemes
import com.sketchify.ui.theme.SketchifyColors
import com.sketchify.ui.theme.toComposeColors

val SupportedCodeLanguages: List<String> = listOf(
    "kotlin",
    "python",
    "rust",
    "java",
    "c",
    "cpp",
    "js",
    "ts",
    "sql",
    "bash",
    "latex",
    "text",
)

private enum class SingleQuoteMode {
    STRING,
    RUST_CHAR_ONLY,
    NONE,
}

private data class LanguageSpec(
    val keywords: Set<String>,
    val lineComment: String? = null,
    val blockComment: Boolean = false,
    val backtickStrings: Boolean = false,
    val caseInsensitiveKeywords: Boolean = false,
    val latexCommands: Boolean = false,
    val singleQuoteMode: SingleQuoteMode = SingleQuoteMode.STRING,
)

private val C_STYLE_COMMON = setOf(
    "if", "else", "for", "while", "do", "switch", "case", "default", "break", "continue",
    "return", "struct", "enum", "typedef", "const", "static", "extern", "void", "int",
    "long", "short", "char", "float", "double", "bool", "true", "false", "sizeof", "null", "NULL",
)

private val SPECS: Map<String, LanguageSpec> = mapOf(
    "kotlin" to LanguageSpec(
        keywords = setOf(
            "package", "import", "class", "interface", "object", "fun", "val", "var", "data",
            "sealed", "enum", "annotation", "override", "open", "abstract", "private", "protected",
            "public", "internal", "companion", "suspend", "inline", "reified", "return", "if",
            "else", "when", "for", "while", "do", "try", "catch", "finally", "throw", "is", "as",
            "in", "null", "true", "false", "this", "super", "typealias", "by", "get", "set",
        ),
        lineComment = "//",
        blockComment = true,
    ),
    "python" to LanguageSpec(
        keywords = setOf(
            "def", "class", "return", "if", "elif", "else", "for", "while", "break", "continue",
            "pass", "import", "from", "as", "with", "try", "except", "finally", "raise", "yield",
            "lambda", "and", "or", "not", "in", "is", "None", "True", "False", "async", "await",
            "global", "nonlocal", "assert", "del",
        ),
        lineComment = "#",
    ),
    "rust" to LanguageSpec(
        keywords = setOf(
            "fn", "let", "mut", "const", "static", "struct", "enum", "trait", "impl", "pub",
            "mod", "use", "crate", "super", "self", "Self", "if", "else", "match", "for", "while",
            "loop", "break", "continue", "return", "where", "as", "in", "ref", "move", "async",
            "await", "unsafe", "type", "true", "false",
        ),
        lineComment = "//",
        blockComment = true,
        singleQuoteMode = SingleQuoteMode.RUST_CHAR_ONLY,
    ),
    "java" to LanguageSpec(
        keywords = C_STYLE_COMMON + setOf(
            "package", "import", "class", "interface", "extends", "implements", "new", "this",
            "super", "public", "private", "protected", "final", "abstract", "synchronized",
            "try", "catch", "finally", "throw", "throws", "record", "sealed", "permits", "var",
            "boolean", "byte", "instanceof",
        ),
        lineComment = "//",
        blockComment = true,
    ),
    "c" to LanguageSpec(keywords = C_STYLE_COMMON, lineComment = "//", blockComment = true),
    "cpp" to LanguageSpec(
        keywords = C_STYLE_COMMON + setOf(
            "class", "namespace", "using", "template", "typename", "public", "private", "protected",
            "virtual", "override", "final", "new", "delete", "nullptr", "auto", "constexpr",
            "try", "catch", "throw", "noexcept", "inline", "std",
        ),
        lineComment = "//",
        blockComment = true,
    ),
    "js" to LanguageSpec(
        keywords = setOf(
            "function", "const", "let", "var", "return", "if", "else", "for", "while", "do",
            "switch", "case", "default", "break", "continue", "class", "extends", "new", "this",
            "super", "import", "export", "from", "try", "catch", "finally", "throw", "async",
            "await", "typeof", "instanceof", "in", "of", "null", "undefined", "true", "false",
        ),
        lineComment = "//",
        blockComment = true,
        backtickStrings = true,
    ),
    "ts" to LanguageSpec(
        keywords = setOf(
            "function", "const", "let", "var", "return", "if", "else", "for", "while", "do",
            "switch", "case", "default", "break", "continue", "class", "extends", "implements",
            "interface", "type", "enum", "readonly", "private", "public", "protected", "new",
            "this", "super", "import", "export", "from", "try", "catch", "finally", "throw",
            "async", "await", "as", "is", "keyof", "typeof", "null", "undefined", "true", "false",
        ),
        lineComment = "//",
        blockComment = true,
        backtickStrings = true,
    ),
    "sql" to LanguageSpec(
        keywords = setOf(
            "SELECT", "FROM", "WHERE", "INSERT", "INTO", "VALUES", "UPDATE", "SET", "DELETE",
            "CREATE", "TABLE", "INDEX", "DROP", "ALTER", "JOIN", "LEFT", "RIGHT", "INNER", "OUTER",
            "ON", "GROUP", "BY", "ORDER", "ASC", "DESC", "LIMIT", "OFFSET", "AND", "OR", "NOT",
            "NULL", "IS", "IN", "AS", "DISTINCT", "HAVING", "UNION", "CASE", "WHEN", "THEN", "ELSE", "END",
        ),
        lineComment = "--",
        blockComment = true,
        caseInsensitiveKeywords = true,
    ),
    "bash" to LanguageSpec(
        keywords = setOf(
            "if", "then", "else", "elif", "fi", "for", "in", "do", "done", "while", "until",
            "case", "esac", "function", "return", "exit", "local", "export", "readonly", "echo",
            "true", "false",
        ),
        lineComment = "#",
    ),
    "latex" to LanguageSpec(
        keywords = emptySet(),
        lineComment = "%",
        latexCommands = true,
        singleQuoteMode = SingleQuoteMode.NONE,
    ),
)

private fun normalizeLanguage(language: String): String = when (language.trim().lowercase()) {
    "kt" -> "kotlin"
    "py" -> "python"
    "rs" -> "rust"
    "c++" -> "cpp"
    "javascript" -> "js"
    "typescript" -> "ts"
    "sh", "shell" -> "bash"
    "tex", "math" -> "latex"
    else -> language.trim().lowercase()
}

fun highlightCode(
    source: String,
    language: String,
    colors: SketchifyColors = BuiltInThemes.CatppuccinMocha.toComposeColors(),
): AnnotatedString {
    if (source.isEmpty()) return AnnotatedString("")
    val spec = SPECS[normalizeLanguage(language)] ?: return AnnotatedString(source)
    val keywordStyle = SpanStyle(color = colors.primary)
    val stringStyle = SpanStyle(color = colors.success)
    val numberStyle = SpanStyle(color = colors.warm)
    val commentStyle = SpanStyle(color = colors.overlay1)

    return buildAnnotatedString {
        append(source)
        var i = 0
        val n = source.length
        while (i < n) {
            when {
                spec.lineComment != null && source.startsWith(spec.lineComment, i) -> {
                    val end = source.indexOf('\n', i).let { if (it == -1) n else it }
                    addStyle(commentStyle, i, end)
                    i = end
                }

                spec.blockComment && source.startsWith("/*", i) -> {
                    val close = source.indexOf("*/", i + 2)
                    val end = if (close == -1) n else close + 2
                    addStyle(commentStyle, i, end)
                    i = end
                }

                source[i] == '"' || (spec.backtickStrings && source[i] == '`') -> {
                    val end = scanQuoted(source, i, source[i])
                    addStyle(stringStyle, i, end)
                    i = end
                }

                source[i] == '\'' && spec.singleQuoteMode == SingleQuoteMode.STRING -> {
                    val end = scanQuoted(source, i, '\'')
                    addStyle(stringStyle, i, end)
                    i = end
                }

                source[i] == '\'' && spec.singleQuoteMode == SingleQuoteMode.RUST_CHAR_ONLY -> {
                    val end = scanRustCharLiteral(source, i)
                    if (end != null) {
                        addStyle(stringStyle, i, end)
                        i = end
                    } else {
                        i++
                    }
                }

                spec.latexCommands && source[i] == '\\' && i + 1 < n && source[i + 1].isLetter() -> {
                    var end = i + 2
                    while (end < n && source[end].isLetter()) end++
                    addStyle(keywordStyle, i, end)
                    i = end
                }

                source[i].isDigit() && (i == 0 || !isIdentPart(source[i - 1])) -> {
                    val end = scanNumber(source, i)
                    addStyle(numberStyle, i, end)
                    i = end
                }

                isIdentStart(source[i]) -> {
                    var end = i + 1
                    while (end < n && isIdentPart(source[end])) end++
                    val word = source.substring(i, end)
                    val lookup = if (spec.caseInsensitiveKeywords) word.uppercase() else word
                    if (lookup in spec.keywords) {
                        addStyle(keywordStyle, i, end)
                    }
                    i = end
                }

                else -> i++
            }
        }
    }
}

private fun scanRustCharLiteral(source: String, start: Int): Int? {
    val n = source.length
    if (start + 2 >= n || source[start] != '\'') return null
    val next = source[start + 1]
    if (next == '\'' || next == '\n') return null
    if (next != '\\') {
        return if (source[start + 2] == '\'') start + 3 else null
    }
    if (start + 3 >= n) return null
    val esc = source[start + 2]
    if (esc == 'x' && start + 5 < n && source[start + 5] == '\'') {
        return start + 6
    }
    if (esc == 'u' && start + 3 < n && source[start + 3] == '{') {
        var j = start + 4
        while (j < n && source[j] != '}' && source[j] != '\n' && j - start <= 12) {
            j++
        }
        return if (j < n && source[j] == '}' && j + 1 < n && source[j + 1] == '\'') j + 2 else null
    }
    return if (source[start + 3] == '\'') start + 4 else null
}

private fun scanQuoted(source: String, start: Int, quote: Char): Int {
    var i = start + 1
    val n = source.length
    while (i < n) {
        if (source[i] == '\\' && i + 1 < n) {
            i += 2
        } else if (source[i] == quote) {
            return i + 1
        } else if (source[i] == '\n' && quote != '`') {
            return i
        } else {
            i++
        }
    }
    return n
}

private fun scanNumber(source: String, start: Int): Int {
    var i = start
    val n = source.length
    if (source[i] == '0' && i + 1 < n && (source[i + 1] == 'x' || source[i + 1] == 'X' || source[i + 1] == 'b' || source[i + 1] == 'B')) {
        i += 2
        while (i < n && (source[i].isLetterOrDigit() || source[i] == '_')) i++
        return i
    }
    while (i < n && (source[i].isDigit() || source[i] == '_')) i++
    if (i < n && source[i] == '.' && i + 1 < n && source[i + 1].isDigit()) {
        i++
        while (i < n && (source[i].isDigit() || source[i] == '_')) i++
    }
    if (i < n && (source[i] == 'e' || source[i] == 'E')) {
        var j = i + 1
        if (j < n && (source[j] == '+' || source[j] == '-')) j++
        if (j < n && source[j].isDigit()) {
            i = j
            while (i < n && (source[i].isDigit() || source[i] == '_')) i++
        }
    }
    return i
}

private fun isIdentStart(ch: Char): Boolean = ch.isLetter() || ch == '_'
private fun isIdentPart(ch: Char): Boolean = ch.isLetterOrDigit() || ch == '_'
