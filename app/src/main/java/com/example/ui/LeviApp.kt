package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.FamilyRestroom
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.FamilyRestroom
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.ai.LeviAiService
import com.example.data.AppUpdateStatus
import com.example.data.LeviRepository
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.core.content.ContextCompat
import com.example.ui.components.BlindVideoCallOverlay
import com.example.ui.components.GlassCard
import com.example.ui.components.MonochromeAmbientBackdrop
import com.example.ui.components.VoiceEnrollmentSheet
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.AutomationsScreen
import com.example.ui.screens.FamilyHubScreen
import com.example.ui.screens.PermissionsSetupScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.StudioScreen
import com.example.ui.screens.VoiceAssistantScreen
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.PlatinumText
import com.example.ui.theme.SilverText
import com.example.ui.theme.SlateMuted
import com.example.ui.theme.TitaniumWhite
import com.example.voice.SystemAssistantHelper
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

enum class LeviRoute(val route: String) {
    VOICE("voice"),
    STUDIO("studio"),
    AUTOMATIONS("automations"),
    FAMILY("family"),
    SETTINGS("settings")
}

private data class NavTab(
    val route: LeviRoute,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val LEVI_TABS = listOf(
    NavTab(
        route = LeviRoute.VOICE,
        labelRes = R.string.nav_voice,
        selectedIcon = Icons.Rounded.GraphicEq,
        unselectedIcon = Icons.Outlined.GraphicEq,
        testTag = "nav_voice"
    ),
    NavTab(
        route = LeviRoute.STUDIO,
        labelRes = R.string.nav_studio,
        selectedIcon = Icons.Rounded.AutoAwesome,
        unselectedIcon = Icons.Outlined.AutoAwesome,
        testTag = "nav_studio"
    ),
    NavTab(
        route = LeviRoute.AUTOMATIONS,
        labelRes = R.string.nav_automations,
        selectedIcon = Icons.Rounded.Bolt,
        unselectedIcon = Icons.Outlined.Bolt,
        testTag = "nav_automations"
    ),
    NavTab(
        route = LeviRoute.FAMILY,
        labelRes = R.string.nav_family,
        selectedIcon = Icons.Rounded.FamilyRestroom,
        unselectedIcon = Icons.Outlined.FamilyRestroom,
        testTag = "nav_family"
    ),
    NavTab(
        route = LeviRoute.SETTINGS,
        labelRes = R.string.nav_settings,
        selectedIcon = Icons.Rounded.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        testTag = "nav_settings"
    )
)

@Composable
fun LeviApp() {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val authListener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        val idTokenListener = FirebaseAuth.IdTokenListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(authListener)
        Firebase.auth.addIdTokenListener(idTokenListener)
        onDispose {
            Firebase.auth.removeAuthStateListener(authListener)
            Firebase.auth.removeIdTokenListener(idTokenListener)
        }
    }

    val user = currentUser
    if (user == null) {
        AuthScreen(
            onAuthSuccess = {
                currentUser = Firebase.auth.currentUser
            }
        )
    } else {
        val uid = user.uid
        val displayName = user.displayName ?: user.email?.substringBefore("@") ?: "Family Member"
        key(uid) {
            AuthenticatedLeviShell(
                currentUserId = uid,
                currentUserDisplayName = displayName
            )
        }
    }
}

@Composable
private fun AuthenticatedLeviShell(
    currentUserId: String,
    currentUserDisplayName: String
) {
    val viewModel: LeviViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                LeviViewModel(
                    repository = LeviRepository(db),
                    aiService = LeviAiService(),
                    appContext = app.applicationContext,
                    currentUserId = currentUserId,
                    currentUserDisplayName = currentUserDisplayName
                )
            }
        }
    )

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onAppResumed()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()
    val enrollmentUi by viewModel.enrollmentUi.collectAsStateWithLifecycle()
    val enrollmentAmp by viewModel.enrollmentAmplitude.collectAsStateWithLifecycle()
    val enrollmentProgress by viewModel.enrollmentProgress.collectAsStateWithLifecycle()
    val profileUi by viewModel.userProfileState.collectAsStateWithLifecycle()
    val showSetupWizard by viewModel.showSetupWizard.collectAsStateWithLifecycle()
    val navigateToStudio by viewModel.navigateToStudio.collectAsStateWithLifecycle()
    val appUpdateState by viewModel.appUpdateState.collectAsStateWithLifecycle()
    val updateBannerDismissed by viewModel.updateBannerDismissed.collectAsStateWithLifecycle()
    val isBlindActive by viewModel.isBlindAssistActive.collectAsStateWithLifecycle()
    val isBlindVideoCallOpen by viewModel.isBlindVideoCallOpen.collectAsStateWithLifecycle()
    val blindPreviewBitmap by viewModel.blindPreviewBitmap.collectAsStateWithLifecycle()
    val blindLatestTamil by viewModel.blindLatestTamil.collectAsStateWithLifecycle()
    val blindLatestEnglish by viewModel.blindLatestEnglish.collectAsStateWithLifecycle()
    val blindSeenItems by viewModel.blindSeenItems.collectAsStateWithLifecycle()
    val blindCue by viewModel.blindNavigationCue.collectAsStateWithLifecycle()
    val blindHazard by viewModel.blindIsHazardWarning.collectAsStateWithLifecycle()
    val blindStatusNote by viewModel.blindStatusNote.collectAsStateWithLifecycle()
    val blindFacing by viewModel.blindCameraFacing.collectAsStateWithLifecycle()
    val blindDual by viewModel.blindDualCameraActive.collectAsStateWithLifecycle()
    val blindLangMode by viewModel.blindLanguageMode.collectAsStateWithLifecycle()
    val blindAnalyzing by viewModel.isBlindAnalyzingQuestion.collectAsStateWithLifecycle()
    val blindRecordingQuestion by viewModel.isRecordingVideoQuestion.collectAsStateWithLifecycle()
    val blindHistory by viewModel.blindCallHistory.collectAsStateWithLifecycle()
    val activeProfile = (profileUi as? UiState.Success)?.data

    val videoMicPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.toggleVideoCallMicQuestion()
        } else {
            viewModel.showBanner("Microphone permission is needed to ask voice questions.")
        }
    }

    BackHandler(enabled = showSetupWizard && SystemAssistantHelper.isInitialSetupCompleted(context)) {
        viewModel.completeInitialSetup()
    }

    LaunchedEffect(statusBanner) {
        val msg = statusBanner
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.dismissStatusBanner()
        }
    }

    fun navigateTo(dest: LeviRoute) {
        navController.navigate(dest.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    LaunchedEffect(navigateToStudio, showSetupWizard) {
        if (navigateToStudio && !showSetupWizard) {
            viewModel.consumeNavigateToStudio()
            navigateTo(LeviRoute.STUDIO)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 680.dp

        MonochromeAmbientBackdrop {
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    if (!showSetupWizard && !useRail) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xEB0A0A0D))
                        ) {
                            HorizontalDivider(
                                thickness = 1.dp,
                                color = Color.White.copy(alpha = 0.08f)
                            )
                            NavigationBar(
                                containerColor = Color.Transparent,
                                tonalElevation = 0.dp,
                                modifier = Modifier.height(68.dp)
                            ) {
                                LEVI_TABS.forEach { tab ->
                                    val selected = currentRoute == tab.route.route
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { navigateTo(tab.route) },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                contentDescription = stringResource(tab.labelRes)
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = stringResource(tab.labelRes),
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = TitaniumWhite,
                                            selectedTextColor = TitaniumWhite,
                                            indicatorColor = Color.White.copy(alpha = 0.12f),
                                            unselectedIconColor = SlateMuted,
                                            unselectedTextColor = SlateMuted
                                        ),
                                        modifier = Modifier.testTag(tab.testTag)
                                    )
                                }
                            }
                        }
                    }
                }
            ) { innerPadding ->
                if (showSetupWizard) {
                    PermissionsSetupScreen(
                        viewModel = viewModel,
                        onContinue = { viewModel.completeInitialSetup() },
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        if (useRail) {
                            NavigationRail(
                                containerColor = Color(0xEB0A0A0D),
                                modifier = Modifier
                                    .background(ObsidianBlack)
                                    .padding(top = 8.dp)
                            ) {
                                LEVI_TABS.forEach { tab ->
                                    val selected = currentRoute == tab.route.route
                                    NavigationRailItem(
                                        selected = selected,
                                        onClick = { navigateTo(tab.route) },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                contentDescription = stringResource(tab.labelRes)
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = stringResource(tab.labelRes),
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        },
                                        colors = NavigationRailItemDefaults.colors(
                                            selectedIconColor = TitaniumWhite,
                                            selectedTextColor = TitaniumWhite,
                                            indicatorColor = Color.White.copy(alpha = 0.12f),
                                            unselectedIconColor = SlateMuted,
                                            unselectedTextColor = SlateMuted
                                        ),
                                        modifier = Modifier.testTag(tab.testTag)
                                    )
                                }
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .weight(1f)
                            ) {
                                AnimatedVisibility(
                                    visible = appUpdateState.updateAvailable &&
                                        (!updateBannerDismissed || appUpdateState.forceUpdateRequired)
                                ) {
                                    AppUpdateServerBanner(
                                        status = appUpdateState,
                                        onUpdateNow = { viewModel.openAppUpdateLink() },
                                        onDismiss = { viewModel.dismissUpdateBanner() }
                                    )
                                }
                                LeviNavHost(
                                    navController = navController,
                                    viewModel = viewModel,
                                    navigateTo = ::navigateTo,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        } else {
                            Column(modifier = Modifier.weight(1f)) {
                                AnimatedVisibility(
                                    visible = appUpdateState.updateAvailable &&
                                        (!updateBannerDismissed || appUpdateState.forceUpdateRequired)
                                ) {
                                    AppUpdateServerBanner(
                                        status = appUpdateState,
                                        onUpdateNow = { viewModel.openAppUpdateLink() },
                                        onDismiss = { viewModel.dismissUpdateBanner() }
                                    )
                                }
                                LeviNavHost(
                                    navController = navController,
                                    viewModel = viewModel,
                                    navigateTo = ::navigateTo,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }

            VoiceEnrollmentSheet(
                uiState = enrollmentUi,
                amplitude = enrollmentAmp,
                progress = enrollmentProgress,
                ownerName = activeProfile?.displayName ?: currentUserDisplayName,
                wakePhrase = activeProfile?.wakePhrase ?: "Hey Levi",
                onRecordStep = { viewModel.recordEnrollmentStep() },
                onStopEarly = { viewModel.stopEnrollmentRecordingEarly() },
                onTestMatch = { viewModel.testVoiceMatchInSheet() },
                onDismiss = { viewModel.closeVoiceEnrollment() }
            )

            BlindVideoCallOverlay(
                visible = isBlindActive && isBlindVideoCallOpen,
                previewBitmap = blindPreviewBitmap,
                tamilInstruction = blindLatestTamil,
                englishInstruction = blindLatestEnglish,
                seenItems = blindSeenItems,
                navigationCue = blindCue,
                isHazardWarning = blindHazard,
                statusNote = blindStatusNote,
                cameraFacing = blindFacing,
                dualCameraActive = blindDual,
                languageMode = blindLangMode,
                isAnalyzingQuestion = blindAnalyzing,
                isRecordingQuestion = blindRecordingQuestion,
                callHistory = blindHistory,
                onAskVoiceClick = {
                    val hasMic = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                    if (hasMic) {
                        viewModel.toggleVideoCallMicQuestion()
                    } else {
                        videoMicPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                onAskTextSubmit = { q -> viewModel.askBlindCameraQuestion(q) },
                onScanNowClick = { viewModel.scanBlindCameraNow() },
                onFlipCameraClick = {
                    val nextFront = blindFacing != CameraSelector.LENS_FACING_FRONT
                    viewModel.switchBlindAssistCamera(nextFront)
                },
                onToggleDualClick = { viewModel.toggleBlindDualCameraLive() },
                onLanguageSelected = { mode -> viewModel.setBlindLanguageMode(mode) },
                onMinimizeClick = { viewModel.minimizeBlindVideoCall() },
                onEndCallClick = { viewModel.stopBlindAssist() }
            )
        }
    }
}

@Composable
private fun LeviNavHost(
    navController: androidx.navigation.NavHostController,
    viewModel: LeviViewModel,
    navigateTo: (LeviRoute) -> Unit,
    modifier: Modifier = Modifier
) {
    NavHost(
        navController = navController,
        startDestination = LeviRoute.VOICE.route,
        modifier = modifier
    ) {
        composable(LeviRoute.VOICE.route) {
            VoiceAssistantScreen(viewModel = viewModel)
        }
        composable(LeviRoute.STUDIO.route) {
            StudioScreen(viewModel = viewModel)
        }
        composable(LeviRoute.AUTOMATIONS.route) {
            AutomationsScreen(
                viewModel = viewModel,
                onRunAndViewLive = { navigateTo(LeviRoute.VOICE) }
            )
        }
        composable(LeviRoute.FAMILY.route) {
            FamilyHubScreen(viewModel = viewModel)
        }
        composable(LeviRoute.SETTINGS.route) {
            SettingsScreen(viewModel = viewModel)
        }
    }
}

@Composable
private fun AppUpdateServerBanner(
    status: AppUpdateStatus,
    onUpdateNow: () -> Unit,
    onDismiss: () -> Unit
) {
    GlassCard(
        shape = RoundedCornerShape(18.dp),
        borderAlpha = 0.25f,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("app_update_banner")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.SystemUpdate,
                    contentDescription = "App update available",
                    tint = TitaniumWhite,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        text = if (status.forceUpdateRequired) {
                            "Required Update • v${status.latestVersionName}"
                        } else {
                            "Update Live • v${status.latestVersionName}"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = PlatinumText
                    )
                    val notes = status.releaseNotes.ifBlank {
                        "Tap Update Now to get the latest Levi AI APK (${status.latestVersionCode})."
                    }
                    Text(
                        text = notes,
                        style = MaterialTheme.typography.bodySmall,
                        color = SilverText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!status.forceUpdateRequired) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("dismiss_update_banner_button")
                    ) {
                        Text("Later", color = SilverText)
                    }
                }
                Button(
                    onClick = onUpdateNow,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TitaniumWhite,
                        contentColor = ObsidianBlack
                    ),
                    modifier = Modifier
                        .height(40.dp)
                        .testTag("update_now_banner_button")
                ) {
                    Text("Update Now", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
