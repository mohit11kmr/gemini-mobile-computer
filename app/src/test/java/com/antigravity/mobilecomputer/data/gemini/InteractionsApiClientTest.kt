package com.antigravity.mobilecomputer.data.gemini

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InteractionsApiClientTest {

    @Test
    fun usesV1BetaInteractionsEndpointForFullFeatureSupport() {
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/interactions",
            InteractionsApiClient.INTERACTIONS_URL
        )
    }

    @Test
    fun parseSafeErrorMessage_extractsQuotaCodeMetricsRetryDelayAndMasksSecret() {
        val rawBody = """
            {
              "error": {
                "code": 429,
                "status": "RESOURCE_EXHAUSTED",
                "message": "You exceeded your current quota for key AQ.SECRET_TOKEN_XYZ.",
                "details": [
                  {
                    "@type": "type.googleapis.com/google.rpc.QuotaFailure",
                    "violations": [
                      {
                        "quotaMetric": "generativelanguage.googleapis.com/generate_content_free_tier_requests",
                        "quotaId": "GenerateRequestsPerDayPerProjectPerModel-FreeTier",
                        "quotaValue": "0",
                        "quotaDimensions": {
                          "model": "gemini-3.5-flash-lite"
                        }
                      }
                    ]
                  },
                  {
                    "@type": "type.googleapis.com/google.rpc.RetryInfo",
                    "retryDelay": "22s"
                  }
                ]
              }
            }
        """.trimIndent()

        val msg = InteractionsApiClient.parseSafeErrorMessage(
            code = 429,
            rawBody = rawBody,
            secretKey = "AQ.SECRET_TOKEN_XYZ",
            retryAfterHeader = "30"
        )

        assertFalse(msg.contains("AQ.SECRET_TOKEN_XYZ"))
        assertTrue(msg.contains("***"))
        assertTrue(msg.contains("429"))
        assertTrue(msg.contains("generate_content_free_tier_requests"))
        assertTrue(msg.contains("limit=0"))
        assertTrue(msg.contains("gemini-3.5-flash-lite"))
        assertTrue(msg.contains("22s") || msg.contains("30s"))
    }
}
