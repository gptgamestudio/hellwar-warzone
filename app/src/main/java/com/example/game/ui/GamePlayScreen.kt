package com.example.game.ui

import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import com.example.game.ads.AdConsentManager
import com.example.game.ads.AdMobManager
import com.example.game.ads.findActivity
import com.example.game.engine.EndlessSyncStatus
import com.example.game.engine.FramePerfMonitor
import com.example.game.engine.GameEngine
import com.example.game.engine.GameMode
import com.example.game.engine.Renderer3D
import com.example.game.model.EmpireType
import com.example.game.network.AdContinueQuota
import com.example.game.network.EndlessCheckpoint
import com.example.game.network.EndlessSurvivalRecord
import com.example.game.network.EndlessWaveSettlementOutcome
import kotlinx.coroutines.launch

@Composable
fun GamePlayScreen(
    selectedEmpire: EmpireType,
    profile: com.example.game.model.PlayerProfile = com.example.game.model.PlayerProfile(),
    adContinueQuota: AdContinueQuota = AdContinueQuota(0),
    onWatchAdContinue: ((onContinued: () -> Unit, onStatus: (String) -> Unit) -> Unit)? = null,
    onReturnToMenu: () -> Unit,
    resumeEndlessCheckpoint: EndlessCheckpoint? = null,
    initialEndlessRecord: EndlessSurvivalRecord = EndlessSurvivalRecord(),
    onSaveEndlessCheckpoint: (EndlessCheckpoint) -> Unit = {},
    onClearEndlessCheckpoint: () -> Unit = {},
    onUpdateEndlessRecord: (highestWave: Int, bestScore: Int, wavesCompleted: Int, totalRegularKills: Int, totalBossesDefeated: Int) -> Unit = { _, _, _, _, _ -> },
    onUpdateEmpireEndlessRecord: ((empire: EmpireType, highestWave: Int, bestScore: Int, wavesCompleted: Int, empireRegularKills: Int, cycleKills: Int, empireBossesDefeated: Int) -> Unit)? = null,
    onStartEndlessSession: (suspend (EmpireType) -> Result<String>)? = null,
    onClaimEndlessWave: (suspend (sessionId: String, waveNumber: Int, waveKills: Int) -> Result<EndlessWaveSettlementOutcome>)? = null,
    onFlightInterruptedChanged: ((Boolean) -> Unit)? = null,
    onStageLeftOffUpdated: ((EmpireType) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val settingsManager = remember(context) { com.example.game.network.TacticalSettingsManager.getInstance(context) }
    val tacticalSettings by settingsManager.settings.collectAsState()
    val isFullScreenAdShowing by AdMobManager.isFullScreenAdShowing.collectAsState()
    val audioSystem = remember(context) { com.example.game.audio.CombatAudioSystem(context.applicationContext) }

    LaunchedEffect(
        tacticalSettings.isSfxActive,
        tacticalSettings.isMusicActive,
        tacticalSettings.isRadioActive,
        tacticalSettings.sfxVolume,
        tacticalSettings.musicVolume,
        tacticalSettings.radioVolume,
        isFullScreenAdShowing
    ) {
        audioSystem.setAudioEnabled(
            sfxEnabled = tacticalSettings.isSfxActive && !isFullScreenAdShowing,
            musicEnabled = tacticalSettings.isMusicActive && !isFullScreenAdShowing,
            radioEnabled = tacticalSettings.isRadioActive && !isFullScreenAdShowing
        )
        audioSystem.setVolumes(
            sfx = tacticalSettings.sfxVolume,
            music = tacticalSettings.musicVolume,
            radio = tacticalSettings.radioVolume,
            ambience = tacticalSettings.sfxVolume
        )
    }

    DisposableEffect(audioSystem) {
        onDispose {
            audioSystem.release()
        }
    }
    val coroutineScope = rememberCoroutineScope()
    val activeUpgradesSnapshot = profile.getUpgrades(profile.selectedHelicopterClass).copy()

    val effectiveEmpire = remember(selectedEmpire, resumeEndlessCheckpoint) {
        resumeEndlessCheckpoint?.activeEmpire ?: selectedEmpire
    }
    val initialEmpireProgress = remember(effectiveEmpire) {
        initialEndlessRecord.progressFor(effectiveEmpire)
    }

    var endlessSessionId by remember(effectiveEmpire) { mutableStateOf(resumeEndlessCheckpoint?.endlessSessionId) }
    val settledWaves = remember(effectiveEmpire) {
        mutableSetOf<Int>().apply {
            resumeEndlessCheckpoint?.settledWaves?.let { addAll(it) }
        }
    }
    val pendingClaimWaves = remember(effectiveEmpire) {
        mutableMapOf<Int, Int>().apply {
            resumeEndlessCheckpoint?.pendingClaimWaves?.let { putAll(it) }
        }
    }
    val inFlightWaves = remember(effectiveEmpire) { mutableSetOf<Int>() }
    var bestEndlessWave by remember(effectiveEmpire) {
        mutableStateOf(maxOf(initialEmpireProgress.highestWave, if (initialEndlessRecord.empireProgress.isEmpty()) initialEndlessRecord.highestWave else 0))
    }
    var bestEndlessScore by remember(effectiveEmpire) {
        mutableStateOf(maxOf(initialEmpireProgress.bestSurvivalScore, if (initialEndlessRecord.empireProgress.isEmpty()) initialEndlessRecord.bestSurvivalScore else 0))
    }
    var bestTotalRegularKills by remember(effectiveEmpire) { mutableStateOf(initialEmpireProgress.regularKills) }
    var bestBossesDefeated by remember(effectiveEmpire) { mutableStateOf(initialEmpireProgress.bossesDefeated) }
    var endlessSyncStatus by remember(effectiveEmpire) {
        mutableStateOf(
            if (pendingClaimWaves.isNotEmpty()) EndlessSyncStatus.PENDING_OFFLINE else EndlessSyncStatus.IDLE
        )
    }

    val engineRef = remember { mutableStateOf<GameEngine?>(null) }

    fun publishEndlessProgress(targetEngine: GameEngine, wavesDone: Int = targetEngine.wavesCompleted) {
        bestEndlessWave = maxOf(bestEndlessWave, targetEngine.currentWave)
        bestEndlessScore = maxOf(bestEndlessScore, targetEngine.score)
        bestTotalRegularKills = maxOf(bestTotalRegularKills, targetEngine.endlessTotalRegularKills)
        bestBossesDefeated = maxOf(bestBossesDefeated, targetEngine.endlessBossesDefeated)
        val empCallback = onUpdateEmpireEndlessRecord
        if (empCallback != null) {
            empCallback(
                targetEngine.selectedEmpire,
                bestEndlessWave,
                bestEndlessScore,
                wavesDone,
                bestTotalRegularKills,
                targetEngine.endlessCycleKills,
                bestBossesDefeated
            )
        } else {
            onUpdateEndlessRecord(
                bestEndlessWave,
                bestEndlessScore,
                wavesDone,
                bestTotalRegularKills,
                bestBossesDefeated
            )
        }
    }

    fun snapshotEndlessCheckpoint(targetEngine: GameEngine): EndlessCheckpoint {
        return targetEngine.exportEndlessCheckpoint(
            sessionId = endlessSessionId,
            settledWaves = settledWaves.toSet(),
            pendingClaimWaves = pendingClaimWaves.toMap()
        )
    }

    suspend fun settlePendingWaves(targetEngine: GameEngine) {
        if (onStartEndlessSession == null || onClaimEndlessWave == null) {
            if (pendingClaimWaves.isNotEmpty()) {
                endlessSyncStatus = EndlessSyncStatus.PENDING_OFFLINE
                targetEngine.updateEndlessMetadata(bestEndlessWave, bestEndlessScore, endlessSyncStatus)
            }
            return
        }
        var sid = endlessSessionId
        if (sid.isNullOrBlank()) {
            val sessionResult = onStartEndlessSession(targetEngine.selectedEmpire)
            sid = sessionResult.getOrNull()
            if (!sid.isNullOrBlank()) {
                endlessSessionId = sid
            } else {
                endlessSyncStatus = EndlessSyncStatus.PENDING_OFFLINE
                targetEngine.updateEndlessMetadata(bestEndlessWave, bestEndlessScore, endlessSyncStatus)
                if (!targetEngine.isGameOver) {
                    onSaveEndlessCheckpoint(snapshotEndlessCheckpoint(targetEngine))
                }
                return
            }
        }

        val sortedWaves = pendingClaimWaves.keys.sorted()
        var encounteredFailure = false
        for (waveNum in sortedWaves) {
            if (settledWaves.contains(waveNum)) {
                pendingClaimWaves.remove(waveNum)
                continue
            }
            val waveKills = pendingClaimWaves[waveNum] ?: continue
            if (!inFlightWaves.add(waveNum)) continue
            try {
                val claimRes = onClaimEndlessWave(sid, waveNum, waveKills)
                claimRes.onSuccess { outcome ->
                    settledWaves.add(waveNum)
                    pendingClaimWaves.remove(waveNum)
                    if (!outcome.alreadyClaimed && outcome.creditsAwarded > 0) {
                        targetEngine.applyEndlessWaveCredits(waveNum, outcome.creditsAwarded)
                    }
                    bestEndlessWave = maxOf(bestEndlessWave, outcome.highestWave)
                    bestEndlessScore = maxOf(bestEndlessScore, outcome.bestSurvivalScore)
                    publishEndlessProgress(targetEngine, targetEngine.wavesCompleted)
                }.onFailure {
                    encounteredFailure = true
                }
            } finally {
                inFlightWaves.remove(waveNum)
            }
            if (encounteredFailure) break
        }

        endlessSyncStatus = if (encounteredFailure || pendingClaimWaves.isNotEmpty()) {
            EndlessSyncStatus.PENDING_OFFLINE
        } else {
            EndlessSyncStatus.SYNCED
        }
        targetEngine.updateEndlessMetadata(bestEndlessWave, bestEndlessScore, endlessSyncStatus)
        if (!targetEngine.isGameOver) {
            onSaveEndlessCheckpoint(snapshotEndlessCheckpoint(targetEngine))
        }
    }

    val engine = remember(
        effectiveEmpire,
        profile.selectedHelicopterClass,
        profile.selectedSkin,
        activeUpgradesSnapshot
    ) {
        GameEngine(
            selectedEmpire = effectiveEmpire,
            audioSystem = audioSystem,
            initialHeloClass = profile.selectedHelicopterClass,
            initialSkin = profile.selectedSkin,
            initialUpgrades = activeUpgradesSnapshot,
            initialScreenShakeEnabled = tacticalSettings.screenShakeEnabled,
            initialAutoFire = tacticalSettings.autoFireByDefault,
            gameMode = GameMode.ENDLESS_SURVIVAL,
            initialEndlessRegularKills = initialEmpireProgress.regularKills,
            initialEndlessCycleKills = initialEmpireProgress.cycleKills,
            initialEndlessBossesDefeated = initialEmpireProgress.bossesDefeated,
            onEndlessWaveCompleted = { event ->
                if (!settledWaves.contains(event.waveNumber) && !pendingClaimWaves.containsKey(event.waveNumber)) {
                    pendingClaimWaves[event.waveNumber] = event.waveKills
                }
                bestEndlessWave = maxOf(bestEndlessWave, event.waveNumber + 1)
                bestEndlessScore = maxOf(bestEndlessScore, event.survivalScore)
                val activeEngine = engineRef.value
                if (activeEngine != null) {
                    publishEndlessProgress(activeEngine, event.waveNumber)
                    activeEngine.updateEndlessMetadata(bestEndlessWave, bestEndlessScore, endlessSyncStatus)
                    if (!activeEngine.isGameOver) {
                        onSaveEndlessCheckpoint(snapshotEndlessCheckpoint(activeEngine))
                    }
                    coroutineScope.launch {
                        settlePendingWaves(activeEngine)
                    }
                }
            },
            onEndlessBossDefeated = { event ->
                bestEndlessScore = maxOf(bestEndlessScore, event.survivalScore)
                val activeEngine = engineRef.value
                if (activeEngine != null) {
                    publishEndlessProgress(activeEngine, activeEngine.wavesCompleted)
                    activeEngine.updateEndlessMetadata(bestEndlessWave, bestEndlessScore, endlessSyncStatus)
                    if (!activeEngine.isGameOver) {
                        onSaveEndlessCheckpoint(snapshotEndlessCheckpoint(activeEngine))
                    }
                } else {
                    bestTotalRegularKills = maxOf(bestTotalRegularKills, event.totalRegularKills)
                    bestBossesDefeated = maxOf(bestBossesDefeated, event.bossNumber)
                    onUpdateEndlessRecord(bestEndlessWave, bestEndlessScore, 0, bestTotalRegularKills, bestBossesDefeated)
                    onUpdateEmpireEndlessRecord?.invoke(
                        event.empire,
                        bestEndlessWave,
                        bestEndlessScore,
                        0,
                        bestTotalRegularKills,
                        0,
                        bestBossesDefeated
                    )
                }
            }
        ).also { engineRef.value = it }
    }
    LaunchedEffect(engine, tacticalSettings.screenShakeEnabled) {
        engine.isScreenShakeEnabled = tacticalSettings.screenShakeEnabled
    }

    val enemySpriteAtlas = remember(context) {
        com.example.game.engine.EnemySpriteAtlas.fromResources(context.resources)
    }
    val renderer = remember(enemySpriteAtlas) { Renderer3D(enemySpriteAtlas) }
    val perfMonitor = remember(effectiveEmpire) { FramePerfMonitor("ENDLESS_${effectiveEmpire.name}") }
    val hudState by engine.hudState.collectAsState()
    var isPaused by remember { mutableStateOf(false) }
    var isExitingBattle by remember { mutableStateOf(false) }
    var skipSaveOnDispose by remember { mutableStateOf(false) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var isLandscapeViewportStable by remember { mutableStateOf(false) }
    var frameTick by remember { mutableLongStateOf(0L) }
    var isBannerVisible by remember { mutableStateOf(true) }

    LaunchedEffect(engine, effectiveEmpire) {
        onStageLeftOffUpdated?.invoke(engine.selectedEmpire)
        onFlightInterruptedChanged?.invoke(true)
    }

    LaunchedEffect(
        engine,
        isPaused,
        isFullScreenAdShowing,
        isExitingBattle,
        hudState.isGameOver,
        tacticalSettings.isMusicActive,
        tacticalSettings.isSfxActive,
        tacticalSettings.musicVolume,
        tacticalSettings.sfxVolume
    ) {
        engine.isPaused = isPaused || isFullScreenAdShowing || isExitingBattle
        engine.syncMusicContext()
        val canPlayBattleAudio = !isPaused &&
            !isFullScreenAdShowing &&
            !isExitingBattle &&
            !hudState.isGameOver

        if (canPlayBattleAudio && tacticalSettings.isMusicActive) {
            audioSystem.startMusic()
        } else {
            audioSystem.pauseMusic()
        }

        if (canPlayBattleAudio && tacticalSettings.isSfxActive) {
            audioSystem.startAmbience()
        } else {
            audioSystem.pauseAmbience()
        }
    }

    LaunchedEffect(viewportSize) {
        val isLandscape = viewportSize.width > viewportSize.height && viewportSize.width > 0 && viewportSize.height > 0
        if (!isLandscape) {
            isLandscapeViewportStable = false
        } else {
            withFrameNanos { }
            isLandscapeViewportStable = true
        }
    }

    // Restore Endless checkpoint + start/sync Endless Cloud Session
    LaunchedEffect(engine, resumeEndlessCheckpoint) {
        if (resumeEndlessCheckpoint != null) {
            engine.restoreFromEndlessCheckpoint(resumeEndlessCheckpoint)
        }
        bestEndlessWave = maxOf(bestEndlessWave, engine.currentWave)
        bestEndlessScore = maxOf(bestEndlessScore, engine.score)
        bestTotalRegularKills = maxOf(bestTotalRegularKills, engine.endlessTotalRegularKills)
        bestBossesDefeated = maxOf(bestBossesDefeated, engine.endlessBossesDefeated)
        engine.updateEndlessMetadata(bestEndlessWave, bestEndlessScore, endlessSyncStatus)
        if (endlessSessionId.isNullOrBlank() && onStartEndlessSession != null) {
            val res = onStartEndlessSession(engine.selectedEmpire)
            res.onSuccess { sid ->
                endlessSessionId = sid
                if (pendingClaimWaves.isNotEmpty()) {
                    settlePendingWaves(engine)
                } else {
                    endlessSyncStatus = EndlessSyncStatus.SYNCED
                    engine.updateEndlessMetadata(bestEndlessWave, bestEndlessScore, endlessSyncStatus)
                }
            }.onFailure {
                endlessSyncStatus = EndlessSyncStatus.PENDING_OFFLINE
                engine.updateEndlessMetadata(bestEndlessWave, bestEndlessScore, endlessSyncStatus)
            }
        } else if (pendingClaimWaves.isNotEmpty()) {
            settlePendingWaves(engine)
        }
    }

    // Periodic milestone checkpoint auto-save (excludes 1Hz countdown ticks to prevent UI-thread churn)
    LaunchedEffect(
        engine,
        hudState.kills,
        hudState.currentWave,
        hudState.wavesCompleted,
        hudState.endlessBossesDefeated,
        hudState.bossEncounterState,
        hudState.isWaveCooldownActive,
        hudState.endlessTotalRegularKills / 10
    ) {
        if (!engine.isGameOver && (hudState.currentWave > 1 || hudState.wavesCompleted > 0 || hudState.score > 0 || hudState.kills > 0 || hudState.endlessTotalRegularKills > 0 || hudState.endlessBossesDefeated > 0 || hudState.isWaveCooldownActive)) {
            publishEndlessProgress(engine, hudState.wavesCompleted)
            onSaveEndlessCheckpoint(snapshotEndlessCheckpoint(engine))
        }
    }

    // Trigger Interstitial Ad upon 0/5 Hearts defeat and update Endless records
    LaunchedEffect(hudState.isGameOver) {
        if (hudState.isGameOver) {
            skipSaveOnDispose = true
            onFlightInterruptedChanged?.invoke(false)
            publishEndlessProgress(engine, engine.wavesCompleted)
            engine.updateEndlessMetadata(bestEndlessWave, bestEndlessScore, endlessSyncStatus)
            onClearEndlessCheckpoint()
            AdMobManager.showInterstitialIfReady(activity) {}
        }
    }

    // Auto-save active Endless checkpoint if composition exits unexpectedly (e.g. offline disconnect)
    DisposableEffect(engine) {
        onDispose {
            if (skipSaveOnDispose) return@onDispose
            publishEndlessProgress(engine, engine.wavesCompleted)
            if (!engine.isGameOver) {
                onSaveEndlessCheckpoint(snapshotEndlessCheckpoint(engine))
            } else {
                onClearEndlessCheckpoint()
            }
        }
    }

    // Preload ads on sortie launch and resume ONLY after consent permits ads
    val canRequestAds by AdConsentManager.canRequestAds.collectAsState()
    LaunchedEffect(canRequestAds, context) {
        if (canRequestAds) {
            AdMobManager.ensureAdsLoaded(context)
        }
    }
    val latestFullScreenAdShowing by androidx.compose.runtime.rememberUpdatedState(isFullScreenAdShowing)
    DisposableEffect(lifecycleOwner, context, canRequestAds, activity, isExitingBattle) {
        if (!isExitingBattle) {
            activity?.let { act ->
                if (act.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE) {
                    act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                }
            }
        }
        if (canRequestAds) {
            AdMobManager.ensureAdsLoaded(context)
        }
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE,
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> {
                    engine.clearMovementInputs()
                    if (!isExitingBattle && !latestFullScreenAdShowing && !engine.isGameOver) {
                        isPaused = true
                        engine.isPaused = true
                        publishEndlessProgress(engine, engine.wavesCompleted)
                        onSaveEndlessCheckpoint(snapshotEndlessCheckpoint(engine))
                    }
                    audioSystem.pauseMusic()
                    audioSystem.pauseAmbience()
                    audioSystem.abandonAudioFocus()
                }
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> {
                    activity?.let { AdMobManager.onHostActivityResumed(it) }
                    if (!isExitingBattle) {
                        activity?.let { act ->
                            if (act.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE) {
                                act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                            }
                        }
                    }
                    if (AdConsentManager.canRequestAds.value) {
                        AdMobManager.ensureAdsLoaded(context)
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val saveAndReturnToDashboard: () -> Unit = {
        if (!isExitingBattle) {
            isExitingBattle = true
            isPaused = true
            engine.clearMovementInputs()
            onFlightInterruptedChanged?.invoke(false)
            publishEndlessProgress(engine, engine.wavesCompleted)
            if (!engine.isGameOver) {
                onSaveEndlessCheckpoint(snapshotEndlessCheckpoint(engine))
            } else {
                skipSaveOnDispose = true
                onClearEndlessCheckpoint()
            }
            AdMobManager.showInterstitialIfReady(activity) {
                onReturnToMenu()
            }
        }
    }

    // System back button saves checkpoint and returns to Dashboard
    BackHandler {
        saveAndReturnToDashboard()
    }

    // High performance 60 FPS game loop gated on stable landscape viewport & active battle state
    LaunchedEffect(engine, isPaused, isFullScreenAdShowing, isLandscapeViewportStable, isExitingBattle) {
        if (isPaused || isFullScreenAdShowing || !isLandscapeViewportStable || isExitingBattle) {
            return@LaunchedEffect
        }
        var lastFrameTime = 0L
        while (true) {
            withFrameNanos { frameTimeNanos ->
                if (lastFrameTime != 0L) {
                    val delta = ((frameTimeNanos - lastFrameTime) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                    val updateStartNanos = System.nanoTime()
                    engine.update(delta)
                    perfMonitor.recordUpdateNanos(System.nanoTime() - updateStartNanos)
                }
                lastFrameTime = frameTimeNanos
                frameTick++
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF090D14))
    ) {
        com.example.game.ads.UpperGameplayBannerDock(
            isBannerVisible = isBannerVisible,
            onSetBannerVisible = { isBannerVisible = it }
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .background(Color(0xFF0E1621))
                .onSizeChanged { viewportSize = it }
        ) {
            if (isLandscapeViewportStable) {
                Canvas(modifier = Modifier.fillMaxSize().clipToBounds()) {
                    @Suppress("UNUSED_VARIABLE")
                    val currentTick = frameTick
                    if (size.width > size.height && size.width > 0f && size.height > 0f) {
                        val renderStartNanos = System.nanoTime()
                        renderer.render(this, engine, size.width, size.height)
                        perfMonitor.recordRenderNanos(System.nanoTime() - renderStartNanos)
                    }
                }

                HudOverlay(
                    hudState = hudState,
                    engine = engine,
                    onPauseClick = {
                        isPaused = true
                        engine.isPaused = true
                        onFlightInterruptedChanged?.invoke(false)
                    },
                    onPauseStateChange = { paused ->
                        isPaused = paused
                        engine.isPaused = paused
                        if (paused && !engine.isGameOver) {
                            onFlightInterruptedChanged?.invoke(false)
                            publishEndlessProgress(engine, engine.wavesCompleted)
                            onSaveEndlessCheckpoint(snapshotEndlessCheckpoint(engine))
                        } else if (!paused && !engine.isGameOver) {
                            onFlightInterruptedChanged?.invoke(true)
                        }
                    },
                    onSaveAndReturnToDashboard = saveAndReturnToDashboard,
                    onReturnToMenu = {
                        if (!isExitingBattle) {
                            isExitingBattle = true
                            skipSaveOnDispose = true
                            isPaused = true
                            engine.clearMovementInputs()
                            onFlightInterruptedChanged?.invoke(false)
                            publishEndlessProgress(engine, engine.wavesCompleted)
                            onClearEndlessCheckpoint()
                            AdMobManager.showInterstitialIfReady(activity) {
                                onReturnToMenu()
                            }
                        }
                    },
                    onRestartSortie = {
                        onClearEndlessCheckpoint()
                        settledWaves.clear()
                        pendingClaimWaves.clear()
                        inFlightWaves.clear()
                        endlessSessionId = null
                        endlessSyncStatus = EndlessSyncStatus.IDLE
                        AdMobManager.showInterstitialIfReady(activity) {
                            isPaused = false
                            engine.resetBattle(preserveEndlessCumulative = true)
                            engine.updateEndlessMetadata(bestEndlessWave, bestEndlessScore, endlessSyncStatus)
                            if (onStartEndlessSession != null) {
                                coroutineScope.launch {
                                    val res = onStartEndlessSession(engine.selectedEmpire)
                                    res.onSuccess { sid ->
                                        endlessSessionId = sid
                                        endlessSyncStatus = EndlessSyncStatus.SYNCED
                                    }.onFailure {
                                        endlessSyncStatus = EndlessSyncStatus.PENDING_OFFLINE
                                    }
                                    engine.updateEndlessMetadata(bestEndlessWave, bestEndlessScore, endlessSyncStatus)
                                }
                            }
                        }
                    },
                    adContinueQuota = adContinueQuota,
                    onWatchAdContinue = if (onWatchAdContinue != null) {
                        { onContinued, onStatus ->
                            onWatchAdContinue(
                                {
                                    engine.continueAfterAdReward()
                                    onSaveEndlessCheckpoint(snapshotEndlessCheckpoint(engine))
                                    onContinued()
                                },
                                onStatus
                            )
                        }
                    } else null,
                    hapticsEnabled = tacticalSettings.hapticsEnabled,
                    soundAndMusicEnabled = tacticalSettings.soundAndMusicEnabled,
                    onToggleSoundAndMusic = { enabled ->
                        settingsManager.setSoundAndMusicEnabled(enabled)
                    },
                    sfxEnabled = tacticalSettings.isSfxActive,
                    onToggleSfx = { enabled ->
                        settingsManager.setSfxEnabled(enabled)
                    },
                    musicEnabled = tacticalSettings.isMusicActive,
                    onToggleMusic = { enabled ->
                        settingsManager.setMusicEnabled(enabled)
                    },
                    radioEnabled = tacticalSettings.isRadioActive,
                    onToggleRadio = { enabled ->
                        settingsManager.setRadioEnabled(enabled)
                    },
                    musicVolume = tacticalSettings.musicVolume,
                    onMusicVolumeChange = { vol ->
                        settingsManager.setMusicVolume(vol)
                    },
                    sfxVolume = tacticalSettings.sfxVolume,
                    onSfxVolumeChange = { vol ->
                        settingsManager.setSfxVolume(vol)
                    }
                )
            }
        }
    }
}
