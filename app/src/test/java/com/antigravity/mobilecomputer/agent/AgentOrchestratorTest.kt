package com.antigravity.mobilecomputer.agent

import com.antigravity.mobilecomputer.data.device.AppEntry
import com.antigravity.mobilecomputer.data.device.ChatHistoryStore
import com.antigravity.mobilecomputer.data.device.DeviceHealthSnapshot
import com.antigravity.mobilecomputer.data.device.DeviceToolsGateway
import com.antigravity.mobilecomputer.data.device.NetworkSnapshot
import com.antigravity.mobilecomputer.data.device.StorageRamSnapshot
import com.antigravity.mobilecomputer.data.device.WorkspaceStorage
import com.antigravity.mobilecomputer.data.gemini.ChatRole
import com.antigravity.mobilecomputer.data.gemini.FunctionCallInfo
import com.antigravity.mobilecomputer.data.gemini.GeminiInteractionsGateway
import com.antigravity.mobilecomputer.data.gemini.ParsedInteractionResponse
import com.antigravity.mobilecomputer.data.gemini.SafetyDecisionInfo
import com.antigravity.mobilecomputer.data.security.AppSettingsStore
import com.antigravity.mobilecomputer.service.ConfirmationPrompter
import com.antigravity.mobilecomputer.service.GuardrailCategory
import com.antigravity.mobilecomputer.service.NodeSnapshot
import com.antigravity.mobilecomputer.service.PhoneController
import com.antigravity.mobilecomputer.service.ScreenCaptureResult
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AgentOrchestratorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun mode1_executesDeviceHealthToolAndEmitsFinalResponse() = runTest {
        val gateway = FakeGateway(
            listOf(
                Result.success(
                    ParsedInteractionResponse(
                        id = "int_1",
                        status = "requires_action",
                        outputText = null,
                        functionCalls = listOf(
                            FunctionCallInfo(
                                id = "call_health",
                                name = "get_device_health",
                                arguments = emptyMap(),
                                safetyDecision = null
                            )
                        ),
                        toolCards = emptyList()
                    )
                ),
                Result.success(
                    ParsedInteractionResponse(
                        id = "int_2",
                        status = "completed",
                        outputText = "Battery is 85% and healthy.",
                        functionCalls = emptyList(),
                        toolCards = emptyList()
                    )
                )
            )
        )

        val orchestrator = createOrchestrator(gateway = gateway)
        orchestrator.sendUserMessage("Battery check karo")

        assertEquals(2, gateway.recordedBodies.size)
        val secondBody = JSONObject(gateway.recordedBodies[1])
        assertEquals("int_1", secondBody.getString("previous_interaction_id"))
        val fr = secondBody.getJSONArray("input").getJSONObject(0)
        assertEquals("function_result", fr.getString("type"))
        assertEquals("call_health", fr.getString("call_id"))
        val resultText = fr.getJSONArray("result").getJSONObject(0).getString("text")
        assertTrue(resultText.contains("85"))

        val messages = orchestrator.uiState.value.messages
        val last = messages.last()
        assertEquals(ChatRole.ASSISTANT, last.role)
        assertEquals("Battery is 85% and healthy.", last.text)
        assertFalse(orchestrator.uiState.value.isRunning)
    }

    @Test
    fun mode1ToMode2Handoff_runsComputerUseLoopAndExecutesClick() = runTest {
        val gateway = FakeGateway(
            listOf(
                // Mode 1 requests run_ui_automation
                Result.success(
                    ParsedInteractionResponse(
                        id = "m1_1",
                        status = "requires_action",
                        outputText = null,
                        functionCalls = listOf(
                            FunctionCallInfo(
                                id = "call_auto",
                                name = "run_ui_automation",
                                arguments = mapOf("goal" to "Tap button in Calculator"),
                                safetyDecision = null
                            )
                        ),
                        toolCards = emptyList()
                    )
                ),
                // Mode 2 turn 1 requests click(500, 500)
                Result.success(
                    ParsedInteractionResponse(
                        id = "m2_1",
                        status = "requires_action",
                        outputText = null,
                        functionCalls = listOf(
                            FunctionCallInfo(
                                id = "cu_click_1",
                                name = "click",
                                arguments = mapOf("x" to 500, "y" to 500, "intent" to "Tap 5 button"),
                                safetyDecision = null
                            )
                        ),
                        toolCards = emptyList()
                    )
                ),
                // Mode 2 turn 2 finishes
                Result.success(
                    ParsedInteractionResponse(
                        id = "m2_2",
                        status = "completed",
                        outputText = "Clicked 5 button in Calculator.",
                        functionCalls = emptyList(),
                        toolCards = emptyList()
                    )
                ),
                // Mode 1 turn 2 receives run_ui_automation result and concludes
                Result.success(
                    ParsedInteractionResponse(
                        id = "m1_2",
                        status = "completed",
                        outputText = "Calculator me 5 dabaa diya gaya hai.",
                        functionCalls = emptyList(),
                        toolCards = emptyList()
                    )
                )
            )
        )
        val phone = FakePhoneController()
        val prompter = FakeConfirmationPrompter(approveAll = true)

        val orchestrator = createOrchestrator(gateway = gateway, phone = phone, prompter = prompter)
        orchestrator.sendUserMessage("Calculator me 5 dabao")

        assertEquals(1, phone.clickedPoints.size)
        assertEquals(540f, phone.clickedPoints[0].first, 0.1f)
        assertEquals(1200f, phone.clickedPoints[0].second, 0.1f)
        assertTrue(prompter.statusShown)
        assertTrue(prompter.statusHidden)
        assertEquals("Calculator me 5 dabaa diya gaya hai.", orchestrator.uiState.value.messages.last().text)
    }

    @Test
    fun mode2_pausesOnSafetyDecision_allowsWithAcknowledgementAndAbortsOnDeny() = runTest {
        // Case A: User allows -> executes click and sends safety_acknowledgement: true
        val allowGateway = FakeGateway(
            listOf(
                Result.success(
                    ParsedInteractionResponse(
                        id = "m2_1",
                        status = "requires_action",
                        outputText = null,
                        functionCalls = listOf(
                            FunctionCallInfo(
                                id = "cu_send",
                                name = "click",
                                arguments = mapOf("x" to 900, "y" to 900, "intent" to "Tap Send button"),
                                safetyDecision = SafetyDecisionInfo("require_confirmation", "Confirm sending message")
                            )
                        ),
                        toolCards = emptyList()
                    )
                ),
                Result.success(
                    ParsedInteractionResponse(
                        id = "m2_2",
                        status = "completed",
                        outputText = "Message sent.",
                        functionCalls = emptyList(),
                        toolCards = emptyList()
                    )
                )
            )
        )
        val allowPhone = FakePhoneController(
            hitNode = NodeSnapshot(text = "Send", contentDescription = "Send", windowPackage = "com.whatsapp")
        )
        val allowPrompter = FakeConfirmationPrompter(approveAll = true)
        val allowOrchestrator = createOrchestrator(gateway = allowGateway, phone = allowPhone, prompter = allowPrompter)

        allowOrchestrator.sendUserMessage("Send WhatsApp draft", forceScreenControl = true)

        assertEquals(1, allowPrompter.confirmationsAsked.size)
        assertEquals(1, allowPhone.clickedPoints.size)
        val followUpJson = allowGateway.recordedBodies[1]
        assertTrue("Expected safety_acknowledgement in follow-up result", followUpJson.contains("safety_acknowledgement"))

        // Case B: User denies -> click is NOT executed and loop aborts
        val denyGateway = FakeGateway(
            listOf(
                Result.success(
                    ParsedInteractionResponse(
                        id = "m2_d1",
                        status = "requires_action",
                        outputText = null,
                        functionCalls = listOf(
                            FunctionCallInfo(
                                id = "cu_pay",
                                name = "click",
                                arguments = mapOf("x" to 500, "y" to 850, "intent" to "Pay ₹500"),
                                safetyDecision = null
                            )
                        ),
                        toolCards = emptyList()
                    )
                )
            )
        )
        val denyPhone = FakePhoneController(
            hitNode = NodeSnapshot(text = "Pay ₹500", windowPackage = "com.example.wallet")
        )
        val denyPrompter = FakeConfirmationPrompter(approveAll = false)
        val denyOrchestrator = createOrchestrator(gateway = denyGateway, phone = denyPhone, prompter = denyPrompter)

        denyOrchestrator.sendUserMessage("Pay bill", forceScreenControl = true)

        assertEquals(1, denyPrompter.confirmationsAsked.size)
        assertEquals(0, denyPhone.clickedPoints.size)
        assertTrue(denyOrchestrator.uiState.value.messages.last().text.contains("stopped", ignoreCase = true) ||
            denyOrchestrator.uiState.value.messages.last().text.contains("denied", ignoreCase = true) ||
            denyOrchestrator.uiState.value.messages.last().text.contains("cancel", ignoreCase = true))
    }

    @Test
    fun mode2_abortsImmediatelyWhenScreenIsProtectedFlagSecure() = runTest {
        val gateway = FakeGateway(emptyList())
        val phone = FakePhoneController(
            captureResult = ScreenCaptureResult.ProtectedOrBlocked("FLAG_SECURE banking screen")
        )
        val orchestrator = createOrchestrator(gateway = gateway, phone = phone)

        orchestrator.sendUserMessage("Open banking app and check balance", forceScreenControl = true)

        assertEquals(0, gateway.recordedBodies.size)
        val lastText = orchestrator.uiState.value.messages.last().text
        assertTrue(lastText.contains("protected", ignoreCase = true) || lastText.contains("FLAG_SECURE", ignoreCase = true))
    }

    @Test
    fun mode2_haltsCleanlyAt20StepLimit() = runTest {
        val infiniteClickResponses = (1..25).map { idx ->
            Result.success(
                ParsedInteractionResponse(
                    id = "m2_step_$idx",
                    status = "requires_action",
                    outputText = null,
                    functionCalls = listOf(
                        FunctionCallInfo(
                            id = "call_$idx",
                            name = "click",
                            arguments = mapOf("x" to 100, "y" to 100, "intent" to "Tap next"),
                            safetyDecision = null
                        )
                    ),
                    toolCards = emptyList()
                )
            )
        }
        val gateway = FakeGateway(infiniteClickResponses)
        val phone = FakePhoneController()
        val orchestrator = createOrchestrator(gateway = gateway, phone = phone)

        orchestrator.sendUserMessage("Keep tapping", forceScreenControl = true)

        assertEquals(20, phone.clickedPoints.size)
        val lastText = orchestrator.uiState.value.messages.last().text
        assertTrue(lastText.contains("20", ignoreCase = true))
    }

    @Test
    fun mode1_preservesLastSettledInteractionIdWhenFollowUpRequiresActionFails() = runTest {
        val gateway = FakeGateway(
            listOf(
                // Turn 1 settles cleanly
                Result.success(
                    ParsedInteractionResponse(
                        id = "settled_1",
                        status = "completed",
                        outputText = "First reply",
                        functionCalls = emptyList(),
                        toolCards = emptyList()
                    )
                ),
                // Turn 2 returns requires_action, then follow-up network call fails!
                Result.success(
                    ParsedInteractionResponse(
                        id = "broken_pending_2",
                        status = "requires_action",
                        outputText = null,
                        functionCalls = listOf(
                            FunctionCallInfo("fc_h", "get_device_health", emptyMap(), null)
                        ),
                        toolCards = emptyList()
                    )
                ),
                Result.failure(IllegalStateException("Timeout sending function_result")),
                // Turn 3: new user message must reference settled_1, NOT broken_pending_2
                Result.success(
                    ParsedInteractionResponse(
                        id = "settled_3",
                        status = "completed",
                        outputText = "Recovered cleanly",
                        functionCalls = emptyList(),
                        toolCards = emptyList()
                    )
                )
            )
        )
        val orchestrator = createOrchestrator(gateway = gateway)

        orchestrator.sendUserMessage("Hi")
        assertEquals("settled_1", orchestrator.uiState.value.currentInteractionId)

        orchestrator.sendUserMessage("Check health")
        assertEquals("settled_1", orchestrator.uiState.value.currentInteractionId)

        orchestrator.sendUserMessage("Try again")
        val thirdReq = JSONObject(gateway.recordedBodies[3])
        assertEquals("settled_1", thirdReq.getString("previous_interaction_id"))
        assertEquals("settled_3", orchestrator.uiState.value.currentInteractionId)
    }

    @Test
    fun mode2_abortsBeforeUploadingScreenshotWhenWindowHasPinScreen() = runTest {
        val gateway = FakeGateway(emptyList())
        val phone = FakePhoneController(
            windowText = "Enter 6-digit UPI PIN",
            windowPackage = "com.phonepe.app",
            hasPasswordField = true
        )
        val orchestrator = createOrchestrator(gateway = gateway, phone = phone)

        orchestrator.sendUserMessage("Pay now", forceScreenControl = true)

        assertEquals("Must not upload screenshot when PIN screen is already active", 0, gateway.recordedBodies.size)
        assertEquals(0, phone.captureCount)
        assertTrue(orchestrator.uiState.value.messages.last().text.contains("PIN", ignoreCase = true))
    }

    @Test
    fun mode2_openAppHonorsExtraPromptsToggleAndMode1StopsOnMode2Denial() = runTest {
        val gateway = FakeGateway(
            listOf(
                // Mode 1 triggers run_ui_automation
                Result.success(
                    ParsedInteractionResponse(
                        id = "m1_1",
                        status = "requires_action",
                        outputText = null,
                        functionCalls = listOf(
                            FunctionCallInfo("call_auto", "run_ui_automation", mapOf("goal" to "Open Calculator"), null)
                        ),
                        toolCards = emptyList()
                    )
                ),
                // Mode 2 requests open_app("Calculator")
                Result.success(
                    ParsedInteractionResponse(
                        id = "m2_1",
                        status = "requires_action",
                        outputText = null,
                        functionCalls = listOf(
                            FunctionCallInfo("cu_open", "open_app", mapOf("app_name" to "Calculator", "intent" to "Open Calculator"), null)
                        ),
                        toolCards = emptyList()
                    )
                ),
                // Extra Mode 1 response that MUST NOT be called after Mode 2 user denies!
                Result.success(
                    ParsedInteractionResponse(
                        id = "m1_retry_should_not_run",
                        status = "completed",
                        outputText = "Should not reach here",
                        functionCalls = emptyList(),
                        toolCards = emptyList()
                    )
                )
            )
        )
        val prompter = FakeConfirmationPrompter(approveAll = false)
        val orchestrator = createOrchestrator(gateway = gateway, prompter = prompter, extraPrompts = true)

        orchestrator.sendUserMessage("Calculator kholo")

        assertEquals(1, prompter.confirmationsAsked.size)
        assertEquals(GuardrailCategory.OPTIONAL_APP_OR_FILE, prompter.confirmationsAsked[0].third)
        // Mode 1 must stop immediately on Mode 2 denial without sending a retry call to Gemini
        assertEquals(2, gateway.recordedBodies.size)
        assertTrue(orchestrator.uiState.value.messages.last().text.contains("denied", ignoreCase = true) ||
            orchestrator.uiState.value.messages.last().text.contains("stopped", ignoreCase = true))
    }

    @Test
    fun mode1_andMode2_surfaceErrorWhenResponseStatusIsFailed() = runTest {
        val gateway = FakeGateway(
            listOf(
                Result.success(
                    ParsedInteractionResponse(
                        id = "failed_1",
                        status = "failed",
                        outputText = null,
                        functionCalls = emptyList(),
                        toolCards = emptyList()
                    )
                )
            )
        )
        val orchestrator = createOrchestrator(gateway = gateway)
        orchestrator.sendUserMessage("Run task")

        val lastText = orchestrator.uiState.value.messages.last().text
        assertTrue("Expected failure notice instead of 'Done.': got '$lastText'", lastText.contains("failed", ignoreCase = true))
    }

    @Test
    fun stopCurrentRun_unblocksSuspendedConfirmationWithoutDeadlock() = runTest {
        val gateway = FakeGateway(
            listOf(
                Result.success(
                    ParsedInteractionResponse(
                        id = "m2_block",
                        status = "requires_action",
                        outputText = null,
                        functionCalls = listOf(
                            FunctionCallInfo(
                                id = "cu_del",
                                name = "click",
                                arguments = mapOf("x" to 500, "y" to 500, "intent" to "Delete file"),
                                safetyDecision = null
                            )
                        ),
                        toolCards = emptyList()
                    )
                )
            )
        )
        val phone = FakePhoneController(hitNode = NodeSnapshot(text = "Delete", windowPackage = "com.android.files"))
        val suspendingPrompter = object : ConfirmationPrompter {
            private var deferred: kotlinx.coroutines.CompletableDeferred<Boolean>? = null
            override suspend fun confirmAction(title: String, reason: String, category: GuardrailCategory): Boolean {
                val d = kotlinx.coroutines.CompletableDeferred<Boolean>()
                deferred = d
                return d.await()
            }
            override fun showStatus(statusText: String, onStop: () -> Unit) {}
            override fun hideStatus() {
                deferred?.let { if (!it.isCompleted) it.complete(false) }
            }
        }
        val orchestrator = createOrchestrator(gateway = gateway, phone = phone, prompter = suspendingPrompter)

        val job = launch {
            orchestrator.sendUserMessage("Delete file", forceScreenControl = true)
        }
        yield()
        yield()
        orchestrator.stopCurrentRun()
        job.join()

        assertEquals(0, phone.clickedPoints.size)
        assertFalse(orchestrator.uiState.value.isRunning)
    }

    @Test
    fun mode1_byDefault_omitsBuiltInWebToolsForFreeTierCompatibility() = runTest {
        val gateway = FakeGateway(
            listOf(
                Result.success(
                    ParsedInteractionResponse(
                        id = "int_free_1",
                        status = "completed",
                        outputText = "Hello! Main madad ke liye ready hu.",
                        functionCalls = emptyList(),
                        toolCards = emptyList()
                    )
                )
            )
        )
        val orchestrator = createOrchestrator(gateway = gateway, webToolsEnabled = false)
        orchestrator.sendUserMessage("hi")

        assertEquals(1, gateway.recordedBodies.size)
        val body = JSONObject(gateway.recordedBodies[0])
        val tools = body.getJSONArray("tools")
        val types = (0 until tools.length()).map { tools.getJSONObject(it).getString("type") }
        assertFalse(types.contains("google_search"))
        assertFalse(types.contains("code_execution"))
        assertFalse(types.contains("url_context"))
        assertEquals(10, tools.length())
    }

    @Test
    fun mode1_whenWebToolsEnabledHits429_retriesWithoutBuiltInWebTools() = runTest {
        val gateway = FakeGateway(
            listOf(
                Result.failure(IllegalStateException("Rate limit or quota exceeded (429): quota_exceeded for google_search")),
                Result.success(
                    ParsedInteractionResponse(
                        id = "int_retry_ok",
                        status = "completed",
                        outputText = "Namaste! Kaise madad karu?",
                        functionCalls = emptyList(),
                        toolCards = emptyList()
                    )
                )
            )
        )
        val orchestrator = createOrchestrator(gateway = gateway, webToolsEnabled = true)
        orchestrator.sendUserMessage("hi")

        assertEquals(2, gateway.recordedBodies.size)
        val firstTypes = JSONObject(gateway.recordedBodies[0]).getJSONArray("tools")
            .let { arr -> (0 until arr.length()).map { arr.getJSONObject(it).getString("type") } }
        val secondTypes = JSONObject(gateway.recordedBodies[1]).getJSONArray("tools")
            .let { arr -> (0 until arr.length()).map { arr.getJSONObject(it).getString("type") } }

        assertTrue(firstTypes.contains("google_search"))
        assertFalse(secondTypes.contains("google_search"))
        assertFalse(secondTypes.contains("code_execution"))
        assertFalse(secondTypes.contains("url_context"))

        val last = orchestrator.uiState.value.messages.last()
        assertEquals("Namaste! Kaise madad karu?", last.text)
        assertTrue(last.toolCards.any { it.title.contains("Fallback", ignoreCase = true) })
    }

    @Test
    fun mode2_when429Returned_mentionsDirectScreenModePaidTierAndAccessibilityAlternative() = runTest {
        val gateway = FakeGateway(
            listOf(
                Result.failure(IllegalStateException("Rate limit or quota exceeded (429): You exceeded your current quota"))
            )
        )
        val orchestrator = createOrchestrator(gateway = gateway)
        orchestrator.sendUserMessage("Open Settings", forceScreenControl = true)

        val lastText = orchestrator.uiState.value.messages.last().text
        assertTrue(lastText.contains("429"))
        assertTrue(lastText.contains("Direct Screen Mode", ignoreCase = true))
        assertTrue(lastText.contains("Paid Tier", ignoreCase = true))
    }

    private fun createOrchestrator(
        gateway: FakeGateway,
        phone: FakePhoneController = FakePhoneController(),
        prompter: ConfirmationPrompter = FakeConfirmationPrompter(approveAll = true),
        extraPrompts: Boolean = false,
        webToolsEnabled: Boolean = false
    ): AgentOrchestrator {
        return AgentOrchestrator(
            gateway = gateway,
            settingsStore = FakeSettingsStore(
                extraPromptsEnabled = extraPrompts,
                webToolsEnabled = webToolsEnabled
            ),
            deviceTools = FakeDeviceTools(),
            workspaceStorage = WorkspaceStorage(tempFolder.newFolder("ws_${System.nanoTime()}")),
            phoneController = phone,
            confirmationPrompter = prompter,
            chatHistoryStore = ChatHistoryStore(File(tempFolder.root, "hist_${System.nanoTime()}.json")),
            settleDelayMs = 0L
        )
    }

    private class FakeGateway(
        private val responses: List<Result<ParsedInteractionResponse>>
    ) : GeminiInteractionsGateway {
        val recordedBodies = mutableListOf<String>()
        private var index = 0

        override suspend fun createInteraction(apiKey: String, bodyJson: String): Result<ParsedInteractionResponse> {
            recordedBodies.add(bodyJson)
            if (index >= responses.size) {
                return Result.failure(IllegalStateException("No more fake responses"))
            }
            return responses[index++]
        }

        override suspend fun testConnection(apiKey: String, model: String): Result<String> = Result.success("OK")
    }

    private class FakeSettingsStore(
        private var apiKey: String = "test_key",
        private var model: String = "gemini-4-hydrogen",
        private var extraPromptsEnabled: Boolean = false,
        private var webToolsEnabled: Boolean = false
    ) : AppSettingsStore {
        override fun getApiKey(): String = apiKey
        override fun setApiKey(key: String) { apiKey = key }
        override fun getSelectedModel(): String = model
        override fun setSelectedModel(model: String) { this.model = model }
        override fun isExtraPromptsEnabled(): Boolean = extraPromptsEnabled
        override fun setExtraPromptsEnabled(enabled: Boolean) { extraPromptsEnabled = enabled }
        override fun isWebToolsEnabled(): Boolean = webToolsEnabled
        override fun setWebToolsEnabled(enabled: Boolean) { webToolsEnabled = enabled }
    }

    private class FakeDeviceTools : DeviceToolsGateway {
        override fun getDeviceHealth() = DeviceHealthSnapshot(
            batteryPercent = 85,
            isCharging = false,
            chargeSource = "Battery",
            temperatureCelsius = 32.5f,
            voltageMv = 4100,
            batteryHealth = "Good",
            thermalStatus = "Normal",
            deviceModel = "Pixel Test",
            androidVersion = "14",
            sdkInt = 34
        )

        override fun getStorageAndRam() = StorageRamSnapshot(40000L, 128000L, 3500L, 8192L, false)
        override fun getNetworkStatus() = NetworkSnapshot(true, true, "Wi-Fi", 50000, 20000, false)
        override fun listInstalledApps(filter: String?) = listOf(AppEntry("Calculator", "com.android.calculator2"))
        override fun findBestAppMatch(query: String) = AppEntry("Calculator", "com.android.calculator2")
        override fun openApp(appNameOrPackage: String) = true
        override fun openSettingsPage(page: String) = true
    }

    private class FakePhoneController(
        private val accessibilityEnabled: Boolean = true,
        private val captureResult: ScreenCaptureResult = ScreenCaptureResult.Success("FAKE_PNG", 1080, 2400, "com.android.calculator2"),
        private val hitNode: NodeSnapshot = NodeSnapshot(text = "5", windowPackage = "com.android.calculator2"),
        private val focusedNode: NodeSnapshot = hitNode,
        private val windowPackage: String = hitNode.windowPackage,
        private val windowText: String = "",
        private val hasPasswordField: Boolean = false
    ) : PhoneController {
        val clickedPoints = mutableListOf<Pair<Float, Float>>()
        var captureCount = 0

        override fun isAccessibilityEnabled(): Boolean = accessibilityEnabled
        override suspend fun captureScreen(): ScreenCaptureResult {
            captureCount++
            return captureResult
        }
        override fun hitTestNode(px: Float, py: Float): NodeSnapshot = hitNode
        override fun hitTestFocusedNode(): NodeSnapshot = focusedNode
        override fun scanWindowSecurity(): Pair<String, Boolean> = (if (windowText.isBlank()) windowPackage else "$windowPackage $windowText") to hasPasswordField
        override suspend fun performClick(px: Float, py: Float): Boolean {
            clickedPoints.add(px to py)
            return true
        }
        override suspend fun performLongPress(px: Float, py: Float, durationMs: Long): Boolean = true
        override suspend fun performDrag(startX: Float, startY: Float, endX: Float, endY: Float): Boolean = true
        override suspend fun performType(text: String, pressEnter: Boolean): Boolean = true
        override fun performGlobalBack(): Boolean = true
        override fun performGlobalKey(key: String): Boolean = true
    }

    private class FakeConfirmationPrompter(
        private val approveAll: Boolean
    ) : ConfirmationPrompter {
        val confirmationsAsked = mutableListOf<Triple<String, String, GuardrailCategory>>()
        var statusShown = false
        var statusHidden = false

        override suspend fun confirmAction(title: String, reason: String, category: GuardrailCategory): Boolean {
            confirmationsAsked.add(Triple(title, reason, category))
            return approveAll
        }

        override fun showStatus(statusText: String, onStop: () -> Unit) {
            statusShown = true
        }

        override fun hideStatus() {
            statusHidden = true
        }
    }
}
