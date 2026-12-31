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
import kotlinx.coroutines.test.runTest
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

    private fun createOrchestrator(
        gateway: FakeGateway,
        phone: FakePhoneController = FakePhoneController(),
        prompter: FakeConfirmationPrompter = FakeConfirmationPrompter(approveAll = true),
        extraPrompts: Boolean = false
    ): AgentOrchestrator {
        return AgentOrchestrator(
            gateway = gateway,
            settingsStore = FakeSettingsStore(extraPromptsEnabled = extraPrompts),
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
        private var extraPromptsEnabled: Boolean = false
    ) : AppSettingsStore {
        override fun getApiKey(): String = apiKey
        override fun setApiKey(key: String) { apiKey = key }
        override fun getSelectedModel(): String = model
        override fun setSelectedModel(model: String) { this.model = model }
        override fun isExtraPromptsEnabled(): Boolean = extraPromptsEnabled
        override fun setExtraPromptsEnabled(enabled: Boolean) { extraPromptsEnabled = enabled }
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
        private val hitNode: NodeSnapshot = NodeSnapshot(text = "5", windowPackage = "com.android.calculator2")
    ) : PhoneController {
        val clickedPoints = mutableListOf<Pair<Float, Float>>()

        override fun isAccessibilityEnabled(): Boolean = accessibilityEnabled
        override suspend fun captureScreen(): ScreenCaptureResult = captureResult
        override fun hitTestNode(px: Float, py: Float): NodeSnapshot = hitNode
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
