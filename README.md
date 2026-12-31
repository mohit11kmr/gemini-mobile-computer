# Gemini Mobile Computer (Android 14)

Android 14 Kotlin / Jetpack Compose app (`com.antigravity.mobilecomputer`) powered by the Gemini Interactions API (`v1/interactions`) for device diagnostics, cloud Python code execution, workspace file analysis, and Accessibility-based mobile UI automation.

## Features
- **Agent Tab:** Natural-language English/Hinglish chat, voice input, image/text/PDF attachments, Gemini `google_search`, `code_execution`, `url_context`, device tools, and `computer_use` (`environment: "mobile"`) screen control.
- **Safety Guardrails:** Draft-then-confirm per-action inspection via `AccessibilityNodeInfo` + `ActionGuardrailClassifier`. Critical confirmations (`Pay/UPI`, `Send`, `Delete`, `Uninstall`, `Consent`, Gemini `safety_decision`) are always locked ON; PIN/banking/`FLAG_SECURE` screens yield immediately to the user.
- **Health Tab:** Live battery/thermal, RAM, internal storage, network status, Quick Android Settings, and launchable apps search.
- **Files Tab:** Sandboxed local workspace (`filesDir/workspace`) with SAF import, preview, Gemini analysis, and FileProvider sharing.
- **Settings Tab:** `EncryptedSharedPreferences` Gemini API key storage, model selector (`gemini-4-hydrogen` default), Android 14 permissions checklist, and optional non-critical prompts switch.

## Setup on Android 14
1. Download `app-debug.apk` from Releases and install it.
2. Open **Settings** tab -> paste your Google AI Studio Gemini API key -> tap **Save Key** & **Test Connection**.
3. Enable **Accessibility Service** (`Gemini Computer Screen Control`).  
   *(If Android 14 shows "Restricted setting" on a sideloaded APK, open phone `Settings > Apps > Gemini Computer > ⋮ > Allow restricted settings` first.)*
4. Enable **Display over other apps** and **Notifications** for the floating Stop pill and confirmation alerts.

## Build & Test
```bash
gradle testDebugUnitTest assembleDebug
```
