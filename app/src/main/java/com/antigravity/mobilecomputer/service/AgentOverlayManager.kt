package com.antigravity.mobilecomputer.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.antigravity.mobilecomputer.MainActivity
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
    private val notificationManager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var statusView: View? = null
    private var confirmView: View? = null
    private var activeStopCallback: (() -> Unit)? = null

    @Volatile
    private var activeConfirmDeferred: CompletableDeferred<Boolean>? = null

    private val _pendingInAppConfirmation = MutableStateFlow<PendingConfirmationUi?>(null)
    val pendingInAppConfirmation: StateFlow<PendingConfirmationUi?> = _pendingInAppConfirmation.asStateFlow()

    init {
        ensureNotificationChannels()
    }

    override fun showStatus(statusText: String, onStop: () -> Unit) {
        activeStopCallback = onStop
        postStatusNotification(statusText)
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
        resolveActiveConfirmation(false)
        cancelNotifications()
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
        resolveActiveConfirmation(false)
        val deferred = CompletableDeferred<Boolean>()
        activeConfirmDeferred = deferred
        deferred.invokeOnCompletion {
            if (activeConfirmDeferred === deferred) {
                activeConfirmDeferred = null
            }
        }

        if (Settings.canDrawOverlays(appContext)) {
            showOverlayConfirmDialog(title, reason, category, deferred)
        } else {
            activateInAppFallbackWithNotification(title, reason, category, deferred)
        }

        return try {
            deferred.await()
        } finally {
            if (activeConfirmDeferred === deferred) {
                activeConfirmDeferred = null
            }
            _pendingInAppConfirmation.value = null
            notificationManager.cancel(CONFIRM_NOTIF_ID)
        }
    }

    private fun resolveActiveConfirmation(approved: Boolean) {
        val current = activeConfirmDeferred
        activeConfirmDeferred = null
        if (current != null && !current.isCompleted) {
            current.complete(approved)
        }
        _pendingInAppConfirmation.value = null
    }

    private fun activateInAppFallbackWithNotification(
        title: String,
        reason: String,
        category: GuardrailCategory,
        deferred: CompletableDeferred<Boolean>
    ) {
        _pendingInAppConfirmation.value = PendingConfirmationUi(
            title = title,
            reason = reason,
            category = category,
            onAllow = {
                _pendingInAppConfirmation.value = null
                if (!deferred.isCompleted) deferred.complete(true)
            },
            onDeny = {
                _pendingInAppConfirmation.value = null
                if (!deferred.isCompleted) deferred.complete(false)
            }
        )
        postConfirmNotification(title, reason)
        // Bring MainActivity forward via AccessibilityService or app context when running cross-app without overlay
        val launchIntent = Intent(appContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        runCatching {
            val svc = PhoneControlAccessibilityService.instance
            if (svc != null) {
                svc.startActivity(launchIntent)
            } else {
                appContext.startActivity(launchIntent)
            }
        }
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
                activateInAppFallbackWithNotification(title, reason, category, deferred)
            }
        }
    }

    private fun ensureNotificationChannels() {
        val statusChannel = NotificationChannel(
            STATUS_CHANNEL_ID,
            "Agent Activity Status",
            NotificationManager.IMPORTANCE_LOW
        )
        val confirmChannel = NotificationChannel(
            CONFIRM_CHANNEL_ID,
            "Sensitive Action Confirmations",
            NotificationManager.IMPORTANCE_HIGH
        )
        notificationManager.createNotificationChannel(statusChannel)
        notificationManager.createNotificationChannel(confirmChannel)
    }

    private fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun postStatusNotification(statusText: String) {
        if (!hasNotificationPermission()) return
        val openIntent = PendingIntent.getActivity(
            appContext,
            100,
            Intent(appContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(appContext, STATUS_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_def_app_icon)
            .setContentTitle("Gemini Computer Active")
            .setContentText(statusText)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .build()
        runCatching { notificationManager.notify(STATUS_NOTIF_ID, notification) }
    }

    private fun postConfirmNotification(title: String, reason: String) {
        if (!hasNotificationPermission()) return
        val openIntent = PendingIntent.getActivity(
            appContext,
            101,
            Intent(appContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(appContext, CONFIRM_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Confirm Action: $title")
            .setContentText(reason)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()
        runCatching { notificationManager.notify(CONFIRM_NOTIF_ID, notification) }
    }

    private fun cancelNotifications() {
        runCatching {
            notificationManager.cancel(STATUS_NOTIF_ID)
            notificationManager.cancel(CONFIRM_NOTIF_ID)
        }
    }

    companion object {
        private const val STATUS_CHANNEL_ID = "agent_status"
        private const val CONFIRM_CHANNEL_ID = "agent_confirm"
        private const val STATUS_NOTIF_ID = 4001
        private const val CONFIRM_NOTIF_ID = 4002
    }
}
