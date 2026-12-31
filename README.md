# Gemini Mobile Computer (Android 14)

Turn your Android smartphone into an AI-powered personal computer and intelligent device controller powered by the **Gemini Interactions API** (`/v1beta/interactions`).

Built with **Kotlin**, **Jetpack Compose (Material 3)**, **Android Keystore Encryption**, and **Android Accessibility Service** with strict human-in-the-loop (HITL) safety guardrails.

---

## Highlights

- **Bilingual Conversational Agent (English / Hindi / Hinglish):** Inspect phone health, search installed apps, manage sandboxed workspace files, attach images/PDFs/logs, or speak voice commands.
- **Phone Health Telemetry Dashboard:** Live 2x2 grid for Battery/Thermal, Free RAM, Internal Storage, and Network status, plus 1-tap Quick Settings & launchable apps search.
- **Sandboxed Computer Workspace (`filesDir/workspace`):** Import device logs/CSVs/PDFs via Android SAF, preview monospace text, analyze with Gemini, or share back out via `FileProvider`.
- **Guarded On-Device Screen Automation:** Supports both structured Mode 1 device function tools (works on **Free Tier**) and visual `computer_use` screen automation (`Direct Screen Mode`, Paid Tier), with a persistent floating **Stop** button and locked confirmation prompts before sensitive actions.
- **Free-Tier Safe Out of the Box:** Paid-only server tools (`google_search`, `url_context`, `code_execution`) are gated behind a Settings switch (`Web Search & Cloud Tools`, OFF by default) with automatic Free-Tier fallback retry and detailed `429` quota diagnostics.

---

## Architecture

```mermaid
flowchart LR
    U[User Chat / Voice / Files] --> UI[Jetpack Compose UI]
    UI --> Orch[AgentOrchestrator]
    Orch -->|"Mode 1: Custom Device Tools (+ Optional Web Tools)"| API["Gemini Interactions API\n(/v1beta/interactions)"]
    Orch -->|"Mode 2: Screen Vision (Direct Screen)"| API
    Orch --> Dev[DeviceDiagnostics & WorkspaceStorage]
    Orch --> Guard[ActionGuardrailClassifier]
    Guard -->|"Always-ON HITL Prompt\n(UPI/Send/Delete/Consent)"| Overlay[AgentOverlayManager]
    Guard -->|Approved| Acc[PhoneControlAccessibilityService]
    Acc -->|"FLAG_SECURE / Password Check"| Screen[Android 14 UI]
```

---

## Screens

| Tab | Capabilities |
| :--- | :--- |
| **Agent** | Rich Markdown chat (bold, inline code, copyable fenced code blocks), expandable tool execution cards, voice input, image/PDF/text attachments, clickable starter prompts, and non-blocking Stop control. |
| **Health** | Live Battery %, Temperature, RAM usage, Storage usage, Network Mbps telemetry grid, 1-tap "Diagnose with Gemini", Android Quick Settings shortcuts, and searchable app launcher. |
| **Files** | Local sandboxed workspace with SAF import, note creation, monospace preview with Copy, "Ask Gemini" analysis shortcut, and Android share sheet export. |
| **Settings** | Setup Readiness tracker, Keystore-encrypted Gemini API key + **Test Connection**, Free vs Paid Tier model picker, `Web Search & Cloud Tools` toggle, Android 14 Restricted Settings helper (`App Info`), and Safety Guardrails controls. |

---

## Quick Start (How to Use)

1. **Install the APK:**
   - Download `app-debug.apk` from the **`apk-build`** branch (select `apk-build` in the branch dropdown → open `app-debug.apk` → **Download raw**) or build locally with Gradle.
2. **Add Your Gemini API Key:**
   - Generate a key at [Google AI Studio](https://aistudio.google.com/apikey).
   - Open **Settings** → paste key → tap **Save Key** → tap **Test Connection**.
   - Keep **`Gemini 4 Hydrogen`** or **`Gemini 3.5 Flash-Lite`** selected with **`Web Search & Cloud Tools` OFF** for Free Tier keys.
3. **Enable Android 14 Permissions (Optional for Chat, Required for Screen Automation):**
   - Under **Accessibility Service**, if Android 14 greys out the toggle: tap **App Info** → top-right **⋮** → **Allow restricted settings**, then return and tap **Open Settings** to turn on **Gemini Computer Screen Control**.
   - Enable **Display Over Other Apps** so the floating **Stop** button and confirmation modal work over other apps.
4. **Start Using It:**
   - Ask in Agent chat: *"Mere phone me kya problem hai? Battery, RAM aur storage check karo"* or tap any starter card.

📖 For complete walkthroughs, prompt examples, safety rules, and error troubleshooting, read **[docs/USAGE_GUIDE.md](docs/USAGE_GUIDE.md)**.

---

## Security & Safety Design

- **Zero Hardcoded Secrets:** API keys are stored strictly on-device in `EncryptedSharedPreferences` (AES-256 GCM via Android Keystore) and masked in all UI displays and error messages.
- **Locked Guardrails (`ActionGuardrailClassifier`):** Financial/UPI (`Pay`, `Transfer`), external communication (`Send`, `Post`, `Submit`), destructive actions (`Delete`, `Uninstall`, `Erase`), legal consent, and model-flagged `safety_decision` checks **cannot** be turned off.
- **Banking & PIN Protection:** Before screenshots or taps, the accessibility service scans for `FLAG_SECURE`, password fields, and banking packages, immediately pausing automation and handing control back to the user.
- **Path Traversal Prevention (`WorkspaceStorage`):** Workspace file access enforces canonical path validation inside `filesDir/workspace`.

---

## Build & Unit Tests

Requirements: JDK 17+, Android SDK (`compileSdk 35`, `minSdk 30`, `targetSdk 34`), Gradle `8.8+`.

```bash
# Run all unit tests (JUnit4 + Coroutines Test)
gradle testDebugUnitTest

# Build debug APK
gradle assembleDebug
```

Output APK location: `app/build/outputs/apk/debug/app-debug.apk`.

---

## Repository Structure

```text
├── app/src/main/java/com/antigravity/mobilecomputer/
│   ├── agent/          # AgentOrchestrator (Mode 1 loop, Mode 2 screen vision, fallback)
│   ├── data/
│   │   ├── device/     # DeviceDiagnosticsProvider, WorkspaceStorage, ChatHistoryStore
│   │   ├── gemini/     # InteractionsApiClient (/v1beta/interactions), InteractionsJsonCodec, Models
│   │   └── security/   # ApiKeyStore (EncryptedSharedPreferences)
│   ├── service/        # PhoneControlAccessibilityService, Guardrails, CoordinateScaler, Overlay
│   └── ui/
│       ├── components/ # MarkdownMessageView
│       ├── screens/    # AgentScreen, HealthScreen, FilesScreen, SettingsScreen
│       ├── theme/      # Obsidian Dark Material 3 Theme & Typography
│       └── util/       # MarkdownParser & UiFormatters
├── app/src/test/       # 8 JUnit unit test suites
└── docs/               # Usage guide & design docs
```

---

## License

Licensed under the [MIT License](LICENSE).
