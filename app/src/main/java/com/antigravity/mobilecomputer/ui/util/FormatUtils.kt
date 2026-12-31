package com.antigravity.mobilecomputer.ui.util

import java.util.Locale

sealed class MarkdownBlock {
    data class Prose(val text: String) : MarkdownBlock()
    data class Code(val language: String, val code: String) : MarkdownBlock()
}

data class ParsedProse(
    val displayText: String,
    val boldRanges: List<IntRange>,
    val italicRanges: List<IntRange>,
    val codeRanges: List<IntRange>,
    val headingRanges: List<IntRange>
)

object MarkdownParser {

    fun splitBlocks(raw: String): List<MarkdownBlock> {
        if (raw.isBlank()) return listOf(MarkdownBlock.Prose(raw))
        val lines = raw.replace("\r\n", "\n").lines()
        val blocks = mutableListOf<MarkdownBlock>()
        val proseBuf = mutableListOf<String>()
        val codeBuf = mutableListOf<String>()
        var inCode = false
        var codeLang = ""

        fun flushProse() {
            if (proseBuf.isNotEmpty()) {
                val joined = proseBuf.joinToString("\n").trimEnd()
                if (joined.isNotBlank()) {
                    blocks.add(MarkdownBlock.Prose(joined))
                }
                proseBuf.clear()
            }
        }

        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("```")) {
                if (!inCode) {
                    flushProse()
                    inCode = true
                    codeLang = trimmed.removePrefix("```").trim()
                    codeBuf.clear()
                } else {
                    blocks.add(MarkdownBlock.Code(codeLang, codeBuf.joinToString("\n")))
                    inCode = false
                    codeLang = ""
                    codeBuf.clear()
                }
            } else if (inCode) {
                codeBuf.add(line)
            } else {
                proseBuf.add(line)
            }
        }

        if (inCode && codeBuf.isNotEmpty()) {
            blocks.add(MarkdownBlock.Code(codeLang, codeBuf.joinToString("\n")))
        }
        flushProse()

        return if (blocks.isEmpty()) listOf(MarkdownBlock.Prose(raw)) else blocks
    }

    fun parseProseFormatting(raw: String): ParsedProse {
        val sb = StringBuilder()
        val boldRanges = mutableListOf<IntRange>()
        val italicRanges = mutableListOf<IntRange>()
        val codeRanges = mutableListOf<IntRange>()
        val headingRanges = mutableListOf<IntRange>()

        val lines = raw.replace("\r\n", "\n").lines()
        lines.forEachIndexed { idx, originalLine ->
            if (idx > 0) sb.append('\n')
            val lineStart = sb.length

            val headingMatch = HEADING_REGEX.matchEntire(originalLine)
            if (headingMatch != null) {
                val content = headingMatch.groupValues[2]
                appendInlineMarkdown(content, sb, boldRanges, italicRanges, codeRanges)
                val lineEnd = sb.length
                if (lineEnd > lineStart) {
                    headingRanges.add(lineStart until lineEnd)
                    boldRanges.add(lineStart until lineEnd)
                }
            } else {
                val bulletMatch = BULLET_REGEX.matchEntire(originalLine)
                val effectiveLine = if (bulletMatch != null) {
                    val indent = if (bulletMatch.groupValues[1].length >= 2) "  " else ""
                    "$indent• ${bulletMatch.groupValues[2]}"
                } else {
                    originalLine
                }
                appendInlineMarkdown(effectiveLine, sb, boldRanges, italicRanges, codeRanges)
            }
        }

        return ParsedProse(
            displayText = sb.toString(),
            boldRanges = boldRanges,
            italicRanges = italicRanges,
            codeRanges = codeRanges,
            headingRanges = headingRanges
        )
    }

    private fun appendInlineMarkdown(
        line: String,
        sb: StringBuilder,
        boldRanges: MutableList<IntRange>,
        italicRanges: MutableList<IntRange>,
        codeRanges: MutableList<IntRange>
    ) {
        var i = 0
        val n = line.length
        while (i < n) {
            if (line[i] == '`') {
                val close = line.indexOf('`', i + 1)
                if (close > i + 1) {
                    val start = sb.length
                    sb.append(line, i + 1, close)
                    codeRanges.add(start until sb.length)
                    i = close + 1
                    continue
                }
            }
            if (i + 1 < n && line[i] == '*' && line[i + 1] == '*') {
                val close = line.indexOf("**", i + 2)
                if (close > i + 2) {
                    val start = sb.length
                    appendInlineMarkdown(line.substring(i + 2, close), sb, boldRanges, italicRanges, codeRanges)
                    if (sb.length > start) {
                        boldRanges.add(start until sb.length)
                    }
                    i = close + 2
                    continue
                }
            }
            if (i + 1 < n && line[i] == '_' && line[i + 1] == '_') {
                val close = line.indexOf("__", i + 2)
                if (close > i + 2) {
                    val start = sb.length
                    appendInlineMarkdown(line.substring(i + 2, close), sb, boldRanges, italicRanges, codeRanges)
                    if (sb.length > start) {
                        boldRanges.add(start until sb.length)
                    }
                    i = close + 2
                    continue
                }
            }
            if (line[i] == '*' && (i + 1 >= n || !line[i + 1].isWhitespace())) {
                val close = findClosingSingleStar(line, i + 1)
                if (close > i + 1) {
                    val start = sb.length
                    appendInlineMarkdown(line.substring(i + 1, close), sb, boldRanges, italicRanges, codeRanges)
                    if (sb.length > start) {
                        italicRanges.add(start until sb.length)
                    }
                    i = close + 1
                    continue
                }
            }
            sb.append(line[i])
            i++
        }
    }

    private fun findClosingSingleStar(line: String, startFrom: Int): Int {
        var idx = startFrom
        while (idx < line.length) {
            if (line[idx] == '*' && (idx == 0 || !line[idx - 1].isWhitespace())) {
                if (idx + 1 >= line.length || line[idx + 1] != '*') {
                    return idx
                }
            }
            idx++
        }
        return -1
    }

    private val HEADING_REGEX = Regex("""^\s{0,3}(#{1,4})\s+(.+)$""")
    private val BULLET_REGEX = Regex("""^(\s*)[-*+]\s+(.+)$""")
}

object UiFormatters {

    fun formatByteSize(bytes: Long): String {
        if (bytes < 0) return "0 B"
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        }
    }

    fun shortModelBadge(modelId: String): String = when (modelId) {
        "gemini-4-hydrogen" -> "4 Hydrogen"
        "gemini-3.8-flash" -> "3.8 Flash"
        "gemini-3.5-flash-lite" -> "3.5 Flash-Lite"
        "gemini-4-neon" -> "4 Neon"
        "gemini-4-carbon" -> "4 Carbon"
        else -> modelId.removePrefix("gemini-")
    }

    fun isErrorBubbleText(text: String): Boolean {
        val trimmed = text.trim()
        return trimmed.startsWith("Error:") ||
            trimmed.startsWith("Screen automation failed:") ||
            trimmed.startsWith("Gemini interaction failed") ||
            trimmed.startsWith("Rate limit or quota exceeded (429)")
    }

    fun fileTypeBadge(filename: String): String {
        val ext = filename.substringAfterLast('.', "").uppercase()
        return when {
            ext.isBlank() -> "TXT"
            ext.length > 4 -> ext.take(4)
            else -> ext
        }
    }
}
