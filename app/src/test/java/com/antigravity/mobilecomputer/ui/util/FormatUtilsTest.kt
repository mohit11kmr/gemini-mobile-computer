package com.antigravity.mobilecomputer.ui.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatUtilsTest {

    @Test
    fun parseMarkdownBlocks_separatesTextAndCodeFencesCleanly() {
        val sample = """
            Battery check:
            ```python
            print(42)
            ```
            Done!
        """.trimIndent()

        val blocks = MarkdownParser.splitBlocks(sample)
        assertEquals(3, blocks.size)
        assertTrue(blocks[0] is MarkdownBlock.Prose)
        assertEquals("Battery check:", (blocks[0] as MarkdownBlock.Prose).text)
        assertTrue(blocks[1] is MarkdownBlock.Code)
        val codeBlock = blocks[1] as MarkdownBlock.Code
        assertEquals("python", codeBlock.language)
        assertEquals("print(42)", codeBlock.code)
        assertTrue(blocks[2] is MarkdownBlock.Prose)
        assertEquals("Done!", (blocks[2] as MarkdownBlock.Prose).text)
    }

    @Test
    fun parseInlineSpans_stripsRawBoldBackticksAndFormatsBulletsAndHeadings() {
        val input = """
            ### Summary
            1. **Battery:** 62% (`Good`)
            - **Storage:** *57.9 GB* free
        """.trimIndent()

        val parsed = MarkdownParser.parseProseFormatting(input)
        assertFalse(parsed.displayText.contains("**"))
        assertFalse(parsed.displayText.contains("###"))
        assertFalse(parsed.displayText.contains("`"))
        assertTrue(parsed.displayText.contains("Summary"))
        assertTrue(parsed.displayText.contains("Battery: 62% (Good)"))
        assertTrue(parsed.displayText.contains("• Storage: 57.9 GB free"))
        assertTrue(parsed.boldRanges.any { r ->
            parsed.displayText.substring(r.first, r.last + 1) == "Battery:"
        })
        assertTrue(parsed.codeRanges.any { r ->
            parsed.displayText.substring(r.first, r.last + 1) == "Good"
        })
        assertTrue(parsed.italicRanges.any { r ->
            parsed.displayText.substring(r.first, r.last + 1) == "57.9 GB"
        })
    }

    @Test
    fun formatByteSize_andShortModelBadge_formatHumanReadableText() {
        assertEquals("512 B", UiFormatters.formatByteSize(512L))
        assertEquals("1.5 KB", UiFormatters.formatByteSize(1536L))
        assertEquals("2.5 MB", UiFormatters.formatByteSize(2_621_440L))

        assertEquals("4 Hydrogen", UiFormatters.shortModelBadge("gemini-4-hydrogen"))
        assertEquals("3.5 Flash-Lite", UiFormatters.shortModelBadge("gemini-3.5-flash-lite"))
        assertEquals("4 Carbon", UiFormatters.shortModelBadge("gemini-4-carbon"))

        assertTrue(UiFormatters.isErrorBubbleText("Error: Rate limit exceeded (429)"))
        assertTrue(UiFormatters.isErrorBubbleText("Screen automation failed: Quota exceeded"))
        assertFalse(UiFormatters.isErrorBubbleText("Battery 62% hai, sab normal hai."))
    }
}
