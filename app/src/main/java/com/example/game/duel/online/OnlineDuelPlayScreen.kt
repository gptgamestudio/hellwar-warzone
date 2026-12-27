package com.example.game.duel.online

import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Handshake
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.game.ads.AdConsentManager
import com.example.game.ads.AdMobManager
import com.example.game.ads.UpperGameplayBannerDock
import com.example.game.ads.findActivity
import com.example.game.audio.CombatAudioSystem
import com.example.game.audio.MusicPhase
import com.example.game.duel.ai.DuelAiDifficulty
import com.example.game.duel.model.DuelConfig
import com.example.game.duel.model.DuelManualFireInputLatch
import com.example.game.duel.model.DuelMatchStatus
import com.example.game.duel.model.DuelStateSnapshot
import com.example.game.duel.model.DuelWinReason
import com.example.game.duel.model.PilotSlot
import com.example.game.duel.ui.DuelAudioCoordinator
import com.example.game.duel.ui.DuelCameraFraming
import com.example.game.duel.ui.DuelHudOverlay
import com.example.game.engine.Camera3D
import com.example.game.engine.EnemySpriteAtlas
import com.example.game.engine.FramePerfMonitor
import com.example.game.engine.Renderer3D
import com.example.game.model.HelicopterClass
import com.example.game.model.HelicopterSkin
import com.example.game.model.PlayerProfile
import com.example.game.network.TacticalSettingsManager

/**
 * Global 1v1 Online gameplay screen.
 * - Strictly renders server-authoritative compact snapshots via existing Renderer3D.renderDuel(..., localSlot)
 * - Reuses DuelCameraFraming, DuelHudOverlay (joystick, weapons, lock, countdown), CombatAudioSystem & DuelAudioCoordinator
 * - Enforces Winner / Loser AdMob split:
 *   * Winner: NO post-match interstitial ad; returns to waiting-for-next-challenger lobby
 *   * Loser: Single interstitial ad attempt when ready/consent-compliant; then returns to lobby
 *   * Draw: No forced loser ad; returns to lobby
 */
@Composable
fun OnlineDuelPlayScreen(
    profile: PlayerProfile,
    viewModel: OnlineDuelViewModel,
    onReturnToLobby: () -> Unit,
    onReturnToMainMenu: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by viewModel.uiState.collectAsState()

    val settingsManager = remember(context) { TacticalSettingsManager.getInstance(context) }
    val tacticalSettings by settingsManager.settings.collectAsState()
    val isFullScreenAdShowing by AdMobManager.isFullScreenAdShowing.collectAsState()

    val audioSystem = remember(context) { CombatAudioSystem(context.applicationContext) }
    val audioCoordinator = remember(uiState.matchId, uiState.localSlot) {
        DuelAudioCoordinator(localPilotId = if (uiState.localSlot == PilotSlot.PLAYER_1) "slot_p1" else "slot_p2")
    }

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
            audioSystem.pauseMusic()
            audioSystem.pauseAmbience()
            audioSystem.abandonAudioFocus()
            audioSystem.release()
        }
    }

    val renderConfig = remember(uiState.selectedEmpire, uiState.enforceAiStandoff, uiState.aiMinSeparationDistance, uiState.matchDurationSec) {
        DuelConfig(
            endlessArena = true,
            enforceAiStandoff = uiState.enforceAiStandoff,
            aiMinSeparationDistance = uiState.aiMinSeparationDistance,
            matchDurationSec = uiState.matchDurationSec,
            statBalanceMode = uiState.selectedBalanceMode,
            empire = uiState.selectedEmpire
        )
    }

    val camera = remember { Camera3D() }
    var hasSnappedInitialCamera by remember(uiState.matchId) { mutableStateOf(false) }
    var cameraZoom by remember(camera) { mutableFloatStateOf(camera.zoom) }
    val spriteAtlas = remember(context) { EnemySpriteAtlas.fromResources(context.resources) }
    val renderer = remember(spriteAtlas) { Renderer3D(spriteAtlas) }
    val perfMonitor = remember(uiState.matchId, uiState.selectedEmpire) {
        FramePerfMonitor("ONLINE_PVP_${uiState.selectedEmpire.name}")
    }
    val effectsController = remember(uiState.matchId) { OnlineVisualEffectsController() }
    val latestScreenShakeEnabled by androidx.compose.runtime.rememberUpdatedState(tacticalSettings.screenShakeEnabled)
    val inputLatch = remember(uiState.matchId) { DuelManualFireInputLatch() }

    DisposableEffect(effectsController) {
        onDispose {
            effectsController.reset()
        }
    }

    var isMenuOpen by remember { mutableStateOf(false) }
    var isExiting by remember { mutableStateOf(false) }
    var isBannerVisible by remember { mutableStateOf(true) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var isLandscapeViewportStable by remember { mutableStateOf(false) }
    var frameTick by remember { mutableLongStateOf(0L) }
    var elapsedMatchSec by remember(uiState.matchId) { mutableFloatStateOf(0f) }

    val p1Class = if (uiState.localSlot == PilotSlot.PLAYER_1) {
        uiState.selectedHelicopterClass
    } else {
        uiState.opponent?.loadout?.helicopterClass ?: HelicopterClass.SCOUT
    }
    val p2Class = if (uiState.localSlot == PilotSlot.PLAYER_2) {
        uiState.selectedHelicopterClass
    } else {
        uiState.opponent?.loadout?.helicopterClass ?: HelicopterClass.SCOUT
    }
    val p1Callsign = if (uiState.localSlot == PilotSlot.PLAYER_1) profile.callsign else (uiState.opponent?.displayName ?: "CHALLENGER")
    val p2Callsign = if (uiState.localSlot == PilotSlot.PLAYER_2) profile.callsign else (uiState.opponent?.displayName ?: "CHALLENGER")
    val p1Skin = if (uiState.localSlot == PilotSlot.PLAYER_1) profile.selectedSkin else HelicopterSkin.TACTICAL_BLACK
    val p2Skin = if (uiState.localSlot == PilotSlot.PLAYER_2) profile.selectedSkin else HelicopterSkin.TACTICAL_BLACK

    val opponentRoleTag = remember(uiState.isAiOpponent, uiState.opponent) {
        if (uiState.isAiOpponent) {
            "AI ${uiState.opponent?.aiDifficulty?.title ?: "VETERAN"}"
        } else {
            "PVP PILOT"
        }
    }

    var renderedWorldSnapshot by remember(uiState.matchId) { mutableStateOf<DuelStateSnapshot?>(null) }

    // Music, ambience, and online Military Radio event cues
    LaunchedEffect(
        uiState.phase,
        uiState.selectedEmpire,
        isFullScreenAdShowing,
        isExiting,
        tacticalSettings.isMusicActive,
        tacticalSettings.isSfxActive
    ) {
        val musicPhase = when (uiState.phase) {
            OnlineDuelState.ACTIVE -> MusicPhase.REGULAR_COMBAT
            OnlineDuelState.FINISHED -> MusicPhase.VICTORY_CUE
            else -> MusicPhase.EXPLORATION
        }
        audioSystem.setMusicContext(empire = uiState.selectedEmpire, phase = musicPhase)

        val canPlay = !isFullScreenAdShowing && !isExiting && uiState.phase != OnlineDuelState.FINISHED
        if (canPlay && tacticalSettings.isMusicActive) audioSystem.startMusic() else audioSystem.pauseMusic()
        if (canPlay && tacticalSettings.isSfxActive) audioSystem.startAmbience() else audioSystem.pauseAmbience()

        if (uiState.phase == OnlineDuelState.RECONNECTING) {
            audioSystem.playRadioOnlineConnectionLost()
        }
    }

    var previousOnlinePhase by remember(uiState.matchId) { mutableStateOf(uiState.phase) }
    LaunchedEffect(uiState.phase) {
        if (previousOnlinePhase == OnlineDuelState.RECONNECTING && uiState.phase == OnlineDuelState.ACTIVE) {
            audioSystem.playRadioOnlineReconnected()
        }
        previousOnlinePhase = uiState.phase
    }

    LaunchedEffect(uiState.phase) {
        if (uiState.phase == OnlineDuelState.FINISHED || uiState.phase == OnlineDuelState.ERROR) {
            isMenuOpen = false
        }
    }

    // Winner / Loser AdMob Split + Unified 3-2-1 WAIT FOR OPPONENT countdown:
    // - WINNER / DRAW: NEVER triggers an interstitial ad; immediately shows 3-2-1 countdown, then waits for next challenger.
    // - LOSER: Sees Defeat result, gets a single interstitial attempt when available/consented;
    //          AFTER dismissal (or if unavailable), shows 3-2-1 countdown, then auto-requeues.
    val matchResult = uiState.matchResult
    var isOnlineAdDone by remember(matchResult?.matchId) { mutableStateOf(false) }
    var onlineWaitCountdownSec by remember(matchResult?.matchId) { mutableIntStateOf(3) }

    LaunchedEffect(matchResult?.matchId) {
        val mr = matchResult ?: return@LaunchedEffect
        if (mr.verdict == OnlineOutcomeVerdict.LOSS && mr.shouldShowLoserAd) {
            kotlinx.coroutines.delay(900L)
            if (!isExiting && viewModel.markLoserAdConsumed(mr.matchId)) {
                AdMobManager.showInterstitialIfReady(activity) {
                    isOnlineAdDone = true
                }
            } else {
                isOnlineAdDone = true
            }
        } else {
            isOnlineAdDone = true
        }
    }

    // Safety fallback: if a post-match ad callback is ever lost while no fullscreen ad is visible,
    // unblock the outcome countdown so the losing player can never stay stuck waiting.
    LaunchedEffect(matchResult?.matchId, isOnlineAdDone, isFullScreenAdShowing) {
        if (matchResult != null && !isOnlineAdDone && !isFullScreenAdShowing) {
            kotlinx.coroutines.delay(5_000L)
            if (!isFullScreenAdShowing) {
                isOnlineAdDone = true
            }
        }
    }

    LaunchedEffect(uiState.phase, matchResult?.matchId, isOnlineAdDone, isExiting, isFullScreenAdShowing) {
        val mr = matchResult ?: return@LaunchedEffect
        if (uiState.phase == OnlineDuelState.FINISHED && isOnlineAdDone && !isExiting && !isFullScreenAdShowing) {
            for (sec in 3 downTo 1) {
                onlineWaitCountdownSec = sec
                kotlinx.coroutines.delay(1_000L)
                if (isExiting || isFullScreenAdShowing) return@LaunchedEffect
            }
            if (!isExiting) {
                isExiting = true
                inputLatch.clearAll()
                viewModel.returnToLobbyFromFinished(autoWaitForWinner = true, autoQueueForLoser = true)
                onReturnToLobby()
            }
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

    DisposableEffect(lifecycleOwner, activity, isExiting) {
        if (!isExiting) {
            activity?.let { act ->
                if (act.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE) {
                    act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                }
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    inputLatch.clearAll()
                    viewModel.onAppPaused()
                    audioSystem.pauseMusic()
                    audioSystem.pauseAmbience()
                    audioSystem.abandonAudioFocus()
                }
                Lifecycle.Event.ON_RESUME -> {
                    activity?.let { AdMobManager.onHostActivityResumed(it) }
                    viewModel.onAppResumed()
                    if (AdConsentManager.canRequestAds.value) {
                        AdMobManager.ensureAdsLoaded(context)
                    }
                    if (!isExiting && !isFullScreenAdShowing && uiState.phase != OnlineDuelState.FINISHED) {
                        if (tacticalSettings.isMusicActive) audioSystem.startMusic()
                        if (tacticalSettings.isSfxActive) audioSystem.startAmbience()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler {
        if (uiState.phase == OnlineDuelState.FINISHED) {
            if (!isExiting) {
                isExiting = true
                inputLatch.clearAll()
                viewModel.returnToLobbyFromFinished()
                onReturnToLobby()
            }
        } else {
            inputLatch.clearAll()
            isMenuOpen = !isMenuOpen
        }
    }

    // Visual render + throttled input dispatch loop (NO local simulation / damage / outcome math!)
    LaunchedEffect(uiState.matchId, isLandscapeViewportStable, isExiting) {
        if (!isLandscapeViewportStable || isExiting) return@LaunchedEffect
        var lastFrameNs = 0L
        while (true) {
            withFrameNanos { frameNs ->
                val deltaSec = if (lastFrameNs == 0L) 0.016f else ((frameNs - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                lastFrameNs = frameNs

                val currentState = viewModel.uiState.value
                val serverSnap = currentState.latestSnapshot
                if (currentState.phase == OnlineDuelState.ACTIVE) {
                    elapsedMatchSec += deltaSec
                }

                // Dispatch manual player inputs ONLY when server says match is ACTIVE
                if (currentState.phase == OnlineDuelState.ACTIVE && !isMenuOpen) {
                    val pInput = inputLatch.peekInput(status = DuelMatchStatus.ACTIVE, isPaused = false)
                    val sent = viewModel.sendGameplayInput(
                        moveX = pInput.moveX,
                        moveY = pInput.moveY,
                        firePrimary = pInput.isFiringMg || pInput.fireMgTap,
                        fireRocket = pInput.fireRockets,
                        fireMissile = pInput.fireMissile,
                        deployFlare = pInput.activateFlare
                    )
                    if (sent) {
                        inputLatch.markSimulationStepped(true)
                    }
                } else {
                    inputLatch.clearAll()
                }

                // Interpolate positions visually between authoritative server snapshots
                if (serverSnap != null) {
                    val updateStartNanos = System.nanoTime()
                    val (interpP1, interpP2) = viewModel.visualInterpolator.stepVisual(deltaSec)
                    effectsController.step(deltaSec)
                    effectsController.onAuthoritativeSnapshot(
                        snap = serverSnap,
                        localSlot = currentState.localSlot,
                        camera = camera,
                        screenShakeEnabled = latestScreenShakeEnabled,
                        isReconnecting = currentState.phase == OnlineDuelState.RECONNECTING
                    )
                    val worldSnap = OnlineSnapshotMapper.toDuelStateSnapshot(
                        snap = serverSnap,
                        p1Callsign = p1Callsign,
                        p2Callsign = p2Callsign,
                        p1Class = p1Class,
                        p2Class = p2Class,
                        p1Skin = p1Skin,
                        p2Skin = p2Skin,
                        elapsedMatchSec = elapsedMatchSec,
                        countdownRemainingSec = currentState.countdownRemainingSec,
                        interpP1Pos = interpP1,
                        interpP2Pos = interpP2
                    )
                    renderedWorldSnapshot = worldSnap

                    // Follow the local pilot cleanly with upright DuelCameraFraming
                    val localPilot = if (currentState.localSlot == PilotSlot.PLAYER_1) worldSnap.player1 else worldSnap.player2
                    val remotePilot = if (currentState.localSlot == PilotSlot.PLAYER_1) worldSnap.player2 else worldSnap.player1
                    if (!hasSnappedInitialCamera) {
                        val initTarget = DuelCameraFraming.computeCameraTarget(
                            p1Pos = localPilot.pos,
                            p2Pos = remotePilot.pos,
                            config = renderConfig,
                            p1Vel = localPilot.velocity,
                            p1HeadingAngle = localPilot.headingAngle
                        )
                        camera.x = initTarget.x
                        camera.y = initTarget.y
                        camera.z = initTarget.z
                        camera.resetFollowState()
                        hasSnappedInitialCamera = true
                    } else {
                        DuelCameraFraming.updateCamera(
                            camera = camera,
                            p1Pos = localPilot.pos,
                            p2Pos = remotePilot.pos,
                            deltaSec = deltaSec,
                            config = renderConfig,
                            p1Vel = localPilot.velocity,
                            p1HeadingAngle = localPilot.headingAngle
                        )
                    }
                    perfMonitor.recordUpdateNanos(System.nanoTime() - updateStartNanos)

                    if (!isFullScreenAdShowing && !isExiting) {
                        val hudSnap = OnlineSnapshotMapper.toLocalPerspectiveHudSnapshot(worldSnap, currentState.localSlot)
                        audioCoordinator.onSnapshot(hudSnap, audioSystem)
                    }
                }
                frameTick++
            }
        }
    }

    val worldSnap = renderedWorldSnapshot
    val hudSnapshot = remember(worldSnap, uiState.localSlot, uiState.phase, uiState.countdownRemainingSec) {
        worldSnap?.let {
            val statusOverride = when (uiState.phase) {
                OnlineDuelState.COUNTDOWN -> DuelMatchStatus.COUNTDOWN
                OnlineDuelState.ACTIVE -> DuelMatchStatus.ACTIVE
                OnlineDuelState.FINISHED -> DuelMatchStatus.FINISHED
                else -> it.status
            }
            OnlineSnapshotMapper.toLocalPerspectiveHudSnapshot(
                it.copy(status = statusOverride, countdownRemainingSec = uiState.countdownRemainingSec),
                uiState.localSlot
            )
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF090D14))
    ) {
        UpperGameplayBannerDock(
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
            if (isLandscapeViewportStable && worldSnap != null) {
                Canvas(modifier = Modifier.fillMaxSize().clipToBounds()) {
                    @Suppress("UNUSED_VARIABLE")
                    val tick = frameTick
                    if (size.width > size.height && size.width > 0f && size.height > 0f) {
                        val renderStartNanos = System.nanoTime()
                        val localParticles = effectsController.activeParticles
                        val drawSnapshot = if (localParticles.isEmpty()) {
                            worldSnap
                        } else {
                            worldSnap.copy(particles = localParticles)
                        }
                        renderer.renderDuel(
                            scope = this,
                            snapshot = drawSnapshot,
                            camera = camera,
                            empire = uiState.selectedEmpire,
                            config = renderConfig,
                            localSlot = uiState.localSlot,
                            width = size.width,
                            height = size.height
                        )
                        perfMonitor.recordRenderNanos(System.nanoTime() - renderStartNanos)
                    }
                }
            }

            if (isLandscapeViewportStable && hudSnapshot != null) {
                val controlsAllowed = uiState.phase == OnlineDuelState.ACTIVE && !isMenuOpen
                DuelHudOverlay(
                    snapshot = hudSnapshot,
                    aiDifficulty = uiState.opponent?.aiDifficulty ?: DuelAiDifficulty.VETERAN,
                    cameraZoom = cameraZoom,
                    isPaused = isMenuOpen,
                    stageNumber = if (uiState.isAiOpponent) uiState.onlineAiStage else null,
                    boutInStage = if (uiState.isAiOpponent) (uiState.onlineAiDefeatedInStage + 1).coerceIn(1, 4) else null,
                    onJoystickInput = { x, y -> inputLatch.onJoystick(x, y, controlsEnabled = controlsAllowed) },
                    onMgFireHoldingChange = { holding -> inputLatch.onMgHoldChanged(holding, controlsEnabled = controlsAllowed) },
                    onMgFireTap = { inputLatch.onMgTap(controlsEnabled = controlsAllowed) },
                    onFireRockets = { inputLatch.onFireRockets(controlsEnabled = controlsAllowed) },
                    onFireMissile = { inputLatch.onFireMissile(controlsEnabled = controlsAllowed) },
                    onActivateFlare = { inputLatch.onActivateFlare(controlsEnabled = controlsAllowed) },
                    onZoomOut = { cameraZoom = camera.zoomOut() },
                    onZoomIn = { cameraZoom = camera.zoomIn() },
                    onPauseClick = {
                        inputLatch.clearAll()
                        isMenuOpen = true
                    },
                    onResumeClick = { isMenuOpen = false },
                    onRematchClick = {},
                    onChangeSetupClick = {},
                    onReturnToMenuClick = {},
                    hapticsEnabled = tacticalSettings.hapticsEnabled,
                    soundAndMusicEnabled = tacticalSettings.soundAndMusicEnabled,
                    onToggleSoundAndMusic = { settingsManager.setSoundAndMusicEnabled(it) },
                    sfxEnabled = tacticalSettings.isSfxActive,
                    onToggleSfx = { settingsManager.setSfxEnabled(it) },
                    musicEnabled = tacticalSettings.isMusicActive,
                    onToggleMusic = { settingsManager.setMusicEnabled(it) },
                    radioEnabled = tacticalSettings.isRadioActive,
                    onToggleRadio = { settingsManager.setRadioEnabled(it) },
                    musicVolume = tacticalSettings.musicVolume,
                    onMusicVolumeChange = { settingsManager.setMusicVolume(it) },
                    sfxVolume = tacticalSettings.sfxVolume,
                    onSfxVolumeChange = { settingsManager.setSfxVolume(it) },
                    opponentRoleTagOverride = opponentRoleTag,
                    suppressLocalPauseAndOutcomeDialogs = true
                )
            } else if (uiState.phase != OnlineDuelState.FINISHED) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (uiState.phase == OnlineDuelState.COUNTDOWN) {
                            "LAUNCHING IN ${uiState.countdownRemainingSec.toInt().coerceAtLeast(1)}…"
                        } else {
                            "SYNCING AUTHORITATIVE ARENA…"
                        },
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace,
                        color = Color(0xFF00E5FF)
                    )
                }
            }

            // Reconnecting / Opponent Disconnected Overlay Banner
            val reconnectBannerText = when {
                uiState.phase == OnlineDuelState.RECONNECTING -> stringResource(R.string.online_hud_reconnecting)
                uiState.opponentDisconnectedGraceSec != null -> stringResource(
                    R.string.online_hud_opponent_disconnected,
                    uiState.opponentDisconnectedGraceSec ?: 0
                )
                else -> null
            }
            if (reconnectBannerText != null && uiState.phase != OnlineDuelState.FINISHED) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xDD78350F),
                    border = BorderStroke(1.2.dp, Color(0xFFF59E0B)),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 56.dp)
                        .testTag("online_reconnect_banner")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFFCD34D), modifier = Modifier.size(16.dp))
                        Text(
                            text = reconnectBannerText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace,
                            color = Color.White
                        )
                    }
                }
            }

            // Online Audio / Leave Menu (Server simulation NEVER pauses)
            if (isMenuOpen && uiState.phase != OnlineDuelState.FINISHED && uiState.phase != OnlineDuelState.ERROR) {
                OnlineMatchMenuOverlay(
                    musicEnabled = tacticalSettings.isMusicActive,
                    onToggleMusic = { settingsManager.setMusicEnabled(it) },
                    sfxEnabled = tacticalSettings.isSfxActive,
                    onToggleSfx = { settingsManager.setSfxEnabled(it) },
                    radioEnabled = tacticalSettings.isRadioActive,
                    onToggleRadio = { settingsManager.setRadioEnabled(it) },
                    onReturnToControls = { isMenuOpen = false },
                    onLeaveMatch = {
                        if (!isExiting) {
                            isExiting = true
                            inputLatch.clearAll()
                            viewModel.leaveActiveMatchAndDisconnect()
                            onReturnToLobby()
                        }
                    }
                )
            }

            // Online Winner / Loser / Draw Outcome Overlay with 3-2-1 WAIT FOR OPPONENT countdown
            if (uiState.phase == OnlineDuelState.FINISHED && uiState.matchResult != null) {
                OnlineOutcomeOverlay(
                    result = uiState.matchResult!!,
                    waitCountdownSec = onlineWaitCountdownSec,
                    isWaitingForPostMatchAd = !isOnlineAdDone,
                    onMainMenu = {
                        if (!isExiting) {
                            isExiting = true
                            inputLatch.clearAll()
                            viewModel.leaveActiveMatchAndDisconnect()
                            onReturnToMainMenu()
                        }
                    }
                )
            } else if (uiState.phase == OnlineDuelState.FINISHED) {
                val snapshotOutcome = uiState.latestSnapshot?.outcome
                val fallbackTitle = when {
                    snapshotOutcome?.isDraw == true -> stringResource(R.string.duel_outcome_draw)
                    snapshotOutcome?.winnerSlot != null && snapshotOutcome.winnerSlot == uiState.localSlot ->
                        stringResource(R.string.duel_outcome_victory)
                    snapshotOutcome?.winnerSlot != null && uiState.localSlot != null ->
                        stringResource(R.string.duel_outcome_defeat)
                    else -> "MATCH ENDED"
                }
                val fallbackAccent = when (fallbackTitle) {
                    stringResource(R.string.duel_outcome_victory) -> Color(0xFF22C55E)
                    stringResource(R.string.duel_outcome_defeat) -> Color(0xFFEF4444)
                    else -> Color(0xFFFBBF24)
                }
                OnlineRecoveryOverlay(
                    title = fallbackTitle,
                    message = "Match finished. If the final result does not appear automatically, return to the lobby.",
                    accent = fallbackAccent,
                    overlayTestTag = "online_finished_recovery_overlay",
                    lobbyButtonTestTag = "online_finished_recovery_lobby_button",
                    menuButtonTestTag = "online_finished_recovery_menu_button",
                    onReturnToLobby = {
                        if (!isExiting) {
                            isExiting = true
                            inputLatch.clearAll()
                            viewModel.leaveActiveMatchAndDisconnect()
                            onReturnToLobby()
                        }
                    },
                    onMainMenu = {
                        if (!isExiting) {
                            isExiting = true
                            inputLatch.clearAll()
                            viewModel.leaveActiveMatchAndDisconnect()
                            onReturnToMainMenu()
                        }
                    }
                )
            } else if (uiState.phase == OnlineDuelState.ERROR) {
                OnlineRecoveryOverlay(
                    title = "CONNECTION ENDED",
                    message = uiState.errorMessage ?: "Connection to the match server was lost.",
                    accent = Color(0xFFF59E0B),
                    overlayTestTag = "online_error_recovery_overlay",
                    lobbyButtonTestTag = "online_error_recovery_lobby_button",
                    menuButtonTestTag = "online_error_recovery_menu_button",
                    onReturnToLobby = {
                        if (!isExiting) {
                            isExiting = true
                            inputLatch.clearAll()
                            viewModel.leaveActiveMatchAndDisconnect()
                            onReturnToLobby()
                        }
                    },
                    onMainMenu = {
                        if (!isExiting) {
                            isExiting = true
                            inputLatch.clearAll()
                            viewModel.leaveActiveMatchAndDisconnect()
                            onReturnToMainMenu()
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun OnlineMatchMenuOverlay(
    musicEnabled: Boolean,
    onToggleMusic: (Boolean) -> Unit,
    sfxEnabled: Boolean,
    onToggleSfx: (Boolean) -> Unit,
    radioEnabled: Boolean,
    onToggleRadio: (Boolean) -> Unit,
    onReturnToControls: () -> Unit,
    onLeaveMatch: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xB8050A12))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = Color(0xF00E1621),
            border = BorderStroke(1.5.dp, Color(0xFF00E5FF)),
            modifier = Modifier
                .widthIn(max = 380.dp)
                .fillMaxWidth(0.86f)
                .testTag("online_match_menu_dialog")
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(18.dp)
            ) {
                Text(
                    text = stringResource(R.string.online_hud_menu_title),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    color = Color(0xFF00E5FF)
                )
                Text(
                    text = stringResource(R.string.online_hud_menu_subtitle),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = Color(0xFFFBBF24),
                    textAlign = TextAlign.Center
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Tactical Music", color = Color.White, fontSize = 13.sp)
                    Switch(checked = musicEnabled, onCheckedChange = onToggleMusic)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Combat SFX", color = Color.White, fontSize = 13.sp)
                    Switch(checked = sfxEnabled, onCheckedChange = onToggleSfx)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Military Radio", color = Color.White, fontSize = 13.sp)
                    Switch(checked = radioEnabled, onCheckedChange = onToggleRadio)
                }
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = onReturnToControls,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00E5FF)),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("online_menu_resume_button")
                ) {
                    Text(
                        text = stringResource(R.string.online_hud_resume_controls),
                        color = Color(0xFF090D14),
                        fontWeight = FontWeight.Black
                    )
                }
                OutlinedButton(
                    onClick = onLeaveMatch,
                    border = BorderStroke(1.dp, Color(0xFFEF4444)),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("online_menu_leave_button")
                ) {
                    Text(
                        text = stringResource(R.string.online_hud_leave_match),
                        color = Color(0xFFEF4444),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun OnlineOutcomeOverlay(
    result: OnlineMatchResultState,
    waitCountdownSec: Int,
    isWaitingForPostMatchAd: Boolean,
    onMainMenu: () -> Unit
) {
    val (title, accent, icon, note) = when (result.verdict) {
        OnlineOutcomeVerdict.WIN -> Quadruple(
            stringResource(R.string.duel_outcome_victory),
            Color(0xFF22C55E),
            Icons.Default.EmojiEvents,
            stringResource(R.string.online_outcome_winner_note)
        )
        OnlineOutcomeVerdict.LOSS -> Quadruple(
            stringResource(R.string.duel_outcome_defeat),
            Color(0xFFEF4444),
            Icons.Default.Warning,
            stringResource(R.string.online_outcome_loser_note)
        )
        OnlineOutcomeVerdict.DRAW, OnlineOutcomeVerdict.NONE -> Quadruple(
            stringResource(R.string.duel_outcome_draw),
            Color(0xFFFBBF24),
            Icons.Default.Handshake,
            "Equal combat durability."
        )
    }

    val reasonText = when (result.reason) {
        DuelWinReason.OPPONENT_DESTROYED -> "OPPONENT AIRCRAFT DESTROYED"
        DuelWinReason.TIME_EXPIRED_HIGHER_HP -> "HIGHER REMAINING DURABILITY"
        DuelWinReason.TIE_DRAW -> "TIE — EQUAL DURABILITY"
        DuelWinReason.FORFEIT -> "OPPONENT FORFEITED"
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xCC050A12))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
            .testTag("online_outcome_overlay")
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color(0xF50E1621),
            border = BorderStroke(2.dp, accent),
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth(0.88f)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(22.dp)
            ) {
                Icon(icon, contentDescription = title, tint = accent, modifier = Modifier.size(40.dp))
                Text(
                    text = title,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    color = accent,
                    modifier = Modifier.testTag("online_outcome_title")
                )
                Text(
                    text = reasonText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = note,
                    fontSize = 12.sp,
                    color = Color(0xFF94A3B8),
                    textAlign = TextAlign.Center
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (result.aiStageCleared) Color(0xFF1A2918) else Color(0xFF102030),
                    border = BorderStroke(
                        1.5.dp,
                        when {
                            result.aiStageCleared -> Color(0xFF22C55E)
                            isWaitingForPostMatchAd -> Color(0xFFFBBF24)
                            else -> Color(0xFF00E5FF)
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("online_wait_opponent_panel")
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Text(
                            text = when {
                                result.aiStageCleared -> stringResource(R.string.duel_stage_clear_title)
                                isWaitingForPostMatchAd -> stringResource(R.string.duel_outcome_wait_after_ad)
                                else -> stringResource(R.string.duel_outcome_wait_opponent)
                            },
                            fontSize = if (result.aiStageCleared) 13.sp else 11.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace,
                            color = when {
                                result.aiStageCleared -> Color(0xFF22C55E)
                                isWaitingForPostMatchAd -> Color(0xFFFBBF24)
                                else -> Color(0xFF00E5FF)
                            },
                            textAlign = TextAlign.Center
                        )
                        if (result.aiStageCleared) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.duel_stage_clear_sub, result.aiStageNumber),
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFFFBBF24),
                                textAlign = TextAlign.Center
                            )
                        }
                        if (!isWaitingForPostMatchAd) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "${waitCountdownSec.coerceIn(1, 3)}",
                                fontSize = 34.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFFFBBF24)
                            )
                            Text(
                                text = if (result.aiStageCleared) {
                                    stringResource(R.string.duel_stage_next_label, result.aiStageNumber + 1)
                                } else {
                                    stringResource(R.string.duel_outcome_wait_countdown, waitCountdownSec.coerceIn(1, 3))
                                },
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = Color.White,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = onMainMenu,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("online_outcome_menu_button")
                ) {
                    Text(
                        text = stringResource(R.string.online_outcome_menu),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}

@Composable
private fun OnlineRecoveryOverlay(
    title: String,
    message: String,
    accent: Color,
    overlayTestTag: String,
    lobbyButtonTestTag: String,
    menuButtonTestTag: String,
    onReturnToLobby: () -> Unit,
    onMainMenu: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xCC050A12))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
            .testTag(overlayTestTag)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color(0xF50E1621),
            border = BorderStroke(2.dp, accent),
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth(0.88f)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(22.dp)
            ) {
                Icon(Icons.Default.Warning, contentDescription = title, tint = accent, modifier = Modifier.size(36.dp))
                Text(
                    text = title,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    color = accent,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = message,
                    fontSize = 12.sp,
                    color = Color(0xFFCBD5E1),
                    textAlign = TextAlign.Center
                )
                Button(
                    onClick = onReturnToLobby,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00E5FF), contentColor = Color(0xFF051018)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag(lobbyButtonTestTag)
                ) {
                    Text(
                        text = "RETURN TO LOBBY",
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace
                    )
                }
                OutlinedButton(
                    onClick = onMainMenu,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag(menuButtonTestTag)
                ) {
                    Text(
                        text = stringResource(R.string.online_outcome_menu),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}

private data class Quadruple<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D
)
