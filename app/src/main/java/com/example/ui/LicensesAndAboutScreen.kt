package com.example.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Copyright
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FontDownload
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.ui.theme.AmberFourK
import com.example.ui.theme.AmberFourKContainer
import com.example.ui.theme.CyanMaster
import com.example.ui.theme.CyanMasterContainer
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MutedSteel
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioSlate
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.SubtleSteel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private data class AiModelCredit(
    val name: String,
    val variant: String,
    val authors: String,
    val license: String,
    val repository: String,
    val notes: String,
    val licenseAssetPath: String
)

private data class LibraryGroupCredit(
    val title: String,
    val version: String,
    val owner: String,
    val license: String,
    val details: String
)

private enum class NoticeDocument(val label: String, val assetPath: String) {
    NOTICES("NOTICES.txt", "licenses/NOTICES.txt"),
    FULL_LICENSES("THIRD_PARTY_LICENSES.txt", "licenses/THIRD_PARTY_LICENSES.txt"),
    REAL_ESRGAN("LICENSE-REALESRGAN", "licenses/LICENSE-REALESRGAN.txt"),
    DNCNN("LICENSE-DNCNN", "licenses/LICENSE-DNCNN.txt")
}

@Serializable
private data class LicensesTabBackEntry(
    val tab: Int,
    val docName: String
)

private val LicensesTabHistorySaver: Saver<List<LicensesTabBackEntry>, String> = Saver(
    save = { history -> runCatching { Json.encodeToString(history) }.getOrDefault("[]") },
    restore = { encoded ->
        runCatching { Json.decodeFromString<List<LicensesTabBackEntry>>(encoded) }.getOrDefault(emptyList())
    }
)

private val aiModelCredits = listOf(
    AiModelCredit(
        name = "Real-ESRGAN",
        variant = "realesr-general-x4v3 (v0.2.5.0)",
        authors = "Copyright (c) 2021, Xintao Wang",
        license = "BSD 3-Clause License",
        repository = "https://github.com/xinntao/Real-ESRGAN",
        notes = "Super-resolution upscaling weights converted from official v0.2.5.0 PyTorch release.",
        licenseAssetPath = "licenses/LICENSE-REALESRGAN.txt"
    ),
    AiModelCredit(
        name = "DnCNN (KAIR)",
        variant = "dncnn_25 (v1.0 FP32 ONNX)",
        authors = "Copyright (c) 2019 Kai Zhang",
        license = "MIT License",
        repository = "https://github.com/cszn/KAIR",
        notes = "Denoising model exported locally from cszn/KAIR dncnn_25.pth.",
        licenseAssetPath = "licenses/LICENSE-DNCNN.txt"
    )
)

private val engineAndLibraryCredits = listOf(
    LibraryGroupCredit(
        title = "Microsoft ONNX Runtime for Android",
        version = "1.20.0",
        owner = "Microsoft Corporation",
        license = "MIT License + ThirdPartyNotices.txt (incl. Eigen MPL-2.0)",
        details = "Statically links ONNX (Apache-2.0), Protobuf (BSD-3-Clause), Abseil (Apache-2.0), RE2 (BSD-3-Clause), FlatBuffers (Apache-2.0), Eigen (MPL-2.0: https://gitlab.com/libeigen/eigen), nsync (Apache-2.0), cpuinfo (BSD-2-Clause), XNNPACK (BSD-3-Clause), nlohmann/json, SafeInt, Microsoft GSL, and HowardHinnant/date (MIT)."
    ),
    LibraryGroupCredit(
        title = "OpenCV for Android",
        version = "4.12.0",
        owner = "OpenCV Team / OpenCV Foundation",
        license = "Apache License 2.0 + 3rdparty Notices",
        details = "This software is based in part on the work of the Independent JPEG Group (libjpeg-turbo 3.1.0-70, IJG + Modified BSD + zlib). Also includes Intel ITT 3.25.4 (BSD-3-Clause elected), NVIDIA Carotene 0.0.1 (BSD-3-Clause), Arm KleidiCV 0.5.0 (Apache-2.0), oneTBB v2022.1 (Apache-2.0), libpng 1.6.43 (PNG v2), libtiff 4.6.0, libwebp (BSD-3-Clause), OpenJPEG 2.5.3 (BSD-2-Clause), OpenEXR 2.3.0 (BSD-3-Clause), Protobuf 3.19.1, FlatBuffers 23.5.9, ADE v0.1.2e, cpufeatures, and zlib 1.3.0.1."
    ),
    LibraryGroupCredit(
        title = "Android NDK LLVM libc++ (libc++_shared.so)",
        version = "NDK 27.2.12479018",
        owner = "LLVM Project Contributors",
        license = "Apache License v2.0 with LLVM Exceptions",
        details = "Includes legacy UIUC/NCSA Open Source License and MIT notices."
    ),
    LibraryGroupCredit(
        title = "AndroidX Media3",
        version = "1.6.1",
        owner = "The Android Open Source Project",
        license = "Apache License 2.0",
        details = "Modules: exoplayer, ui (incl. Roboto Medium), common, container, database, datasource, decoder, extractor."
    ),
    LibraryGroupCredit(
        title = "AndroidX & Jetpack Compose Libraries",
        version = "BOM 2024.09.00 / Compose 1.7.x / Core 1.18.0",
        owner = "The Android Open Source Project",
        license = "Apache License 2.0",
        details = "Activity, Lifecycle 2.8.7, Material 3 (1.3.0), Graphics Path (1.0.1), ExifInterface, Browser, WorkManager, DataStore, and supporting Jetpack runtime modules."
    ),
    LibraryGroupCredit(
        title = "Kotlin, Coroutines & Serialization",
        version = "2.2.10 / 1.10.2 / 1.8.0",
        owner = "JetBrains s.r.o.",
        license = "Apache License 2.0",
        details = "kotlin-stdlib, kotlinx-coroutines-android/core, kotlinx-serialization-json, and JetBrains Java annotations."
    ),
    LibraryGroupCredit(
        title = "Guava, Error Prone, JSpecify, JSR-305 & Checker",
        version = "Guava 33.3.1-android / Checker 3.43.0",
        owner = "Google LLC, JSR-305 Expert Group, Checker Framework Developers",
        license = "Apache License 2.0 / BSD 3-Clause / MIT",
        details = "Transitive Java/Kotlin utility and annotation libraries."
    ),
    LibraryGroupCredit(
        title = "Google Mobile Ads, UMP & Play Services SDKs",
        version = "Ads 25.5.0 / UMP 4.0.0 / HSDP 2.0.1",
        owner = "Google LLC",
        license = "Android Software Development Kit License Agreement (Proprietary)",
        details = "Subject to Google Android SDK Terms (https://developer.android.com/studio/terms.html) and bundled third_party_licenses.txt attributions (84 embedded notices including Conscrypt, Dagger, Gson, Tink, Volley, Protocol Buffers, Animal Sniffer)."
    ),
    LibraryGroupCredit(
        title = "Bundled Typography Fonts",
        version = "Inter 4.001 / JetBrains Mono 2.211 / Space Grotesk 2.000",
        owner = "The Inter, JetBrains Mono & Space Grotesk Project Authors",
        license = "SIL Open Font License, Version 1.1",
        details = "Reserved Font Name: JetBrains Mono. Media3 UI also bundles Roboto Medium (Copyright 2011 Google Inc., Apache License 2.0)."
    )
)

@Composable
fun LicensesAndAboutScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var selectedDoc by rememberSaveable { mutableStateOf(NoticeDocument.NOTICES) }
    var innerBackStack by rememberSaveable(stateSaver = LicensesTabHistorySaver) {
        mutableStateOf<List<LicensesTabBackEntry>>(emptyList())
    }

    val handleBack: () -> Unit = {
        if (innerBackStack.isNotEmpty()) {
            val previous = innerBackStack.last()
            innerBackStack = innerBackStack.dropLast(1)
            selectedTab = previous.tab
            selectedDoc = NoticeDocument.entries.firstOrNull { it.name == previous.docName } ?: NoticeDocument.NOTICES
        } else {
            onBack()
        }
    }

    BackHandler(onBack = handleBack)

    val tabs = listOf(
        stringResource(R.string.tab_about),
        stringResource(R.string.tab_models),
        stringResource(R.string.tab_libraries),
        stringResource(R.string.tab_full_text)
    )

    Scaffold(
        containerColor = StudioObsidian,
        contentWindowInsets = WindowInsets.safeDrawing,
        modifier = Modifier.testTag("licenses_screen")
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(
                    Brush.verticalGradient(
                        listOf(StudioObsidian, StudioSlate.copy(alpha = 0.7f), StudioObsidian)
                    )
                ),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 760.dp)
                    .navigationBarsPadding()
            ) {
                // Top Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = handleBack,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("licenses_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.about_licenses_title),
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stringResource(R.string.about_licenses_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedSteel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Category Tabs
                ScrollableTabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = StudioSlate,
                    contentColor = CyanMaster,
                    edgePadding = 16.dp,
                    indicator = { tabPositions ->
                        if (selectedTab < tabPositions.size) {
                            TabRowDefaults.SecondaryIndicator(
                                modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTab]),
                                color = CyanMaster
                            )
                        }
                    }
                ) {
                    tabs.forEachIndexed { index, title ->
                        Tab(
                            selected = selectedTab == index,
                            onClick = {
                                innerBackStack = emptyList()
                                selectedTab = index
                            },
                            modifier = Modifier.testTag("license_tab_$index"),
                            text = {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (selectedTab == index) CyanMaster else MutedSteel
                                )
                            }
                        )
                    }
                }

                HorizontalDivider(color = StudioBorder)

                when (selectedTab) {
                    0 -> AboutSectionContent(
                        onOpenFullNotices = {
                            innerBackStack = innerBackStack + LicensesTabBackEntry(selectedTab, selectedDoc.name)
                            selectedDoc = NoticeDocument.NOTICES
                            selectedTab = 3
                        }
                    )
                    1 -> AiModelCreditsContent(
                        onOpenModelLicense = { doc ->
                            innerBackStack = innerBackStack + LicensesTabBackEntry(selectedTab, selectedDoc.name)
                            selectedDoc = doc
                            selectedTab = 3
                        }
                    )
                    2 -> LibrariesAndNoticesContent()
                    3 -> FullNoticeDocumentViewer(
                        context = context,
                        selectedDoc = selectedDoc,
                        onSelectDoc = { selectedDoc = it }
                    )
                }
            }
        }
    }
}

@Composable
private fun AboutSectionContent(
    onOpenFullNotices: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        InfoNoticeCard(
            icon = Icons.Default.Info,
            title = "${stringResource(R.string.app_name)} • v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            badge = "Application ID: ${BuildConfig.APPLICATION_ID}",
            body = "Video quality analysis, AI denoising, super-resolution, and color mastering execute locally on your device using Android MediaCodec, OpenGL ES, OpenCV, and ONNX Runtime. Note: The current build integrates Google Mobile Ads SDK for interstitial ad gating, which uses network access when enabled."
        )

        InfoNoticeCard(
            icon = Icons.Default.Copyright,
            title = "Proprietary Copyright Notice",
            badge = "Closed-Source",
            body = stringResource(R.string.proprietary_copyright_notice)
        )

        InfoNoticeCard(
            icon = Icons.Default.Gavel,
            title = "Mandatory Third-Party Attributions",
            badge = "IJG & MPL-2.0",
            body = "${stringResource(R.string.ijg_mandatory_notice)}\n\n${stringResource(R.string.mpl_eigen_notice)}"
        )

        InfoNoticeCard(
            icon = Icons.Default.FontDownload,
            title = "Typography & Assets",
            badge = "SIL OFL 1.1 & Apache-2.0",
            body = "Bundled typefaces: Inter (SIL OFL 1.1), JetBrains Mono (SIL OFL 1.1; Reserved Font Name: JetBrains Mono), Space Grotesk (SIL OFL 1.1), and Roboto Medium via AndroidX Media3 (Apache-2.0)."
        )

        Surface(
            color = CyanMasterContainer,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, CyanMaster.copy(alpha = 0.5f)),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .minimumInteractiveComponentSize()
                .clickable(onClick = onOpenFullNotices)
                .testTag("view_full_licenses_button")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Description,
                    contentDescription = null,
                    tint = CyanMaster
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "View Complete Notices & License Texts",
                        style = MaterialTheme.typography.titleSmall,
                        color = CyanMaster
                    )
                    Text(
                        text = "Opens bundled NOTICES.txt and THIRD_PARTY_LICENSES.txt",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSteel
                    )
                }
            }
        }
    }
}

@Composable
private fun AiModelCreditsContent(
    onOpenModelLicense: (NoticeDocument) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("ai_models_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(aiModelCredits) { credit ->
            val doc = when (credit.licenseAssetPath) {
                NoticeDocument.REAL_ESRGAN.assetPath -> NoticeDocument.REAL_ESRGAN
                else -> NoticeDocument.DNCNN
            }
            Card(
                colors = CardDefaults.cardColors(containerColor = StudioSlate),
                border = BorderStroke(1.dp, StudioBorder),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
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
                                imageVector = Icons.Default.Psychology,
                                contentDescription = null,
                                tint = CyanMaster,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = credit.name,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Surface(
                            color = AmberFourKContainer,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = credit.variant,
                                style = MaterialTheme.typography.labelSmall,
                                color = AmberFourK,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                    Text(
                        text = credit.authors,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "License: ${credit.license}",
                        style = MaterialTheme.typography.bodySmall,
                        color = CyanMaster
                    )
                    Text(
                        text = "Source: ${credit.repository}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedSteel
                    )
                    Text(
                        text = credit.notes,
                        style = MaterialTheme.typography.bodySmall,
                        color = SubtleSteel
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Surface(
                        color = StudioSurfaceElevated,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, StudioBorder),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .minimumInteractiveComponentSize()
                            .clickable { onOpenModelLicense(doc) }
                            .testTag("model_license_button_${doc.name.lowercase()}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Description,
                                contentDescription = null,
                                tint = CyanMaster,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Read Full Model License",
                                style = MaterialTheme.typography.labelMedium,
                                color = CyanMaster
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibrariesAndNoticesContent() {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(engineAndLibraryCredits) { lib ->
            Card(
                colors = CardDefaults.cardColors(containerColor = StudioSlate),
                border = BorderStroke(1.dp, StudioBorder),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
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
                                imageVector = Icons.Default.Code,
                                contentDescription = null,
                                tint = CyanMaster,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = lib.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = lib.version,
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberFourK
                        )
                    }
                    Text(
                        text = "${lib.owner} • ${lib.license}",
                        style = MaterialTheme.typography.bodySmall,
                        color = CyanMaster
                    )
                    Text(
                        text = lib.details,
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSteel
                    )
                }
            }
        }
    }
}

@Composable
private fun FullNoticeDocumentViewer(
    context: Context,
    selectedDoc: NoticeDocument,
    onSelectDoc: (NoticeDocument) -> Unit
) {
    var contentText by remember(selectedDoc) { mutableStateOf<String?>(null) }

    LaunchedEffect(selectedDoc) {
        contentText = null
        contentText = withContext(Dispatchers.IO) {
            runCatching {
                context.assets.open(selectedDoc.assetPath).bufferedReader().use { it.readText() }
            }.getOrElse { err ->
                "Unable to load bundled notice (${selectedDoc.assetPath}): ${err.message}"
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("full_notice_viewer")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LazyRowDocumentChips(
                selectedDoc = selectedDoc,
                onSelectDoc = onSelectDoc
            )
        }

        HorizontalDivider(color = StudioBorder)

        val text = contentText
        if (text == null) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = CyanMaster)
            }
        } else {
            SelectionContainer {
                Text(
                    text = text,
                    fontFamily = JetBrainsMonoFontFamily,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp)
                )
            }
        }
    }
}

@Composable
private fun LazyRowDocumentChips(
    selectedDoc: NoticeDocument,
    onSelectDoc: (NoticeDocument) -> Unit
) {
    androidx.compose.foundation.lazy.LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(NoticeDocument.entries) { doc ->
            val selected = doc == selectedDoc
            FilterChip(
                selected = selected,
                onClick = { onSelectDoc(doc) },
                label = {
                    Text(
                        text = doc.label,
                        style = MaterialTheme.typography.labelMedium
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = CyanMasterContainer,
                    selectedLabelColor = CyanMaster,
                    containerColor = StudioSurfaceElevated,
                    labelColor = MutedSteel
                ),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = selected,
                    borderColor = StudioBorder,
                    selectedBorderColor = CyanMaster
                ),
                modifier = Modifier.minimumInteractiveComponentSize()
            )
        }
    }
}

@Composable
private fun InfoNoticeCard(
    icon: ImageVector,
    title: String,
    badge: String,
    body: String
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = StudioSlate),
        border = BorderStroke(1.dp, StudioBorder),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = CyanMaster,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
            }
            Text(
                text = badge,
                style = MaterialTheme.typography.labelSmall,
                color = AmberFourK
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MutedSteel
            )
        }
    }
}
