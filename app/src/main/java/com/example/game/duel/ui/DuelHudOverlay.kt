package com.example.game.duel.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Flare
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.TrackChanges
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.R
import com.example.game.duel.ai.DuelAiDifficulty
import com.example.game.duel.model.DuelMatchStatus
import com.example.game.duel.model.DuelOutcome
import com.example.game.duel.model.DuelPilotState
import com.example.game.duel.model.DuelStateSnapshot
import com.example.game.duel.model.DuelWinReason
import com.example.game.engine.Camera3D
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.HealthGreen
import com.example.ui.theme.MilitaryGold
import com.example.ui.theme.ShieldBlue
import com.example.ui.theme.ThreatRed
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * Isolated 1v1 Duel HUD Overlay:
 * - Dual Pilot Shield / Armor / Health status bars + Match Timer
 * - Synchronized 5 -> 4 -> 3 -> 2 -> 1 -> START! Countdown with strict gameplay lock
 * - 360-degree Joystick, Camera Zoom In/Out, Autocannon FIRE, Rockets, Missiles, Countermeasure Flares
 * - Overdrive Plasma is intentionally hidden & disabled in Phase 2 Duel
 */
@Composable
fun DuelHudOverlay(
    snapshot: DuelStateSnapshot,
    aiDifficulty: DuelAiDifficulty,
    cameraZoom: Float,
    isPaused: Boolean,
    onJoystickInput: (Float, Float) -> Unit,
    onMgFireHoldingChange: (Boolean) -> Unit,
    onMgFireTap: () -> Unit = {},
    onFireRockets: () -> Unit,
    onFireMissile: () -> Unit,
    onActivateFlare: () -> Unit,
    onZoomOut: () -> Unit,
    onZoomIn: () -> Unit,
    onPauseClick: () -> Unit,
    onResumeClick: () -> Unit,
    onRematchClick: () -> Unit,
    onChangeSetupClick: () -> Unit,
    onReturnToMenuClick: () -> Unit,
    hapticsEnabled: Boolean = true,
    soundAndMusicEnabled: Boolean = true,
    onToggleSoundAndMusic: ((Boolean) -> Unit)? = null,
    sfxEnabled: Boolean = true,
    onToggleSfx: ((Boolean) -> Unit)? = null,
    musicEnabled: Boolean = true,
    onToggleMusic: ((Boolean) -> Unit)? = null,
    radioEnabled: Boolean = true,
    onToggleRadio: ((Boolean) -> Unit)? = null,
    musicVolume: Float = 1f,
    onMusicVolumeChange: ((Float) -> Unit)? = null,
    sfxVolume: Float = 1f,
    onSfxVolumeChange: ((Float) -> Unit)? = null,
    opponentRoleTagOverride: String? = null,
    suppressLocalPauseAndOutcomeDialogs: Boolean = false,
    nextChallengerCountdownSec: Int = 3,
    isWaitingForPostMatchAd: Boolean = false,
    stageNumber: Int? = null,
    boutInStage: Int? = null,
    isStageCleared: Boolean = false,
    suppressOutcomeForFlyThrough: Boolean = false,
    nextAiFighterLabel: String? = null,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val pulseHaptic = remember(hapticsEnabled, haptic) {
        {
            if (hapticsEnabled) {
                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
            }
        }
    }

    val controlsEnabled = snapshot.status == DuelMatchStatus.ACTIVE && !isPaused
    val zoomControlsEnabled = snapshot.status != DuelMatchStatus.FINISHED && !isPaused

    LaunchedEffect(controlsEnabled) {
        if (!controlsEnabled) {
            onJoystickInput(0f, 0f)
            onMgFireHoldingChange(false)
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val compactVertical = maxHeight < 380.dp
        val joystickSize = if (compactVertical) 78.dp else 94.dp
        val primaryBtnSize = if (compactVertical) 52.dp else 60.dp
        val tacticalBtnSize = if (compactVertical) 48.dp else 54.dp

        // TOP-LEFT: Local Player (PLAYER_1) Shield / Armor / Hull Panel
        DuelPilotStatusCard(
            pilot = snapshot.player1,
            roleTag = "YOU",
            accentColor = CyberCyan,
            compactVertical = compactVertical,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 12.dp, top = if (compactVertical) 4.dp else 10.dp)
                .testTag("duel_p1_hud")
        )

        // TOP-CENTER: Match Timer & Radar Lock Badge
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = if (compactVertical) 4.dp else 10.dp)
        ) {
            val totalSeconds = ceil(snapshot.matchTimeRemainingSec.coerceAtLeast(0f)).toInt()
            val mins = totalSeconds / 60
            val secs = totalSeconds % 60
            val formattedTime = String.format(Locale.US, "%02d:%02d", mins, secs)
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color(0xD90A1420),
                border = BorderStroke(
                    1.2.dp,
                    if (totalSeconds <= 15 && snapshot.status == DuelMatchStatus.ACTIVE) ThreatRed else CyberCyan
                ),
                modifier = Modifier.testTag("duel_match_timer")
            ) {
                Text(
                    text = formattedTime,
                    fontSize = if (compactVertical) 12.sp else 14.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    color = if (totalSeconds <= 15 && snapshot.status == DuelMatchStatus.ACTIVE) ThreatRed else Color.White,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = if (compactVertical) 3.dp else 5.dp)
                )
            }

            if (stageNumber != null && boutInStage != null) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0xCC0C1826),
                    border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.78f)),
                    modifier = Modifier.testTag("duel_stage_badge")
                ) {
                    Text(
                        text = stringResource(R.string.duel_stage_badge, stageNumber, boutInStage),
                        fontSize = if (compactVertical) 8.5.sp else 9.5.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace,
                        color = AmberWarning,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }

            if (snapshot.status == DuelMatchStatus.ACTIVE) {
                val p1 = snapshot.player1
                val p2 = snapshot.player2
                when {
                    p1.flareActiveTimer > 0f -> {
                        DuelTacticalPill("FLARES ACTIVE", CyberCyan)
                    }
                    p2.lockedTargetId == p1.pilotId && p2.lockProgress >= 0.7f -> {
                        DuelTacticalPill("MISSILE LOCK WARNING!", ThreatRed)
                    }
                    p1.lockedTargetId == p2.pilotId && p1.lockProgress >= 0.5f -> {
                        val lockPct = (p1.lockProgress * 100f).toInt().coerceIn(0, 100)
                        DuelTacticalPill(
                            text = if (lockPct >= 90) "TARGET LOCKED" else "LOCKING $lockPct%",
                            color = if (lockPct >= 90) HealthGreen else AmberWarning
                        )
                    }
                }
            }
        }

        // TOP-RIGHT: Opponent AI (PLAYER_2) Status Panel + Pause Button
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 12.dp, top = if (compactVertical) 4.dp else 10.dp)
        ) {
            DuelPilotStatusCard(
                pilot = snapshot.player2,
                roleTag = opponentRoleTagOverride ?: "AI ${aiDifficulty.title}",
                accentColor = ThreatRed,
                compactVertical = compactVertical,
                modifier = Modifier.testTag("duel_p2_hud")
            )

            IconButton(
                onClick = {
                    onJoystickInput(0f, 0f)
                    onMgFireHoldingChange(false)
                    onPauseClick()
                },
                modifier = Modifier
                    .size(48.dp)
                    .background(Color(0xCC0D1B2A), RoundedCornerShape(14.dp))
                    .border(1.2.dp, Color(0xFF287D9C), RoundedCornerShape(14.dp))
                    .testTag("duel_pause_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Pause,
                    contentDescription = stringResource(R.string.duel_hud_pause_desc),
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        // CENTERED 5 -> 4 -> 3 -> 2 -> 1 -> START! SYNCHRONIZED DUEL COUNTDOWN OVERLAY
        DuelCountdownOverlay(
            status = snapshot.status,
            countdownRemainingSec = snapshot.countdownRemainingSec,
            elapsedMatchSec = snapshot.elapsedMatchSec,
            modifier = Modifier.align(Alignment.Center)
        )

        // ZOOM OUT / ZOOM IN BUTTONS (matching Endless layout)
        val zoomBottomClearance = joystickSize + if (compactVertical) 12.dp else 18.dp
        DuelZoomButton(
            label = stringResource(R.string.hud_zoom_out),
            contentDesc = stringResource(R.string.hud_zoom_out_desc),
            icon = Icons.Default.ZoomOut,
            isEnabled = zoomControlsEnabled,
            isAtLimit = cameraZoom <= Camera3D.MIN_ZOOM + 0.005f,
            onClick = {
                pulseHaptic()
                onZoomOut()
            },
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 14.dp, bottom = zoomBottomClearance)
                .testTag("duel_zoom_out_button")
        )

        DuelZoomButton(
            label = stringResource(R.string.hud_zoom_in),
            contentDesc = stringResource(R.string.hud_zoom_in_desc),
            icon = Icons.Default.ZoomIn,
            isEnabled = zoomControlsEnabled,
            isAtLimit = cameraZoom >= Camera3D.MAX_ZOOM - 0.005f,
            onClick = {
                pulseHaptic()
                onZoomIn()
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = zoomBottomClearance + if (compactVertical) 44.dp else 52.dp)
                .testTag("duel_zoom_in_button")
        )

        // LOWER-LEFT: 360-Degree Circular Virtual Joystick (Locked during countdown)
        DuelVirtualJoystick(
            sizeDp = joystickSize,
            isEnabled = controlsEnabled,
            onVectorChange = onJoystickInput,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 14.dp, bottom = if (compactVertical) 8.dp else 14.dp)
        )

        // LOWER-RIGHT: Weapon & Countermeasure Cluster (Autocannon, Rockets, Missiles, Flares ONLY — NO Overdrive)
        val p1 = snapshot.player1
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(if (compactVertical) 6.dp else 8.dp),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = if (compactVertical) 8.dp else 12.dp)
                .testTag("duel_weapon_controls")
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val flareReady = controlsEnabled && p1.flareCooldown <= 0f
                val flareSub = when {
                    p1.flareActiveTimer > 0f -> "ACTIVE"
                    p1.flareCooldown > 0f -> "${ceil(p1.flareCooldown).toInt()}s"
                    else -> "READY"
                }
                DuelTacticalActionButton(
                    label = stringResource(R.string.duel_hud_flare),
                    badge = flareSub,
                    contentDesc = stringResource(R.string.duel_hud_flare_desc),
                    icon = Icons.Default.Flare,
                    sizeDp = tacticalBtnSize,
                    isEnabled = flareReady,
                    activeColors = listOf(Color(0xEB00E5FF), Color(0xEB0284C7)),
                    disabledColors = listOf(Color(0x771E293B), Color(0x770F172A)),
                    onTrigger = {
                        pulseHaptic()
                        onActivateFlare()
                    },
                    modifier = Modifier.testTag("duel_flare_button")
                )

                val missileReady = controlsEnabled && p1.missileCooldown <= 0f && p1.missileAmmo >= 1
                val missileBadge = if (p1.missileCooldown > 0f) {
                    "${ceil(p1.missileCooldown).toInt()}s"
                } else {
                    "${p1.missileAmmo}/${p1.maxMissileAmmo}"
                }
                DuelTacticalActionButton(
                    label = stringResource(R.string.duel_hud_missile),
                    badge = missileBadge,
                    contentDesc = stringResource(R.string.duel_hud_missile_desc),
                    icon = Icons.Default.TrackChanges,
                    sizeDp = tacticalBtnSize,
                    isEnabled = missileReady,
                    activeColors = listOf(Color(0xEBFFD600), Color(0xEBFF6D00)),
                    disabledColors = listOf(Color(0x77451A03), Color(0x77291102)),
                    onTrigger = {
                        pulseHaptic()
                        onFireMissile()
                    },
                    modifier = Modifier.testTag("duel_missile_button")
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DuelHoldFireButton(
                    label = stringResource(R.string.duel_hud_fire),
                    contentDesc = stringResource(R.string.duel_hud_fire_desc),
                    sizeDp = primaryBtnSize,
                    isEnabled = controlsEnabled,
                    onHoldChanged = onMgFireHoldingChange,
                    onFireTap = onMgFireTap,
                    onPressPulse = pulseHaptic,
                    modifier = Modifier.testTag("duel_fire_mg_button")
                )

                val rocketReady = controlsEnabled && p1.rocketCooldown <= 0f && p1.rocketAmmo > 0
                val rocketBadge = if (p1.rocketCooldown > 0f) {
                    "${ceil(p1.rocketCooldown).toInt()}s"
                } else {
                    "${p1.rocketAmmo}/${p1.maxRocketAmmo}"
                }
                DuelTacticalActionButton(
                    label = stringResource(R.string.duel_hud_rocket),
                    badge = rocketBadge,
                    contentDesc = stringResource(R.string.duel_hud_rocket_desc),
                    icon = Icons.Default.RocketLaunch,
                    sizeDp = primaryBtnSize,
                    isEnabled = rocketReady,
                    activeColors = listOf(Color(0xEBFF6D00), Color(0xEBD50000)),
                    disabledColors = listOf(Color(0x777F1D1D), Color(0x77450A0A)),
                    onTrigger = {
                        pulseHaptic()
                        onFireRockets()
                    },
                    modifier = Modifier.testTag("duel_rocket_button")
                )
            }
        }

        // PAUSE MODAL
        if (!suppressLocalPauseAndOutcomeDialogs && isPaused && snapshot.status != DuelMatchStatus.FINISHED) {
            DuelPauseDialog(
                soundAndMusicEnabled = soundAndMusicEnabled,
                onToggleSoundAndMusic = onToggleSoundAndMusic,
                sfxEnabled = sfxEnabled,
                onToggleSfx = onToggleSfx,
                musicEnabled = musicEnabled,
                onToggleMusic = onToggleMusic,
                radioEnabled = radioEnabled,
                onToggleRadio = onToggleRadio,
                musicVolume = musicVolume,
                onMusicVolumeChange = onMusicVolumeChange,
                sfxVolume = sfxVolume,
                onSfxVolumeChange = onSfxVolumeChange,
                onResume = onResumeClick,
                onRematch = onRematchClick,
                onQuit = onReturnToMenuClick
            )
        }

        // MATCH OUTCOME MODAL (hidden briefly while Stage-Clear enemy base explosion fly-through plays)
        if (!suppressLocalPauseAndOutcomeDialogs && !suppressOutcomeForFlyThrough && snapshot.status == DuelMatchStatus.FINISHED) {
            DuelOutcomeDialog(
                snapshot = snapshot,
                aiDifficulty = aiDifficulty,
                nextChallengerCountdownSec = nextChallengerCountdownSec,
                isWaitingForPostMatchAd = isWaitingForPostMatchAd,
                stageNumber = stageNumber,
                isStageCleared = isStageCleared,
                nextAiFighterLabel = nextAiFighterLabel,
                onChangeSetup = onChangeSetupClick,
                onExitToMenu = onReturnToMenuClick
            )
        }
    }
}

@Composable
private fun DuelCountdownOverlay(
    status: DuelMatchStatus,
    countdownRemainingSec: Float,
    elapsedMatchSec: Float,
    modifier: Modifier = Modifier
) {
    val activeStepNumber = if (status == DuelMatchStatus.COUNTDOWN) {
        ceil(countdownRemainingSec.coerceAtLeast(0.01f)).toInt().coerceIn(1, 5)
    } else {
        0
    }
    val showStartFlash = status == DuelMatchStatus.ACTIVE && elapsedMatchSec in 0f..0.78f

    if (status == DuelMatchStatus.COUNTDOWN) {
        val scaleAnim = remember { Animatable(1.35f) }
        LaunchedEffect(activeStepNumber) {
            scaleAnim.snapTo(1.42f)
            scaleAnim.animateTo(
                targetValue = 1.0f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = modifier
                .background(Color(0xCC090E17), RoundedCornerShape(20.dp))
                .border(2.dp, AmberWarning, RoundedCornerShape(20.dp))
                .padding(horizontal = 34.dp, vertical = 18.dp)
                .testTag("duel_countdown_overlay")
        ) {
            Text(
                text = activeStepNumber.toString(),
                fontSize = 72.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                color = MilitaryGold,
                style = TextStyle(
                    shadow = Shadow(
                        color = AmberWarning,
                        offset = Offset(0f, 0f),
                        blurRadius = 18f
                    )
                ),
                modifier = Modifier
                    .graphicsLayer(scaleX = scaleAnim.value, scaleY = scaleAnim.value)
                    .testTag("duel_countdown_text")
            )
            Text(
                text = stringResource(R.string.duel_countdown_subtitle),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = CyberCyan,
                textAlign = TextAlign.Center
            )
        }
    } else if (showStartFlash) {
        val startScale = remember { Animatable(0.75f) }
        val startAlpha = remember { Animatable(1f) }
        LaunchedEffect(Unit) {
            startScale.snapTo(0.75f)
            startAlpha.snapTo(1f)
            startScale.animateTo(1.18f, animationSpec = tween(220))
            delay(300L)
            startAlpha.animateTo(0f, animationSpec = tween(240))
        }
        Box(
            modifier = modifier
                .alpha(startAlpha.value)
                .graphicsLayer(scaleX = startScale.value, scaleY = startScale.value)
                .background(Color(0xC007131A), RoundedCornerShape(18.dp))
                .border(2.dp, HealthGreen, RoundedCornerShape(18.dp))
                .padding(horizontal = 32.dp, vertical = 12.dp)
                .testTag("duel_start_banner"),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.duel_countdown_start),
                fontSize = 54.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                color = HealthGreen,
                style = TextStyle(
                    shadow = Shadow(
                        color = Color.Black,
                        offset = Offset(2f, 2f),
                        blurRadius = 10f
                    )
                )
            )
        }
    }
}

@Composable
private fun DuelPilotStatusCard(
    pilot: DuelPilotState,
    roleTag: String,
    accentColor: Color,
    compactVertical: Boolean,
    modifier: Modifier = Modifier
) {
    val hpPct = (pilot.health / pilot.maxHealth.coerceAtLeast(1f)).coerceIn(0f, 1f)
    val armPct = if (pilot.maxArmor > 0f) (pilot.armor / pilot.maxArmor).coerceIn(0f, 1f) else 0f
    val shdPct = if (pilot.maxShield > 0f) (pilot.shield / pilot.maxShield).coerceIn(0f, 1f) else 0f

    Column(
        modifier = modifier
            .widthIn(min = 132.dp, max = 166.dp)
            .background(Color(0xC209111D), RoundedCornerShape(10.dp))
            .border(1.1.dp, accentColor.copy(alpha = 0.72f), RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = if (compactVertical) 4.dp else 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = pilot.callsign,
                fontSize = if (compactVertical) 8.5.sp else 9.5.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = roleTag,
                fontSize = 7.5.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = FontFamily.Monospace,
                color = accentColor
            )
        }

        // Shield bar
        DuelStatBarRow(
            label = "SHD",
            value = pilot.shield.toInt(),
            fraction = shdPct,
            color = ShieldBlue
        )
        // Armor bar
        DuelStatBarRow(
            label = "ARM",
            value = pilot.armor.toInt(),
            fraction = armPct,
            color = AmberWarning
        )
        // Health bar
        DuelStatBarRow(
            label = "HULL",
            value = pilot.health.toInt(),
            fraction = hpPct,
            color = if (hpPct > 0.35f) HealthGreen else ThreatRed
        )
    }
}

@Composable
private fun DuelStatBarRow(
    label: String,
    value: Int,
    fraction: Float,
    color: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            fontSize = 7.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            color = color,
            modifier = Modifier.width(22.dp)
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(4.5.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color(0xFF1E293B))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(4.5.dp)
                    .background(color)
            )
        }
        Text(
            text = value.toString(),
            fontSize = 7.5.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            color = Color.White,
            textAlign = TextAlign.End,
            modifier = Modifier.width(24.dp)
        )
    }
}

@Composable
private fun DuelTacticalPill(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = Color(0xCC0A1420),
        border = BorderStroke(1.dp, color)
    ) {
        Text(
            text = text,
            fontSize = 8.5.sp,
            fontWeight = FontWeight.Black,
            fontFamily = FontFamily.Monospace,
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun DuelZoomButton(
    label: String,
    contentDesc: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    isEnabled: Boolean,
    isAtLimit: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor = when {
        !isEnabled -> Color(0x44287D9C)
        isAtLimit -> AmberWarning.copy(alpha = 0.7f)
        else -> CyberCyan.copy(alpha = 0.85f)
    }
    val tintColor = when {
        !isEnabled -> Color(0x66FFFFFF)
        isAtLimit -> AmberWarning.copy(alpha = 0.85f)
        else -> Color.White
    }
    Surface(
        onClick = onClick,
        enabled = isEnabled,
        shape = RoundedCornerShape(14.dp),
        color = Color(0xCC0D1B2A),
        border = BorderStroke(1.2.dp, borderColor),
        modifier = modifier
            .size(width = 60.dp, height = 48.dp)
            .semantics { contentDescription = contentDesc }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = tintColor, modifier = Modifier.size(18.dp))
            Text(
                text = label,
                color = tintColor,
                fontSize = 8.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun DuelVirtualJoystick(
    sizeDp: Dp,
    isEnabled: Boolean,
    onVectorChange: (Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var knobOffsetPx by remember { mutableStateOf(Offset.Zero) }
    var isDragging by remember { mutableStateOf(false) }

    val currentEnabled by androidx.compose.runtime.rememberUpdatedState(isEnabled)
    val currentOnVectorChange by androidx.compose.runtime.rememberUpdatedState(onVectorChange)

    DisposableEffect(Unit) {
        onDispose {
            knobOffsetPx = Offset.Zero
            isDragging = false
            currentOnVectorChange(0f, 0f)
        }
    }

    LaunchedEffect(isEnabled) {
        if (!isEnabled) {
            knobOffsetPx = Offset.Zero
            isDragging = false
            currentOnVectorChange(0f, 0f)
        }
    }

    Box(
        modifier = modifier
            .size(sizeDp)
            .onSizeChanged { containerSize = it }
            .semantics { contentDescription = "Duel flight navigation joystick" }
            .testTag("duel_virtual_joystick")
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val activePointerId = down.id

                    fun updateVector(pointerPos: Offset) {
                        if (!currentEnabled) {
                            knobOffsetPx = Offset.Zero
                            isDragging = false
                            currentOnVectorChange(0f, 0f)
                            return
                        }
                        isDragging = true
                        val widthPx = (if (size.width > 0) size.width else containerSize.width).toFloat().coerceAtLeast(1f)
                        val heightPx = (if (size.height > 0) size.height else containerSize.height).toFloat().coerceAtLeast(1f)
                        val center = Offset(widthPx / 2f, heightPx / 2f)
                        val maxRadius = (minOf(widthPx, heightPx) * 0.28f).coerceAtLeast(1f)

                        val dx = pointerPos.x - center.x
                        val dy = pointerPos.y - center.y
                        val dist = sqrt(dx * dx + dy * dy)
                        val clampedDist = dist.coerceAtMost(maxRadius)
                        val scale = if (dist > 0.001f) clampedDist / dist else 0f

                        val clampedX = dx * scale
                        val clampedY = dy * scale
                        knobOffsetPx = Offset(clampedX, clampedY)

                        val normX = (clampedX / maxRadius).coerceIn(-1f, 1f)
                        val normY = (-clampedY / maxRadius).coerceIn(-1f, 1f)
                        currentOnVectorChange(normX, normY)
                    }

                    updateVector(down.position)
                    down.consume()

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == activePointerId }
                            if (change == null || !change.pressed) break
                            updateVector(change.position)
                            change.consume()
                        }
                    } finally {
                        knobOffsetPx = Offset.Zero
                        isDragging = false
                        currentOnVectorChange(0f, 0f)
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val outerRadius = minOf(size.width, size.height) / 2f - 3f
            val innerRingRadius = outerRadius * 0.68f
            val knobRadius = outerRadius * 0.34f

            drawCircle(
                color = if (isEnabled) Color(0x780A1522) else Color(0x440A1522),
                radius = outerRadius,
                center = center
            )
            drawCircle(
                color = when {
                    !isEnabled -> CyberCyan.copy(alpha = 0.25f)
                    isDragging -> CyberCyan
                    else -> CyberCyan.copy(alpha = 0.62f)
                },
                radius = outerRadius,
                center = center,
                style = Stroke(width = if (isDragging) 3f else 2f)
            )
            drawCircle(
                color = CyberCyan.copy(alpha = if (isEnabled) 0.24f else 0.10f),
                radius = innerRingRadius,
                center = center,
                style = Stroke(width = 1.2f)
            )
            val knobCenter = Offset(center.x + knobOffsetPx.x, center.y + knobOffsetPx.y)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF7CE8FF),
                        if (isDragging) Color(0xFF00B8D4) else Color(0xFF0284C7),
                        Color(0xCC0C4A6E)
                    ),
                    center = knobCenter,
                    radius = knobRadius
                ),
                radius = knobRadius,
                center = knobCenter
            )
            drawCircle(
                color = Color.White.copy(alpha = if (isEnabled) 0.7f else 0.28f),
                radius = knobRadius,
                center = knobCenter,
                style = Stroke(width = 2f)
            )
        }
    }
}

@Composable
private fun DuelHoldFireButton(
    label: String,
    contentDesc: String,
    sizeDp: Dp,
    isEnabled: Boolean,
    onHoldChanged: (Boolean) -> Unit,
    onFireTap: () -> Unit,
    onPressPulse: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isHolding by remember { mutableStateOf(false) }
    val currentEnabled by androidx.compose.runtime.rememberUpdatedState(isEnabled)
    val currentOnHoldChanged by androidx.compose.runtime.rememberUpdatedState(onHoldChanged)
    val currentOnFireTap by androidx.compose.runtime.rememberUpdatedState(onFireTap)
    val currentOnPressPulse by androidx.compose.runtime.rememberUpdatedState(onPressPulse)

    DisposableEffect(Unit) {
        onDispose {
            isHolding = false
            currentOnHoldChanged(false)
        }
    }
    LaunchedEffect(isEnabled) {
        if (!isEnabled) {
            isHolding = false
            currentOnHoldChanged(false)
        }
    }

    val brush = when {
        !isEnabled -> Brush.verticalGradient(listOf(Color(0x770C4A6E), Color(0x77082F49)))
        isHolding -> Brush.verticalGradient(listOf(Color(0xFF40F2FF), Color(0xFF00B8D4)))
        else -> Brush.verticalGradient(listOf(Color(0xEB00E5FF), Color(0xEB0091EA)))
    }

    Box(
        modifier = modifier
            .size(sizeDp)
            .clip(CircleShape)
            .background(brush)
            .border(
                width = if (isHolding) 2.6.dp else 1.8.dp,
                color = if (isEnabled) Color.White else Color.White.copy(alpha = 0.4f),
                shape = CircleShape
            )
            .semantics { contentDescription = contentDesc }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentEnabled) return@awaitEachGesture
                    down.consume()
                    isHolding = true
                    currentOnPressPulse()
                    currentOnFireTap()
                    currentOnHoldChanged(true)
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val active = event.changes.firstOrNull { it.id == down.id }
                            if (active == null || !active.pressed || !currentEnabled) break
                            active.consume()
                        }
                    } finally {
                        isHolding = false
                        currentOnHoldChanged(false)
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Default.GpsFixed,
                contentDescription = null,
                tint = Color.White.copy(alpha = if (isEnabled) 1f else 0.5f),
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = label,
                fontSize = 9.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White.copy(alpha = if (isEnabled) 1f else 0.5f)
            )
        }
    }
}

@Composable
private fun DuelTacticalActionButton(
    label: String,
    badge: String,
    contentDesc: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    sizeDp: Dp,
    isEnabled: Boolean,
    activeColors: List<Color>,
    disabledColors: List<Color>,
    onTrigger: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isPressed by remember { mutableStateOf(false) }
    val currentEnabled by androidx.compose.runtime.rememberUpdatedState(isEnabled)
    val currentOnTrigger by androidx.compose.runtime.rememberUpdatedState(onTrigger)

    LaunchedEffect(isEnabled) {
        if (!isEnabled) isPressed = false
    }

    val brush = Brush.verticalGradient(if (isEnabled) activeColors else disabledColors)

    Box(
        modifier = modifier
            .size(sizeDp)
            .clip(CircleShape)
            .background(brush)
            .border(
                width = if (isPressed) 2.4.dp else 1.6.dp,
                color = if (isEnabled) Color.White else Color.White.copy(alpha = 0.38f),
                shape = CircleShape
            )
            .semantics { contentDescription = "$contentDesc ($badge)" }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentEnabled) return@awaitEachGesture
                    down.consume()
                    isPressed = true
                    currentOnTrigger()
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val active = event.changes.firstOrNull { it.id == down.id }
                            if (active == null || !active.pressed) break
                            active.consume()
                        }
                    } finally {
                        isPressed = false
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White.copy(alpha = if (isEnabled) 1f else 0.48f),
                modifier = Modifier.size(17.dp)
            )
            Text(
                text = label,
                fontSize = 7.5.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White.copy(alpha = if (isEnabled) 1f else 0.48f),
                maxLines = 1
            )
            Text(
                text = badge,
                fontSize = 7.5.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                color = if (isEnabled) MilitaryGold else Color.White.copy(alpha = 0.45f),
                maxLines = 1
            )
        }
    }
}

@Composable
private fun DuelPauseDialog(
    soundAndMusicEnabled: Boolean,
    onToggleSoundAndMusic: ((Boolean) -> Unit)?,
    sfxEnabled: Boolean,
    onToggleSfx: ((Boolean) -> Unit)?,
    musicEnabled: Boolean,
    onToggleMusic: ((Boolean) -> Unit)?,
    radioEnabled: Boolean,
    onToggleRadio: ((Boolean) -> Unit)?,
    musicVolume: Float,
    onMusicVolumeChange: ((Float) -> Unit)?,
    sfxVolume: Float,
    onSfxVolumeChange: ((Float) -> Unit)?,
    onResume: () -> Unit,
    onRematch: () -> Unit,
    onQuit: () -> Unit
) {
    Dialog(onDismissRequest = onResume) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = Color(0xFF0F1722),
            border = BorderStroke(1.5.dp, CyberCyan),
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
                .testTag("duel_pause_dialog")
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = stringResource(R.string.duel_pause_title),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    color = CyberCyan
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.duel_pause_subtitle),
                    fontSize = 10.sp,
                    color = Color(0xFF90A4AE),
                    fontFamily = FontFamily.Monospace
                )

                if (onToggleSoundAndMusic != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF162130), RoundedCornerShape(10.dp))
                            .border(1.dp, Color(0xFF284056), RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (soundAndMusicEnabled) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                                contentDescription = null,
                                tint = if (soundAndMusicEnabled) CyberCyan else Color(0xFF78909C),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "SOUND & MUSIC",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Switch(
                            checked = soundAndMusicEnabled,
                            onCheckedChange = onToggleSoundAndMusic,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = AmberWarning,
                                checkedTrackColor = AmberWarning.copy(alpha = 0.4f)
                            )
                        )
                    }

                    if (onToggleSfx != null && onToggleMusic != null && onToggleRadio != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            DuelAudioChip("MUSIC", musicEnabled && soundAndMusicEnabled, soundAndMusicEnabled, { onToggleMusic(!musicEnabled) }, Modifier.weight(1f))
                            DuelAudioChip("SFX", sfxEnabled && soundAndMusicEnabled, soundAndMusicEnabled, { onToggleSfx(!sfxEnabled) }, Modifier.weight(1f))
                            DuelAudioChip("RADIO", radioEnabled && soundAndMusicEnabled, soundAndMusicEnabled, { onToggleRadio(!radioEnabled) }, Modifier.weight(1f))
                        }
                    }

                    if (onMusicVolumeChange != null && onSfxVolumeChange != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        DuelVolumeRow(stringResource(R.string.pause_music_volume_label), musicVolume, soundAndMusicEnabled && musicEnabled, onMusicVolumeChange, CyberCyan)
                        DuelVolumeRow(stringResource(R.string.pause_sfx_volume_label), sfxVolume, soundAndMusicEnabled && sfxEnabled, onSfxVolumeChange, AmberWarning)
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                Button(
                    onClick = onResume,
                    colors = ButtonDefaults.buttonColors(containerColor = CyberCyan),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("duel_resume_button")
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.duel_pause_resume), fontSize = 11.5.sp, color = Color.Black, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = onRematch,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E2836)),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, tint = AmberWarning, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.duel_pause_restart), fontSize = 11.5.sp, color = AmberWarning, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = onQuit,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF37474F)),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text(stringResource(R.string.duel_pause_quit), fontSize = 11.5.sp, color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun DuelAudioChip(
    label: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(8.dp),
        color = if (active) Color(0xFF1A3248) else Color(0xFF141D28),
        border = BorderStroke(1.dp, if (active) CyberCyan else Color(0xFF37474F)),
        modifier = modifier.heightIn(min = 48.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = label,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                color = if (!enabled) Color(0xFF607D8B) else if (active) Color.White else Color(0xFF90A4AE)
            )
            Text(
                text = if (active) "ON" else "OFF",
                fontSize = 8.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = if (!enabled) Color(0xFF546E7A) else if (active) HealthGreen else ThreatRed
            )
        }
    }
}

@Composable
private fun DuelVolumeRow(
    label: String,
    value: Float,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
    accentColor: Color
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            color = if (enabled) Color.White else Color(0xFF607D8B),
            modifier = Modifier.width(64.dp)
        )
        Slider(
            value = value.coerceIn(0f, 1f),
            onValueChange = onValueChange,
            enabled = enabled,
            colors = SliderDefaults.colors(thumbColor = accentColor, activeTrackColor = accentColor),
            modifier = Modifier.weight(1f)
        )
        Text(
            text = "${(value * 100).toInt()}%",
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            color = if (enabled) accentColor else Color(0xFF607D8B),
            textAlign = TextAlign.End,
            modifier = Modifier.width(34.dp)
        )
    }
}

@Composable
private fun DuelOutcomeDialog(
    snapshot: DuelStateSnapshot,
    aiDifficulty: DuelAiDifficulty,
    nextChallengerCountdownSec: Int,
    isWaitingForPostMatchAd: Boolean,
    stageNumber: Int? = null,
    isStageCleared: Boolean = false,
    nextAiFighterLabel: String? = null,
    onChangeSetup: () -> Unit,
    onExitToMenu: () -> Unit
) {
    val p1 = snapshot.player1
    val p2 = snapshot.player2
    val (title, accentColor, reasonText) = when (val out = snapshot.outcome) {
        is DuelOutcome.Victory -> {
            val playerWon = out.winnerId == p1.pilotId
            val reasonLabel = when (out.reason) {
                DuelWinReason.OPPONENT_DESTROYED -> if (playerWon) "OPPONENT AIRCRAFT DESTROYED" else "YOUR AIRCRAFT DESTROYED"
                DuelWinReason.TIME_EXPIRED_HIGHER_HP -> if (playerWon) "TIME EXPIRED — HIGHER REMAINING INTEGRITY" else "TIME EXPIRED — AI HELD HIGHER INTEGRITY"
                DuelWinReason.FORFEIT -> "MATCH FORFEITED"
                DuelWinReason.TIE_DRAW -> "MUTUAL DRAW"
            }
            Triple(
                if (playerWon) stringResource(R.string.duel_outcome_victory) else stringResource(R.string.duel_outcome_defeat),
                if (playerWon) HealthGreen else ThreatRed,
                reasonLabel
            )
        }
        is DuelOutcome.Draw,
        DuelOutcome.None -> Triple(
            stringResource(R.string.duel_outcome_draw),
            AmberWarning,
            "MUTUAL KNOCKOUT OR TIED INTEGRITY"
        )
    }

    Dialog(onDismissRequest = {}) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = Color(0xFF0C131D),
            border = BorderStroke(2.dp, accentColor),
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp)
                .testTag("duel_outcome_dialog")
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = title,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    color = accentColor
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = reasonText,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = CyberCyan,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "VS ${p2.heloClass.title} (${aiDifficulty.title}) • ${snapshot.elapsedMatchSec.toInt()}s",
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    color = Color(0xFF90A4AE)
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF151F2C), RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceAround
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(p1.callsign, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = CyberCyan)
                        Text(
                            text = "${(p1.effectiveDurabilityRatio() * 100f).toInt()}% INT",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace,
                            color = Color.White
                        )
                        Text(
                            text = "HP ${p1.health.toInt()} • SHD ${p1.shield.toInt()}",
                            fontSize = 8.sp,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFF90A4AE)
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(p2.callsign, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = ThreatRed)
                        Text(
                            text = "${(p2.effectiveDurabilityRatio() * 100f).toInt()}% INT",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace,
                            color = Color.White
                        )
                        Text(
                            text = "HP ${p2.health.toInt()} • SHD ${p2.shield.toInt()}",
                            fontSize = 8.sp,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFF90A4AE)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isStageCleared) Color(0xFF1A2918) else Color(0xFF102030),
                    border = BorderStroke(
                        1.5.dp,
                        when {
                            isStageCleared -> HealthGreen
                            isWaitingForPostMatchAd -> AmberWarning
                            else -> CyberCyan
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("duel_wait_challenger_panel")
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Text(
                            text = when {
                                isStageCleared -> stringResource(R.string.duel_stage_clear_title)
                                isWaitingForPostMatchAd -> stringResource(R.string.duel_outcome_wait_after_ad)
                                else -> stringResource(R.string.duel_outcome_wait_challenger)
                            },
                            fontSize = if (isStageCleared) 13.sp else 11.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace,
                            color = when {
                                isStageCleared -> HealthGreen
                                isWaitingForPostMatchAd -> AmberWarning
                                else -> CyberCyan
                            },
                            textAlign = TextAlign.Center
                        )
                        if (isStageCleared && stageNumber != null) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.duel_stage_clear_sub, stageNumber),
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = AmberWarning,
                                textAlign = TextAlign.Center
                            )
                        }
                        if (!isWaitingForPostMatchAd) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "${nextChallengerCountdownSec.coerceIn(1, 3)}",
                                fontSize = 34.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace,
                                color = AmberWarning
                            )
                            Text(
                                text = if (isStageCleared && stageNumber != null) {
                                    stringResource(R.string.duel_stage_next_label, stageNumber + 1)
                                } else {
                                    stringResource(R.string.duel_outcome_wait_countdown, nextChallengerCountdownSec.coerceIn(1, 3))
                                },
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = Color.White,
                                textAlign = TextAlign.Center
                            )
                            if (nextAiFighterLabel != null) {
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = stringResource(R.string.duel_next_fighter_label, nextAiFighterLabel),
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    color = CyberCyan,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Button(
                    onClick = onChangeSetup,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E2836)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("duel_change_setup_button")
                ) {
                    Text(stringResource(R.string.duel_outcome_setup), fontSize = 11.sp, color = CyberCyan, fontWeight = FontWeight.Bold)
                }

                Spacer(modifier = Modifier.height(8.dp))

                Button(
                    onClick = onExitToMenu,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF263238)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("duel_exit_menu_button")
                ) {
                    Text(stringResource(R.string.duel_outcome_menu), fontSize = 11.sp, color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
