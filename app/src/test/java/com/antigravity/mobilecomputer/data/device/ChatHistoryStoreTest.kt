package com.antigravity.mobilecomputer.data.device

import com.antigravity.mobilecomputer.data.gemini.ChatMessage
import com.antigravity.mobilecomputer.data.gemini.ChatRole
import com.antigravity.mobilecomputer.data.gemini.ToolExecutionCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ChatHistoryStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun load_whenMissingOrEmpty_returnsEmptyList() {
        val file = File(tempFolder.root, "chat_history.json")
        val store = ChatHistoryStore(file)
        assertTrue(store.load().isEmpty())

        file.writeText("")
        assertTrue(store.load().isEmpty())
    }

    @Test
    fun saveAndLoad_roundTripsMessagesAndToolCardsAndClearRemovesFile() {
        val file = File(tempFolder.root, "chat_history.json")
        val store = ChatHistoryStore(file)
        val input = listOf(
            ChatMessage(
                id = "m1",
                role = ChatRole.USER,
                text = "Check phone health",
                timestampMs = 1000L,
                attachmentNames = listOf("log.txt")
            ),
            ChatMessage(
                id = "m2",
                role = ChatRole.ASSISTANT,
                text = "Battery is 80%",
                toolCards = listOf(
                    ToolExecutionCard(title = "get_device_health", detail = "80%, Good", isError = false)
                ),
                timestampMs = 2000L
            )
        )

        store.save(input)
        val loaded = store.load()
        assertEquals(2, loaded.size)
        assertEquals("m1", loaded[0].id)
        assertEquals(ChatRole.USER, loaded[0].role)
        assertEquals(listOf("log.txt"), loaded[0].attachmentNames)
        assertEquals("m2", loaded[1].id)
        assertEquals(ChatRole.ASSISTANT, loaded[1].role)
        assertEquals(1, loaded[1].toolCards.size)
        assertEquals("get_device_health", loaded[1].toolCards[0].title)
        assertEquals("80%, Good", loaded[1].toolCards[0].detail)

        store.clear()
        assertTrue(store.load().isEmpty())
    }
}
