package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ads.AdGateDecision
import com.example.ads.AdGatePolicy
import com.example.ads.AdManager
import com.example.ads.ExportAdDecision
import com.example.model.EnhancementMode
import com.example.service.EnhancementSessionCoordinator
import com.example.ui.VideoEnhancerScreen
import com.example.ui.components.ClearKitSplashScreen
import com.example.ui.rememberAppNavigation
import com.example.ui.theme.CyanMaster
import com.example.ui.theme.MutedSteel
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioSlate
import com.example.viewmodel.VideoEnhancerViewModel
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    private val viewModel: VideoEnhancerViewModel by viewModels()

    private var internetRequiredForMode by mutableStateOf<EnhancementMode?>(null)
    private var pendingRewardedOptInMode by mutableStateOf<EnhancementMode?>(null)
    private var isAdTransitionPending by mutableStateOf(false)
    private var showSplashScreen by mutableStateOf(false)

    companion object {
        private var hasShownSplashThisSession: Boolean = false
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.onStartEnhancement()
    }

    private val createDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("video/mp4")
    ) { uri ->
        uri?.let(viewModel::onSaveToDocumentUri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val coordinator = EnhancementSessionCoordinator.getInstance(applicationContext)
        AdManager.gatherConsentAndInitialize(this)

        if (!hasShownSplashThisSession && !coordinator.uiState.value.isProcessing) {
            showSplashScreen = true
            hasShownSplashThisSession = true
        }

        setContent {
            ClearKitRootContent()
        }
    }

    @Composable
    private fun ClearKitRootContent() {
        com.example.ui.theme.LuminaSRTheme {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val isRewardedAdReady by AdManager.isRewardedAdReadyFlow.collectAsStateWithLifecycle()
            val isRewardedAdLoading by AdManager.isRewardedAdLoadingFlow.collectAsStateWithLifecycle()
            val isPrivacyOptionsRequired by AdManager.isPrivacyOptionsRequiredFlow.collectAsStateWithLifecycle()
            val navigation = rememberAppNavigation()
            var showExitConfirmDialog by rememberSaveable { mutableStateOf(false) }

            LaunchedEffect(showSplashScreen) {
                if (showSplashScreen) {
                    delay(1000L)
                    showSplashScreen = false
                }
            }

            VideoEnhancerScreen(
                uiState = uiState,
                navigation = navigation,
                isPrivacyOptionsRequired = isPrivacyOptionsRequired,
                onRequestExit = { showExitConfirmDialog = true },
                onVideoSelected = viewModel::onVideoSelected,
                onSelectMode = viewModel::onSelectMode,
                onStartEnhancement = ::onStartEnhancementRequested,
                onSaveToGallery = { onSaveVideoRequested(isExportAs = false) },
                onExportAs = { onSaveVideoRequested(isExportAs = true) },
                onCancelEnhancement = viewModel::onCancelEnhancement,
                onDismissError = viewModel::clearError,
                onRebenchmarkHardware = viewModel::onRebenchmarkHardware,
                onOpenPrivacyPreferences = ::onPrivacyPreferencesRequested
            )

            ClearKitSplashScreen(visible = showSplashScreen)

            BackHandler(enabled = showSplashScreen) {
                // Absorb accidental Back presses during the 1s cold-start splash animation.
            }

            pendingRewardedOptInMode?.let { mode ->
                BackHandler(enabled = true) {
                    pendingRewardedOptInMode = null
                }
                RewardedUnlockDialog(
                    mode = mode,
                    isAdReady = isRewardedAdReady,
                    isAdLoading = isRewardedAdLoading,
                    onWatchAd = {
                        pendingRewardedOptInMode = null
                        launchRewardedAdForMode(mode)
                    },
                    onUseFreeHd = {
                        pendingRewardedOptInMode = null
                        switchToFreeHdAndStart()
                    },
                    onDismiss = {
                        pendingRewardedOptInMode = null
                    }
                )
            }

            internetRequiredForMode?.let { mode ->
                BackHandler(enabled = true) {
                    internetRequiredForMode = null
                }
                InternetRequiredDialog(
                    mode = mode,
                    onTurnOnInternet = {
                        internetRequiredForMode = null
                        AdManager.openWifiSettings(this@MainActivity)
                    },
                    onUseFreeHd = {
                        internetRequiredForMode = null
                        switchToFreeHdAndStart()
                    },
                    onDismiss = {
                        internetRequiredForMode = null
                    }
                )
            }

            if (showExitConfirmDialog) {
                BackHandler(enabled = true) {
                    showExitConfirmDialog = false
                }
                ExitConfirmationDialog(
                    isProcessing = uiState.isProcessing,
                    onConfirmExit = {
                        showExitConfirmDialog = false
                        finish()
                    },
                    onDismiss = {
                        showExitConfirmDialog = false
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        AdManager.loadAdsIfNeeded(applicationContext)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    private fun onStartEnhancementRequested() {
        val currentState = viewModel.uiState.value
        if (currentState.selectedVideo == null || currentState.isProcessing || isAdTransitionPending) {
            return
        }

        val mode = currentState.selectedMode
        val isUnlocked = mode in currentState.unlockedModesForCurrentVideo

        when (
            AdGatePolicy.evaluateEnhancementStart(
                requiresRewardedUnlock = mode.requiresRewardedUnlock,
                isSessionUnlocked = isUnlocked
            )
        ) {
            AdGateDecision.PROCEED_FREE_OFFLINE_ALLOWED -> {
                startEnhancementWithNotificationCheck()
            }

            AdGateDecision.SHOW_REWARDED_OPT_IN_DIALOG -> {
                AdManager.loadRewardedAdIfNeeded(applicationContext)
                pendingRewardedOptInMode = mode
            }

            else -> Unit
        }
    }

    private fun launchRewardedAdForMode(mode: EnhancementMode) {
        if (isAdTransitionPending) return
        if (isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            return
        }

        when (
            AdGatePolicy.evaluateRewardedWatchAction(
                isInternetAvailable = AdManager.isInternetAvailable(this),
                canRequestAds = AdManager.canRequestAds(),
                isRewardedAdReady = AdManager.isRewardedAdReady()
            )
        ) {
            AdGateDecision.SHOW_INTERNET_DIALOG -> {
                internetRequiredForMode = mode
            }

            AdGateDecision.SHOW_AD_LOADING_RETRY -> {
                if (!AdManager.canRequestAds()) {
                    AdManager.gatherConsentAndInitialize(this)
                } else {
                    AdManager.loadRewardedAdIfNeeded(applicationContext)
                }
                Toast.makeText(
                    this,
                    getString(R.string.ad_loading_toast),
                    Toast.LENGTH_SHORT
                ).show()
            }

            AdGateDecision.SHOW_AD_THEN_EXECUTE -> {
                isAdTransitionPending = true
                AdManager.showRewardedAd(
                    activity = this,
                    onRewardEarned = {
                        isAdTransitionPending = false
                        viewModel.onRewardUnlockedMode(mode)
                        startEnhancementWithNotificationCheck()
                    },
                    onDismissedWithoutReward = {
                        isAdTransitionPending = false
                        Toast.makeText(
                            this@MainActivity,
                            getString(R.string.ad_closed_early_toast, mode.title),
                            Toast.LENGTH_LONG
                        ).show()
                    },
                    onFailedToShow = {
                        isAdTransitionPending = false
                        Toast.makeText(
                            this@MainActivity,
                            getString(R.string.ad_loading_toast),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                )
            }

            else -> Unit
        }
    }

    private fun switchToFreeHdAndStart() {
        viewModel.onSelectMode(EnhancementMode.HD)
        startEnhancementWithNotificationCheck()
    }

    private fun onSaveVideoRequested(isExportAs: Boolean) {
        val result = viewModel.uiState.value.enhancementResult ?: return
        if (isAdTransitionPending) return

        val decision = AdGatePolicy.evaluateExportSave(
            isInternetAvailable = AdManager.isInternetAvailable(this),
            canRequestAds = AdManager.canRequestAds(),
            isInterstitialReady = AdManager.isInterstitialAdReady(),
            nowMs = System.currentTimeMillis(),
            lastFullScreenAdShownAtMs = AdManager.getLastFullScreenAdShownAtMs()
        )

        if (decision == ExportAdDecision.SHOW_INTERSTITIAL_THEN_SAVE &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        ) {
            isAdTransitionPending = true
            AdManager.showInterstitialAd(
                activity = this,
                onAdClosed = {
                    isAdTransitionPending = false
                    performSaveVideo(isExportAs, result.mode.label)
                },
                onAdFailedToShow = {
                    isAdTransitionPending = false
                    performSaveVideo(isExportAs, result.mode.label)
                }
            )
        } else {
            performSaveVideo(isExportAs, result.mode.label)
        }
    }

    private fun performSaveVideo(isExportAs: Boolean, modeLabel: String) {
        if (isExportAs) {
            val suggested = "ClearKit_${modeLabel}_${System.currentTimeMillis()}.mp4"
            createDocumentLauncher.launch(suggested)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            viewModel.onSaveToGallery()
        } else {
            val suggested = "ClearKit_${modeLabel}_${System.currentTimeMillis()}.mp4"
            createDocumentLauncher.launch(suggested)
        }
    }

    private fun onPrivacyPreferencesRequested() {
        if (AdManager.isPrivacyOptionsRequired()) {
            AdManager.showPrivacyOptionsForm(this) { _ -> }
        } else {
            Toast.makeText(
                this,
                getString(R.string.privacy_preferences_not_required),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun startEnhancementWithNotificationCheck() {
        if (viewModel.uiState.value.selectedVideo == null || viewModel.uiState.value.isProcessing) {
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.onStartEnhancement()
        }
    }
}

@Composable
private fun RewardedUnlockDialog(
    mode: EnhancementMode,
    isAdReady: Boolean,
    isAdLoading: Boolean,
    onWatchAd: () -> Unit,
    onUseFreeHd: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioSlate,
        modifier = Modifier.testTag("rewarded_unlock_dialog"),
        icon = {
            Icon(
                imageVector = Icons.Default.PlayCircleOutline,
                contentDescription = stringResource(R.string.rewarded_unlock_title, mode.title),
                tint = CyanMaster,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Text(
                text = stringResource(R.string.rewarded_unlock_title, mode.title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.rewarded_unlock_message, mode.title),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MutedSteel
                )
                if (!isAdReady && isAdLoading) {
                    Text(
                        text = stringResource(R.string.ad_loading_toast),
                        style = MaterialTheme.typography.labelMedium,
                        color = CyanMaster
                    )
                }
            }
        },
        confirmButton = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onWatchAd,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CyanMaster,
                        contentColor = StudioObsidian
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("watch_rewarded_ad_button")
                ) {
                    Text(
                        text = stringResource(R.string.action_watch_ad_unlock),
                        fontWeight = FontWeight.SemiBold
                    )
                }
                OutlinedButton(
                    onClick = onUseFreeHd,
                    border = androidx.compose.foundation.BorderStroke(1.dp, StudioBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("use_free_hd_button")
                ) {
                    Text(
                        text = stringResource(R.string.action_use_free_hd),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("cancel_rewarded_dialog_button")
                    ) {
                        Text(
                            text = stringResource(R.string.action_cancel_dialog),
                            color = MutedSteel
                        )
                    }
                }
            }
        }
    )
}

@Composable
private fun InternetRequiredDialog(
    mode: EnhancementMode,
    onTurnOnInternet: () -> Unit,
    onUseFreeHd: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioSlate,
        modifier = Modifier.testTag("internet_required_dialog"),
        icon = {
            Icon(
                imageVector = Icons.Default.WifiOff,
                contentDescription = "No internet connection",
                tint = StatusWarning,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Text(
                text = stringResource(R.string.internet_required_title, mode.title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Text(
                text = stringResource(R.string.internet_required_message, mode.title),
                style = MaterialTheme.typography.bodyMedium,
                color = MutedSteel
            )
        },
        confirmButton = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onTurnOnInternet,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CyanMaster,
                        contentColor = StudioObsidian
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("turn_on_internet_button")
                ) {
                    Text(
                        text = stringResource(R.string.action_turn_on_internet),
                        fontWeight = FontWeight.SemiBold
                    )
                }
                OutlinedButton(
                    onClick = onUseFreeHd,
                    border = androidx.compose.foundation.BorderStroke(1.dp, StudioBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_use_free_hd_button")
                ) {
                    Text(
                        text = stringResource(R.string.action_use_free_hd),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("dismiss_internet_dialog_button")
                    ) {
                        Text(
                            text = stringResource(R.string.action_cancel_dialog),
                            color = MutedSteel
                        )
                    }
                }
            }
        }
    )
}

@Composable
private fun ExitConfirmationDialog(
    isProcessing: Boolean,
    onConfirmExit: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioSlate,
        modifier = Modifier.testTag("exit_confirmation_dialog"),
        icon = {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ExitToApp,
                contentDescription = stringResource(R.string.exit_confirm_title),
                tint = CyanMaster,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Text(
                text = stringResource(R.string.exit_confirm_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Text(
                text = stringResource(
                    if (isProcessing) {
                        R.string.exit_confirm_processing_message
                    } else {
                        R.string.exit_confirm_message
                    }
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MutedSteel
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirmExit,
                colors = ButtonDefaults.buttonColors(
                    containerColor = CyanMaster,
                    contentColor = StudioObsidian
                ),
                modifier = Modifier.testTag("confirm_exit_button")
            ) {
                Text(
                    text = stringResource(R.string.action_exit),
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("cancel_exit_button")
            ) {
                Text(
                    text = stringResource(R.string.action_stay),
                    color = MutedSteel
                )
            }
        }
    )
}
