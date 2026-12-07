package com.example.game.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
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
import com.example.game.engine.BossCombatEntity
import com.example.game.engine.BossEncounterState
import com.example.game.engine.EndlessSyncStatus
import com.example.game.engine.GameEngine
import com.example.game.engine.GameHudState
import com.example.game.engine.GameMode
import com.example.game.model.EmpireType
import com.example.game.network.AdContinueQuota
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.HealthGreen
import com.example.ui.theme.MilitaryGold
import com.example.ui.theme.ThreatRed
import kotlinx.coroutines.delay
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.sqrt

@Composable
fun HudOverlay(
    hudState: GameHudState,
    engine: GameEngine,
    onPauseClick: () -> Unit,
    onReturnToMenu: () -> Unit,
    onRestartSortie: () -> Unit,
    modifier: Modifier = Modifier,
    onPauseStateChange: (Boolean) -> Unit = {},
    onClaimDebriefAdBonus: ((onGranted: (Int) -> Unit, onStatus: (String) -> Unit) -> Unit)? = null,
    onSaveAndReturnToDashboard: () -> Unit = onReturnToMenu,
    adContinueQuota: AdContinueQuota = AdContinueQuota(0),
    onWatchAdContinue: ((onContinued: () -> Unit, onStatus: (String) -> Unit) -> Unit)? = null,
    nextStageEmpire: EmpireType? = null,
    onAutoDeployNextStage: ((EmpireType) -> Unit)? = null,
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
    isRoadToMillionMode: Boolean = false
) {
    var showPauseDialog by remember { mutableStateOf(false) }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val pulseHaptic = remember(hapticsEnabled, haptic) {
        {
            if (hapticsEnabled) {
                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
            }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val compactVertical = maxHeight < 290.dp
        val joystickSize = if (compactVertical) 82.dp else 96.dp
        val weaponButtonSize = if (compactVertical) 56.dp else 62.dp

        // UPPER-LEFT COMPACT HUD: Compact Hearts + Health Counter + Score + Endless Challenge Counters
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 16.dp, top = if (compactVertical) 8.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (compactVertical) 2.dp else 4.dp)
        ) {
            if (hudState.gameMode == GameMode.ENDLESS_SURVIVAL) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CompactHealthHud(
                        hearts = hudState.hearts,
                        maxHearts = hudState.maxHearts,
                        hitsRemainingInHeart = hudState.hitsRemainingInHeart,
                        hitsPerHeart = hudState.hitsPerHeart,
                        compactVertical = compactVertical
                    )
                    CompactScoreHud(
                        score = hudState.score,
                        compactVertical = compactVertical
                    )
                }
            } else {
                CompactHealthHud(
                    hearts = hudState.hearts,
                    maxHearts = hudState.maxHearts,
                    hitsRemainingInHeart = hudState.hitsRemainingInHeart,
                    hitsPerHeart = hudState.hitsPerHeart,
                    compactVertical = compactVertical
                )

                CompactScoreHud(
                    score = hudState.score,
                    compactVertical = compactVertical
                )
            }

            if (hudState.gameMode == GameMode.ENDLESS_SURVIVAL) {
                EndlessChallengeHud(
                    activeEmpire = hudState.activeEmpire,
                    totalRegularKills = hudState.endlessTotalRegularKills,
                    challengeTarget = hudState.endlessChallengeTarget,
                    aggregateKills = hudState.endlessAggregateKills,
                    aggregateTarget = hudState.endlessAggregateTarget,
                    cycleKills = hudState.endlessCycleKills,
                    cycleTarget = hudState.endlessCycleTarget,
                    bossesDefeated = hudState.endlessBossesDefeated,
                    compactVertical = compactVertical
                )
            } else {
                CampaignWaveHud(
                    stageNumber = hudState.stageNumber,
                    stageWaveLabel = hudState.stageWaveLabel,
                    isFinalBattle = hudState.isFinalBattle,
                    activeEmpire = hudState.activeEmpire,
                    compactVertical = compactVertical
                )
            }
        }

        // TOP-CENTER: Big Boss Introduction / Boss Health Bar / Boss Defeated Banner
        TopCenterBossHud(
            hudState = hudState,
            compactVertical = compactVertical,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = if (compactVertical) 10.dp else 12.dp, start = 168.dp, end = 72.dp)
        )

        // UPPER-RIGHT: Pause Button Only (aligned with lower-right circular rocket button)
        IconButton(
            onClick = {
                engine.clearMovementInputs()
                engine.isPaused = true
                showPauseDialog = true
                onPauseClick()
                onPauseStateChange(true)
            },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 12.dp, end = 16.dp)
                .size(48.dp)
                .background(Color(0xCC0D1B2A), RoundedCornerShape(14.dp))
                .border(1.2.dp, Color(0xFF287D9C), RoundedCornerShape(14.dp))
                .testTag("pause_button")
        ) {
            Icon(
                imageVector = Icons.Default.Pause,
                contentDescription = "Pause Game",
                tint = Color.White,
                modifier = Modifier.size(24.dp)
            )
        }

        // PERMANENT LEFT-SIDE ZOOM OUT & RIGHT-SIDE ZOOM IN BUTTONS (fixed HUD controls)
        val controlsEnabled = !showPauseDialog && !hudState.isGameOver && !hudState.isVictory
        val zoomBottomClearance = joystickSize + if (compactVertical) 18.dp else 24.dp
        TacticalZoomControlButton(
            label = stringResource(com.example.R.string.hud_zoom_out),
            contentDesc = stringResource(com.example.R.string.hud_zoom_out_desc),
            icon = Icons.Default.ZoomOut,
            isEnabled = controlsEnabled,
            isAtLimit = hudState.cameraZoom <= com.example.game.engine.Camera3D.MIN_ZOOM + 0.005f,
            onClick = {
                pulseHaptic()
                engine.zoomOut()
            },
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 16.dp, bottom = zoomBottomClearance)
                .testTag("zoom_out_button")
        )

        TacticalZoomControlButton(
            label = stringResource(com.example.R.string.hud_zoom_in),
            contentDesc = stringResource(com.example.R.string.hud_zoom_in_desc),
            icon = Icons.Default.ZoomIn,
            isEnabled = controlsEnabled,
            isAtLimit = hudState.cameraZoom >= com.example.game.engine.Camera3D.MAX_ZOOM - 0.005f,
            onClick = {
                pulseHaptic()
                engine.zoomIn()
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = zoomBottomClearance)
                .testTag("zoom_in_button")
        )

        // LOWER-LEFT: Single Compact Circular 360-Degree Virtual Joystick
        VirtualCircularJoystick(
            engine = engine,
            sizeDp = joystickSize,
            isEnabled = controlsEnabled,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 16.dp, bottom = if (compactVertical) 10.dp else 14.dp)
        )

        // LOWER-RIGHT: Side-by-Side Circular Weapon Controls (Normal Bullet Fire Left, Manual Unlimited Rocket Right)
        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 14.dp)
                .testTag("right_action_buttons"),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ManualBulletFireButton(
                sizeDp = weaponButtonSize,
                isEnabled = controlsEnabled,
                onFireTick = {
                    engine.fireManualBullets(respectFireRate = true)
                },
                onPressPulse = pulseHaptic
            )

            ManualRocketFireButton(
                sizeDp = weaponButtonSize,
                isEnabled = controlsEnabled,
                onFireOnce = {
                    pulseHaptic()
                    engine.launchRocketBarrage()
                }
            )
        }

        // Pause Modal Dialog
        if (showPauseDialog) {
            TacticalPauseDialog(
                gameMode = hudState.gameMode,
                currentWave = hudState.currentWave,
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
                onResume = {
                    showPauseDialog = false
                    engine.isPaused = false
                    onPauseStateChange(false)
                },
                onRestart = {
                    showPauseDialog = false
                    engine.isPaused = false
                    onPauseStateChange(false)
                    onRestartSortie()
                },
                onQuit = {
                    showPauseDialog = false
                    engine.isPaused = true
                    onPauseStateChange(false)
                    onSaveAndReturnToDashboard()
                }
            )
        }

        // Game Over (5-Heart Exhausted -> Watch Ad Continue? YES/NO) or Victory (Campaign only)
        if (hudState.isGameOver) {
            DefeatContinueDialog(
                score = hudState.score,
                kills = hudState.kills,
                credits = hudState.creditsEarned,
                empire = hudState.activeEmpire,
                stageNumber = hudState.stageNumber,
                gameMode = hudState.gameMode,
                currentWave = hudState.currentWave,
                wavesCompleted = hudState.wavesCompleted,
                endlessBestWave = hudState.endlessBestWave,
                endlessBestScore = hudState.endlessBestScore,
                endlessTotalRegularKills = hudState.endlessTotalRegularKills,
                endlessChallengeTarget = hudState.endlessChallengeTarget,
                endlessAggregateKills = hudState.endlessAggregateKills,
                endlessAggregateTarget = hudState.endlessAggregateTarget,
                endlessBossesDefeated = hudState.endlessBossesDefeated,
                endlessSyncStatus = hudState.endlessSyncStatus,
                adContinueQuota = adContinueQuota,
                onWatchAdContinue = onWatchAdContinue,
                onRestart = onRestartSortie,
                onReturnToHangar = onReturnToMenu
            )
        } else if (hudState.isVictory && (hudState.gameMode == GameMode.CAMPAIGN || isRoadToMillionMode)) {
            MissionDebriefingDialog(
                isVictory = true,
                score = hudState.score,
                kills = hudState.kills,
                credits = hudState.creditsEarned,
                empire = hudState.activeEmpire,
                stageNumber = hudState.stageNumber,
                isRoadToMillionVictory = isRoadToMillionMode && hudState.gameMode == GameMode.ENDLESS_SURVIVAL,
                nextStageEmpire = nextStageEmpire,
                onAutoDeployNextStage = onAutoDeployNextStage,
                onClaimSupplyBonus = onClaimDebriefAdBonus,
                onRestart = onRestartSortie,
                onReturnToHangar = onReturnToMenu
            )
        }
    }
}

@Composable
private fun TacticalZoomControlButton(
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
        border = androidx.compose.foundation.BorderStroke(1.2.dp, borderColor),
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
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tintColor,
                modifier = Modifier.size(18.dp)
            )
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
private fun CompactHealthHud(
    hearts: Int,
    maxHearts: Int,
    hitsRemainingInHeart: Int,
    hitsPerHeart: Int,
    compactVertical: Boolean,
    modifier: Modifier = Modifier
) {
    val heartSize = if (compactVertical) 10.dp else 12.dp
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier
            .semantics {
                contentDescription = "Life: $hearts of $maxHearts hearts, $hitsRemainingInHeart of $hitsPerHeart"
            }
            .testTag("hud_health_hearts")
    ) {
        for (i in 1..maxHearts) {
            val filled = i <= hearts
            Icon(
                imageVector = if (filled) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                contentDescription = null,
                tint = if (filled) Color(0xFFFF2442) else Color(0x66FFFFFF),
                modifier = Modifier.size(heartSize)
            )
        }
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = "$hitsRemainingInHeart/$hitsPerHeart",
            color = Color.White,
            fontSize = if (compactVertical) 10.5.sp else 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            style = TextStyle(
                shadow = Shadow(
                    color = Color(0xCC000000),
                    offset = Offset(1f, 1f),
                    blurRadius = 3f
                )
            ),
            modifier = Modifier.testTag("hud_health_counter")
        )
    }
}

@Composable
private fun CompactScoreHud(
    score: Int,
    compactVertical: Boolean,
    modifier: Modifier = Modifier
) {
    val formatter = remember { NumberFormat.getIntegerInstance(Locale.US) }
    val formattedScore = remember(score) { formatter.format(score) }
    Text(
        text = "SCORE $formattedScore",
        color = MilitaryGold,
        fontSize = if (compactVertical) 8.5.sp else 10.sp,
        fontWeight = FontWeight.ExtraBold,
        fontFamily = FontFamily.Monospace,
        maxLines = 1,
        softWrap = false,
        style = TextStyle(
            shadow = Shadow(
                color = Color(0xDD000000),
                offset = Offset(1f, 1f),
                blurRadius = 3f
            )
        ),
        modifier = modifier
            .semantics { contentDescription = "Score $formattedScore" }
            .testTag("hud_score_counter")
    )
}

@Composable
private fun EndlessChallengeHud(
    activeEmpire: EmpireType,
    totalRegularKills: Int,
    challengeTarget: Int,
    aggregateKills: Int,
    aggregateTarget: Int,
    cycleKills: Int,
    cycleTarget: Int,
    bossesDefeated: Int,
    compactVertical: Boolean,
    modifier: Modifier = Modifier
) {
    val formatter = remember { NumberFormat.getIntegerInstance(Locale.US) }
    val formattedKills = remember(totalRegularKills) { formatter.format(totalRegularKills) }
    val formattedTarget = remember(challengeTarget) { formatter.format(challengeTarget) }
    val formattedAggKills = remember(aggregateKills) { formatter.format(aggregateKills) }
    val formattedAggTarget = remember(aggregateTarget) { formatter.format(aggregateTarget) }
    val isEmpireConquered = totalRegularKills >= challengeTarget
    val isAggregateComplete = aggregateKills >= aggregateTarget
    val cyclePct = (cycleKills.toFloat() / cycleTarget.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)

    Column(
        modifier = modifier
            .widthIn(max = 150.dp)
            .background(Color(0x990A131E), RoundedCornerShape(8.dp))
            .border(
                width = 1.dp,
                color = if (isEmpireConquered) MilitaryGold.copy(alpha = 0.85f) else activeEmpire.primaryColor.copy(alpha = 0.65f),
                shape = RoundedCornerShape(8.dp)
            )
            .padding(horizontal = 6.dp, vertical = if (compactVertical) 2.dp else 4.dp)
            .testTag("endless_challenge_hud"),
        verticalArrangement = Arrangement.spacedBy(if (compactVertical) 1.dp else 2.dp)
    ) {
        Text(
            text = "${activeEmpire.name}: $formattedKills / $formattedTarget",
            color = if (isEmpireConquered) MilitaryGold else Color.White,
            fontSize = if (compactVertical) 8.sp else 8.5.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("endless_total_kills_text")
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = "Next Boss: $cycleKills / $cycleTarget",
                color = if (cycleKills >= cycleTarget) ThreatRed else AmberWarning,
                fontSize = if (compactVertical) 8.sp else 8.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.testTag("endless_next_boss_text")
            )
            if (bossesDefeated > 0) {
                Text(
                    text = "B:$bossesDefeated",
                    color = CyberCyan,
                    fontSize = if (compactVertical) 7.5.sp else 8.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    modifier = Modifier.testTag("endless_bosses_defeated_text")
                )
            }
        }
        Box(
            modifier = Modifier
                .width(if (compactVertical) 114.dp else 128.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color(0x55FFFFFF))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(cyclePct)
                    .height(3.dp)
                    .background(
                        if (cycleKills >= cycleTarget) ThreatRed else AmberWarning
                    )
            )
        }
        Text(
            text = "4-Empire: $formattedAggKills / $formattedAggTarget",
            color = if (isAggregateComplete) MilitaryGold else CyberCyan,
            fontSize = if (compactVertical) 7.5.sp else 8.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("endless_aggregate_kills_text")
        )
    }
}

@Composable
private fun CampaignWaveHud(
    stageNumber: Int,
    stageWaveLabel: String,
    isFinalBattle: Boolean,
    activeEmpire: EmpireType,
    compactVertical: Boolean,
    modifier: Modifier = Modifier
) {
    val badgeBorder = if (isFinalBattle) ThreatRed else activeEmpire.primaryColor.copy(alpha = 0.72f)
    val badgeText = if (isFinalBattle) {
        "${stringResource(com.example.R.string.hud_final_battle)} • $stageWaveLabel"
    } else {
        "S$stageNumber • $stageWaveLabel"
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .widthIn(max = 152.dp)
            .background(Color(0x990A131E), RoundedCornerShape(7.dp))
            .border(1.dp, badgeBorder, RoundedCornerShape(7.dp))
            .padding(horizontal = 6.dp, vertical = if (compactVertical) 2.dp else 3.dp)
            .testTag("hud_wave_stage_badge")
    ) {
        Text(
            text = badgeText,
            color = if (isFinalBattle) AmberWarning else Color.White,
            fontSize = if (compactVertical) 7.5.sp else 8.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun TopCenterBossHud(
    hudState: GameHudState,
    compactVertical: Boolean,
    modifier: Modifier = Modifier
) {
    val announcementTitle = hudState.bossAnnouncementTitle
    val boss = hudState.bossEntity

    if (hudState.isWaveCooldownActive || hudState.bossEncounterState == BossEncounterState.WAVE_COOLDOWN) {
        val countdownSec = hudState.nextWaveCountdownSec ?: 4
        val titleText = announcementTitle ?: "WAVE CLEAR"
        val countdownText = "NEXT WAVE IN: $countdownSec"
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = modifier
                .widthIn(max = 260.dp)
                .background(Color(0xE00A1420), RoundedCornerShape(10.dp))
                .border(1.5.dp, HealthGreen, RoundedCornerShape(10.dp))
                .padding(horizontal = 14.dp, vertical = if (compactVertical) 5.dp else 8.dp)
                .testTag("wave_cooldown_banner")
        ) {
            Text(
                text = titleText,
                color = HealthGreen,
                fontSize = if (compactVertical) 10.sp else 11.5.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = countdownText,
                color = AmberWarning,
                fontSize = if (compactVertical) 11.sp else 13.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("wave_cooldown_countdown_text")
            )
        }
    } else if (announcementTitle != null) {
        val tag = when (hudState.bossEncounterState) {
            BossEncounterState.BOSS_INTRO -> "boss_intro_banner"
            BossEncounterState.BOSS_DEFEATED -> "boss_defeated_banner"
            BossEncounterState.NEXT_WAVE -> "boss_next_wave_banner"
            else -> "boss_announcement_banner"
        }
        val accent = when (hudState.bossEncounterState) {
            BossEncounterState.BOSS_INTRO -> hudState.activeEndlessBossType?.accentColor ?: hudState.activeEmpire.primaryColor
            BossEncounterState.BOSS_DEFEATED -> HealthGreen
            else -> CyberCyan
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = modifier
                .widthIn(max = 260.dp)
                .background(Color(0xD90A121C), RoundedCornerShape(10.dp))
                .border(1.5.dp, accent, RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = if (compactVertical) 5.dp else 7.dp)
                .testTag(tag)
        ) {
            Text(
                text = announcementTitle,
                color = accent,
                fontSize = if (compactVertical) 10.5.sp else 12.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            hudState.bossAnnouncementSubtitle?.let { subtitle ->
                Text(
                    text = subtitle,
                    color = Color.White,
                    fontSize = if (compactVertical) 8.5.sp else 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    } else if (boss != null) {
        val accent = boss.endlessBossType?.accentColor ?: boss.empire.primaryColor
        val hpPct = (boss.health / boss.maxHealth.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val shieldPct = if (boss.maxShield > 0f) (boss.shield / boss.maxShield).coerceIn(0f, 1f) else 0f

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = modifier
                .widthIn(min = 170.dp, max = 270.dp)
                .background(Color(0xD90B121D), RoundedCornerShape(10.dp))
                .border(1.3.dp, accent, RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = if (compactVertical) 4.dp else 6.dp)
                .testTag("boss_health_panel")
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = boss.name,
                    color = Color.White,
                    fontSize = if (compactVertical) 9.sp else 10.5.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("boss_name_text")
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "P${boss.phase}/3 • ${(hpPct * 100).toInt()}%",
                    color = accent,
                    fontSize = if (compactVertical) 8.5.sp else 9.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1
                )
            }
            Spacer(modifier = Modifier.height(3.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (compactVertical) 7.dp else 8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFF1F2937))
                    .border(0.8.dp, Color(0x66FFFFFF), RoundedCornerShape(4.dp))
                    .testTag("boss_health_bar")
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(hpPct)
                        .height(if (compactVertical) 7.dp else 8.dp)
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(ThreatRed, accent)
                            )
                        )
                )
                // Phase transition markers at 33% and 66%
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.33f)
                        .height(if (compactVertical) 7.dp else 8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .width(1.dp)
                            .height(if (compactVertical) 7.dp else 8.dp)
                            .background(Color(0xAAFFFFFF))
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.66f)
                        .height(if (compactVertical) 7.dp else 8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .width(1.dp)
                            .height(if (compactVertical) 7.dp else 8.dp)
                            .background(Color(0xAAFFFFFF))
                    )
                }
            }
            if (shieldPct > 0f) {
                Spacer(modifier = Modifier.height(2.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0x3300E5FF))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(shieldPct)
                            .height(2.5.dp)
                            .background(CyberCyan)
                    )
                }
            }
            val attackWarning = boss.activeAttackWarning
            if (!attackWarning.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = attackWarning,
                    color = AmberWarning,
                    fontSize = if (compactVertical) 7.5.sp else 8.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xAA4A0A0A), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 1.5.dp)
                        .testTag("boss_attack_warning_banner")
                )
            }
        }
    }
}

/**
 * Compact Lower-Left Circular 360-Degree Virtual Joystick
 */
@Composable
private fun VirtualCircularJoystick(
    engine: GameEngine,
    sizeDp: Dp = 104.dp,
    isEnabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var knobOffsetPx by remember { mutableStateOf(Offset.Zero) }
    var isDragging by remember { mutableStateOf(false) }

    DisposableEffect(engine) {
        onDispose {
            knobOffsetPx = Offset.Zero
            isDragging = false
            engine.clearMovementInputs()
        }
    }

    LaunchedEffect(isEnabled) {
        if (!isEnabled) {
            knobOffsetPx = Offset.Zero
            isDragging = false
            engine.setJoystickInput(0f, 0f)
        }
    }

    Box(
        modifier = modifier
            .size(sizeDp)
            .onSizeChanged { containerSize = it }
            .semantics { contentDescription = "Flight navigation joystick" }
            .testTag("virtual_joystick")
            .pointerInput(engine, isEnabled) {
                if (!isEnabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val activePointerId = down.id
                    isDragging = true

                    fun updateVector(pointerPos: Offset) {
                        val widthPx = containerSize.width.toFloat().coerceAtLeast(1f)
                        val heightPx = containerSize.height.toFloat().coerceAtLeast(1f)
                        val center = Offset(widthPx / 2f, heightPx / 2f)
                        val maxRadius = (minOf(widthPx, heightPx) * 0.34f).coerceAtLeast(1f)

                        val dx = pointerPos.x - center.x
                        val dy = pointerPos.y - center.y
                        val dist = sqrt(dx * dx + dy * dy)
                        val clampedDist = dist.coerceAtMost(maxRadius)
                        val scale = if (dist > 0.001f) clampedDist / dist else 0f

                        val clampedX = dx * scale
                        val clampedY = dy * scale
                        knobOffsetPx = Offset(clampedX, clampedY)

                        val normX = (clampedX / maxRadius).coerceIn(-1f, 1f)
                        // Screen Y grows downward; game +Y flight is upward
                        val normY = (-clampedY / maxRadius).coerceIn(-1f, 1f)
                        engine.setJoystickInput(normX, normY)
                    }

                    updateVector(down.position)
                    down.consume()

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == activePointerId }
                            if (change == null || !change.pressed) {
                                break
                            }
                            updateVector(change.position)
                            change.consume()
                        }
                    } finally {
                        knobOffsetPx = Offset.Zero
                        isDragging = false
                        engine.setJoystickInput(0f, 0f)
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

            // Translucent dark base pad
            drawCircle(
                color = Color(0x780A1522),
                radius = outerRadius,
                center = center
            )

            // Outer glowing ring
            drawCircle(
                color = if (isDragging) CyberCyan else CyberCyan.copy(alpha = 0.62f),
                radius = outerRadius,
                center = center,
                style = Stroke(width = if (isDragging) 3f else 2f)
            )

            // Inner reference guide ring
            drawCircle(
                color = CyberCyan.copy(alpha = 0.24f),
                radius = innerRingRadius,
                center = center,
                style = Stroke(width = 1.2f)
            )

            // Subtle 4-cardinal micro-ticks (visual direction markers inside ring)
            val tickOffset = outerRadius * 0.80f
            drawCircle(CyberCyan.copy(alpha = 0.48f), 2.5f, Offset(center.x, center.y - tickOffset))
            drawCircle(CyberCyan.copy(alpha = 0.48f), 2.5f, Offset(center.x, center.y + tickOffset))
            drawCircle(CyberCyan.copy(alpha = 0.48f), 2.5f, Offset(center.x - tickOffset, center.y))
            drawCircle(CyberCyan.copy(alpha = 0.48f), 2.5f, Offset(center.x + tickOffset, center.y))

            // Thumb knob (returns smoothly to center on release)
            val knobCenter = Offset(
                x = center.x + knobOffsetPx.x,
                y = center.y + knobOffsetPx.y
            )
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
                color = Color.White.copy(alpha = if (isDragging) 0.9f else 0.6f),
                radius = knobRadius,
                center = knobCenter,
                style = Stroke(width = 2f)
            )
        }
    }
}

/**
 * Manual Normal Bullet Fire Button (Electric Cyan Circular Button — Tap or Hold for Rapid Cannon Fire)
 */
@Composable
private fun ManualBulletFireButton(
    sizeDp: Dp = 62.dp,
    isEnabled: Boolean = true,
    onFireTick: () -> Unit,
    onPressPulse: () -> Unit
) {
    var isHolding by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            isHolding = false
        }
    }

    LaunchedEffect(isEnabled) {
        if (!isEnabled) {
            isHolding = false
        }
    }

    LaunchedEffect(isHolding, isEnabled) {
        if (isHolding && isEnabled) {
            while (isHolding && isEnabled) {
                delay(90L)
                if (isHolding && isEnabled) {
                    onFireTick()
                }
            }
        }
    }

    val fillBrush = when {
        !isEnabled -> Brush.verticalGradient(
            colors = listOf(Color(0x990C4A6E), Color(0x99082F49))
        )
        isHolding -> Brush.verticalGradient(
            colors = listOf(Color(0xFF40F2FF), Color(0xFF00B8D4))
        )
        else -> Brush.verticalGradient(
            colors = listOf(Color(0xEB00E5FF), Color(0xEB0091EA))
        )
    }

    Box(
        modifier = Modifier
            .size(sizeDp)
            .clip(CircleShape)
            .background(fillBrush)
            .border(
                width = if (isHolding) 2.6.dp else 1.8.dp,
                color = if (isEnabled) Color.White else Color.White.copy(alpha = 0.50f),
                shape = CircleShape
            )
            .semantics {
                contentDescription = "Fire main cannons"
            }
            .pointerInput(isEnabled) {
                if (!isEnabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    isHolding = true
                    onPressPulse()
                    onFireTick()
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val active = event.changes.firstOrNull { it.id == down.id }
                            if (active == null || !active.pressed) {
                                break
                            }
                            active.consume()
                        }
                    } finally {
                        isHolding = false
                    }
                }
            }
            .testTag("bullet_fire_button"),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Default.GpsFixed,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(21.dp)
            )
            Text(
                text = "FIRE",
                fontSize = 9.5.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White
            )
        }
    }
}

/**
 * Manual Unlimited Rocket Launch Button (Flame Orange-Red Circular Button — Fires Strictly Once Per Press)
 */
@Composable
private fun ManualRocketFireButton(
    sizeDp: Dp = 62.dp,
    isEnabled: Boolean = true,
    onFireOnce: () -> Unit
) {
    var isPressed by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            isPressed = false
        }
    }

    LaunchedEffect(isEnabled) {
        if (!isEnabled) {
            isPressed = false
        }
    }

    val fillBrush = when {
        !isEnabled -> Brush.verticalGradient(
            colors = listOf(Color(0x997F1D1D), Color(0x99450A0A))
        )
        isPressed -> Brush.verticalGradient(
            colors = listOf(Color(0xFFFF9100), Color(0xFFFF3D00))
        )
        else -> Brush.verticalGradient(
            colors = listOf(Color(0xEBFF6D00), Color(0xEBD50000))
        )
    }

    Box(
        modifier = Modifier
            .size(sizeDp)
            .clip(CircleShape)
            .background(fillBrush)
            .border(
                width = if (isPressed) 2.6.dp else 1.8.dp,
                color = if (isEnabled) Color.White else Color.White.copy(alpha = 0.50f),
                shape = CircleShape
            )
            .semantics {
                contentDescription = "Launch rocket salvo"
            }
            .pointerInput(isEnabled) {
                if (!isEnabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    isPressed = true
                    onFireOnce()
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val active = event.changes.firstOrNull { it.id == down.id }
                            if (active == null || !active.pressed) {
                                break
                            }
                            active.consume()
                        }
                    } finally {
                        isPressed = false
                    }
                }
            }
            .testTag("rocket_fire_button"),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Default.RocketLaunch,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(21.dp)
            )
            Text(
                text = "ROCKET",
                fontSize = 9.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White
            )
        }
    }
}

@Composable
private fun TacticalPauseDialog(
    gameMode: GameMode = GameMode.CAMPAIGN,
    currentWave: Int = 1,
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
    onResume: () -> Unit,
    onRestart: () -> Unit,
    onQuit: () -> Unit
) {
    Dialog(onDismissRequest = onResume) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = Color(0xFF0F1722),
            border = androidx.compose.foundation.BorderStroke(1.5.dp, CyberCyan),
            modifier = Modifier.fillMaxWidth().padding(12.dp)
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = if (gameMode == GameMode.ENDLESS_SURVIVAL) "ENDLESS WAVE $currentWave PAUSED" else "SORTIE PAUSED",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    color = CyberCyan
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (gameMode == GameMode.ENDLESS_SURVIVAL) "CHECKPOINT & RECORDS SAVED LOCALLY" else "WAR-NET BATTLE LINK ON STANDBY",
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
                                imageVector = if (soundAndMusicEnabled) {
                                    Icons.AutoMirrored.Filled.VolumeUp
                                } else {
                                    Icons.AutoMirrored.Filled.VolumeOff
                                },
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
                            ),
                            modifier = Modifier.testTag("pause_global_audio_toggle")
                        )
                    }
                    if (onToggleSfx != null && onToggleMusic != null && onToggleRadio != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            PauseAudioChannelChip(
                                label = "MUSIC",
                                active = musicEnabled && soundAndMusicEnabled,
                                enabled = soundAndMusicEnabled,
                                onClick = { onToggleMusic(!musicEnabled) },
                                modifier = Modifier.weight(1f).testTag("pause_music_toggle")
                            )
                            PauseAudioChannelChip(
                                label = "SFX",
                                active = sfxEnabled && soundAndMusicEnabled,
                                enabled = soundAndMusicEnabled,
                                onClick = { onToggleSfx(!sfxEnabled) },
                                modifier = Modifier.weight(1f).testTag("pause_sfx_toggle")
                            )
                            PauseAudioChannelChip(
                                label = "RADIO",
                                active = radioEnabled && soundAndMusicEnabled,
                                enabled = soundAndMusicEnabled,
                                onClick = { onToggleRadio(!radioEnabled) },
                                modifier = Modifier.weight(1f).testTag("pause_radio_toggle")
                            )
                        }
                    }
                    if (onMusicVolumeChange != null && onSfxVolumeChange != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        PauseVolumeSliderRow(
                            label = stringResource(com.example.R.string.pause_music_volume_label),
                            value = musicVolume,
                            enabled = soundAndMusicEnabled && musicEnabled,
                            onValueChange = onMusicVolumeChange,
                            accentColor = CyberCyan,
                            testTag = "pause_music_volume_slider"
                        )
                        PauseVolumeSliderRow(
                            label = stringResource(com.example.R.string.pause_sfx_volume_label),
                            value = sfxVolume,
                            enabled = soundAndMusicEnabled && sfxEnabled,
                            onValueChange = onSfxVolumeChange,
                            accentColor = AmberWarning,
                            testTag = "pause_sfx_volume_slider"
                        )
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))

                Button(onClick = onResume, modifier = Modifier.fillMaxWidth().height(48.dp), colors = ButtonDefaults.buttonColors(containerColor = CyberCyan)) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("RESUME BATTLE", fontSize = 11.5.sp, color = Color.Black, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(8.dp))
                Button(onClick = onRestart, modifier = Modifier.fillMaxWidth().height(48.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E2836))) {
                    Icon(Icons.Default.Refresh, contentDescription = null, tint = AmberWarning, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (gameMode == GameMode.ENDLESS_SURVIVAL) "RESTART ENDLESS" else "RESTART SORTIE",
                        fontSize = 11.5.sp,
                        color = AmberWarning,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Button(onClick = onQuit, modifier = Modifier.fillMaxWidth().height(48.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF37474F))) {
                    Text(
                        text = if (gameMode == GameMode.ENDLESS_SURVIVAL) "SAVE & RETURN TO MENU" else "ABORT TO HANGAR",
                        fontSize = 11.5.sp,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun PauseAudioChannelChip(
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
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = if (active) CyberCyan else Color(0xFF37474F)
        ),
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
private fun PauseVolumeSliderRow(
    label: String,
    value: Float,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
    accentColor: Color,
    testTag: String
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
            colors = SliderDefaults.colors(
                thumbColor = accentColor,
                activeTrackColor = accentColor
            ),
            modifier = Modifier
                .weight(1f)
                .testTag(testTag)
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
private fun DefeatContinueDialog(
    score: Int,
    kills: Int,
    credits: Int,
    empire: EmpireType,
    stageNumber: Int,
    gameMode: GameMode = GameMode.CAMPAIGN,
    currentWave: Int = 1,
    wavesCompleted: Int = 0,
    endlessBestWave: Int = 0,
    endlessBestScore: Int = 0,
    endlessTotalRegularKills: Int = 0,
    endlessChallengeTarget: Int = GameEngine.EMPIRE_ENDLESS_CHALLENGE_TARGET,
    endlessAggregateKills: Int = 0,
    endlessAggregateTarget: Int = GameEngine.ENDLESS_CHALLENGE_TARGET,
    endlessBossesDefeated: Int = 0,
    endlessSyncStatus: EndlessSyncStatus = EndlessSyncStatus.IDLE,
    adContinueQuota: AdContinueQuota,
    onWatchAdContinue: ((onContinued: () -> Unit, onStatus: (String) -> Unit) -> Unit)?,
    onRestart: () -> Unit,
    onReturnToHangar: () -> Unit
) {
    var statusText by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = {}) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = Color(0xFF0C131D),
            border = androidx.compose.foundation.BorderStroke(2.dp, ThreatRed),
            modifier = Modifier.fillMaxWidth().padding(10.dp)
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "0/5 HEARTS — CONTINUE?",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    color = ThreatRed
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = if (gameMode == GameMode.ENDLESS_SURVIVAL) {
                        "WAVE $currentWave ($wavesCompleted CLEARED) // ${empire.title}"
                    } else {
                        "STAGE $stageNumber // ${empire.title}"
                    },
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = empire.primaryColor,
                    fontFamily = FontFamily.Monospace
                )

                if (gameMode == GameMode.ENDLESS_SURVIVAL) {
                    val nf = remember { NumberFormat.getIntegerInstance(Locale.US) }
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = "BEST WAVE: $endlessBestWave • BEST SCORE: $endlessBestScore • BOSSES: $endlessBossesDefeated",
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = CyberCyan,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "${empire.name} KILLS: ${nf.format(endlessTotalRegularKills)} / ${nf.format(endlessChallengeTarget)}",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = MilitaryGold,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "4-EMPIRE TOTAL: ${nf.format(endlessAggregateKills)} / ${nf.format(endlessAggregateTarget)}",
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = CyberCyan,
                        fontFamily = FontFamily.Monospace
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth().background(Color(0xFF151F2C), RoundedCornerShape(10.dp)).padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceAround
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("SCORE", fontSize = 8.5.sp, color = Color(0xFF90A4AE))
                        Text("$score", fontSize = 14.sp, fontWeight = FontWeight.Black, color = AmberWarning)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("KILLS", fontSize = 8.5.sp, color = Color(0xFF90A4AE))
                        Text("$kills", fontSize = 14.sp, fontWeight = FontWeight.Black, color = Color.White)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (gameMode == GameMode.ENDLESS_SURVIVAL) "VERIFIED CR" else "CREDITS",
                            fontSize = 8.5.sp,
                            color = Color(0xFF90A4AE)
                        )
                        Text("+$credits", fontSize = 13.5.sp, fontWeight = FontWeight.Black, color = MilitaryGold)
                    }
                }

                if (gameMode == GameMode.ENDLESS_SURVIVAL && endlessSyncStatus == EndlessSyncStatus.PENDING_OFFLINE) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "CLOUD SYNC PENDING (OFFLINE — CREDITS REQUIRE SERVER VALIDATION)",
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = AmberWarning,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("endless_pending_sync_notice")
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "24H REWARDED CONTINUES LEFT: ${adContinueQuota.remaining}/${adContinueQuota.maxPer24Hours}",
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = if (adContinueQuota.canWatchAdToContinue) CyberCyan else ThreatRed
                )
                statusText?.let { msg ->
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = msg,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = AmberWarning,
                        textAlign = TextAlign.Center
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                // YES — WATCH AD TO RESTORE +5 MAIN HEARTS
                Button(
                    onClick = {
                        if (adContinueQuota.canWatchAdToContinue && onWatchAdContinue != null) {
                            onWatchAdContinue({}, { msg -> statusText = msg })
                        }
                    },
                    enabled = adContinueQuota.canWatchAdToContinue && onWatchAdContinue != null,
                    colors = ButtonDefaults.buttonColors(containerColor = HealthGreen),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("defeat_continue_yes_button")
                ) {
                    Text(
                        text = if (adContinueQuota.canWatchAdToContinue) {
                            "YES — WATCH AD (+5 HEARTS)"
                        } else {
                            "DAILY 10/10 LIMIT REACHED (24H)"
                        },
                        color = Color.Black,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                // NO — RETURN TO DASHBOARD
                Button(
                    onClick = onReturnToHangar,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E2836)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("defeat_continue_no_button")
                ) {
                    Text("NO — RETURN TO DASHBOARD", fontSize = 11.sp, color = Color.White, fontWeight = FontWeight.Bold)
                }

                Spacer(modifier = Modifier.height(8.dp))

                Button(
                    onClick = onRestart,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF263238)),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, tint = AmberWarning, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (gameMode == GameMode.ENDLESS_SURVIVAL) "RESTART ENDLESS" else "RESTART STAGE",
                        fontSize = 11.sp,
                        color = AmberWarning,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun MissionDebriefingDialog(
    isVictory: Boolean,
    score: Int,
    kills: Int,
    credits: Int,
    empire: EmpireType,
    stageNumber: Int = 1,
    isRoadToMillionVictory: Boolean = false,
    nextStageEmpire: EmpireType? = null,
    onAutoDeployNextStage: ((EmpireType) -> Unit)? = null,
    onClaimSupplyBonus: ((onGranted: (Int) -> Unit, onStatus: (String) -> Unit) -> Unit)? = null,
    onRestart: () -> Unit,
    onReturnToHangar: () -> Unit
) {
    var bonusClaimed by remember { mutableStateOf(false) }
    var bonusStatus by remember { mutableStateOf<String?>(null) }
    var countdown by remember { mutableIntStateOf(3) }
    var autoDeployCancelled by remember { mutableStateOf(false) }

    if (isVictory && nextStageEmpire != null && onAutoDeployNextStage != null && !autoDeployCancelled) {
        LaunchedEffect(nextStageEmpire) {
            while (countdown > 0) {
                delay(1000L)
                countdown -= 1
            }
            onAutoDeployNextStage(nextStageEmpire)
        }
    }

    Dialog(onDismissRequest = {}) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = Color(0xFF0C131D),
            border = androidx.compose.foundation.BorderStroke(2.dp, if (isVictory) HealthGreen else ThreatRed),
            modifier = Modifier.fillMaxWidth().padding(10.dp)
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = when {
                        isRoadToMillionVictory -> "STAGE 1 COMPLETE — 1,000,000!"
                        nextStageEmpire == null -> "ALL 4 EMPIRES CONQUERED!"
                        else -> "STAGE $stageNumber CLEARED!"
                    },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    color = HealthGreen
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = if (isRoadToMillionVictory) "ROAD TO 1,000,000 • FINAL BATTLE WON" else "${empire.title} HQ ANNIHILATED",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = empire.primaryColor,
                    fontFamily = FontFamily.Monospace
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth().background(Color(0xFF151F2C), RoundedCornerShape(10.dp)).padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceAround
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("FINAL SCORE", fontSize = 8.5.sp, color = Color(0xFF90A4AE))
                        Text("$score", fontSize = 14.sp, fontWeight = FontWeight.Black, color = AmberWarning)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("HOSTILES", fontSize = 8.5.sp, color = Color(0xFF90A4AE))
                        Text("$kills", fontSize = 14.sp, fontWeight = FontWeight.Black, color = Color.White)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("WAR CREDITS", fontSize = 8.5.sp, color = Color(0xFF90A4AE))
                        Text("+$credits CR", fontSize = 13.5.sp, fontWeight = FontWeight.Black, color = MilitaryGold)
                    }
                }

                if (nextStageEmpire != null && onAutoDeployNextStage != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = if (autoDeployCancelled) {
                            "NEXT STAGE UNLOCKED: ${nextStageEmpire.title}"
                        } else {
                            "AUTO-DEPLOYING STAGE ${stageNumber + 1} IN ${countdown}s..."
                        },
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = CyberCyan,
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = {
                            autoDeployCancelled = true
                            onAutoDeployNextStage(nextStageEmpire)
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("auto_deploy_next_stage_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = HealthGreen)
                    ) {
                        Text("DEPLOY STAGE ${stageNumber + 1}: ${nextStageEmpire.name}", fontSize = 11.5.sp, color = Color.Black, fontWeight = FontWeight.Black)
                    }
                }

                if (onClaimSupplyBonus != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = {
                            if (!bonusClaimed) {
                                autoDeployCancelled = true
                                onClaimSupplyBonus(
                                    { bonus ->
                                        bonusClaimed = true
                                        bonusStatus = "+$bonus CR CREDITED TO ACCOUNT"
                                    },
                                    { msg -> bonusStatus = msg }
                                )
                            }
                        },
                        enabled = !bonusClaimed,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (bonusClaimed) Color(0xFF1B5E20) else Color(0xFF162436)
                        ),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MilitaryGold),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("debrief_rewarded_ad_button")
                    ) {
                        Text(
                            text = bonusStatus
                                ?: if (bonusClaimed) "SUPPLY BONUS CREDITED"
                                else "WATCH AD: CLAIM +${com.example.game.ads.AdMobManager.REWARDED_CREDITS_BONUS} CR",
                            color = MilitaryGold,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Button(
                    onClick = {
                        autoDeployCancelled = true
                        onRestart()
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AmberWarning)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isRoadToMillionVictory) "REPLAY STAGE 1" else "REPLAY STAGE", fontSize = 11.sp, color = Color.Black, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = {
                        autoDeployCancelled = true
                        onReturnToHangar()
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E2836))
                ) {
                    Text("RETURN TO DASHBOARD", fontSize = 11.sp, color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
