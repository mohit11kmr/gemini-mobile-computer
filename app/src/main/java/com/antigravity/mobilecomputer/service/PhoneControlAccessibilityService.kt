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
import android.provider.Settings
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

class PhoneControlAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Events keep window hierarchy fresh for on-demand inspection
    }

    override fun onInterrupt() {
        // No persistent speech/feedback streams held
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    suspend fun captureScreenInternal(): ScreenCaptureResult = suspendCancellableCoroutine { cont ->
        val activePkg = rootInActiveWindow?.packageName?.toString().orEmpty()
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            mainExecutor,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    var hardwareBitmap: Bitmap? = null
                    var softwareBitmap: Bitmap? = null
                    var scaledBitmap: Bitmap? = null
                    try {
                        screenshot.hardwareBuffer.use { buffer ->
                            hardwareBitmap = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                        }
                        val hw = hardwareBitmap
                        if (hw == null) {
                            if (cont.isActive) cont.resume(ScreenCaptureResult.Error("Failed to wrap screenshot buffer"))
                            return
                        }
                        val srcWidth = hw.width
                        val srcHeight = hw.height
                        softwareBitmap = hw.copy(Bitmap.Config.ARGB_8888, false)
                        val sw = softwareBitmap
                        if (sw == null) {
                            if (cont.isActive) cont.resume(ScreenCaptureResult.Error("Failed to copy screenshot bitmap"))
                            return
                        }
                        val targetSize = CoordinateScaler.scaledBitmapSize(srcWidth, srcHeight, 1280)
                        val bitmapToEncode = if (targetSize.width != srcWidth || targetSize.height != srcHeight) {
                            scaledBitmap = Bitmap.createScaledBitmap(sw, targetSize.width, targetSize.height, true)
                            scaledBitmap!!
                        } else {
                            sw
                        }
                        val out = ByteArrayOutputStream()
                        bitmapToEncode.compress(Bitmap.CompressFormat.PNG, 100, out)
                        val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                        if (cont.isActive) {
                            cont.resume(
                                ScreenCaptureResult.Success(
                                    base64Png = b64,
                                    width = srcWidth,
                                    height = srcHeight,
                                    activePackage = activePkg
                                )
                            )
                        }
                    } catch (e: Exception) {
                        if (cont.isActive) {
                            cont.resume(ScreenCaptureResult.Error(e.message ?: "Screenshot processing failed"))
                        }
                    } finally {
                        scaledBitmap?.recycle()
                        softwareBitmap?.recycle()
                        hardwareBitmap?.recycle()
                    }
                }

                override fun onFailure(errorCode: Int) {
                    if (!cont.isActive) return
                    if (errorCode == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW) {
                        cont.resume(
                            ScreenCaptureResult.ProtectedOrBlocked(
                                "Protected screen (FLAG_SECURE) detected. Automation paused so you can handle this screen manually."
                            )
                        )
                    } else {
                        cont.resume(ScreenCaptureResult.Error("Screenshot capture failed (code $errorCode)"))
                    }
                }
            }
        )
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
            "HOME" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            "BACK" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            "RECENTS", "APP_SWITCH" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            "NOTIFICATIONS" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            "ENTER" -> svc.performEnterAction()
            else -> false
        }
    }
}
