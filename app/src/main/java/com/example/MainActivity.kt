package com.example

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.configureAppCheck
import com.example.overlay.FloatChatOverlayService
import com.example.overlay.ScreenCaptureConsentActivity
import com.example.ui.ChatScreen
import com.example.ui.HomeScreen
import com.example.ui.MainViewModel
import com.example.ui.SettingsScreen
import com.example.ui.theme.FloatChatTheme

enum class FloatChatTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
) {
    HOME(
        labelRes = R.string.nav_home,
        selectedIcon = Icons.Filled.Home,
        unselectedIcon = Icons.Outlined.Home,
        testTag = "nav_home",
    ),
    CHAT(
        labelRes = R.string.nav_chat,
        selectedIcon = Icons.AutoMirrored.Filled.Chat,
        unselectedIcon = Icons.AutoMirrored.Outlined.Chat,
        testTag = "nav_chat",
    ),
    SETTINGS(
        labelRes = R.string.nav_settings,
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        testTag = "nav_settings",
    ),
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent before any UI or ViewModels.
        configureAppCheck(this, intent)
        com.example.data.AssistantSessionStore.bindContext(applicationContext)

        // STEP 2: Enable edge-to-edge display and render Compose UI.
        enableEdgeToEdge()
        val openFilePickerOnLaunch = intent?.getBooleanExtra(EXTRA_OPEN_FILE_PICKER, false) == true
        setContent {
            val viewModel: MainViewModel = viewModel()
            val preferences by viewModel.preferences.collectAsStateWithLifecycle()

            FloatChatTheme(themePreference = preferences.themePreference) {
                FloatChatApp(
                    viewModel = viewModel,
                    openFilePickerOnLaunch = openFilePickerOnLaunch,
                )
            }
        }
    }

    companion object {
        const val EXTRA_OPEN_FILE_PICKER = "com.example.extra.OPEN_FILE_PICKER"
    }
}

@Composable
private fun FloatChatApp(
    viewModel: MainViewModel,
    openFilePickerOnLaunch: Boolean = false,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val sessionState by viewModel.sessionState.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()

    var currentTab by rememberSaveable { mutableStateOf(FloatChatTab.HOME) }

    // Refresh permission badges whenever user returns from system Settings.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissions()
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.attachPickedImage(uri)
            currentTab = FloatChatTab.CHAT
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.attachPickedFile(uri)
            currentTab = FloatChatTab.CHAT
        }
    }

    LaunchedEffect(openFilePickerOnLaunch) {
        if (openFilePickerOnLaunch) {
            currentTab = FloatChatTab.CHAT
            filePickerLauncher.launch(arrayOf("*/*"))
        }
    }

    val openAppInfo = {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}"),
        )
        context.startActivity(intent)
    }

    val openOverlaySettings = {
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            )
            context.startActivity(intent)
        } catch (_: Exception) {
            openAppInfo()
        }
    }

    val requestNotificationPermission = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val toggleOverlay = {
        if (sessionState.isOverlayRunning) {
            FloatChatOverlayService.stop(context)
        } else {
            FloatChatOverlayService.start(context)
        }
    }

    val startReadScreen = {
        if (sessionState.isScreenCaptureActive) {
            FloatChatOverlayService.requestCapture(context)
        } else {
            context.startActivity(ScreenCaptureConsentActivity.createIntent(context, captureImmediately = true))
        }
    }

    val stopReadScreen = {
        FloatChatOverlayService.stopCapture(context)
    }

    if (currentTab != FloatChatTab.HOME) {
        BackHandler { currentTab = FloatChatTab.HOME }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useRail) {
                    NavigationBar {
                        FloatChatTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes),
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .imePadding(),
            ) {
                if (useRail) {
                    NavigationRail {
                        Spacer(modifier = Modifier.weight(0.1f))
                        FloatChatTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes),
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag),
                            )
                        }
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    when (currentTab) {
                        FloatChatTab.HOME -> HomeScreen(
                            sessionState = sessionState,
                            permissions = permissions,
                            onRequestOverlayPermission = openOverlaySettings,
                            onOpenAppInfo = openAppInfo,
                            onRequestNotificationPermission = requestNotificationPermission,
                            onToggleOverlay = toggleOverlay,
                            onReadScreenClick = startReadScreen,
                            onStopScreenRead = stopReadScreen,
                            onOpenChat = { currentTab = FloatChatTab.CHAT },
                        )

                        FloatChatTab.CHAT -> ChatScreen(
                            sessionState = sessionState,
                            onSendMessage = viewModel::sendMessage,
                            onPickImage = {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            onPickFile = {
                                filePickerLauncher.launch(arrayOf("*/*"))
                            },
                            onReadScreen = startReadScreen,
                            onStopScreenRead = stopReadScreen,
                            onClearAttachment = viewModel::clearAttachment,
                            onClearFile = viewModel::clearFile,
                            onClearConversation = viewModel::clearConversation,
                            onRetry = viewModel::retryLastFailed,
                            onDismissError = viewModel::dismissError,
                        )

                        FloatChatTab.SETTINGS -> SettingsScreen(
                            preferences = preferences,
                            onSetLaunchMode = viewModel::setLaunchMode,
                            onSetDockEdge = viewModel::setDockEdge,
                            onSetPanelOpacity = viewModel::setPanelOpacity,
                            onSetAutoSuggestions = viewModel::setAutoSmartSuggestions,
                            onSetTheme = viewModel::setThemePreference,
                            onClearConversation = viewModel::clearConversation,
                            onOpenOverlaySettings = openOverlaySettings,
                        )
                    }
                }
            }
        }
    }
}
