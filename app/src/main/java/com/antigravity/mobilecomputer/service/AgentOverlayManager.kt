package com.antigravity.mobilecomputer.service

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PendingConfirmationUi(
    val title: String,
    val reason: String,
    val category: GuardrailCategory,
    val onAllow: () -> Unit,
    val onDeny: () -> Unit
)

class AgentOverlayManager(private val context: Context) : ConfirmationPrompter {

    private val appContext = context.applicationContext
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var statusView: View? = null
    private var confirmView: View? = null
    private var activeStopCallback: (() -> Unit)? = null

    private val _pendingInAppConfirmation = MutableStateFlow<PendingConfirmationUi?>(null)
    val pendingInAppConfirmation: StateFlow<PendingConfirmationUi?> = _pendingInAppConfirmation.asStateFlow()

    override fun showStatus(statusText: String, onStop: () -> Unit) {
        activeStopCallback = onStop
        if (!Settings.canDrawOverlays(appContext)) return
        mainHandler.post {
            val existing = statusView
            if (existing != null) {
                val tv = existing.findViewWithTag<TextView>("status_label")
                tv?.text = statusText
                return@post
            }
            val container = LinearLayout(appContext).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(28, 16, 20, 16)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#E6161B26"))
                    cornerRadius = 48f
                    setStroke(2, Color.parseColor("#4F8BFF"))
                }
            }
            val label = TextView(appContext).apply {
                tag = "status_label"
                text = statusText
                setTextColor(Color.WHITE)
                textSize = 13f
                maxLines = 1
                setPadding(0, 0, 20, 0)
            }
            val stopBtn = Button(appContext).apply {
                text = "STOP"
                setTextColor(Color.WHITE)
                textSize = 12f
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#D93025"))
                    cornerRadius = 32f
                }
                setPadding(24, 8, 24, 8)
                setOnClickListener {
                    activeStopCallback?.invoke()
                }
            }
            container.addView(label)
            container.addView(stopBtn)

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = 24
                y = 110
            }
            runCatching {
                windowManager.addView(container, params)
                statusView = container
            }
        }
    }

    override fun hideStatus() {
        mainHandler.post {
            statusView?.let { runCatching { windowManager.removeView(it) } }
            statusView = null
            confirmView?.let { runCatching { windowManager.removeView(it) } }
            confirmView = null
            _pendingInAppConfirmation.value = null
        }
    }

    override suspend fun confirmAction(
        title: String,
        reason: String,
        category: GuardrailCategory
    ): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        if (Settings.canDrawOverlays(appContext)) {
            showOverlayConfirmDialog(title, reason, category, deferred)
        } else {
            _pendingInAppConfirmation.value = PendingConfirmationUi(
                title = title,
                reason = reason,
                category = category,
                onAllow = {
                    _pendingInAppConfirmation.value = null
                    deferred.complete(true)
                },
                onDeny = {
                    _pendingInAppConfirmation.value = null
                    deferred.complete(false)
                }
            )
        }
        return deferred.await()
    }

    private fun showOverlayConfirmDialog(
        title: String,
        reason: String,
        category: GuardrailCategory,
        deferred: CompletableDeferred<Boolean>
    ) {
        mainHandler.post {
            confirmView?.let { runCatching { windowManager.removeView(it) } }
            confirmView = null

            val card = LinearLayout(appContext).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(40, 36, 40, 32)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#F51E2430"))
                    cornerRadius = 36f
                    setStroke(3, Color.parseColor("#F59E0B"))
                }
            }
            val titleView = TextView(appContext).apply {
                text = "Confirm Action (${category.name})"
                setTextColor(Color.parseColor("#FBBF24"))
                textSize = 16f
            }
            val headingView = TextView(appContext).apply {
                text = title
                setTextColor(Color.WHITE)
                textSize = 15f
                setPadding(0, 12, 0, 8)
            }
            val reasonView = TextView(appContext).apply {
                text = reason
                setTextColor(Color.parseColor("#CBD5E1"))
                textSize = 13f
                setPadding(0, 0, 0, 24)
            }
            val btnRow = LinearLayout(appContext).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            val denyBtn = Button(appContext).apply {
                text = "Stop / Deny"
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#475569"))
                    cornerRadius = 24f
                }
                setPadding(28, 12, 28, 12)
                setOnClickListener {
                    runCatching { windowManager.removeView(card) }
                    confirmView = null
                    if (!deferred.isCompleted) deferred.complete(false)
                }
            }
            val allowBtn = Button(appContext).apply {
                text = "Allow Once"
                setTextColor(Color.BLACK)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#4ADE80"))
                    cornerRadius = 24f
                }
                setPadding(28, 12, 28, 12)
                setOnClickListener {
                    runCatching { windowManager.removeView(card) }
                    confirmView = null
                    if (!deferred.isCompleted) deferred.complete(true)
                }
            }
            val spacer = View(appContext).apply {
                layoutParams = LinearLayout.LayoutParams(24, 1)
            }

            btnRow.addView(denyBtn)
            btnRow.addView(spacer)
            btnRow.addView(allowBtn)

            card.addView(titleView)
            card.addView(headingView)
            card.addView(reasonView)
            card.addView(btnRow)

            val params = WindowManager.LayoutParams(
                (appContext.resources.displayMetrics.widthPixels * 0.88).toInt(),
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER
            }

            val added = runCatching {
                windowManager.addView(card, params)
                confirmView = card
            }.isSuccess

            if (!added && !deferred.isCompleted) {
                _pendingInAppConfirmation.value = PendingConfirmationUi(
                    title = title,
                    reason = reason,
                    category = category,
                    onAllow = {
                        _pendingInAppConfirmation.value = null
                        deferred.complete(true)
                    },
                    onDeny = {
                        _pendingInAppConfirmation.value = null
                        deferred.complete(false)
                    }
                )
            }
        }
    }
}
