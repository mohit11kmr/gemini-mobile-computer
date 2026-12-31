package com.antigravity.mobilecomputer.ui

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Base64
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.antigravity.mobilecomputer.BuildConfig
import com.antigravity.mobilecomputer.agent.AgentOrchestrator
import com.antigravity.mobilecomputer.agent.AgentUiState
import com.antigravity.mobilecomputer.data.device.AppEntry
import com.antigravity.mobilecomputer.data.device.ChatHistoryStore
import com.antigravity.mobilecomputer.data.device.DeviceDiagnosticsProvider
import com.antigravity.mobilecomputer.data.device.DeviceHealthSnapshot
import com.antigravity.mobilecomputer.data.device.NetworkSnapshot
import com.antigravity.mobilecomputer.data.device.StorageRamSnapshot
import com.antigravity.mobilecomputer.data.device.WorkspaceFileInfo
import com.antigravity.mobilecomputer.data.device.WorkspaceStorage
import com.antigravity.mobilecomputer.data.gemini.InputAttachment
import com.antigravity.mobilecomputer.data.gemini.InteractionsApiClient
import com.antigravity.mobilecomputer.data.security.ApiKeyStore
import com.antigravity.mobilecomputer.service.AgentOverlayManager
import com.antigravity.mobilecomputer.service.AndroidPhoneController
import com.antigravity.mobilecomputer.service.CoordinateScaler
import com.antigravity.mobilecomputer.service.PendingConfirmationUi
import com.antigravity.mobilecomputer.service.PhoneControlAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

enum class AppTab {
    AGENT,
    HEALTH,
    FILES,
    SETTINGS
}

data class HealthUiState(
    val health: DeviceHealthSnapshot? = null,
    val storageRam: StorageRamSnapshot? = null,
    val network: NetworkSnapshot? = null,
    val apps: List<AppEntry> = emptyList(),
    val appFilter: String = ""
)

data class SettingsUiState(
    val hasApiKey: Boolean = false,
    val apiKeyMasked: String = "",
    val selectedModel: String = "gemini-4-hydrogen",
    val extraPromptsEnabled: Boolean = false,
    val webToolsEnabled: Boolean = false,
    val isAccessibilityEnabled: Boolean = false,
    val isOverlayEnabled: Boolean = false,
    val isNotificationsGranted: Boolean = false,
    val isMicGranted: Boolean = false,
    val isTestingConnection: Boolean = false,
    val connectionMessage: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val apiClient = InteractionsApiClient()
    private val diagnostics = DeviceDiagnosticsProvider(appContext)
    private val workspace = WorkspaceStorage(File(appContext.filesDir, "workspace"))
    private val historyStore = ChatHistoryStore(File(appContext.filesDir, "chat_history.json"))
    private val phoneController = AndroidPhoneController(appContext)
    private val overlayManager = AgentOverlayManager(appContext)
    private val apiKeyStore: ApiKeyStore by lazy { ApiKeyStore(appContext) }

    private val orchestrator: AgentOrchestrator by lazy {
        AgentOrchestrator(
            gateway = apiClient,
            settingsStore = apiKeyStore,
            deviceTools = diagnostics,
            workspaceStorage = workspace,
            phoneController = phoneController,
            confirmationPrompter = overlayManager,
            chatHistoryStore = historyStore
        )
    }

    val agentState: StateFlow<AgentUiState> = orchestrator.uiState
    val pendingConfirmation: StateFlow<PendingConfirmationUi?> = overlayManager.pendingInAppConfirmation

    private val _selectedTab = MutableStateFlow(AppTab.AGENT)
    val selectedTab: StateFlow<AppTab> = _selectedTab.asStateFlow()

    private val _screenControlMode = MutableStateFlow(false)
    val screenControlMode: StateFlow<Boolean> = _screenControlMode.asStateFlow()

    private val _pendingAttachments = MutableStateFlow<List<InputAttachment>>(emptyList())
    val pendingAttachments: StateFlow<List<InputAttachment>> = _pendingAttachments.asStateFlow()

    private val _healthState = MutableStateFlow(HealthUiState())
    val healthState: StateFlow<HealthUiState> = _healthState.asStateFlow()

    private val _workspaceFiles = MutableStateFlow<List<WorkspaceFileInfo>>(emptyList())
    val workspaceFiles: StateFlow<List<WorkspaceFileInfo>> = _workspaceFiles.asStateFlow()

    private val _filePreview = MutableStateFlow<Pair<String, String>?>(null)
    val filePreview: StateFlow<Pair<String, String>?> = _filePreview.asStateFlow()

    private val _settingsState = MutableStateFlow(SettingsUiState())
    val settingsState: StateFlow<SettingsUiState> = _settingsState.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private var activeRunJob: Job? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            orchestrator.loadInitialHistory()
            refreshAllInternal()
        }
    }

    fun selectTab(tab: AppTab) {
        _selectedTab.value = tab
        when (tab) {
            AppTab.HEALTH -> refreshHealth()
            AppTab.FILES -> refreshWorkspaceFiles()
            AppTab.SETTINGS -> refreshSettingsAndPermissions()
            AppTab.AGENT -> refreshSettingsAndPermissions()
        }
    }

    private fun refreshAllInternal() {
        val h = diagnostics.getDeviceHealth()
        val sr = diagnostics.getStorageAndRam()
        val net = diagnostics.getNetworkStatus()
        val apps = diagnostics.listInstalledApps(_healthState.value.appFilter.ifBlank { null })
        _healthState.update { it.copy(health = h, storageRam = sr, network = net, apps = apps) }
        _workspaceFiles.value = workspace.listFiles()
        refreshSettingsSync()
    }

    fun toggleScreenControlMode() {
        _screenControlMode.update { !it }
    }

    fun sendAgentPrompt(text: String) {
        if (agentState.value.isRunning) return
        val attachments = _pendingAttachments.value
        val forceMode2 = _screenControlMode.value
        _pendingAttachments.value = emptyList()
        activeRunJob = viewModelScope.launch {
            orchestrator.sendUserMessage(
                text = text,
                attachments = attachments,
                forceScreenControl = forceMode2
            )
            refreshWorkspaceFiles()
        }
    }

    fun stopAgentRun() {
        orchestrator.stopCurrentRun()
        activeRunJob?.cancel()
        activeRunJob = null
    }

    fun clearChat() {
        viewModelScope.launch(Dispatchers.IO) {
            orchestrator.clearConversation()
        }
    }

    fun attachFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val attachment = readAttachmentFromUri(uri)
            if (attachment != null) {
                _pendingAttachments.update { it + attachment }
            } else {
                _statusBanner.value = "Could not read selected file (or file exceeds 5 MB limit)."
            }
        }
    }

    fun removeAttachment(name: String) {
        _pendingAttachments.update { list -> list.filterNot { it.name == name } }
    }

    fun refreshHealth() {
        viewModelScope.launch(Dispatchers.IO) {
            val h = diagnostics.getDeviceHealth()
            val sr = diagnostics.getStorageAndRam()
            val net = diagnostics.getNetworkStatus()
            val apps = diagnostics.listInstalledApps(_healthState.value.appFilter.ifBlank { null })
            _healthState.update {
                it.copy(health = h, storageRam = sr, network = net, apps = apps)
            }
        }
    }

    fun updateAppFilter(filter: String) {
        _healthState.update { it.copy(appFilter = filter) }
        viewModelScope.launch(Dispatchers.IO) {
            val apps = diagnostics.listInstalledApps(filter.ifBlank { null })
            _healthState.update { it.copy(apps = apps) }
        }
    }

    fun openApp(packageOrName: String) {
        val ok = diagnostics.openApp(packageOrName)
        if (!ok) _statusBanner.value = "Unable to open $packageOrName"
    }

    fun openSettingsPage(page: String) {
        diagnostics.openSettingsPage(page)
    }

    fun diagnosePhoneWithGemini() {
        _selectedTab.value = AppTab.AGENT
        _screenControlMode.value = false
        sendAgentPrompt("Mere phone ki complete health, battery, storage, RAM aur network check karke batao koi problem toh nahi hai.")
    }

    fun refreshWorkspaceFiles() {
        viewModelScope.launch(Dispatchers.IO) {
            _workspaceFiles.value = workspace.listFiles()
        }
    }

    fun openWorkspacePreview(filename: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val text = runCatching { workspace.readText(filename) }.getOrElse { "Error: ${it.message}" }
            _filePreview.value = filename to text
        }
    }

    fun dismissWorkspacePreview() {
        _filePreview.value = null
    }

    fun createWorkspaceFile(filename: String, content: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                workspace.writeText(filename, content)
            }.onSuccess {
                refreshWorkspaceFiles()
            }.onFailure { err ->
                _statusBanner.value = err.message ?: "Could not save file"
            }
        }
    }

    fun deleteWorkspaceFile(filename: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { workspace.deleteFile(filename) }
            refreshWorkspaceFiles()
        }
    }

    fun importFileToWorkspace(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val displayName = resolveDisplayName(uri)
                    .replace(Regex("[/\\\\]"), "_")
                    .ifBlank { "imported_${System.currentTimeMillis()}.txt" }
                val bytes = appContext.contentResolver.openInputStream(uri)?.use { stream ->
                    readBytesCapped(stream, MAX_ATTACHMENT_BYTES)
                } ?: error("Cannot open file stream")
                workspace.writeBytes(displayName, bytes)
            }.onSuccess { info ->
                refreshWorkspaceFiles()
                _statusBanner.value = "Imported ${info.name}"
            }.onFailure { err ->
                _statusBanner.value = "Import failed: ${err.message}"
            }
        }
    }

    fun sendWorkspaceFileToAgent(filename: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                if (filename.lowercase().endsWith(".pdf")) {
                    val file = workspace.resolveSafeFile(filename)
                    val bytes = file.readBytes()
                    if (bytes.size > MAX_ATTACHMENT_BYTES) error("PDF exceeds 5 MB limit")
                    val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                    InputAttachment.Document(filename, "application/pdf", b64)
                } else {
                    val content = workspace.readText(filename, maxChars = MAX_TEXT_CHARS)
                    InputAttachment.TextFile(filename, content)
                }
            }.onSuccess { att ->
                _pendingAttachments.update { it + att }
                withContext(Dispatchers.Main) {
                    _selectedTab.value = AppTab.AGENT
                }
            }.onFailure { err ->
                _statusBanner.value = "Could not attach file: ${err.message}"
            }
        }
    }

    fun shareWorkspaceFile(filename: String, onReady: (Intent) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val intent = runCatching {
                val file = workspace.resolveSafeFile(filename)
                val uri = FileProvider.getUriForFile(
                    appContext,
                    "${BuildConfig.APPLICATION_ID}.fileprovider",
                    file
                )
                val mime = if (filename.lowercase().endsWith(".pdf")) "application/pdf" else "text/plain"
                Intent(Intent.ACTION_SEND).apply {
                    type = mime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }.getOrNull()
            if (intent != null) {
                withContext(Dispatchers.Main) { onReady(intent) }
            }
        }
    }

    fun refreshSettingsAndPermissions() {
        viewModelScope.launch(Dispatchers.IO) {
            refreshSettingsSync()
        }
    }

    private fun refreshSettingsSync() {
        val rawKey = apiKeyStore.getApiKey()
        val masked = if (rawKey.length >= 8) {
            "${rawKey.take(4)}••••••••${rawKey.takeLast(4)}"
        } else if (rawKey.isNotEmpty()) {
            "••••••"
        } else {
            ""
        }
        val notificationsOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val micOk = ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

        _settingsState.update {
            it.copy(
                hasApiKey = rawKey.isNotBlank(),
                apiKeyMasked = masked,
                selectedModel = apiKeyStore.getSelectedModel(),
                extraPromptsEnabled = apiKeyStore.isExtraPromptsEnabled(),
                webToolsEnabled = apiKeyStore.isWebToolsEnabled(),
                isAccessibilityEnabled = PhoneControlAccessibilityService.isEnabled(appContext),
                isOverlayEnabled = Settings.canDrawOverlays(appContext),
                isNotificationsGranted = notificationsOk,
                isMicGranted = micOk
            )
        }
    }

    fun saveApiKey(rawKey: String) {
        viewModelScope.launch(Dispatchers.IO) {
            apiKeyStore.setApiKey(rawKey)
            refreshSettingsSync()
            _settingsState.update {
                it.copy(connectionMessage = "API key saved securely. Tap 'Test Connection' to verify quota.")
            }
        }
    }

    fun selectModel(model: String) {
        viewModelScope.launch(Dispatchers.IO) {
            apiKeyStore.setSelectedModel(model)
            refreshSettingsSync()
        }
    }

    fun setExtraPromptsEnabled(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            apiKeyStore.setExtraPromptsEnabled(enabled)
            refreshSettingsSync()
        }
    }

    fun setWebToolsEnabled(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            apiKeyStore.setWebToolsEnabled(enabled)
            refreshSettingsSync()
        }
    }

    fun testGeminiConnection(optionalUnsavedKey: String? = null) {
        viewModelScope.launch {
            val savedKey = withContext(Dispatchers.IO) { apiKeyStore.getApiKey() }
            val keyToTest = optionalUnsavedKey?.trim()?.takeIf { it.isNotEmpty() } ?: savedKey
            if (keyToTest.isBlank()) {
                _settingsState.update { it.copy(connectionMessage = "Please enter an API key first.") }
                return@launch
            }
            val model = withContext(Dispatchers.IO) { apiKeyStore.getSelectedModel() }
            _settingsState.update { it.copy(isTestingConnection = true, connectionMessage = "Testing Gemini API...") }
            val res = apiClient.testConnection(keyToTest, model)
            if (res.isSuccess && !optionalUnsavedKey.isNullOrBlank()) {
                withContext(Dispatchers.IO) {
                    apiKeyStore.setApiKey(optionalUnsavedKey)
                    refreshSettingsSync()
                }
            }
            _settingsState.update {
                it.copy(
                    isTestingConnection = false,
                    connectionMessage = res.fold(
                        onSuccess = { reply -> "Connected! Response: $reply" },
                        onFailure = { err -> err.message ?: "Connection failed" }
                    )
                )
            }
        }
    }

    fun dismissBanner() {
        _statusBanner.value = null
    }

    private fun readAttachmentFromUri(uri: Uri): InputAttachment? {
        return runCatching {
            val name = resolveDisplayName(uri)
            val mime = appContext.contentResolver.getType(uri).orEmpty()
            when {
                mime.startsWith("image/") -> {
                    val bytes = appContext.contentResolver.openInputStream(uri)?.use {
                        readBytesCapped(it, MAX_ATTACHMENT_BYTES)
                    } ?: return null
                    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
                    val target = CoordinateScaler.scaledBitmapSize(decoded.width, decoded.height, 1280)
                    val scaled = if (target.width != decoded.width || target.height != decoded.height) {
                        Bitmap.createScaledBitmap(decoded, target.width, target.height, true)
                    } else {
                        decoded
                    }
                    val out = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
                    if (scaled !== decoded) scaled.recycle()
                    decoded.recycle()
                    val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                    InputAttachment.Image(name = name, mimeType = "image/png", base64Data = b64)
                }
                mime == "application/pdf" || name.lowercase().endsWith(".pdf") -> {
                    val bytes = appContext.contentResolver.openInputStream(uri)?.use {
                        readBytesCapped(it, MAX_ATTACHMENT_BYTES)
                    } ?: return null
                    val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                    InputAttachment.Document(name = name, mimeType = "application/pdf", base64Data = b64)
                }
                else -> {
                    val text = appContext.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                        val sb = StringBuilder()
                        val buf = CharArray(4096)
                        while (sb.length < MAX_TEXT_CHARS) {
                            val toRead = minOf(buf.size, MAX_TEXT_CHARS - sb.length)
                            val n = reader.read(buf, 0, toRead)
                            if (n <= 0) break
                            sb.append(buf, 0, n)
                        }
                        sb.toString()
                    }.orEmpty()
                    InputAttachment.TextFile(name = name, content = text)
                }
            }
        }.getOrNull()
    }

    private fun readBytesCapped(stream: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) {
                throw IllegalArgumentException("File exceeds ${maxBytes / (1024 * 1024)} MB limit")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun resolveDisplayName(uri: Uri): String {
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val n = cursor.getString(idx)
                    if (!n.isNullOrBlank()) return n
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "attachment.txt"
    }

    companion object {
        private const val MAX_ATTACHMENT_BYTES = 5 * 1024 * 1024
        private const val MAX_TEXT_CHARS = 48_000
    }
}
