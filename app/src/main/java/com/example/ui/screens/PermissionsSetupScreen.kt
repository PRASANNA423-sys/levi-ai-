package com.example.ui.screens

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Assistant
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.LeviViewModel
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassPill
import com.example.ui.components.adaptiveHorizontalPadding
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.PlatinumText
import com.example.ui.theme.SilverText
import com.example.ui.theme.TitaniumWhite
import com.example.voice.SystemAssistantHelper

@Composable
fun PermissionsSetupScreen(
    viewModel: LeviViewModel,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    val hasMic by viewModel.hasMicPermission.collectAsStateWithLifecycle()
    val hasCamera by viewModel.hasCameraPermission.collectAsStateWithLifecycle()
    val hasContacts by viewModel.hasContactsPermission.collectAsStateWithLifecycle()
    val hasCallPhone by viewModel.hasCallPhonePermission.collectAsStateWithLifecycle()
    val hasAnswerCalls by viewModel.hasAnswerCallsPermission.collectAsStateWithLifecycle()
    val hasNotifications by viewModel.hasNotificationsPermission.collectAsStateWithLifecycle()
    val isDefaultAssistant by viewModel.isDefaultAssistant.collectAsStateWithLifecycle()
    val isBackgroundWakeRunning by viewModel.isBackgroundWakeRunning.collectAsStateWithLifecycle()
    val isTouchEnabled by viewModel.isAccessibilityTouchEnabled.collectAsStateWithLifecycle()
    val hasNotificationAccess by viewModel.hasNotificationAccess.collectAsStateWithLifecycle()
    val hasLinkedFolders by viewModel.hasLinkedFolders.collectAsStateWithLifecycle()
    val isBlindAssistEnabled by viewModel.isBlindAssistEnabled.collectAsStateWithLifecycle()
    val isBlindDualCamera by viewModel.isBlindDualCamera.collectAsStateWithLifecycle()

    var showTouchDisclosure by remember { mutableStateOf(false) }

    val corePermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshNotificationAccess()
        if (SystemAssistantHelper.hasMicPermission(context)) {
            viewModel.showBanner("Core voice, camera, contacts & call permissions updated.")
        }
    }

    val assistantRoleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshNotificationAccess()
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.persistSearchFolder(treeUri)
        }
    }

    val allCoreGranted = hasMic && hasCamera && hasContacts && hasCallPhone && hasAnswerCalls && hasNotifications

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
                .padding(horizontal = horizPad, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Set Up Levi AI",
                style = MaterialTheme.typography.headlineMedium,
                color = TitaniumWhite
            )
            Text(
                text = "Grant permissions once after installing so Levi works hands-free across calls, WhatsApp, background \"Hey Levi\" wake, and screen touch control.",
                style = MaterialTheme.typography.bodyMedium,
                color = SilverText
            )

            // 1. Core Permissions (Mic, Camera, Contacts, Dial & Answer Calls, Notifications)
            SetupPermissionCard(
                icon = Icons.Rounded.Mic,
                title = "1. Voice, Camera, Contacts & Calls",
                description = "Microphone & Camera for voice & silent Tamil Blind Guidance; Phone + Google Contacts lookup; Dial, Pick Up & End Phone Calls; and Notifications.",
                badgeText = if (allCoreGranted) "GRANTED" else "REQUIRED",
                badgeActive = allCoreGranted
            ) {
                Button(
                    onClick = {
                        corePermissionsLauncher.launch(SystemAssistantHelper.requiredCorePermissions())
                    },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TitaniumWhite,
                        contentColor = ObsidianBlack
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("grant_all_core_permissions_button")
                ) {
                    Text(
                        text = if (allCoreGranted) "All Core Permissions Granted" else "Grant All Core Permissions",
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // 2. Default Digital Assistant
            SetupPermissionCard(
                icon = Icons.Rounded.Assistant,
                title = "2. Phone Default AI Assistant",
                description = "Set Levi AI as Android's Digital Assistant so corner-swipe, power-hold, or headset triggers pop up Levi over any app without opening the full app.",
                badgeText = if (isDefaultAssistant) "DEFAULT" else "OPT-IN",
                badgeActive = isDefaultAssistant
            ) {
                OutlinedButton(
                    onClick = {
                        assistantRoleLauncher.launch(SystemAssistantHelper.createDefaultAssistantIntent(context))
                    },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TitaniumWhite),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("set_default_assistant_button")
                ) {
                    Text(
                        text = if (isDefaultAssistant) "Levi AI Is Default Assistant" else "Set Levi as Default Assistant"
                    )
                }
            }

            // 3. Background "Hey Levi" Wake Listener
            SetupPermissionCard(
                icon = Icons.Rounded.GraphicEq,
                title = "3. Background \"Hey Levi\" Wake",
                description = "Keeps an active microphone service running in the background (with an ongoing status bar notification) so you can trigger tasks without opening Levi.",
                badgeText = if (isBackgroundWakeRunning) "ACTIVE" else "OFF",
                badgeActive = isBackgroundWakeRunning
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (hasMic) "Enable background Hey Levi listener" else "Grant Microphone above first",
                        style = MaterialTheme.typography.bodyMedium,
                        color = PlatinumText,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = isBackgroundWakeRunning,
                        onCheckedChange = { enabled ->
                            if (enabled && !hasMic) {
                                corePermissionsLauncher.launch(SystemAssistantHelper.requiredCorePermissions())
                            } else {
                                viewModel.setBackgroundWakeEnabled(enabled)
                            }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBlack,
                            checkedTrackColor = TitaniumWhite
                        ),
                        modifier = Modifier.testTag("setup_bg_wake_switch")
                    )
                }
            }

            // 4. Phone Touch Voice Control (Accessibility) + Lockscreen honesty
            SetupPermissionCard(
                icon = Icons.Rounded.TouchApp,
                title = "4. Voice Touch Screen Control",
                description = "Lets Levi scroll, swipe, go back/home, take screenshots, tap visible buttons, and type into active fields by voice.",
                badgeText = if (isTouchEnabled) "ENABLED" else "OPT-IN",
                badgeActive = isTouchEnabled
            ) {
                OutlinedButton(
                    onClick = {
                        if (isTouchEnabled) {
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
                        .testTag("enable_voice_touch_button")
                ) {
                    Text(
                        text = if (isTouchEnabled) "Manage Voice Touch Control" else "Enable Voice Touch Control"
                    )
                }
            }

            // 5. Message Reader
            SetupPermissionCard(
                icon = Icons.Rounded.NotificationsActive,
                title = "5. Message Reader (Notification Access)",
                description = "Opt-in access to read WhatsApp, Instagram, Facebook, Messenger, and SMS notifications aloud when you ask.",
                badgeText = if (hasNotificationAccess) "GRANTED" else "OPT-IN",
                badgeActive = hasNotificationAccess
            ) {
                OutlinedButton(
                    onClick = { viewModel.openNotificationAccessSettings() },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TitaniumWhite),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Text(
                        text = if (hasNotificationAccess) "Notification Access Granted" else "Allow Notification Access"
                    )
                }
            }

            // 6. Phone File Search Folder & Blind Tamil Assist Options
            SetupPermissionCard(
                icon = Icons.Rounded.FolderOpen,
                title = "6. File Search & Blind Tamil Assist",
                description = "Link Downloads or Documents so voice commands find PDFs/files and send them to WhatsApp, and enable silent front/rear Tamil guidance.",
                badgeText = if (hasLinkedFolders && isBlindAssistEnabled) "READY" else "OPT-IN",
                badgeActive = hasLinkedFolders && isBlindAssistEnabled
            ) {
                OutlinedButton(
                    onClick = { folderPickerLauncher.launch(null) },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TitaniumWhite),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("setup_link_folder_button")
                ) {
                    Text(
                        text = if (hasLinkedFolders) "Phone Folder Linked (Add More)" else "Link Downloads / Documents Folder"
                    )
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Visibility,
                            contentDescription = null,
                            tint = TitaniumWhite,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Enable Blind Tamil Live Guidance",
                            style = MaterialTheme.typography.bodyMedium,
                            color = PlatinumText
                        )
                    }
                    Switch(
                        checked = isBlindAssistEnabled,
                        onCheckedChange = { viewModel.setBlindAssistEnabled(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBlack,
                            checkedTrackColor = TitaniumWhite
                        ),
                        modifier = Modifier.testTag("setup_blind_assist_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Use both Front & Rear cameras automatically",
                        style = MaterialTheme.typography.bodySmall,
                        color = SilverText,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = isBlindDualCamera,
                        onCheckedChange = { viewModel.setBlindDualCamera(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBlack,
                            checkedTrackColor = TitaniumWhite
                        ),
                        modifier = Modifier.testTag("setup_blind_dual_camera_switch")
                    )
                }
            }

            // Lockscreen Security Clarification Card
            GlassCard(
                containerColor = Color.White.copy(alpha = 0.05f),
                borderAlpha = 0.14f,
                shape = RoundedCornerShape(18.dp),
                contentPadding = PaddingValues(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = TitaniumWhite,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Lockscreen Security: Android hardware blocks all third-party apps from reading or typing your lockscreen PIN automatically. Instead, when triggered while locked, Levi wakes the screen, opens your Fingerprint/Face/PIN prompt, and runs your spoken task automatically as soon as you unlock.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SilverText
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            Button(
                onClick = onContinue,
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = TitaniumWhite,
                    contentColor = ObsidianBlack
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("complete_setup_button")
            ) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Continue to Levi AI", fontWeight = FontWeight.SemiBold)
            }

            Spacer(Modifier.height(18.dp))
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
private fun SetupPermissionCard(
    icon: ImageVector,
    title: String,
    description: String,
    badgeText: String,
    badgeActive: Boolean,
    content: @Composable () -> Unit
) {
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.08f))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = TitaniumWhite,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = TitaniumWhite
                )
            }
            Spacer(Modifier.width(8.dp))
            GlassPill(
                containerColor = if (badgeActive) TitaniumWhite else Color.White.copy(alpha = 0.06f)
            ) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (badgeActive) ObsidianBlack else SilverText,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = description,
            style = MaterialTheme.typography.bodyMedium,
            color = SilverText
        )
        Spacer(Modifier.height(12.dp))
        content()
    }
}
