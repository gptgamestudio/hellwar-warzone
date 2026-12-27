package com.example.game.duel.ui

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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.game.ads.AdConsentManager
import com.example.game.ads.AdMobManager
import com.example.game.ads.UpperGameplayBannerDock
import com.example.game.ads.findActivity
import com.example.game.audio.CombatAudioSystem
import com.example.game.audio.MusicPhase
import com.example.game.duel.ai.DuelAiController
import com.example.game.duel.ai.DuelAiDifficulty
import com.example.game.duel.engine.DuelEngine
import com.example.game.duel.model.DuelConfig
import com.example.game.duel.model.DuelManualFireInputLatch
import com.example.game.duel.model.DuelMatchStatus
import com.example.game.duel.model.DuelOutcome
import com.example.game.duel.model.DuelPilotLoadout
import com.example.game.duel.model.DuelStatBalanceMode
import com.example.game.duel.model.PilotSlot
import com.example.game.engine.Camera3D
import com.example.game.engine.EnemySpriteAtlas
import com.example.game.engine.FramePerfMonitor
import com.example.game.engine.Renderer3D
import com.example.game.engine.Vector3D
import com.example.game.model.EmpireType
import com.example.game.model.HelicopterClass
import com.example.game.model.HelicopterSkin
import com.example.game.model.HelicopterUpgrades
import com.example.game.model.PlayerProfile
import com.example.game.network.TacticalSettingsManager
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

internal object DuelCameraFraming {
    private const val LEAD_SMOOTH_RATE = 7.5f
    private const val BLEND_SMOOTH_RATE = 6.5f

    fun computeCameraTarget(
        p1Pos: Vector3D,
        @Suppress("UNUSED_PARAMETER") p2Pos: Vector3D,
        @Suppress("UNUSED_PARAMETER") config: DuelConfig = DuelConfig(),
        p1Vel: Vector3D = Vector3D(0f, 0f, 0f),
        p1HeadingAngle: Float = 0f
    ): Vector3D {
        val safePosX = if (p1Pos.x.isFinite()) p1Pos.x.coerceIn(-Camera3D.MAX_WORLD_COORD, Camera3D.MAX_WORLD_COORD) else 0f
        val safePosY = if (p1Pos.y.isFinite()) p1Pos.y.coerceIn(-Camera3D.MAX_WORLD_COORD, Camera3D.MAX_WORLD_COORD) else 0f
        val safePosZ = if (p1Pos.z.isFinite()) p1Pos.z.coerceIn(0f, 100f) else 9.5f
        val rawVelX = if (p1Vel.x.isFinite()) p1Vel.x.coerceIn(-Camera3D.MAX_SAFE_VELOCITY, Camera3D.MAX_SAFE_VELOCITY) else 0f
        val rawVelY = if (p1Vel.y.isFinite()) p1Vel.y.coerceIn(-Camera3D.MAX_SAFE_VELOCITY, Camera3D.MAX_SAFE_VELOCITY) else 0f
        val rawVelZ = if (p1Vel.z.isFinite()) p1Vel.z.coerceIn(-Camera3D.MAX_SAFE_VELOCITY, Camera3D.MAX_SAFE_VELOCITY) else 0f
        val safeVelX = if (kotlin.math.abs(rawVelX) < Camera3D.VELOCITY_DEADZONE) 0f else rawVelX
        val safeVelY = if (kotlin.math.abs(rawVelY) < Camera3D.VELOCITY_DEADZONE) 0f else rawVelY
        val safeVelZ = if (kotlin.math.abs(rawVelZ) < Camera3D.VELOCITY_DEADZONE) 0f else rawVelZ
        val safeHeading = if (p1HeadingAngle.isFinite()) p1HeadingAngle else 0f

        // Camera orientation stays fixed upright while smoothly tracking player position, velocity, and heading.
        val fwdX = sin(safeHeading)
        val fwdY = cos(safeHeading)
        val southFacingBlend = ((-fwdY) * 0.5f + 0.5f).coerceIn(0f, 1f)

        val leadX = (safeVelX * 0.14f + fwdX * 4.5f).coerceIn(-10f, 10f)
        val baseFollowY = Camera3D.DEFAULT_FOLLOW_Y - southFacingBlend * 18.0f
        val leadY = (safeVelY * 0.09f).coerceIn(-6.5f, 4.5f)
        val speedXY = hypot(safeVelX, safeVelY)
        val speedZoomZ = (speedXY * 0.032f).coerceIn(0f, 2.2f)
        val leadZ = (safeVelZ * 0.14f).coerceIn(-0.8f, 0.9f)

        val targetX = (safePosX + leadX).coerceIn(-Camera3D.MAX_WORLD_COORD, Camera3D.MAX_WORLD_COORD)
        val targetY = (safePosY + baseFollowY + leadY).coerceIn(-Camera3D.MAX_WORLD_COORD, Camera3D.MAX_WORLD_COORD)
        val targetZ = (safePosZ + Camera3D.FOLLOW_HEIGHT_OFFSET + leadZ + speedZoomZ + southFacingBlend * 3.0f)
            .coerceIn(36.0f, 53.0f)
        return Vector3D(targetX, targetY, targetZ)
    }

    fun updateCamera(
        camera: Camera3D,
        p1Pos: Vector3D,
        @Suppress("UNUSED_PARAMETER") p2Pos: Vector3D,
        deltaSec: Float,
        @Suppress("UNUSED_PARAMETER") config: DuelConfig = DuelConfig(),
        p1Vel: Vector3D = Vector3D(0f, 0f, 0f),
        p1HeadingAngle: Float = 0f
    ) {
        val safeDelta = if (deltaSec.isFinite()) deltaSec.coerceIn(0.001f, 0.1f) else 0.016f

        if (!camera.x.isFinite()) camera.x = 0f
        if (!camera.y.isFinite()) camera.y = Camera3D.DEFAULT_FOLLOW_Y
        if (!camera.z.isFinite()) camera.z = Camera3D.DEFAULT_FOLLOW_Z
        if (!camera.smoothedLeadX.isFinite()) camera.smoothedLeadX = 0f
        if (!camera.smoothedLeadY.isFinite()) camera.smoothedLeadY = 0f
        if (!camera.smoothedLeadZ.isFinite()) camera.smoothedLeadZ = 0f
        if (!camera.smoothedSouthBlend.isFinite()) camera.smoothedSouthBlend = 0f

        val safePosX = if (p1Pos.x.isFinite()) {
            p1Pos.x.coerceIn(-Camera3D.MAX_WORLD_COORD, Camera3D.MAX_WORLD_COORD)
        } else {
            camera.x.coerceIn(-Camera3D.MAX_WORLD_COORD, Camera3D.MAX_WORLD_COORD)
        }
        val safePosY = if (p1Pos.y.isFinite()) {
            p1Pos.y.coerceIn(-Camera3D.MAX_WORLD_COORD, Camera3D.MAX_WORLD_COORD)
        } else {
            (camera.y - Camera3D.DEFAULT_FOLLOW_Y).coerceIn(-Camera3D.MAX_WORLD_COORD, Camera3D.MAX_WORLD_COORD)
        }
        val safePosZ = if (p1Pos.z.isFinite()) p1Pos.z.coerceIn(0f, 100f) else 9.5f

        val rawVelX = if (p1Vel.x.isFinite()) p1Vel.x.coerceIn(-Camera3D.MAX_SAFE_VELOCITY, Camera3D.MAX_SAFE_VELOCITY) else 0f
        val rawVelY = if (p1Vel.y.isFinite()) p1Vel.y.coerceIn(-Camera3D.MAX_SAFE_VELOCITY, Camera3D.MAX_SAFE_VELOCITY) else 0f
        val rawVelZ = if (p1Vel.z.isFinite()) p1Vel.z.coerceIn(-Camera3D.MAX_SAFE_VELOCITY, Camera3D.MAX_SAFE_VELOCITY) else 0f
        val safeVelX = if (kotlin.math.abs(rawVelX) < Camera3D.VELOCITY_DEADZONE) 0f else rawVelX
        val safeVelY = if (kotlin.math.abs(rawVelY) < Camera3D.VELOCITY_DEADZONE) 0f else rawVelY
        val safeVelZ = if (kotlin.math.abs(rawVelZ) < Camera3D.VELOCITY_DEADZONE) 0f else rawVelZ
        val safeHeading = if (p1HeadingAngle.isFinite()) p1HeadingAngle else 0f

        // Smooth velocity look-ahead & heading blend prevent jitter on rapid reversals and turns (zero per-frame allocation)
        val fwdX = sin(safeHeading)
        val fwdY = cos(safeHeading)
        val desiredSouthBlend = ((-fwdY) * 0.5f + 0.5f).coerceIn(0f, 1f)
        val desiredLeadX = (safeVelX * 0.14f + fwdX * 4.5f).coerceIn(-10f, 10f)
        val desiredLeadY = (safeVelY * 0.09f).coerceIn(-6.5f, 4.5f)
        val desiredLeadZ = (safeVelZ * 0.14f).coerceIn(-0.8f, 0.9f)

        val leadAlpha = 1f - exp(-LEAD_SMOOTH_RATE * safeDelta)
        val blendAlpha = 1f - exp(-BLEND_SMOOTH_RATE * safeDelta)
        camera.smoothedLeadX += (desiredLeadX - camera.smoothedLeadX) * leadAlpha
        camera.smoothedLeadY += (desiredLeadY - camera.smoothedLeadY) * leadAlpha
        camera.smoothedLeadZ += (desiredLeadZ - camera.smoothedLeadZ) * leadAlpha
        camera.smoothedSouthBlend += (desiredSouthBlend - camera.smoothedSouthBlend) * blendAlpha

        val speedXY = hypot(safeVelX, safeVelY)
        val speedZoomZ = (speedXY * 0.032f).coerceIn(0f, 2.2f)
        val baseFollowY = Camera3D.DEFAULT_FOLLOW_Y - camera.smoothedSouthBlend * 18.0f

        val targetX = (safePosX + camera.smoothedLeadX).coerceIn(-Camera3D.MAX_WORLD_COORD, Camera3D.MAX_WORLD_COORD)
        val targetY = (safePosY + baseFollowY + camera.smoothedLeadY).coerceIn(-Camera3D.MAX_WORLD_COORD, Camera3D.MAX_WORLD_COORD)
        val targetZ = (safePosZ + Camera3D.FOLLOW_HEIGHT_OFFSET + camera.smoothedLeadZ + speedZoomZ + camera.smoothedSouthBlend * 3.0f)
            .coerceIn(36.0f, 53.0f)

        val smoothX = 1f - exp(-13.5f * safeDelta)
        val smoothY = 1f - exp(-14.5f * safeDelta)
        val smoothZ = 1f - exp(-7.5f * safeDelta)
        val nextX = camera.x + (targetX - camera.x) * smoothX
        val nextY = camera.y + (targetY - camera.y) * smoothY
        val nextZ = (camera.z + (targetZ - camera.z) * smoothZ).coerceIn(34.0f, 54.0f)
        camera.x = if (nextX.isFinite()) nextX.coerceIn(-Camera3D.MAX_WORLD_COORD, Camera3D.MAX_WORLD_COORD) else targetX
        camera.y = if (nextY.isFinite()) nextY.coerceIn(-Camera3D.MAX_WORLD_COORD, Camera3D.MAX_WORLD_COORD) else targetY
        camera.z = if (nextZ.isFinite()) nextZ else Camera3D.DEFAULT_FOLLOW_Z

        camera.updateShake(safeDelta)
    }
}

@Composable
fun DuelPlayScreen(
    profile: PlayerProfile,
    aiClass: HelicopterClass,
    aiDifficulty: DuelAiDifficulty,
    balanceMode: DuelStatBalanceMode,
    selectedArena: EmpireType,
    onChangeSetup: () -> Unit,
    onReturnToMenu: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val settingsManager = remember(context) { TacticalSettingsManager.getInstance(context) }
    val tacticalSettings by settingsManager.settings.collectAsState()
    val isFullScreenAdShowing by AdMobManager.isFullScreenAdShowing.collectAsState()
    val canRequestAds by AdConsentManager.canRequestAds.collectAsState()
    val audioSystem = remember(context) { CombatAudioSystem(context.applicationContext) }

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

    // Preload AdMob interstitial/rewarded ads on duel entry when consent allows requests
    LaunchedEffect(canRequestAds, context) {
        if (canRequestAds) {
            AdMobManager.ensureAdsLoaded(context)
        }
    }

    var rematchSeed by remember { mutableIntStateOf(1) }
    var stageNumber by remember { mutableIntStateOf(1) }
    var boutInStage by remember { mutableIntStateOf(1) }

    // Alternating 4-helicopter roster starting with the player's selected AI aircraft
    val aiStageRoster = remember(aiClass) {
        buildList {
            add(aiClass)
            HelicopterClass.entries.forEach { cls ->
                if (cls != aiClass) add(cls)
            }
        }
    }
    val currentAiClass = remember(aiStageRoster, stageNumber, boutInStage) {
        val stageShift = (stageNumber - 1) % aiStageRoster.size
        aiStageRoster[(stageShift + (boutInStage - 1)) % aiStageRoster.size]
    }
    val nextAiClass = remember(aiStageRoster, stageNumber, boutInStage) {
        val nextBout = if (boutInStage >= 4) 1 else boutInStage + 1
        val nextStage = if (boutInStage >= 4) stageNumber + 1 else stageNumber
        val stageShift = (nextStage - 1) % aiStageRoster.size
        aiStageRoster[(stageShift + (nextBout - 1)) % aiStageRoster.size]
    }

    val playerLoadout = remember(profile) {
        DuelPilotLoadout.fromPlayerProfile(pilotId = "P1", profile = profile)
    }
    val audioCoordinator = remember(playerLoadout.pilotId) {
        DuelAudioCoordinator(localPilotId = playerLoadout.pilotId)
    }
    val aiUpgrades = remember(playerLoadout) {
        val pUpg = playerLoadout.upgrades
        val avgLevel = (
            pUpg.engineLevel +
                pUpg.armorLevel +
                pUpg.weaponLevel +
                pUpg.defenseLevel +
                pUpg.radarLevel
            ) / 5
        val lvl = avgLevel.coerceIn(1, 5)
        HelicopterUpgrades(
            engineLevel = lvl,
            armorLevel = lvl,
            weaponLevel = lvl,
            defenseLevel = lvl,
            radarLevel = lvl
        )
    }
    val aiSkin = remember(currentAiClass) {
        when (currentAiClass) {
            HelicopterClass.SCOUT -> HelicopterSkin.MILITARY_CAMO
            HelicopterClass.HEAVY_GUNSHIP -> HelicopterSkin.BLOOD_DRAGON
            HelicopterClass.STEALTH -> HelicopterSkin.ARCTIC_WHITE
            HelicopterClass.ULTIMATE_WAR -> HelicopterSkin.PLASMA_NEON
        }
    }
    val aiLoadout = remember(currentAiClass, aiDifficulty, aiUpgrades, aiSkin, stageNumber, boutInStage) {
        DuelPilotLoadout(
            pilotId = "AI_2",
            callsign = "S$stageNumber-${currentAiClass.name.take(5)}-$boutInStage",
            heloClass = currentAiClass,
            skin = aiSkin,
            upgrades = aiUpgrades
        )
    }

    val duelConfig = remember(balanceMode, selectedArena, rematchSeed) {
        DuelConfig(
            countdownSec = DuelConfig.DEFAULT_COUNTDOWN_SEC,
            matchDurationSec = DuelConfig.DEFAULT_MATCH_DURATION_SEC,
            statBalanceMode = balanceMode,
            empire = selectedArena,
            seed = 4242L + rematchSeed
        )
    }

    val engine = remember(playerLoadout, aiLoadout, duelConfig) {
        DuelEngine(
            config = duelConfig,
            player1Loadout = playerLoadout,
            player2Loadout = aiLoadout
        )
    }
    val aiController = remember(aiDifficulty) {
        DuelAiController(difficulty = aiDifficulty, aiSlot = PilotSlot.PLAYER_2)
    }

    val initialTarget = remember(engine) {
        DuelCameraFraming.computeCameraTarget(
            p1Pos = engine.player1.pos,
            p2Pos = engine.player2.pos,
            config = engine.config,
            p1Vel = engine.player1.velocity,
            p1HeadingAngle = engine.player1.headingAngle
        )
    }
    val camera = remember(engine) {
        Camera3D(x = initialTarget.x, y = initialTarget.y, z = initialTarget.z)
    }
    var cameraZoom by remember(camera) { mutableFloatStateOf(camera.zoom) }

    val spriteAtlas = remember(context) { EnemySpriteAtlas.fromResources(context.resources) }
    val renderer = remember(spriteAtlas) { Renderer3D(spriteAtlas) }
    val perfMonitor = remember(selectedArena) { FramePerfMonitor("DUEL_AI_${selectedArena.name}") }
    val shakeTracker = remember(engine) { DuelCameraShakeTracker() }
    val latestScreenShakeEnabled by androidx.compose.runtime.rememberUpdatedState(tacticalSettings.screenShakeEnabled)
    val snapshot by engine.state.collectAsState()

    var isPaused by remember { mutableStateOf(false) }
    var isExiting by remember { mutableStateOf(false) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var isLandscapeViewportStable by remember { mutableStateOf(false) }
    var frameTick by remember { mutableLongStateOf(0L) }
    var isBannerVisible by remember { mutableStateOf(true) }

    // Frame-synchronized manual input latch read by the 60 FPS loop
    val inputLatch = remember(engine) { DuelManualFireInputLatch() }

    var hasTriggeredPostMatchAd by remember(rematchSeed) { mutableStateOf(false) }
    var isPostMatchAdDone by remember(rematchSeed) { mutableStateOf(false) }
    var nextChallengerCountdownSec by remember(rematchSeed) { mutableIntStateOf(3) }
    var isStageClearedVictory by remember(rematchSeed) { mutableStateOf(false) }
    var isStageClearFlyThrough by remember(rematchSeed) { mutableStateOf(false) }
    var stageClearProgress by remember(rematchSeed) { mutableFloatStateOf(0f) }
    var stageClearBasePos by remember(rematchSeed) { mutableStateOf<Vector3D?>(null) }

    val startNextChallengerMatch: () -> Unit = {
        val out = engine.outcome
        val playerWon = out is DuelOutcome.Victory && out.winnerId == playerLoadout.pilotId
        if (playerWon) {
            if (boutInStage >= 4) {
                stageNumber++
                boutInStage = 1
            } else {
                boutInStage++
            }
        }
        isPaused = false
        inputLatch.clearAll()
        aiController.reset()
        shakeTracker.reset()
        audioCoordinator.reset(audioSystem)
        camera.resetFollowState()
        camera.resetZoom()
        cameraZoom = camera.zoom
        rematchSeed++
    }

    // Winner / Loser AdMob split + Stage-Clear Enemy Base Explosion:
    // - WINNER (1/4..3/4): NO ad -> straight to 3-2-1 WAIT FOR NEW CHALLENGER (next AI heli).
    // - WINNER (4/4): NO ad -> 2.1s enemy base explosion + straight fly-through -> CONGRATULATIONS! NEXT STAGE.
    // - LOSER: Interstitial ad once, then after dismissal start 3-2-1 countdown (retry current bout).
    LaunchedEffect(snapshot.status, rematchSeed) {
        if (snapshot.status == DuelMatchStatus.FINISHED) {
            val out = snapshot.outcome
            val playerWon = out is DuelOutcome.Victory && out.winnerId == playerLoadout.pilotId
            val playerLost = out is DuelOutcome.Victory && out.loserId == playerLoadout.pilotId
            if (playerWon && boutInStage >= 4) {
                isStageClearedVictory = true
                isStageClearFlyThrough = true
                stageClearBasePos = Vector3D(engine.player2.pos.x, engine.player2.pos.y + 42f, 4f)
                if (latestScreenShakeEnabled) {
                    camera.addShake(0.45f)
                }
                val startTimeMs = System.currentTimeMillis()
                while (stageClearProgress < 1f && !isExiting) {
                    val elapsed = (System.currentTimeMillis() - startTimeMs) / 2_100f
                    stageClearProgress = elapsed.coerceIn(0f, 1f)
                    engine.player1.pos.y += 1.6f
                    engine.player1.mainRotorAngle = (engine.player1.mainRotorAngle + 0.65f) % (kotlin.math.PI.toFloat() * 2f)
                    DuelCameraFraming.updateCamera(
                        camera = camera,
                        p1Pos = engine.player1.pos,
                        p2Pos = engine.player2.pos,
                        deltaSec = 0.016f,
                        config = engine.config,
                        p1Vel = Vector3D(0f, 48f, 0f),
                        p1HeadingAngle = 0f
                    )
                    frameTick++
                    kotlinx.coroutines.delay(16L)
                }
                isStageClearFlyThrough = false
                isPostMatchAdDone = true
            } else if (playerLost && !hasTriggeredPostMatchAd) {
                hasTriggeredPostMatchAd = true
                kotlinx.coroutines.delay(900L)
                if (!isExiting) {
                    AdMobManager.showInterstitialIfReady(activity) {
                        isPostMatchAdDone = true
                    }
                }
            } else {
                isPostMatchAdDone = true
            }
        }
    }

    // Automatic 3 -> 2 -> 1 countdown for new challenger / next stage after outcome (and after loser ad completes)
    LaunchedEffect(snapshot.status, isPostMatchAdDone, isStageClearFlyThrough, isExiting, isFullScreenAdShowing, rematchSeed) {
        if (snapshot.status == DuelMatchStatus.FINISHED && isPostMatchAdDone && !isStageClearFlyThrough && !isExiting && !isFullScreenAdShowing) {
            for (sec in 3 downTo 1) {
                nextChallengerCountdownSec = sec
                kotlinx.coroutines.delay(1_000L)
                if (isExiting || isFullScreenAdShowing) return@LaunchedEffect
            }
            if (!isExiting) {
                startNextChallengerMatch()
            }
        }
    }

    // Helper for clean exit navigation without duplicate interstitial displays
    val navigateWithOptionalInterstitial: (() -> Unit) -> Unit = { onContinue ->
        if (!hasTriggeredPostMatchAd && isPaused) {
            hasTriggeredPostMatchAd = true
            AdMobManager.showInterstitialIfReady(activity) {
                onContinue()
            }
        } else {
            onContinue()
        }
    }

    // Synchronize music phase, rotor/engine ambience, SFX, and Military Radio Voice announcements
    LaunchedEffect(
        snapshot.status,
        selectedArena,
        isPaused,
        isFullScreenAdShowing,
        isExiting,
        tacticalSettings.isMusicActive,
        tacticalSettings.isSfxActive
    ) {
        val phase = when (snapshot.status) {
            DuelMatchStatus.COUNTDOWN, DuelMatchStatus.WAITING -> MusicPhase.EXPLORATION
            DuelMatchStatus.ACTIVE -> MusicPhase.REGULAR_COMBAT
            DuelMatchStatus.FINISHED -> MusicPhase.VICTORY_CUE
        }
        audioSystem.setMusicContext(empire = selectedArena, phase = phase)

        val canPlayAudio = !isPaused && !isFullScreenAdShowing && !isExiting && snapshot.status != DuelMatchStatus.FINISHED
        if (canPlayAudio && tacticalSettings.isMusicActive) {
            audioSystem.startMusic()
        } else {
            audioSystem.pauseMusic()
        }
        if (canPlayAudio && tacticalSettings.isSfxActive) {
            audioSystem.startAmbience()
        } else {
            audioSystem.pauseAmbience()
        }
    }

    // Dispatch edge-triggered SFX and Military Radio Voice cues cleanly on every snapshot update
    LaunchedEffect(snapshot, isPaused, isFullScreenAdShowing, isExiting) {
        if (!isPaused && !isFullScreenAdShowing && !isExiting) {
            audioCoordinator.onSnapshot(snapshot, audioSystem)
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

    val latestFullScreenAdShowing by androidx.compose.runtime.rememberUpdatedState(isFullScreenAdShowing)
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
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP -> {
                    inputLatch.clearAll()
                    if (!isExiting && !latestFullScreenAdShowing && engine.status != DuelMatchStatus.FINISHED) {
                        isPaused = true
                    }
                    audioSystem.pauseMusic()
                    audioSystem.pauseAmbience()
                    audioSystem.abandonAudioFocus()
                }
                Lifecycle.Event.ON_RESUME -> {
                    activity?.let { AdMobManager.onHostActivityResumed(it) }
                    if (!isExiting) {
                        activity?.let { act ->
                            if (act.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE) {
                                act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                            }
                        }
                        if (AdConsentManager.canRequestAds.value) {
                            AdMobManager.ensureAdsLoaded(context)
                        }
                        val canResumeAudio = !isPaused &&
                            !latestFullScreenAdShowing &&
                            engine.status != DuelMatchStatus.FINISHED
                        if (canResumeAudio && tacticalSettings.isMusicActive) {
                            audioSystem.startMusic()
                        }
                        if (canResumeAudio && tacticalSettings.isSfxActive) {
                            audioSystem.startAmbience()
                        }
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

    BackHandler {
        if (engine.status == DuelMatchStatus.FINISHED) {
            if (!isExiting) {
                isExiting = true
                inputLatch.clearAll()
                navigateWithOptionalInterstitial { onReturnToMenu() }
            }
        } else {
            inputLatch.clearAll()
            isPaused = !isPaused
        }
    }

    // 60 FPS Fixed-Timestep Duel Simulation Loop (gated on landscape viewport + not paused)
    LaunchedEffect(engine, isPaused, isFullScreenAdShowing, isLandscapeViewportStable, isExiting) {
        if (isPaused || isFullScreenAdShowing || !isLandscapeViewportStable || isExiting) {
            return@LaunchedEffect
        }
        var lastFrameTime = 0L
        while (true) {
            withFrameNanos { frameTimeNanos ->
                if (lastFrameTime != 0L) {
                    val delta = ((frameTimeNanos - lastFrameTime) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                    val p1Input = inputLatch.peekInput(status = engine.status, isPaused = isPaused)

                    val p2Input = aiController.computeInput(
                        snapshot = engine.state.value,
                        config = engine.config,
                        dt = delta
                    )

                    val preStepCount = engine.fixedStepCount
                    val updateStartNanos = System.nanoTime()
                    engine.update(deltaSec = delta, p1Input = p1Input, p2Input = p2Input)
                    shakeTracker.onDuelSnapshot(
                        snapshot = engine.state.value,
                        camera = camera,
                        screenShakeEnabled = latestScreenShakeEnabled
                    )
                    perfMonitor.recordUpdateNanos(System.nanoTime() - updateStartNanos)
                    inputLatch.markSimulationStepped(engine.fixedStepCount > preStepCount)

                    DuelCameraFraming.updateCamera(
                        camera = camera,
                        p1Pos = engine.player1.pos,
                        p2Pos = engine.player2.pos,
                        deltaSec = delta,
                        config = engine.config,
                        p1Vel = engine.player1.velocity,
                        p1HeadingAngle = engine.player1.headingAngle
                    )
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
            if (isLandscapeViewportStable) {
                Canvas(modifier = Modifier.fillMaxSize().clipToBounds()) {
                    @Suppress("UNUSED_VARIABLE")
                    val tick = frameTick
                    if (size.width > size.height && size.width > 0f && size.height > 0f) {
                        val renderStartNanos = System.nanoTime()
                        renderer.renderDuel(
                            scope = this,
                            snapshot = snapshot,
                            camera = camera,
                            empire = selectedArena,
                            config = engine.config,
                            localSlot = PilotSlot.PLAYER_1,
                            width = size.width,
                            height = size.height,
                            stageClearBase = stageClearBasePos?.let {
                                Renderer3D.StageClearBaseVisual(it, stageClearProgress)
                            }
                        )
                        perfMonitor.recordRenderNanos(System.nanoTime() - renderStartNanos)
                    }
                }

                DuelHudOverlay(
                    snapshot = snapshot,
                    aiDifficulty = aiDifficulty,
                    cameraZoom = cameraZoom,
                    isPaused = isPaused,
                    nextChallengerCountdownSec = nextChallengerCountdownSec,
                    isWaitingForPostMatchAd = snapshot.status == DuelMatchStatus.FINISHED && !isPostMatchAdDone && !isStageClearFlyThrough,
                    stageNumber = stageNumber,
                    boutInStage = boutInStage,
                    isStageCleared = isStageClearedVictory,
                    suppressOutcomeForFlyThrough = isStageClearFlyThrough,
                    nextAiFighterLabel = nextAiClass.title,
                    onJoystickInput = { x, y ->
                        inputLatch.onJoystick(x, y, controlsEnabled = engine.status == DuelMatchStatus.ACTIVE && !isPaused)
                    },
                    onMgFireHoldingChange = { holding ->
                        inputLatch.onMgHoldChanged(holding, controlsEnabled = engine.status == DuelMatchStatus.ACTIVE && !isPaused)
                    },
                    onMgFireTap = {
                        inputLatch.onMgTap(controlsEnabled = engine.status == DuelMatchStatus.ACTIVE && !isPaused)
                    },
                    onFireRockets = {
                        inputLatch.onFireRockets(controlsEnabled = engine.status == DuelMatchStatus.ACTIVE && !isPaused)
                    },
                    onFireMissile = {
                        inputLatch.onFireMissile(controlsEnabled = engine.status == DuelMatchStatus.ACTIVE && !isPaused)
                    },
                    onActivateFlare = {
                        inputLatch.onActivateFlare(controlsEnabled = engine.status == DuelMatchStatus.ACTIVE && !isPaused)
                    },
                    onZoomOut = {
                        cameraZoom = camera.zoomOut()
                    },
                    onZoomIn = {
                        cameraZoom = camera.zoomIn()
                    },
                    onPauseClick = {
                        inputLatch.clearAll()
                        isPaused = true
                    },
                    onResumeClick = {
                        isPaused = false
                    },
                    onRematchClick = {
                        navigateWithOptionalInterstitial {
                            startNextChallengerMatch()
                        }
                    },
                    onChangeSetupClick = {
                        if (!isExiting) {
                            isExiting = true
                            inputLatch.clearAll()
                            navigateWithOptionalInterstitial { onChangeSetup() }
                        }
                    },
                    onReturnToMenuClick = {
                        if (!isExiting) {
                            isExiting = true
                            inputLatch.clearAll()
                            navigateWithOptionalInterstitial { onReturnToMenu() }
                        }
                    },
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
                    onSfxVolumeChange = { settingsManager.setSfxVolume(it) }
                )
            }
        }
    }
}
