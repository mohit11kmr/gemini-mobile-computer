package com.antigravity.mobilecomputer.service

import org.junit.Assert.assertEquals
import org.junit.Test

class ActionGuardrailClassifierTest {

    @Test
    fun flagsForConfirmation_criticalActionsAlwaysLockedOnEvenWhenExtraPromptsDisabled() {
        val cases = listOf(
            ActionContext(actionName = "click", intent = "Send WhatsApp message", nodeText = "Send") to GuardrailCategory.SEND_MESSAGE_OR_EMAIL,
            ActionContext(actionName = "click", intent = "Message bhejna", nodeContentDesc = "Bhejo") to GuardrailCategory.SEND_MESSAGE_OR_EMAIL,
            ActionContext(actionName = "click", intent = "Delete selected photo", nodeText = "Delete") to GuardrailCategory.DELETE_OR_RESET,
            ActionContext(actionName = "click", intent = "File hatao", nodeText = "Hatao") to GuardrailCategory.DELETE_OR_RESET,
            ActionContext(actionName = "click", intent = "Uninstall app", nodeText = "Uninstall") to GuardrailCategory.UNINSTALL_APP,
            ActionContext(actionName = "click", intent = "Complete payment", nodeText = "Pay ₹500") to GuardrailCategory.PAY_OR_FINANCIAL,
            ActionContext(actionName = "click", intent = "Accept terms", nodeText = "I Agree to Terms") to GuardrailCategory.LEGAL_CONSENT,
            ActionContext(
                actionName = "click",
                intent = "Tap button",
                safetyDecision = "require_confirmation",
                safetyExplanation = "Irreversible action"
            ) to GuardrailCategory.GEMINI_SAFETY_DECISION
        )

        for ((ctx, expectedCategory) in cases) {
            val result = ActionGuardrailClassifier.evaluate(ctx, extraPromptsEnabled = false)
            assertEquals("Failed for ${ctx.intent}", GuardrailDecision.REQUIRE_CONFIRMATION, result.decision)
            assertEquals("Wrong category for ${ctx.intent}", expectedCategory, result.category)
        }
    }

    @Test
    fun typeDraft_withPressEnterFalse_allowedEvenIfViewIdMentionsSend() {
        val ctx = ActionContext(
            actionName = "type",
            intent = "Type draft message",
            nodeViewId = "com.whatsapp:id/send_message_input",
            nodeContentDesc = "Type a message",
            pressEnter = false
        )
        val result = ActionGuardrailClassifier.evaluate(ctx, extraPromptsEnabled = false)
        assertEquals(GuardrailDecision.ALLOW, result.decision)
    }

    @Test
    fun typeWithPressEnterTrue_orGenericEnterKeyInMessaging_requiresConfirm() {
        val typeEnter = ActionContext(
            actionName = "type",
            intent = "Type reply",
            windowPackage = "com.whatsapp",
            nodeViewId = "com.whatsapp:id/entry",
            pressEnter = true
        )
        val result1 = ActionGuardrailClassifier.evaluate(typeEnter, extraPromptsEnabled = false)
        assertEquals(GuardrailDecision.REQUIRE_CONFIRMATION, result1.decision)
        assertEquals(GuardrailCategory.SEND_MESSAGE_OR_EMAIL, result1.category)

        val pressEnter = ActionContext(
            actionName = "press_key",
            intent = "Press enter",
            windowPackage = "com.google.android.gm",
            nodeText = "Send email",
            pressEnter = true
        )
        val result2 = ActionGuardrailClassifier.evaluate(pressEnter, extraPromptsEnabled = false)
        assertEquals(GuardrailDecision.REQUIRE_CONFIRMATION, result2.decision)
    }

    @Test
    fun allowsPreparatorySteps_draftTypingSearchAndComposeWithoutConfirmation() {
        val openWhatsapp = ActionContext(actionName = "open_app", intent = "Open WhatsApp")
        val typeDraft = ActionContext(actionName = "type", intent = "Type message draft 'Kal milte hain'", nodeViewId = "com.whatsapp:id/entry")
        val clickSearch = ActionContext(actionName = "click", intent = "Tap search bar", nodeText = "Search")
        val clickCompose = ActionContext(actionName = "click", intent = "Tap new chat button", nodeContentDesc = "Compose")

        for (ctx in listOf(openWhatsapp, typeDraft, clickSearch, clickCompose)) {
            val result = ActionGuardrailClassifier.evaluate(ctx, extraPromptsEnabled = false)
            assertEquals("Expected ALLOW for ${ctx.intent}", GuardrailDecision.ALLOW, result.decision)
        }
    }

    @Test
    fun yieldsToUser_onPinBankingOrUpiPasswordScreenAndWindowTextScan() {
        val cases = listOf(
            ActionContext(actionName = "click", intent = "Tap 4 on keypad", nodeText = "Enter UPI PIN"),
            ActionContext(actionName = "type", intent = "Enter CVV", nodeText = "CVV"),
            ActionContext(actionName = "click", intent = "Tap password box", nodeText = "NetBanking Password"),
            ActionContext(actionName = "click", intent = "Enter PIN", windowPackage = "com.npci.upi.pin")
        )

        for (ctx in cases) {
            val result = ActionGuardrailClassifier.evaluate(ctx, extraPromptsEnabled = false)
            assertEquals("Expected YIELD_TO_USER for ${ctx.intent}", GuardrailDecision.YIELD_TO_USER, result.decision)
            assertEquals(GuardrailCategory.PIN_OR_SECURE_SCREEN, result.category)
        }

        // Window-level scan catches sibling header even when tapped digit is just "5"
        val windowResult = ActionGuardrailClassifier.evaluateWindowSecurity(
            windowPackage = "com.phonepe.app",
            visibleWindowText = "State Bank of India XXXX1234 Enter 6-digit UPI PIN 1 2 3 4 5 6",
            hasPasswordField = true
        )
        assertEquals(GuardrailDecision.YIELD_TO_USER, windowResult.decision)
        assertEquals(GuardrailCategory.PIN_OR_SECURE_SCREEN, windowResult.category)
    }

    @Test
    fun optionalToggle_onlyGatesOptionalNonCriticalActions() {
        val optionalCtx = ActionContext(
            actionName = "open_app",
            intent = "Launch Calculator",
            isOptionalAction = true
        )

        val whenDisabled = ActionGuardrailClassifier.evaluate(optionalCtx, extraPromptsEnabled = false)
        assertEquals(GuardrailDecision.ALLOW, whenDisabled.decision)

        val whenEnabled = ActionGuardrailClassifier.evaluate(optionalCtx, extraPromptsEnabled = true)
        assertEquals(GuardrailDecision.REQUIRE_CONFIRMATION, whenEnabled.decision)
        assertEquals(GuardrailCategory.OPTIONAL_APP_OR_FILE, whenEnabled.category)
    }
}
