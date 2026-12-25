package com.example.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight

data class SyntaxPalette(
    val plain: Color,
    val keyword: Color,
    val string: Color,
    val comment: Color,
    val annotation: Color,
    val number: Color,
    val tag: Color,
    val searchHighlight: Color,
    val searchHighlightText: Color,
) {
    val plainStyle = SpanStyle(color = plain)
    val keywordStyle = SpanStyle(color = keyword, fontWeight = FontWeight.SemiBold)
    val stringStyle = SpanStyle(color = string)
    val commentStyle = SpanStyle(color = comment)
    val annotationStyle = SpanStyle(color = annotation)
    val numberStyle = SpanStyle(color = number)
    val tagStyle = SpanStyle(color = tag, fontWeight = FontWeight.SemiBold)
    val searchHighlightStyle = SpanStyle(
        background = searchHighlight,
        color = searchHighlightText,
        fontWeight = FontWeight.Bold,
    )
}

/**
 * Lightweight single-line syntax highlighter for Kotlin/KTS, XML, and TOML source files
 * so large files render smoothly inside a virtualized LazyColumn without main-thread stalls.
 */
object CodeSyntaxHighlighter {
    private const val MAX_HIGHLIGHT_LENGTH = 2_000

    private val KOTLIN_KEYWORDS = setOf(
        "package", "import", "class", "interface", "object", "data", "sealed", "enum", "abstract",
        "open", "override", "private", "protected", "internal", "public", "companion", "const",
        "val", "var", "fun", "suspend", "inline", "tailrec", "return", "if", "else", "when",
        "for", "while", "do", "break", "continue", "try", "catch", "finally", "throw",
        "true", "false", "null", "this", "super", "is", "in", "as", "by", "typealias", "get", "set",
    )

    private val KOTLIN_TOKEN_REGEX = Regex(
        """(//.*$)|(/\*.*?\*/)|("(?:\\.|[^"\\])*")|('(?:\\.|[^'\\])*')|(@[A-Za-z_][A-Za-z0-9_]*)|(\b\d+(?:\.\d+)?[fFLl]?\b)|(\b[A-Za-z_][A-Za-z0-9_]*\b)"""
    )
    private val XML_TOKEN_REGEX = Regex(
        """(<!--.*?-->)|("(?:\\.|[^"\\])*")|(</?[A-Za-z0-9_.:-]+|/?>)"""
    )
    private val TOML_TOKEN_REGEX = Regex(
        """(#.*$)|("(?:\\.|[^"\\])*")|(\[[^\]]+\])"""
    )

    fun highlightLine(
        line: String,
        language: String,
        palette: SyntaxPalette,
        searchQuery: String = "",
    ): AnnotatedString {
        if (line.isEmpty()) return AnnotatedString("")
        return buildAnnotatedString {
            append(line)
            addStyle(palette.plainStyle, 0, line.length)

            if (line.length <= MAX_HIGHLIGHT_LENGTH) when (language) {
                "kotlin", "kts" -> {
                    val trimmed = line.trimStart()
                    if (trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                        addStyle(palette.commentStyle, 0, line.length)
                    } else {
                        KOTLIN_TOKEN_REGEX.findAll(line).forEach { match ->
                            val start = match.range.first
                            val end = match.range.last + 1
                            when {
                                match.groups[1] != null || match.groups[2] != null ->
                                    addStyle(palette.commentStyle, start, end)
                                match.groups[3] != null || match.groups[4] != null ->
                                    addStyle(palette.stringStyle, start, end)
                                match.groups[5] != null ->
                                    addStyle(palette.annotationStyle, start, end)
                                match.groups[6] != null ->
                                    addStyle(palette.numberStyle, start, end)
                                match.groups[7] != null && match.value in KOTLIN_KEYWORDS ->
                                    addStyle(palette.keywordStyle, start, end)
                            }
                        }
                    }
                }

                "xml" -> {
                    XML_TOKEN_REGEX.findAll(line).forEach { match ->
                        val start = match.range.first
                        val end = match.range.last + 1
                        when {
                            match.groups[1] != null -> addStyle(palette.commentStyle, start, end)
                            match.groups[2] != null -> addStyle(palette.stringStyle, start, end)
                            match.groups[3] != null -> addStyle(palette.tagStyle, start, end)
                        }
                    }
                }

                "toml" -> {
                    TOML_TOKEN_REGEX.findAll(line).forEach { match ->
                        val start = match.range.first
                        val end = match.range.last + 1
                        when {
                            match.groups[1] != null -> addStyle(palette.commentStyle, start, end)
                            match.groups[2] != null -> addStyle(palette.stringStyle, start, end)
                            match.groups[3] != null -> addStyle(palette.keywordStyle, start, end)
                        }
                    }
                }
            }

            if (searchQuery.isNotBlank()) {
                var fromIndex = 0
                while (fromIndex < line.length) {
                    val found = line.indexOf(searchQuery, startIndex = fromIndex, ignoreCase = true)
                    if (found < 0) break
                    val end = (found + searchQuery.length).coerceAtMost(line.length)
                    if (end > found) {
                        addStyle(palette.searchHighlightStyle, found, end)
                    }
                    fromIndex = end.coerceAtLeast(found + 1)
                }
            }
        }
    }
}
