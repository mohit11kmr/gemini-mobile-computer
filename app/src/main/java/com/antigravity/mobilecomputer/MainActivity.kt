package com.antigravity.mobilecomputer

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.antigravity.mobilecomputer.ui.AppTab
import com.antigravity.mobilecomputer.ui.MainViewModel
import com.antigravity.mobilecomputer.ui.screens.AgentScreen
import com.antigravity.mobilecomputer.ui.screens.FilesScreen
import com.antigravity.mobilecomputer.ui.screens.HealthScreen
import com.antigravity.mobilecomputer.ui.screens.SettingsScreen
import com.antigravity.mobilecomputer.ui.theme.GeminiComputerTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            GeminiComputerTheme {
                val vm: MainViewModel = viewModel()
                val selectedTab by vm.selectedTab.collectAsState()
                val agentState by vm.agentState.collectAsState()
                val healthState by vm.healthState.collectAsState()
                val workspaceFiles by vm.workspaceFiles.collectAsState()
                val filePreview by vm.filePreview.collectAsState()
                val settingsState by vm.settingsState.collectAsState()
                val pendingAttachments by vm.pendingAttachments.collectAsState()
                val screenControlMode by vm.screenControlMode.collectAsState()
                val pendingConfirmation by vm.pendingConfirmation.collectAsState()
                val statusBanner by vm.statusBanner.collectAsState()

                val snackbarHostState = remember { SnackbarHostState() }
                val lifecycleOwner = LocalLifecycleOwner.current

                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            vm.refreshSettingsAndPermissions()
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                LaunchedEffect(statusBanner) {
                    val msg = statusBanner
                    if (!msg.isNullOrBlank()) {
                        snackbarHostState.showSnackbar(msg)
                        vm.dismissBanner()
                    }
                }

                val attachLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) vm.attachFromUri(uri)
                }

                val importLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) vm.importFileToWorkspace(uri)
                }

                val notificationPermLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) {
                    vm.refreshSettingsAndPermissions()
                }

                val micPermLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) {
                    vm.refreshSettingsAndPermissions()
                }

                val speechLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartActivityForResult()
                ) { res ->
                    if (res.resultCode == Activity.RESULT_OK) {
                        val spoken = res.data
                            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                            ?.firstOrNull()
                        if (!spoken.isNullOrBlank()) {
                            vm.sendAgentPrompt(spoken)
                        }
                    }
                }

                fun launchSpeechInput() {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_PROMPT, "Boliye kya kaam karna hai...")
                    }
                    runCatching { speechLauncher.launch(intent) }.onFailure {
                        Toast.makeText(this, "Speech recognition service not available on device", Toast.LENGTH_SHORT).show()
                    }
                }

                fun openAccessibilitySettings() {
                    runCatching {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }
                }

                fun openOverlaySettings() {
                    runCatching {
                        startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:$packageName")
                            )
                        )
                    }
                }

                fun openAppDetailsSettings() {
                    runCatching {
                        startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:$packageName")
                            )
                        )
                    }
                }

                Scaffold(
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    bottomBar = {
                        Column {
                            androidx.compose.material3.HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant,
                                thickness = 1.dp
                            )
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surface,
                                tonalElevation = 0.dp
                            ) {
                                val navColors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                NavigationBarItem(
                                    selected = selectedTab == AppTab.AGENT,
                                    onClick = { vm.selectTab(AppTab.AGENT) },
                                    icon = { Icon(Icons.Default.SmartToy, contentDescription = "Agent") },
                                    label = { Text("Agent") },
                                    colors = navColors
                                )
                                NavigationBarItem(
                                    selected = selectedTab == AppTab.HEALTH,
                                    onClick = { vm.selectTab(AppTab.HEALTH) },
                                    icon = { Icon(Icons.Default.Build, contentDescription = "Health") },
                                    label = { Text("Health") },
                                    colors = navColors
                                )
                                NavigationBarItem(
                                    selected = selectedTab == AppTab.FILES,
                                    onClick = { vm.selectTab(AppTab.FILES) },
                                    icon = { Icon(Icons.Default.Folder, contentDescription = "Files") },
                                    label = { Text("Files") },
                                    colors = navColors
                                )
                                NavigationBarItem(
                                    selected = selectedTab == AppTab.SETTINGS,
                                    onClick = { vm.selectTab(AppTab.SETTINGS) },
                                    icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
                                    label = { Text("Settings") },
                                    colors = navColors
                                )
                            }
                        }
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        when (selectedTab) {
                            AppTab.AGENT -> AgentScreen(
                                agentState = agentState,
                                hasApiKey = settingsState.hasApiKey,
                                isAccessibilityEnabled = settingsState.isAccessibilityEnabled,
                                selectedModel = settingsState.selectedModel,
                                screenControlMode = screenControlMode,
                                pendingAttachments = pendingAttachments,
                                onToggleScreenControlMode = { vm.toggleScreenControlMode() },
                                onSendPrompt = { vm.sendAgentPrompt(it) },
                                onStopRun = { vm.stopAgentRun() },
                                onClearChat = { vm.clearChat() },
                                onAttachClick = {
                                    attachLauncher.launch(arrayOf("text/*", "image/*", "application/pdf", "application/json", "*/*"))
                                },
                                onRemoveAttachment = { vm.removeAttachment(it) },
                                onMicClick = { launchSpeechInput() },
                                onOpenSettings = { vm.selectTab(AppTab.SETTINGS) },
                                onOpenAccessibilitySettings = { openAccessibilitySettings() }
                            )

                            AppTab.HEALTH -> HealthScreen(
                                state = healthState,
                                onRefresh = { vm.refreshHealth() },
                                onDiagnoseWithGemini = { vm.diagnosePhoneWithGemini() },
                                onOpenSettingsPage = { vm.openSettingsPage(it) },
                                onAppFilterChange = { vm.updateAppFilter(it) },
                                onOpenApp = { vm.openApp(it) }
                            )

                            AppTab.FILES -> FilesScreen(
                                files = workspaceFiles,
                                filePreview = filePreview,
                                onImportFileClick = { importLauncher.launch(arrayOf("*/*")) },
                                onCreateFile = { name, content -> vm.createWorkspaceFile(name, content) },
                                onOpenPreview = { name -> vm.openWorkspacePreview(name) },
                                onDismissPreview = { vm.dismissWorkspacePreview() },
                                onSendToGemini = { name -> vm.sendWorkspaceFileToAgent(name) },
                                onShareFile = { name ->
                                    vm.shareWorkspaceFile(name) { shareIntent ->
                                        startActivity(Intent.createChooser(shareIntent, "Share $name"))
                                    }
                                },
                                onDeleteFile = { name -> vm.deleteWorkspaceFile(name) }
                            )

                            AppTab.SETTINGS -> SettingsScreen(
                                state = settingsState,
                                onSaveApiKey = { vm.saveApiKey(it) },
                                onTestConnection = { vm.testGeminiConnection(it) },
                                onSelectModel = { vm.selectModel(it) },
                                onToggleExtraPrompts = { vm.setExtraPromptsEnabled(it) },
                                onToggleWebTools = { vm.setWebToolsEnabled(it) },
                                onOpenAccessibilitySettings = { openAccessibilitySettings() },
                                onOpenAppInfo = { openAppDetailsSettings() },
                                onOpenOverlaySettings = { openOverlaySettings() },
                                onRequestNotificationPermission = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                },
                                onRequestMicPermission = {
                                    micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            )
                        }

                        // Global HITL confirmation modal rendered regardless of active tab
                        val activeConfirm = pendingConfirmation
                        if (activeConfirm != null) {
                            AlertDialog(
                                onDismissRequest = activeConfirm.onDeny,
                                title = {
                                    Text(
                                        text = "Confirm Sensitive Action",
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.tertiary
                                    )
                                },
                                text = {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = activeConfirm.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = activeConfirm.reason,
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        Text(
                                            text = "Category: ${activeConfirm.category.name}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                },
                                confirmButton = {
                                    Button(onClick = activeConfirm.onAllow) {
                                        Text("Allow Once")
                                    }
                                },
                                dismissButton = {
                                    OutlinedButton(onClick = activeConfirm.onDeny) {
                                        Text("Stop / Deny")
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
