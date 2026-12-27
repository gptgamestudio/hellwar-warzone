package com.example.game.ads

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.example.BuildConfig
import com.example.game.network.SafeLog
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.google.android.gms.ads.rewarded.ServerSideVerificationOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

object AdMobManager {
    private const val TAG = "AdMobManager"

    // Google Official Sample Test IDs (used exclusively in debug builds)
    const val TEST_ADMOB_APP_ID = "ca-app-pub-3940256099942544~3347511713"
    const val TEST_BANNER_AD_UNIT_ID = "ca-app-pub-3940256099942544/6300978111"
    const val TEST_INTERSTITIAL_AD_UNIT_ID = "ca-app-pub-3940256099942544/1033173712"
    const val TEST_REWARDED_AD_UNIT_ID = "ca-app-pub-3940256099942544/5224354917"

    // Production AdMob IDs configured for hellwar-warzone (com.hellwar.game) — used exclusively in release builds
    const val PROD_ADMOB_APP_ID = "ca-app-pub-9786472984542330~8764530303"
    const val PROD_BANNER_AD_UNIT_ID = "ca-app-pub-9786472984542330/7032646237"
    const val PROD_INTERSTITIAL_AD_UNIT_ID = "ca-app-pub-9786472984542330/7625553507"
    const val PROD_REWARDED_AD_UNIT_ID = "ca-app-pub-9786472984542330/9371034967"
    const val APP_ADS_TXT_RECORD = "google.com, pub-9786472984542330, DIRECT, f08c47fec0942fa0"

    // Build-variant resolved IDs from BuildConfig (test IDs in debug, production IDs in release)
    val ADMOB_APP_ID: String get() = BuildConfig.ADMOB_APP_ID
    val BANNER_AD_UNIT_ID: String get() = BuildConfig.ADMOB_BANNER_AD_UNIT_ID
    val INTERSTITIAL_AD_UNIT_ID: String get() = BuildConfig.ADMOB_INTERSTITIAL_AD_UNIT_ID
    val REWARDED_AD_UNIT_ID: String get() = BuildConfig.ADMOB_REWARDED_AD_UNIT_ID

    const val REWARDED_CREDITS_BONUS = 1000
    private const val INTERSTITIAL_COOLDOWN_MS = 60_000L
    private const val MAX_RETRY_ATTEMPTS = 4
    private const val BASE_RETRY_DELAY_MS = 4_000L

    private val initialized = AtomicBoolean(false)
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    @Volatile
    private var sdkInitializerForTest: ((Context, () -> Unit) -> Unit)? = null

    @Volatile
    private var adRequestLoaderOverrideForTest: ((String) -> Unit)? = null

    internal interface InterstitialAdHandle {
        fun setFullScreenContentCallback(callback: FullScreenContentCallback?)
        fun show(activity: Activity)
    }

    internal interface RewardedAdHandle {
        fun setServerSideVerificationOptions(options: ServerSideVerificationOptions)
        fun setFullScreenContentCallback(callback: FullScreenContentCallback?)
        fun show(activity: Activity, onUserEarnedReward: (Int) -> Unit)
    }

    private enum class ActiveFullScreenKind {
        NONE,
        INTERSTITIAL,
        REWARDED
    }

    private val stateLock = Any()

    @Volatile
    private var clockElapsedMsProvider: () -> Long = { SystemClock.elapsedRealtime() }

    @Volatile
    private var interstitialAd: InterstitialAdHandle? = null
    @Volatile
    private var inFlightInterstitialAd: InterstitialAdHandle? = null
    private val isInterstitialLoading = AtomicBoolean(false)
    @Volatile
    private var interstitialRetryAttempt: Int = 0

    @Volatile
    private var rewardedAd: RewardedAdHandle? = null
    @Volatile
    private var inFlightRewardedAd: RewardedAdHandle? = null
    private val isRewardedLoading = AtomicBoolean(false)
    @Volatile
    private var rewardedRetryAttempt: Int = 0

    @Volatile
    private var lastInterstitialShownMs: Long = 0L

    private val activeFullScreenShowToken = AtomicLong(0L)
    private val activeFullScreenStartedElapsedMs = AtomicLong(0L)
    private var activeFullScreenKind: ActiveFullScreenKind = ActiveFullScreenKind.NONE
    @Volatile
    private var activeFullScreenActivityRef: WeakReference<Activity>? = null
    internal const val STUCK_FULLSCREEN_RESET_GRACE_MS = 1_500L

    private val _isSdkInitialized = MutableStateFlow(false)
    val isSdkInitialized: StateFlow<Boolean> = _isSdkInitialized.asStateFlow()

    private val _isInterstitialReady = MutableStateFlow(false)
    val isInterstitialReady: StateFlow<Boolean> = _isInterstitialReady.asStateFlow()

    private val _isRewardedReady = MutableStateFlow(false)
    val isRewardedReady: StateFlow<Boolean> = _isRewardedReady.asStateFlow()

    private val _isRewardedFetching = MutableStateFlow(false)
    val isRewardedFetching: StateFlow<Boolean> = _isRewardedFetching.asStateFlow()

    private val _isFullScreenAdShowing = MutableStateFlow(false)
    val isFullScreenAdShowing: StateFlow<Boolean> = _isFullScreenAdShowing.asStateFlow()

    private val _lastRewardedError = MutableStateFlow<String?>(null)
    val lastRewardedError: StateFlow<String?> = _lastRewardedError.asStateFlow()

    fun initialize(context: Context, testDeviceIds: List<String> = emptyList()) {
        if (!AdConsentManager.canRequestAds.value) {
            SafeLog.d(TAG, "MobileAds initialization deferred until user ad consent permits requests")
            return
        }
        if (!initialized.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        try {
            if (BuildConfig.DEBUG) {
                val mergedTestIds = (listOf(AdRequest.DEVICE_ID_EMULATOR) + testDeviceIds)
                    .filter { it.isNotBlank() }
                    .distinct()
                MobileAds.setRequestConfiguration(
                    RequestConfiguration.Builder()
                        .setTestDeviceIds(mergedTestIds)
                        .build()
                )
            }

            val testInit = sdkInitializerForTest
            if (testInit != null) {
                testInit(appContext) {
                    _isSdkInitialized.value = true
                    loadInterstitial(appContext, resetRetry = true)
                    loadRewarded(appContext, resetRetry = true)
                }
            } else {
                MobileAds.initialize(appContext) {
                    _isSdkInitialized.value = true
                    mainHandler.post {
                        loadInterstitial(appContext, resetRetry = true)
                        loadRewarded(appContext, resetRetry = true)
                    }
                }
            }
        } catch (t: Throwable) {
            initialized.set(false)
            SafeLog.w(TAG, "MobileAds SDK initialization skipped or unavailable (${SafeLog.safeThrowableSummary(t)})")
        }
    }

    /**
     * Re-triggers ad preloading after network recovery, consent approval, or UI resume.
     */
    fun ensureAdsLoaded(context: Context) {
        if (!AdConsentManager.canRequestAds.value) {
            SafeLog.d(TAG, "Ad preload blocked: consent not yet granted")
            return
        }
        val appContext = context.applicationContext
        if (!initialized.get()) {
            initialize(appContext)
            return
        }
        if (interstitialAd == null && !isInterstitialLoading.get()) {
            loadInterstitial(appContext, resetRetry = true)
        }
        if (rewardedAd == null && !isRewardedLoading.get()) {
            loadRewarded(appContext, resetRetry = true)
        }
    }

    fun buildAdRequest(): AdRequest = AdRequest.Builder().build()

    fun loadInterstitial(context: Context, resetRetry: Boolean = false) {
        if (!AdConsentManager.canRequestAds.value) return
        if (resetRetry) interstitialRetryAttempt = 0
        if (interstitialAd != null || !isInterstitialLoading.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        val testLoader = adRequestLoaderOverrideForTest
        if (testLoader != null) {
            testLoader(INTERSTITIAL_AD_UNIT_ID)
            isInterstitialLoading.set(false)
            return
        }
        mainHandler.post {
            if (!AdConsentManager.canRequestAds.value) {
                isInterstitialLoading.set(false)
                return@post
            }
            try {
                InterstitialAd.load(
                    appContext,
                    INTERSTITIAL_AD_UNIT_ID,
                    buildAdRequest(),
                    object : InterstitialAdLoadCallback() {
                        override fun onAdLoaded(ad: InterstitialAd) {
                            synchronized(stateLock) {
                                interstitialAd = wrapInterstitialAd(ad)
                                interstitialRetryAttempt = 0
                                _isInterstitialReady.value = true
                            }
                            isInterstitialLoading.set(false)
                        }

                        override fun onAdFailedToLoad(error: LoadAdError) {
                            synchronized(stateLock) {
                                if (inFlightInterstitialAd == null) {
                                    interstitialAd = null
                                    _isInterstitialReady.value = false
                                }
                            }
                            isInterstitialLoading.set(false)
                            SafeLog.w(TAG, "Interstitial failed to load (code=${error.code}): ${error.message}")
                            scheduleInterstitialRetry(appContext)
                        }
                    }
                )
            } catch (t: Throwable) {
                isInterstitialLoading.set(false)
                _isInterstitialReady.value = false
                SafeLog.w(TAG, "Interstitial load threw (${SafeLog.safeThrowableSummary(t)})")
            }
        }
    }

    private fun scheduleInterstitialRetry(appContext: Context) {
        if (!AdConsentManager.canRequestAds.value) return
        val attempt = interstitialRetryAttempt
        if (attempt >= MAX_RETRY_ATTEMPTS) return
        interstitialRetryAttempt = attempt + 1
        val delayMs = BASE_RETRY_DELAY_MS * (1L shl attempt)
        mainHandler.postDelayed({
            if (interstitialAd == null && AdConsentManager.canRequestAds.value) {
                loadInterstitial(appContext, resetRetry = false)
            }
        }, delayMs)
    }

    fun showInterstitialIfReady(
        activity: Activity?,
        onContinue: () -> Unit
    ) {
        if (!AdConsentManager.canRequestAds.value) {
            onContinue()
            return
        }
        val now = clockElapsedMsProvider()
        val currentAd: InterstitialAdHandle?
        val showToken: Long
        val cooldownPassed = lastInterstitialShownMs == 0L || (now - lastInterstitialShownMs) >= INTERSTITIAL_COOLDOWN_MS

        synchronized(stateLock) {
            val candidate = interstitialAd
            if (activity == null || activity.isFinishing || activity.isDestroyed || candidate == null || !cooldownPassed || _isFullScreenAdShowing.value) {
                currentAd = null
                showToken = 0L
            } else {
                currentAd = candidate
                inFlightInterstitialAd = candidate
                showToken = activeFullScreenShowToken.incrementAndGet()
                activeFullScreenKind = ActiveFullScreenKind.INTERSTITIAL
                activeFullScreenActivityRef = WeakReference(activity)
                activeFullScreenStartedElapsedMs.set(now)
                _isFullScreenAdShowing.value = true
            }
        }

        if (currentAd == null || activity == null) {
            if (activity != null && interstitialAd == null) {
                loadInterstitial(activity.applicationContext, resetRetry = true)
            }
            onContinue()
            return
        }

        val appContext = activity.applicationContext
        val callbackHandled = AtomicBoolean(false)

        fun finishInterstitial(invokeContinue: Boolean) {
            // Identity-scoped cleanup: always clear THIS consumed ad even if a resume/destroy bumped showToken,
            // and never clear a newer ad instance that has since been loaded into interstitialAd.
            clearConsumedInterstitialIfMatches(currentAd)
            // Token-scoped visibility cleanup: never disturb a newer fullscreen ad show.
            clearFullScreenVisibilityIfOwned(showToken)
            if (callbackHandled.compareAndSet(false, true)) {
                loadInterstitial(appContext, resetRetry = true)
                if (invokeContinue) {
                    onContinue()
                }
            }
        }

        currentAd.setFullScreenContentCallback(object : FullScreenContentCallback() {
            override fun onAdShowedFullScreenContent() {
                synchronized(stateLock) {
                    if (activeFullScreenShowToken.get() == showToken) {
                        _isFullScreenAdShowing.value = true
                        lastInterstitialShownMs = clockElapsedMsProvider()
                    }
                }
            }

            override fun onAdDismissedFullScreenContent() {
                finishInterstitial(invokeContinue = true)
            }

            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                finishInterstitial(invokeContinue = true)
            }
        })

        try {
            currentAd.show(activity)
        } catch (t: Throwable) {
            SafeLog.w(TAG, "Interstitial show threw (${SafeLog.safeThrowableSummary(t)})")
            finishInterstitial(invokeContinue = true)
        }
    }

    fun loadRewarded(context: Context, resetRetry: Boolean = false) {
        if (!AdConsentManager.canRequestAds.value) return
        if (resetRetry) rewardedRetryAttempt = 0
        if (rewardedAd != null || !isRewardedLoading.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        val testLoader = adRequestLoaderOverrideForTest
        if (testLoader != null) {
            testLoader(REWARDED_AD_UNIT_ID)
            isRewardedLoading.set(false)
            return
        }
        _isRewardedFetching.value = true
        _lastRewardedError.value = null
        mainHandler.post {
            if (!AdConsentManager.canRequestAds.value) {
                isRewardedLoading.set(false)
                _isRewardedFetching.value = false
                return@post
            }
            try {
                RewardedAd.load(
                    appContext,
                    REWARDED_AD_UNIT_ID,
                    buildAdRequest(),
                    object : RewardedAdLoadCallback() {
                        override fun onAdLoaded(ad: RewardedAd) {
                            synchronized(stateLock) {
                                rewardedAd = wrapRewardedAd(ad)
                                rewardedRetryAttempt = 0
                                _isRewardedReady.value = true
                                _lastRewardedError.value = null
                            }
                            isRewardedLoading.set(false)
                            _isRewardedFetching.value = false
                        }

                        override fun onAdFailedToLoad(error: LoadAdError) {
                            synchronized(stateLock) {
                                if (inFlightRewardedAd == null) {
                                    rewardedAd = null
                                    _isRewardedReady.value = false
                                }
                            }
                            isRewardedLoading.set(false)
                            _isRewardedFetching.value = false
                            _lastRewardedError.value = SafeLog.redactText(error.message)
                            SafeLog.w(TAG, "Rewarded failed to load (code=${error.code}): ${error.message}")
                            scheduleRewardedRetry(appContext)
                        }
                    }
                )
            } catch (t: Throwable) {
                isRewardedLoading.set(false)
                _isRewardedFetching.value = false
                _isRewardedReady.value = false
                _lastRewardedError.value = SafeLog.safeThrowableSummary(t)
                SafeLog.w(TAG, "Rewarded load threw (${SafeLog.safeThrowableSummary(t)})")
            }
        }
    }

    private fun scheduleRewardedRetry(appContext: Context) {
        if (!AdConsentManager.canRequestAds.value) return
        val attempt = rewardedRetryAttempt
        if (attempt >= MAX_RETRY_ATTEMPTS) return
        rewardedRetryAttempt = attempt + 1
        val delayMs = BASE_RETRY_DELAY_MS * (1L shl attempt)
        mainHandler.postDelayed({
            if (rewardedAd == null && AdConsentManager.canRequestAds.value) {
                loadRewarded(appContext, resetRetry = false)
            }
        }, delayMs)
    }

    fun buildServerSideVerificationOptions(
        userId: String? = null,
        customData: String? = null
    ): ServerSideVerificationOptions? {
        val cleanUid = userId?.trim()?.takeIf { it.isNotEmpty() }
        val cleanCustom = customData?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanUid == null && cleanCustom == null) return null
        return ServerSideVerificationOptions.Builder().apply {
            if (cleanUid != null) setUserId(cleanUid)
            if (cleanCustom != null) setCustomData(cleanCustom)
        }.build()
    }

    fun showRewardedAd(
        activity: Activity?,
        ssvUserId: String? = null,
        ssvCustomData: String? = null,
        onRewardEarned: (Int) -> Unit,
        onDismissedWithoutReward: () -> Unit = {},
        onUnavailable: () -> Unit = {}
    ) {
        if (!AdConsentManager.canRequestAds.value) {
            onUnavailable()
            return
        }
        val now = clockElapsedMsProvider()
        val currentAd: RewardedAdHandle?
        val showToken: Long

        synchronized(stateLock) {
            val candidate = rewardedAd
            if (activity == null || activity.isFinishing || activity.isDestroyed || candidate == null || _isFullScreenAdShowing.value) {
                currentAd = null
                showToken = 0L
            } else {
                currentAd = candidate
                inFlightRewardedAd = candidate
                showToken = activeFullScreenShowToken.incrementAndGet()
                activeFullScreenKind = ActiveFullScreenKind.REWARDED
                activeFullScreenActivityRef = WeakReference(activity)
                activeFullScreenStartedElapsedMs.set(now)
                _isFullScreenAdShowing.value = true
            }
        }

        if (currentAd == null || activity == null) {
            if (activity != null && rewardedAd == null) {
                loadRewarded(activity.applicationContext, resetRetry = true)
            }
            onUnavailable()
            return
        }

        val appContext = activity.applicationContext
        val rewardGranted = AtomicBoolean(false)
        val callbackHandled = AtomicBoolean(false)

        fun finishRewarded(notifyUnavailable: Boolean) {
            // Identity-scoped cleanup: always clear THIS consumed ad even if a resume/destroy bumped showToken,
            // and never clear a newer ad instance that has since been loaded into rewardedAd.
            clearConsumedRewardedIfMatches(currentAd)
            // Token-scoped visibility cleanup: never disturb a newer fullscreen ad show.
            clearFullScreenVisibilityIfOwned(showToken)
            if (callbackHandled.compareAndSet(false, true)) {
                loadRewarded(appContext, resetRetry = true)
                if (notifyUnavailable) {
                    onUnavailable()
                } else if (!rewardGranted.get()) {
                    onDismissedWithoutReward()
                }
            }
        }

        buildServerSideVerificationOptions(ssvUserId, ssvCustomData)?.let { ssvOptions ->
            currentAd.setServerSideVerificationOptions(ssvOptions)
        }

        currentAd.setFullScreenContentCallback(object : FullScreenContentCallback() {
            override fun onAdShowedFullScreenContent() {
                synchronized(stateLock) {
                    if (activeFullScreenShowToken.get() == showToken) {
                        _isFullScreenAdShowing.value = true
                    }
                }
            }

            override fun onAdDismissedFullScreenContent() {
                finishRewarded(notifyUnavailable = false)
            }

            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                finishRewarded(notifyUnavailable = true)
            }
        })

        try {
            currentAd.show(activity) { _ ->
                if (rewardGranted.compareAndSet(false, true)) {
                    onRewardEarned(REWARDED_CREDITS_BONUS)
                }
            }
        } catch (t: Throwable) {
            SafeLog.w(TAG, "Rewarded show threw (${SafeLog.safeThrowableSummary(t)})")
            finishRewarded(notifyUnavailable = true)
        }
    }

    /**
     * Safety reconciliation called when a host Activity resumes.
     * Clears a stuck fullscreen ad flag and its consumed in-flight ad reference if the SDK dropped
     * the dismiss callback or if a recreated Activity instance is resuming after the prior host died.
     */
    fun onHostActivityResumed(
        activity: Activity,
        elapsedRealtimeMs: Long = clockElapsedMsProvider()
    ) {
        val reloadFlags: Pair<Boolean, Boolean>? = synchronized(stateLock) {
            if (!_isFullScreenAdShowing.value) return@synchronized null
            val trackedActivity = activeFullScreenActivityRef?.get()
            val isDifferentActivity = trackedActivity != null && trackedActivity !== activity
            val startedAt = activeFullScreenStartedElapsedMs.get()
            val elapsedSinceStart = if (startedAt > 0L) elapsedRealtimeMs - startedAt else Long.MAX_VALUE
            if (isDifferentActivity || elapsedSinceStart >= STUCK_FULLSCREEN_RESET_GRACE_MS) {
                SafeLog.w(TAG, "Clearing stuck fullscreen ad flag on host activity resume")
                clearStuckFullScreenStateLocked()
            } else {
                null
            }
        }
        if (reloadFlags != null && AdConsentManager.canRequestAds.value) {
            val appContext = activity.applicationContext
            if (reloadFlags.first) loadInterstitial(appContext, resetRetry = true)
            if (reloadFlags.second) loadRewarded(appContext, resetRetry = true)
        }
    }

    /**
     * Clears the fullscreen ad flag and its consumed in-flight ad reference if the Activity hosting
     * the active ad is destroyed (e.g., configuration change or system kill) so a recreated Activity
     * cannot stay frozen or stuck on a consumed single-use ad instance.
     */
    fun onHostActivityDestroyed(activity: Activity) {
        val reloadFlags: Pair<Boolean, Boolean>? = synchronized(stateLock) {
            val trackedActivity = activeFullScreenActivityRef?.get()
            if ((trackedActivity == null || trackedActivity === activity) && _isFullScreenAdShowing.value) {
                clearStuckFullScreenStateLocked()
            } else {
                null
            }
        }
        if (reloadFlags != null && AdConsentManager.canRequestAds.value) {
            val appContext = activity.applicationContext
            if (reloadFlags.first) loadInterstitial(appContext, resetRetry = true)
            if (reloadFlags.second) loadRewarded(appContext, resetRetry = true)
        }
    }

    private fun clearConsumedInterstitialIfMatches(target: InterstitialAdHandle) {
        synchronized(stateLock) {
            clearConsumedInterstitialIfMatchesLocked(target)
        }
    }

    private fun clearConsumedInterstitialIfMatchesLocked(target: InterstitialAdHandle) {
        if (inFlightInterstitialAd === target) {
            inFlightInterstitialAd = null
        }
        if (interstitialAd === target) {
            interstitialAd = null
            _isInterstitialReady.value = false
        }
    }

    private fun clearConsumedRewardedIfMatches(target: RewardedAdHandle) {
        synchronized(stateLock) {
            clearConsumedRewardedIfMatchesLocked(target)
        }
    }

    private fun clearConsumedRewardedIfMatchesLocked(target: RewardedAdHandle) {
        if (inFlightRewardedAd === target) {
            inFlightRewardedAd = null
        }
        if (rewardedAd === target) {
            rewardedAd = null
            _isRewardedReady.value = false
        }
    }

    private fun clearFullScreenVisibilityIfOwned(showToken: Long) {
        synchronized(stateLock) {
            if (activeFullScreenShowToken.get() == showToken) {
                _isFullScreenAdShowing.value = false
                activeFullScreenKind = ActiveFullScreenKind.NONE
                activeFullScreenActivityRef = null
                activeFullScreenStartedElapsedMs.set(0L)
            }
        }
    }

    private fun clearStuckFullScreenStateLocked(): Pair<Boolean, Boolean> {
        val kind = activeFullScreenKind
        activeFullScreenShowToken.incrementAndGet()
        activeFullScreenKind = ActiveFullScreenKind.NONE
        activeFullScreenActivityRef = null
        activeFullScreenStartedElapsedMs.set(0L)
        _isFullScreenAdShowing.value = false

        val staleInterstitial = inFlightInterstitialAd
        if (staleInterstitial != null) {
            clearConsumedInterstitialIfMatchesLocked(staleInterstitial)
        }
        val staleRewarded = inFlightRewardedAd
        if (staleRewarded != null) {
            clearConsumedRewardedIfMatchesLocked(staleRewarded)
        }

        val reloadInterstitial =
            (staleInterstitial != null || kind == ActiveFullScreenKind.INTERSTITIAL) && interstitialAd == null
        val reloadRewarded =
            (staleRewarded != null || kind == ActiveFullScreenKind.REWARDED) && rewardedAd == null
        return reloadInterstitial to reloadRewarded
    }

    private fun wrapInterstitialAd(ad: InterstitialAd): InterstitialAdHandle =
        object : InterstitialAdHandle {
            override fun setFullScreenContentCallback(callback: FullScreenContentCallback?) {
                ad.fullScreenContentCallback = callback
            }

            override fun show(activity: Activity) {
                ad.show(activity)
            }
        }

    private fun wrapRewardedAd(ad: RewardedAd): RewardedAdHandle =
        object : RewardedAdHandle {
            override fun setServerSideVerificationOptions(options: ServerSideVerificationOptions) {
                ad.setServerSideVerificationOptions(options)
            }

            override fun setFullScreenContentCallback(callback: FullScreenContentCallback?) {
                ad.fullScreenContentCallback = callback
            }

            override fun show(activity: Activity, onUserEarnedReward: (Int) -> Unit) {
                ad.show(activity) { rewardItem ->
                    onUserEarnedReward(rewardItem.amount)
                }
            }
        }

    internal fun simulateActiveFullScreenAdForTest(
        activity: Activity,
        startedElapsedMs: Long
    ) {
        synchronized(stateLock) {
            activeFullScreenShowToken.incrementAndGet()
            activeFullScreenKind = ActiveFullScreenKind.NONE
            activeFullScreenActivityRef = WeakReference(activity)
            activeFullScreenStartedElapsedMs.set(startedElapsedMs)
            _isFullScreenAdShowing.value = true
        }
    }

    internal fun setClockForTest(provider: (() -> Long)?) {
        clockElapsedMsProvider = provider ?: { SystemClock.elapsedRealtime() }
    }

    internal fun setInterstitialAdForTest(ad: InterstitialAdHandle?) {
        synchronized(stateLock) {
            interstitialAd = ad
            _isInterstitialReady.value = ad != null
            if (ad != null) {
                interstitialRetryAttempt = 0
                isInterstitialLoading.set(false)
            }
        }
    }

    internal fun setRewardedAdForTest(ad: RewardedAdHandle?) {
        synchronized(stateLock) {
            rewardedAd = ad
            _isRewardedReady.value = ad != null
            if (ad != null) {
                rewardedRetryAttempt = 0
                isRewardedLoading.set(false)
                _isRewardedFetching.value = false
                _lastRewardedError.value = null
            }
        }
    }

    internal fun hasLoadedInterstitialForTest(): Boolean =
        synchronized(stateLock) { interstitialAd != null }

    internal fun hasLoadedRewardedForTest(): Boolean =
        synchronized(stateLock) { rewardedAd != null }

    internal fun hasInFlightInterstitialForTest(): Boolean =
        synchronized(stateLock) { inFlightInterstitialAd != null }

    internal fun hasInFlightRewardedForTest(): Boolean =
        synchronized(stateLock) { inFlightRewardedAd != null }

    internal fun isSameInterstitialLoadedForTest(ad: InterstitialAdHandle): Boolean =
        synchronized(stateLock) { interstitialAd === ad }

    internal fun isSameRewardedLoadedForTest(ad: RewardedAdHandle): Boolean =
        synchronized(stateLock) { rewardedAd === ad }

    internal fun setTestHooksForTest(
        sdkInitializer: ((Context, () -> Unit) -> Unit)? = null,
        adRequestLoader: ((String) -> Unit)? = null
    ) {
        sdkInitializerForTest = sdkInitializer
        adRequestLoaderOverrideForTest = adRequestLoader
    }

    internal fun resetForTest() {
        synchronized(stateLock) {
            sdkInitializerForTest = null
            adRequestLoaderOverrideForTest = null
            clockElapsedMsProvider = { SystemClock.elapsedRealtime() }
            initialized.set(false)
            interstitialAd = null
            inFlightInterstitialAd = null
            rewardedAd = null
            inFlightRewardedAd = null
            isInterstitialLoading.set(false)
            isRewardedLoading.set(false)
            interstitialRetryAttempt = 0
            rewardedRetryAttempt = 0
            lastInterstitialShownMs = 0L
            activeFullScreenShowToken.incrementAndGet()
            activeFullScreenKind = ActiveFullScreenKind.NONE
            activeFullScreenActivityRef = null
            activeFullScreenStartedElapsedMs.set(0L)
            _isSdkInitialized.value = false
            _isInterstitialReady.value = false
            _isRewardedReady.value = false
            _isRewardedFetching.value = false
            _isFullScreenAdShowing.value = false
            _lastRewardedError.value = null
        }
    }
}

tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
