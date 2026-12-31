package com.antigravity.mobilecomputer.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

class PhoneControlAccessibilityService : AccessibilityService() {

    @Volatile
    private var lastScreenshotAtMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Events keep window hierarchy fresh for on-demand inspection
    }

    override fun onInterrupt() {
        // No persistent feedback streams held
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    suspend fun captureScreenInternal(): ScreenCaptureResult {
        val elapsed = SystemClock.elapsedRealtime() - lastScreenshotAtMs
        if (elapsed in 0 until MIN_SCREENSHOT_INTERVAL_MS) {
            delay(MIN_SCREENSHOT_INTERVAL_MS - elapsed)
        }
        val firstAttempt = takeScreenshotOnce()
        if (firstAttempt is ScreenCaptureResult.Error && firstAttempt.message.contains("code $ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT")) {
            delay(MIN_SCREENSHOT_INTERVAL_MS)
            return takeScreenshotOnce()
        }
        return firstAttempt
    }

    private sealed class RawCaptureOutcome {
        data class BitmapReady(val bitmap: Bitmap, val srcWidth: Int, val srcHeight: Int, val activePackage: String) : RawCaptureOutcome()
        data class Failed(val result: ScreenCaptureResult) : RawCaptureOutcome()
    }

    private suspend fun takeScreenshotOnce(): ScreenCaptureResult {
        val raw = suspendCancellableCoroutine<RawCaptureOutcome> { cont ->
            val activePkg = rootInActiveWindow?.packageName?.toString().orEmpty()
            lastScreenshotAtMs = SystemClock.elapsedRealtime()
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        var hardwareBitmap: Bitmap? = null
                        try {
                            screenshot.hardwareBuffer.use { buffer ->
                                hardwareBitmap = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                            }
                            val hw = hardwareBitmap
                            if (hw == null) {
                                if (cont.isActive) {
                                    cont.resume(RawCaptureOutcome.Failed(ScreenCaptureResult.Error("Failed to wrap screenshot buffer")))
                                }
                                return
                            }
                            val srcWidth = hw.width
                            val srcHeight = hw.height
                            val softwareCopy = hw.copy(Bitmap.Config.ARGB_8888, false)
                            if (softwareCopy == null) {
                                if (cont.isActive) {
                                    cont.resume(RawCaptureOutcome.Failed(ScreenCaptureResult.Error("Failed to copy screenshot bitmap")))
                                }
                                return
                            }
                            if (cont.isActive) {
                                cont.resume(RawCaptureOutcome.BitmapReady(softwareCopy, srcWidth, srcHeight, activePkg))
                            } else {
                                softwareCopy.recycle()
                            }
                        } catch (e: Exception) {
                            if (cont.isActive) {
                                cont.resume(RawCaptureOutcome.Failed(ScreenCaptureResult.Error(e.message ?: "Screenshot processing failed")))
                            }
                        } finally {
                            hardwareBitmap?.recycle()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        if (!cont.isActive) return
                        val failure = if (errorCode == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW) {
                            ScreenCaptureResult.ProtectedOrBlocked(
                                "Protected screen (FLAG_SECURE) detected. Automation paused so you can handle this screen manually."
                            )
                        } else {
                            ScreenCaptureResult.Error("Screenshot capture failed (code $errorCode)")
                        }
                        cont.resume(RawCaptureOutcome.Failed(failure))
                    }
                }
            )
        }

        return when (raw) {
            is RawCaptureOutcome.Failed -> raw.result
            is RawCaptureOutcome.BitmapReady -> withContext(Dispatchers.Default) {
                var scaledBitmap: Bitmap? = null
                try {
                    val targetSize = CoordinateScaler.scaledBitmapSize(raw.srcWidth, raw.srcHeight, 1280)
                    val bitmapToEncode = if (targetSize.width != raw.srcWidth || targetSize.height != raw.srcHeight) {
                        scaledBitmap = Bitmap.createScaledBitmap(raw.bitmap, targetSize.width, targetSize.height, true)
                        scaledBitmap!!
                    } else {
                        raw.bitmap
                    }
                    val out = ByteArrayOutputStream()
                    bitmapToEncode.compress(Bitmap.CompressFormat.PNG, 100, out)
                    val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                    ScreenCaptureResult.Success(
                        base64Png = b64,
                        width = raw.srcWidth,
                        height = raw.srcHeight,
                        activePackage = raw.activePackage
                    )
                } catch (e: Exception) {
                    ScreenCaptureResult.Error(e.message ?: "Bitmap encoding failed")
                } finally {
                    scaledBitmap?.recycle()
                    raw.bitmap.recycle()
                }
            }
        }
    }

    fun hitTestNodeInternal(px: Float, py: Float): NodeSnapshot {
        val root = rootInActiveWindow ?: return NodeSnapshot()
        val x = px.toInt()
        val y = py.toInt()
        val pkg = root.packageName?.toString().orEmpty()
        var bestNode: AccessibilityNodeInfo? = null
        var bestArea = Long.MAX_VALUE

        fun visit(node: AccessibilityNodeInfo) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.contains(x, y)) {
                val area = rect.width().toLong() * rect.height().toLong()
                val hasMeta = !node.text.isNullOrBlank() ||
                    !node.contentDescription.isNullOrBlank() ||
                    !node.viewIdResourceName.isNullOrBlank() ||
                    node.isClickable
                if (hasMeta && area in 1..bestArea) {
                    bestArea = area
                    bestNode = node
                }
                for (i in 0 until node.childCount) {
                    node.getChild(i)?.let { visit(it) }
                }
            }
        }

        visit(root)
        val hit = bestNode ?: root
        return NodeSnapshot(
            text = hit.text?.toString().orEmpty(),
            contentDescription = hit.contentDescription?.toString().orEmpty(),
            viewIdResourceName = hit.viewIdResourceName.orEmpty(),
            windowPackage = pkg
        )
    }

    fun hitTestFocusedNodeInternal(): NodeSnapshot {
        val root = rootInActiveWindow ?: return NodeSnapshot()
        val pkg = root.packageName?.toString().orEmpty()
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: findFirstEditable(root)
            ?: root
        return NodeSnapshot(
            text = focused.text?.toString().orEmpty(),
            contentDescription = focused.contentDescription?.toString().orEmpty(),
            viewIdResourceName = focused.viewIdResourceName.orEmpty(),
            windowPackage = pkg
        )
    }

    fun scanWindowSecurityInternal(): Pair<String, Boolean> {
        val root = rootInActiveWindow ?: return "" to false
        val pkg = root.packageName?.toString().orEmpty()
        val textParts = mutableListOf<String>()
        var hasPassword = false
        var visited = 0

        fun visit(node: AccessibilityNodeInfo) {
            if (visited >= 150) return
            visited++
            if (node.isPassword) {
                hasPassword = true
            }
            val t = node.text?.toString()?.trim().orEmpty()
            if (t.isNotEmpty()) textParts.add(t)
            val d = node.contentDescription?.toString()?.trim().orEmpty()
            if (d.isNotEmpty()) textParts.add(d)
            for (i in 0 until node.childCount) {
                if (visited >= 150) break
                node.getChild(i)?.let { visit(it) }
            }
        }

        visit(root)
        val combined = if (textParts.isEmpty()) pkg else "$pkg ${textParts.joinToString(" ")}"
        return combined to hasPassword
    }

    suspend fun performClickInternal(px: Float, py: Float): Boolean {
        val path = Path().apply { moveTo(px, py) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        return dispatchGestureSuspend(GestureDescription.Builder().addStroke(stroke).build())
    }

    suspend fun performLongPressInternal(px: Float, py: Float, durationMs: Long): Boolean {
        val path = Path().apply { moveTo(px, py) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(400L, 5000L))
        return dispatchGestureSuspend(GestureDescription.Builder().addStroke(stroke).build())
    }

    suspend fun performDragInternal(startX: Float, startY: Float, endX: Float, endY: Float): Boolean {
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 420L)
        return dispatchGestureSuspend(GestureDescription.Builder().addStroke(stroke).build())
    }

    fun performTypeInternal(text: String, pressEnter: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: findFirstEditable(root)
            ?: return false

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        var typed = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!typed) {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("gemini_input", text))
                target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                typed = target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            }
        }
        if (typed && pressEnter) {
            target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        return typed
    }

    fun performEnterAction(): Boolean {
        val root = rootInActiveWindow ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        return focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    private fun findFirstEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val match = findFirstEditable(child)
            if (match != null) return match
        }
        return null
    }

    private suspend fun dispatchGestureSuspend(gesture: GestureDescription): Boolean =
        suspendCancellableCoroutine { cont ->
            val dispatched = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null
            )
            if (!dispatched && cont.isActive) {
                cont.resume(false)
            }
        }

    companion object {
        private const val MIN_SCREENSHOT_INTERVAL_MS = 1100L

        @Volatile
        var instance: PhoneControlAccessibilityService? = null
            private set

        fun isEnabled(context: Context): Boolean {
            if (instance != null) return true
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            return enabledServices.contains(context.packageName) &&
                enabledServices.contains(PhoneControlAccessibilityService::class.java.simpleName)
        }
    }
}

class AndroidPhoneController(private val context: Context) : PhoneController {

    private val appContext = context.applicationContext

    override fun isAccessibilityEnabled(): Boolean {
        return PhoneControlAccessibilityService.instance != null &&
            PhoneControlAccessibilityService.isEnabled(appContext)
    }

    override suspend fun captureScreen(): ScreenCaptureResult {
        val svc = PhoneControlAccessibilityService.instance
            ?: return ScreenCaptureResult.Error("Accessibility service is not connected")
        return svc.captureScreenInternal()
    }

    override fun hitTestNode(px: Float, py: Float): NodeSnapshot {
        return PhoneControlAccessibilityService.instance?.hitTestNodeInternal(px, py) ?: NodeSnapshot()
    }

    override fun hitTestFocusedNode(): NodeSnapshot {
        return PhoneControlAccessibilityService.instance?.hitTestFocusedNodeInternal() ?: NodeSnapshot()
    }

    override fun scanWindowSecurity(): Pair<String, Boolean> {
        return PhoneControlAccessibilityService.instance?.scanWindowSecurityInternal() ?: ("" to false)
    }

    override suspend fun performClick(px: Float, py: Float): Boolean {
        return PhoneControlAccessibilityService.instance?.performClickInternal(px, py) ?: false
    }

    override suspend fun performLongPress(px: Float, py: Float, durationMs: Long): Boolean {
        return PhoneControlAccessibilityService.instance?.performLongPressInternal(px, py, durationMs) ?: false
    }

    override suspend fun performDrag(startX: Float, startY: Float, endX: Float, endY: Float): Boolean {
        return PhoneControlAccessibilityService.instance?.performDragInternal(startX, startY, endX, endY) ?: false
    }

    override suspend fun performType(text: String, pressEnter: Boolean): Boolean {
        return PhoneControlAccessibilityService.instance?.performTypeInternal(text, pressEnter) ?: false
    }

    override fun performGlobalBack(): Boolean {
        return PhoneControlAccessibilityService.instance
            ?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) ?: false
    }

    override fun performGlobalKey(key: String): Boolean {
        val svc = PhoneControlAccessibilityService.instance ?: return false
        return when (key.trim().uppercase()) {
            "HOME", "KEYCODE_HOME" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            "BACK", "KEYCODE_BACK" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            "RECENTS", "APP_SWITCH", "KEYCODE_APP_SWITCH" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            "NOTIFICATIONS" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            "ENTER", "RETURN", "KEYCODE_ENTER" -> svc.performEnterAction()
            else -> false
        }
    }
}
