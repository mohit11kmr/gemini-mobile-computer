package com.antigravity.mobilecomputer.data.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.antigravity.mobilecomputer.data.gemini.SupportedGeminiModels

interface AppSettingsStore {
    fun getApiKey(): String
    fun setApiKey(key: String)
    fun getSelectedModel(): String
    fun setSelectedModel(model: String)
    fun isExtraPromptsEnabled(): Boolean
    fun setExtraPromptsEnabled(enabled: Boolean)
    fun isWebToolsEnabled(): Boolean
    fun setWebToolsEnabled(enabled: Boolean)
}

class ApiKeyStore(context: Context) : AppSettingsStore {

    private val prefs: SharedPreferences = createEncryptedPrefs(context.applicationContext)

    override fun getApiKey(): String {
        return prefs.getString(KEY_API_KEY, "").orEmpty()
    }

    override fun setApiKey(key: String) {
        prefs.edit().putString(KEY_API_KEY, key.trim()).apply()
    }

    override fun getSelectedModel(): String {
        val saved = prefs.getString(KEY_SELECTED_MODEL, SupportedGeminiModels.DEFAULT_MODEL)
            ?: SupportedGeminiModels.DEFAULT_MODEL
        return if (saved in SupportedGeminiModels.ALL) saved else SupportedGeminiModels.DEFAULT_MODEL
    }

    override fun setSelectedModel(model: String) {
        val normalized = if (model in SupportedGeminiModels.ALL) model else SupportedGeminiModels.DEFAULT_MODEL
        prefs.edit().putString(KEY_SELECTED_MODEL, normalized).apply()
    }

    override fun isExtraPromptsEnabled(): Boolean {
        return prefs.getBoolean(KEY_EXTRA_PROMPTS, false)
    }

    override fun setExtraPromptsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_EXTRA_PROMPTS, enabled).apply()
    }

    override fun isWebToolsEnabled(): Boolean {
        return prefs.getBoolean(KEY_WEB_TOOLS, false)
    }

    override fun setWebToolsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WEB_TOOLS, enabled).apply()
    }

    @Suppress("DEPRECATION")
    private fun createEncryptedPrefs(appContext: Context): SharedPreferences {
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            appContext,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    companion object {
        private const val PREFS_NAME = "gemini_mobile_computer_secure_prefs"
        private const val KEY_API_KEY = "gemini_api_key"
        private const val KEY_SELECTED_MODEL = "selected_model"
        private const val KEY_EXTRA_PROMPTS = "extra_prompts_enabled"
        private const val KEY_WEB_TOOLS = "web_tools_enabled"
    }
}
