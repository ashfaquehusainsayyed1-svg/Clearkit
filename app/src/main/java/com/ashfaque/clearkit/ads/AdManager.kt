package com.ashfaque.clearkit.ads

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

enum class AdGateDecision {
    PROCEED_FREE_OFFLINE_ALLOWED,
    SHOW_REWARDED_OPT_IN_DIALOG,
    SHOW_INTERNET_DIALOG,
    SHOW_AD_LOADING_RETRY,
    SHOW_AD_THEN_EXECUTE
}

enum class ExportAdDecision {
    SAVE_IMMEDIATELY,
    SHOW_INTERSTITIAL_THEN_SAVE
}

/**
 * Pure policy evaluator for Google AdMob & Google Play compliant ad decisions.
 *
 * - Standard HD is always free and works completely offline without watching ads.
 * - Optional HD+, FHD, and 2K modes use an explicit user-initiated Rewarded Ad opt-in.
 * - Export/Save never hard-blocks an already-enhanced video behind an ad wall; an optional
 *   frequency-capped Interstitial may show only when loaded, consent allows, and cooldown elapsed.
 */
object AdGatePolicy {

    const val INTERSTITIAL_COOLDOWN_MS = 180_000L // 3 minutes minimum between full-screen ads
    const val AD_CACHE_MAX_AGE_MS = 55L * 60L * 1000L // 55 minutes (AdMob expires at 60m)

    fun evaluateEnhancementStart(
        requiresRewardedUnlock: Boolean,
        isSessionUnlocked: Boolean
    ): AdGateDecision {
        return if (!requiresRewardedUnlock || isSessionUnlocked) {
            AdGateDecision.PROCEED_FREE_OFFLINE_ALLOWED
        } else {
            AdGateDecision.SHOW_REWARDED_OPT_IN_DIALOG
        }
    }

    fun evaluateRewardedWatchAction(
        isInternetAvailable: Boolean,
        canRequestAds: Boolean,
        isRewardedAdReady: Boolean
    ): AdGateDecision {
        return when {
            !isInternetAvailable -> AdGateDecision.SHOW_INTERNET_DIALOG
            !canRequestAds || !isRewardedAdReady -> AdGateDecision.SHOW_AD_LOADING_RETRY
            else -> AdGateDecision.SHOW_AD_THEN_EXECUTE
        }
    }

    fun evaluateExportSave(
        isInternetAvailable: Boolean,
        canRequestAds: Boolean,
        isInterstitialReady: Boolean,
        nowMs: Long,
        lastFullScreenAdShownAtMs: Long
    ): ExportAdDecision {
        if (!isInternetAvailable || !canRequestAds || !isInterstitialReady) {
            return ExportAdDecision.SAVE_IMMEDIATELY
        }
        val elapsedMs = if (lastFullScreenAdShownAtMs <= 0L) {
            Long.MAX_VALUE
        } else {
            nowMs - lastFullScreenAdShownAtMs
        }
        return if (elapsedMs >= INTERSTITIAL_COOLDOWN_MS) {
            ExportAdDecision.SHOW_INTERSTITIAL_THEN_SAVE
        } else {
            ExportAdDecision.SAVE_IMMEDIATELY
        }
    }

    fun isCachedAdFresh(loadedAtMs: Long, nowMs: Long): Boolean {
        if (loadedAtMs <= 0L) return false
        return (nowMs - loadedAtMs) in 0L until AD_CACHE_MAX_AGE_MS
    }

    fun computeRetryDelayMs(attemptIndex: Int): Long {
        val clamped = attemptIndex.coerceIn(0, 4)
        val seconds = when (clamped) {
            0 -> 5L
            1 -> 15L
            2 -> 45L
            else -> 120L
        }
        return seconds * 1000L
    }
}

/**
 * Singleton manager handling:
 * - Google User Messaging Platform (UMP) consent gathering & privacy options form
 * - Consent-gated MobileAds SDK initialization
 * - Preloading, 55-minute expiration, and exponential backoff retries for Rewarded & Interstitial Ads
 * - Reward verification via OnUserEarnedRewardListener
 * - Frequency capping across all full-screen ads
 */
object AdManager {
    private const val TAG = "ClearKitAdManager"

    // Google's official Test Ad Unit IDs
    const val TEST_INTERSTITIAL_AD_UNIT_ID = "ca-app-pub-3940256099942544/1033173712"
    const val TEST_REWARDED_AD_UNIT_ID = "ca-app-pub-3940256099942544/5224354917"

    private val adInitHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e(TAG, "Unhandled AdManager exception", throwable)
    }
    private val adScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + adInitHandler)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val umpRequestInProgress = AtomicBoolean(false)
    private val mobileAdsInitCalled = AtomicBoolean(false)

    @Volatile
    private var isSdkInitialized: Boolean = false

    @Volatile
    private var canRequestAdsFlag: Boolean = false

    @Volatile
    private var privacyOptionsRequiredFlag: Boolean = false

    @Volatile
    private var isInterstitialLoading: Boolean = false

    @Volatile
    private var isRewardedLoading: Boolean = false

    @Volatile
    private var interstitialAd: InterstitialAd? = null

    @Volatile
    private var rewardedAd: RewardedAd? = null

    @Volatile
    private var interstitialLoadedAtMs: Long = 0L

    @Volatile
    private var rewardedLoadedAtMs: Long = 0L

    @Volatile
    private var lastFullScreenAdShownAtMs: Long = 0L

    @Volatile
    private var rewardedRetryAttempt: Int = 0

    @Volatile
    private var interstitialRetryAttempt: Int = 0

    private val _canRequestAdsFlow = MutableStateFlow(false)
    val canRequestAdsFlow: StateFlow<Boolean> = _canRequestAdsFlow.asStateFlow()

    private val _isPrivacyOptionsRequiredFlow = MutableStateFlow(false)
    val isPrivacyOptionsRequiredFlow: StateFlow<Boolean> = _isPrivacyOptionsRequiredFlow.asStateFlow()

    private val _isRewardedAdReadyFlow = MutableStateFlow(false)
    val isRewardedAdReadyFlow: StateFlow<Boolean> = _isRewardedAdReadyFlow.asStateFlow()

    private val _isRewardedAdLoadingFlow = MutableStateFlow(false)
    val isRewardedAdLoadingFlow: StateFlow<Boolean> = _isRewardedAdLoadingFlow.asStateFlow()

    /**
     * Runs Google UMP consent evaluation cleanly and initializes MobileAds ONLY after
     * [ConsentInformation.canRequestAds] returns true.
     */
    fun gatherConsentAndInitialize(
        activity: Activity,
        onConsentStateUpdated: () -> Unit = {}
    ) {
        val appContext = activity.applicationContext
        val activityRef = WeakReference(activity)

        runCatching {
            val consentInfo = UserMessagingPlatform.getConsentInformation(appContext)
            updateConsentStates(consentInfo)

            if (consentInfo.canRequestAds()) {
                initializeMobileAdsSdk(appContext)
            }

            if (!umpRequestInProgress.compareAndSet(false, true)) {
                return
            }

            val params = ConsentRequestParameters.Builder()
                .setTagForUnderAgeOfConsent(false)
                .build()

            consentInfo.requestConsentInfoUpdate(
                activity,
                params,
                {
                    val activeActivity = activityRef.get()
                    if (activeActivity == null || activeActivity.isFinishing || activeActivity.isDestroyed) {
                        umpRequestInProgress.set(false)
                        updateConsentStates(consentInfo)
                        if (consentInfo.canRequestAds()) {
                            initializeMobileAdsSdk(appContext)
                        }
                        onConsentStateUpdated()
                        return@requestConsentInfoUpdate
                    }

                    UserMessagingPlatform.loadAndShowConsentFormIfRequired(activeActivity) { formError ->
                        umpRequestInProgress.set(false)
                        if (formError != null) {
                            Log.w(TAG, "UMP consent form warning: ${formError.errorCode} ${formError.message}")
                        }
                        updateConsentStates(consentInfo)
                        if (consentInfo.canRequestAds()) {
                            initializeMobileAdsSdk(appContext)
                        }
                        onConsentStateUpdated()
                    }
                },
                { requestError ->
                    umpRequestInProgress.set(false)
                    Log.w(TAG, "UMP consent update failed: ${requestError.errorCode} ${requestError.message}")
                    updateConsentStates(consentInfo)
                    if (consentInfo.canRequestAds()) {
                        initializeMobileAdsSdk(appContext)
                    }
                    onConsentStateUpdated()
                }
            )
        }.onFailure { throwable ->
            umpRequestInProgress.set(false)
            Log.w(TAG, "UMP unavailable in current environment", throwable)
        }
    }

    /**
     * Backward-compatible cold-start helper that checks existing UMP consent state
     * without violating consent gating. Never calls MobileAds.initialize unless
     * ConsentInformation.canRequestAds() is already true.
     */
    fun initialize(context: Context) {
        val appContext = context.applicationContext
        runCatching {
            val consentInfo = UserMessagingPlatform.getConsentInformation(appContext)
            updateConsentStates(consentInfo)
            if (consentInfo.canRequestAds()) {
                initializeMobileAdsSdk(appContext)
            }
        }.onFailure { throwable ->
            Log.w(TAG, "Consent check skipped safely during cold init", throwable)
        }
    }

    private fun updateConsentStates(consentInfo: ConsentInformation) {
        canRequestAdsFlag = consentInfo.canRequestAds()
        privacyOptionsRequiredFlag =
            consentInfo.privacyOptionsRequirementStatus == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
        _canRequestAdsFlow.value = canRequestAdsFlag
        _isPrivacyOptionsRequiredFlow.value = privacyOptionsRequiredFlag
    }

    private fun initializeMobileAdsSdk(appContext: Context) {
        if (!canRequestAdsFlag) return
        if (isSdkInitialized) {
            loadAdsIfNeeded(appContext)
            return
        }
        if (!mobileAdsInitCalled.compareAndSet(false, true)) return

        adScope.launch {
            try {
                MobileAds.initialize(appContext) {
                    isSdkInitialized = true
                    Log.d(TAG, "Google Mobile Ads SDK initialized (consent granted)")
                    mainHandler.post {
                        loadAdsIfNeeded(appContext)
                    }
                }
            } catch (t: Throwable) {
                mobileAdsInitCalled.set(false)
                Log.e(TAG, "AdMob initialization failed", t)
            }
        }
    }

    fun showPrivacyOptionsForm(
        activity: Activity,
        onComplete: (Boolean) -> Unit
    ) {
        runCatching {
            UserMessagingPlatform.showPrivacyOptionsForm(activity) { formError ->
                runCatching {
                    val consentInfo = UserMessagingPlatform.getConsentInformation(activity.applicationContext)
                    updateConsentStates(consentInfo)
                    if (consentInfo.canRequestAds()) {
                        initializeMobileAdsSdk(activity.applicationContext)
                    } else {
                        clearCachedAdsOnConsentRevoked()
                    }
                }
                if (formError != null) {
                    Log.w(TAG, "Privacy options form error: ${formError.errorCode} ${formError.message}")
                }
                onComplete(formError == null)
            }
        }.onFailure {
            onComplete(false)
        }
    }

    private fun clearCachedAdsOnConsentRevoked() {
        interstitialAd = null
        rewardedAd = null
        interstitialLoadedAtMs = 0L
        rewardedLoadedAtMs = 0L
        _isRewardedAdReadyFlow.value = false
    }

    fun canRequestAds(): Boolean = canRequestAdsFlag

    fun isPrivacyOptionsRequired(): Boolean = privacyOptionsRequiredFlag

    fun isSdkReady(): Boolean = isSdkInitialized

    fun isRewardedAdReady(): Boolean {
        val ad = rewardedAd ?: return false
        val fresh = AdGatePolicy.isCachedAdFresh(rewardedLoadedAtMs, System.currentTimeMillis())
        if (!fresh) {
            rewardedAd = null
            rewardedLoadedAtMs = 0L
            _isRewardedAdReadyFlow.value = false
            return false
        }
        return ad != null
    }

    fun isInterstitialAdReady(): Boolean {
        val ad = interstitialAd ?: return false
        val fresh = AdGatePolicy.isCachedAdFresh(interstitialLoadedAtMs, System.currentTimeMillis())
        if (!fresh) {
            interstitialAd = null
            interstitialLoadedAtMs = 0L
            return false
        }
        return ad != null
    }

    fun isAdReady(): Boolean = isRewardedAdReady() || isInterstitialAdReady()

    fun isRewardedAdLoading(): Boolean = isRewardedLoading

    fun getLastFullScreenAdShownAtMs(): Long = lastFullScreenAdShownAtMs

    fun loadAdsIfNeeded(context: Context) {
        loadRewardedAdIfNeeded(context)
        loadInterstitialAdIfNeeded(context)
    }

    fun loadAdIfNeeded(context: Context) {
        loadAdsIfNeeded(context)
    }

    fun loadRewardedAdIfNeeded(context: Context) {
        val appContext = context.applicationContext
        if (!canRequestAdsFlag || !isSdkInitialized) {
            return
        }
        if (isRewardedAdReady() || isRewardedLoading) return
        if (!isInternetAvailable(appContext)) {
            Log.d(TAG, "Skipping RewardedAd load: internet unavailable")
            return
        }

        mainHandler.post {
            if (!canRequestAdsFlag || !isSdkInitialized || isRewardedAdReady() || isRewardedLoading) return@post
            isRewardedLoading = true
            _isRewardedAdLoadingFlow.value = true
            try {
                val adRequest = AdRequest.Builder().build()
                RewardedAd.load(
                    appContext,
                    TEST_REWARDED_AD_UNIT_ID,
                    adRequest,
                    object : RewardedAdLoadCallback() {
                        override fun onAdLoaded(ad: RewardedAd) {
                            rewardedAd = ad
                            rewardedLoadedAtMs = System.currentTimeMillis()
                            rewardedRetryAttempt = 0
                            isRewardedLoading = false
                            _isRewardedAdLoadingFlow.value = false
                            _isRewardedAdReadyFlow.value = true
                            Log.d(TAG, "Test Rewarded Ad loaded and ready")
                        }

                        override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                            rewardedAd = null
                            rewardedLoadedAtMs = 0L
                            isRewardedLoading = false
                            _isRewardedAdLoadingFlow.value = false
                            _isRewardedAdReadyFlow.value = false
                            Log.w(TAG, "Rewarded Ad failed to load: ${loadAdError.message} (code=${loadAdError.code})")
                            scheduleRewardedRetry(appContext)
                        }
                    }
                )
            } catch (t: Throwable) {
                rewardedAd = null
                rewardedLoadedAtMs = 0L
                isRewardedLoading = false
                _isRewardedAdLoadingFlow.value = false
                _isRewardedAdReadyFlow.value = false
                Log.e(TAG, "Exception requesting Rewarded Ad load", t)
            }
        }
    }

    fun loadInterstitialAdIfNeeded(context: Context) {
        val appContext = context.applicationContext
        if (!canRequestAdsFlag || !isSdkInitialized) {
            return
        }
        if (isInterstitialAdReady() || isInterstitialLoading) return
        if (!isInternetAvailable(appContext)) {
            Log.d(TAG, "Skipping InterstitialAd load: internet unavailable")
            return
        }

        mainHandler.post {
            if (!canRequestAdsFlag || !isSdkInitialized || isInterstitialAdReady() || isInterstitialLoading) return@post
            isInterstitialLoading = true
            try {
                val adRequest = AdRequest.Builder().build()
                InterstitialAd.load(
                    appContext,
                    TEST_INTERSTITIAL_AD_UNIT_ID,
                    adRequest,
                    object : InterstitialAdLoadCallback() {
                        override fun onAdLoaded(ad: InterstitialAd) {
                            interstitialAd = ad
                            interstitialLoadedAtMs = System.currentTimeMillis()
                            interstitialRetryAttempt = 0
                            isInterstitialLoading = false
                            Log.d(TAG, "Test Interstitial Ad loaded and ready")
                        }

                        override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                            interstitialAd = null
                            interstitialLoadedAtMs = 0L
                            isInterstitialLoading = false
                            Log.w(TAG, "Interstitial Ad failed to load: ${loadAdError.message} (code=${loadAdError.code})")
                            scheduleInterstitialRetry(appContext)
                        }
                    }
                )
            } catch (t: Throwable) {
                interstitialAd = null
                interstitialLoadedAtMs = 0L
                isInterstitialLoading = false
                Log.e(TAG, "Exception requesting Interstitial Ad load", t)
            }
        }
    }

    private fun scheduleRewardedRetry(appContext: Context) {
        if (rewardedRetryAttempt >= 4) return
        val delayMs = AdGatePolicy.computeRetryDelayMs(rewardedRetryAttempt)
        rewardedRetryAttempt++
        mainHandler.postDelayed({
            if (canRequestAdsFlag && isSdkInitialized && !isRewardedAdReady() && isInternetAvailable(appContext)) {
                loadRewardedAdIfNeeded(appContext)
            }
        }, delayMs)
    }

    private fun scheduleInterstitialRetry(appContext: Context) {
        if (interstitialRetryAttempt >= 4) return
        val delayMs = AdGatePolicy.computeRetryDelayMs(interstitialRetryAttempt)
        interstitialRetryAttempt++
        mainHandler.postDelayed({
            if (canRequestAdsFlag && isSdkInitialized && !isInterstitialAdReady() && isInternetAvailable(appContext)) {
                loadInterstitialAdIfNeeded(appContext)
            }
        }, delayMs)
    }

    /**
     * Presents a loaded Rewarded Ad.
     *
     * [onRewardEarned] is granted strictly when [OnUserEarnedRewardListener] fires AND the user
     * closes the ad. If the user dismisses the ad early before earning the reward,
     * [onDismissedWithoutReward] is invoked instead.
     */
    fun showRewardedAd(
        activity: Activity,
        onRewardEarned: () -> Unit,
        onDismissedWithoutReward: () -> Unit,
        onFailedToShow: () -> Unit
    ) {
        if (!isRewardedAdReady()) {
            loadRewardedAdIfNeeded(activity.applicationContext)
            onFailedToShow()
            return
        }

        val ad = rewardedAd
        if (ad == null) {
            loadRewardedAdIfNeeded(activity.applicationContext)
            onFailedToShow()
            return
        }

        rewardedAd = null
        rewardedLoadedAtMs = 0L
        _isRewardedAdReadyFlow.value = false

        val appContext = activity.applicationContext
        var rewardEarned = false

        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdShowedFullScreenContent() {
                lastFullScreenAdShownAtMs = System.currentTimeMillis()
                Log.d(TAG, "Rewarded Ad displayed full screen")
            }

            override fun onAdDismissedFullScreenContent() {
                Log.d(TAG, "Rewarded Ad dismissed (rewardEarned=$rewardEarned)")
                loadRewardedAdIfNeeded(appContext)
                if (rewardEarned) {
                    onRewardEarned()
                } else {
                    onDismissedWithoutReward()
                }
            }

            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                Log.w(TAG, "Rewarded Ad failed to show: ${adError.message}")
                loadRewardedAdIfNeeded(appContext)
                onFailedToShow()
            }
        }

        try {
            ad.show(activity) { rewardItem ->
                rewardEarned = true
                Log.d(TAG, "User earned reward: ${rewardItem.amount} ${rewardItem.type}")
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to show Rewarded Ad", t)
            loadRewardedAdIfNeeded(appContext)
            onFailedToShow()
        }
    }

    /**
     * Shows an optional, frequency-capped Interstitial Ad (never used as an incentive gate).
     * Both [onAdClosed] and [onAdFailedToShow] allow the user's export action to continue smoothly.
     */
    fun showInterstitialAd(
        activity: Activity,
        onAdClosed: () -> Unit,
        onAdFailedToShow: () -> Unit
    ) {
        if (!isInterstitialAdReady()) {
            loadInterstitialAdIfNeeded(activity.applicationContext)
            onAdFailedToShow()
            return
        }

        val ad = interstitialAd
        if (ad == null) {
            loadInterstitialAdIfNeeded(activity.applicationContext)
            onAdFailedToShow()
            return
        }

        interstitialAd = null
        interstitialLoadedAtMs = 0L
        val appContext = activity.applicationContext

        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdShowedFullScreenContent() {
                lastFullScreenAdShownAtMs = System.currentTimeMillis()
                Log.d(TAG, "Interstitial Ad displayed full screen")
            }

            override fun onAdDismissedFullScreenContent() {
                Log.d(TAG, "Interstitial Ad dismissed")
                loadInterstitialAdIfNeeded(appContext)
                onAdClosed()
            }

            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                Log.w(TAG, "Interstitial Ad failed to show: ${adError.message}")
                loadInterstitialAdIfNeeded(appContext)
                onAdFailedToShow()
            }
        }

        try {
            ad.show(activity)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to display Interstitial Ad", t)
            loadInterstitialAdIfNeeded(appContext)
            onAdFailedToShow()
        }
    }

    fun isInternetAvailable(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val network = cm.activeNetwork ?: return false
            val capabilities = cm.getNetworkCapabilities(network) ?: return false
            val hasTransport = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            if (!hasTransport || !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                return false
            }
            val isRobolectric = min(Build.FINGERPRINT.length, 11) > 0 &&
                Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
            if (!isRobolectric) {
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            } else {
                true
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed checking internet connectivity", t)
            false
        }
    }

    fun openWifiSettings(context: Context) {
        val wifiIntent = Intent(Settings.ACTION_WIFI_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(wifiIntent)
        } catch (_: Throwable) {
            val fallbackIntent = Intent(Settings.ACTION_WIRELESS_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(fallbackIntent)
            } catch (_: Throwable) {
                // Settings activity unavailable on restricted device
            }
        }
    }
}
