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
import com.example.game.engine.GameMode
import com.example.game.model.EmpireType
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
import com.example.game.network.SortieCheckpoint
import com.example.game.network.WarNetCampaignService
import com.example.game.network.attemptAutoSignIn
import com.example.game.network.authStateFlow
import com.example.game.network.signOutFromGoogle
import com.example.game.ui.CampaignScreen
import com.example.game.ui.CommandScreen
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
    CAMPAIGN,
    GARAGE,
    COMMAND,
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
        AdConsentManager.gatherConsent(this) { canRequest ->
            if (canRequest) {
                AdMobManager.initialize(applicationContext)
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

    override fun onDestroy() {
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
    var activeGameMode by rememberSaveable(user.uid) { mutableStateOf(GameMode.CAMPAIGN) }
    var isRoadToMillionMode by rememberSaveable(user.uid) { mutableStateOf(false) }
    var garageInitialTab by rememberSaveable(user.uid) { mutableIntStateOf(0) }
    var progressionTick by remember { mutableIntStateOf(0) }
    val highestUnlockedEmpire = remember(campaignState, progressionTick, user.uid) {
        progressionManager.getHighestUnlockedEmpire(campaignState, user.uid)
    }
    val initialStickyEmpire = remember(user.uid) {
        progressionManager.loadHighestAchievedCampaignEmpire(user.uid)
            ?: progressionManager.loadActiveFlightSession(user.uid)?.empire
            ?: highestUnlockedEmpire
    }
    var selectedEmpire by rememberSaveable(user.uid) { mutableStateOf(initialStickyEmpire) }
    var activeEndlessSaveEmpire by rememberSaveable(user.uid) { mutableStateOf(EmpireType.DRAGON) }
    var savedCheckpoint by remember(user.uid) { mutableStateOf(progressionManager.loadCheckpoint(user.uid)) }
    var activeResumeCheckpoint by remember(user.uid) { mutableStateOf<SortieCheckpoint?>(null) }
    var savedEndlessCheckpoints by remember(user.uid) { mutableStateOf(progressionManager.loadAllEndlessCheckpoints(user.uid)) }
    var savedEndlessCheckpoint by remember(user.uid) { mutableStateOf(progressionManager.loadEndlessCheckpoint(user.uid)) }
    var activeEndlessResumeCheckpoint by remember(user.uid) { mutableStateOf<EndlessCheckpoint?>(null) }
    var localEndlessRecord by remember(user.uid) { mutableStateOf(progressionManager.loadEndlessRecord(user.uid)) }
    var sortieSessionId by rememberSaveable(user.uid) { mutableIntStateOf(0) }
    var localHangarCache by remember(user.uid) { mutableStateOf(hangarPersistence.loadState(user.uid)) }
    var adFeedbackMessage by remember { mutableStateOf<String?>(null) }
    var pendingReconnectSession by remember(user.uid) {
        mutableStateOf(
            progressionManager.loadActiveFlightSession(user.uid)?.takeIf { it.wasInterruptedInBattle }
        )
    }

    // Persist highest confirmed Campaign stage once server state connects so offline drops never reset it
    LaunchedEffect(campaignState.isServerConnected, highestUnlockedEmpire, user.uid) {
        if (campaignState.isServerConnected) {
            progressionManager.saveHighestAchievedCampaignEmpire(user.uid, highestUnlockedEmpire)
            val currentIdx = CampaignProgressionManager.STAGE_ORDER.indexOf(selectedEmpire)
            val unlockedIdx = CampaignProgressionManager.STAGE_ORDER.indexOf(highestUnlockedEmpire)
            if (currentScreen != GameScreen.GAMEPLAY && unlockedIdx > currentIdx) {
                selectedEmpire = highestUnlockedEmpire
            }
        }
    }

    LaunchedEffect(currentScreen) {
        onScreenOrientationChange(currentScreen == GameScreen.GAMEPLAY)
    }

    val effectiveEndlessRecord = remember(localEndlessRecord, cloudUiState.endlessStats) {
        val mergedEmpires = EmpireType.entries.associateWith { emp ->
            val localEmp = localEndlessRecord.progressFor(emp)
            val cloudEmp = cloudUiState.endlessStats.empireStats[emp]
            if (cloudEmp == null) {
                localEmp
            } else {
                localEmp.copy(
                    regularKills = maxOf(localEmp.regularKills, cloudEmp.totalKills),
                    highestWave = maxOf(localEmp.highestWave, cloudEmp.highestWave),
                    bestSurvivalScore = maxOf(localEmp.bestSurvivalScore, cloudEmp.bestSurvivalScore),
                    totalWavesCompleted = maxOf(localEmp.totalWavesCompleted, cloudEmp.totalWavesCompleted)
                )
            }
        }
        val cappedFourEmpireKills = EmpireType.entries.sumOf { mergedEmpires.getValue(it).cappedChallengeKills }
        val totalBosses = EmpireType.entries.sumOf { mergedEmpires.getValue(it).bossesDefeated }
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
            totalRegularKills = cappedFourEmpireKills,
            totalBossesDefeated = totalBosses,
            empireProgress = mergedEmpires
        )
    }
    val roadToMillionEmpire = remember(effectiveEndlessRecord, progressionTick, user.uid) {
        progressionManager.getHighestUnlockedRoadToMillionEmpire(effectiveEndlessRecord)
    }
    val roadToMillionStageNumber = progressionManager.getStageNumber(roadToMillionEmpire)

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
    val syncedProfile = remember(displayCallsign, availableCredits, campaignState.highScore, effectiveHangarState) {
        PlayerProfile(
            callsign = displayCallsign,
            credits = availableCredits,
            highScore = campaignState.highScore.toInt(),
            selectedHelicopterClass = effectiveHangarState.selectedHelicopterClass,
            selectedSkin = effectiveHangarState.selectedSkin,
            unlockedHelicopters = effectiveHangarState.unlockedHelicopters.toMutableSet(),
            upgradesMap = effectiveHangarState.upgradesByClass.mapValues { (_, up) -> up.copy() }.toMutableMap()
        )
    }

    val refreshProgression: () -> Unit = {
        savedCheckpoint = progressionManager.loadCheckpoint(user.uid)
        savedEndlessCheckpoints = progressionManager.loadAllEndlessCheckpoints(user.uid)
        savedEndlessCheckpoint = progressionManager.loadEndlessCheckpoint(user.uid)
        localEndlessRecord = progressionManager.loadEndlessRecord(user.uid)
        progressionTick++
    }

    // Enforce continuing the exact stage where the player helicopter left off upon returning online
    LaunchedEffect(
        pendingReconnectSession,
        onlineStatus,
        campaignState.isServerConnected,
        roadToMillionEmpire,
        user.uid
    ) {
        val interrupted = pendingReconnectSession ?: return@LaunchedEffect
        if (onlineStatus !is OnlineStatus.Connected) return@LaunchedEffect

        val resolution = StageContinuationResolver.resolveInterruptedReconnect(
            uid = user.uid,
            session = interrupted,
            progressionManager = progressionManager,
            campaignState = campaignState,
            roadToMillionEmpire = roadToMillionEmpire
        ) ?: return@LaunchedEffect

        activeGameMode = resolution.gameMode
        isRoadToMillionMode = resolution.isRoadToMillion
        selectedEmpire = resolution.targetEmpire
        if (resolution.gameMode == GameMode.ENDLESS_SURVIVAL) {
            activeEndlessSaveEmpire = resolution.targetEmpire
            activeResumeCheckpoint = null
            activeEndlessResumeCheckpoint = resolution.endlessCheckpoint
        } else {
            activeEndlessResumeCheckpoint = null
            activeResumeCheckpoint = resolution.sortieCheckpoint
        }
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
                resumeCheckpoint = savedCheckpoint,
                highestUnlockedEmpire = roadToMillionEmpire,
                highestStageNumber = roadToMillionStageNumber,
                endlessResumeCheckpoint = savedEndlessCheckpoint,
                endlessRecord = effectiveEndlessRecord,
                onContinueEndless = {
                    val endlessCp = progressionManager.loadEndlessCheckpoint(user.uid)
                    val targetEmpire = endlessCp?.activeEmpire ?: roadToMillionEmpire
                    activeGameMode = GameMode.ENDLESS_SURVIVAL
                    isRoadToMillionMode = endlessCp?.isRoadToMillion ?: false
                    selectedEmpire = targetEmpire
                    activeEndlessSaveEmpire = targetEmpire
                    activeResumeCheckpoint = null
                    activeEndlessResumeCheckpoint = endlessCp
                    pendingReconnectSession = null
                    sortieSessionId++
                    currentScreen = GameScreen.GAMEPLAY
                },
                onContinueSortie = {
                    coroutineScope.launch {
                        val effectiveState = if (campaignState.isServerConnected) {
                            campaignState
                        } else {
                            campaignService.syncFromCloud(displayCallsign).getOrNull() ?: campaignState
                        }
                        val cp = progressionManager.loadCheckpoint(user.uid)
                        val resolvedEmpire = StageContinuationResolver.resolveCampaignContinueEmpire(
                            uid = user.uid,
                            checkpoint = cp,
                            campaignState = effectiveState,
                            progressionManager = progressionManager
                        )
                        activeGameMode = GameMode.CAMPAIGN
                        isRoadToMillionMode = false
                        activeEndlessResumeCheckpoint = null
                        selectedEmpire = resolvedEmpire
                        activeResumeCheckpoint = if (cp != null && cp.empire == resolvedEmpire) cp else null
                        pendingReconnectSession = null
                        sortieSessionId++
                        currentScreen = GameScreen.GAMEPLAY
                    }
                },
                onPlayWar = {
                    val savedSession = progressionManager.loadActiveFlightSession(user.uid)
                        ?.takeIf { it.gameMode == GameMode.ENDLESS_SURVIVAL && it.isRoadToMillion }
                    val targetEmpire = StageContinuationResolver.higherStage(
                        roadToMillionEmpire,
                        savedSession?.empire,
                        progressionManager
                    )
                    val roadCp = progressionManager.loadEndlessCheckpoint(user.uid, targetEmpire)
                    activeGameMode = GameMode.ENDLESS_SURVIVAL
                    isRoadToMillionMode = true
                    selectedEmpire = targetEmpire
                    activeEndlessSaveEmpire = targetEmpire
                    activeResumeCheckpoint = null
                    activeEndlessResumeCheckpoint = roadCp
                    pendingReconnectSession = null
                    sortieSessionId++
                    currentScreen = GameScreen.GAMEPLAY
                },
                onEmpireCampaign = { currentScreen = GameScreen.CAMPAIGN },
                onEndlessBattle = {
                    savedEndlessCheckpoints = progressionManager.loadAllEndlessCheckpoints(user.uid)
                    currentScreen = GameScreen.ENDLESS_SELECT
                },
                onGarage = {
                    garageInitialTab = 0
                    currentScreen = GameScreen.GARAGE
                },
                onWeaponsUpgrades = {
                    garageInitialTab = 1
                    currentScreen = GameScreen.GARAGE
                },
                onWarCommand = { currentScreen = GameScreen.COMMAND },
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
                hasSavedProgress = (
                    savedCheckpoint != null ||
                        savedEndlessCheckpoint != null ||
                        savedEndlessCheckpoints.isNotEmpty() ||
                        roadToMillionStageNumber > 1 ||
                        effectiveEndlessRecord.bestWaveAcrossEmpires > 0 ||
                        effectiveEndlessRecord.cappedFourEmpireKills > 0 ||
                        progressionManager.loadHighestAchievedCampaignEmpire(user.uid) != null
                    ),
                onNewGame = {
                    progressionManager.resetForNewGame(user.uid)
                    savedCheckpoint = null
                    activeResumeCheckpoint = null
                    savedEndlessCheckpoint = null
                    savedEndlessCheckpoints = emptyMap()
                    activeEndlessResumeCheckpoint = null
                    localEndlessRecord = progressionManager.loadEndlessRecord(user.uid)
                    pendingReconnectSession = null
                    selectedEmpire = EmpireType.DRAGON
                    activeEndlessSaveEmpire = EmpireType.DRAGON
                    activeGameMode = GameMode.CAMPAIGN
                    isRoadToMillionMode = false
                    progressionTick++
                    sortieSessionId++
                    currentScreen = GameScreen.GAMEPLAY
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
                    activeGameMode = GameMode.ENDLESS_SURVIVAL
                    isRoadToMillionMode = false
                    selectedEmpire = empire
                    activeEndlessSaveEmpire = empire
                    activeResumeCheckpoint = null
                    activeEndlessResumeCheckpoint = null
                    sortieSessionId++
                    currentScreen = GameScreen.GAMEPLAY
                },
                onResumeEmpire = { empire ->
                    val endlessCp = progressionManager.loadEndlessCheckpoint(user.uid, empire)
                    activeGameMode = GameMode.ENDLESS_SURVIVAL
                    isRoadToMillionMode = false
                    selectedEmpire = empire
                    activeEndlessSaveEmpire = empire
                    activeResumeCheckpoint = null
                    activeEndlessResumeCheckpoint = endlessCp
                    sortieSessionId++
                    currentScreen = GameScreen.GAMEPLAY
                },
                onBack = { currentScreen = GameScreen.MAIN_MENU },
                modifier = modifier
            )
        }

        GameScreen.GAMEPLAY -> {
            key(activeGameMode, selectedEmpire, sortieSessionId) {
                GamePlayScreen(
                    selectedEmpire = selectedEmpire,
                    profile = syncedProfile,
                    resumeCheckpoint = activeResumeCheckpoint,
                    adContinueQuota = adContinueQuota,
                    onSaveCheckpoint = { cp ->
                        progressionManager.saveCheckpoint(user.uid, cp)
                        savedCheckpoint = cp
                    },
                    onClearCheckpoint = {
                        progressionManager.clearCheckpoint(user.uid)
                        savedCheckpoint = null
                    },
                    onWatchAdContinue = triggerRewardedContinueAd,
                    onStageCompleted = { clearedEmpire ->
                        progressionManager.markStageCompleted(user.uid, clearedEmpire)
                        refreshProgression()
                    },
                    onAutoDeployNextStage = { nextEmpire ->
                        progressionManager.markStageCompleted(user.uid, selectedEmpire)
                        progressionManager.clearCheckpoint(user.uid)
                        savedCheckpoint = null
                        activeResumeCheckpoint = null
                        selectedEmpire = nextEmpire
                        sortieSessionId++
                        refreshProgression()
                    },
                    onClaimDebriefAdBonus = { onGranted, onStatus ->
                        triggerRewardedSupplyDrop(onGranted, onStatus)
                    },
                    onReturnToMenu = {
                        refreshProgression()
                        currentScreen = GameScreen.MAIN_MENU
                    },
                    gameMode = activeGameMode,
                    resumeEndlessCheckpoint = activeEndlessResumeCheckpoint,
                    initialEndlessRecord = effectiveEndlessRecord,
                    onSaveEndlessCheckpoint = { endlessCp ->
                        activeEndlessSaveEmpire = endlessCp.activeEmpire
                        progressionManager.saveEndlessCheckpoint(user.uid, endlessCp)
                        savedEndlessCheckpoint = endlessCp
                        savedEndlessCheckpoints = progressionManager.loadAllEndlessCheckpoints(user.uid)
                    },
                    onClearEndlessCheckpoint = {
                        progressionManager.clearEndlessCheckpoint(user.uid, activeEndlessSaveEmpire)
                        savedEndlessCheckpoints = progressionManager.loadAllEndlessCheckpoints(user.uid)
                        savedEndlessCheckpoint = progressionManager.loadEndlessCheckpoint(user.uid)
                    },
                    onUpdateEndlessRecord = { highestWave, bestScore, wavesCompleted, totalRegularKills, totalBossesDefeated ->
                        localEndlessRecord = progressionManager.saveEndlessRecord(
                            uid = user.uid,
                            highestWaveReached = highestWave,
                            survivalScore = bestScore,
                            completedWavesCount = wavesCompleted,
                            totalRegularKills = totalRegularKills,
                            totalBossesDefeated = totalBossesDefeated,
                            empire = activeEndlessSaveEmpire
                        )
                    },
                    onUpdateEmpireEndlessRecord = { empire, highestWave, bestScore, wavesCompleted, empireKills, cycleKills, empireBosses ->
                        activeEndlessSaveEmpire = empire
                        localEndlessRecord = progressionManager.saveEmpireEndlessRecord(
                            uid = user.uid,
                            empire = empire,
                            highestWaveReached = highestWave,
                            survivalScore = bestScore,
                            completedWavesCount = wavesCompleted,
                            totalRegularKills = empireKills,
                            cycleKills = cycleKills,
                            totalBossesDefeated = empireBosses
                        )
                    },
                    onStartEndlessSession = { empire ->
                        cloudAuthority.startEndlessSession(empire)
                    },
                    onClaimEndlessWave = { sid, waveNumber, waveKills ->
                        val res = cloudAuthority.claimEndlessWaveCompletion(
                            sessionId = sid,
                            waveNumber = waveNumber,
                            waveKills = waveKills,
                            currentTotalCredits = availableCredits
                        )
                        if (res.isSuccess && !sid.startsWith("local_") && !cloudUiState.isLocalFallbackActive) {
                            campaignService.syncFromCloud(displayCallsign)
                        }
                        res
                    },
                    isRoadToMillionMode = isRoadToMillionMode,
                    onRoadEmpireCompleted = { event ->
                        progressionManager.clearEndlessCheckpoint(user.uid, event.completedEmpire)
                        localEndlessRecord = progressionManager.saveEmpireEndlessRecord(
                            uid = user.uid,
                            empire = event.completedEmpire,
                            highestWaveReached = event.highestWave,
                            survivalScore = event.bestScore,
                            completedWavesCount = event.wavesCompleted,
                            totalRegularKills = event.regularKills,
                            cycleKills = event.cycleKills,
                            totalBossesDefeated = event.bossesDefeated
                        )
                        if (event.nextEmpire != null) {
                            activeEndlessSaveEmpire = event.nextEmpire
                        }
                        savedEndlessCheckpoints = progressionManager.loadAllEndlessCheckpoints(user.uid)
                        savedEndlessCheckpoint = progressionManager.loadEndlessCheckpoint(user.uid)
                        progressionTick++
                    },
                    roadNextEmpireSeedProvider = { candidate ->
                        val latestLocal = progressionManager.loadEndlessRecord(user.uid)
                        val mergedByEmp = EmpireType.entries.associateWith { emp ->
                            val loc = latestLocal.progressFor(emp)
                            val cld = cloudUiState.endlessStats.empireStats[emp]
                            if (cld == null) {
                                loc
                            } else {
                                loc.copy(
                                    regularKills = maxOf(loc.regularKills, cld.totalKills),
                                    highestWave = maxOf(loc.highestWave, cld.highestWave),
                                    bestSurvivalScore = maxOf(loc.bestSurvivalScore, cld.bestSurvivalScore),
                                    totalWavesCompleted = maxOf(loc.totalWavesCompleted, cld.totalWavesCompleted)
                                )
                            }
                        }
                        val candProg = mergedByEmp.getValue(candidate)
                        val otherCapped = EmpireType.entries
                            .filter { it != candidate }
                            .sumOf { mergedByEmp.getValue(it).cappedChallengeKills }
                        com.example.game.engine.RoadEmpireSeed(
                            regularKills = candProg.regularKills,
                            cycleKills = candProg.cycleKills,
                            bossesDefeated = candProg.bossesDefeated,
                            otherEmpiresCappedKills = otherCapped
                        )
                    },
                    onFlightInterruptedChanged = { interrupted ->
                        if (interrupted) {
                            progressionManager.saveActiveFlightSession(
                                user.uid,
                                ActiveFlightSession(
                                    gameMode = activeGameMode,
                                    empire = if (activeGameMode == GameMode.ENDLESS_SURVIVAL) activeEndlessSaveEmpire else selectedEmpire,
                                    stageNumber = progressionManager.getStageNumber(
                                        if (activeGameMode == GameMode.ENDLESS_SURVIVAL) activeEndlessSaveEmpire else selectedEmpire
                                    ),
                                    isRoadToMillion = isRoadToMillionMode,
                                    wasInterruptedInBattle = true
                                )
                            )
                        } else {
                            progressionManager.clearInterruptedFlightFlag(user.uid)
                        }
                    },
                    onStageLeftOffUpdated = { mode, empire, isRoad ->
                        if (mode == GameMode.CAMPAIGN) {
                            progressionManager.saveHighestAchievedCampaignEmpire(user.uid, empire)
                        }
                        progressionManager.saveActiveFlightSession(
                            user.uid,
                            ActiveFlightSession(
                                gameMode = mode,
                                empire = empire,
                                stageNumber = progressionManager.getStageNumber(empire),
                                isRoadToMillion = isRoad,
                                wasInterruptedInBattle = true
                            )
                        )
                    },
                    modifier = modifier
                )
            }
        }

        GameScreen.CAMPAIGN -> {
            BackHandler { currentScreen = GameScreen.MAIN_MENU }
            CampaignScreen(
                currentEmpire = highestUnlockedEmpire,
                uid = user.uid,
                resumeCheckpoint = savedCheckpoint,
                onSelectEmpire = { selectedEmpire = it },
                onDeploy = { empire ->
                    val cp = progressionManager.loadCheckpoint(user.uid)
                    val targetEmpire = cp?.empire ?: empire
                    if (progressionManager.isStageUnlocked(targetEmpire, campaignState, user.uid)) {
                        activeGameMode = GameMode.CAMPAIGN
                        isRoadToMillionMode = false
                        selectedEmpire = targetEmpire
                        activeResumeCheckpoint = if (cp != null && cp.empire == targetEmpire) cp else null
                        activeEndlessResumeCheckpoint = null
                        pendingReconnectSession = null
                        sortieSessionId++
                        currentScreen = GameScreen.GAMEPLAY
                    }
                },
                onBack = { currentScreen = GameScreen.MAIN_MENU },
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

        GameScreen.COMMAND -> {
            BackHandler { currentScreen = GameScreen.MAIN_MENU }
            CommandScreen(
                campaignState = campaignState,
                onBack = { currentScreen = GameScreen.MAIN_MENU },
                modifier = modifier
            )
        }

        GameScreen.LEADERBOARD -> {
            BackHandler { currentScreen = GameScreen.MAIN_MENU }
            LeaderboardScreen(
                profile = syncedProfile,
                campaignState = campaignState,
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
    val gameMode: GameMode,
    val targetEmpire: EmpireType,
    val isRoadToMillion: Boolean,
    val sortieCheckpoint: SortieCheckpoint? = null,
    val endlessCheckpoint: EndlessCheckpoint? = null
)

internal object StageContinuationResolver {

    fun higherStage(
        a: EmpireType,
        b: EmpireType?,
        @Suppress("UNUSED_PARAMETER") progressionManager: CampaignProgressionManager
    ): EmpireType {
        if (b == null) return a
        val idxA = CampaignProgressionManager.STAGE_ORDER.indexOf(a)
        val idxB = CampaignProgressionManager.STAGE_ORDER.indexOf(b)
        return if (idxB > idxA) b else a
    }

    fun resolveCampaignContinueEmpire(
        uid: String,
        checkpoint: SortieCheckpoint?,
        campaignState: GlobalCampaignState,
        progressionManager: CampaignProgressionManager
    ): EmpireType {
        val highestSynced = progressionManager.getHighestUnlockedEmpire(campaignState, uid)
        if (checkpoint != null && progressionManager.isStageUnlocked(checkpoint.empire, campaignState, uid)) {
            return checkpoint.empire
        }
        val sticky = progressionManager.loadHighestAchievedCampaignEmpire(uid)
        if (sticky != null && progressionManager.isStageUnlocked(sticky, campaignState, uid)) {
            return higherStage(highestSynced, sticky, progressionManager)
        }
        return highestSynced
    }

    fun resolveInterruptedReconnect(
        uid: String,
        session: ActiveFlightSession,
        progressionManager: CampaignProgressionManager,
        campaignState: GlobalCampaignState,
        roadToMillionEmpire: EmpireType
    ): ReconnectContinuationDecision? {
        if (!session.wasInterruptedInBattle) return null
        return if (session.gameMode == GameMode.ENDLESS_SURVIVAL) {
            val exactEmpire = if (session.isRoadToMillion) {
                higherStage(roadToMillionEmpire, session.empire, progressionManager)
            } else {
                session.empire
            }
            val cp = progressionManager.loadEndlessCheckpoint(uid, exactEmpire)
                ?: progressionManager.loadEndlessCheckpoint(uid, session.empire)
            val finalEmpire = cp?.activeEmpire ?: exactEmpire
            val finalRoad = cp?.isRoadToMillion ?: session.isRoadToMillion
            ReconnectContinuationDecision(
                gameMode = GameMode.ENDLESS_SURVIVAL,
                targetEmpire = finalEmpire,
                isRoadToMillion = finalRoad,
                endlessCheckpoint = cp
            )
        } else {
            // Campaign mode must wait for Firestore sync so 50-barracks & HQ completion state are never wiped
            if (!campaignState.isServerConnected) return null
            val cp = progressionManager.loadCheckpoint(uid)
            val highestUnlocked = progressionManager.getHighestUnlockedEmpire(campaignState, uid)
            val targetEmpire = when {
                cp != null && progressionManager.isStageUnlocked(cp.empire, campaignState, uid) -> cp.empire
                progressionManager.isStageUnlocked(session.empire, campaignState, uid) -> session.empire
                else -> highestUnlocked
            }
            val validCp = if (cp != null && cp.empire == targetEmpire) cp else null
            ReconnectContinuationDecision(
                gameMode = GameMode.CAMPAIGN,
                targetEmpire = targetEmpire,
                isRoadToMillion = false,
                sortieCheckpoint = validCp
            )
        }
    }
}
