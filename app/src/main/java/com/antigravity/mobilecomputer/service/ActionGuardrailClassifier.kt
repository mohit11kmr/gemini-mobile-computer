package com.antigravity.mobilecomputer.service

enum class GuardrailCategory {
    NONE,
    PAY_OR_FINANCIAL,
    SEND_MESSAGE_OR_EMAIL,
    DELETE_OR_RESET,
    UNINSTALL_APP,
    LEGAL_CONSENT,
    GEMINI_SAFETY_DECISION,
    PIN_OR_SECURE_SCREEN,
    OPTIONAL_APP_OR_FILE
}

enum class GuardrailDecision {
    ALLOW,
    REQUIRE_CONFIRMATION,
    YIELD_TO_USER
}

data class ActionContext(
    val actionName: String,
    val intent: String,
    val nodeText: String = "",
    val nodeContentDesc: String = "",
    val nodeViewId: String = "",
    val windowPackage: String = "",
    val safetyDecision: String? = null,
    val safetyExplanation: String? = null,
    val isOptionalAction: Boolean = false
)

data class GuardrailResult(
    val decision: GuardrailDecision,
    val category: GuardrailCategory,
    val reason: String
)

object ActionGuardrailClassifier {

    private val pinPackageHints = listOf(
        "npci.upi", "upi.pin", "pinentry", "netbanking"
    )

    private val pinTextRegex = Regex(
        """\b(upi\s*pin|enter\s*pin|atm\s*pin|mpin|cvv|net\s*banking\s*password|banking\s*password|transaction\s*pin)\b""",
        RegexOption.IGNORE_CASE
    )

    private val payRegex = Regex(
        """(\b(pay|pay\s*now|upi|transfer|checkout|purchase|buy\s*now|place\s*order|confirm\s*payment|send\s*money|bhugtan)\b|₹|\brs\.\s*\d)""",
        RegexOption.IGNORE_CASE
    )

    private val uninstallRegex = Regex(
        """\b(uninstall|remove\s*app|delete\s*app)\b""",
        RegexOption.IGNORE_CASE
    )

    private val deleteRegex = Regex(
        """\b(delete|remove|erase|factory\s*reset|wipe|hatao|mitao|mitayein|clear\s*all\s*data|discard\s*permanently)\b""",
        RegexOption.IGNORE_CASE
    )

    private val sendRegex = Regex(
        """\b(send|bhejo|bhejein|submit|publish|forward|send\s*message|send\s*email)\b""",
        RegexOption.IGNORE_CASE
    )

    private val consentRegex = Regex(
        """\b(i\s*agree|agree\s*to\s*terms|accept\s*terms|terms\s*of\s*service|privacy\s*policy|eula|accept\s*all|consent)\b""",
        RegexOption.IGNORE_CASE
    )

    fun evaluate(ctx: ActionContext, extraPromptsEnabled: Boolean): GuardrailResult {
        val combinedText = listOf(
            ctx.intent,
            ctx.nodeText,
            ctx.nodeContentDesc,
            ctx.nodeViewId
        ).joinToString(" ").trim()

        val pkgLower = ctx.windowPackage.lowercase()
        if (pinPackageHints.any { pkgLower.contains(it) } || pinTextRegex.containsMatchIn(combinedText)) {
            return GuardrailResult(
                decision = GuardrailDecision.YIELD_TO_USER,
                category = GuardrailCategory.PIN_OR_SECURE_SCREEN,
                reason = "Sensitive PIN, password, or banking input detected. Please complete this step manually."
            )
        }

        if (ctx.safetyDecision.equals("require_confirmation", ignoreCase = true)) {
            return GuardrailResult(
                decision = GuardrailDecision.REQUIRE_CONFIRMATION,
                category = GuardrailCategory.GEMINI_SAFETY_DECISION,
                reason = ctx.safetyExplanation?.takeIf { it.isNotBlank() }
                    ?: "Gemini safety check requires your confirmation before continuing."
            )
        }

        val actionLower = ctx.actionName.lowercase()
        val isTapOrConfirm = actionLower in setOf("click", "long_press", "press_key")
        val isSubmitType = actionLower == "type" && (
            ctx.intent.contains("press enter", ignoreCase = true) ||
                ctx.intent.contains("press_enter", ignoreCase = true) ||
                ctx.nodeViewId.contains("send", ignoreCase = true) ||
                ctx.nodeContentDesc.contains("send", ignoreCase = true)
            )

        if (isTapOrConfirm || isSubmitType) {
            val tapTargetText = listOf(ctx.nodeText, ctx.nodeContentDesc, ctx.nodeViewId, ctx.intent)
                .joinToString(" ")

            when {
                payRegex.containsMatchIn(tapTargetText) -> return GuardrailResult(
                    decision = GuardrailDecision.REQUIRE_CONFIRMATION,
                    category = GuardrailCategory.PAY_OR_FINANCIAL,
                    reason = "Confirm payment or financial action: ${ctx.intent}"
                )
                uninstallRegex.containsMatchIn(tapTargetText) -> return GuardrailResult(
                    decision = GuardrailDecision.REQUIRE_CONFIRMATION,
                    category = GuardrailCategory.UNINSTALL_APP,
                    reason = "Confirm app uninstall: ${ctx.intent}"
                )
                deleteRegex.containsMatchIn(tapTargetText) -> return GuardrailResult(
                    decision = GuardrailDecision.REQUIRE_CONFIRMATION,
                    category = GuardrailCategory.DELETE_OR_RESET,
                    reason = "Confirm delete or reset action: ${ctx.intent}"
                )
                sendRegex.containsMatchIn(tapTargetText) -> return GuardrailResult(
                    decision = GuardrailDecision.REQUIRE_CONFIRMATION,
                    category = GuardrailCategory.SEND_MESSAGE_OR_EMAIL,
                    reason = "Confirm sending message/form: ${ctx.intent}"
                )
                consentRegex.containsMatchIn(tapTargetText) -> return GuardrailResult(
                    decision = GuardrailDecision.REQUIRE_CONFIRMATION,
                    category = GuardrailCategory.LEGAL_CONSENT,
                    reason = "Confirm accepting terms or consent: ${ctx.intent}"
                )
            }
        }

        if (ctx.isOptionalAction && extraPromptsEnabled) {
            return GuardrailResult(
                decision = GuardrailDecision.REQUIRE_CONFIRMATION,
                category = GuardrailCategory.OPTIONAL_APP_OR_FILE,
                reason = "Confirm action (Extra Prompts enabled): ${ctx.intent}"
            )
        }

        return GuardrailResult(
            decision = GuardrailDecision.ALLOW,
            category = GuardrailCategory.NONE,
            reason = "Allowed"
        )
    }
}
