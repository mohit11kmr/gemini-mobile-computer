package com.antigravity.mobilecomputer.data.gemini

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

interface GeminiInteractionsGateway {
    suspend fun createInteraction(apiKey: String, bodyJson: String): Result<ParsedInteractionResponse>
    suspend fun testConnection(apiKey: String, model: String): Result<String>
}

class InteractionsApiClient(
    private val httpClient: OkHttpClient = defaultHttpClient()
) : GeminiInteractionsGateway {

    override suspend fun createInteraction(
        apiKey: String,
        bodyJson: String
    ): Result<ParsedInteractionResponse> = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Gemini API key is missing. Add it in Settings."))
        }

        val request = Request.Builder()
            .url(INTERACTIONS_URL)
            .header("x-goog-api-key", trimmedKey)
            .header("Content-Type", "application/json")
            .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val call = httpClient.newCall(request)
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!cont.isActive) return
                    val msg = (e.message ?: "Network error").replace(trimmedKey, "***")
                    cont.resume(Result.failure(IllegalStateException("Gemini API request failed: $msg")))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        if (!cont.isActive) return
                        try {
                            val rawBody = res.body?.string().orEmpty()
                            if (!res.isSuccessful) {
                                val retryAfter = res.header("Retry-After")
                                val safeMsg = parseSafeErrorMessage(res.code, rawBody, trimmedKey, retryAfter)
                                cont.resume(Result.failure(IllegalStateException(safeMsg)))
                                return
                            }
                            val parsed = InteractionsJsonCodec.parseInteractionResponse(rawBody)
                            cont.resume(Result.success(parsed))
                        } catch (e: Exception) {
                            val msg = (e.message ?: "Response parse error").replace(trimmedKey, "***")
                            cont.resume(Result.failure(IllegalStateException("Gemini API error: $msg")))
                        }
                    }
                }
            })
        }
    }

    override suspend fun testConnection(apiKey: String, model: String): Result<String> {
        val reqJson = InteractionsJsonCodec.buildConnectionTestRequest(model)
        return createInteraction(apiKey, reqJson).map { parsed ->
            parsed.outputText?.ifBlank { "Connected ($model)" } ?: "Connected ($model)"
        }
    }

    companion object {
        const val INTERACTIONS_URL = "https://generativelanguage.googleapis.com/v1beta/interactions"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        internal fun parseSafeErrorMessage(
            code: Int,
            rawBody: String,
            secretKey: String,
            retryAfterHeader: String? = null
        ): String {
            val extraHints = mutableListOf<String>()
            var baseDetail = rawBody.take(320)

            try {
                val obj = JSONObject(rawBody)
                val errObj = obj.optJSONObject("error")
                if (errObj != null) {
                    val errMsg = errObj.optString("message", "").trim()
                    val errStatus = errObj.optString("status", "").trim()
                    val errCode = errObj.optString("code", "").trim()
                    if (errMsg.isNotEmpty()) {
                        baseDetail = errMsg
                    }
                    if (errStatus.isNotEmpty() && !errStatus.equals(code.toString())) {
                        extraHints.add("status=$errStatus")
                    } else if (errCode.isNotEmpty() && !errCode.equals(code.toString())) {
                        extraHints.add("code=$errCode")
                    }

                    val details = errObj.optJSONArray("details")
                    if (details != null) {
                        for (i in 0 until details.length()) {
                            val item = details.optJSONObject(i) ?: continue
                            val violations = item.optJSONArray("violations")
                            if (violations != null) {
                                for (vIdx in 0 until violations.length()) {
                                    val v = violations.optJSONObject(vIdx) ?: continue
                                    val metric = v.optString("quotaMetric", "").trim()
                                    val quotaValue = v.optString("quotaValue", "").trim()
                                    val dims = v.optJSONObject("quotaDimensions")
                                    val modelDim = dims?.optString("model", "")?.trim().orEmpty()
                                    val parts = buildList {
                                        if (metric.isNotEmpty()) add(metric)
                                        if (quotaValue.isNotEmpty()) add("limit=$quotaValue")
                                        if (modelDim.isNotEmpty()) add("model=$modelDim")
                                    }
                                    if (parts.isNotEmpty()) {
                                        extraHints.add(parts.joinToString(", "))
                                    }
                                }
                            }
                            val retryDelay = item.optString("retryDelay", "").trim()
                            if (retryDelay.isNotEmpty()) {
                                extraHints.add("retryAfter=$retryDelay")
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Keep truncated rawBody fallback
            }

            val cleanRetryHeader = retryAfterHeader?.trim().orEmpty()
            if (cleanRetryHeader.isNotEmpty() && extraHints.none { it.startsWith("retryAfter=") }) {
                val formatted = if (cleanRetryHeader.all { it.isDigit() }) "${cleanRetryHeader}s" else cleanRetryHeader
                extraHints.add("retryAfter=$formatted")
            }

            val combinedDetail = if (extraHints.isEmpty()) {
                baseDetail
            } else {
                "$baseDetail [${extraHints.joinToString(" | ")}]"
            }.let { raw ->
                if (secretKey.isNotEmpty()) raw.replace(secretKey, "***") else raw
            }

            return when (code) {
                400 -> "Bad request (400): $combinedDetail"
                401, 403 -> "Invalid or unauthorized Gemini API key ($code): $combinedDetail"
                429 -> "Rate limit or quota exceeded (429): $combinedDetail"
                else -> "Gemini API error ($code): $combinedDetail"
            }
        }

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
