# Gemini Mobile Computer — User & Setup Guide

Complete guide for installing, configuring, and safely controlling your Android 14+ phone with **Gemini Mobile Computer**.

---

## 1. Installation (Android 14 / 11+)

1. Download **`app-debug.apk`** from the repository's **`apk-build`** branch (switch to `apk-build` branch → tap `app-debug.apk` → **Download raw**) or build it from source.
2. Tap the APK on your Android phone and allow **Install unknown apps** if prompted.

### Important Note for Android 14 Sideloaded APKs (`Restricted setting`)
Android 14 disables Accessibility permission by default for apps installed outside Google Play:
1. Open **Settings** tab in Gemini Computer → under **Accessibility Service**, tap **App Info**.
   *(Or open Android Phone Settings → Apps → Gemini Computer).*
2. Tap the top-right **⋮ (three dots)** menu → select **Allow restricted settings** → confirm with fingerprint/PIN.
3. Return to the app and tap **Open Settings** under **Accessibility Service** → enable **Gemini Computer Screen Control**.

---

## 2. Connecting Your Gemini API Key (Free or Paid Tier)

1. Visit [Google AI Studio API Keys](https://aistudio.google.com/apikey) and sign in with your Google account.
2. Click **Create API key** (keys typically start with `AQ.` or `AIza`).
3. Open **Settings** tab in the app:
   - Paste your key and tap **Save Key** *(stored locally using Android Keystore `EncryptedSharedPreferences`)*.
   - Tap **Test Connection** to verify your key and project quota before chatting.

### Free Tier vs. Paid Tier Setup
| Feature | Free Tier | Paid Tier |
| :--- | :--- | :--- |
| Chat + 10 Local Device Tools | ✅ Supported (`gemini-4-hydrogen`, `gemini-3.8-flash`, `gemini-3.5-flash-lite`) | ✅ Supported |
| `Web Search & Cloud Tools` (`google_search`, `url_context`, `code_execution`) | ⚠️ Keep **OFF** (Search Grounding requires Paid Tier on Gemini 3.5+/4 models) | ✅ Toggle **ON** in Settings |
| `Direct Screen Mode` (`computer_use`) | ❌ Requires Paid Tier | ✅ Supported |
| Models `gemini-4-neon`, `gemini-4-carbon` | ❌ Paid Tier Only | ✅ Supported |

> **Tip:** If you enable `Web Search & Cloud Tools` on a Free Tier key and encounter a `429`/`403` error, the app automatically retries once without Web/Cloud tools so your local phone commands still succeed.

---

## 3. Permissions Checklist (Settings Tab)

| Permission | Purpose | Required? |
| :--- | :--- | :--- |
| **Accessibility Service** | Inspect UI tree, capture screen for automation, tap/scroll/type, global Back/Home | Only for screen automation |
| **Display Over Other Apps** | Floating red **Stop** pill + global confirmation popup during cross-app tasks | Recommended for UI automation |
| **Notifications** | Background agent status alerts (Android 13+) | Optional |
| **Microphone** | Voice-to-command speech input in Agent chat | Optional |

---

## 4. What You Can Ask (Example Prompts)

You can chat naturally in **English, Hindi, or Hinglish**:

### Phone Diagnostics & Health
- `"Mere phone me kya problem hai? Battery, RAM, storage aur network check karo"`
- `"Check battery temperature and tell me if free storage is low"`
- Or open the **Health** tab → tap **Ask Gemini to Diagnose Phone**.

### Apps & Android Settings Control
- `"Installed apps list dikhao aur Calculator kholo"`
- `"Open Wi-Fi settings"`
- `"Open Battery optimization settings"`

### Local Computer Workspace (`Files` Tab)
- `"Phone diagnostics ka summary report health_report.txt me save karo"`
- `"Import a crash log or CSV/PDF in Files tab → tap Ask Gemini"`
- `"Workspace me kitni files hain?"`

### Voice & Multimodal Input
- Tap the **Mic** icon in the Agent composer to speak commands hands-free.
- Tap **+ Attach** to attach screenshots, photos, logs, `.txt`/`.csv`, or `.pdf` files.

### Accessibility UI Automation (`run_ui_automation`)
- `"Settings me jaa kar Display brightness check karo"` *(uses Mode 1 → Mode 2 handoff)*
- Toggle **Direct Screen** in the top status strip to send visual screenshots directly (`Paid Tier`).

---

## 5. Safety Guardrails (Always Protected)

**Gemini Mobile Computer** enforces two layers of protection before executing sensitive actions:

1. **Always-ON Core Guardrails (Cannot Be Disabled):**
   - Financial / UPI / Payment / Checkout (`Pay`, `UPI`, `Confirm Order`, `Transfer`, `GPay`, `PhonePe`, `Paytm`)
   - External messaging / publishing (`Send`, `Post`, `Publish`, `Submit`, `Reply`)
   - Destructive actions (`Delete`, `Remove`, `Uninstall`, `Erase`, `Reset`)
   - Legal agreements (`Accept Terms`, `Privacy Policy`, `Consent`)
   - Any model-flagged `safety_decision = require_confirmation`
2. **Banking, PIN & Protected Screen Shield:**
   - Screens marked `FLAG_SECURE`, password fields, or banking apps (`UPI`, `GPay`, `PhonePe`, `Paytm`, `BHIM`) automatically pause automation and yield control back to you.
3. **Optional Extra Prompts (Toggle in Settings):**
   - Optionally ask confirmation before opening apps, opening Android Settings pages, or overwriting workspace files.

---

## 6. Troubleshooting

| Error / Issue | Cause | Fix |
| :--- | :--- | :--- |
| `Rate limit or quota exceeded (429)` on `hi` | `Web Search & Cloud Tools` ON on Free Tier OR project Free Tier quota is `0` | 1. Keep `Web Search & Cloud Tools` **OFF** in Settings<br>2. Select `Gemini 4 Hydrogen` or `Gemini 3.5 Flash-Lite`<br>3. Check [`aistudio.google.com/rate-limit`](https://aistudio.google.com/rate-limit) & tap **Test Connection** |
| `Direct Screen Mode` returns `429` or `403` | `computer_use` tool is Paid Tier only | Turn **OFF** `Direct Screen` pill on Agent screen or link billing in AI Studio |
| Accessibility toggle is greyed out on Android 14 | Sideloaded APK restricted settings protection | Tap **App Info** in Settings → **⋮** → **Allow restricted settings** |
| Floating confirmation dialog doesn't appear over other apps | Overlay permission disabled | Enable **Display Over Other Apps** in Settings |
