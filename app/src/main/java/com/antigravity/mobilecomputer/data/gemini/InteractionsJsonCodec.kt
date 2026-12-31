package com.antigravity.mobilecomputer.data.gemini

import org.json.JSONArray
import org.json.JSONObject

object InteractionsJsonCodec {

    fun buildMode1Request(
        model: String,
        inputText: String?,
        attachments: List<InputAttachment>,
        functionResults: List<FunctionResultPayload>,
        previousInteractionId: String?,
        systemInstruction: String,
        includeBuiltInWebTools: Boolean = false
    ): String {
        val root = JSONObject()
        root.put("model", model)
        root.put("system_instruction", systemInstruction)
        root.put("store", true)
        if (!previousInteractionId.isNullOrBlank()) {
            root.put("previous_interaction_id", previousInteractionId)
        }
        root.put("tools", buildMode1Tools(includeBuiltInWebTools))
        root.put("input", buildInputArray(inputText, attachments, null, functionResults))
        return root.toString()
    }

    fun buildMode2Request(
        model: String,
        goalText: String?,
        screenshotBase64Png: String?,
        functionResults: List<FunctionResultPayload>,
        previousInteractionId: String?,
        systemInstruction: String
    ): String {
        val root = JSONObject()
        root.put("model", model)
        root.put("system_instruction", systemInstruction)
        root.put("store", true)
        if (!previousInteractionId.isNullOrBlank()) {
            root.put("previous_interaction_id", previousInteractionId)
        }
        root.put("tools", buildMode2Tools())
        root.put("input", buildInputArray(goalText, emptyList(), screenshotBase64Png, functionResults))
        return root.toString()
    }

    fun buildConnectionTestRequest(model: String): String {
        return JSONObject().apply {
            put("model", model)
            put("store", false)
            put("input", "Reply with OK.")
        }.toString()
    }

    fun parseInteractionResponse(rawJson: String): ParsedInteractionResponse {
        val root = JSONObject(rawJson)
        val id = root.optString("id", "")
        val status = root.optString("status", "")
        val steps = root.optJSONArray("steps") ?: JSONArray()

        val functionCalls = mutableListOf<FunctionCallInfo>()
        val toolCards = mutableListOf<ToolExecutionCard>()
        val outputSegments = mutableListOf<String>()

        for (i in 0 until steps.length()) {
            val step = steps.optJSONObject(i) ?: continue
            when (step.optString("type")) {
                "thought" -> {
                    val summaryArr = step.optJSONArray("summary")
                    val text = extractTextFromContentArray(summaryArr)
                    if (text.isNotBlank()) {
                        toolCards.add(ToolExecutionCard(title = "Thinking", detail = text.take(240)))
                    }
                }
                "google_search_call" -> {
                    val args = step.optJSONObject("arguments")
                    val queries = args?.optJSONArray("queries")?.let { jsonArrayToStrings(it) } ?: emptyList()
                    if (queries.isNotEmpty()) {
                        toolCards.add(
                            ToolExecutionCard(
                                title = "Google Search",
                                detail = queries.joinToString(", ")
                            )
                        )
                    }
                }
                "google_search_result" -> {
                    val resArr = step.optJSONArray("result")
                    val count = resArr?.length() ?: 0
                    if (count > 0) {
                        toolCards.add(
                            ToolExecutionCard(
                                title = "Search Results",
                                detail = "$count web source(s) retrieved"
                            )
                        )
                    }
                }
                "url_context_call" -> {
                    val args = step.optJSONObject("arguments")
                    val urls = args?.optJSONArray("urls")?.let { jsonArrayToStrings(it) } ?: emptyList()
                    if (urls.isNotEmpty()) {
                        toolCards.add(
                            ToolExecutionCard(
                                title = "Reading URL",
                                detail = urls.joinToString(", ")
                            )
                        )
                    }
                }
                "code_execution_call" -> {
                    val args = step.optJSONObject("arguments")
                    val code = args?.optString("code", "").orEmpty()
                    val lang = args?.optString("language", "Python").orEmpty().ifBlank { "Python" }
                    toolCards.add(
                        ToolExecutionCard(
                            title = "Run $lang",
                            detail = code.take(300)
                        )
                    )
                }
                "code_execution_result" -> {
                    val isErr = step.optBoolean("is_error", false)
                    val resValue = step.opt("result")
                    val text = when (resValue) {
                        is String -> resValue
                        is JSONArray -> extractTextFromContentArray(resValue)
                        else -> resValue?.toString().orEmpty()
                    }
                    toolCards.add(
                        ToolExecutionCard(
                            title = if (isErr) "Python Error" else "Python Output",
                            detail = text.ifBlank { "(no output)" }.take(400),
                            isError = isErr
                        )
                    )
                }
                "function_call" -> {
                    val callId = step.optString("id", "")
                    val name = step.optString("name", "")
                    val argsObj = step.optJSONObject("arguments") ?: JSONObject()
                    val argsMap = jsonObjectToMap(argsObj)
                    val safetyObj = argsObj.optJSONObject("safety_decision")
                    val safetyInfo = if (safetyObj != null) {
                        SafetyDecisionInfo(
                            decision = safetyObj.optString("decision", ""),
                            explanation = safetyObj.optString("explanation", "")
                        )
                    } else {
                        null
                    }
                    functionCalls.add(
                        FunctionCallInfo(
                            id = callId,
                            name = name,
                            arguments = argsMap,
                            safetyDecision = safetyInfo
                        )
                    )
                }
                "model_output" -> {
                    val content = step.optJSONArray("content")
                    val text = extractTextFromContentArray(content)
                    if (text.isNotBlank()) {
                        outputSegments.add(text)
                    }
                }
                else -> {
                    // Gracefully ignore future or unknown step types
                }
            }
        }

        val combinedOutput = if (outputSegments.isEmpty()) null else outputSegments.joinToString("\n").trim()
        return ParsedInteractionResponse(
            id = id,
            status = status,
            outputText = combinedOutput,
            functionCalls = functionCalls,
            toolCards = toolCards
        )
    }

    private fun buildInputArray(
        text: String?,
        attachments: List<InputAttachment>,
        screenshotBase64Png: String?,
        functionResults: List<FunctionResultPayload>
    ): JSONArray {
        val array = JSONArray()
        if (functionResults.isNotEmpty()) {
            for (fr in functionResults) {
                val resultContent = JSONArray().apply {
                    put(JSONObject().apply {
                        put("type", "text")
                        put("text", fr.resultJson)
                    })
                    if (!fr.screenshotBase64Png.isNullOrBlank()) {
                        put(JSONObject().apply {
                            put("type", "image")
                            put("data", fr.screenshotBase64Png)
                            put("mime_type", "image/png")
                        })
                    }
                }
                array.put(JSONObject().apply {
                    put("type", "function_result")
                    put("call_id", fr.callId)
                    put("name", fr.name)
                    if (fr.isError) put("is_error", true)
                    put("result", resultContent)
                })
            }
            return array
        }

        if (!text.isNullOrBlank()) {
            array.put(JSONObject().apply {
                put("type", "text")
                put("text", text)
            })
        }
        for (att in attachments) {
            when (att) {
                is InputAttachment.TextFile -> {
                    array.put(JSONObject().apply {
                        put("type", "text")
                        put("text", "Attached file (${att.name}):\n```\n${att.content}\n```")
                    })
                }
                is InputAttachment.Image -> {
                    array.put(JSONObject().apply {
                        put("type", "image")
                        put("data", att.base64Data)
                        put("mime_type", att.mimeType)
                    })
                }
                is InputAttachment.Document -> {
                    array.put(JSONObject().apply {
                        put("type", "document")
                        put("data", att.base64Data)
                        put("mime_type", att.mimeType)
                    })
                }
            }
        }
        if (!screenshotBase64Png.isNullOrBlank()) {
            array.put(JSONObject().apply {
                put("type", "image")
                put("data", screenshotBase64Png)
                put("mime_type", "image/png")
            })
        }
        return array
    }

    private fun buildMode1Tools(includeBuiltInWebTools: Boolean): JSONArray {
        return JSONArray().apply {
            if (includeBuiltInWebTools) {
                put(JSONObject().put("type", "google_search"))
                put(JSONObject().put("type", "code_execution"))
                put(JSONObject().put("type", "url_context"))
            }
            put(functionDecl("get_device_health", "Gets current Android battery percentage, temperature, charging state, thermal status, and device model.", emptyMap()))
            put(functionDecl("get_storage_and_ram", "Gets free/total internal storage and available/total RAM in MB/GB.", emptyMap()))
            put(functionDecl("get_network_status", "Gets current network transport (Wi-Fi or Cellular), validated internet status, and connection details.", emptyMap()))
            put(
                functionDecl(
                    "list_installed_apps",
                    "Lists installed launchable applications on the phone.",
                    mapOf("filter" to prop("string", "Optional case-insensitive app name filter."))
                )
            )
            put(
                functionDecl(
                    "open_app",
                    "Opens an installed app on the phone by app name or package name.",
                    mapOf("app_name_or_package" to prop("string", "The human-readable app name or Android package name.")),
                    required = listOf("app_name_or_package")
                )
            )
            put(
                functionDecl(
                    "open_settings_page",
                    "Opens a specific Android Settings page (wifi, bluetooth, battery, storage, apps, accessibility, display, sound, network, developer, main).",
                    mapOf("page" to prop("string", "Settings section name.")),
                    required = listOf("page")
                )
            )
            put(functionDecl("list_workspace_files", "Lists files stored in the app's local computer workspace.", emptyMap()))
            put(
                functionDecl(
                    "read_workspace_file",
                    "Reads text content of a file in the app's local computer workspace.",
                    mapOf("filename" to prop("string", "Filename inside workspace (no directory slashes).")),
                    required = listOf("filename")
                )
            )
            put(
                functionDecl(
                    "save_workspace_file",
                    "Saves text, notes, reports, or scripts to a file in the app's local computer workspace.",
                    mapOf(
                        "filename" to prop("string", "Target filename inside workspace (no directory slashes)."),
                        "content" to prop("string", "Text content to write.")
                    ),
                    required = listOf("filename", "content")
                )
            )
            put(
                functionDecl(
                    "run_ui_automation",
                    "Controls the phone screen across apps using Android Accessibility Service (tapping, scrolling, typing, navigating) to accomplish a multi-step goal.",
                    mapOf("goal" to prop("string", "Clear description of the UI automation task to execute on the phone screen.")),
                    required = listOf("goal")
                )
            )
        }
    }

    private fun buildMode2Tools(): JSONArray {
        return JSONArray().apply {
            put(JSONObject().apply {
                put("type", "computer_use")
                put("environment", "mobile")
                put("enable_prompt_injection_detection", true)
            })
            put(
                functionDecl(
                    "yield_to_user",
                    "Yields control back to the human user when a login, OTP, PIN, CAPTCHA, banking step, or ambiguous confirmation requires human action.",
                    mapOf("reason" to prop("string", "Explanation for why user action is needed.")),
                    required = listOf("reason")
                )
            )
        }
    }

    private fun functionDecl(
        name: String,
        description: String,
        properties: Map<String, JSONObject>,
        required: List<String> = emptyList()
    ): JSONObject {
        val propsObj = JSONObject()
        for ((k, v) in properties) {
            propsObj.put(k, v)
        }
        val paramsObj = JSONObject().apply {
            put("type", "object")
            put("properties", propsObj)
            if (required.isNotEmpty()) {
                put("required", JSONArray(required))
            }
        }
        return JSONObject().apply {
            put("type", "function")
            put("name", name)
            put("description", description)
            put("parameters", paramsObj)
        }
    }

    private fun prop(type: String, description: String): JSONObject {
        return JSONObject().apply {
            put("type", type)
            put("description", description)
        }
    }

    private fun extractTextFromContentArray(arr: JSONArray?): String {
        if (arr == null) return ""
        val sb = StringBuilder()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            if (item.optString("type") == "text") {
                val t = item.optString("text", "")
                if (t.isNotEmpty()) {
                    if (sb.isNotEmpty()) sb.append('\n')
                    sb.append(t)
                }
            }
        }
        return sb.toString()
    }

    private fun jsonArrayToStrings(arr: JSONArray): List<String> {
        val list = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "")
            if (s.isNotBlank()) list.add(s)
        }
        return list
    }

    private fun jsonObjectToMap(obj: JSONObject): Map<String, Any?> {
        val map = mutableMapOf<String, Any?>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            map[key] = jsonValueToKotlin(obj.opt(key))
        }
        return map
    }

    private fun jsonValueToKotlin(value: Any?): Any? = when (value) {
        null, JSONObject.NULL -> null
        is JSONObject -> jsonObjectToMap(value)
        is JSONArray -> (0 until value.length()).map { jsonValueToKotlin(value.opt(it)) }
        else -> value
    }
}
