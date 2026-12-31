package com.antigravity.mobilecomputer.data.device

import com.antigravity.mobilecomputer.data.gemini.ChatMessage
import com.antigravity.mobilecomputer.data.gemini.ChatRole
import com.antigravity.mobilecomputer.data.gemini.ToolExecutionCard
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class ChatHistoryStore(private val historyFile: File) {

    fun load(): List<ChatMessage> {
        if (!historyFile.exists()) return emptyList()
        val raw = historyFile.readText(Charsets.UTF_8).trim()
        if (raw.isEmpty()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<ChatMessage>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val roleStr = obj.optString("role", "USER")
                val role = runCatching { ChatRole.valueOf(roleStr) }.getOrDefault(ChatRole.USER)
                val cardsArr = obj.optJSONArray("toolCards") ?: JSONArray()
                val cards = mutableListOf<ToolExecutionCard>()
                for (j in 0 until cardsArr.length()) {
                    val c = cardsArr.optJSONObject(j) ?: continue
                    cards.add(
                        ToolExecutionCard(
                            title = c.optString("title", ""),
                            detail = c.optString("detail", ""),
                            isError = c.optBoolean("isError", false)
                        )
                    )
                }
                val attArr = obj.optJSONArray("attachmentNames") ?: JSONArray()
                val attachments = mutableListOf<String>()
                for (k in 0 until attArr.length()) {
                    val name = attArr.optString(k, "")
                    if (name.isNotBlank()) attachments.add(name)
                }
                list.add(
                    ChatMessage(
                        id = obj.optString("id", "msg_$i"),
                        role = role,
                        text = obj.optString("text", ""),
                        toolCards = cards,
                        timestampMs = obj.optLong("timestampMs", 0L),
                        attachmentNames = attachments
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun save(messages: List<ChatMessage>) {
        historyFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
        val trimmed = if (messages.size > MAX_MESSAGES) messages.takeLast(MAX_MESSAGES) else messages
        val arr = JSONArray()
        for (m in trimmed) {
            val cardsArr = JSONArray()
            for (c in m.toolCards) {
                cardsArr.put(JSONObject().apply {
                    put("title", c.title)
                    put("detail", c.detail)
                    put("isError", c.isError)
                })
            }
            arr.put(JSONObject().apply {
                put("id", m.id)
                put("role", m.role.name)
                put("text", m.text)
                put("timestampMs", m.timestampMs)
                put("toolCards", cardsArr)
                put("attachmentNames", JSONArray(m.attachmentNames))
            })
        }
        historyFile.writeText(arr.toString(), Charsets.UTF_8)
    }

    fun clear() {
        if (historyFile.exists()) {
            historyFile.delete()
        }
    }

    companion object {
        private const val MAX_MESSAGES = 100
    }
}
