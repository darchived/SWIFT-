package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.ScreenDestination
import com.example.ui.SwiftMainViewModel
import com.example.ui.components.NotificationBannerOverlay
import com.example.ui.components.SwiftBottomBar
import com.example.ui.components.SwiftDrawerContent
import com.example.ui.screens.AboutScreen
import com.example.ui.screens.AccountPrivacySecurityScreen
import com.example.ui.screens.AiEditorScreen
import com.example.ui.screens.AiProviderSetupScreen
import com.example.ui.screens.AnimationLabScreen
import com.example.ui.screens.AssistantScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.ChangelogCenterScreen
import com.example.ui.screens.CodingStudioScreen
import com.example.ui.screens.FloatingAssistantStudioScreen
import com.example.ui.screens.GoogleProfileSetupScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.IntegrationsScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.LoadingScreen
import com.example.ui.screens.LogsScreen
import com.example.ui.screens.ModulesScreen
import com.example.ui.screens.OnboardingScreen
import com.example.ui.screens.PermissionsSetupScreen
import com.example.ui.screens.ProfileCustomizationScreen
import com.example.ui.screens.ProfileScreen
import com.example.ui.screens.QuickActionsScreen
import com.example.ui.screens.ResearchScreen
import com.example.ui.screens.SourceSurveyScreen
import com.example.ui.screens.StorageMemoryScreen
import com.example.ui.screens.SwiftConnectScreen
import com.example.ui.screens.ThemePreferenceScreen
import com.example.ui.screens.ToolsScreen
import com.example.ui.screens.UpdateCenterScreen
import com.example.ui.screens.UserProfileScreen
import com.example.ui.screens.VoicePersonalizationScreen
import com.example.ui.screens.WelcomeSequenceScreen
import com.example.ui.theme.SwiftTheme
import com.example.util.configureAppCheck
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var activeViewModel: SwiftMainViewModel? = null

    private val requestPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val mic = results[Manifest.permission.RECORD_AUDIO] == true
        val cam = results[Manifest.permission.CAMERA] == true
        Log.i("MainActivity", "Startup permissions: mic=$mic, camera=$cam")
        if (mic) {
            activeViewModel?.ensureInAppWakeWordIfAllowed()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        com.example.system.SwiftClipboardLocationAndMacroStore.ensureClipboardListener(applicationContext)
        enableEdgeToEdge()

        setContent {
            val viewModel: SwiftMainViewModel = viewModel()
            activeViewModel = viewModel
            val isDarkTheme by viewModel.isDarkTheme.collectAsState()

            LaunchedEffect(Unit) {
                if (intent?.getBooleanExtra("open_assistant_history", false) == true) {
                    intent?.removeExtra("open_assistant_history")
                    viewModel.requestOpenChatHistory()
                    viewModel.navigateTo(ScreenDestination.ASSISTANT)
                }
            }

            SwiftTheme(darkTheme = isDarkTheme) {
                SwiftAppRoot(viewModel)
            }
        }

        requestStartupPermissions()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("open_assistant_history", false)) {
            intent.removeExtra("open_assistant_history")
            activeViewModel?.requestOpenChatHistory()
            activeViewModel?.navigateTo(ScreenDestination.ASSISTANT)
        }
    }

    private fun requestStartupPermissions() {
        val permissions = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CAMERA,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val ungranted = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (ungranted.isNotEmpty()) {
            requestPermissionsLauncher.launch(ungranted.toTypedArray())
        }
    }
}

@Composable
fun SwiftAppRoot(viewModel: SwiftMainViewModel) {
    val currentScreen by viewModel.currentScreen.collectAsState()
    val notificationBanner by viewModel.notificationBanner.collectAsState()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    LaunchedEffect(currentScreen) {
        viewModel.ensureInAppWakeWordIfAllowed()
    }

    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        viewModel.ensureInAppWakeWordIfAllowed()
        onPauseOrDispose {
            viewModel.pauseInAppWakeWordIfActive()
        }
    }

    val showBottomBar = currentScreen in listOf(
        ScreenDestination.HOME,
        ScreenDestination.LIBRARY,
        ScreenDestination.CODING_STUDIO,
        ScreenDestination.LOGS,
        ScreenDestination.ASSISTANT,
        ScreenDestination.TOOLS,
        ScreenDestination.PROFILE,
        ScreenDestination.SETTINGS
    )

    val drawerEnabled = currentScreen in listOf(
        ScreenDestination.HOME,
        ScreenDestination.ASSISTANT,
        ScreenDestination.LIBRARY,
        ScreenDestination.CODING_STUDIO,
        ScreenDestination.CONNECT_HUB,
        ScreenDestination.RESEARCH,
        ScreenDestination.LOGS,
        ScreenDestination.TOOLS,
        ScreenDestination.PROFILE,
        ScreenDestination.SETTINGS,
        ScreenDestination.UPDATES,
        ScreenDestination.CHANGELOG
    )

    BackHandler(
        enabled = currentScreen !in setOf(
            ScreenDestination.HOME,
            ScreenDestination.ONBOARDING,
            ScreenDestination.AUTH,
            ScreenDestination.WELCOME
        )
    ) {
        if (drawerState.isOpen) {
            scope.launch { drawerState.close() }
        } else if (!viewModel.navigateBack()) {
            val fallback = if (viewModel.authManager.getActiveSession() != null) {
                ScreenDestination.HOME
            } else {
                ScreenDestination.AUTH
            }
            viewModel.navigateTo(fallback, clearBackStack = true)
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = drawerEnabled,
        drawerContent = {
            SwiftDrawerContent(
                viewModel = viewModel,
                onCloseDrawer = { scope.launch { drawerState.close() } },
                onNavigate = { dest -> viewModel.navigateTo(dest) }
            )
        }
    ) {
        Scaffold(
            bottomBar = {
                if (showBottomBar) {
                    SwiftBottomBar(
                        currentScreen = currentScreen,
                        onNavigate = { dest -> viewModel.navigateTo(dest) }
                    )
                }
            },
            containerColor = MaterialTheme.colorScheme.background
        ) { paddingValues ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .background(MaterialTheme.colorScheme.background)
            ) {
                when (currentScreen) {
                    ScreenDestination.ONBOARDING -> OnboardingScreen(
                        onFinished = { viewModel.navigateTo(ScreenDestination.AUTH) }
                    )
                    ScreenDestination.AUTH -> AuthScreen(viewModel = viewModel)
                    ScreenDestination.GOOGLE_PROFILE_SETUP -> GoogleProfileSetupScreen(viewModel = viewModel)
                    ScreenDestination.WELCOME -> WelcomeSequenceScreen(
                        viewModel = viewModel,
                        onContinueHome = { viewModel.navigateTo(ScreenDestination.HOME, clearBackStack = true) }
                    )
                    ScreenDestination.THEME_SELECTION -> ThemePreferenceScreen(
                        viewModel = viewModel,
                        onContinue = { viewModel.navigateTo(ScreenDestination.SOURCE_SURVEY) }
                    )
                    ScreenDestination.SOURCE_SURVEY -> SourceSurveyScreen(
                        onFinished = { viewModel.startLoadingTransition(ScreenDestination.HOME) }
                    )
                    ScreenDestination.LOADING -> LoadingScreen(viewModel = viewModel)
                    ScreenDestination.HOME -> HomeScreen(
                        viewModel = viewModel,
                        onOpenDrawer = { scope.launch { drawerState.open() } }
                    )
                    ScreenDestination.ASSISTANT -> AssistantScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.HOME) },
                        onOpenDrawer = { scope.launch { drawerState.open() } }
                    )
                    ScreenDestination.AI_EDITOR -> AiEditorScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.HOME) }
                    )
                    ScreenDestination.MODULES -> ModulesScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.HOME) }
                    )
                    ScreenDestination.QUICK_ACTIONS -> QuickActionsScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.HOME) }
                    )
                    ScreenDestination.LOGS -> LogsScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.HOME) }
                    )
                    ScreenDestination.PROFILE,
                    ScreenDestination.SETTINGS,
                    ScreenDestination.SECURITY_SETTINGS -> ProfileScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.HOME) }
                    )
                    ScreenDestination.PROFILE_CUSTOMIZATION -> ProfileCustomizationScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.PROFILE) }
                    )
                    ScreenDestination.VOICE_SETTINGS -> VoicePersonalizationScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.PROFILE) }
                    )
                    ScreenDestination.PRIVACY_SECURITY -> AccountPrivacySecurityScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.PROFILE) }
                    )
                    ScreenDestination.TOOLS -> ToolsScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.HOME) }
                    )
                    ScreenDestination.ABOUT,
                    ScreenDestination.HELP_CENTER,
                    ScreenDestination.USAGE -> AboutScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.HOME) }
                    )
                    ScreenDestination.PERMISSIONS -> PermissionsSetupScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.HOME) }
                    )
                    ScreenDestination.CONNECTED_ACCOUNTS -> IntegrationsScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.PROFILE) },
                        onOpenProviderSetup = { viewModel.navigateTo(ScreenDestination.AI_PROVIDER_SETUP) }
                    )
                    ScreenDestination.AI_PROVIDER_SETUP -> AiProviderSetupScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.PROFILE) }
                    )
                    ScreenDestination.ANIMATION_LAB -> AnimationLabScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.HOME) }
                    )
                    ScreenDestination.STORAGE_MEMORY -> StorageMemoryScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.HOME) }
                    )
                    ScreenDestination.FLOATING_STUDIO -> FloatingAssistantStudioScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.HOME) }
                    )
                    ScreenDestination.USER_PROFILE -> UserProfileScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.PROFILE) }
                    )
                    ScreenDestination.LIBRARY -> LibraryScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.HOME) }
                    )
                    ScreenDestination.CODING_STUDIO -> CodingStudioScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.HOME) }
                    )
                    ScreenDestination.CONNECT_HUB -> SwiftConnectScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.HOME) }
                    )
                    ScreenDestination.RESEARCH -> ResearchScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.HOME) }
                    )
                    ScreenDestination.UPDATES -> UpdateCenterScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.HOME) }
                    )
                    ScreenDestination.CHANGELOG -> ChangelogCenterScreen(
                        viewModel = viewModel,
                        onBack = { if (!viewModel.navigateBack()) viewModel.navigateTo(ScreenDestination.HOME) }
                    )
                }

                NotificationBannerOverlay(
                    message = notificationBanner,
                    onDismiss = { }
                )
            }
        }
    }
}
