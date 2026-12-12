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
import com.example.game.ads.AdMobManager
import com.example.game.ads.UpperGameplayBannerDock
import com.example.game.ads.findActivity
import com.example.game.audio.CombatAudioSystem
import com.example.game.audio.MusicPhase
import com.example.game.duel.ai.DuelAiController
import com.example.game.duel.ai.DuelAiDifficulty
import com.example.game.duel.engine.DuelEngine
import com.example.game.duel.model.DuelConfig
import com.example.game.duel.model.DuelInputState
import com.example.game.duel.model.DuelMatchStatus
import com.example.game.duel.model.DuelPilotLoadout
import com.example.game.duel.model.DuelStatBalanceMode
import com.example.game.duel.model.PilotSlot
import com.example.game.engine.Camera3D
import com.example.game.engine.EnemySpriteAtlas
import com.example.game.engine.Renderer3D
import com.example.game.engine.Vector3D
import com.example.game.model.EmpireType
import com.example.game.model.HelicopterClass
import com.example.game.model.HelicopterSkin
import com.example.game.model.HelicopterUpgrades
import com.example.game.model.PlayerProfile
import com.example.game.network.TacticalSettingsManager
import kotlin.math.exp
import kotlin.math.min

internal object DuelCameraFraming {
    fun computeCameraTarget(p1Pos: Vector3D, p2Pos: Vector3D): Vector3D {
        val anchorY = min(p1Pos.y, p2Pos.y - 8f).coerceAtMost(p1Pos.y)
        val targetX = (p1Pos.x * 0.72f + p2Pos.x * 0.28f).coerceIn(-68f, 68f)
        val targetY = anchorY + Camera3D.DEFAULT_FOLLOW_Y
        return Vector3D(targetX, targetY, Camera3D.DEFAULT_FOLLOW_Z)
    }

    fun updateCamera(camera: Camera3D, p1Pos: Vector3D, p2Pos: Vector3D, deltaSec: Float) {
        val safeDelta = deltaSec.coerceIn(0.001f, 0.1f)
        val target = computeCameraTarget(p1Pos, p2Pos)
        val smoothX = 1f - exp(-7.5f * safeDelta)
        val smoothY = 1f - exp(-8.0f * safeDelta)
        val smoothZ = 1f - exp(-5.0f * safeDelta)
        camera.x += (target.x - camera.x) * smoothX
        camera.y += (target.y - camera.y) * smoothY
        camera.z += (target.z - camera.z) * smoothZ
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
            audioSystem.release()
        }
    }

    var rematchSeed by remember { mutableIntStateOf(1) }

    val playerLoadout = remember(profile) {
        DuelPilotLoadout.fromPlayerProfile(pilotId = "P1", profile = profile)
    }
    val aiUpgrades = remember(profile) {
        val pUpg = profile.getUpgrades(profile.selectedHelicopterClass)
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
    val aiSkin = remember(aiClass) {
        when (aiClass) {
            HelicopterClass.SCOUT -> HelicopterSkin.MILITARY_CAMO
            HelicopterClass.HEAVY_GUNSHIP -> HelicopterSkin.BLOOD_DRAGON
            HelicopterClass.STEALTH -> HelicopterSkin.ARCTIC_WHITE
            HelicopterClass.ULTIMATE_WAR -> HelicopterSkin.PLASMA_NEON
        }
    }
    val aiLoadout = remember(aiClass, aiDifficulty, aiUpgrades, aiSkin) {
        DuelPilotLoadout(
            pilotId = "AI_2",
            callsign = "${aiClass.name.take(6)}-${aiDifficulty.title.take(3)}",
            heloClass = aiClass,
            skin = aiSkin,
            upgrades = aiUpgrades
        )
    }

    val duelConfig = remember(balanceMode, selectedArena, rematchSeed) {
        DuelConfig(
            countdownSec = 5.0f,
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
        DuelCameraFraming.computeCameraTarget(engine.player1.pos, engine.player2.pos)
    }
    val camera = remember(engine) {
        Camera3D(x = initialTarget.x, y = initialTarget.y, z = initialTarget.z)
    }
    var cameraZoom by remember(camera) { mutableFloatStateOf(camera.zoom) }

    val spriteAtlas = remember(context) { EnemySpriteAtlas.fromResources(context.resources) }
    val renderer = remember(spriteAtlas) { Renderer3D(spriteAtlas) }
    val snapshot by engine.state.collectAsState()

    var isPaused by remember { mutableStateOf(false) }
    var isExiting by remember { mutableStateOf(false) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var isLandscapeViewportStable by remember { mutableStateOf(false) }
    var frameTick by remember { mutableLongStateOf(0L) }
    var isBannerVisible by remember { mutableStateOf(true) }

    // Mutable local pilot input holder read by the 60 FPS loop
    val inputHolder = remember {
        object {
            var joyX: Float = 0f
            var joyY: Float = 0f
            var isFiringMg: Boolean = false
            var fireRocketsOnce: Boolean = false
            var fireMissileOnce: Boolean = false
            var activateFlareOnce: Boolean = false

            fun clearAll() {
                joyX = 0f
                joyY = 0f
                isFiringMg = false
                fireRocketsOnce = false
                fireMissileOnce = false
                activateFlareOnce = false
            }
        }
    }

    // Track countdown / combat SFX & music phase transitions cleanly
    var previousStatus by remember { mutableStateOf(DuelMatchStatus.COUNTDOWN) }
    var previousCountdownInt by remember { mutableIntStateOf(5) }

    LaunchedEffect(snapshot.status, snapshot.countdownRemainingSec, isPaused, isFullScreenAdShowing, isExiting, tacticalSettings.isMusicActive, tacticalSettings.isSfxActive) {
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

        if (snapshot.status == DuelMatchStatus.COUNTDOWN) {
            val secInt = kotlin.math.ceil(snapshot.countdownRemainingSec.coerceAtLeast(0.01f)).toInt().coerceIn(1, 5)
            if (secInt != previousCountdownInt) {
                previousCountdownInt = secInt
                audioSystem.playTargetLockBeep()
            }
        } else if (previousStatus == DuelMatchStatus.COUNTDOWN && snapshot.status == DuelMatchStatus.ACTIVE) {
            audioSystem.playMilitaryAlertBeep()
        } else if (previousStatus != DuelMatchStatus.FINISHED && snapshot.status == DuelMatchStatus.FINISHED) {
            audioSystem.playExplosion()
        }
        previousStatus = snapshot.status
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
                    inputHolder.clearAll()
                    if (!isExiting && !latestFullScreenAdShowing && engine.status != DuelMatchStatus.FINISHED) {
                        isPaused = true
                    }
                    audioSystem.pauseMusic()
                    audioSystem.pauseAmbience()
                    audioSystem.abandonAudioFocus()
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (!isExiting) {
                        activity?.let { act ->
                            if (act.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE) {
                                act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                            }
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
            isExiting = true
            onReturnToMenu()
        } else {
            inputHolder.clearAll()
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
                    val preP1Rockets = engine.player1.rocketAmmo
                    val preP1Missiles = engine.player1.missileAmmo
                    val preP1Muzzle = engine.player1.muzzleFlashTimer

                    val p1Input = if (engine.status == DuelMatchStatus.ACTIVE) {
                        val rocketsNow = inputHolder.fireRocketsOnce
                        val missileNow = inputHolder.fireMissileOnce
                        val flareNow = inputHolder.activateFlareOnce
                        inputHolder.fireRocketsOnce = false
                        inputHolder.fireMissileOnce = false
                        inputHolder.activateFlareOnce = false
                        DuelInputState(
                            moveX = inputHolder.joyX,
                            moveY = inputHolder.joyY,
                            isFiringMg = inputHolder.isFiringMg,
                            fireRockets = rocketsNow,
                            fireMissile = missileNow,
                            activateFlare = flareNow,
                            activateOverdrive = false
                        )
                    } else {
                        inputHolder.clearAll()
                        DuelInputState()
                    }

                    val p2Input = aiController.computeInput(
                        snapshot = engine.state.value,
                        config = engine.config,
                        dt = delta
                    )

                    engine.update(deltaSec = delta, p1Input = p1Input, p2Input = p2Input)

                    if (engine.player1.muzzleFlashTimer > preP1Muzzle + 0.01f) {
                        audioSystem.playMachineGun()
                    }
                    if (engine.player1.rocketAmmo < preP1Rockets) {
                        audioSystem.playRocketLaunch()
                    }
                    if (engine.player1.missileAmmo < preP1Missiles) {
                        audioSystem.playMissileLaunch()
                    }

                    DuelCameraFraming.updateCamera(camera, engine.player1.pos, engine.player2.pos, delta)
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
                        renderer.renderDuel(
                            scope = this,
                            snapshot = snapshot,
                            camera = camera,
                            empire = selectedArena,
                            config = engine.config,
                            localSlot = PilotSlot.PLAYER_1,
                            width = size.width,
                            height = size.height
                        )
                    }
                }

                DuelHudOverlay(
                    snapshot = snapshot,
                    aiDifficulty = aiDifficulty,
                    cameraZoom = cameraZoom,
                    isPaused = isPaused,
                    onJoystickInput = { x, y ->
                        if (engine.status == DuelMatchStatus.ACTIVE && !isPaused) {
                            inputHolder.joyX = x
                            inputHolder.joyY = y
                        } else {
                            inputHolder.joyX = 0f
                            inputHolder.joyY = 0f
                        }
                    },
                    onMgFireHoldingChange = { holding ->
                        inputHolder.isFiringMg = holding && engine.status == DuelMatchStatus.ACTIVE && !isPaused
                    },
                    onFireRockets = {
                        if (engine.status == DuelMatchStatus.ACTIVE && !isPaused) {
                            inputHolder.fireRocketsOnce = true
                        }
                    },
                    onFireMissile = {
                        if (engine.status == DuelMatchStatus.ACTIVE && !isPaused) {
                            inputHolder.fireMissileOnce = true
                        }
                    },
                    onActivateFlare = {
                        if (engine.status == DuelMatchStatus.ACTIVE && !isPaused) {
                            inputHolder.activateFlareOnce = true
                        }
                    },
                    onZoomOut = {
                        cameraZoom = camera.zoomOut()
                    },
                    onZoomIn = {
                        cameraZoom = camera.zoomIn()
                    },
                    onPauseClick = {
                        inputHolder.clearAll()
                        isPaused = true
                    },
                    onResumeClick = {
                        isPaused = false
                    },
                    onRematchClick = {
                        isPaused = false
                        inputHolder.clearAll()
                        aiController.reset()
                        camera.resetZoom()
                        cameraZoom = camera.zoom
                        previousStatus = DuelMatchStatus.COUNTDOWN
                        previousCountdownInt = 5
                        rematchSeed++
                    },
                    onChangeSetupClick = {
                        isExiting = true
                        inputHolder.clearAll()
                        onChangeSetup()
                    },
                    onReturnToMenuClick = {
                        isExiting = true
                        inputHolder.clearAll()
                        onReturnToMenu()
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
