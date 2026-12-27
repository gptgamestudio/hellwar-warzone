package com.example

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.game.ads.AdConsentManager
import com.example.game.ads.AdMobManager
import com.example.game.ads.RewardedAdBackendGateway
import com.example.game.ads.RewardedAdDisplayGateway
import com.example.game.ads.RewardedAdFlowCoordinator
import com.example.game.ads.findActivity
import com.example.game.duel.ai.DuelAiDifficulty
import com.example.game.duel.model.DuelStatBalanceMode
import com.example.game.duel.online.OnlineDuelLobbyScreen
import com.example.game.duel.online.OnlineDuelPlayScreen
import com.example.game.duel.online.OnlineDuelState
import com.example.game.duel.online.OnlineDuelViewModel
import com.example.game.duel.online.OnlineServerConfig
import com.example.game.duel.online.OnlineWebSocketClient
import com.example.game.duel.ui.DuelPlayScreen
import com.example.game.duel.ui.DuelSetupScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import com.example.game.engine.GameMode
import com.example.game.model.EmpireType
import com.example.game.model.HelicopterClass
import com.example.game.model.PlayerProfile
import com.example.game.network.ActiveFlightSession
import com.example.game.network.AdContinueQuota
import com.example.game.network.CampaignProgressionManager
import com.example.game.network.CloudAuthorityRepository
import com.example.game.network.EndlessCheckpoint
import com.example.game.network.EndlessSurvivalRecord
import com.example.game.network.GlobalCampaignState
import com.example.game.network.HangarPersistenceManager
import com.example.game.network.NetworkMonitor
import com.example.game.network.OnlineStatus
import com.example.game.network.PreparedRewardSession
import com.example.game.network.RewardedSettlementOutcome
import com.example.game.network.WarNetCampaignService
import com.example.game.network.attemptAutoSignIn
import com.example.game.network.authStateFlow
import com.example.game.network.signOutFromGoogle
import com.example.game.ui.ConnectionGateScreen
import com.example.game.ui.EndlessTheaterScreen
import com.example.game.ui.GamePlayScreen
import com.example.game.ui.GarageScreen
import com.example.game.ui.LeaderboardScreen
import com.example.game.ui.MainMenuScreen
import com.example.game.ui.SettingsScreen
import com.example.ui.theme.MyApplicationTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch

enum class GameScreen {
    CONNECTION_GATE,
    MAIN_MENU,
    ENDLESS_SELECT,
    GAMEPLAY,
    DUEL_AI_SETUP,
    DUEL_GAMEPLAY,
    ONLINE_DUEL_LOBBY,
    ONLINE_DUEL_GAMEPLAY,
    GARAGE,
    LEADERBOARD,
    SETTINGS
}

class MainActivity : ComponentActivity() {

    private lateinit var networkMonitor: NetworkMonitor
    private var isInGameplayMode: Boolean = false

    internal fun updateScreenOrientation(isGameplay: Boolean) {
        isInGameplayMode = isGameplay
        val targetOrientation = if (isGameplay) {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        if (requestedOrientation != targetOrientation) {
            requestedOrientation = targetOrientation
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        updateScreenOrientation(isGameplay = false)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )

        networkMonitor = NetworkMonitor(applicationContext)
        // Pre-create WebView code-cache subdirectories before UMP/AdMob spins up WebView
        // to avoid Chromium's "Simple Cache Backend: cache directory inaccessible" creation race.
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                ensureWebViewCacheDirs(applicationContext.cacheDir)
            }
            AdConsentManager.gatherConsent(this@MainActivity) { canRequest ->
                if (canRequest) {
                    AdMobManager.initialize(applicationContext)
                }
            }
        }

        setContent {
            MyApplicationTheme {
                val context = LocalContext.current
                val credentialManager = remember(context) { CredentialManager.create(context) }
                val onlineStatus by networkMonitor.status.collectAsState()
                val canRequestAds by AdConsentManager.canRequestAds.collectAsState()
                val isConsentGatheringComplete by AdConsentManager.isConsentGatheringComplete.collectAsState()
                val lastConsentError by AdConsentManager.lastConsentError.collectAsState()
                val lifecycleOwner = LocalLifecycleOwner.current
                val flowUser by remember { Firebase.auth.authStateFlow() }
                    .collectAsStateWithLifecycle(initialValue = Firebase.auth.currentUser)
                var manualAuthTick by remember { mutableIntStateOf(0) }
                var consentRetryCount by remember { mutableIntStateOf(0) }
                var autoSignInJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

                // Initialize/reload AdMob inventory only when online AND user consent permits ads,
                // and recover automatically if cold-start UMP consent failed while offline.
                LaunchedEffect(onlineStatus, canRequestAds, isConsentGatheringComplete, lastConsentError) {
                    if (canRequestAds) {
                        AdMobManager.initialize(applicationContext)
                        if (onlineStatus is OnlineStatus.Connected) {
                            AdMobManager.ensureAdsLoaded(applicationContext)
                        }
                    } else if (onlineStatus is OnlineStatus.Connected &&
                        isConsentGatheringComplete &&
                        !lastConsentError.isNullOrBlank() &&
                        consentRetryCount < 3
                    ) {
                        consentRetryCount++
                        kotlinx.coroutines.delay(1_200L)
                        AdConsentManager.gatherConsent(this@MainActivity) { allowed ->
                            if (allowed) {
                                AdMobManager.initialize(applicationContext)
                            }
                        }
                    }
                }

                // Refresh ad inventory or recover failed consent whenever app returns to foreground
                DisposableEffect(lifecycleOwner, onlineStatus) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME && onlineStatus is OnlineStatus.Connected) {
                            if (AdConsentManager.canRequestAds.value) {
                                AdMobManager.initialize(applicationContext)
                                AdMobManager.ensureAdsLoaded(applicationContext)
                            } else if (AdConsentManager.isConsentGatheringComplete.value &&
                                !AdConsentManager.lastConsentError.value.isNullOrBlank()
                            ) {
                                AdConsentManager.gatherConsent(this@MainActivity) { allowed ->
                                    if (allowed) {
                                        AdMobManager.initialize(applicationContext)
                                    }
                                }
                            }
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose {
                        lifecycleOwner.lifecycle.removeObserver(observer)
                    }
                }

                // Attempt silent auto-sign-in for previously authorized Google users
                LaunchedEffect(Unit) {
                    if (Firebase.auth.currentUser == null) {
                        autoSignInJob = attemptAutoSignIn(
                            context = this@MainActivity,
                            credentialManager = credentialManager,
                            onAuthSuccess = {
                                manualAuthTick++
                                networkMonitor.confirmOnlineFromAuth()
                            },
                            onUnauthenticated = {},
                            scope = lifecycleScope
                        )
                    }
                }

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    contentWindowInsets = WindowInsets.safeDrawing
                ) { innerPadding ->
                    val signedInUser = remember(flowUser, manualAuthTick) {
                        flowUser ?: Firebase.auth.currentUser
                    }
                    if (signedInUser == null || onlineStatus !is OnlineStatus.Connected) {
                        LaunchedEffect(Unit) {
                            updateScreenOrientation(isGameplay = false)
                        }
                        ConnectionGateScreen(
                            onlineStatus = onlineStatus,
                            currentUser = signedInUser,
                            onRetry = { networkMonitor.triggerConnectionVerification() },
                            onEnterGame = {
                                manualAuthTick++
                                networkMonitor.confirmOnlineFromAuth()
                            },
                            onSignInStarted = {
                                autoSignInJob?.cancel()
                                autoSignInJob = null
                            },
                            onAuthSuccess = {
                                manualAuthTick++
                                networkMonitor.confirmOnlineFromAuth()
                            },
                            onSignOut = {
                                signOutFromGoogle(credentialManager, lifecycleScope) {
                                    manualAuthTick++
                                }
                            },
                            modifier = Modifier.padding(innerPadding)
                        )
                    } else {
                        // Key authenticated theater state strictly by UID so account switches reset UI cleanly
                        key(signedInUser.uid) {
                            AuthenticatedGameNavigation(
                                user = signedInUser,
                                onlineStatus = onlineStatus,
                                onRetryConnection = { networkMonitor.triggerConnectionVerification() },
                                onSignOut = {
                                    signOutFromGoogle(credentialManager, lifecycleScope) {
                                        manualAuthTick++
                                    }
                                },
                                onScreenOrientationChange = { isGameplay ->
                                    updateScreenOrientation(isGameplay = isGameplay)
                                },
                                modifier = Modifier.padding(innerPadding)
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val expectedOrientation = if (isInGameplayMode) {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        if (requestedOrientation != expectedOrientation) {
            requestedOrientation = expectedOrientation
        }
    }

    override fun onResume() {
        super.onResume()
        AdMobManager.onHostActivityResumed(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        @Suppress("DEPRECATION")
        val isRunningCritical = level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        if (isRunningCritical || level >= android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE) {
            com.example.game.engine.EnemySpriteAtlas.clearCache(recycleBitmaps = false)
        }
    }

    override fun onDestroy() {
        AdMobManager.onHostActivityDestroyed(this)
        super.onDestroy()
        networkMonitor.cleanup()
    }
}

@Composable
private fun AuthenticatedGameNavigation(
    user: FirebaseUser,
    onlineStatus: OnlineStatus,
    onRetryConnection: () -> Unit,
    onSignOut: () -> Unit,
    onScreenOrientationChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val campaignService = remember(user.uid) {
        WarNetCampaignService.getInstance(context.applicationContext)
    }
    val progressionManager = remember(context) {
        CampaignProgressionManager.getInstance(context.applicationContext)
    }
    val hangarPersistence = remember(context) {
        HangarPersistenceManager.getInstance(context.applicationContext)
    }
    val cloudAuthority = remember(context) {
        CloudAuthorityRepository.getInstance(context.applicationContext)
    }
    val settingsManager = remember(context) {
        com.example.game.network.TacticalSettingsManager.getInstance(context.applicationContext)
    }
    val tacticalSettings by settingsManager.settings.collectAsState()
    val campaignState by campaignService.campaignState.collectAsState()
    val cloudUiState by cloudAuthority.state.collectAsState()

    val displayCallsign = remember(user.uid, user.displayName, campaignState.authenticatedPilotCallsign) {
        user.displayName?.takeIf { it.isNotBlank() }?.uppercase()?.take(18)
            ?: campaignState.authenticatedPilotCallsign
    }

    LaunchedEffect(user.uid) {
        val callsign = user.displayName?.takeIf { it.isNotBlank() }?.uppercase()?.take(18) ?: "VIPER-7"
        campaignService.startObserving(
            userId = user.uid,
            callsign = callsign
        )
        cloudAuthority.startObserving(user.uid)
        campaignService.syncFromCloud(callsign)
    }

    DisposableEffect(user.uid) {
        onDispose {
            campaignService.stopObserving()
            cloudAuthority.stopObserving()
        }
    }

    var currentScreen by rememberSaveable(user.uid) { mutableStateOf(GameScreen.MAIN_MENU) }
    var garageInitialTab by rememberSaveable(user.uid) { mutableIntStateOf(0) }
    var progressionTick by remember { mutableIntStateOf(0) }
    val initialStickyEmpire = remember(user.uid) {
        progressionManager.loadLastEndlessEmpire(user.uid)
            ?: progressionManager.loadActiveFlightSession(user.uid)?.empire
            ?: EmpireType.DRAGON
    }
    var selectedEmpire by rememberSaveable(user.uid) { mutableStateOf(initialStickyEmpire) }
    var activeEndlessSaveEmpire by rememberSaveable(user.uid) { mutableStateOf(initialStickyEmpire) }
    var savedEndlessCheckpoints by remember(user.uid) { mutableStateOf(progressionManager.loadAllEndlessCheckpoints(user.uid)) }
    var savedEndlessCheckpoint by remember(user.uid) { mutableStateOf(progressionManager.loadEndlessCheckpoint(user.uid)) }
    var activeEndlessResumeCheckpoint by remember(user.uid) { mutableStateOf<EndlessCheckpoint?>(null) }
    var localEndlessRecord by remember(user.uid) { mutableStateOf(progressionManager.loadEndlessRecord(user.uid)) }
    var sortieSessionId by rememberSaveable(user.uid) { mutableIntStateOf(0) }
    var duelAiClass by rememberSaveable(user.uid) { mutableStateOf(HelicopterClass.STEALTH) }
    var duelAiDifficulty by rememberSaveable(user.uid) { mutableStateOf(DuelAiDifficulty.VETERAN) }
    var duelBalanceMode by rememberSaveable(user.uid) { mutableStateOf(DuelStatBalanceMode.STANDARDIZED) }
    var duelArenaEmpire by rememberSaveable(user.uid) { mutableStateOf(initialStickyEmpire) }
    var duelSessionId by rememberSaveable(user.uid) { mutableIntStateOf(0) }
    var isGlobalAiFallbackSession by rememberSaveable(user.uid) { mutableStateOf(false) }
    var localHangarCache by remember(user.uid) { mutableStateOf(hangarPersistence.loadState(user.uid)) }
    var adFeedbackMessage by remember { mutableStateOf<String?>(null) }
    var pendingReconnectSession by remember(user.uid) {
        mutableStateOf(
            progressionManager.loadActiveFlightSession(user.uid)?.takeIf { it.wasInterruptedInBattle }
        )
    }

    val onlineDuelViewModel = remember(user.uid) {
        OnlineDuelViewModel(
            transport = OnlineWebSocketClient(allowCleartextLocal = BuildConfig.DEBUG),
            allowCleartextLocal = BuildConfig.DEBUG
        )
    }
    val onlineUiState by onlineDuelViewModel.uiState.collectAsStateWithLifecycle()

    DisposableEffect(user.uid) {
        onDispose {
            onlineDuelViewModel.disposeResources()
        }
    }

    LaunchedEffect(onlineUiState.phase, currentScreen) {
        if (currentScreen == GameScreen.ONLINE_DUEL_LOBBY &&
            (onlineUiState.phase == OnlineDuelState.COUNTDOWN || onlineUiState.phase == OnlineDuelState.ACTIVE)
        ) {
            currentScreen = GameScreen.ONLINE_DUEL_GAMEPLAY
        }
    }

    LaunchedEffect(currentScreen) {
        onScreenOrientationChange(
            currentScreen == GameScreen.GAMEPLAY ||
                currentScreen == GameScreen.DUEL_GAMEPLAY ||
                currentScreen == GameScreen.ONLINE_DUEL_GAMEPLAY
        )
    }

    val effectiveEndlessRecord = remember(localEndlessRecord, cloudUiState.endlessStats) {
        val mergedEmpires = EmpireType.entries.associateWith { emp ->
            val localEmp = localEndlessRecord.progressFor(emp)
            val cloudEmp = cloudUiState.endlessStats.empireStats[emp]
            if (cloudEmp == null) {
                localEmp
            } else {
                val mergedKills = maxOf(localEmp.regularKills, cloudEmp.totalKills)
                val mergedBosses = maxOf(localEmp.bossesDefeated, cloudEmp.bossesDefeated)
                val mergedCycleKills = if (cloudEmp.totalKills > localEmp.regularKills) {
                    cloudEmp.cycleKills.coerceIn(0, 100)
                } else {
                    localEmp.cycleKills.coerceIn(0, 100)
                }
                localEmp.copy(
                    regularKills = mergedKills,
                    cycleKills = mergedCycleKills,
                    bossesDefeated = mergedBosses,
                    highestWave = maxOf(localEmp.highestWave, cloudEmp.highestWave),
                    bestSurvivalScore = maxOf(localEmp.bestSurvivalScore, cloudEmp.bestSurvivalScore),
                    totalWavesCompleted = maxOf(localEmp.totalWavesCompleted, cloudEmp.totalWavesCompleted)
                )
            }
        }
        val uncappedFourEmpireKills = EmpireType.entries.sumOf { mergedEmpires.getValue(it).regularKills.coerceAtLeast(0) }
        val totalBosses = maxOf(
            cloudUiState.endlessStats.totalBossesDefeated,
            EmpireType.entries.sumOf { mergedEmpires.getValue(it).bossesDefeated }
        )
        EndlessSurvivalRecord(
            highestWave = maxOf(
                localEndlessRecord.highestWave,
                cloudUiState.endlessStats.highestWave,
                mergedEmpires.values.maxOfOrNull { it.highestWave } ?: 0
            ),
            bestSurvivalScore = maxOf(
                localEndlessRecord.bestSurvivalScore,
                cloudUiState.endlessStats.bestSurvivalScore,
                mergedEmpires.values.maxOfOrNull { it.bestSurvivalScore } ?: 0
            ),
            totalWavesCompleted = maxOf(
                localEndlessRecord.totalWavesCompleted,
                cloudUiState.endlessStats.totalWavesCompleted,
                mergedEmpires.values.sumOf { it.totalWavesCompleted }
            ),
            totalRegularKills = uncappedFourEmpireKills,
            totalBossesDefeated = totalBosses,
            empireProgress = mergedEmpires
        )
    }

    val effectiveHangarState = remember(cloudUiState, localHangarCache) {
        if (cloudUiState.isLoadedFromCloud || cloudUiState.isLocalFallbackActive) {
            cloudUiState.hangarState
        } else {
            localHangarCache
        }
    }
    val adContinueQuota = remember(cloudUiState, progressionTick, user.uid) {
        if (cloudUiState.isLoadedFromCloud) {
            cloudUiState.toAdContinueQuota()
        } else {
            progressionManager.getAdContinueQuota(user.uid)
        }
    }

    val availableCredits = remember(
        campaignState.credits,
        effectiveHangarState.localBonusCredits,
        effectiveHangarState.creditsSpent
    ) {
        (campaignState.credits.toInt() + effectiveHangarState.localBonusCredits - effectiveHangarState.creditsSpent)
            .coerceAtLeast(0)
    }
    val syncedProfile = remember(
        displayCallsign,
        availableCredits,
        campaignState.highScore,
        effectiveEndlessRecord.bestScoreAcrossEmpires,
        effectiveHangarState
    ) {
        val bestOverallHighScore = maxOf(
            campaignState.highScore,
            effectiveEndlessRecord.bestScoreAcrossEmpires.toLong()
        ).coerceIn(0L, 100_000_000L)
        PlayerProfile(
            callsign = displayCallsign,
            credits = availableCredits,
            highScore = bestOverallHighScore.toInt(),
            selectedHelicopterClass = effectiveHangarState.selectedHelicopterClass,
            selectedSkin = effectiveHangarState.selectedSkin,
            unlockedHelicopters = effectiveHangarState.unlockedHelicopters.toMutableSet(),
            upgradesMap = effectiveHangarState.upgradesByClass.mapValues { (_, up) -> up.copy() }.toMutableMap()
        )
    }

    var lastSyncedLeaderboardScore by remember(user.uid) { mutableStateOf(-1L) }
    LaunchedEffect(
        user.uid,
        onlineStatus,
        campaignState.isServerConnected,
        campaignState.highScore,
        effectiveEndlessRecord.bestScoreAcrossEmpires,
        displayCallsign
    ) {
        if (onlineStatus !is OnlineStatus.Connected || !campaignState.isServerConnected) {
            return@LaunchedEffect
        }
        val targetScore = maxOf(
            campaignState.highScore,
            effectiveEndlessRecord.bestScoreAcrossEmpires.toLong()
        ).coerceIn(0L, 100_000_000L)
        if (targetScore > campaignState.highScore || lastSyncedLeaderboardScore != targetScore) {
            val res = campaignService.syncHighScoreAndLeaderboard(
                highScore = targetScore,
                callsign = displayCallsign
            )
            if (res.isSuccess) {
                lastSyncedLeaderboardScore = targetScore
            }
        }
    }

    val refreshProgression: () -> Unit = {
        savedEndlessCheckpoints = progressionManager.loadAllEndlessCheckpoints(user.uid)
        savedEndlessCheckpoint = progressionManager.loadEndlessCheckpoint(user.uid)
        localEndlessRecord = progressionManager.loadEndlessRecord(user.uid)
        progressionTick++
    }

    // Enforce continuing the exact Endless empire & wave checkpoint where the player left off upon returning online
    LaunchedEffect(
        pendingReconnectSession,
        onlineStatus,
        user.uid
    ) {
        val interrupted = pendingReconnectSession ?: return@LaunchedEffect
        if (onlineStatus !is OnlineStatus.Connected) return@LaunchedEffect

        val resolution = StageContinuationResolver.resolveInterruptedReconnect(
            uid = user.uid,
            session = interrupted,
            progressionManager = progressionManager
        ) ?: return@LaunchedEffect

        selectedEmpire = resolution.targetEmpire
        activeEndlessSaveEmpire = resolution.targetEmpire
        activeEndlessResumeCheckpoint = resolution.endlessCheckpoint
        pendingReconnectSession = null
        sortieSessionId++
        currentScreen = GameScreen.GAMEPLAY
    }

    val rewardedAdCoordinator = remember(user.uid, coroutineScope) {
        RewardedAdFlowCoordinator(
            backend = object : RewardedAdBackendGateway {
                override val currentUserId: String?
                    get() = Firebase.auth.currentUser?.uid ?: user.uid

                override suspend fun prepareSession(rewardType: String): Result<PreparedRewardSession> =
                    cloudAuthority.prepareRewardedSession(rewardType)

                override suspend fun awaitSettlement(nonceId: String): Result<RewardedSettlementOutcome> =
                    cloudAuthority.awaitRewardedSettlement(nonceId)

                override suspend fun syncProfileAfterSupplyDrop() {
                    campaignService.syncFromCloud(displayCallsign)
                }

                override suspend fun grantLocalFallbackSupplyDrop(amount: Int): Result<Int> {
                    val activeUid = Firebase.auth.currentUser?.uid ?: user.uid
                    val credited = cloudAuthority.recordLocalSupplyDropCredits(amount, activeUid)
                    return if (credited > 0) {
                        localHangarCache = hangarPersistence.loadState(activeUid)
                        Result.success(credited)
                    } else {
                        Result.failure(IllegalStateException("Unable to credit supply drop"))
                    }
                }

                override suspend fun consumeLocalFallbackAdContinue(): Result<AdContinueQuota> {
                    val activeUid = Firebase.auth.currentUser?.uid ?: user.uid
                    val updated = progressionManager.consumeAdContinueWatch(activeUid)
                    return if (updated != null) {
                        Result.success(updated)
                    } else {
                        Result.failure(IllegalStateException("Daily continue quota exhausted"))
                    }
                }
            },
            display = object : RewardedAdDisplayGateway {
                override val canRequestAds: Boolean
                    get() = AdConsentManager.canRequestAds.value

                override val isRewardedReady: Boolean
                    get() = AdMobManager.isRewardedReady.value

                override fun ensureAdsLoaded() {
                    AdMobManager.ensureAdsLoaded(context.applicationContext)
                }

                override fun showRewardedAd(
                    ssvUserId: String,
                    ssvCustomData: String,
                    onRewardEarned: (Int) -> Unit,
                    onDismissedWithoutReward: () -> Unit,
                    onUnavailable: () -> Unit
                ) {
                    AdMobManager.showRewardedAd(
                        activity = context.findActivity(),
                        ssvUserId = ssvUserId,
                        ssvCustomData = ssvCustomData,
                        onRewardEarned = onRewardEarned,
                        onDismissedWithoutReward = onDismissedWithoutReward,
                        onUnavailable = onUnavailable
                    )
                }
            },
            scope = coroutineScope,
            allowLocalFallbackOnMissingBackend = true
        )
    }

    val triggerRewardedContinueAd: (onContinued: () -> Unit, onStatus: (String) -> Unit) -> Unit =
        { onContinued, onStatus ->
            rewardedAdCoordinator.startAdContinue(
                canWatchAdToContinue = adContinueQuota.canWatchAdToContinue,
                onContinued = {
                    progressionTick++
                    onContinued()
                },
                onStatus = onStatus
            )
        }

    val triggerRewardedSupplyDrop: (onGranted: (Int) -> Unit, onStatus: (String) -> Unit) -> Unit =
        { onGranted, onStatus ->
            if (!AdConsentManager.canRequestAds.value && !AdConsentManager.lastConsentError.value.isNullOrBlank()) {
                val hostActivity = context.findActivity()
                if (hostActivity != null) {
                    onStatus("RETRYING AD CONSENT... TAP AGAIN IN A MOMENT")
                    AdConsentManager.gatherConsent(hostActivity) { allowed ->
                        if (allowed) {
                            AdMobManager.initialize(context.applicationContext)
                        }
                    }
                } else {
                    rewardedAdCoordinator.startSupplyDrop(onGranted = onGranted, onStatus = onStatus)
                }
            } else {
                rewardedAdCoordinator.startSupplyDrop(
                    onGranted = onGranted,
                    onStatus = onStatus
                )
            }
        }

    when (currentScreen) {
        GameScreen.CONNECTION_GATE -> {
            ConnectionGateScreen(
                onlineStatus = onlineStatus,
                currentUser = user,
                onRetry = onRetryConnection,
                onEnterGame = { currentScreen = GameScreen.MAIN_MENU },
                onSignOut = {
                    campaignService.stopObserving()
                    onSignOut()
                },
                modifier = modifier
            )
        }

        GameScreen.MAIN_MENU -> {
            MainMenuScreen(
                profile = syncedProfile,
                selectedEmpire = selectedEmpire,
                onSelectEmpire = { empire -> selectedEmpire = empire },
                onDeployEndless = { empire ->
                    val endlessCp = progressionManager.loadEndlessCheckpoint(user.uid, empire)
                    selectedEmpire = empire
                    activeEndlessSaveEmpire = empire
                    activeEndlessResumeCheckpoint = endlessCp
                    pendingReconnectSession = null
                    sortieSessionId++
                    currentScreen = GameScreen.GAMEPLAY
                },
                endlessResumeCheckpoint = savedEndlessCheckpoint,
                checkpointsByEmpire = savedEndlessCheckpoints,
                endlessRecord = effectiveEndlessRecord,
                onContinueEndless = {
                    val endlessCp = progressionManager.loadEndlessCheckpoint(user.uid)
                    val targetEmpire = endlessCp?.activeEmpire ?: selectedEmpire
                    selectedEmpire = targetEmpire
                    activeEndlessSaveEmpire = targetEmpire
                    activeEndlessResumeCheckpoint = endlessCp
                    pendingReconnectSession = null
                    sortieSessionId++
                    currentScreen = GameScreen.GAMEPLAY
                },
                onEndlessBattle = {
                    savedEndlessCheckpoints = progressionManager.loadAllEndlessCheckpoints(user.uid)
                    currentScreen = GameScreen.ENDLESS_SELECT
                },
                onDuelVsAi = {
                    isGlobalAiFallbackSession = false
                    duelArenaEmpire = selectedEmpire
                    currentScreen = GameScreen.DUEL_AI_SETUP
                },
                onOnlineDuel = {
                    val savedEndpoint = OnlineServerConfig.loadSavedEndpoint(context)
                    onlineDuelViewModel.configureSession(
                        serverEndpoint = savedEndpoint,
                        helicopterClass = syncedProfile.selectedHelicopterClass,
                        empire = selectedEmpire,
                        balanceMode = DuelStatBalanceMode.STANDARDIZED,
                        tokenFetcher = { forceRefresh ->
                            suspendCancellableCoroutine { cont ->
                                user.getIdToken(forceRefresh).addOnCompleteListener { task ->
                                    if (cont.isActive) {
                                        cont.resume(if (task.isSuccessful) task.result?.token else null)
                                    }
                                }
                            }
                        }
                    )
                    currentScreen = GameScreen.ONLINE_DUEL_LOBBY
                },
                onGarage = {
                    garageInitialTab = 0
                    currentScreen = GameScreen.GARAGE
                },
                onWeaponsUpgrades = {
                    garageInitialTab = 1
                    currentScreen = GameScreen.GARAGE
                },
                onLeaderboard = { currentScreen = GameScreen.LEADERBOARD },
                onSettings = { currentScreen = GameScreen.SETTINGS },
                onWatchSupplyAd = {
                    triggerRewardedSupplyDrop({}, { msg -> adFeedbackMessage = msg })
                },
                supplyAdStatus = adFeedbackMessage,
                soundAndMusicEnabled = tacticalSettings.soundAndMusicEnabled,
                onToggleSoundAndMusic = { enabled ->
                    settingsManager.setSoundAndMusicEnabled(enabled)
                },
                modifier = modifier
            )
        }

        GameScreen.ENDLESS_SELECT -> {
            BackHandler { currentScreen = GameScreen.MAIN_MENU }
            EndlessTheaterScreen(
                endlessRecord = effectiveEndlessRecord,
                checkpointsByEmpire = savedEndlessCheckpoints,
                onDeployEmpire = { empire ->
                    selectedEmpire = empire
                    activeEndlessSaveEmpire = empire
                    activeEndlessResumeCheckpoint = null
                    sortieSessionId++
                    currentScreen = GameScreen.GAMEPLAY
                },
                onResumeEmpire = { empire ->
                    val endlessCp = progressionManager.loadEndlessCheckpoint(user.uid, empire)
                    selectedEmpire = empire
                    activeEndlessSaveEmpire = empire
                    activeEndlessResumeCheckpoint = endlessCp
                    sortieSessionId++
                    currentScreen = GameScreen.GAMEPLAY
                },
                onBack = { currentScreen = GameScreen.MAIN_MENU },
                modifier = modifier
            )
        }

        GameScreen.GAMEPLAY -> {
            key(selectedEmpire, sortieSessionId) {
                GamePlayScreen(
                    selectedEmpire = selectedEmpire,
                    profile = syncedProfile,
                    adContinueQuota = adContinueQuota,
                    onWatchAdContinue = triggerRewardedContinueAd,
                    onReturnToMenu = {
                        refreshProgression()
                        currentScreen = GameScreen.MAIN_MENU
                    },
                    resumeEndlessCheckpoint = activeEndlessResumeCheckpoint,
                    initialEndlessRecord = effectiveEndlessRecord,
                    onSaveEndlessCheckpoint = { endlessCp ->
                        activeEndlessSaveEmpire = endlessCp.activeEmpire
                        val changed = progressionManager.saveEndlessCheckpointAsync(user.uid, endlessCp)
                        if (changed) {
                            savedEndlessCheckpoint = endlessCp
                            savedEndlessCheckpoints = savedEndlessCheckpoints + (endlessCp.activeEmpire to endlessCp)
                        }
                    },
                    onClearEndlessCheckpoint = {
                        val clearedEmpire = activeEndlessSaveEmpire
                        progressionManager.clearEndlessCheckpointAsync(user.uid, clearedEmpire)
                        val updatedMap = savedEndlessCheckpoints - clearedEmpire
                        savedEndlessCheckpoints = updatedMap
                        savedEndlessCheckpoint = progressionManager.loadEndlessCheckpoint(user.uid)
                    },
                    onUpdateEndlessRecord = { highestWave, bestScore, wavesCompleted, totalRegularKills, totalBossesDefeated ->
                        val updated = progressionManager.saveEmpireEndlessRecordAsync(
                            uid = user.uid,
                            empire = activeEndlessSaveEmpire,
                            highestWaveReached = highestWave,
                            survivalScore = bestScore,
                            completedWavesCount = wavesCompleted,
                            totalRegularKills = totalRegularKills,
                            totalBossesDefeated = totalBossesDefeated
                        )
                        if (updated != localEndlessRecord) {
                            localEndlessRecord = updated
                        }
                    },
                    onUpdateEmpireEndlessRecord = { empire, highestWave, bestScore, wavesCompleted, empireKills, cycleKills, empireBosses ->
                        activeEndlessSaveEmpire = empire
                        val updated = progressionManager.saveEmpireEndlessRecordAsync(
                            uid = user.uid,
                            empire = empire,
                            highestWaveReached = highestWave,
                            survivalScore = bestScore,
                            completedWavesCount = wavesCompleted,
                            totalRegularKills = empireKills,
                            cycleKills = cycleKills,
                            totalBossesDefeated = empireBosses
                        )
                        if (updated != localEndlessRecord) {
                            localEndlessRecord = updated
                        }
                    },
                    onStartEndlessSession = { empire ->
                        cloudAuthority.startEndlessSession(empire)
                    },
                    onClaimEndlessWave = { sid, waveNumber, waveKills ->
                        val empireProgress = progressionManager.loadEndlessRecord(user.uid)
                            .progressFor(activeEndlessSaveEmpire)
                        val res = cloudAuthority.claimEndlessWaveCompletion(
                            sessionId = sid,
                            waveNumber = waveNumber,
                            waveKills = waveKills,
                            currentTotalCredits = availableCredits,
                            cycleKills = empireProgress.cycleKills,
                            bossesDefeated = empireProgress.bossesDefeated
                        )
                        if (res.isSuccess) {
                            if (!sid.startsWith("local_") && !cloudUiState.isLocalFallbackActive) {
                                campaignService.syncFromCloud(displayCallsign)
                            }
                            val latestScore = maxOf(
                                campaignState.highScore,
                                effectiveEndlessRecord.bestScoreAcrossEmpires.toLong(),
                                (res.getOrNull()?.bestSurvivalScore ?: 0).toLong()
                            )
                            campaignService.syncHighScoreAndLeaderboard(
                                highScore = latestScore,
                                callsign = displayCallsign
                            )
                        }
                        res
                    },
                    onFlightInterruptedChanged = { interrupted ->
                        if (interrupted) {
                            progressionManager.saveActiveFlightSession(
                                user.uid,
                                ActiveFlightSession(
                                    gameMode = GameMode.ENDLESS_SURVIVAL,
                                    empire = activeEndlessSaveEmpire,
                                    wasInterruptedInBattle = true
                                )
                            )
                        } else {
                            progressionManager.clearInterruptedFlightFlag(user.uid)
                        }
                    },
                    onStageLeftOffUpdated = { empire ->
                        progressionManager.saveActiveFlightSession(
                            user.uid,
                            ActiveFlightSession(
                                gameMode = GameMode.ENDLESS_SURVIVAL,
                                empire = empire,
                                wasInterruptedInBattle = true
                            )
                        )
                    },
                    modifier = modifier
                )
            }
        }

        GameScreen.DUEL_AI_SETUP -> {
            BackHandler { currentScreen = GameScreen.MAIN_MENU }
            DuelSetupScreen(
                profile = syncedProfile,
                selectedAiClass = duelAiClass,
                onSelectAiClass = { duelAiClass = it },
                selectedDifficulty = duelAiDifficulty,
                onSelectDifficulty = { duelAiDifficulty = it },
                selectedBalanceMode = duelBalanceMode,
                onSelectBalanceMode = { duelBalanceMode = it },
                selectedArena = duelArenaEmpire,
                onSelectArena = { duelArenaEmpire = it },
                onLaunchDuel = {
                    isGlobalAiFallbackSession = false
                    duelSessionId++
                    currentScreen = GameScreen.DUEL_GAMEPLAY
                },
                onBack = { currentScreen = GameScreen.MAIN_MENU },
                modifier = modifier
            )
        }

        GameScreen.DUEL_GAMEPLAY -> {
            key(duelSessionId, duelAiClass, duelAiDifficulty, duelBalanceMode, duelArenaEmpire, isGlobalAiFallbackSession) {
                val effectiveProfile = if (isGlobalAiFallbackSession) {
                    syncedProfile.copy(selectedHelicopterClass = onlineUiState.selectedHelicopterClass)
                } else {
                    syncedProfile
                }
                DuelPlayScreen(
                    profile = effectiveProfile,
                    aiClass = duelAiClass,
                    aiDifficulty = duelAiDifficulty,
                    balanceMode = duelBalanceMode,
                    selectedArena = duelArenaEmpire,
                    onChangeSetup = {
                        currentScreen = if (isGlobalAiFallbackSession) {
                            GameScreen.ONLINE_DUEL_LOBBY
                        } else {
                            GameScreen.DUEL_AI_SETUP
                        }
                    },
                    onReturnToMenu = {
                        isGlobalAiFallbackSession = false
                        currentScreen = GameScreen.MAIN_MENU
                    },
                    modifier = modifier
                )
            }
        }

        GameScreen.ONLINE_DUEL_LOBBY -> {
            BackHandler {
                onlineDuelViewModel.cancelMatchmaking()
                currentScreen = GameScreen.MAIN_MENU
            }
            OnlineDuelLobbyScreen(
                profile = syncedProfile,
                uiState = onlineUiState,
                onUpdateEndpoint = { endpoint -> onlineDuelViewModel.updateServerEndpoint(endpoint) },
                onSelectBalanceMode = { mode -> onlineDuelViewModel.updateSelection(balanceMode = mode) },
                onSelectEmpire = { emp -> onlineDuelViewModel.updateSelection(empire = emp) },
                onSelectHelicopter = { helo -> onlineDuelViewModel.updateSelection(helicopterClass = helo) },
                onSelectAiEnemyClass = { helo -> onlineDuelViewModel.updateAiChallenger(enemyClass = helo) },
                onSelectAiDifficulty = { diff -> onlineDuelViewModel.updateAiChallenger(difficulty = diff) },
                onPlayVsAiChallenger = {
                    onlineDuelViewModel.cancelMatchmaking()
                    duelAiClass = onlineUiState.selectedAiEnemyClass
                    duelAiDifficulty = onlineUiState.selectedAiDifficulty
                    duelBalanceMode = onlineUiState.selectedBalanceMode
                    duelArenaEmpire = onlineUiState.selectedEmpire
                    isGlobalAiFallbackSession = true
                    duelSessionId++
                    currentScreen = GameScreen.DUEL_GAMEPLAY
                },
                onFindMatch = {
                    onlineDuelViewModel.configureSession(
                        serverEndpoint = onlineUiState.serverEndpoint,
                        helicopterClass = onlineUiState.selectedHelicopterClass,
                        empire = onlineUiState.selectedEmpire,
                        balanceMode = onlineUiState.selectedBalanceMode,
                        tokenFetcher = { forceRefresh ->
                            suspendCancellableCoroutine { cont ->
                                user.getIdToken(forceRefresh).addOnCompleteListener { task ->
                                    if (cont.isActive) {
                                        cont.resume(if (task.isSuccessful) task.result?.token else null)
                                    }
                                }
                            }
                        }
                    )
                    onlineDuelViewModel.findMatch()
                },
                onCancelMatch = { onlineDuelViewModel.cancelMatchmaking() },
                onBack = { currentScreen = GameScreen.MAIN_MENU },
                modifier = modifier
            )
        }

        GameScreen.ONLINE_DUEL_GAMEPLAY -> {
            OnlineDuelPlayScreen(
                profile = syncedProfile,
                viewModel = onlineDuelViewModel,
                onReturnToLobby = { currentScreen = GameScreen.ONLINE_DUEL_LOBBY },
                onReturnToMainMenu = { currentScreen = GameScreen.MAIN_MENU },
                modifier = modifier
            )
        }

        GameScreen.GARAGE -> {
            BackHandler { currentScreen = GameScreen.MAIN_MENU }
            GarageScreen(
                profile = syncedProfile,
                initialTab = garageInitialTab,
                isSyncingCloudHangar = cloudUiState.isSyncing,
                quarantineNotice = cloudUiState.quarantineNotice,
                onUnlockHelicopterAsync = { chosen, onDone ->
                    coroutineScope.launch {
                        val res = cloudAuthority.unlockHelicopter(
                            heloClass = chosen,
                            grossCloudCredits = campaignState.credits.toInt()
                        )
                        res.fold(
                            onSuccess = { msg ->
                                localHangarCache = hangarPersistence.loadState(user.uid)
                                onDone(true, msg)
                            },
                            onFailure = { err ->
                                onDone(false, CloudAuthorityRepository.classifyCloudFunctionError(err))
                            }
                        )
                    }
                },
                onUpgradeComponentAsync = { heloClass, category, onDone ->
                    coroutineScope.launch {
                        val res = cloudAuthority.upgradeComponent(
                            heloClass = heloClass,
                            category = category,
                            grossCloudCredits = campaignState.credits.toInt()
                        )
                        res.fold(
                            onSuccess = { msg ->
                                localHangarCache = hangarPersistence.loadState(user.uid)
                                onDone(true, msg)
                            },
                            onFailure = { err ->
                                onDone(false, CloudAuthorityRepository.classifyCloudFunctionError(err))
                            }
                        )
                    }
                },
                onEquipLoadoutAsync = { heloClass, skin, onDone ->
                    coroutineScope.launch {
                        val res = cloudAuthority.equipLoadout(heloClass, skin)
                        res.fold(
                            onSuccess = { msg ->
                                localHangarCache = hangarPersistence.loadState(user.uid)
                                onDone(true, msg)
                            },
                            onFailure = { err ->
                                onDone(false, CloudAuthorityRepository.classifyCloudFunctionError(err))
                            }
                        )
                    }
                },
                onProfileUpdated = { updated ->
                    localHangarCache = hangarPersistence.applyTransaction(
                        uid = user.uid,
                        previousCredits = availableCredits,
                        updatedProfile = updated
                    )
                },
                onWatchSupplyAd = { onStatus ->
                    triggerRewardedSupplyDrop({}, onStatus)
                },
                onBack = { currentScreen = GameScreen.MAIN_MENU },
                modifier = modifier
            )
        }

        GameScreen.LEADERBOARD -> {
            BackHandler { currentScreen = GameScreen.MAIN_MENU }
            LeaderboardScreen(
                profile = syncedProfile,
                campaignState = campaignState,
                endlessRecord = effectiveEndlessRecord,
                onBack = { currentScreen = GameScreen.MAIN_MENU },
                modifier = modifier
            )
        }

        GameScreen.SETTINGS -> {
            BackHandler { currentScreen = GameScreen.MAIN_MENU }
            SettingsScreen(
                pilotEmail = user.email ?: user.displayName ?: "Authenticated Pilot",
                pilotUid = user.uid,
                onSignOut = {
                    campaignService.stopObserving()
                    onSignOut()
                },
                onBack = { currentScreen = GameScreen.MAIN_MENU },
                modifier = modifier
            )
        }
    }
}

internal data class ReconnectContinuationDecision(
    val gameMode: GameMode = GameMode.ENDLESS_SURVIVAL,
    val targetEmpire: EmpireType,
    val endlessCheckpoint: EndlessCheckpoint? = null
)

internal object StageContinuationResolver {

    fun resolveInterruptedReconnect(
        uid: String,
        session: ActiveFlightSession,
        progressionManager: CampaignProgressionManager
    ): ReconnectContinuationDecision? {
        if (!session.wasInterruptedInBattle) return null
        val cp = progressionManager.loadEndlessCheckpoint(uid, session.empire)
            ?: progressionManager.loadEndlessCheckpoint(uid)
        val finalEmpire = cp?.activeEmpire ?: session.empire
        return ReconnectContinuationDecision(
            gameMode = GameMode.ENDLESS_SURVIVAL,
            targetEmpire = finalEmpire,
            endlessCheckpoint = cp
        )
    }
}

private fun ensureWebViewCacheDirs(cacheDir: File) {
    runCatching {
        listOf(
            "WebView/Default/HTTP Cache/Code Cache/js",
            "WebView/Default/HTTP Cache/Code Cache/wasm"
        ).forEach { relativePath ->
            val dir = File(cacheDir, relativePath)
            if (!dir.exists()) {
                dir.mkdirs()
            }
        }
    }
}
