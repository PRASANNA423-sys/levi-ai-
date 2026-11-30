package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ai.GroundingBundle
import com.example.ai.GroundingMode
import com.example.data.AssistantMessage
import com.example.data.AssistantRole
import com.example.data.UserProfile
import com.example.ui.AssistantProcessingState
import com.example.ui.LeviViewModel
import com.example.ui.UiState
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassPill
import com.example.ui.components.adaptiveHorizontalPadding
import com.example.ui.components.glassBorderBrush
import com.example.ui.theme.GlassFillDark
import com.example.ui.theme.GlassFillUserDark
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.PlatinumText
import com.example.ui.theme.SilverText
import com.example.ui.theme.SlateMuted
import com.example.ui.theme.TitaniumWhite
import com.example.voice.VoiceGuardStatus
import com.example.voice.VoiceLiveStage

@Composable
fun VoiceAssistantScreen(
    viewModel: LeviViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    val profileUi by viewModel.userProfileState.collectAsStateWithLifecycle()
    val automationsUi by viewModel.automationsState.collectAsStateWithLifecycle()
    val messagesUi by viewModel.messagesState.collectAsStateWithLifecycle()
    val activeFamily by viewModel.activeFamily.collectAsStateWithLifecycle()
    val processingState by viewModel.processingState.collectAsStateWithLifecycle()
    val streamingReply by viewModel.streamingReply.collectAsStateWithLifecycle()
    val automationBanner by viewModel.lastAutomationBanner.collectAsStateWithLifecycle()
    val voiceGuardStatus by viewModel.voiceGuardStatus.collectAsStateWithLifecycle()
    val groundingOverride by viewModel.groundingModeOverride.collectAsStateWithLifecycle()
    val messageGroundings by viewModel.messageGroundings.collectAsStateWithLifecycle()
    val isTranscribingAudio by viewModel.isTranscribingAudio.collectAsStateWithLifecycle()
    val transcribedDraft by viewModel.transcribedDraft.collectAsStateWithLifecycle()
    val pendingContactChoice by viewModel.pendingContactChoice.collectAsStateWithLifecycle()
    val pendingMusicChoice by viewModel.pendingMusicChoice.collectAsStateWithLifecycle()
    val requestContactsCallPermission by viewModel.requestContactsCallPermission.collectAsStateWithLifecycle()
    val isBlindAssistActive by viewModel.isBlindAssistActive.collectAsStateWithLifecycle()
    val blindLatestTamil by viewModel.blindLatestTamil.collectAsStateWithLifecycle()
    val blindLatestEnglish by viewModel.blindLatestEnglish.collectAsStateWithLifecycle()
    val blindSeenItems by viewModel.blindSeenItems.collectAsStateWithLifecycle()
    val foundPhoneFiles by viewModel.foundPhoneFiles.collectAsStateWithLifecycle()

    val isListening by viewModel.voiceEngine.isListening.collectAsStateWithLifecycle()
    val liveStage by viewModel.voiceEngine.liveStage.collectAsStateWithLifecycle()
    val isSpeaking by viewModel.voiceEngine.isSpeaking.collectAsStateWithLifecycle()
    val partialTranscript by viewModel.voiceEngine.partialTranscript.collectAsStateWithLifecycle()
    val amplitude by viewModel.voiceEngine.amplitude.collectAsStateWithLifecycle()

    val profile = (profileUi as? UiState.Success)?.data
    val automations = (automationsUi as? UiState.Success)?.data ?: emptyList()
    val messages = (messagesUi as? UiState.Success)?.data ?: emptyList()

    var inputText by remember { mutableStateOf("") }
    var permissionDeniedNote by remember { mutableStateOf(false) }
    var pendingAudioAction by remember { mutableStateOf("command") }
    var filePendingShare by remember { mutableStateOf<com.example.voice.FoundPhoneFile?>(null) }
    var shareRecipientInput by remember { mutableStateOf("") }
    var shareMessageInput by remember { mutableStateOf("") }

    val contactsCallLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val contactsGranted = grants[Manifest.permission.READ_CONTACTS] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        viewModel.onContactsPermissionResult(contactsGranted)
    }

    LaunchedEffect(requestContactsCallPermission) {
        if (requestContactsCallPermission) {
            contactsCallLauncher.launch(
                arrayOf(
                    Manifest.permission.READ_CONTACTS,
                    Manifest.permission.CALL_PHONE
                )
            )
        }
    }

    LaunchedEffect(transcribedDraft) {
        val draft = transcribedDraft
        if (!draft.isNullOrBlank()) {
            inputText = if (inputText.isBlank()) draft else "$inputText $draft"
            viewModel.consumeTranscribedDraft()
        }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            permissionDeniedNote = false
            when (pendingAudioAction) {
                "transcribe" -> viewModel.startVoiceTranscription()
                else -> viewModel.voiceEngine.startListening()
            }
        } else {
            permissionDeniedNote = true
        }
    }

    val cameraMicVideoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val camOk = grants[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val micOk = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (camOk && micOk) {
            viewModel.openBlindVideoCall()
        } else {
            viewModel.showBanner("Camera and Microphone permissions are required for Live Video Call AI.")
        }
    }

    fun triggerVideoCallAssistant() {
        val camOk = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val micOk = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (camOk && micOk) {
            viewModel.openBlindVideoCall()
        } else {
            cameraMicVideoLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
        }
    }

    fun ensureAudioPermission(action: String, onGranted: () -> Unit) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            permissionDeniedNote = false
            onGranted()
        } else {
            pendingAudioAction = action
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun triggerMicAction() {
        if (isListening) {
            viewModel.voiceEngine.stopListening()
            return
        }
        if (processingState != AssistantProcessingState.IDLE) {
            viewModel.showBanner("Finishing previous response…")
            return
        }
        ensureAudioPermission("command") {
            viewModel.voiceEngine.startListening()
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(messages.size, streamingReply) {
        val targetIndex = if (streamingReply.isNotBlank()) messages.size else messages.size - 1
        if (targetIndex >= 0) {
            listState.animateScrollToItem(targetIndex)
        }
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        val isCompactPhone = maxWidth < 360.dp
        val horizPad = adaptiveHorizontalPadding(maxWidth)

        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .imePadding()
        ) {
            // Minimal Apple-style Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = horizPad, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineSmall,
                            color = TitaniumWhite
                        )
                        if (voiceGuardStatus.guardEnabled) {
                            Spacer(Modifier.width(8.dp))
                            GlassPill(
                                containerColor = Color.White.copy(alpha = 0.08f),
                                borderColor = Color.White.copy(alpha = 0.2f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Lock,
                                        contentDescription = "Owner Voice Guard active",
                                        tint = TitaniumWhite,
                                        modifier = Modifier.size(11.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = "Voice ID",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = PlatinumText
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        text = "${activeFamily?.name ?: "Personal"} · \"${profile?.wakePhrase ?: "Hey Levi"}\"",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SilverText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val liveOn = profile?.continuousVoice == true
                    GlassPill(
                        containerColor = if (liveOn) TitaniumWhite else Color.White.copy(alpha = 0.06f),
                        borderColor = if (liveOn) TitaniumWhite else Color.White.copy(alpha = 0.14f),
                        onClick = {
                            val current = profile ?: UserProfile(
                                userId = viewModel.currentUserId,
                                displayName = viewModel.currentUserDisplayName
                            )
                            viewModel.updateSettings(
                                displayName = current.displayName,
                                wakePhrase = current.wakePhrase,
                                autoSpeak = current.autoSpeak,
                                continuousVoice = !current.continuousVoice
                            )
                        },
                        modifier = Modifier.testTag("live_loop_chip")
                    ) {
                        Row(
                            modifier = Modifier.padding(
                                horizontal = if (isCompactPhone) 10.dp else 12.dp,
                                vertical = 8.dp
                            ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = null,
                                tint = if (liveOn) ObsidianBlack else PlatinumText,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = if (liveOn) "Auto On" else "Auto",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (liveOn) ObsidianBlack else PlatinumText,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    if (isSpeaking) {
                        IconButton(
                            onClick = { viewModel.voiceEngine.stopSpeaking() },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("stop_speaking_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.VolumeOff,
                                contentDescription = "Stop speaking",
                                tint = TitaniumWhite
                            )
                        }
                    } else if (messages.isNotEmpty()) {
                        IconButton(
                            onClick = { viewModel.clearChatHistory() },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("clear_chat_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteSweep,
                                contentDescription = "Clear conversation",
                                tint = SilverText
                            )
                        }
                    }
                }
            }

            // Sleek Glassmorphic Voice Orb Bar
            VoiceOrbGlassDeck(
                isListening = isListening,
                liveStage = liveStage,
                isSpeaking = isSpeaking,
                processingState = processingState,
                amplitude = amplitude,
                partialTranscript = partialTranscript,
                voiceGuardStatus = voiceGuardStatus,
                groundingOverride = groundingOverride,
                isTranscribingAudio = isTranscribingAudio,
                isVideoCallActive = isBlindAssistActive,
                isCompactPhone = isCompactPhone,
                horizPad = horizPad,
                onOrbClick = { triggerMicAction() },
                onSetupVoiceId = { viewModel.openVoiceEnrollment() },
                onTranscribeClick = {
                    if (isListening) {
                        viewModel.voiceEngine.stopListening()
                    } else {
                        ensureAudioPermission("transcribe") {
                            viewModel.startVoiceTranscription()
                        }
                    }
                },
                onVideoCallClick = { triggerVideoCallAssistant() },
                onToggleGrounding = { mode ->
                    viewModel.setGroundingModeOverride(mode)
                }
            )

            AnimatedVisibility(visible = isBlindAssistActive) {
                GlassCard(
                    containerColor = Color.White.copy(alpha = 0.09f),
                    borderAlpha = 0.26f,
                    shape = RoundedCornerShape(18.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = horizPad, vertical = 4.dp)
                        .clickable { viewModel.openBlindVideoCall() }
                        .testTag("blind_assist_live_banner")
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
                            Icon(
                                imageVector = Icons.Rounded.Videocam,
                                contentDescription = null,
                                tint = TitaniumWhite,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = if (blindSeenItems.isNotEmpty()) {
                                        "Live Vision • ${blindSeenItems.take(2).joinToString(", ")}"
                                    } else {
                                        "Live Camera Assistant (Tap to View)"
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = TitaniumWhite,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val subtitle = blindLatestTamil.ifBlank { blindLatestEnglish }
                                if (subtitle.isNotBlank()) {
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = PlatinumText,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        GlassPill(
                            containerColor = TitaniumWhite,
                            borderColor = TitaniumWhite,
                            onClick = { viewModel.stopBlindAssist() },
                            modifier = Modifier.testTag("blind_assist_stop_banner_button")
                        ) {
                            Text(
                                text = "Stop",
                                style = MaterialTheme.typography.labelSmall,
                                color = ObsidianBlack,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = permissionDeniedNote) {
                GlassCard(
                    containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.78f),
                    borderAlpha = 0.25f,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = horizPad, vertical = 4.dp)
                ) {
                    Text(
                        text = "Microphone permission is required for voice commands. Text input remains active below.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }

            AnimatedVisibility(visible = automationBanner != null) {
                GlassCard(
                    containerColor = Color.White.copy(alpha = 0.08f),
                    borderAlpha = 0.2f,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = horizPad, vertical = 4.dp)
                        .clickable { viewModel.dismissAutomationBanner() }
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = TitaniumWhite,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = automationBanner.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = PlatinumText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // ChatGPT-Style Conversation Stream
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when (messagesUi) {
                    is UiState.Loading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = TitaniumWhite, strokeWidth = 2.dp)
                        }
                    }

                    is UiState.Error -> {
                        val err = (messagesUi as UiState.Error).message
                        Box(
                            Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = err,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    is UiState.Success -> {
                        if (messages.isEmpty() && streamingReply.isBlank()) {
                            ChatGptEmptyState(
                                horizPad = horizPad,
                                onSampleClick = { sample ->
                                    viewModel.processUserCommand(sample, fromVoice = false)
                                }
                            )
                        } else {
                            LazyColumn(
                                state = listState,
                                contentPadding = PaddingValues(
                                    horizontal = horizPad,
                                    vertical = 12.dp
                                ),
                                verticalArrangement = Arrangement.spacedBy(18.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(
                                    items = messages,
                                    key = { it.id.ifBlank { "${it.role}_${it.text.hashCode()}" } }
                                ) { msg ->
                                    ChatGptMessageRow(
                                        message = msg,
                                        grounding = messageGroundings[msg.text.trim()],
                                        onCopyClick = {
                                            clipboard.setText(AnnotatedString(msg.text))
                                            viewModel.showBanner("Copied to clipboard")
                                        },
                                        onSpeakClick = { viewModel.voiceEngine.speak(msg.text) }
                                    )
                                }

                                if (streamingReply.isNotBlank()) {
                                    item(key = "streaming_reply") {
                                        ChatGptMessageRow(
                                            message = AssistantMessage(
                                                role = AssistantRole.LEVI.name,
                                                text = streamingReply
                                            ),
                                            grounding = null,
                                            isStreaming = true,
                                            onCopyClick = {},
                                            onSpeakClick = {}
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Quick Automation Trigger Strip
            if (automations.any { it.enabled }) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = horizPad, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    automations.filter { it.enabled }.take(6).forEach { routine ->
                        GlassPill(
                            containerColor = Color.White.copy(alpha = 0.05f),
                            borderColor = Color.White.copy(alpha = 0.12f),
                            onClick = { viewModel.runAutomationManually(routine) },
                            modifier = Modifier.testTag("quick_routine_${routine.id}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Bolt,
                                    contentDescription = null,
                                    modifier = Modifier.size(13.dp),
                                    tint = SilverText
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = routine.triggerPhrase,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = PlatinumText,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }

            // Found Phone Files Card (when user searches phone files/docs/PDFs by voice)
            AnimatedVisibility(visible = foundPhoneFiles.isNotEmpty()) {
                GlassCard(
                    containerColor = Color.White.copy(alpha = 0.08f),
                    borderAlpha = 0.22f,
                    shape = RoundedCornerShape(18.dp),
                    contentPadding = PaddingValues(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = horizPad, vertical = 4.dp)
                        .testTag("found_phone_files_card")
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Found Files (${foundPhoneFiles.size})",
                            style = MaterialTheme.typography.labelLarge,
                            color = TitaniumWhite
                        )
                        IconButton(
                            onClick = { viewModel.clearFoundPhoneFiles() },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss found files",
                                tint = SilverText,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        foundPhoneFiles.take(8).forEach { file ->
                            GlassCard(
                                containerColor = Color.White.copy(alpha = 0.06f),
                                borderAlpha = 0.16f,
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Rounded.Description,
                                        contentDescription = null,
                                        tint = TitaniumWhite,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Column(modifier = Modifier.widthIn(max = 160.dp)) {
                                        Text(
                                            text = file.displayName,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = PlatinumText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${file.sourceLabel} • ${file.formattedSize}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = SlateMuted,
                                            maxLines = 1
                                        )
                                    }
                                    Spacer(Modifier.width(6.dp))
                                    IconButton(
                                        onClick = { viewModel.openPhoneFile(file) },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                            contentDescription = "View ${file.displayName}",
                                            tint = SilverText,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            filePendingShare = file
                                            shareRecipientInput = ""
                                            shareMessageInput = ""
                                        },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.Send,
                                            contentDescription = "Send ${file.displayName} on WhatsApp",
                                            tint = TitaniumWhite,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Ambiguous Contact Picker (when multiple contacts match a spoken Call / WhatsApp name)
            val contactChoice = pendingContactChoice
            AnimatedVisibility(visible = contactChoice != null) {
                if (contactChoice != null) {
                    GlassCard(
                        containerColor = Color.White.copy(alpha = 0.09f),
                        borderAlpha = 0.24f,
                        shape = RoundedCornerShape(18.dp),
                        contentPadding = PaddingValues(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = horizPad, vertical = 4.dp)
                            .testTag("contact_disambiguation_card")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (contactChoice.isWhatsApp) {
                                    "Pick WhatsApp contact for \"${contactChoice.query}\""
                                } else {
                                    "Pick contact to call for \"${contactChoice.query}\""
                                },
                                style = MaterialTheme.typography.labelLarge,
                                color = TitaniumWhite,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { viewModel.dismissPendingContactChoice() },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Dismiss contact picker",
                                    tint = SilverText,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            contactChoice.matches.forEach { contact ->
                                GlassPill(
                                    containerColor = TitaniumWhite,
                                    borderColor = TitaniumWhite,
                                    onClick = { viewModel.selectAmbiguousContact(contact) }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = if (contactChoice.isWhatsApp) Icons.Rounded.Person else Icons.Rounded.Call,
                                            contentDescription = null,
                                            tint = ObsidianBlack,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "${contact.displayName} • ${contact.phoneNumber} (${contact.sourceLabel})",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ObsidianBlack,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Music Song / Mood Clarification Card (Spotify & Amazon Music)
            val musicChoice = pendingMusicChoice
            AnimatedVisibility(visible = musicChoice != null) {
                if (musicChoice != null) {
                    GlassCard(
                        containerColor = Color.White.copy(alpha = 0.09f),
                        borderAlpha = 0.24f,
                        shape = RoundedCornerShape(18.dp),
                        contentPadding = PaddingValues(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = horizPad, vertical = 4.dp)
                            .testTag("music_mood_choice_card")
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
                                Icon(
                                    imageVector = Icons.Rounded.MusicNote,
                                    contentDescription = null,
                                    tint = TitaniumWhite,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = musicChoice.promptText,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = TitaniumWhite,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = { viewModel.dismissPendingMusicChoice() },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Dismiss music prompt",
                                    tint = SilverText,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            musicChoice.quickMoods.forEach { (chipLabel, queryValue) ->
                                GlassPill(
                                    containerColor = TitaniumWhite,
                                    borderColor = TitaniumWhite,
                                    onClick = { viewModel.selectMusicMoodSuggestion(queryValue) }
                                ) {
                                    Text(
                                        text = chipLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ObsidianBlack,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                    )
                                }
                            }
                            GlassPill(
                                containerColor = Color.White.copy(alpha = 0.08f),
                                borderColor = Color.White.copy(alpha = 0.2f),
                                onClick = { viewModel.openSelectedMusicAppHome() }
                            ) {
                                Text(
                                    text = "Open ${musicChoice.provider.label}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = PlatinumText,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Floating Glassmorphic ChatGPT-Style Composer
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = horizPad, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(28.dp))
                        .background(GlassFillDark)
                        .border(1.dp, glassBorderBrush(0.18f), RoundedCornerShape(28.dp))
                        .padding(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { triggerMicAction() },
                        modifier = Modifier.size(44.dp)
                    ) {
                        Icon(
                            imageVector = if (isListening) Icons.Rounded.Stop else Icons.Rounded.Mic,
                            contentDescription = if (isListening) "Stop voice input" else "Start voice input",
                            tint = if (isListening) TitaniumWhite else SilverText,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    TextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        placeholder = {
                            Text(
                                text = "Message Levi…",
                                style = MaterialTheme.typography.bodyLarge,
                                color = SlateMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        maxLines = 4,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                if (inputText.isNotBlank() && processingState == AssistantProcessingState.IDLE) {
                                    val cmd = inputText
                                    inputText = ""
                                    viewModel.processUserCommand(cmd, fromVoice = false)
                                }
                            }
                        ),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            focusedTextColor = PlatinumText,
                            unfocusedTextColor = PlatinumText,
                            cursorColor = TitaniumWhite
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("command_input_field")
                    )

                    val canSend = inputText.isNotBlank() && processingState == AssistantProcessingState.IDLE
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(
                                if (canSend || processingState != AssistantProcessingState.IDLE) {
                                    TitaniumWhite
                                } else {
                                    Color.White.copy(alpha = 0.12f)
                                }
                            )
                            .clickable(enabled = canSend) {
                                val cmd = inputText
                                inputText = ""
                                viewModel.processUserCommand(cmd, fromVoice = false)
                            }
                            .testTag("send_command_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        if (processingState != AssistantProcessingState.IDLE) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = ObsidianBlack
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.ArrowUpward,
                                contentDescription = "Send command",
                                tint = if (canSend) ObsidianBlack else SlateMuted,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    val pendingFile = filePendingShare
    if (pendingFile != null) {
        AlertDialog(
            onDismissRequest = { filePendingShare = null },
            title = { Text("Send File to WhatsApp Chat") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "File: ${pendingFile.displayName} (${pendingFile.formattedSize})",
                        style = MaterialTheme.typography.labelMedium,
                        color = SilverText
                    )
                    OutlinedTextField(
                        value = shareRecipientInput,
                        onValueChange = { shareRecipientInput = it },
                        label = { Text("Contact name (Phone / Google Contacts)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = shareMessageInput,
                        onValueChange = { shareMessageInput = it },
                        label = { Text("Message text (optional)") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        filePendingShare = null
                        viewModel.sendFileViaWhatsApp(
                            file = pendingFile,
                            recipientQuery = shareRecipientInput.takeIf { it.isNotBlank() },
                            message = shareMessageInput.takeIf { it.isNotBlank() }
                        )
                    }
                ) {
                    Text("Send to WhatsApp")
                }
            },
            dismissButton = {
                TextButton(onClick = { filePendingShare = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun VoiceOrbGlassDeck(
    isListening: Boolean,
    liveStage: VoiceLiveStage,
    isSpeaking: Boolean,
    processingState: AssistantProcessingState,
    amplitude: Float,
    partialTranscript: String,
    voiceGuardStatus: VoiceGuardStatus,
    groundingOverride: GroundingMode?,
    isTranscribingAudio: Boolean,
    isVideoCallActive: Boolean,
    isCompactPhone: Boolean,
    horizPad: androidx.compose.ui.unit.Dp,
    onOrbClick: () -> Unit,
    onSetupVoiceId: () -> Unit,
    onTranscribeClick: () -> Unit,
    onVideoCallClick: () -> Unit,
    onToggleGrounding: (GroundingMode) -> Unit
) {
    val infinite = rememberInfiniteTransition(label = "orbPulse")
    val ambientPulse by infinite.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ambient"
    )
    val dynamicScale by animateFloatAsState(
        targetValue = if (isListening) 1f + (amplitude * 0.22f) else if (isSpeaking) ambientPulse else 1f,
        animationSpec = spring(stiffness = 380f),
        label = "orbScale"
    )

    val monoColorFilter = remember {
        ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
    }

    val orbContainerSize = if (isCompactPhone) 64.dp else 76.dp
    val orbCoreSize = if (isCompactPhone) 48.dp else 56.dp

    GlassCard(
        shape = RoundedCornerShape(22.dp),
        borderAlpha = if (isListening) 0.28f else 0.13f,
        contentPadding = PaddingValues(
            horizontal = if (isCompactPhone) 12.dp else 14.dp,
            vertical = if (isCompactPhone) 10.dp else 12.dp
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizPad, vertical = 2.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(orbContainerSize)
                    .clickable(onClick = onOrbClick)
                    .testTag("voice_orb_button"),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val ringColor = when {
                        isListening -> TitaniumWhite
                        isSpeaking -> Color(0xFFD4D4D8)
                        processingState != AssistantProcessingState.IDLE -> SilverText
                        else -> Color.White.copy(alpha = 0.32f)
                    }
                    drawCircle(
                        color = ringColor.copy(alpha = if (isListening) 0.22f else 0.08f),
                        radius = (size.minDimension / 2f) * dynamicScale.coerceAtMost(1.12f)
                    )
                    drawCircle(
                        color = ringColor,
                        radius = (size.minDimension / 2f) * 0.85f,
                        style = Stroke(width = if (isListening || isSpeaking) 3.5f else 1.8f)
                    )
                }

                Box(
                    modifier = Modifier
                        .size(orbCoreSize)
                        .scale(if (isListening) 1.03f else 1f)
                        .clip(CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(R.drawable.img_levi_orb),
                        contentDescription = stringResource(R.string.cd_levi_orb),
                        contentScale = ContentScale.Crop,
                        colorFilter = monoColorFilter,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.44f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isListening) Icons.Rounded.Stop else Icons.Rounded.Mic,
                            contentDescription = if (isListening) "Stop listening" else "Tap to speak",
                            tint = TitaniumWhite,
                            modifier = Modifier.size(if (isCompactPhone) 20.dp else 23.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.width(if (isCompactPhone) 10.dp else 14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when {
                        liveStage == VoiceLiveStage.VERIFYING_VOICE -> "Verifying Voice ID…"
                        isListening && liveStage == VoiceLiveStage.HEARING_SPEECH ->
                            "Hearing you… (auto-sends on pause)"
                        isListening -> "Listening… speak now"
                        processingState == AssistantProcessingState.THINKING -> "Thinking…"
                        processingState == AssistantProcessingState.STREAMING -> "Responding…"
                        isSpeaking -> "Speaking aloud…"
                        else -> "Tap orb to talk to Levi"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = TitaniumWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(Modifier.height(2.dp))

                Text(
                    text = when {
                        partialTranscript.isNotBlank() -> "\"$partialTranscript\""
                        isListening -> "Speak clearly — custom routines & apps ready"
                        voiceGuardStatus.guardEnabled && voiceGuardStatus.lastVerificationScore != null ->
                            "Voice ID active · Last match ${(voiceGuardStatus.lastVerificationScore * 100).toInt()}%"
                        else -> "Gemini 4 Hydrogen single-model voice & actions ready"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (partialTranscript.isNotBlank()) PlatinumText else SilverText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(Modifier.height(7.dp))

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlassPill(
                        containerColor = if (isTranscribingAudio) TitaniumWhite else Color.White.copy(alpha = 0.06f),
                        borderColor = Color.White.copy(alpha = 0.14f),
                        onClick = onTranscribeClick,
                        modifier = Modifier.testTag("transcribe_audio_pill")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.RecordVoiceOver,
                                contentDescription = null,
                                tint = if (isTranscribingAudio) ObsidianBlack else PlatinumText,
                                modifier = Modifier.size(11.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (isTranscribingAudio) "Transcribing…" else "Transcribe",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isTranscribingAudio) ObsidianBlack else PlatinumText,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    val searchOn = groundingOverride == GroundingMode.GOOGLE_SEARCH
                    GlassPill(
                        containerColor = if (searchOn) TitaniumWhite else Color.White.copy(alpha = 0.06f),
                        borderColor = if (searchOn) TitaniumWhite else Color.White.copy(alpha = 0.14f),
                        onClick = { onToggleGrounding(GroundingMode.GOOGLE_SEARCH) },
                        modifier = Modifier.testTag("search_grounding_pill")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Public,
                                contentDescription = null,
                                tint = if (searchOn) ObsidianBlack else PlatinumText,
                                modifier = Modifier.size(11.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Search",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (searchOn) ObsidianBlack else PlatinumText,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    val mapsOn = groundingOverride == GroundingMode.GOOGLE_MAPS
                    GlassPill(
                        containerColor = if (mapsOn) TitaniumWhite else Color.White.copy(alpha = 0.06f),
                        borderColor = if (mapsOn) TitaniumWhite else Color.White.copy(alpha = 0.14f),
                        onClick = { onToggleGrounding(GroundingMode.GOOGLE_MAPS) },
                        modifier = Modifier.testTag("maps_grounding_pill")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Place,
                                contentDescription = null,
                                tint = if (mapsOn) ObsidianBlack else PlatinumText,
                                modifier = Modifier.size(11.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Maps",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (mapsOn) ObsidianBlack else PlatinumText,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    GlassPill(
                        containerColor = if (isVideoCallActive) TitaniumWhite else Color.White.copy(alpha = 0.06f),
                        borderColor = if (isVideoCallActive) TitaniumWhite else Color.White.copy(alpha = 0.14f),
                        onClick = onVideoCallClick,
                        modifier = Modifier.testTag("video_call_ai_pill")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Videocam,
                                contentDescription = null,
                                tint = if (isVideoCallActive) ObsidianBlack else PlatinumText,
                                modifier = Modifier.size(11.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Video AI",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isVideoCallActive) ObsidianBlack else PlatinumText,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    if (!voiceGuardStatus.isEnrolled) {
                        GlassPill(
                            containerColor = Color.White.copy(alpha = 0.10f),
                            borderColor = Color.White.copy(alpha = 0.24f),
                            onClick = onSetupVoiceId,
                            modifier = Modifier.testTag("setup_voice_id_pill")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = TitaniumWhite,
                                    modifier = Modifier.size(11.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "Enroll Voice ID",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TitaniumWhite,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatGptEmptyState(
    horizPad: androidx.compose.ui.unit.Dp,
    onSampleClick: (String) -> Unit
) {
    val samples = listOf(
        "Good morning",
        "Open Instagram",
        "Read my recent WhatsApp messages",
        "Set a timer for 10 minutes"
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = horizPad, vertical = 12.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.08f))
                .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "L",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = TitaniumWhite
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = "What can I help with?",
            style = MaterialTheme.typography.headlineSmall,
            color = TitaniumWhite,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(16.dp))
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.widthIn(max = 460.dp)
        ) {
            samples.forEach { sample ->
                GlassCard(
                    shape = RoundedCornerShape(16.dp),
                    containerColor = Color.White.copy(alpha = 0.045f),
                    borderAlpha = 0.12f,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 11.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSampleClick(sample) }
                ) {
                    Text(
                        text = sample,
                        style = MaterialTheme.typography.bodyMedium,
                        color = PlatinumText
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChatGptMessageRow(
    message: AssistantMessage,
    grounding: GroundingBundle? = null,
    isStreaming: Boolean = false,
    onCopyClick: () -> Unit,
    onSpeakClick: () -> Unit
) {
    val context = LocalContext.current
    val isUser = AssistantRole.fromRaw(message.role) == AssistantRole.USER

    if (isUser) {
        // Right-aligned ChatGPT-style Glassmorphic User Pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Box(
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.10f),
                                Color.White.copy(alpha = 0.04f)
                            )
                        )
                    )
                    .background(GlassFillUserDark)
                    .border(1.dp, glassBorderBrush(0.18f), RoundedCornerShape(22.dp))
                    .padding(horizontal = 16.dp, vertical = 11.dp)
            ) {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = TitaniumWhite
                )
            }
        }
    } else {
        // Full-width ChatGPT Editorial Response Row with Monochrome Mark + Glass Action Chips
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top
        ) {
            Box(
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f))
                    .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = "Levi AI",
                    tint = TitaniumWhite,
                    modifier = Modifier.size(15.dp)
                )
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                if (!message.automationName.isNullOrBlank()) {
                    GlassPill(
                        containerColor = Color.White.copy(alpha = 0.07f),
                        borderColor = Color.White.copy(alpha = 0.16f),
                        modifier = Modifier.padding(bottom = 8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = null,
                                tint = TitaniumWhite,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = message.automationName,
                                style = MaterialTheme.typography.labelSmall,
                                color = PlatinumText
                            )
                        }
                    }
                }

                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = PlatinumText
                )

                if (grounding != null && grounding.webSources.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Sources",
                        style = MaterialTheme.typography.labelSmall,
                        color = SilverText
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        grounding.webSources.take(5).forEach { source ->
                            GlassPill(
                                containerColor = Color.White.copy(alpha = 0.06f),
                                borderColor = Color.White.copy(alpha = 0.16f),
                                onClick = {
                                    runCatching {
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(source.uri)).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        context.startActivity(intent)
                                    }
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Public,
                                        contentDescription = null,
                                        tint = SilverText,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = source.title.take(36),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = PlatinumText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                if (grounding != null && !grounding.searchWidgetHtml.isNullOrBlank()) {
                    var showSearchWidget by remember(grounding.searchWidgetHtml) { mutableStateOf(false) }
                    Spacer(Modifier.height(6.dp))
                    GlassPill(
                        containerColor = Color.White.copy(alpha = 0.05f),
                        borderColor = Color.White.copy(alpha = 0.12f),
                        onClick = { showSearchWidget = !showSearchWidget }
                    ) {
                        Text(
                            text = if (showSearchWidget) "Hide Search Suggestions" else "Google Search Suggestions",
                            style = MaterialTheme.typography.labelSmall,
                            color = SilverText,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                    if (showSearchWidget) {
                        Spacer(Modifier.height(6.dp))
                        AndroidView(
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                                    settings.javaScriptEnabled = false
                                    loadDataWithBaseURL(
                                        "https://www.google.com",
                                        grounding.searchWidgetHtml,
                                        "text/html",
                                        "UTF-8",
                                        null
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(72.dp)
                                .clip(RoundedCornerShape(12.dp))
                        )
                    }
                }

                if (grounding != null && grounding.mapsSources.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Google Maps",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = PlatinumText
                    )
                    Spacer(Modifier.height(6.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        grounding.mapsSources.take(5).forEach { place ->
                            GlassCard(
                                shape = RoundedCornerShape(12.dp),
                                containerColor = Color.White.copy(alpha = 0.05f),
                                borderAlpha = 0.14f,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        runCatching {
                                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(place.uri)).apply {
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            }
                                            context.startActivity(intent)
                                        }
                                    }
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
                                        Icon(
                                            imageVector = Icons.Rounded.Place,
                                            contentDescription = null,
                                            tint = TitaniumWhite,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = place.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = TitaniumWhite,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                        contentDescription = "Open in Google Maps",
                                        tint = SilverText,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                if (!message.actionSummary.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    GlassCard(
                        shape = RoundedCornerShape(12.dp),
                        containerColor = Color.White.copy(alpha = 0.04f),
                        borderAlpha = 0.12f,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = message.actionSummary,
                            style = MaterialTheme.typography.labelSmall,
                            color = SilverText
                        )
                    }
                }

                if (!isStreaming && message.text.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onCopyClick,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = "Copy reply",
                                tint = SlateMuted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        IconButton(
                            onClick = onSpeakClick,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = "Speak reply",
                                tint = SlateMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
