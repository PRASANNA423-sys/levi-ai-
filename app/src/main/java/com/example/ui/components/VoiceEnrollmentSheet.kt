package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.ui.VoiceEnrollmentUiState
import com.example.ui.theme.GraphiteElevated
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.PlatinumText
import com.example.ui.theme.SilverText
import com.example.ui.theme.SlateMuted
import com.example.ui.theme.TitaniumWhite

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceEnrollmentSheet(
    uiState: VoiceEnrollmentUiState,
    amplitude: Float,
    progress: Float,
    ownerName: String,
    wakePhrase: String,
    onRecordStep: () -> Unit,
    onStopEarly: () -> Unit,
    onTestMatch: () -> Unit,
    onDismiss: () -> Unit
) {
    if (!uiState.isOpen) return

    val context = LocalContext.current
    var micDenied by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            micDenied = false
            onRecordStep()
        } else {
            micDenied = true
        }
    }

    fun startRecordingWithPermission() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            micDenied = false
            onRecordStep()
        } else {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val phrases = remember(wakePhrase) {
        val cleanWake = wakePhrase.trim().ifBlank { "Hey Levi" }
        listOf(
            "\"$cleanWake, open my daily briefing\"",
            "\"$cleanWake, check my family hub and reminders\"",
            "\"$cleanWake, read my latest messages\""
        )
    }

    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { !uiState.isRecording && !uiState.isTestingMatch }
    )
    val smoothAmp by animateFloatAsState(
        targetValue = if (uiState.isRecording || uiState.isTestingMatch) amplitude else 0f,
        animationSpec = spring(stiffness = 320f),
        label = "enrollAmp"
    )

    ModalBottomSheet(
        onDismissRequest = { if (!uiState.isRecording && !uiState.isTestingMatch) onDismiss() },
        sheetState = sheetState,
        containerColor = GraphiteElevated
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            GlassPill(
                containerColor = Color.White.copy(alpha = 0.07f),
                borderColor = Color.White.copy(alpha = 0.16f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = TitaniumWhite,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Bound to $ownerName",
                        style = MaterialTheme.typography.labelSmall,
                        color = PlatinumText
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            Text(
                text = if (uiState.isCompleted) "Vocal Fingerprint Active" else "Set Up Voice ID",
                style = MaterialTheme.typography.headlineSmall,
                color = TitaniumWhite,
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.height(6.dp))

            Text(
                text = if (uiState.isCompleted) {
                    "Only your enrolled voice can trigger Levi AI voice commands while Voice Guard is active."
                } else {
                    "Tap the button and read each phrase naturally. Levi stops automatically when you finish speaking."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = SilverText,
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.height(18.dp))

            // 3-segment monochrome step bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                repeat(uiState.totalSteps) { index ->
                    val filled = uiState.isCompleted || index < uiState.currentStep
                    val active = !uiState.isCompleted && index == uiState.currentStep
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(4.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                when {
                                    filled -> TitaniumWhite
                                    active -> Color.White.copy(alpha = 0.35f)
                                    else -> Color.White.copy(alpha = 0.10f)
                                }
                            )
                    )
                }
            }

            Spacer(Modifier.height(22.dp))

            // Reactive Monochrome Enrollment Ring
            Box(
                modifier = Modifier.size(116.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val baseRadius = size.minDimension / 2f
                    val ringScale = 0.72f + (smoothAmp * 0.26f)
                    drawCircle(
                        color = Color.White.copy(
                            alpha = if (uiState.isRecording || uiState.isTestingMatch) 0.18f else 0.06f
                        ),
                        radius = baseRadius * ringScale
                    )
                    drawCircle(
                        color = if (uiState.isRecording || uiState.isTestingMatch || uiState.isCompleted) {
                            TitaniumWhite
                        } else {
                            Color.White.copy(alpha = 0.32f)
                        },
                        radius = baseRadius * 0.72f,
                        style = Stroke(
                            width = if (uiState.isRecording || uiState.isTestingMatch) 3.5f else 1.8f
                        )
                    )
                }

                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .clip(CircleShape)
                        .background(
                            if (uiState.isCompleted && !uiState.isTestingMatch) {
                                TitaniumWhite
                            } else {
                                Color.White.copy(alpha = 0.08f)
                            }
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = when {
                            uiState.isRecording || uiState.isTestingMatch -> Icons.Rounded.GraphicEq
                            uiState.isCompleted -> Icons.Rounded.Check
                            else -> Icons.Rounded.Mic
                        },
                        contentDescription = null,
                        tint = if (uiState.isCompleted && !uiState.isTestingMatch) ObsidianBlack else TitaniumWhite,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            AnimatedVisibility(visible = uiState.isRecording || uiState.isTestingMatch) {
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    color = TitaniumWhite,
                    trackColor = Color.White.copy(alpha = 0.12f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(999.dp))
                )
            }

            Spacer(Modifier.height(16.dp))

            if (!uiState.isCompleted) {
                val promptPhrase = phrases.getOrElse(uiState.currentStep) { phrases.last() }
                GlassCard(
                    shape = RoundedCornerShape(18.dp),
                    borderAlpha = 0.16f,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "PHRASE ${uiState.currentStep + 1} OF ${uiState.totalSteps}",
                        style = MaterialTheme.typography.labelSmall,
                        color = SlateMuted
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = promptPhrase,
                        style = MaterialTheme.typography.titleMedium,
                        color = TitaniumWhite
                    )
                }
            } else if (!uiState.testResultMessage.isNullOrBlank()) {
                GlassCard(
                    shape = RoundedCornerShape(16.dp),
                    borderAlpha = 0.22f,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = uiState.testResultMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TitaniumWhite,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            val errorMsg = when {
                micDenied -> "Microphone permission is required to record your vocal fingerprint."
                !uiState.stepError.isNullOrBlank() -> uiState.stepError
                else -> null
            }

            AnimatedVisibility(visible = errorMsg != null) {
                Text(
                    text = errorMsg.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 12.dp)
                )
            }

            Spacer(Modifier.height(20.dp))

            if (uiState.isCompleted) {
                OutlinedButton(
                    onClick = onTestMatch,
                    enabled = !uiState.isTestingMatch,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TitaniumWhite),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("test_voice_match_button")
                ) {
                    if (uiState.isTestingMatch) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = TitaniumWhite
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Speak a phrase to test…")
                    } else {
                        Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Test Voice ID Match")
                    }
                }

                Spacer(Modifier.height(10.dp))

                Button(
                    onClick = onDismiss,
                    enabled = !uiState.isTestingMatch,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TitaniumWhite,
                        contentColor = ObsidianBlack
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("finish_voice_enrollment_button")
                ) {
                    Text("Done", fontWeight = FontWeight.SemiBold)
                }
            } else if (uiState.isRecording) {
                Button(
                    onClick = onStopEarly,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White.copy(alpha = 0.16f),
                        contentColor = TitaniumWhite
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("stop_voice_step_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Stop,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Listening… Tap when finished", fontWeight = FontWeight.Medium)
                }
            } else {
                Button(
                    onClick = { startRecordingWithPermission() },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TitaniumWhite,
                        contentColor = ObsidianBlack
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("record_voice_step_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Mic,
                        contentDescription = null,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (uiState.currentStep == 0) "Tap & Speak Phrase" else "Record Next Phrase",
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Spacer(Modifier.height(6.dp))

                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("Cancel", color = SilverText)
                }
            }
        }
    }
}
