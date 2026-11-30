package com.example.ui.components

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.camera.core.CameraSelector
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.PlatinumText
import com.example.ui.theme.SilverText
import com.example.ui.theme.TitaniumWhite
import com.example.voice.BlindAssistLanguageMode
import com.example.voice.BlindCallTurn

@Composable
fun BlindVideoCallOverlay(
    visible: Boolean,
    previewBitmap: Bitmap?,
    tamilInstruction: String,
    englishInstruction: String,
    seenItems: List<String>,
    navigationCue: String,
    isHazardWarning: Boolean,
    statusNote: String,
    cameraFacing: Int,
    dualCameraActive: Boolean,
    languageMode: BlindAssistLanguageMode,
    isAnalyzingQuestion: Boolean,
    isRecordingQuestion: Boolean,
    callHistory: List<BlindCallTurn>,
    onAskVoiceClick: () -> Unit,
    onAskTextSubmit: (String) -> Unit,
    onScanNowClick: () -> Unit,
    onFlipCameraClick: () -> Unit,
    onToggleDualClick: () -> Unit,
    onLanguageSelected: (BlindAssistLanguageMode) -> Unit,
    onMinimizeClick: () -> Unit,
    onEndCallClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var typedQuestion by remember { mutableStateOf("") }

    BackHandler(enabled = visible) {
        onMinimizeClick()
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianBlack)
                .testTag("blind_video_call_overlay")
        ) {
            // Live Camera Viewport
            if (previewBitmap != null) {
                Image(
                    bitmap = remember(previewBitmap) { previewBitmap.asImageBitmap() },
                    contentDescription = "Live camera assistant view",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            color = TitaniumWhite,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(38.dp)
                        )
                        Text(
                            text = "Connecting live camera…",
                            style = MaterialTheme.typography.titleMedium,
                            color = TitaniumWhite
                        )
                        Text(
                            text = statusNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = SilverText
                        )
                    }
                }
            }

            // Top & Bottom Scrim Gradients for sharp caption legibility
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(170.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.82f), Color.Transparent)
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(420.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.90f))
                        )
                    )
            )

            // Top Video Call HUD
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .align(Alignment.TopCenter),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        GlassPill(
                            containerColor = Color(0xCC0E1117),
                            borderColor = if (isHazardWarning) Color(0xFFEF4444) else Color(0xFF10B981)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(if (isHazardWarning) Color(0xFFEF4444) else Color(0xFF10B981))
                                )
                                Text(
                                    text = "LIVE · GEMINI 4",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TitaniumWhite,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }

                        GlassPill(
                            containerColor = if (isHazardWarning) Color(0xD9991B1B) else Color(0xB316181F),
                            borderColor = if (isHazardWarning) Color(0xFFFCA5A5) else Color.White.copy(alpha = 0.22f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (isHazardWarning) {
                                    Icon(
                                        imageVector = Icons.Rounded.Warning,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                                Text(
                                    text = navigationCue,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TitaniumWhite,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = onMinimizeClick,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color(0xB316181F))
                            .testTag("video_call_minimize_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Minimize to background audio guidance",
                            tint = TitaniumWhite
                        )
                    }
                }

                // Language & Camera Mode Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BlindAssistLanguageMode.entries.forEach { mode ->
                        val selected = languageMode == mode
                        GlassPill(
                            containerColor = if (selected) TitaniumWhite else Color(0xA616181F),
                            borderColor = if (selected) TitaniumWhite else Color.White.copy(alpha = 0.20f),
                            onClick = { onLanguageSelected(mode) },
                            modifier = Modifier.testTag("video_call_lang_${mode.name.lowercase()}")
                        ) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) ObsidianBlack else TitaniumWhite,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }

                    GlassPill(
                        containerColor = if (dualCameraActive) TitaniumWhite else Color(0xA616181F),
                        borderColor = if (dualCameraActive) TitaniumWhite else Color.White.copy(alpha = 0.20f),
                        onClick = onToggleDualClick,
                        modifier = Modifier.testTag("video_call_dual_pill")
                    ) {
                        Text(
                            text = when {
                                dualCameraActive -> "Dual Cam ON"
                                cameraFacing == CameraSelector.LENS_FACING_FRONT -> "Front Cam"
                                else -> "Rear Cam"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (dualCameraActive) ObsidianBlack else TitaniumWhite,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            // Bottom Intelligence & Call Controls HUD
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 660.dp)
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Seen Items Chips
                if (seenItems.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        seenItems.forEach { itemLabel ->
                            GlassPill(
                                containerColor = Color(0xBF181B22),
                                borderColor = Color.White.copy(alpha = 0.25f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Visibility,
                                        contentDescription = null,
                                        tint = TitaniumWhite,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = itemLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TitaniumWhite,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                // Live Gemini Vision Subtitle & Q&A Card
                GlassCard(
                    containerColor = Color(0xD9101218),
                    borderAlpha = if (isHazardWarning) 0.45f else 0.22f,
                    shape = RoundedCornerShape(20.dp),
                    contentPadding = PaddingValues(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val lastTurn = callHistory.lastOrNull()
                    if (lastTurn?.question != null) {
                        Text(
                            text = "You: ${lastTurn.question}",
                            style = MaterialTheme.typography.labelMedium,
                            color = SilverText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                    }

                    val primaryLine = when (languageMode) {
                        BlindAssistLanguageMode.ENGLISH -> englishInstruction.ifBlank { tamilInstruction }
                        BlindAssistLanguageMode.TAMIL -> tamilInstruction.ifBlank { englishInstruction }
                        BlindAssistLanguageMode.AUTO -> tamilInstruction.ifBlank { englishInstruction }
                    }
                    val secondaryLine = when (languageMode) {
                        BlindAssistLanguageMode.ENGLISH -> tamilInstruction.takeIf { it.isNotBlank() && it != primaryLine }
                        else -> englishInstruction.takeIf { it.isNotBlank() && it != primaryLine }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (isAnalyzingQuestion) {
                            CircularProgressIndicator(
                                color = TitaniumWhite,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Text(
                            text = primaryLine.ifBlank { "Looking through camera — point at any item or pathway…" },
                            style = MaterialTheme.typography.bodyLarge,
                            color = TitaniumWhite,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (!secondaryLine.isNullOrBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = secondaryLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = PlatinumText
                        )
                    }

                    Spacer(Modifier.height(10.dp))

                    // Quick Ask Box inside Video Call
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(999.dp))
                            .padding(start = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextField(
                            value = typedQuestion,
                            onValueChange = { typedQuestion = it },
                            placeholder = {
                                Text(
                                    text = "Ask about what you see…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SilverText
                                )
                            },
                            singleLine = true,
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedTextColor = TitaniumWhite,
                                unfocusedTextColor = TitaniumWhite,
                                cursorColor = TitaniumWhite,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent
                            ),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    if (typedQuestion.isNotBlank()) {
                                        onAskTextSubmit(typedQuestion)
                                        typedQuestion = ""
                                    }
                                }
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("video_call_question_input")
                        )

                        IconButton(
                            onClick = {
                                if (typedQuestion.isNotBlank()) {
                                    onAskTextSubmit(typedQuestion)
                                    typedQuestion = ""
                                } else {
                                    onScanNowClick()
                                }
                            },
                            modifier = Modifier.size(44.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = "Ask Gemini Vision",
                                tint = TitaniumWhite,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                // Bottom Call Action Bar (>=48dp accessible touch targets)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(Color(0xCC1E222D))
                                .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape)
                                .clickable(onClick = onFlipCameraClick)
                                .testTag("video_call_flip_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Cameraswitch,
                                contentDescription = "Switch front or rear camera",
                                tint = TitaniumWhite,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text("Flip", style = MaterialTheme.typography.labelSmall, color = PlatinumText)
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(Color(0xCC1E222D))
                                .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape)
                                .clickable(onClick = onScanNowClick)
                                .testTag("video_call_scan_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CenterFocusStrong,
                                contentDescription = "Identify what camera sees now",
                                tint = TitaniumWhite,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text("Look Now", style = MaterialTheme.typography.labelSmall, color = PlatinumText)
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(60.dp)
                                .clip(CircleShape)
                                .background(if (isRecordingQuestion) TitaniumWhite else Color(0xE62563EB))
                                .border(2.dp, Color.White.copy(alpha = 0.4f), CircleShape)
                                .clickable(onClick = onAskVoiceClick)
                                .testTag("video_call_mic_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isRecordingQuestion) Icons.Rounded.Stop else Icons.Rounded.Mic,
                                contentDescription = if (isRecordingQuestion) "Send voice question" else "Ask voice question about camera view",
                                tint = if (isRecordingQuestion) ObsidianBlack else TitaniumWhite,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (isRecordingQuestion) "Listening…" else "Ask Voice",
                            style = MaterialTheme.typography.labelSmall,
                            color = TitaniumWhite
                        )
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFE11D48))
                                .clickable(onClick = onEndCallClick)
                                .testTag("video_call_end_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CallEnd,
                                contentDescription = "End live camera assistant",
                                tint = Color.White,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text("End", style = MaterialTheme.typography.labelSmall, color = PlatinumText)
                    }
                }
            }
        }
    }
}
