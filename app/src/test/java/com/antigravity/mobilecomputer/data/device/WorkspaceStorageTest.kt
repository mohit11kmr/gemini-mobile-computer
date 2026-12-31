package com.antigravity.mobilecomputer.data.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkspaceStorageTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun writeReadListAndExists_roundTripsTextFile() {
        val storage = WorkspaceStorage(tempFolder.newFolder("workspace"))
        assertFalse(storage.exists("notes.txt"))

        val info = storage.writeText("notes.txt", "Hello Mobile Computer")
        assertEquals("notes.txt", info.name)
        assertTrue(storage.exists("notes.txt"))
        assertEquals("Hello Mobile Computer", storage.readText("notes.txt"))

        val listed = storage.listFiles()
        assertEquals(1, listed.size)
        assertEquals("notes.txt", listed[0].name)
    }

    @Test
    fun readText_truncatesAboveMaxChars() {
        val storage = WorkspaceStorage(tempFolder.newFolder("workspace"))
        storage.writeText("big.txt", "abcdefghij")
        val content = storage.readText("big.txt", maxChars = 5)
        assertTrue(content.startsWith("abcde"))
        assertTrue(content.contains("truncated"))
    }

    @Test
    fun resolveSafeFile_rejectsTraversalAbsoluteSubdirBlankAndNullByte() {
        val storage = WorkspaceStorage(tempFolder.newFolder("workspace"))
        val badNames = listOf(
            "../evil.txt",
            "/etc/passwd",
            "sub/dir.txt",
            "sub\\dir.txt",
            "",
            "   ",
            "bad\u0000name.txt"
        )
        for (bad in badNames) {
            var rejected = false
            try {
                storage.resolveSafeFile(bad)
            } catch (e: IllegalArgumentException) {
                rejected = true
            } catch (e: SecurityException) {
                rejected = true
            }
            assertTrue("Expected rejection for '$bad'", rejected)
        }
    }
}
