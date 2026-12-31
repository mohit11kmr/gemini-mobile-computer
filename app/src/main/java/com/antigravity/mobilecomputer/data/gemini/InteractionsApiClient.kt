package com.antigravity.mobilecomputer.data.gemini

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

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

        try {
            val request = Request.Builder()
                .url(INTERACTIONS_URL)
                .header("x-goog-api-key", trimmedKey)
                .header("Content-Type", "application/json")
                .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val safeMsg = parseSafeErrorMessage(response.code, rawBody, trimmedKey)
                    return@withContext Result.failure(IllegalStateException(safeMsg))
                }
                val parsed = InteractionsJsonCodec.parseInteractionResponse(rawBody)
                Result.success(parsed)
            }
        } catch (e: Exception) {
            val msg = (e.message ?: "Network error").replace(trimmedKey, "***")
            Result.failure(IllegalStateException("Gemini API request failed: $msg"))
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
