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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
    private val runMutex = Mutex()

    private val _uiState = MutableStateFlow(AgentUiState())
    val uiState: StateFlow<AgentUiState> = _uiState.asStateFlow()

    @Volatile
    private var stopRequested = false

    @Volatile
    private var activeRunJob: Job? = null

    suspend fun loadInitialHistory() {
        val loaded = withContext(Dispatchers.IO) { chatHistoryStore.load() }
        _uiState.update { state ->
            if (state.messages.isEmpty()) state.copy(messages = loaded) else state
        }
    }

    fun stopCurrentRun() {
        stopRequested = true
        confirmationPrompter.hideStatus()
        activeRunJob?.cancel()
        _uiState.update { it.copy(statusText = "Stopping...") }
    }

    fun clearConversation() {
        if (runMutex.isLocked || _uiState.value.isRunning) return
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
        if (runMutex.isLocked) return

        runMutex.withLock {
            coroutineScope {
                activeRunJob = coroutineContext[Job]
                stopRequested = false
                val userMessage = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = ChatRole.USER,
                    text = cleanText.ifEmpty { "Analyze attached file(s)." },
                    attachmentNames = attachments.map { it.name }
                )
                appendMessage(userMessage)

                val apiKey = withContext(Dispatchers.IO) { settingsStore.getApiKey() }
                if (apiKey.isBlank()) {
                    appendMessage(
                        ChatMessage(
                            id = UUID.randomUUID().toString(),
                            role = ChatRole.ASSISTANT,
                            text = "Gemini API key is not set yet. Open Settings tab to save your API key."
                        )
                    )
                    return@coroutineScope
                }

                _uiState.update { it.copy(isRunning = true, statusText = "Thinking...", errorMessage = null) }

                try {
                    val model = withContext(Dispatchers.IO) { settingsStore.getSelectedModel() }
                    if (forceScreenControl) {
                        val collectedCards = mutableListOf<ToolExecutionCard>()
                        val summary = runMode2Automation(
                            goal = cleanText.ifEmpty { "Inspect screen and assist user" },
                            apiKey = apiKey,
                            model = model,
                            cards = collectedCards
                        ).summary
                        appendAssistant(summary, collectedCards)
                    } else {
                        runMode1Conversation(
                            userText = cleanText.ifEmpty { "Analyze attached file(s)." },
                            attachments = attachments,
                            apiKey = apiKey,
                            model = model
                        )
                    }
                } catch (_: CancellationException) {
                    appendAssistant("Task stopped by user.", emptyList())
                } finally {
                    activeRunJob = null
                    confirmationPrompter.hideStatus()
                    _uiState.update { it.copy(isRunning = false, statusText = "Ready") }
                }
            }
        }
    }

    private suspend fun runMode1Conversation(
        userText: String,
        attachments: List<InputAttachment>,
        apiKey: String,
        model: String
    ) {
        val lastSettledId = _uiState.value.currentInteractionId
        var turnPrevId = lastSettledId
        val accumulatedCards = mutableListOf<ToolExecutionCard>()
        var pendingResults = emptyList<FunctionResultPayload>()
        var currentInput: String? = userText
        var currentAttachments = attachments
        var activeWebTools = withContext(Dispatchers.IO) { settingsStore.isWebToolsEnabled() }
        var retriedWithoutWebTools = false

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
                previousInteractionId = turnPrevId,
                systemInstruction = MODE1_SYSTEM_INSTRUCTION,
                includeBuiltInWebTools = activeWebTools
            )
            var result = gateway.createInteraction(apiKey, reqJson)
            if (result.isFailure && activeWebTools && !retriedWithoutWebTools && pendingResults.isEmpty()) {
                val errMsg = result.exceptionOrNull()?.message.orEmpty()
                if (errMsg.contains("(429)") || errMsg.contains("(403)") || errMsg.contains("(400)")) {
                    activeWebTools = false
                    retriedWithoutWebTools = true
                    accumulatedCards.add(
                        ToolExecutionCard(
                            title = "Free-Tier Fallback",
                            detail = "Retried without Google Search / Cloud web tools"
                        )
                    )
                    val fallbackJson = InteractionsJsonCodec.buildMode1Request(
                        model = model,
                        inputText = currentInput,
                        attachments = currentAttachments,
                        functionResults = pendingResults,
                        previousInteractionId = turnPrevId,
                        systemInstruction = MODE1_SYSTEM_INSTRUCTION,
                        includeBuiltInWebTools = false
                    )
                    result = gateway.createInteraction(apiKey, fallbackJson)
                }
            }
            val response = result.getOrElse { err ->
                // Preserve lastSettledId without overwriting with an unresolved requires_action ID
                appendAssistant("Error: ${err.message ?: "Request failed"}", accumulatedCards)
                return
            }

            val statusLower = response.status.lowercase()
            accumulatedCards.addAll(response.toolCards)

            if (statusLower in FAILED_STATUSES) {
                appendAssistant(
                    "Gemini interaction ${response.status}: ${response.outputText ?: "The request could not be completed."}",
                    accumulatedCards
                )
                return
            }

            if (response.functionCalls.isEmpty()) {
                val settledId = response.id.ifBlank { turnPrevId }
                _uiState.update { it.copy(currentInteractionId = settledId) }
                val replyText = response.outputText?.ifBlank { "Done." } ?: "Done."
                appendAssistant(replyText, accumulatedCards)
                return
            }

            // Hold intermediate turnPrevId locally only; do NOT commit to _uiState until turn settles
            turnPrevId = response.id.ifBlank { turnPrevId }

            val nextResults = mutableListOf<FunctionResultPayload>()
            for (fc in response.functionCalls) {
                if (stopRequested) {
                    appendAssistant("Task stopped by user.", accumulatedCards)
                    return
                }
                _uiState.update { it.copy(statusText = "Running ${fc.name}...") }
                val execResult = executeMode1Function(fc, apiKey, model, accumulatedCards)
                if (stopRequested) {
                    appendAssistant(
                        execResult.abortNotice ?: "Task stopped by user.",
                        accumulatedCards
                    )
                    return
                }
                nextResults.add(execResult.payload)
            }

            pendingResults = nextResults
            currentInput = null
            currentAttachments = emptyList()
        }

        appendAssistant("Stopped after reaching the tool-calling round limit.", accumulatedCards)
    }

    private data class Mode1ExecResult(
        val payload: FunctionResultPayload,
        val abortNotice: String? = null
    )

    private suspend fun executeMode1Function(
        fc: FunctionCallInfo,
        apiKey: String,
        model: String,
        cards: MutableList<ToolExecutionCard>
    ): Mode1ExecResult {
        val args = fc.arguments
        val extraPrompts = withContext(Dispatchers.IO) { settingsStore.isExtraPromptsEnabled() }
        return try {
            when (fc.name) {
                "get_device_health" -> {
                    val snap = withContext(Dispatchers.IO) { deviceTools.getDeviceHealth() }
                    cards.add(ToolExecutionCard("Device Health", "${snap.batteryPercent}% (${snap.batteryHealth}, ${snap.temperatureCelsius}°C)"))
                    Mode1ExecResult(FunctionResultPayload(fc.id, fc.name, snap.toJson().toString()))
                }
                "get_storage_and_ram" -> {
                    val snap = withContext(Dispatchers.IO) { deviceTools.getStorageAndRam() }
                    cards.add(ToolExecutionCard("Storage & RAM", "${snap.storageFreeMb / 1024}GB storage free, ${snap.ramFreeMb}MB RAM free"))
                    Mode1ExecResult(FunctionResultPayload(fc.id, fc.name, snap.toJson().toString()))
                }
                "get_network_status" -> {
                    val snap = withContext(Dispatchers.IO) { deviceTools.getNetworkStatus() }
                    cards.add(ToolExecutionCard("Network", "${snap.transport} (${if (snap.hasValidatedInternet) "Online" else "No Internet"})"))
                    Mode1ExecResult(FunctionResultPayload(fc.id, fc.name, snap.toJson().toString()))
                }
                "list_installed_apps" -> {
                    val filter = args["filter"] as? String
                    val apps = withContext(Dispatchers.IO) { deviceTools.listInstalledApps(filter).take(80) }
                    cards.add(ToolExecutionCard("Installed Apps", "Found ${apps.size} app(s)"))
                    val json = JSONObject().put("apps", DeviceDiagnosticsProvider.appsToJsonArray(apps)).toString()
                    Mode1ExecResult(FunctionResultPayload(fc.id, fc.name, json))
                }
                "open_app" -> {
                    val target = (args["app_name_or_package"] as? String).orEmpty()
                    val gate = ActionGuardrailClassifier.evaluate(
                        ActionContext(actionName = "open_app", intent = "Open app $target", isOptionalAction = true),
                        extraPrompts
                    )
                    if (gate.decision == GuardrailDecision.REQUIRE_CONFIRMATION &&
                        !confirmationPrompter.confirmAction("Open App", "Allow opening '$target'?", gate.category)
                    ) {
                        cards.add(ToolExecutionCard("Open App", "Cancelled by user", isError = true))
                        return Mode1ExecResult(FunctionResultPayload(fc.id, fc.name, """{"opened":false,"reason":"User cancelled"}""", isError = true))
                    }
                    val ok = withContext(Dispatchers.IO) { deviceTools.openApp(target) }
                    cards.add(ToolExecutionCard("Open App", if (ok) "Opened $target" else "Could not find $target", isError = !ok))
                    Mode1ExecResult(FunctionResultPayload(fc.id, fc.name, JSONObject().put("opened", ok).put("target", target).toString(), isError = !ok))
                }
                "open_settings_page" -> {
                    val page = (args["page"] as? String).orEmpty()
                    val gate = ActionGuardrailClassifier.evaluate(
                        ActionContext(actionName = "open_settings_page", intent = "Open Settings: $page", isOptionalAction = true),
                        extraPrompts
                    )
                    if (gate.decision == GuardrailDecision.REQUIRE_CONFIRMATION &&
                        !confirmationPrompter.confirmAction("Open Settings", "Open Android Settings ($page)?", gate.category)
                    ) {
                        return Mode1ExecResult(FunctionResultPayload(fc.id, fc.name, """{"opened":false,"reason":"User cancelled"}""", isError = true))
                    }
                    val ok = withContext(Dispatchers.IO) { deviceTools.openSettingsPage(page) }
                    cards.add(ToolExecutionCard("Settings", "Opened $page settings"))
                    Mode1ExecResult(FunctionResultPayload(fc.id, fc.name, JSONObject().put("opened", ok).put("page", page).toString()))
                }
                "list_workspace_files" -> {
                    val files = withContext(Dispatchers.IO) { workspaceStorage.listFiles() }
                    cards.add(ToolExecutionCard("Workspace Files", "${files.size} file(s)"))
                    val arr = JSONArray()
                    files.forEach { f ->
                        arr.put(JSONObject().put("name", f.name).put("size_bytes", f.sizeBytes))
                    }
                    Mode1ExecResult(FunctionResultPayload(fc.id, fc.name, JSONObject().put("files", arr).toString()))
                }
                "read_workspace_file" -> {
                    val filename = (args["filename"] as? String).orEmpty()
                    val text = withContext(Dispatchers.IO) { workspaceStorage.readText(filename) }
                    cards.add(ToolExecutionCard("Read File", filename))
                    Mode1ExecResult(FunctionResultPayload(fc.id, fc.name, JSONObject().put("filename", filename).put("content", text).toString()))
                }
                "save_workspace_file" -> {
                    val filename = (args["filename"] as? String).orEmpty()
                    val content = (args["content"] as? String).orEmpty()
                    val isOverwrite = withContext(Dispatchers.IO) { workspaceStorage.exists(filename) }
                    if (isOverwrite) {
                        val gate = ActionGuardrailClassifier.evaluate(
                            ActionContext(actionName = "workspace_overwrite", intent = "Overwrite $filename", isOptionalAction = true),
                            extraPrompts
                        )
                        if (gate.decision == GuardrailDecision.REQUIRE_CONFIRMATION &&
                            !confirmationPrompter.confirmAction("Overwrite File", "Overwrite existing '$filename'?", gate.category)
                        ) {
                            return Mode1ExecResult(FunctionResultPayload(fc.id, fc.name, """{"saved":false,"reason":"User cancelled overwrite"}""", isError = true))
                        }
                    }
                    val info = withContext(Dispatchers.IO) { workspaceStorage.writeText(filename, content) }
                    cards.add(ToolExecutionCard("Saved File", "${info.name} (${info.sizeBytes} bytes)"))
                    Mode1ExecResult(FunctionResultPayload(fc.id, fc.name, JSONObject().put("saved", true).put("filename", info.name).put("size_bytes", info.sizeBytes).toString()))
                }
                "run_ui_automation" -> {
                    val goal = (args["goal"] as? String).orEmpty().ifBlank { "Control phone screen" }
                    val mode2 = runMode2Automation(goal, apiKey, model, cards)
                    if (mode2.abortedByUserOrGuardrail) {
                        stopRequested = true
                    }
                    Mode1ExecResult(
                        payload = FunctionResultPayload(fc.id, fc.name, JSONObject().put("automation_summary", mode2.summary).toString()),
                        abortNotice = if (mode2.abortedByUserOrGuardrail) mode2.summary else null
                    )
                }
                else -> Mode1ExecResult(FunctionResultPayload(fc.id, fc.name, """{"error":"Unknown function"}""", isError = true))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            cards.add(ToolExecutionCard(fc.name, e.message ?: "Error", isError = true))
            Mode1ExecResult(FunctionResultPayload(fc.id, fc.name, JSONObject().put("error", e.message ?: "Tool failure").toString(), isError = true))
        }
    }

    private data class Mode2Outcome(
        val summary: String,
        val abortedByUserOrGuardrail: Boolean = false
    )

    private suspend fun runMode2Automation(
        goal: String,
        apiKey: String,
        model: String,
        cards: MutableList<ToolExecutionCard>
    ): Mode2Outcome {
        if (!phoneController.isAccessibilityEnabled()) {
            cards.add(ToolExecutionCard("Screen Control", "Accessibility Service is OFF", isError = true))
            return Mode2Outcome("Accessibility Service is disabled. Please enable 'Gemini Computer Screen Control' in Settings first.")
        }

        // Pre-capture window security scan BEFORE taking or uploading any screenshot
        checkWindowPinSecurity()?.let { pinReason ->
            cards.add(ToolExecutionCard("PIN / Secure Screen", pinReason, isError = true))
            return Mode2Outcome(pinReason, abortedByUserOrGuardrail = true)
        }

        confirmationPrompter.showStatus("Controlling screen...") { stopCurrentRun() }

        return try {
            val initialCapture = phoneController.captureScreen()
            val initialSuccess = when (initialCapture) {
                is ScreenCaptureResult.Success -> initialCapture
                is ScreenCaptureResult.ProtectedOrBlocked -> {
                    cards.add(ToolExecutionCard("Protected Screen", initialCapture.reason, isError = true))
                    return Mode2Outcome("Stopped on protected screen (FLAG_SECURE): ${initialCapture.reason}", abortedByUserOrGuardrail = true)
                }
                is ScreenCaptureResult.Error -> {
                    cards.add(ToolExecutionCard("Capture Error", initialCapture.message, isError = true))
                    return Mode2Outcome("Could not capture phone screen: ${initialCapture.message}")
                }
            }

            var currentWidth = initialSuccess.width
            var currentHeight = initialSuccess.height
            var prevInteractionId: String? = null
            var nextGoal: String? = goal
            var nextShot: String? = initialSuccess.base64Png
            var pendingResults = emptyList<FunctionResultPayload>()

            for (step in 1..MAX_MODE2_STEPS) {
                if (stopRequested) return Mode2Outcome("Automation stopped by user.", abortedByUserOrGuardrail = true)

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
                    val errDetail = err.message ?: "API error"
                    cards.add(ToolExecutionCard("Automation Error", errDetail, isError = true))
                    val tip = if (errDetail.contains("(429)") || errDetail.contains("(403)")) {
                        "\n\nTip: Direct Screen Mode (computer_use) requires a Paid Tier Google AI Studio account. Turn OFF 'Direct Screen Mode' to let Mode 1 use device tools instead."
                    } else {
                        ""
                    }
                    return Mode2Outcome("Screen automation failed: $errDetail$tip")
                }

                val statusLower = res.status.lowercase()
                cards.addAll(res.toolCards)

                if (statusLower in FAILED_STATUSES) {
                    return Mode2Outcome("Screen automation failed (status: ${res.status}): ${res.outputText ?: "Unknown error"}")
                }

                prevInteractionId = res.id.ifBlank { prevInteractionId }

                if (res.functionCalls.isEmpty()) {
                    return Mode2Outcome(res.outputText?.ifBlank { "Screen task completed." } ?: "Screen task completed.")
                }

                val extraPrompts = withContext(Dispatchers.IO) { settingsStore.isExtraPromptsEnabled() }
                val executedActions = mutableListOf<Triple<FunctionCallInfo, String, Boolean>>()

                for (fc in res.functionCalls) {
                    if (stopRequested) return Mode2Outcome("Automation stopped by user.", abortedByUserOrGuardrail = true)

                    if (fc.name == "yield_to_user") {
                        val reason = (fc.arguments["reason"] as? String).orEmpty().ifBlank {
                            "Manual input needed from user."
                        }
                        cards.add(ToolExecutionCard("Yielded to User", reason))
                        return Mode2Outcome("Paused for user action: $reason", abortedByUserOrGuardrail = true)
                    }

                    val outcome = executeMode2ActionWithGuardrail(fc, currentWidth, currentHeight, extraPrompts, cards)
                    if (outcome.abortMessage != null) {
                        return Mode2Outcome(outcome.abortMessage, abortedByUserOrGuardrail = true)
                    }
                    executedActions.add(Triple(fc, outcome.resultJson, outcome.isError))
                }

                if (settleDelayMs > 0) delay(settleDelayMs)
                if (stopRequested) return Mode2Outcome("Automation stopped by user.", abortedByUserOrGuardrail = true)

                // Re-scan active window BEFORE capturing next screenshot
                checkWindowPinSecurity()?.let { pinReason ->
                    cards.add(ToolExecutionCard("PIN / Secure Screen", pinReason, isError = true))
                    return Mode2Outcome(pinReason, abortedByUserOrGuardrail = true)
                }

                val freshCapture = phoneController.captureScreen()
                val freshSuccess = when (freshCapture) {
                    is ScreenCaptureResult.Success -> freshCapture
                    is ScreenCaptureResult.ProtectedOrBlocked -> {
                        cards.add(ToolExecutionCard("Protected Screen", freshCapture.reason, isError = true))
                        return Mode2Outcome("Stopped on protected screen (FLAG_SECURE): ${freshCapture.reason}", abortedByUserOrGuardrail = true)
                    }
                    is ScreenCaptureResult.Error -> {
                        cards.add(ToolExecutionCard("Capture Error", freshCapture.message, isError = true))
                        return Mode2Outcome("Screen capture failed after action: ${freshCapture.message}")
                    }
                }
                currentWidth = freshSuccess.width
                currentHeight = freshSuccess.height

                // Attach fresh screenshot cleanly on the final result in the batch
                pendingResults = executedActions.mapIndexed { idx, (fc, resJson, isErr) ->
                    FunctionResultPayload(
                        callId = fc.id,
                        name = fc.name,
                        resultJson = resJson,
                        screenshotBase64Png = if (idx == executedActions.lastIndex) freshSuccess.base64Png else null,
                        isError = isErr
                    )
                }
                nextGoal = null
                nextShot = null
            }

            Mode2Outcome("Stopped after reaching the $MAX_MODE2_STEPS-step safety limit.")
        } finally {
            confirmationPrompter.hideStatus()
        }
    }

    private fun checkWindowPinSecurity(): String? {
        val (windowSummary, hasPassword) = phoneController.scanWindowSecurity()
        val windowPackage = windowSummary.substringBefore(' ').trim()
        val res = ActionGuardrailClassifier.evaluateWindowSecurity(
            windowPackage = windowPackage,
            visibleWindowText = windowSummary,
            hasPasswordField = hasPassword
        )
        return if (res.decision == GuardrailDecision.YIELD_TO_USER) res.reason else null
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
        extraPromptsEnabled: Boolean,
        cards: MutableList<ToolExecutionCard>
    ): ActionExecOutcome {
        val args = fc.arguments
        val intent = (args["intent"] as? String).orEmpty().ifBlank { fc.name }
        val safetyDecision = fc.safetyDecision?.decision
        val safetyExplanation = fc.safetyDecision?.explanation

        var px = 0f
        var py = 0f
        val hitNode: NodeSnapshot = when (fc.name) {
            "click", "long_press" -> {
                val normX = (args["x"] as? Number)?.toInt() ?: 0
                val normY = (args["y"] as? Number)?.toInt() ?: 0
                val pt = CoordinateScaler.denormalize(normX, normY, screenWidth, screenHeight)
                px = pt.x
                py = pt.y
                phoneController.hitTestNode(px, py)
            }
            "type", "press_key" -> phoneController.hitTestFocusedNode()
            else -> NodeSnapshot()
        }

        val pressEnterFlag = (args["press_enter"] as? Boolean) ?: false
        val keyArg = (args["key"] as? String).orEmpty().uppercase()
        val isEnterSubmit = (fc.name == "type" && pressEnterFlag) ||
            (fc.name == "press_key" && keyArg in setOf("ENTER", "RETURN", "KEYCODE_ENTER"))

        val guardrail = ActionGuardrailClassifier.evaluate(
            ActionContext(
                actionName = fc.name,
                intent = intent,
                nodeText = hitNode.text,
                nodeContentDesc = hitNode.contentDescription,
                nodeViewId = hitNode.viewIdResourceName,
                windowPackage = hitNode.windowPackage,
                safetyDecision = safetyDecision,
                safetyExplanation = safetyExplanation,
                isOptionalAction = (fc.name == "open_app"),
                pressEnter = isEnterSubmit
            ),
            extraPromptsEnabled = extraPromptsEnabled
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
                ok = withContext(Dispatchers.IO) { deviceTools.openApp(appName) }
                resultObj.put("opened", ok).put("app_name", appName)
                cards.add(ToolExecutionCard("Open App", appName, isError = !ok))
            }
            "list_apps" -> {
                val apps = withContext(Dispatchers.IO) { deviceTools.listInstalledApps().take(80) }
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

    private suspend fun appendAssistant(text: String, cards: List<ToolExecutionCard>) {
        appendMessage(
            ChatMessage(
                id = UUID.randomUUID().toString(),
                role = ChatRole.ASSISTANT,
                text = text,
                toolCards = cards.toList()
            )
        )
    }

    private suspend fun appendMessage(msg: ChatMessage) {
        val updated = (_uiState.value.messages + msg)
        _uiState.update { it.copy(messages = updated) }
        withContext(Dispatchers.IO) {
            chatHistoryStore.save(updated)
        }
    }

    companion object {
        const val MAX_MODE1_ROUNDS = 8
        const val MAX_MODE2_STEPS = 20
        private val FAILED_STATUSES = setOf("failed", "cancelled", "incomplete")

        private val MODE1_SYSTEM_INSTRUCTION = """
            You are Gemini Mobile Computer, a helpful Android 14 AI assistant and device companion.
            Respond clearly in the user's language (English, Hindi, or Hinglish).
            - For phone health/battery/storage/RAM/network/apps questions, use your device function tools.
            - If enabled in Settings, use code_execution for Python calculations and google_search or url_context for live web info.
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
