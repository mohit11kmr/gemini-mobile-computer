package com.antigravity.mobilecomputer.service

data class NodeSnapshot(
    val text: String = "",
    val contentDescription: String = "",
    val viewIdResourceName: String = "",
    val windowPackage: String = ""
)

sealed class ScreenCaptureResult {
    data class Success(
        val base64Png: String,
        val width: Int,
        val height: Int,
        val activePackage: String
    ) : ScreenCaptureResult()

    data class ProtectedOrBlocked(val reason: String) : ScreenCaptureResult()
    data class Error(val message: String) : ScreenCaptureResult()
}

interface PhoneController {
    fun isAccessibilityEnabled(): Boolean
    suspend fun captureScreen(): ScreenCaptureResult
    fun hitTestNode(px: Float, py: Float): NodeSnapshot
    fun hitTestFocusedNode(): NodeSnapshot
    fun scanWindowSecurity(): Pair<String, Boolean>
    suspend fun performClick(px: Float, py: Float): Boolean
    suspend fun performLongPress(px: Float, py: Float, durationMs: Long): Boolean
    suspend fun performDrag(startX: Float, startY: Float, endX: Float, endY: Float): Boolean
    suspend fun performType(text: String, pressEnter: Boolean): Boolean
    fun performGlobalBack(): Boolean
    fun performGlobalKey(key: String): Boolean
}

interface ConfirmationPrompter {
    suspend fun confirmAction(title: String, reason: String, category: GuardrailCategory): Boolean
    fun showStatus(statusText: String, onStop: () -> Unit)
    fun hideStatus()
}
