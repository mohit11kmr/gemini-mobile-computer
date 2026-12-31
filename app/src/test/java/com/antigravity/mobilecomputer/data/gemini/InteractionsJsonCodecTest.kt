package com.antigravity.mobilecomputer.data.gemini

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InteractionsJsonCodecTest {

    @Test
    fun buildMode1Request_omitsBuiltInWebToolsByDefaultForFreeTier() {
        val reqStr = InteractionsJsonCodec.buildMode1Request(
            model = SupportedGeminiModels.DEFAULT_MODEL,
            inputText = "hi",
            attachments = emptyList(),
            functionResults = emptyList(),
            previousInteractionId = null,
            systemInstruction = "Help user on Android"
        )

        val json = JSONObject(reqStr)
        val tools = json.getJSONArray("tools")
        val toolTypes = (0 until tools.length()).map { tools.getJSONObject(it).getString("type") }
        assertFalse(toolTypes.contains("google_search"))
        assertFalse(toolTypes.contains("code_execution"))
        assertFalse(toolTypes.contains("url_context"))
        assertEquals(10, tools.length())
    }

    @Test
    fun buildMode1Request_includesAllToolsFollowUpFieldsAndOmitsToolChoiceAuto() {
        val reqStr = InteractionsJsonCodec.buildMode1Request(
            model = SupportedGeminiModels.DEFAULT_MODEL,
            inputText = "Mera battery check karo",
            attachments = emptyList(),
            functionResults = emptyList(),
            previousInteractionId = "int_prev_123",
            systemInstruction = "Help user on Android",
            includeBuiltInWebTools = true
        )

        val json = JSONObject(reqStr)
        assertEquals("gemini-4-hydrogen", json.getString("model"))
        assertEquals("int_prev_123", json.getString("previous_interaction_id"))
        assertEquals("Help user on Android", json.getString("system_instruction"))
        assertFalse("Must not send generation_config.tool_choice auto when mixing tools", json.has("generation_config"))

        val tools = json.getJSONArray("tools")
        val toolTypes = (0 until tools.length()).map { tools.getJSONObject(it).getString("type") }
        assertTrue(toolTypes.contains("google_search"))
        assertTrue(toolTypes.contains("code_execution"))
        assertTrue(toolTypes.contains("url_context"))

        val fnNames = (0 until tools.length())
            .map { tools.getJSONObject(it) }
            .filter { it.getString("type") == "function" }
            .map { it.getString("name") }
        assertEquals(10, fnNames.size)
        assertTrue(fnNames.containsAll(
            listOf(
                "get_device_health",
                "get_storage_and_ram",
                "get_network_status",
                "list_installed_apps",
                "open_app",
                "open_settings_page",
                "list_workspace_files",
                "read_workspace_file",
                "save_workspace_file",
                "run_ui_automation"
            )
        ))
    }

    @Test
    fun buildMode1Request_encodesAttachmentsAndFunctionResults() {
        val reqStr = InteractionsJsonCodec.buildMode1Request(
            model = "gemini-3.8-flash",
            inputText = "Analyze attached log, image, and PDF",
            attachments = listOf(
                InputAttachment.TextFile(name = "bug.log", content = "Fatal Exception"),
                InputAttachment.Image(name = "screen.png", mimeType = "image/png", base64Data = "AAAA"),
                InputAttachment.Document(name = "bill.pdf", mimeType = "application/pdf", base64Data = "PDF_B64")
            ),
            functionResults = emptyList(),
            previousInteractionId = null,
            systemInstruction = "Sys"
        )
        val json = JSONObject(reqStr)
        assertFalse(json.has("previous_interaction_id"))
        val inputArr = json.getJSONArray("input")
        assertEquals(4, inputArr.length())
        assertEquals("text", inputArr.getJSONObject(0).getString("type"))
        assertTrue(inputArr.getJSONObject(1).getString("text").contains("bug.log"))
        assertEquals("image", inputArr.getJSONObject(2).getString("type"))
        assertEquals("AAAA", inputArr.getJSONObject(2).getString("data"))
        assertEquals("document", inputArr.getJSONObject(3).getString("type"))
        assertEquals("application/pdf", inputArr.getJSONObject(3).getString("mime_type"))
        assertEquals("PDF_B64", inputArr.getJSONObject(3).getString("data"))
    }

    @Test
    fun buildMode2Request_configuresMobileComputerUseAndEncodesFunctionResultWithScreenshot() {
        val initialStr = InteractionsJsonCodec.buildMode2Request(
            model = "gemini-4-hydrogen",
            goalText = "Open Calculator",
            screenshotBase64Png = "INIT_PNG_B64",
            functionResults = emptyList(),
            previousInteractionId = null,
            systemInstruction = "Control phone safely"
        )
        val initial = JSONObject(initialStr)
        val tools = initial.getJSONArray("tools")
        val cuTool = tools.getJSONObject(0)
        assertEquals("computer_use", cuTool.getString("type"))
        assertEquals("mobile", cuTool.getString("environment"))
        assertTrue(cuTool.getBoolean("enable_prompt_injection_detection"))
        assertEquals("yield_to_user", tools.getJSONObject(1).getString("name"))

        val initInput = initial.getJSONArray("input")
        assertEquals("Open Calculator", initInput.getJSONObject(0).getString("text"))
        assertEquals("INIT_PNG_B64", initInput.getJSONObject(1).getString("data"))

        val followUpStr = InteractionsJsonCodec.buildMode2Request(
            model = "gemini-4-hydrogen",
            goalText = null,
            screenshotBase64Png = null,
            functionResults = listOf(
                FunctionResultPayload(
                    callId = "call_1",
                    name = "click",
                    resultJson = """{"status":"ok","safety_acknowledgement":true}""",
                    screenshotBase64Png = "NEXT_PNG_B64",
                    isError = false
                )
            ),
            previousInteractionId = "int_m2_1",
            systemInstruction = "Control phone safely"
        )
        val followUp = JSONObject(followUpStr)
        assertEquals("int_m2_1", followUp.getString("previous_interaction_id"))
        val step = followUp.getJSONArray("input").getJSONObject(0)
        assertEquals("function_result", step.getString("type"))
        assertEquals("call_1", step.getString("call_id"))
        assertEquals("click", step.getString("name"))
        val resultArr = step.getJSONArray("result")
        assertEquals("text", resultArr.getJSONObject(0).getString("type"))
        assertTrue(resultArr.getJSONObject(0).getString("text").contains("safety_acknowledgement"))
        assertEquals("image", resultArr.getJSONObject(1).getString("type"))
        assertEquals("NEXT_PNG_B64", resultArr.getJSONObject(1).getString("data"))
    }

    @Test
    fun parseInteractionResponse_extractsAllStepsSafetyDecisionAndIgnoresUnknownStep() {
        val raw = """
            {
              "id": "int_999",
              "status": "requires_action",
              "steps": [
                {"type": "thought", "summary": [{"type": "text", "text": "Checking battery"}]},
                {"type": "google_search_call", "id": "gs_1", "arguments": {"queries": ["android 14 battery"]}},
                {"type": "google_search_result", "call_id": "gs_1", "result": [{"title": "Android docs"}]},
                {"type": "code_execution_call", "id": "ce_1", "arguments": {"language": "PYTHON", "code": "print(42)"}},
                {"type": "code_execution_result", "call_id": "ce_1", "is_error": false, "result": "42"},
                {"type": "future_unknown_step", "payload": 123},
                {
                  "type": "function_call",
                  "id": "fc_1",
                  "name": "click",
                  "arguments": {
                    "x": 500,
                    "y": 800,
                    "intent": "Click Send button",
                    "safety_decision": {
                      "decision": "require_confirmation",
                      "explanation": "Sending external message"
                    }
                  }
                },
                {
                  "type": "model_output",
                  "content": [
                    {"type": "text", "text": "Please confirm sending."}
                  ]
                }
              ]
            }
        """.trimIndent()

        val parsed = InteractionsJsonCodec.parseInteractionResponse(raw)
        assertEquals("int_999", parsed.id)
        assertEquals("requires_action", parsed.status)
        assertEquals("Please confirm sending.", parsed.outputText)
        assertEquals(1, parsed.functionCalls.size)
        val fc = parsed.functionCalls[0]
        assertEquals("fc_1", fc.id)
        assertEquals("click", fc.name)
        assertEquals(500, fc.arguments["x"])
        assertNotNull(fc.safetyDecision)
        assertEquals("require_confirmation", fc.safetyDecision?.decision)
        assertEquals("Sending external message", fc.safetyDecision?.explanation)
        assertTrue(parsed.toolCards.any { it.title.contains("Search") })
        assertTrue(parsed.toolCards.any { it.title.contains("Python") && it.detail.contains("42") })
    }

    @Test
    fun parseInteractionResponse_handlesMissingOptionalFieldsGracefully() {
        val raw = """{"id": "int_min", "status": "completed", "steps": []}"""
        val parsed = InteractionsJsonCodec.parseInteractionResponse(raw)
        assertEquals("int_min", parsed.id)
        assertEquals("completed", parsed.status)
        assertNull(parsed.outputText)
        assertTrue(parsed.functionCalls.isEmpty())
        assertTrue(parsed.toolCards.isEmpty())
    }
}
