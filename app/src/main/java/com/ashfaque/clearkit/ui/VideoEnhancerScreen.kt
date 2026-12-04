package com.ashfaque.clearkit.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ashfaque.clearkit.R
import com.ashfaque.clearkit.model.EnhancementMode
import com.ashfaque.clearkit.model.EnhancementResult
import com.ashfaque.clearkit.model.MainUiState
import com.ashfaque.clearkit.model.OutputDimensions
import com.ashfaque.clearkit.model.ProcessingProgress
import com.ashfaque.clearkit.model.ProcessingStage
import com.ashfaque.clearkit.model.VideoMetadata
import com.ashfaque.clearkit.ui.components.OriginalVideoPreviewPlayer
import com.ashfaque.clearkit.ui.components.SynchronizedVideoComparison
import com.ashfaque.clearkit.ui.theme.AmberFourK
import com.ashfaque.clearkit.ui.theme.CyanMaster
import com.ashfaque.clearkit.ui.theme.CyanMasterContainer
import com.ashfaque.clearkit.ui.theme.MutedSteel
import com.ashfaque.clearkit.ui.theme.QualityButtonBorderIdle
import com.ashfaque.clearkit.ui.theme.QualityButtonForeground
import com.ashfaque.clearkit.ui.theme.QualityButtonSurface
import com.ashfaque.clearkit.ui.theme.QualityGlowCyan
import com.ashfaque.clearkit.ui.theme.QualityGlowMid
import com.ashfaque.clearkit.ui.theme.QualityGlowPurple
import com.ashfaque.clearkit.ui.theme.StatusError
import com.ashfaque.clearkit.ui.theme.StatusSuccess
import com.ashfaque.clearkit.ui.theme.StudioBorder
import com.ashfaque.clearkit.ui.theme.StudioObsidian
import com.ashfaque.clearkit.ui.theme.StudioSlate
import com.ashfaque.clearkit.ui.theme.StudioSurfaceElevated
import com.ashfaque.clearkit.ui.theme.SubtleSteel

@Composable
fun VideoEnhancerScreen(
    uiState: MainUiState,
    onRequestExit: () -> Unit = {},
    onVideoSelected: (Uri) -> Unit,
    onSelectMode: (EnhancementMode) -> Unit,
    onStartEnhancement: () -> Unit,
    onSaveToGallery: () -> Unit,
    onExportAs: () -> Unit,
    onCancelEnhancement: () -> Unit,
    onDismissError: () -> Unit
) {
    // Zero-permission Photo Picker for video selection (Google Play compliant)
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        uri?.let(onVideoSelected)
    }

    BackHandler(onBack = onRequestExit)

    Scaffold(
        containerColor = StudioObsidian
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(
                    Brush.verticalGradient(
                        listOf(StudioObsidian, StudioSlate.copy(alpha = 0.72f), StudioObsidian)
                    )
                ),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 720.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                StudioHeader()

                // Error Banner
                AnimatedVisibility(visible = uiState.errorMessage != null) {
                    uiState.errorMessage?.let { msg ->
                        ErrorBanner(message = msg, onDismiss = onDismissError)
                    }
                }

                // 1. Select Video Card
                SelectVideoSection(
                    selectedVideo = uiState.selectedVideo,
                    isProcessing = uiState.isProcessing,
                    onPickVideo = {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                        )
                    }
                )

                // 2. Original Video Preview OR Synchronized Before/After Comparison
                ViewportSection(
                    selectedVideo = uiState.selectedVideo,
                    enhancementResult = uiState.enhancementResult
                )

                // 3. Four Enhancement Quality Buttons: HD, HD+, FHD, 2K (pure preset selection; zero ads)
                EnhancementModesSection(
                    selectedMode = uiState.selectedMode,
                    isProcessing = uiState.isProcessing,
                    onSelectMode = onSelectMode
                )

                // 4. Start Enhancement / Cancel (HD free offline; HD+/FHD/2K via explicit Rewarded Ad opt-in)
                StartEnhancementSection(
                    canStart = uiState.selectedVideo != null && !uiState.isProcessing,
                    isProcessing = uiState.isProcessing,
                    selectedMode = uiState.selectedMode,
                    isModeUnlocked = !uiState.selectedMode.requiresRewardedUnlock ||
                        uiState.selectedMode in uiState.unlockedModesForCurrentVideo,
                    outputDims = uiState.computedOutputDimensions[uiState.selectedMode],
                    onStart = onStartEnhancement,
                    onCancel = onCancelEnhancement
                )

                // 5. Processing Progress
                AnimatedVisibility(
                    visible = uiState.isProcessing ||
                        (uiState.progress.stage != ProcessingStage.IDLE && uiState.enhancementResult == null)
                ) {
                    ProcessingProgressSection(progress = uiState.progress)
                }

                // 6. Clean Summary & Save Enhanced Video (non-blocking save/export)
                AnimatedVisibility(visible = uiState.enhancementResult != null) {
                    uiState.enhancementResult?.let { result ->
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            EnhancementReportCard(result = result)
                            SaveEnhancedVideoSection(
                                isSaving = uiState.isSavingToGallery,
                                saveMessage = uiState.saveSuccessMessage,
                                onSaveToGallery = onSaveToGallery,
                                onExportAs = onExportAs
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun StudioHeader() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f)
        ) {
            Image(
                painter = painterResource(id = R.drawable.video_enhancer_logo),
                contentDescription = "ClearKit logo",
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .border(1.dp, StudioBorder, RoundedCornerShape(11.dp)),
                contentScale = ContentScale.Fit
            )
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = stringResource(id = R.string.app_name),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(id = R.string.studio_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedSteel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SelectVideoSection(
    selectedVideo: VideoMetadata?,
    isProcessing: Boolean,
    onPickVideo: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = StudioSlate),
        border = BorderStroke(1.dp, StudioBorder),
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    color = CyanMasterContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.VideoLibrary,
                            contentDescription = "Selected video",
                            tint = CyanMaster
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = selectedVideo?.displayName ?: "No Video Selected",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (selectedVideo != null) {
                            "${selectedVideo.resolutionLabel} • ${selectedVideo.durationMs / 1000}s • ${if (selectedVideo.hasAudio) "With Audio" else "Muted"}"
                        } else {
                            "Private on-device video studio"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSteel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            Button(
                onClick = onPickVideo,
                enabled = !isProcessing,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (selectedVideo == null) CyanMaster else StudioSurfaceElevated,
                    contentColor = if (selectedVideo == null) StudioObsidian else CyanMaster
                ),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("select_video_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Movie,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (selectedVideo == null) {
                        stringResource(R.string.action_select_video)
                    } else {
                        stringResource(R.string.action_change_video)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ViewportSection(
    selectedVideo: VideoMetadata?,
    enhancementResult: EnhancementResult?
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = StudioSlate),
        border = BorderStroke(1.dp, StudioBorder),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (enhancementResult != null) {
                        stringResource(R.string.label_before_after)
                    } else {
                        stringResource(R.string.label_original_preview)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (enhancementResult != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Surface(
                        color = CyanMasterContainer,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, CyanMaster.copy(alpha = 0.4f))
                    ) {
                        Text(
                            text = "${enhancementResult.originalMetadata.resolutionLabel} → ${enhancementResult.outputDimensions.label}",
                            style = MaterialTheme.typography.labelSmall,
                            color = CyanMaster,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            when {
                enhancementResult != null -> {
                    SynchronizedVideoComparison(
                        originalUri = enhancementResult.originalMetadata.uri,
                        enhancedUri = Uri.fromFile(enhancementResult.outputFile),
                        aspectRatio = enhancementResult.originalMetadata.aspectRatio.toFloat()
                    )
                }
                selectedVideo != null -> {
                    OriginalVideoPreviewPlayer(
                        videoUri = selectedVideo.uri,
                        aspectRatio = selectedVideo.aspectRatio.toFloat()
                    )
                }
                else -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.dp, StudioBorder, RoundedCornerShape(12.dp))
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.img_video_comparison),
                            contentDescription = "Video clarity enhancement comparison preview",
                            contentScale = ContentScale.Crop,
                            alignment = Alignment.Center,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EnhancementModesSection(
    selectedMode: EnhancementMode,
    isProcessing: Boolean,
    onSelectMode: (EnhancementMode) -> Unit
) {
    val neonBorderBrush = remember {
        Brush.linearGradient(
            colors = listOf(QualityGlowCyan, QualityGlowMid, QualityGlowPurple)
        )
    }
    val cardShape = RoundedCornerShape(14.dp)

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = stringResource(R.string.label_enhancement_mode),
            style = MaterialTheme.typography.titleMedium
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            EnhancementMode.entries.forEach { mode ->
                val isSelected = mode == selectedMode

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .aspectRatio(1f)
                        .minimumInteractiveComponentSize()
                        .then(
                            if (isSelected) {
                                Modifier.drawBehind {
                                    val cornerPx = 14.dp.toPx()
                                    val outerPad = 3.dp.toPx()
                                    drawRoundRect(
                                        brush = neonBorderBrush,
                                        topLeft = Offset(-outerPad, -outerPad),
                                        size = Size(size.width + outerPad * 2f, size.height + outerPad * 2f),
                                        cornerRadius = CornerRadius(cornerPx + outerPad),
                                        alpha = 0.22f,
                                        style = Stroke(width = 6.dp.toPx())
                                    )
                                    val innerPad = 1.dp.toPx()
                                    drawRoundRect(
                                        brush = neonBorderBrush,
                                        topLeft = Offset(-innerPad, -innerPad),
                                        size = Size(size.width + innerPad * 2f, size.height + innerPad * 2f),
                                        cornerRadius = CornerRadius(cornerPx + innerPad),
                                        alpha = 0.45f,
                                        style = Stroke(width = 2.5.dp.toPx())
                                    )
                                }
                            } else {
                                Modifier
                            }
                        )
                        .clip(cardShape)
                        .background(color = QualityButtonSurface, shape = cardShape)
                        .border(
                            width = if (isSelected) 2.dp else 1.dp,
                            brush = if (isSelected) neonBorderBrush else SolidColor(QualityButtonBorderIdle),
                            shape = cardShape
                        )
                        .clickable(
                            enabled = !isProcessing,
                            role = Role.Button,
                            onClick = { onSelectMode(mode) }
                        )
                        .semantics {
                            selected = isSelected
                            contentDescription = "${mode.label} quality mode"
                        }
                        .testTag("mode_button_${mode.id.lowercase()}"),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_quality_clapper),
                            contentDescription = null,
                            tint = QualityButtonForeground,
                            modifier = Modifier.size(30.dp)
                        )
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = QualityButtonForeground,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Clip
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StartEnhancementSection(
    canStart: Boolean,
    isProcessing: Boolean,
    selectedMode: EnhancementMode,
    isModeUnlocked: Boolean,
    outputDims: OutputDimensions?,
    onStart: () -> Unit,
    onCancel: () -> Unit
) {
    if (isProcessing) {
        OutlinedButton(
            onClick = onCancel,
            border = BorderStroke(1.dp, StatusError),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusError),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .testTag("cancel_enhancement_button")
        ) {
            Icon(imageVector = Icons.Default.Close, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.action_cancel_processing),
                style = MaterialTheme.typography.labelLarge
            )
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(
                onClick = onStart,
                enabled = canStart,
                colors = ButtonDefaults.buttonColors(
                    containerColor = CyanMaster,
                    contentColor = StudioObsidian,
                    disabledContainerColor = StudioSurfaceElevated,
                    disabledContentColor = SubtleSteel
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("start_enhancement_button")
            ) {
                Icon(imageVector = Icons.Default.AutoAwesome, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                val resolutionLabel = outputDims?.let { " • ${it.label}" } ?: ""
                Text(
                    text = "${stringResource(R.string.action_start_enhancement)} • ${selectedMode.title}$resolutionLabel",
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = if (isModeUnlocked) {
                    "${selectedMode.title} ready offline without ads"
                } else {
                    "HD is free offline • ${selectedMode.title} unlocks via short rewarded ad"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MutedSteel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
    }
}

@Composable
private fun ProcessingProgressSection(progress: ProcessingProgress) {
    Card(
        colors = CardDefaults.cardColors(containerColor = StudioSlate),
        border = BorderStroke(1.dp, CyanMaster.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.testTag("processing_progress_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = progress.stage.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = CyanMaster,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    color = CyanMasterContainer,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = "${(progress.overallProgress * 100).toInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = CyanMaster,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            LinearProgressIndicator(
                progress = { progress.overallProgress.coerceIn(0f, 1f) },
                color = CyanMaster,
                trackColor = StudioBorder,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = progress.statusDetail.ifBlank { "Enhancing video quality..." },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                progress.etaSeconds?.let { eta ->
                    if (eta > 0) {
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "~${eta}s left",
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberFourK,
                            maxLines = 1
                        )
                    }
                }
            }

            Text(
                text = "You can switch apps while your video finishes enhancing.",
                style = MaterialTheme.typography.bodySmall,
                color = SubtleSteel,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun EnhancementReportCard(result: EnhancementResult) {
    val durationSec = (result.processingDurationMs / 1000L).coerceAtLeast(1L)
    val highlights = listOf(
        "Video quality optimized",
        "Clarity improved",
        "Colors enhanced",
        "Enhancement completed",
        "Video ready to save"
    )

    Card(
        colors = CardDefaults.cardColors(containerColor = StudioSlate),
        border = BorderStroke(1.dp, StatusSuccess.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.testTag("enhancement_summary_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = StatusSuccess,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Enhancement Completed",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    color = CyanMasterContainer,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = "${result.mode.label} • ${durationSec}s",
                        style = MaterialTheme.typography.labelSmall,
                        color = CyanMaster,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            HorizontalDivider(color = StudioBorder)

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                highlights.forEach { line ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = StatusSuccess,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SaveEnhancedVideoSection(
    isSaving: Boolean,
    saveMessage: String?,
    onSaveToGallery: () -> Unit,
    onExportAs: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AnimatedVisibility(visible = saveMessage != null) {
            Surface(
                color = CyanMasterContainer,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, StatusSuccess)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = StatusSuccess
                    )
                    Text(
                        text = saveMessage.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onSaveToGallery,
                enabled = !isSaving,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AmberFourK,
                    contentColor = StudioObsidian
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(52.dp)
                    .testTag("save_enhanced_video_button")
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        color = StudioObsidian,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Icon(imageVector = Icons.Default.Download, contentDescription = null)
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.action_save_video),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            OutlinedButton(
                onClick = onExportAs,
                enabled = !isSaving,
                border = BorderStroke(1.dp, StudioBorder),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .height(52.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("export_as_button")
            ) {
                Icon(
                    imageVector = Icons.Default.SaveAlt,
                    contentDescription = "Save to custom location"
                )
            }
        }
    }
}

@Composable
private fun ErrorBanner(message: String, onDismiss: () -> Unit) {
    Surface(
        color = StatusError.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, StatusError),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.ErrorOutline,
                    contentDescription = "Error",
                    tint = StatusError
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            TextButton(onClick = onDismiss) {
                Text("Dismiss", color = StatusError)
            }
        }
    }
}
