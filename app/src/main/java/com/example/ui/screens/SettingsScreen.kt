package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Assistant
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.auth.signOut
import com.example.data.AppUpdateEvaluator
import com.example.ui.LeviViewModel
import com.example.ui.UiState
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassPill
import com.example.ui.components.adaptiveHorizontalPadding
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.PlatinumText
import com.example.ui.theme.SilverText
import com.example.ui.theme.SlateMuted
import com.example.ui.theme.TitaniumWhite
import com.example.voice.LeviNotificationListenerService
import com.example.voice.SystemAssistantHelper
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

@Composable
fun SettingsScreen(
    viewModel: LeviViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val profileUi by viewModel.userProfileState.collectAsStateWithLifecycle()
    val voiceGuardStatus by viewModel.voiceGuardStatus.collectAsStateWithLifecycle()
    val apiKeyStatus by viewModel.apiKeyStatus.collectAsStateWithLifecycle()
    val isEnrollingVoice by viewModel.isEnrollingVoice.collectAsStateWithLifecycle()
    val hasNotificationAccess by viewModel.hasNotificationAccess.collectAsStateWithLifecycle()
    val hasContactsPermission by viewModel.hasContactsPermission.collectAsStateWithLifecycle()
    val hasCallPhonePermission by viewModel.hasCallPhonePermission.collectAsStateWithLifecycle()
    val hasAnswerCallsPermission by viewModel.hasAnswerCallsPermission.collectAsStateWithLifecycle()
    val hasMicPermission by viewModel.hasMicPermission.collectAsStateWithLifecycle()
    val hasCameraPermission by viewModel.hasCameraPermission.collectAsStateWithLifecycle()
    val isDefaultAssistant by viewModel.isDefaultAssistant.collectAsStateWithLifecycle()
    val isBackgroundWakeRunning by viewModel.isBackgroundWakeRunning.collectAsStateWithLifecycle()
    val isAccessibilityTouchEnabled by viewModel.isAccessibilityTouchEnabled.collectAsStateWithLifecycle()
    val isBlindAssistEnabled by viewModel.isBlindAssistEnabled.collectAsStateWithLifecycle()
    val isBlindDualCamera by viewModel.isBlindDualCamera.collectAsStateWithLifecycle()
    val dailyScheduleConfig by viewModel.dailyScheduleConfig.collectAsStateWithLifecycle()
    val linkedFolderCount by viewModel.linkedFolderCount.collectAsStateWithLifecycle()
    val recentMessages by viewModel.recentAppMessages.collectAsStateWithLifecycle()
    val appUpdateStatus by viewModel.appUpdateState.collectAsStateWithLifecycle()

    val profile = (profileUi as? UiState.Success)?.data
    val currentUser = Firebase.auth.currentUser

    var displayName by remember { mutableStateOf(viewModel.currentUserDisplayName) }
    var wakePhrase by remember { mutableStateOf("Hey Levi") }
    var autoSpeak by remember { mutableStateOf(true) }
    var continuousVoice by remember { mutableStateOf(false) }
    var apiKeyInput by remember { mutableStateOf("") }
    var showTouchDisclosure by remember { mutableStateOf(false) }

    val enrollMicLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.enrollOwnerVoice()
        } else {
            viewModel.showBanner("Microphone permission is required to set up Voice ID.")
        }
    }

    val bgWakeMicLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshNotificationAccess()
        if (SystemAssistantHelper.hasMicPermission(context)) {
            viewModel.setBackgroundWakeEnabled(true)
        } else {
            viewModel.showBanner("Microphone permission is required for background \"Hey Levi\" wake.")
        }
    }

    val defaultAssistantLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshNotificationAccess()
    }

    val contactsCallLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        viewModel.refreshNotificationAccess()
        val contactsOk = grants[Manifest.permission.READ_CONTACTS] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        if (contactsOk) {
            viewModel.showBanner("Contacts, Calling & Camera permissions updated.")
        } else {
            viewModel.showBanner("Grant Contacts permission to call or WhatsApp people by name.")
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.persistSearchFolder(treeUri)
        }
    }

    LaunchedEffect(profile) {
        if (profile != null) {
            displayName = profile.displayName
            wakePhrase = profile.wakePhrase
            autoSpeak = profile.autoSpeak
            continuousVoice = profile.continuousVoice
        }
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        val horizPad = adaptiveHorizontalPadding(maxWidth)

        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = horizPad, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Settings",
                style = MaterialTheme.typography.headlineMedium,
                color = TitaniumWhite
            )

            // Account Glass Card
            GlassCard(
                shape = RoundedCornerShape(22.dp),
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.09f))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Person,
                            contentDescription = null,
                            tint = TitaniumWhite
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = currentUser?.displayName ?: displayName,
                            style = MaterialTheme.typography.titleMedium,
                            color = TitaniumWhite
                        )
                        Text(
                            text = currentUser?.email ?: "Signed in with Google",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SilverText
                        )
                    }
                }
            }

            // Siri-Style Owner Voice Guard
            GlassCard(
                shape = RoundedCornerShape(22.dp),
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = TitaniumWhite,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Owner Voice Guard",
                            style = MaterialTheme.typography.titleMedium,
                            color = TitaniumWhite
                        )
                    }
                    GlassPill(
                        containerColor = if (voiceGuardStatus.guardEnabled) {
                            TitaniumWhite
                        } else {
                            Color.White.copy(alpha = 0.06f)
                        },
                        borderColor = Color.White.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = when {
                                voiceGuardStatus.guardEnabled -> "ACTIVE"
                                voiceGuardStatus.isEnrolled -> "ENROLLED"
                                else -> "UNSET"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (voiceGuardStatus.guardEnabled) ObsidianBlack else SilverText,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                Text(
                    text = if (voiceGuardStatus.isEnrolled) {
                        "Vocal fingerprint (${voiceGuardStatus.enrolledSampleCount} phrases) is bound to ${currentUser?.displayName ?: displayName}. Unrecognized speakers are blocked."
                    } else {
                        "Only execute voice commands and automations when your enrolled acoustic vocal fingerprint matches. Unrecognized voices are blocked."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = SilverText
                )

                if (voiceGuardStatus.lastVerificationScore != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Last speaker match: ${(voiceGuardStatus.lastVerificationScore!! * 100).toInt()}% (${if (voiceGuardStatus.lastVerifiedSpeaker == true) "Approved" else "Blocked"})",
                        style = MaterialTheme.typography.labelSmall,
                        color = PlatinumText
                    )
                }

                Spacer(Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Require Owner Voice", style = MaterialTheme.typography.bodyLarge, color = PlatinumText)
                        Text(
                            "Verify speaker before running actions",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SilverText
                        )
                    }
                    Switch(
                        checked = voiceGuardStatus.guardEnabled,
                        onCheckedChange = { viewModel.setVoiceGuardEnabled(it) },
                        enabled = voiceGuardStatus.isEnrolled,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBlack,
                            checkedTrackColor = TitaniumWhite
                        ),
                        modifier = Modifier.testTag("voice_guard_switch")
                    )
                }

                Spacer(Modifier.height(12.dp))

                Button(
                    onClick = {
                        val granted = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (granted) {
                            viewModel.openVoiceEnrollment()
                        } else {
                            enrollMicLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    enabled = !isEnrollingVoice,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TitaniumWhite,
                        contentColor = ObsidianBlack
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("enroll_voice_button")
                ) {
                    if (isEnrollingVoice) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = ObsidianBlack
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Enrolling Voice ID…", fontWeight = FontWeight.SemiBold)
                    } else {
                        Text(
                            text = if (voiceGuardStatus.isEnrolled) "Re-enroll Voice ID (3 Phrases)" else "Set Up Voice ID (3 Phrases)",
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                if (voiceGuardStatus.isEnrolled) {
                    TextButton(
                        onClick = { viewModel.clearVoiceEnrollment() },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("Clear Voiceprint", color = SilverText)
                    }
                }
            }

            // System Digital Assistant, Background Wake & Voice Touch Control
            GlassCard(
                shape = RoundedCornerShape(22.dp),
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Assistant,
                            contentDescription = null,
                            tint = TitaniumWhite,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Background & System Assistant",
                            style = MaterialTheme.typography.titleMedium,
                            color = TitaniumWhite
                        )
                    }
                    GlassPill(
                        containerColor = if (isDefaultAssistant && isBackgroundWakeRunning) {
                            TitaniumWhite
                        } else {
                            Color.White.copy(alpha = 0.06f)
                        }
                    ) {
                        Text(
                            text = when {
                                isDefaultAssistant && isBackgroundWakeRunning -> "ACTIVE"
                                isDefaultAssistant -> "DEFAULT"
                                isBackgroundWakeRunning -> "BG WAKE"
                                else -> "SETUP"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isDefaultAssistant && isBackgroundWakeRunning) ObsidianBlack else SilverText,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                Text(
                    text = "Run \"Hey Levi\" in the background without opening the app, set Levi as Android's Default Digital Assistant, and enable voice touch gestures.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SilverText
                )

                Spacer(Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Background \"Hey Levi\" Wake", style = MaterialTheme.typography.bodyLarge, color = PlatinumText)
                        Text(
                            text = if (isBackgroundWakeRunning) {
                                "Active foreground microphone listener"
                            } else {
                                "Listen in background even when screen is off"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = SilverText
                        )
                    }
                    Switch(
                        checked = isBackgroundWakeRunning,
                        onCheckedChange = { enabled ->
                            if (enabled && !hasMicPermission) {
                                bgWakeMicLauncher.launch(SystemAssistantHelper.requiredCorePermissions())
                            } else {
                                viewModel.setBackgroundWakeEnabled(enabled)
                            }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBlack,
                            checkedTrackColor = TitaniumWhite
                        ),
                        modifier = Modifier.testTag("settings_bg_wake_switch")
                    )
                }

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = Color.White.copy(alpha = 0.08f)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Default Digital Assistant", style = MaterialTheme.typography.titleSmall, color = TitaniumWhite)
                        Text(
                            text = if (isDefaultAssistant) "Levi AI is Android's default assistant." else "Allow corner swipe or power button to launch Levi overlay.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SilverText
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    GlassPill(
                        containerColor = if (isDefaultAssistant) TitaniumWhite else Color.White.copy(alpha = 0.06f)
                    ) {
                        Text(
                            text = if (isDefaultAssistant) "DEFAULT" else "OPT-IN",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isDefaultAssistant) ObsidianBlack else SilverText,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                OutlinedButton(
                    onClick = {
                        defaultAssistantLauncher.launch(SystemAssistantHelper.createDefaultAssistantIntent(context))
                    },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TitaniumWhite),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("settings_default_assistant_button")
                ) {
                    Text(
                        text = if (isDefaultAssistant) "Manage Default Assistant" else "Set Levi as Default Assistant"
                    )
                }

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = Color.White.copy(alpha = 0.08f)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Voice Touch Screen Control", style = MaterialTheme.typography.titleSmall, color = TitaniumWhite)
                        Text(
                            text = if (isAccessibilityTouchEnabled) {
                                "Scroll, back, home, tap, and voice typing enabled."
                            } else {
                                "Control screen scrolls, taps, and back/home by voice."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = SilverText
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    GlassPill(
                        containerColor = if (isAccessibilityTouchEnabled) TitaniumWhite else Color.White.copy(alpha = 0.06f)
                    ) {
                        Text(
                            text = if (isAccessibilityTouchEnabled) "ENABLED" else "OPT-IN",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isAccessibilityTouchEnabled) ObsidianBlack else SilverText,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                OutlinedButton(
                    onClick = {
                        if (isAccessibilityTouchEnabled) {
                            viewModel.openAccessibilitySettings()
                        } else {
                            showTouchDisclosure = true
                        }
                    },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TitaniumWhite),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("settings_voice_touch_button")
                ) {
                    Text(
                        text = if (isAccessibilityTouchEnabled) "Manage Voice Touch Control" else "Enable Voice Touch Control"
                    )
                }

                Spacer(Modifier.height(10.dp))

                TextButton(
                    onClick = { viewModel.openSetupWizard() },
                    modifier = Modifier
                        .align(Alignment.End)
                        .testTag("settings_open_setup_wizard_button")
                ) {
                    Text("Open Full Permissions Setup", color = TitaniumWhite)
                }
            }

            // Permissions & Policy Compliance (Message Reader + Meta/App Intents)
            GlassCard(
                shape = RoundedCornerShape(22.dp),
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.NotificationsActive,
                            contentDescription = null,
                            tint = TitaniumWhite,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Message Reader & Consent",
                            style = MaterialTheme.typography.titleMedium,
                            color = TitaniumWhite
                        )
                    }
                    GlassPill(
                        containerColor = if (hasNotificationAccess) TitaniumWhite else Color.White.copy(alpha = 0.06f)
                    ) {
                        Text(
                            text = if (hasNotificationAccess) "GRANTED" else "OPT-IN",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (hasNotificationAccess) ObsidianBlack else SilverText,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                Text(
                    text = "Google Play & Meta policy compliant: Levi AI never scrapes or accesses private data from Instagram, Facebook, Messenger, or WhatsApp. Apps open via official Android Intents, and notifications are read aloud on-device only when you explicitly grant Notification Access.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SilverText
                )

                Spacer(Modifier.height(12.dp))

                OutlinedButton(
                    onClick = { viewModel.openNotificationAccessSettings() },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TitaniumWhite),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("notification_access_button")
                ) {
                    Text(
                        text = if (hasNotificationAccess) {
                            "Manage Notification Access"
                        } else {
                            "Grant Notification Access"
                        }
                    )
                }

                if (recentMessages.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${recentMessages.size} buffered notification(s) in memory",
                            style = MaterialTheme.typography.labelSmall,
                            color = SlateMuted
                        )
                        TextButton(onClick = { LeviNotificationListenerService.clearBufferedMessages() }) {
                            Text("Clear", color = SilverText)
                        }
                    }
                }

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = Color.White.copy(alpha = 0.08f)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Contacts, Calls & Camera",
                            style = MaterialTheme.typography.titleSmall,
                            color = TitaniumWhite
                        )
                        Text(
                            text = if (hasContactsPermission && hasCallPhonePermission && hasAnswerCallsPermission && hasCameraPermission) {
                                "Phone + Google Contacts lookup, pick/end phone calls, and silent Blind Assist camera are ready."
                            } else {
                                "Required to call Phone/Gmail contacts, answer or end calls by voice, and use silent Tamil camera guidance."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = SilverText
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    val allDevicePermsOk = hasContactsPermission && hasCallPhonePermission && hasAnswerCallsPermission && hasCameraPermission
                    GlassPill(
                        containerColor = if (allDevicePermsOk) {
                            TitaniumWhite
                        } else {
                            Color.White.copy(alpha = 0.06f)
                        }
                    ) {
                        Text(
                            text = if (allDevicePermsOk) "READY" else "SETUP",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (allDevicePermsOk) ObsidianBlack else SilverText,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }

                if (!(hasContactsPermission && hasCallPhonePermission && hasAnswerCallsPermission && hasCameraPermission)) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = {
                            contactsCallLauncher.launch(SystemAssistantHelper.requiredCorePermissions())
                        },
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TitaniumWhite),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("contacts_call_permission_button")
                    ) {
                        Text("Allow Contacts, Calls & Camera")
                    }
                }
            }

            // Blind & Low-Vision Tamil Live Guidance & File Search Folders
            GlassCard(
                shape = RoundedCornerShape(22.dp),
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Visibility,
                        contentDescription = null,
                        tint = TitaniumWhite,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Blind Assist (Tamil Live) & Files",
                        style = MaterialTheme.typography.titleMedium,
                        color = TitaniumWhite
                    )
                }

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Enable Tamil Live Guidance", style = MaterialTheme.typography.bodyLarge, color = PlatinumText)
                        Text(
                            "Speak directions & obstacles in simple everyday Tamil without opening the camera screen",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SilverText
                        )
                    }
                    Switch(
                        checked = isBlindAssistEnabled,
                        onCheckedChange = { viewModel.setBlindAssistEnabled(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBlack,
                            checkedTrackColor = TitaniumWhite
                        ),
                        modifier = Modifier.testTag("settings_blind_assist_switch")
                    )
                }

                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Dual Camera (Front + Rear)", style = MaterialTheme.typography.bodyLarge, color = PlatinumText)
                        Text(
                            "Alternate between front and rear cameras automatically during live guidance",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SilverText
                        )
                    }
                    Switch(
                        checked = isBlindDualCamera,
                        onCheckedChange = { viewModel.setBlindDualCamera(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBlack,
                            checkedTrackColor = TitaniumWhite
                        ),
                        modifier = Modifier.testTag("settings_blind_dual_camera_switch")
                    )
                }

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = Color.White.copy(alpha = 0.08f)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            tint = TitaniumWhite,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text("Linked File Search Folders", style = MaterialTheme.typography.titleSmall, color = TitaniumWhite)
                            Text(
                                text = if (linkedFolderCount > 0) "$linkedFolderCount folder(s) linked (Downloads/Docs)" else "Link a phone folder for voice file & PDF search",
                                style = MaterialTheme.typography.bodyMedium,
                                color = SilverText
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { folderPickerLauncher.launch(null) },
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TitaniumWhite),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("settings_link_folder_button")
                    ) {
                        Text(if (linkedFolderCount > 0) "Add Folder" else "Link Phone Folder")
                    }
                    if (linkedFolderCount > 0) {
                        TextButton(
                            onClick = { viewModel.clearSearchFolders() },
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text("Clear", color = SilverText)
                        }
                    }
                }
            }

            // Real-Time Voice Preferences
            GlassCard(
                shape = RoundedCornerShape(22.dp),
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = TitaniumWhite,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Voice & Assistant",
                        style = MaterialTheme.typography.titleMedium,
                        color = TitaniumWhite
                    )
                }

                Spacer(Modifier.height(12.dp))

                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it.take(60) },
                    label = { Text("Family Display Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(10.dp))

                OutlinedTextField(
                    value = wakePhrase,
                    onValueChange = { wakePhrase = it.take(40) },
                    label = { Text("Custom Wake Phrase") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-Speak Replies (TTS)", style = MaterialTheme.typography.bodyLarge, color = PlatinumText)
                        Text(
                            "Speak Levi's replies aloud",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SilverText
                        )
                    }
                    Switch(
                        checked = autoSpeak,
                        onCheckedChange = { autoSpeak = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBlack,
                            checkedTrackColor = TitaniumWhite
                        )
                    )
                }

                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Continuous Voice Loop", style = MaterialTheme.typography.bodyLarge, color = PlatinumText)
                        Text(
                            "Listen again automatically after speaking",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SilverText
                        )
                    }
                    Switch(
                        checked = continuousVoice,
                        onCheckedChange = { continuousVoice = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBlack,
                            checkedTrackColor = TitaniumWhite
                        )
                    )
                }

                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Opt-In Daily Meal & Tablet Alerts", style = MaterialTheme.typography.bodyLarge, color = PlatinumText)
                        Text(
                            "Speak meal & tablet reminders using your phone's real clock (off by default)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SilverText
                        )
                    }
                    Switch(
                        checked = dailyScheduleConfig.isEnabled,
                        onCheckedChange = { viewModel.setDailyScheduleEnabled(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBlack,
                            checkedTrackColor = TitaniumWhite
                        ),
                        modifier = Modifier.testTag("settings_daily_schedule_switch")
                    )
                }

                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Tamil Language for Alerts & Products", style = MaterialTheme.typography.bodyLarge, color = PlatinumText)
                        Text(
                            "Speak daily routine alerts & tablet answers in simple Tamil (தமிழ்)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SilverText
                        )
                    }
                    Switch(
                        checked = dailyScheduleConfig.tamilEnabled,
                        onCheckedChange = { viewModel.setDailyScheduleTamil(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBlack,
                            checkedTrackColor = TitaniumWhite
                        ),
                        modifier = Modifier.testTag("settings_daily_tamil_switch")
                    )
                }

                Spacer(Modifier.height(14.dp))

                Button(
                    onClick = {
                        viewModel.updateSettings(displayName, wakePhrase, autoSpeak, continuousVoice)
                    },
                    enabled = displayName.isNotBlank() && wakePhrase.isNotBlank(),
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TitaniumWhite,
                        contentColor = ObsidianBlack
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("save_settings_button")
                ) {
                    Text("Save Preferences", fontWeight = FontWeight.SemiBold)
                }
            }

            // AI Quota & Optional Personal Gemini API Key
            GlassCard(
                shape = RoundedCornerShape(22.dp),
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = null,
                            tint = TitaniumWhite,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "AI Quota & API Key",
                            style = MaterialTheme.typography.titleMedium,
                            color = TitaniumWhite
                        )
                    }
                    GlassPill(
                        containerColor = if (apiKeyStatus.hasCustomKey) TitaniumWhite else Color.White.copy(alpha = 0.06f)
                    ) {
                        Text(
                            text = if (apiKeyStatus.hasCustomKey) "CUSTOM KEY" else "AUTO CLOUD",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (apiKeyStatus.hasCustomKey) ObsidianBlack else SilverText,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                Text(
                    text = if (apiKeyStatus.hasCustomKey) {
                        "Active key (${apiKeyStatus.maskedKey}) stored only on this phone. Remove it anytime to switch back to auto-connected Firebase AI Logic."
                    } else {
                        "Every installed APK automatically connects to Firebase AI Logic & Cloud Firestore. If the 20/day free-tier AI quota is reached, enable Blaze billing on your Firebase project for 10,000+ users or paste your own Gemini API key below."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = SilverText
                )

                Spacer(Modifier.height(12.dp))

                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = { apiKeyInput = it },
                    label = { Text("Personal Gemini API Key (Optional)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_api_key_input")
                )

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            viewModel.saveCustomApiKey(apiKeyInput)
                            apiKeyInput = ""
                        },
                        enabled = apiKeyInput.isNotBlank(),
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TitaniumWhite,
                            contentColor = ObsidianBlack
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("save_api_key_button")
                    ) {
                        Text("Save Key", fontWeight = FontWeight.SemiBold)
                    }

                    if (apiKeyStatus.hasCustomKey) {
                        OutlinedButton(
                            onClick = { viewModel.clearCustomApiKey() },
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = TitaniumWhite),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("clear_api_key_button")
                        ) {
                            Text("Use Cloud Auto")
                        }
                    }
                }
            }

            // Cloud Update Server & Auto-Connect Sync
            var showReleasePublisher by remember { mutableStateOf(false) }
            var pubVersionCode by remember(appUpdateStatus.latestVersionCode) {
                mutableStateOf(appUpdateStatus.latestVersionCode.coerceAtLeast(BuildConfig.VERSION_CODE).toString())
            }
            var pubMinCode by remember(appUpdateStatus.minSupportedVersionCode) {
                mutableStateOf(appUpdateStatus.minSupportedVersionCode.toString())
            }
            var pubVersionName by remember(appUpdateStatus.latestVersionName) {
                mutableStateOf(appUpdateStatus.latestVersionName.ifBlank { BuildConfig.VERSION_NAME })
            }
            var pubUpdateUrl by remember(appUpdateStatus.updateUrl) {
                mutableStateOf(appUpdateStatus.updateUrl.ifBlank { AppUpdateEvaluator.DEFAULT_UPDATE_URL })
            }
            var pubReleaseNotes by remember(appUpdateStatus.releaseNotes) {
                mutableStateOf(appUpdateStatus.releaseNotes)
            }
            var pubServerBanner by remember(appUpdateStatus.serverBanner) {
                mutableStateOf(appUpdateStatus.serverBanner)
            }
            var pubForceUpdate by remember(appUpdateStatus.forceUpdateRequired) {
                mutableStateOf(appUpdateStatus.forceUpdateRequired)
            }

            GlassCard(
                shape = RoundedCornerShape(22.dp),
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (appUpdateStatus.updateAvailable) Icons.Rounded.SystemUpdate else Icons.Rounded.CloudDone,
                            contentDescription = null,
                            tint = TitaniumWhite,
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Cloud Update Server",
                            style = MaterialTheme.typography.titleMedium,
                            color = TitaniumWhite
                        )
                    }
                    GlassPill(
                        containerColor = if (appUpdateStatus.updateAvailable) TitaniumWhite else Color.White.copy(alpha = 0.06f)
                    ) {
                        Text(
                            text = when {
                                appUpdateStatus.isChecking -> "SYNCING"
                                appUpdateStatus.updateAvailable -> "UPDATE LIVE"
                                appUpdateStatus.serverConnected -> "SERVER ONLINE"
                                else -> "CONNECTING"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (appUpdateStatus.updateAvailable) ObsidianBlack else SilverText,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                Text(
                    text = "Every newly installed APK automatically connects to the live Firestore release server on startup to sync updates and verify connectivity.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SilverText
                )

                Spacer(Modifier.height(10.dp))

                ModuleStatusRow(
                    "Installed Build",
                    "v${appUpdateStatus.installedVersionName} (Build ${appUpdateStatus.installedVersionCode})"
                )
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = Color.White.copy(alpha = 0.08f)
                )
                ModuleStatusRow(
                    "Server Latest Build",
                    buildString {
                        append("v${appUpdateStatus.latestVersionName} (Build ${appUpdateStatus.latestVersionCode})")
                        if (appUpdateStatus.lastSyncLabel.isNotBlank()) {
                            append(" • ${appUpdateStatus.lastSyncLabel}")
                        }
                    }
                )
                if (appUpdateStatus.serverBanner.isNotBlank()) {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = Color.White.copy(alpha = 0.08f)
                    )
                    ModuleStatusRow("Server Notice", appUpdateStatus.serverBanner)
                }
                if (appUpdateStatus.releaseNotes.isNotBlank()) {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = Color.White.copy(alpha = 0.08f)
                    )
                    ModuleStatusRow("Release Notes", appUpdateStatus.releaseNotes)
                }

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { viewModel.checkUpdateServer(showBanner = true) },
                        enabled = !appUpdateStatus.isChecking,
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TitaniumWhite),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("check_update_server_button")
                    ) {
                        Text(
                            text = if (appUpdateStatus.isChecking) "Syncing…" else "Check Updates",
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    if (appUpdateStatus.updateAvailable) {
                        Button(
                            onClick = { viewModel.openAppUpdateLink() },
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = TitaniumWhite,
                                contentColor = ObsidianBlack
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("download_update_button")
                        ) {
                            Text("Update Now", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                if (appUpdateStatus.canPublishRelease) {
                    Spacer(Modifier.height(10.dp))
                    TextButton(
                        onClick = { showReleasePublisher = !showReleasePublisher },
                        modifier = Modifier.testTag("toggle_release_publisher_button")
                    ) {
                        Text(
                            text = if (showReleasePublisher) "Hide Release Publisher" else "Publish Update to All Users",
                            color = TitaniumWhite
                        )
                    }

                    if (showReleasePublisher) {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = pubVersionCode,
                                onValueChange = { pubVersionCode = it.filter { ch -> ch.isDigit() } },
                                label = { Text("Version Code") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = pubVersionName,
                                onValueChange = { pubVersionName = it },
                                label = { Text("Version Name") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = pubMinCode,
                            onValueChange = { pubMinCode = it.filter { ch -> ch.isDigit() } },
                            label = { Text("Min Supported Version Code") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = pubUpdateUrl,
                            onValueChange = { pubUpdateUrl = it },
                            label = { Text("HTTPS Update / APK Release URL") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = pubReleaseNotes,
                            onValueChange = { pubReleaseNotes = it },
                            label = { Text("Release Notes") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = pubServerBanner,
                            onValueChange = { pubServerBanner = it },
                            label = { Text("Live Server Banner") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Require Update Prompt on Older Builds",
                                style = MaterialTheme.typography.bodyMedium,
                                color = PlatinumText
                            )
                            Switch(
                                checked = pubForceUpdate,
                                onCheckedChange = { pubForceUpdate = it },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = ObsidianBlack,
                                    checkedTrackColor = TitaniumWhite
                                )
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = {
                                val nextCode = pubVersionCode.toIntOrNull() ?: BuildConfig.VERSION_CODE
                                val nextMin = (pubMinCode.toIntOrNull() ?: 1).coerceIn(1, nextCode)
                                viewModel.publishAppReleaseUpdate(
                                    latestVersionCode = nextCode,
                                    minSupportedVersionCode = nextMin,
                                    latestVersionName = pubVersionName,
                                    releaseNotes = pubReleaseNotes,
                                    updateUrl = pubUpdateUrl,
                                    serverOnline = true,
                                    serverBanner = pubServerBanner,
                                    forceUpdate = pubForceUpdate
                                )
                                showReleasePublisher = false
                            },
                            enabled = !appUpdateStatus.isChecking,
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = TitaniumWhite,
                                contentColor = ObsidianBlack
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("publish_release_button")
                        ) {
                            Text("Publish Live Update Now", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            // System Diagnostics
            GlassCard(
                shape = RoundedCornerShape(22.dp),
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Security,
                        contentDescription = null,
                        tint = TitaniumWhite,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("System Modules", style = MaterialTheme.typography.titleMedium, color = TitaniumWhite)
                }
                Spacer(Modifier.height(10.dp))
                ModuleStatusRow(
                    "Gemini AI Engine",
                    if (apiKeyStatus.hasCustomKey) {
                        "Personal Gemini API Key (gemini-4-hydrogen -> argon -> neon)"
                    } else {
                        "Firebase AI Logic (gemini-4-hydrogen -> argon -> neon)"
                    }
                )
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = Color.White.copy(alpha = 0.08f)
                )
                ModuleStatusRow(
                    "Voice Pipeline",
                    "Single Gemini 4 Voice Model (gemini-4-hydrogen PCM)"
                )
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = Color.White.copy(alpha = 0.08f)
                )
                ModuleStatusRow("Family Cloud Sync", "Cloud Firestore Real-Time")
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = Color.White.copy(alpha = 0.08f)
                )
                val tokenDiag by viewModel.firebaseTokenStatus.collectAsStateWithLifecycle()
                ModuleStatusRow(
                    "Firebase User Token (${tokenDiag.gemini4Model})",
                    "${tokenDiag.authSummary} • ${tokenDiag.gemini4TokenSummary}"
                )
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = Color.White.copy(alpha = 0.08f)
                )
                ModuleStatusRow(
                    "App Check Token (${tokenDiag.projectId.ifBlank { "gen-lang-client-0658201562" }})",
                    buildString {
                        append(tokenDiag.appCheckSummary)
                        if (tokenDiag.lastCheckedLabel.isNotBlank()) {
                            append(" • ")
                            append(tokenDiag.lastCheckedLabel)
                        }
                    }
                )
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = { viewModel.verifyAndRefreshFirebaseTokens(showBanner = true) },
                    enabled = !tokenDiag.isChecking,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TitaniumWhite),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("refresh_firebase_tokens_button")
                ) {
                    Text(
                        text = if (tokenDiag.isChecking) "Refreshing Firebase Tokens…" else "Verify & Refresh Firebase Tokens",
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            OutlinedButton(
                onClick = {
                    viewModel.voiceEngine.stopListening()
                    viewModel.voiceEngine.stopSpeaking()
                    signOut(credentialManager, scope)
                },
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("sign_out_button")
            ) {
                Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Sign Out")
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showTouchDisclosure) {
        AlertDialog(
            onDismissRequest = { showTouchDisclosure = false },
            title = { Text("Voice Touch Control Disclosure") },
            text = {
                Text(
                    "Levi AI uses Android AccessibilityService ONLY when you speak a screen-control command (such as \"scroll down\", \"go back\", \"tap Send\", or \"type hello\").\n\n" +
                        "Levi inspects visible labels on the active screen strictly on-demand to locate the element you asked to tap. Password fields, lockscreen PINs, and personal messages are strictly ignored and never uploaded."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showTouchDisclosure = false
                        viewModel.openAccessibilitySettings()
                    }
                ) {
                    Text("Open Accessibility Settings")
                }
            },
            dismissButton = {
                TextButton(onClick = { showTouchDisclosure = false }) {
                    Text("Not Now")
                }
            }
        )
    }
}

@Composable
private fun ModuleStatusRow(title: String, detail: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = Icons.Rounded.CheckCircle,
            contentDescription = null,
            tint = TitaniumWhite,
            modifier = Modifier.size(17.dp)
        )
        Spacer(Modifier.width(10.dp))
        Column {
            Text(text = title, style = MaterialTheme.typography.labelLarge, color = PlatinumText)
            Text(
                text = detail,
                style = MaterialTheme.typography.bodyMedium,
                color = SilverText
            )
        }
    }
}
