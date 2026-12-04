package com.example.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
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
import com.example.ui.theme.MutedSteel
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioSlate
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.SubtleSteel
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private data class FeatureHighlight(
    val title: String,
    val badge: String,
    val summary: String,
    val highlights: List<String>
)

private data class PrivacyItem(
    val title: String,
    val badge: String,
    val description: String
)

private enum class LegalTopic(val label: String, val title: String, val body: String) {
    TERMS(
        label = "Terms of Use",
        title = "ClearKit Terms of Use",
        body = """
            Welcome to ClearKit. By using ClearKit, you agree to process only videos and media that you own or have permission to edit.

            1. Acceptable Use
            ClearKit is designed for personal and creative video quality enhancement. You agree not to use the application for unlawful, harmful, or infringing content.

            2. Ownership & Exports
            You retain full ownership and rights to all original videos you select and all enhanced videos you export to your device.

            3. Output Results
            Video enhancement quality depends on source resolution, lighting, motion, and compression level. Always keep a copy of your original video if needed before deleting source files.

            4. App Availability
            Features and performance optimizations may be updated periodically to improve quality, stability, and device compatibility.
        """.trimIndent()
    ),
    PRIVACY(
        label = "Privacy Summary",
        title = "Privacy & On-Device Processing",
        body = """
            Your privacy comes first in ClearKit.

            1. Local Video Processing
            All video enhancement, clarity improvement, color balancing, and saving happen directly on your device. ClearKit does not upload your videos to external servers.

            2. Media Access
            ClearKit only accesses the specific video you choose through your device's system media picker, and saves enhanced videos only when you tap Save or Export.

            3. Notifications & Storage
            Optional notification permission is used solely to display enhancement progress while a video finishes processing in the background.

            4. Optional Rewarded Ads & Consent
            Standard HD enhancement runs offline without ads. Optional HD+, FHD, and 2K modes can be unlocked by opting in to watch a rewarded ad, and frequency-capped interstitial ads may appear optionally when exporting. You can manage regional ad consent anytime in Settings > Privacy & Ad Preferences.
        """.trimIndent()
    ),
    COPYRIGHT(
        label = "Copyright",
        title = "Copyright & Brand Notice",
        body = """
            Copyright © ClearKit. All rights reserved.

            ClearKit, the ClearKit logo, user interface design, visual presentation, and proprietary enhancement workflows are protected under applicable copyright and intellectual property laws.

            All trademarks, product names, and brand assets belong to their respective owners.
        """.trimIndent()
    )
}

@Serializable
private data class AboutTabBackEntry(
    val tab: Int,
    val topicName: String
)

private val AboutTabHistorySaver: Saver<List<AboutTabBackEntry>, String> = Saver(
    save = { history -> runCatching { Json.encodeToString(history) }.getOrDefault("[]") },
    restore = { encoded ->
        runCatching { Json.decodeFromString<List<AboutTabBackEntry>>(encoded) }.getOrDefault(emptyList())
    }
)

private val featureHighlights = listOf(
    FeatureHighlight(
        title = "HD to 2K Quality Presets",
        badge = "4 Presets",
        summary = "Choose HD, HD+, FHD, or 2K enhancement depending on your desired sharpness, detail, and speed.",
        highlights = listOf(
            "Clean detail recovery for blurry or compressed clips",
            "Natural textures without harsh artifacts",
            "Balanced contrast and vibrant color mastering"
        )
    ),
    FeatureHighlight(
        title = "Original Motion & Audio Sync",
        badge = "Smooth Playback",
        summary = "Every enhanced video preserves its original frame rate and audio timing from start to finish.",
        highlights = listOf(
            "No dropped or artificially inserted frames",
            "Original soundtrack kept cleanly in sync",
            "Before & After split comparison preview"
        )
    ),
    FeatureHighlight(
        title = "Private Offline Studio",
        badge = "On-Device",
        summary = "Enhance personal memories directly on your phone with zero cloud video uploads.",
        highlights = listOf(
            "Direct gallery saving to Movies/ClearKit",
            "Background progress notifications for longer clips",
            "Automatic quality optimization for each clip"
        )
    )
)

private val privacyAssurances = listOf(
    PrivacyItem(
        title = "Videos Stay on Your Device",
        badge = "100% Local Processing",
        description = "ClearKit processes every frame locally on your phone. Your personal videos are never uploaded, backed up, or shared to remote servers."
    ),
    PrivacyItem(
        title = "Minimal Permissions",
        badge = "System Picker",
        description = "ClearKit does not ask for broad access to your entire photo library. You pick only the exact video you want to enhance."
    ),
    PrivacyItem(
        title = "Saved Only When You Choose",
        badge = "User Control",
        description = "Preview your Before & After comparison first, then save to your gallery or choose a custom export folder whenever you're ready."
    ),
    PrivacyItem(
        title = "Optional Ad-Supported Modes",
        badge = "User Choice & UMP",
        description = "Standard HD works offline with no ads. Optional rewarded ads unlock HD+, FHD, or 2K enhancement, and ad consent preferences can be managed in Settings."
    )
)

@Composable
fun LicensesAndAboutScreen(
    onBack: () -> Unit
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var selectedTopic by rememberSaveable { mutableStateOf(LegalTopic.TERMS) }
    var innerBackStack by rememberSaveable(stateSaver = AboutTabHistorySaver) {
        mutableStateOf<List<AboutTabBackEntry>>(emptyList())
    }

    val handleBack: () -> Unit = {
        if (innerBackStack.isNotEmpty()) {
            val previous = innerBackStack.last()
            innerBackStack = innerBackStack.dropLast(1)
            selectedTab = previous.tab
            selectedTopic = LegalTopic.entries.firstOrNull { it.name == previous.topicName } ?: LegalTopic.TERMS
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
                    0 -> OverviewSectionContent(
                        onOpenLegal = {
                            innerBackStack = innerBackStack + AboutTabBackEntry(selectedTab, selectedTopic.name)
                            selectedTopic = LegalTopic.TERMS
                            selectedTab = 3
                        }
                    )
                    1 -> FeaturesSectionContent(
                        onOpenUsageGuidelines = { topic ->
                            innerBackStack = innerBackStack + AboutTabBackEntry(selectedTab, selectedTopic.name)
                            selectedTopic = topic
                            selectedTab = 3
                        }
                    )
                    2 -> PrivacySectionContent()
                    3 -> LegalDocumentViewer(
                        selectedTopic = selectedTopic,
                        onSelectTopic = { selectedTopic = it }
                    )
                }
            }
        }
    }
}

@Composable
private fun OverviewSectionContent(
    onOpenLegal: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = StudioSlate),
            border = BorderStroke(1.dp, CyanMaster.copy(alpha = 0.35f)),
            shape = RoundedCornerShape(18.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.video_enhancer_logo),
                    contentDescription = "ClearKit logo",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .border(1.dp, StudioBorder, RoundedCornerShape(14.dp))
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Surface(
                            color = CyanMasterContainer,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = "v${BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.labelSmall,
                                color = CyanMaster,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Text(
                        text = "Crisper detail, balanced colors, and smooth playback—processed privately on your device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSteel
                    )
                }
            }
        }

        AboutInfoCard(
            icon = Icons.Default.AutoAwesome,
            title = "Smart Video Enhancement",
            badge = "HD • HD+ • FHD • 2K",
            body = "ClearKit automatically evaluates lighting, detail, and color balance to restore clarity while preserving natural skin tones and original motion smoothness."
        )

        AboutInfoCard(
            icon = Icons.Default.Lock,
            title = "Private Offline Studio",
            badge = "On-Device Privacy",
            body = "Your selected videos stay on your phone throughout the entire enhancement process and are saved only when you choose Save or Export."
        )

        AboutInfoCard(
            icon = Icons.Default.Gavel,
            title = "Copyright Notice",
            badge = "ClearKit",
            body = stringResource(R.string.proprietary_copyright_notice)
        )

        Surface(
            color = CyanMasterContainer,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, CyanMaster.copy(alpha = 0.5f)),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .minimumInteractiveComponentSize()
                .clickable(onClick = onOpenLegal)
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
                        text = "Terms of Use & Privacy Summary",
                        style = MaterialTheme.typography.titleSmall,
                        color = CyanMaster
                    )
                    Text(
                        text = "Read ClearKit user terms, privacy details, and copyright",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSteel
                    )
                }
            }
        }
    }
}

@Composable
private fun FeaturesSectionContent(
    onOpenUsageGuidelines: (LegalTopic) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("features_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(featureHighlights) { feature ->
            Card(
                colors = CardDefaults.cardColors(containerColor = StudioSlate),
                border = BorderStroke(1.dp, StudioBorder),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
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
                                imageVector = Icons.Default.HighQuality,
                                contentDescription = null,
                                tint = CyanMaster,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = feature.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            color = AmberFourKContainer,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = feature.badge,
                                style = MaterialTheme.typography.labelSmall,
                                color = AmberFourK,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Text(
                        text = feature.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSteel
                    )

                    feature.highlights.forEach { point ->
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
                                text = point,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }

        item {
            Surface(
                color = StudioSurfaceElevated,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, StudioBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .minimumInteractiveComponentSize()
                    .clickable { onOpenUsageGuidelines(LegalTopic.TERMS) }
                    .testTag("feature_guidelines_button")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = null,
                        tint = CyanMaster
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "View Enhancement Guidelines & Terms",
                            style = MaterialTheme.typography.titleSmall,
                            color = CyanMaster
                        )
                        Text(
                            text = "Tips for best quality and user rights",
                            style = MaterialTheme.typography.bodySmall,
                            color = SubtleSteel
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PrivacySectionContent() {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(privacyAssurances) { item ->
            Card(
                colors = CardDefaults.cardColors(containerColor = StudioSlate),
                border = BorderStroke(1.dp, StudioBorder),
                shape = RoundedCornerShape(14.dp)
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
                                imageVector = Icons.Default.Security,
                                contentDescription = null,
                                tint = CyanMaster,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = item.badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberFourK
                        )
                    }
                    Text(
                        text = item.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSteel
                    )
                }
            }
        }
    }
}

@Composable
private fun LegalDocumentViewer(
    selectedTopic: LegalTopic,
    onSelectTopic: (LegalTopic) -> Unit
) {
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
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(LegalTopic.entries) { topic ->
                    val selected = topic == selectedTopic
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectTopic(topic) },
                        label = {
                            Text(
                                text = topic.label,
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

        HorizontalDivider(color = StudioBorder)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = selectedTopic.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = CyanMaster
            )
            Text(
                text = selectedTopic.body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun AboutInfoCard(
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
