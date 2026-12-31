package com.antigravity.mobilecomputer.agent

import com.antigravity.mobilecomputer.data.device.ChatHistoryStore
import com.antigravity.mobilecomputer.data.device.DeviceDiagnosticsProvider
import com.antigravity.mobilecomputer.data.device.DeviceToolsGateway
import com.antigravity.mobilecomputer.data.device.WorkspaceStorage
import com.antigravity.mobilecomputer.data.gemini.ChatMessage
import com.antigravity.mobilecomputer.data.gemini.ChatRole
import com.antigravity.mobilecomputer.data.gemini.FunctionCallInfo
import com.antigravity.mobilecomputer.data.gemini.FunctionResultPayload
import com.antigravity.mobilecomputer.data.gemini.GeminiInteractionsGateway
import com.antigravity.mobilecomputer.data.gemini.InputAttachment
import com.antigravity.mobilecomputer.data.gemini.InteractionsJsonCodec
import com.antigravity.mobilecomputer.data.gemini.ToolExecutionCard
import com.antigravity.mobilecomputer.data.security.AppSettingsStore
import com.antigravity.mobilecomputer.service.ActionContext
import com.antigravity.mobilecomputer.service.ActionGuardrailClassifier
import com.antigravity.mobilecomputer.service.ConfirmationPrompter
import com.antigravity.mobilecomputer.service.CoordinateScaler
import com.antigravity.mobilecomputer.service.GuardrailDecision
import com.antigravity.mobilecomputer.service.NodeSnapshot
import com.antigravity.mobilecomputer.service.PhoneController
import com.antigravity.mobilecomputer.service.ScreenCaptureResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class AgentUiState(
    val messages: List<ChatMessage> = emptyList(),
    val isRunning: Boolean = false,
    val statusText: String = "Ready",
    val currentInteractionId: String? = null,
    val errorMessage: String? = null
)

class AgentOrchestrator(
    private val gateway: GeminiInteractionsGateway,
    private val settingsStore: AppSettingsStore,
    private val deviceTools: DeviceToolsGateway,
    private val workspaceStorage: WorkspaceStorage,
    private val phoneController: PhoneController,
    private val confirmationPrompter: ConfirmationPrompter,
    private val chatHistoryStore: ChatHistoryStore,
    private val settleDelayMs: Long = 600L
) {
    private val _uiState = MutableStateFlow(
        AgentUiState(messages = chatHistoryStore.load())
    )
    val uiState: StateFlow<AgentUiState> = _uiState.asStateFlow()

    @Volatile
    private var stopRequested = false

    fun stopCurrentRun() {
        stopRequested = true
        confirmationPrompter.hideStatus()
        _uiState.update { it.copy(isRunning = false, statusText = "Stopped by user") }
    }

    fun clearConversation() {
        chatHistoryStore.clear()
        _uiState.value = AgentUiState()
    }

    suspend fun sendUserMessage(
        text: String,
        attachments: List<InputAttachment> = emptyList(),
        forceScreenControl: Boolean = false
    ) {
        val cleanText = text.trim()
        if (cleanText.isEmpty() && attachments.isEmpty()) return

        stopRequested = false
        val userMessage = ChatMessage(
            id = UUID.randomUUID().toString(),
            role = ChatRole.USER,
            text = cleanText.ifEmpty { "Analyze attached file(s)." },
            attachmentNames = attachments.map { it.name }
        )
        appendMessage(userMessage)

        val apiKey = settingsStore.getApiKey()
        if (apiKey.isBlank()) {
            appendMessage(
                ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = ChatRole.ASSISTANT,
                    text = "Gemini API key is not set yet. Open Settings tab to save your API key."
                )
            )
            return
        }

        _uiState.update { it.copy(isRunning = true, statusText = "Thinking...", errorMessage = null) }

        try {
            if (forceScreenControl) {
                val collectedCards = mutableListOf<ToolExecutionCard>()
                val summary = runMode2Automation(
                    goal = cleanText.ifEmpty { "Inspect screen and assist user" },
                    apiKey = apiKey,
                    model = settingsStore.getSelectedModel(),
                    cards = collectedCards
                )
                appendMessage(
                    ChatMessage(
                        id = UUID.randomUUID().toString(),
                        role = ChatRole.ASSISTANT,
                        text = summary,
                        toolCards = collectedCards
                    )
                )
            } else {
                runMode1Conversation(
                    userText = cleanText.ifEmpty { "Analyze attached file(s)." },
                    attachments = attachments,
                    apiKey = apiKey,
                    model = settingsStore.getSelectedModel()
                )
            }
        } finally {
            confirmationPrompter.hideStatus()
            _uiState.update { it.copy(isRunning = false, statusText = "Ready") }
        }
    }

    private suspend fun runMode1Conversation(
        userText: String,
        attachments: List<InputAttachment>,
        apiKey: String,
        model: String
    ) {
        var prevId = _uiState.value.currentInteractionId
        val accumulatedCards = mutableListOf<ToolExecutionCard>()
        var pendingResults = emptyList<FunctionResultPayload>()
        var currentInput: String? = userText
        var currentAttachments = attachments

        for (round in 0 until MAX_MODE1_ROUNDS) {
            if (stopRequested) {
                appendAssistant("Task stopped by user.", accumulatedCards)
                return
            }

            val reqJson = InteractionsJsonCodec.buildMode1Request(
                model = model,
                inputText = currentInput,
                attachments = currentAttachments,
                functionResults = pendingResults,
                previousInteractionId = prevId,
                systemInstruction = MODE1_SYSTEM_INSTRUCTION
            )
            val result = gateway.createInteraction(apiKey, reqJson)
            val response = result.getOrElse { err ->
                appendAssistant("Error: ${err.message ?: "Request failed"}", accumulatedCards)
                return
            }

            prevId = response.id.ifBlank { prevId }
            _uiState.update { it.copy(currentInteractionId = prevId) }
            accumulatedCards.addAll(response.toolCards)

            if (response.functionCalls.isEmpty()) {
                val replyText = response.outputText?.ifBlank { "Done." } ?: "Done."
                appendAssistant(replyText, accumulatedCards)
                return
            }

            val nextResults = mutableListOf<FunctionResultPayload>()
            for (fc in response.functionCalls) {
                if (stopRequested) {
                    appendAssistant("Task stopped by user.", accumulatedCards)
                    return
                }
                _uiState.update { it.copy(statusText = "Running ${fc.name}...") }
                val execResult = executeMode1Function(fc, apiKey, model, accumulatedCards)
                nextResults.add(execResult)
            }

            pendingResults = nextResults
            currentInput = null
            currentAttachments = emptyList()
        }

        appendAssistant("Stopped after reaching the tool-calling round limit.", accumulatedCards)
    }

    private suspend fun executeMode1Function(
        fc: FunctionCallInfo,
        apiKey: String,
        model: String,
        cards: MutableList<ToolExecutionCard>
    ): FunctionResultPayload {
        val args = fc.arguments
        return try {
            when (fc.name) {
                "get_device_health" -> {
                    val snap = deviceTools.getDeviceHealth()
                    cards.add(ToolExecutionCard("Device Health", "${snap.batteryPercent}% (${snap.batteryHealth}, ${snap.temperatureCelsius}°C)"))
                    FunctionResultPayload(fc.id, fc.name, snap.toJson().toString())
                }
                "get_storage_and_ram" -> {
                    val snap = deviceTools.getStorageAndRam()
                    cards.add(ToolExecutionCard("Storage & RAM", "${snap.storageFreeMb / 1024}GB storage free, ${snap.ramFreeMb}MB RAM free"))
                    FunctionResultPayload(fc.id, fc.name, snap.toJson().toString())
                }
                "get_network_status" -> {
                    val snap = deviceTools.getNetworkStatus()
                    cards.add(ToolExecutionCard("Network", "${snap.transport} (${if (snap.hasValidatedInternet) "Online" else "No Internet"})"))
                    FunctionResultPayload(fc.id, fc.name, snap.toJson().toString())
                }
                "list_installed_apps" -> {
                    val filter = args["filter"] as? String
                    val apps = deviceTools.listInstalledApps(filter).take(80)
                    cards.add(ToolExecutionCard("Installed Apps", "Found ${apps.size} app(s)"))
                    val json = JSONObject().put("apps", DeviceDiagnosticsProvider.appsToJsonArray(apps)).toString()
                    FunctionResultPayload(fc.id, fc.name, json)
                }
                "open_app" -> {
                    val target = (args["app_name_or_package"] as? String).orEmpty()
                    val gate = ActionGuardrailClassifier.evaluate(
                        ActionContext(actionName = "open_app", intent = "Open app $target", isOptionalAction = true),
                        settingsStore.isExtraPromptsEnabled()
                    )
                    if (gate.decision == GuardrailDecision.REQUIRE_CONFIRMATION &&
                        !confirmationPrompter.confirmAction("Open App", "Allow opening '$target'?", gate.category)
                    ) {
                        cards.add(ToolExecutionCard("Open App", "Cancelled by user", isError = true))
                        return FunctionResultPayload(fc.id, fc.name, """{"opened":false,"reason":"User cancelled"}""", isError = true)
                    }
                    val ok = deviceTools.openApp(target)
                    cards.add(ToolExecutionCard("Open App", if (ok) "Opened $target" else "Could not find $target", isError = !ok))
                    FunctionResultPayload(fc.id, fc.name, JSONObject().put("opened", ok).put("target", target).toString(), isError = !ok)
                }
                "open_settings_page" -> {
                    val page = (args["page"] as? String).orEmpty()
                    val gate = ActionGuardrailClassifier.evaluate(
                        ActionContext(actionName = "open_settings_page", intent = "Open Settings: $page", isOptionalAction = true),
                        settingsStore.isExtraPromptsEnabled()
                    )
                    if (gate.decision == GuardrailDecision.REQUIRE_CONFIRMATION &&
                        !confirmationPrompter.confirmAction("Open Settings", "Open Android Settings ($page)?", gate.category)
                    ) {
                        return FunctionResultPayload(fc.id, fc.name, """{"opened":false,"reason":"User cancelled"}""", isError = true)
                    }
                    val ok = deviceTools.openSettingsPage(page)
                    cards.add(ToolExecutionCard("Settings", "Opened $page settings"))
                    FunctionResultPayload(fc.id, fc.name, JSONObject().put("opened", ok).put("page", page).toString())
                }
                "list_workspace_files" -> {
                    val files = workspaceStorage.listFiles()
                    cards.add(ToolExecutionCard("Workspace Files", "${files.size} file(s)"))
                    val arr = JSONArray()
                    files.forEach { f ->
                        arr.put(JSONObject().put("name", f.name).put("size_bytes", f.sizeBytes))
                    }
                    FunctionResultPayload(fc.id, fc.name, JSONObject().put("files", arr).toString())
                }
                "read_workspace_file" -> {
                    val filename = (args["filename"] as? String).orEmpty()
                    val text = workspaceStorage.readText(filename)
                    cards.add(ToolExecutionCard("Read File", filename))
                    FunctionResultPayload(fc.id, fc.name, JSONObject().put("filename", filename).put("content", text).toString())
                }
                "save_workspace_file" -> {
                    val filename = (args["filename"] as? String).orEmpty()
                    val content = (args["content"] as? String).orEmpty()
                    val isOverwrite = workspaceStorage.exists(filename)
                    if (isOverwrite) {
                        val gate = ActionGuardrailClassifier.evaluate(
                            ActionContext(actionName = "workspace_overwrite", intent = "Overwrite $filename", isOptionalAction = true),
                            settingsStore.isExtraPromptsEnabled()
                        )
                        if (gate.decision == GuardrailDecision.REQUIRE_CONFIRMATION &&
                            !confirmationPrompter.confirmAction("Overwrite File", "Overwrite existing '$filename'?", gate.category)
                        ) {
                            return FunctionResultPayload(fc.id, fc.name, """{"saved":false,"reason":"User cancelled overwrite"}""", isError = true)
                        }
                    }
                    val info = workspaceStorage.writeText(filename, content)
                    cards.add(ToolExecutionCard("Saved File", "${info.name} (${info.sizeBytes} bytes)"))
                    FunctionResultPayload(fc.id, fc.name, JSONObject().put("saved", true).put("filename", info.name).put("size_bytes", info.sizeBytes).toString())
                }
                "run_ui_automation" -> {
                    val goal = (args["goal"] as? String).orEmpty().ifBlank { "Control phone screen" }
                    val summary = runMode2Automation(goal, apiKey, model, cards)
                    FunctionResultPayload(fc.id, fc.name, JSONObject().put("automation_summary", summary).toString())
                }
                else -> FunctionResultPayload(fc.id, fc.name, """{"error":"Unknown function"}""", isError = true)
            }
        } catch (e: Exception) {
            cards.add(ToolExecutionCard(fc.name, e.message ?: "Error", isError = true))
            FunctionResultPayload(fc.id, fc.name, JSONObject().put("error", e.message ?: "Tool failure").toString(), isError = true)
        }
    }

    private suspend fun runMode2Automation(
        goal: String,
        apiKey: String,
        model: String,
        cards: MutableList<ToolExecutionCard>
    ): String {
        if (!phoneController.isAccessibilityEnabled()) {
            cards.add(ToolExecutionCard("Screen Control", "Accessibility Service is OFF", isError = true))
            return "Accessibility Service is disabled. Please enable 'Gemini Computer Screen Control' in Settings first."
        }

        confirmationPrompter.showStatus("Controlling screen...") { stopCurrentRun() }

        return try {
            val initialCapture = phoneController.captureScreen()
            val initialSuccess = when (initialCapture) {
                is ScreenCaptureResult.Success -> initialCapture
                is ScreenCaptureResult.ProtectedOrBlocked -> {
                    cards.add(ToolExecutionCard("Protected Screen", initialCapture.reason, isError = true))
                    return "Stopped on protected screen (FLAG_SECURE): ${initialCapture.reason}"
                }
                is ScreenCaptureResult.Error -> {
                    cards.add(ToolExecutionCard("Capture Error", initialCapture.message, isError = true))
                    return "Could not capture phone screen: ${initialCapture.message}"
                }
            }

            var currentWidth = initialSuccess.width
            var currentHeight = initialSuccess.height
            var prevInteractionId: String? = null
            var nextGoal: String? = goal
            var nextShot: String? = initialSuccess.base64Png
            var pendingResults = emptyList<FunctionResultPayload>()

            for (step in 1..MAX_MODE2_STEPS) {
                if (stopRequested) return "Automation stopped by user."

                _uiState.update { it.copy(statusText = "Screen step $step/$MAX_MODE2_STEPS...") }
                confirmationPrompter.showStatus("Step $step/$MAX_MODE2_STEPS") { stopCurrentRun() }

                val reqJson = InteractionsJsonCodec.buildMode2Request(
                    model = model,
                    goalText = nextGoal,
                    screenshotBase64Png = nextShot,
                    functionResults = pendingResults,
                    previousInteractionId = prevInteractionId,
                    systemInstruction = MODE2_SYSTEM_INSTRUCTION
                )
                val res = gateway.createInteraction(apiKey, reqJson).getOrElse { err ->
                    cards.add(ToolExecutionCard("Automation Error", err.message ?: "API error", isError = true))
                    return "Screen automation failed: ${err.message}"
                }

                prevInteractionId = res.id.ifBlank { prevInteractionId }
                cards.addAll(res.toolCards)

                if (res.functionCalls.isEmpty()) {
                    return res.outputText?.ifBlank { "Screen task completed." } ?: "Screen task completed."
                }

                val resultsForTurn = mutableListOf<FunctionResultPayload>()
                for (fc in res.functionCalls) {
                    if (stopRequested) return "Automation stopped by user."

                    if (fc.name == "yield_to_user") {
                        val reason = (fc.arguments["reason"] as? String).orEmpty().ifBlank {
                            "Manual input needed from user."
                        }
                        cards.add(ToolExecutionCard("Yielded to User", reason))
                        return "Paused for user action: $reason"
                    }

                    val outcome = executeMode2ActionWithGuardrail(fc, currentWidth, currentHeight, cards)
                    if (outcome.abortMessage != null) {
                        return outcome.abortMessage
                    }

                    if (settleDelayMs > 0) delay(settleDelayMs)
                    if (stopRequested) return "Automation stopped by user."

                    val freshCapture = phoneController.captureScreen()
                    val freshSuccess = when (freshCapture) {
                        is ScreenCaptureResult.Success -> freshCapture
                        is ScreenCaptureResult.ProtectedOrBlocked -> {
                            cards.add(ToolExecutionCard("Protected Screen", freshCapture.reason, isError = true))
                            return "Stopped on protected screen (FLAG_SECURE): ${freshCapture.reason}"
                        }
                        is ScreenCaptureResult.Error -> {
                            cards.add(ToolExecutionCard("Capture Error", freshCapture.message, isError = true))
                            return "Screen capture failed after action: ${freshCapture.message}"
                        }
                    }
                    currentWidth = freshSuccess.width
                    currentHeight = freshSuccess.height

                    resultsForTurn.add(
                        FunctionResultPayload(
                            callId = fc.id,
                            name = fc.name,
                            resultJson = outcome.resultJson,
                            screenshotBase64Png = freshSuccess.base64Png,
                            isError = outcome.isError
                        )
                    )
                }

                pendingResults = resultsForTurn
                nextGoal = null
                nextShot = null
            }

            "Stopped after reaching the $MAX_MODE2_STEPS-step safety limit."
        } finally {
            confirmationPrompter.hideStatus()
        }
    }

    private data class ActionExecOutcome(
        val resultJson: String,
        val isError: Boolean = false,
        val abortMessage: String? = null
    )

    private suspend fun executeMode2ActionWithGuardrail(
        fc: FunctionCallInfo,
        screenWidth: Int,
        screenHeight: Int,
        cards: MutableList<ToolExecutionCard>
    ): ActionExecOutcome {
        val args = fc.arguments
        val intent = (args["intent"] as? String).orEmpty().ifBlank { fc.name }
        val safetyDecision = fc.safetyDecision?.decision
        val safetyExplanation = fc.safetyDecision?.explanation

        var px = 0f
        var py = 0f
        var hitNode = NodeSnapshot()

        if (fc.name == "click" || fc.name == "long_press") {
            val normX = (args["x"] as? Number)?.toInt() ?: 0
            val normY = (args["y"] as? Number)?.toInt() ?: 0
            val pt = CoordinateScaler.denormalize(normX, normY, screenWidth, screenHeight)
            px = pt.x
            py = pt.y
            hitNode = phoneController.hitTestNode(px, py)
        } else {
            hitNode = phoneController.hitTestNode(screenWidth / 2f, screenHeight / 2f)
        }

        val pressEnterFlag = (args["press_enter"] as? Boolean) ?: false
        val enrichedIntent = if (fc.name == "type" && pressEnterFlag) {
            "$intent (press_enter)"
        } else {
            intent
        }

        val guardrail = ActionGuardrailClassifier.evaluate(
            ActionContext(
                actionName = fc.name,
                intent = enrichedIntent,
                nodeText = hitNode.text,
                nodeContentDesc = hitNode.contentDescription,
                nodeViewId = hitNode.viewIdResourceName,
                windowPackage = hitNode.windowPackage,
                safetyDecision = safetyDecision,
                safetyExplanation = safetyExplanation,
                isOptionalAction = false
            ),
            extraPromptsEnabled = settingsStore.isExtraPromptsEnabled()
        )

        if (guardrail.decision == GuardrailDecision.YIELD_TO_USER) {
            cards.add(ToolExecutionCard("Yielded to User", guardrail.reason, isError = true))
            return ActionExecOutcome(
                resultJson = "{}",
                isError = true,
                abortMessage = "Stopped so you can handle sensitive PIN/banking input manually: ${guardrail.reason}"
            )
        }

        var safetyAck = false
        if (guardrail.decision == GuardrailDecision.REQUIRE_CONFIRMATION) {
            val approved = confirmationPrompter.confirmAction(
                title = intent,
                reason = guardrail.reason,
                category = guardrail.category
            )
            if (!approved || stopRequested) {
                cards.add(ToolExecutionCard("Action Denied", intent, isError = true))
                return ActionExecOutcome(
                    resultJson = "{}",
                    isError = true,
                    abortMessage = "Automation stopped because you denied confirmation for: $intent"
                )
            }
            if (safetyDecision != null) {
                safetyAck = true
            }
        }

        val resultObj = JSONObject()
        if (safetyAck) {
            resultObj.put("safety_acknowledgement", true)
        }

        var ok = true
        when (fc.name) {
            "open_app" -> {
                val appName = (args["app_name"] as? String).orEmpty()
                ok = deviceTools.openApp(appName)
                resultObj.put("opened", ok).put("app_name", appName)
                cards.add(ToolExecutionCard("Open App", appName, isError = !ok))
            }
            "list_apps" -> {
                val apps = deviceTools.listInstalledApps().take(80)
                resultObj.put("apps", DeviceDiagnosticsProvider.appsToJsonArray(apps))
                cards.add(ToolExecutionCard("List Apps", "${apps.size} app(s)"))
            }
            "click" -> {
                ok = phoneController.performClick(px, py)
                resultObj.put("clicked", ok).put("x", px.toInt()).put("y", py.toInt())
                cards.add(ToolExecutionCard("Tap", intent, isError = !ok))
            }
            "long_press" -> {
                val sec = ((args["seconds"] as? Number)?.toLong() ?: 2L).coerceIn(1L, 5L)
                ok = phoneController.performLongPress(px, py, sec * 1000L)
                resultObj.put("long_pressed", ok)
                cards.add(ToolExecutionCard("Long Press", intent, isError = !ok))
            }
            "drag_and_drop" -> {
                val sx = (args["start_x"] as? Number)?.toInt() ?: 500
                val sy = (args["start_y"] as? Number)?.toInt() ?: 700
                val ex = (args["end_x"] as? Number)?.toInt() ?: 500
                val ey = (args["end_y"] as? Number)?.toInt() ?: 300
                val startPt = CoordinateScaler.denormalize(sx, sy, screenWidth, screenHeight)
                val endPt = CoordinateScaler.denormalize(ex, ey, screenWidth, screenHeight)
                ok = phoneController.performDrag(startPt.x, startPt.y, endPt.x, endPt.y)
                resultObj.put("dragged", ok)
                cards.add(ToolExecutionCard("Swipe / Drag", intent, isError = !ok))
            }
            "type" -> {
                val txt = (args["text"] as? String).orEmpty()
                ok = phoneController.performType(txt, pressEnterFlag)
                resultObj.put("typed", ok)
                cards.add(ToolExecutionCard("Type", intent, isError = !ok))
            }
            "go_back" -> {
                ok = phoneController.performGlobalBack()
                resultObj.put("went_back", ok)
                cards.add(ToolExecutionCard("Back", intent, isError = !ok))
            }
            "press_key" -> {
                val key = (args["key"] as? String).orEmpty()
                ok = phoneController.performGlobalKey(key)
                resultObj.put("pressed_key", key).put("ok", ok)
                cards.add(ToolExecutionCard("Key: $key", intent, isError = !ok))
            }
            "wait" -> {
                val sec = ((args["seconds"] as? Number)?.toLong() ?: 1L).coerceIn(1L, 10L)
                if (settleDelayMs > 0) delay(sec * 1000L)
                resultObj.put("waited_seconds", sec)
                cards.add(ToolExecutionCard("Wait", "${sec}s"))
            }
            "take_screenshot" -> {
                resultObj.put("captured", true)
            }
            else -> {
                ok = false
                resultObj.put("error", "Unsupported mobile action: ${fc.name}")
                cards.add(ToolExecutionCard(fc.name, "Unsupported", isError = true))
            }
        }

        return ActionExecOutcome(resultJson = resultObj.toString(), isError = !ok)
    }

    private fun appendAssistant(text: String, cards: List<ToolExecutionCard>) {
        appendMessage(
            ChatMessage(
                id = UUID.randomUUID().toString(),
                role = ChatRole.ASSISTANT,
                text = text,
                toolCards = cards.toList()
            )
        )
    }

    private fun appendMessage(msg: ChatMessage) {
        _uiState.update { state ->
            val updated = state.messages + msg
            chatHistoryStore.save(updated)
            state.copy(messages = updated)
        }
    }

    companion object {
        const val MAX_MODE1_ROUNDS = 8
        const val MAX_MODE2_STEPS = 20

        private val MODE1_SYSTEM_INSTRUCTION = """
            You are Gemini Mobile Computer, a helpful Android 14 AI assistant and device companion.
            Respond clearly in the user's language (English, Hindi, or Hinglish).
            - For phone health/battery/storage/RAM/network/apps questions, use your device function tools.
            - For calculations, data processing, or coding tasks, use code_execution (Python).
            - For live web info, use google_search or url_context.
            - To save notes, reports, or generated scripts locally on the user's phone, use save_workspace_file.
            - To open an app or settings screen directly, use open_app or open_settings_page.
            - Only call run_ui_automation(goal) when the user explicitly wants multi-step screen control inside another app.
        """.trimIndent()

        private val MODE2_SYSTEM_INSTRUCTION = """
            You are controlling an Android 14 phone screen via mobile Computer Use tools.
            - Perform preparatory steps carefully (open app, search, navigate, fill draft text).
            - NEVER attempt to solve CAPTCHAs or enter banking PINs/OTPs/passwords: call yield_to_user instead.
            - Always provide a clear short intent describing what each action will do.
        """.trimIndent()
    }
}
