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
                                val safeMsg = parseSafeErrorMessage(res.code, rawBody, trimmedKey)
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

    private fun parseSafeErrorMessage(code: Int, rawBody: String, secretKey: String): String {
        val detail = try {
            val obj = JSONObject(rawBody)
            obj.optJSONObject("error")?.optString("message") ?: rawBody.take(220)
        } catch (_: Exception) {
            rawBody.take(220)
        }.replace(secretKey, "***")

        return when (code) {
            400 -> "Bad request (400): $detail"
            401, 403 -> "Invalid or unauthorized Gemini API key ($code): $detail"
            429 -> "Rate limit or quota exceeded (429): $detail"
            else -> "Gemini API error ($code): $detail"
        }
    }

    companion object {
        const val INTERACTIONS_URL = "https://generativelanguage.googleapis.com/v1/interactions"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
