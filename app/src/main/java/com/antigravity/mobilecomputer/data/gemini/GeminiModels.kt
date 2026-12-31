package com.antigravity.mobilecomputer.data.gemini

object SupportedGeminiModels {
    const val DEFAULT_MODEL = "gemini-4-hydrogen"

    val ALL: List<String> = listOf(
        "gemini-4-hydrogen",
        "gemini-3.8-flash",
        "gemini-3.5-flash-lite",
        "gemini-4-neon",
        "gemini-4-carbon"
    )

    fun labelFor(model: String): String = when (model) {
        "gemini-4-hydrogen" -> "Gemini 4 Hydrogen (Default • Free Tier)"
        "gemini-3.8-flash" -> "Gemini 3.8 Flash (Agentic • Free Tier)"
        "gemini-3.5-flash-lite" -> "Gemini 3.5 Flash-Lite (Lowest Cost • Free Tier)"
        "gemini-4-neon" -> "Gemini 4 Neon (Paid Tier Only)"
        "gemini-4-carbon" -> "Gemini 4 Carbon (Deep Reasoning • Paid Tier Only)"
        else -> model
    }
}

sealed class InputAttachment {
    abstract val name: String

    data class TextFile(
        override val name: String,
        val content: String
    ) : InputAttachment()

    data class Image(
        override val name: String,
        val mimeType: String,
        val base64Data: String
    ) : InputAttachment()

    data class Document(
        override val name: String,
        val mimeType: String,
        val base64Data: String
    ) : InputAttachment()
}

data class ToolExecutionCard(
    val title: String,
    val detail: String,
    val isError: Boolean = false
)

enum class ChatRole {
    USER,
    ASSISTANT,
    SYSTEM
}

data class ChatMessage(
    val id: String,
    val role: ChatRole,
    val text: String,
    val toolCards: List<ToolExecutionCard> = emptyList(),
    val timestampMs: Long = System.currentTimeMillis(),
    val attachmentNames: List<String> = emptyList()
)

data class SafetyDecisionInfo(
    val decision: String,
    val explanation: String
)

data class FunctionCallInfo(
    val id: String,
    val name: String,
    val arguments: Map<String, Any?>,
    val safetyDecision: SafetyDecisionInfo?
)

data class FunctionResultPayload(
    val callId: String,
    val name: String,
    val resultJson: String,
    val screenshotBase64Png: String? = null,
    val isError: Boolean = false
)

data class ParsedInteractionResponse(
    val id: String,
    val status: String,
    val outputText: String?,
    val functionCalls: List<FunctionCallInfo>,
    val toolCards: List<ToolExecutionCard>
)
