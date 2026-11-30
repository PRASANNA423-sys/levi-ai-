package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Medication
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ai.StudioAspectRatio
import com.example.ui.LeviViewModel
import com.example.ui.ProductAnalysisUiState
import com.example.ui.StudioMediaUiState
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassPill
import com.example.ui.components.adaptiveHorizontalPadding
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.PlatinumText
import com.example.ui.theme.SilverText
import com.example.ui.theme.SlateMuted
import com.example.ui.theme.TitaniumWhite
import com.example.voice.FoundPhoneFile
import com.example.voice.ProductCameraCaptureHelper
import com.example.voice.SystemAssistantHelper

@Composable
fun StudioScreen(
    viewModel: LeviViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    val isBlindActive by viewModel.isBlindAssistActive.collectAsStateWithLifecycle()
    val blindLatestTamil by viewModel.blindLatestTamil.collectAsStateWithLifecycle()
    val blindCameraFacing by viewModel.blindCameraFacing.collectAsStateWithLifecycle()
    val blindDualCamera by viewModel.isBlindDualCamera.collectAsStateWithLifecycle()
    val blindStatusNote by viewModel.blindStatusNote.collectAsStateWithLifecycle()

    val studioState by viewModel.studioState.collectAsStateWithLifecycle()
    val studioHistory by viewModel.studioHistory.collectAsStateWithLifecycle()
    val foundFiles by viewModel.foundPhoneFiles.collectAsStateWithLifecycle()
    val isSearchingFiles by viewModel.isSearchingFiles.collectAsStateWithLifecycle()
    val linkedFolderCount by viewModel.linkedFolderCount.collectAsStateWithLifecycle()
    val productState by viewModel.productAnalysisState.collectAsStateWithLifecycle()
    val dailyScheduleConfig by viewModel.dailyScheduleConfig.collectAsStateWithLifecycle()

    var destinationInput by remember { mutableStateOf("") }
    var selectedCamMode by remember(blindDualCamera, blindCameraFacing) {
        mutableStateOf(
            when {
                blindDualCamera -> 2
                blindCameraFacing == CameraSelector.LENS_FACING_FRONT -> 1
                else -> 0
            }
        )
    }

    var productHintInput by remember { mutableStateOf("") }
    var productTamilReply by remember(dailyScheduleConfig.tamilEnabled) {
        mutableStateOf(dailyScheduleConfig.tamilEnabled)
    }
    var pendingCaptureUri by remember { mutableStateOf<Uri?>(null) }
    var pendingCamAction by remember { mutableStateOf("live_scan") }

    var mediaPrompt by remember { mutableStateOf("") }
    var selectedAspectRatio by remember { mutableStateOf(StudioAspectRatio.SQUARE) }
    var referenceBitmap by remember { mutableStateOf<Bitmap?>(null) }

    var fileQuery by remember { mutableStateOf("") }
    var filePendingShare by remember { mutableStateOf<FoundPhoneFile?>(null) }
    var shareRecipientInput by remember { mutableStateOf("") }
    var shareMessageInput by remember { mutableStateOf("") }

    val cameraMicLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshNotificationAccess()
        if (SystemAssistantHelper.hasCameraPermission(context) &&
            SystemAssistantHelper.hasMicPermission(context)
        ) {
            val useFront = selectedCamMode == 1
            val dual = selectedCamMode == 2
            viewModel.setBlindDualCamera(dual)
            viewModel.startBlindAssist(destinationInput, useFrontCamera = useFront, dualCamera = dual)
        } else {
            viewModel.showBanner("Camera & Microphone permissions are required for Tamil Blind Guidance.")
        }
    }

    val takeProductPhotoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCaptureUri
        if (success && uri != null) {
            val bmp = ProductCameraCaptureHelper.decodeSampledBitmapFromUri(context, uri)
            if (bmp != null) {
                viewModel.analyzeProductWithBitmap(
                    bitmap = bmp,
                    queryHint = productHintInput,
                    inTamil = productTamilReply,
                    postToChat = false
                )
            } else {
                viewModel.showBanner("Could not read captured photo.")
            }
        }
    }

    val productCameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshNotificationAccess()
        if (granted) {
            if (pendingCamAction == "take_photo") {
                val uri = ProductCameraCaptureHelper.createTempProductPhotoUri(context)
                pendingCaptureUri = uri
                takeProductPhotoLauncher.launch(uri)
            } else {
                viewModel.analyzeProductWithLiveCamera(
                    queryHint = productHintInput,
                    inTamil = productTamilReply,
                    postToChat = false
                )
            }
        } else {
            viewModel.showBanner("Camera permission is needed to scan tablets and products.")
        }
    }

    val productGalleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val bmp = ProductCameraCaptureHelper.decodeSampledBitmapFromUri(context, uri)
            if (bmp != null) {
                viewModel.analyzeProductWithBitmap(
                    bitmap = bmp,
                    queryHint = productHintInput,
                    inTamil = productTamilReply,
                    postToChat = false
                )
            } else {
                viewModel.showBanner("Could not open selected image.")
            }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            runCatching {
                @Suppress("DEPRECATION")
                val bmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val src = ImageDecoder.createSource(context.contentResolver, uri)
                    ImageDecoder.decodeBitmap(src) { decoder, _, _ ->
                        decoder.isMutableRequired = true
                    }
                } else {
                    MediaStore.Images.Media.getBitmap(context.contentResolver, uri)
                }
                referenceBitmap = bmp
            }.onFailure {
                viewModel.showBanner("Could not load selected reference photo.")
            }
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.persistSearchFolder(treeUri)
            viewModel.searchPhoneFiles(fileQuery)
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
                text = "Levi Studio & Tools",
                style = MaterialTheme.typography.headlineMedium,
                color = TitaniumWhite
            )

            // 0. Tablet & Product Background AI Researcher
            GlassCard(
                shape = RoundedCornerShape(22.dp),
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("product_researcher_card")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(
                            imageVector = Icons.Rounded.Medication,
                            contentDescription = null,
                            tint = TitaniumWhite,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Tablet & Product AI Research",
                            style = MaterialTheme.typography.titleMedium,
                            color = TitaniumWhite
                        )
                    }
                    GlassPill(
                        containerColor = if (productTamilReply) TitaniumWhite else Color.White.copy(alpha = 0.06f),
                        borderColor = if (productTamilReply) TitaniumWhite else Color.White.copy(alpha = 0.14f),
                        onClick = { productTamilReply = !productTamilReply }
                    ) {
                        Text(
                            text = if (productTamilReply) "தமிழ் ON" else "EN / தமிழ்",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (productTamilReply) ObsidianBlack else PlatinumText,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                Text(
                    text = "Say \"Levi analysis the product\" or \"Search this tablet\" — or snap a photo / live camera view below to research its active ingredients & purpose online in the background.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SilverText
                )

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = productHintInput,
                        onValueChange = { productHintInput = it.take(120) },
                        label = { Text("Tablet or product name / question (optional)") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("product_hint_input")
                    )
                    Button(
                        onClick = {
                            viewModel.analyzeProductWithBitmap(
                                bitmap = null,
                                queryHint = productHintInput,
                                inTamil = productTamilReply,
                                postToChat = false
                            )
                        },
                        enabled = productHintInput.isNotBlank() && productState !is ProductAnalysisUiState.Working,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TitaniumWhite,
                            contentColor = ObsidianBlack
                        ),
                        modifier = Modifier
                            .height(54.dp)
                            .testTag("product_text_research_button")
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = "Research tablet name")
                    }
                }

                Spacer(Modifier.height(10.dp))

                val isResearching = productState is ProductAnalysisUiState.Working
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            if (SystemAssistantHelper.hasCameraPermission(context)) {
                                viewModel.analyzeProductWithLiveCamera(
                                    queryHint = productHintInput,
                                    inTamil = productTamilReply,
                                    postToChat = false
                                )
                            } else {
                                pendingCamAction = "live_scan"
                                productCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            }
                        },
                        enabled = !isResearching,
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TitaniumWhite,
                            contentColor = ObsidianBlack
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("product_live_scan_button")
                    ) {
                        Icon(Icons.Rounded.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Live Camera Scan", fontWeight = FontWeight.SemiBold)
                    }

                    OutlinedButton(
                        onClick = {
                            if (SystemAssistantHelper.hasCameraPermission(context)) {
                                val uri = ProductCameraCaptureHelper.createTempProductPhotoUri(context)
                                pendingCaptureUri = uri
                                takeProductPhotoLauncher.launch(uri)
                            } else {
                                pendingCamAction = "take_photo"
                                productCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            }
                        },
                        enabled = !isResearching,
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TitaniumWhite),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("product_take_photo_button")
                    ) {
                        Icon(Icons.Rounded.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Take Photo")
                    }

                    OutlinedButton(
                        onClick = {
                            productGalleryLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        enabled = !isResearching,
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TitaniumWhite),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("product_gallery_button")
                    ) {
                        Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Pick Photo")
                    }
                }

                when (val ps = productState) {
                    is ProductAnalysisUiState.Working -> {
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = TitaniumWhite
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = ps.stage,
                                style = MaterialTheme.typography.bodyMedium,
                                color = PlatinumText
                            )
                        }
                    }

                    is ProductAnalysisUiState.Error -> {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = ps.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    is ProductAnalysisUiState.Ready -> {
                        Spacer(Modifier.height(12.dp))
                        GlassCard(
                            containerColor = Color.White.copy(alpha = 0.06f),
                            borderAlpha = 0.16f,
                            shape = RoundedCornerShape(16.dp),
                            contentPadding = PaddingValues(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                if (ps.previewBitmap != null) {
                                    Image(
                                        bitmap = ps.previewBitmap.asImageBitmap(),
                                        contentDescription = "Scanned tablet or product",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(64.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (ps.inTamil) "Research Result (தமிழ்)" else "Product & Tablet Purpose",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = TitaniumWhite
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = ps.summary,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = PlatinumText
                                    )
                                }
                            }

                            if (ps.grounding.webSources.isNotEmpty()) {
                                Spacer(Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    ps.grounding.webSources.take(4).forEach { src ->
                                        GlassPill(
                                            containerColor = Color.White.copy(alpha = 0.08f),
                                            onClick = {
                                                runCatching {
                                                    context.startActivity(
                                                        Intent(Intent.ACTION_VIEW, Uri.parse(src.uri))
                                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    )
                                                }
                                            }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Public,
                                                    contentDescription = null,
                                                    tint = TitaniumWhite,
                                                    modifier = Modifier.size(12.dp)
                                                )
                                                Spacer(Modifier.width(5.dp))
                                                Text(
                                                    text = src.domain,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = PlatinumText,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(
                                    onClick = {
                                        viewModel.voiceEngine.speak(ps.summary, useTamil = ps.inTamil)
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                        contentDescription = null,
                                        tint = TitaniumWhite,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text("Speak", color = TitaniumWhite)
                                }
                                TextButton(onClick = { viewModel.clearProductAnalysis() }) {
                                    Text("Clear", color = SilverText)
                                }
                            }
                        }
                    }

                    ProductAnalysisUiState.Idle -> Unit
                }
            }

            // 1. Blind & Low-Vision Tamil Live Guidance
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
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(
                            imageVector = Icons.Rounded.Visibility,
                            contentDescription = null,
                            tint = TitaniumWhite,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Gemini Video Call & Blind Assist",
                            style = MaterialTheme.typography.titleMedium,
                            color = TitaniumWhite
                        )
                    }
                    GlassPill(
                        containerColor = if (isBlindActive) TitaniumWhite else Color.White.copy(alpha = 0.06f)
                    ) {
                        Text(
                            text = if (isBlindActive) "LIVE" else "READY",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isBlindActive) ObsidianBlack else SilverText,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                Text(
                    text = "Live Gemini 4 Hydrogen video call assistant — turns on the camera, identifies items & obstacles, gives spoken path instructions (வலது, இடது, நேரா) in simple Tamil or English, and can be minimized to audio-only anytime. Say \"Stop\" to end.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SilverText
                )

                Spacer(Modifier.height(12.dp))

                OutlinedTextField(
                    value = destinationInput,
                    onValueChange = {
                        destinationInput = it.take(60)
                        if (isBlindActive) {
                            viewModel.updateBlindAssistDestination(destinationInput)
                        }
                    },
                    label = { Text("Destination (optional, e.g. kitchen, main door)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("blind_destination_input")
                )

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val modes = listOf("Rear Camera", "Front Camera", "Dual (Front + Rear)")
                    modes.forEachIndexed { idx, label ->
                        val active = selectedCamMode == idx
                        GlassPill(
                            containerColor = if (active) TitaniumWhite else Color.White.copy(alpha = 0.06f),
                            borderColor = if (active) TitaniumWhite else Color.White.copy(alpha = 0.14f),
                            onClick = {
                                selectedCamMode = idx
                                val dual = idx == 2
                                viewModel.setBlindDualCamera(dual)
                                if (isBlindActive && !dual) {
                                    viewModel.switchBlindAssistCamera(useFront = idx == 1)
                                }
                            }
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (active) ObsidianBlack else PlatinumText,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            if (isBlindActive) {
                                viewModel.stopBlindAssist()
                            } else if (!SystemAssistantHelper.hasCameraPermission(context) ||
                                !SystemAssistantHelper.hasMicPermission(context)
                            ) {
                                cameraMicLauncher.launch(
                                    arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
                                )
                            } else {
                                val useFront = selectedCamMode == 1
                                val dual = selectedCamMode == 2
                                viewModel.setBlindDualCamera(dual)
                                viewModel.startBlindAssist(
                                    destination = destinationInput,
                                    useFrontCamera = useFront,
                                    dualCamera = dual,
                                    openVideoCallUi = true
                                )
                            }
                        },
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isBlindActive) MaterialTheme.colorScheme.error else TitaniumWhite,
                            contentColor = if (isBlindActive) Color.White else ObsidianBlack
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("studio_blind_assist_button")
                    ) {
                        Icon(
                            imageVector = if (isBlindActive) Icons.Rounded.Stop else Icons.Rounded.Visibility,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (isBlindActive) "Stop Guidance" else "Start Video Call AI",
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    if (isBlindActive) {
                        Button(
                            onClick = { viewModel.openBlindVideoCall() },
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = TitaniumWhite,
                                contentColor = ObsidianBlack
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("studio_open_video_call_button")
                        ) {
                            Text(
                                text = "Open Call",
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = isBlindActive || blindLatestTamil.isNotBlank()) {
                    Column(modifier = Modifier.padding(top = 12.dp)) {
                        GlassCard(
                            containerColor = Color.White.copy(alpha = 0.06f),
                            borderAlpha = 0.16f,
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = blindStatusNote,
                                style = MaterialTheme.typography.labelSmall,
                                color = SilverText
                            )
                            if (blindLatestTamil.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = blindLatestTamil,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = TitaniumWhite
                                )
                            }
                        }
                    }
                }
            }

            // 2. AI Image & Video Studio
            GlassCard(
                shape = RoundedCornerShape(22.dp),
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = TitaniumWhite,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "AI Image & Video Studio",
                        style = MaterialTheme.typography.titleMedium,
                        color = TitaniumWhite
                    )
                }

                Spacer(Modifier.height(8.dp))

                Text(
                    text = "Create high-resolution AI images with Gemini 4 Hydrogen, edit reference photos, or generate 3-scene AI MP4 videos ready to share on WhatsApp.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SilverText
                )

                Spacer(Modifier.height(12.dp))

                OutlinedTextField(
                    value = mediaPrompt,
                    onValueChange = { mediaPrompt = it },
                    label = { Text("Describe the image or video…") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("studio_prompt_input")
                )

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StudioAspectRatio.entries.forEach { ratio ->
                        val active = selectedAspectRatio == ratio
                        GlassPill(
                            containerColor = if (active) TitaniumWhite else Color.White.copy(alpha = 0.06f),
                            borderColor = if (active) TitaniumWhite else Color.White.copy(alpha = 0.14f),
                            onClick = { selectedAspectRatio = ratio }
                        ) {
                            Text(
                                text = ratio.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (active) ObsidianBlack else PlatinumText,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }

                    GlassPill(
                        containerColor = if (referenceBitmap != null) TitaniumWhite else Color.White.copy(alpha = 0.06f),
                        borderColor = Color.White.copy(alpha = 0.16f),
                        onClick = {
                            if (referenceBitmap != null) {
                                referenceBitmap = null
                            } else {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            }
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (referenceBitmap != null) Icons.Rounded.Close else Icons.Rounded.PhotoLibrary,
                                contentDescription = null,
                                tint = if (referenceBitmap != null) ObsidianBlack else PlatinumText,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = if (referenceBitmap != null) "Clear Ref Photo" else "Ref Photo",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (referenceBitmap != null) ObsidianBlack else PlatinumText
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                val isGenerating = studioState is StudioMediaUiState.Generating
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            viewModel.generateStudioImage(
                                prompt = mediaPrompt,
                                aspectRatio = selectedAspectRatio,
                                referenceBitmap = referenceBitmap
                            )
                        },
                        enabled = mediaPrompt.isNotBlank() && !isGenerating,
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TitaniumWhite,
                            contentColor = ObsidianBlack
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("generate_image_button")
                    ) {
                        Icon(Icons.Rounded.Image, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Create Image", fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }

                    OutlinedButton(
                        onClick = {
                            viewModel.generateStudioVideo(
                                prompt = mediaPrompt,
                                aspectRatio = selectedAspectRatio
                            )
                        },
                        enabled = mediaPrompt.isNotBlank() && !isGenerating,
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TitaniumWhite),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("generate_video_button")
                    ) {
                        Icon(Icons.Rounded.MovieCreation, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Create Video", maxLines = 1)
                    }
                }

                when (val s = studioState) {
                    is StudioMediaUiState.Generating -> {
                        Spacer(Modifier.height(14.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = TitaniumWhite
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = s.progressMessage,
                                style = MaterialTheme.typography.bodyMedium,
                                color = PlatinumText
                            )
                        }
                    }

                    is StudioMediaUiState.Error -> {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = s.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    is StudioMediaUiState.Ready -> {
                        val media = s.media
                        Spacer(Modifier.height(14.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(if (media.isVideo) 16f / 9f else 1f)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.Black),
                            contentAlignment = Alignment.Center
                        ) {
                            if (media.isVideo) {
                                AndroidView(
                                    factory = { ctx ->
                                        VideoView(ctx).apply {
                                            val mc = MediaController(ctx)
                                            mc.setAnchorView(this)
                                            setMediaController(mc)
                                            setVideoURI(media.contentUri)
                                            setOnPreparedListener { mp ->
                                                mp.isLooping = true
                                                start()
                                            }
                                        }
                                    },
                                    update = { vv ->
                                        vv.setVideoURI(media.contentUri)
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else if (media.previewBitmap != null) {
                                Image(
                                    bitmap = media.previewBitmap.asImageBitmap(),
                                    contentDescription = media.prompt,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        val asPhoneFile = FoundPhoneFile(
                            uri = media.contentUri,
                            displayName = media.file.name,
                            mimeType = media.mimeType,
                            sizeBytes = media.file.length(),
                            sourceLabel = "Levi Studio"
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { viewModel.openPhoneFile(asPhoneFile) },
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = TitaniumWhite),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(46.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Open")
                            }
                            Button(
                                onClick = {
                                    filePendingShare = asPhoneFile
                                    shareRecipientInput = ""
                                    shareMessageInput = media.prompt
                                },
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = TitaniumWhite,
                                    contentColor = ObsidianBlack
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(46.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("WhatsApp", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    StudioMediaUiState.Idle -> Unit
                }

                if (studioHistory.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Created Media (${studioHistory.size})",
                        style = MaterialTheme.typography.labelMedium,
                        color = SilverText
                    )
                }
            }

            // 3. Phone File & Doc Finder (SAF + Studio)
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
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            tint = TitaniumWhite,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Phone File & Doc Finder",
                            style = MaterialTheme.typography.titleMedium,
                            color = TitaniumWhite
                        )
                    }
                    GlassPill(
                        containerColor = if (linkedFolderCount > 0) TitaniumWhite else Color.White.copy(alpha = 0.06f)
                    ) {
                        Text(
                            text = if (linkedFolderCount > 0) "$linkedFolderCount FOLDER(S)" else "NO FOLDER",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (linkedFolderCount > 0) ObsidianBlack else SilverText,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                Text(
                    text = "Link Downloads or Documents once, then search PDFs, docs, images, or Studio videos by name or voice and send them + text directly to any WhatsApp chat.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SilverText
                )

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { folderPickerLauncher.launch(null) },
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TitaniumWhite),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                            .testTag("link_phone_folder_button")
                    ) {
                        Text(if (linkedFolderCount > 0) "Add Another Folder" else "Link Phone Folder")
                    }
                    if (linkedFolderCount > 0) {
                        TextButton(
                            onClick = { viewModel.clearSearchFolders() },
                            modifier = Modifier.height(46.dp)
                        ) {
                            Text("Clear", color = SilverText)
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = fileQuery,
                        onValueChange = { fileQuery = it },
                        label = { Text("File name or type (e.g. resume, pdf)") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("file_search_input")
                    )
                    Button(
                        onClick = { viewModel.searchPhoneFiles(fileQuery) },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TitaniumWhite,
                            contentColor = ObsidianBlack
                        ),
                        modifier = Modifier
                            .height(54.dp)
                            .testTag("file_search_button")
                    ) {
                        if (isSearchingFiles) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = ObsidianBlack
                            )
                        } else {
                            Icon(Icons.Rounded.Search, contentDescription = "Search files")
                        }
                    }
                }

                if (foundFiles.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    foundFiles.forEachIndexed { idx, file ->
                        if (idx > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 8.dp),
                                color = Color.White.copy(alpha = 0.08f)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Description,
                                contentDescription = null,
                                tint = TitaniumWhite,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = file.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = PlatinumText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${file.sourceLabel} • ${file.formattedSize}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SlateMuted
                                )
                            }
                            IconButton(
                                onClick = { viewModel.openPhoneFile(file) },
                                modifier = Modifier.size(44.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                    contentDescription = "Open ${file.displayName}",
                                    tint = SilverText,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = {
                                    filePendingShare = file
                                    shareRecipientInput = ""
                                    shareMessageInput = ""
                                },
                                modifier = Modifier.size(44.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Send,
                                    contentDescription = "Send ${file.displayName} on WhatsApp",
                                    tint = TitaniumWhite,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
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
