package com.example.game.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Assignment
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Leaderboard
import androidx.compose.material.icons.filled.MilitaryTech
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.game.ads.AdMobBannerBar
import com.example.game.ads.AdMobManager
import com.example.game.model.EmpireType
import com.example.game.model.PlayerProfile
import com.example.game.network.EndlessCheckpoint
import com.example.game.network.EndlessSurvivalRecord
import com.example.game.network.SortieCheckpoint
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ArmorCard
import com.example.ui.theme.CarbonSurface
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.HealthGreen
import com.example.ui.theme.MilitaryGold
import com.example.ui.theme.ThreatRed

@Composable
fun MainMenuScreen(
    profile: PlayerProfile,
    onPlayWar: () -> Unit,
    onEmpireCampaign: () -> Unit,
    onEndlessBattle: () -> Unit,
    onGarage: () -> Unit,
    onWeaponsUpgrades: () -> Unit,
    onWarCommand: () -> Unit,
    onLeaderboard: () -> Unit,
    onSettings: () -> Unit,
    resumeCheckpoint: SortieCheckpoint? = null,
    onContinueSortie: () -> Unit = {},
    highestUnlockedEmpire: EmpireType = EmpireType.DRAGON,
    highestStageNumber: Int = 1,
    onWatchSupplyAd: () -> Unit = {},
    supplyAdStatus: String? = null,
    endlessResumeCheckpoint: EndlessCheckpoint? = null,
    onContinueEndless: () -> Unit = {},
    endlessRecord: EndlessSurvivalRecord = EndlessSurvivalRecord(),
    soundAndMusicEnabled: Boolean = true,
    onToggleSoundAndMusic: ((Boolean) -> Unit)? = null,
    hasSavedProgress: Boolean = (
        resumeCheckpoint != null ||
            endlessResumeCheckpoint != null ||
            highestStageNumber > 1 ||
            endlessRecord.bestWaveAcrossEmpires > 0 ||
            endlessRecord.cappedFourEmpireKills > 0
        ),
    onNewGame: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val isRewardedReady by AdMobManager.isRewardedReady.collectAsState()
    val isRewardedFetching by AdMobManager.isRewardedFetching.collectAsState()
    var showNewGameConfirmDialog by remember { mutableStateOf(false) }

    Box(modifier = modifier.fillMaxSize().background(Color(0xFF090D14))) {
        // Hero Cinematic Background: Combat helicopter in military hangar
        Image(
            painter = painterResource(id = R.drawable.bg_hangar_warfare_1794118009655),
            contentDescription = "Hangar Combat Helicopter",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )

        // Dark gradient vignette for readability
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xEE090D14),
                            Color(0x77090D14),
                            Color(0xDD090D14),
                            Color(0xFF090D14)
                        )
                    )
                )
        )

        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .widthIn(max = 620.dp)
                    .padding(horizontal = 14.dp, vertical = 8.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
            // Top Bar: Player profile, callsign, rank, credits, online indicator, global audio toggle
            PlayerProfileHeader(
                profile = profile,
                soundAndMusicEnabled = soundAndMusicEnabled,
                onToggleSoundAndMusic = onToggleSoundAndMusic
            )

            Spacer(modifier = Modifier.height(8.dp))

            // Game Logo / Title
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(vertical = 2.dp)
            ) {
                Text(
                    text = "HELICOPTER WAR",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    color = AmberWarning,
                    letterSpacing = 1.5.sp
                )
                Text(
                    text = "EMPIRE ENDLESS BATTLE",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = CyberCyan,
                    letterSpacing = 2.sp
                )
                Text(
                    text = "VERTICAL COMBAT SIMULATOR // ONLINE CLUSTER ACTIVE",
                    fontSize = 8.sp,
                    color = Color(0xFF90A4AE),
                    fontFamily = FontFamily.Monospace
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 0. RESUME SAVED SORTIE (shown when player backed out mid-stage)
            if (resumeCheckpoint != null) {
                Button(
                    onClick = onContinueSortie,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = HealthGreen),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("menu_continue_stage")
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = Color.Black,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "CONTINUE STAGE ${resumeCheckpoint.stageNumber}: ${resumeCheckpoint.empire.name}",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace,
                            color = Color.Black
                        )
                        Text(
                            text = "HEARTS ${resumeCheckpoint.hearts}/5 • BARRACKS ${resumeCheckpoint.destroyedBarracksIds.size}/50 • SCORE ${resumeCheckpoint.score}",
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xDD000000)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(7.dp))
            }

            // 1. PRIMARY BUTTON: PLAY WAR (deploys current unlocked stage)
            Button(
                onClick = onPlayWar,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AmberWarning),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("menu_play_war")
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = Color.Black,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = "PLAY WAR — STAGE $highestStageNumber",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace,
                        color = Color.Black
                    )
                    Text(
                        text = "ROAD TO 1,000,000 • ${highestUnlockedEmpire.title.uppercase()}",
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xCC000000)
                    )
                }
            }

            Spacer(modifier = Modifier.height(7.dp))

            if (hasSavedProgress) {
                MenuSecondaryButton(
                    icon = Icons.Default.Refresh,
                    title = stringResource(R.string.menu_new_game),
                    subtitle = stringResource(R.string.menu_new_game_subtitle),
                    accentColor = ThreatRed,
                    onClick = { showNewGameConfirmDialog = true },
                    tag = "menu_new_game"
                )
                Spacer(modifier = Modifier.height(6.dp))
            }

            // 2. EMPIRE CAMPAIGN
            MenuSecondaryButton(
                icon = Icons.Default.Public,
                title = "EMPIRE CAMPAIGN",
                subtitle = "Dragon, Alien, Orc & Human Warfronts",
                accentColor = CyberCyan,
                onClick = onEmpireCampaign,
                tag = "menu_empire_campaign"
            )

            Spacer(modifier = Modifier.height(6.dp))

            // 3. ENDLESS BATTLE (Optional Continue + 4-Empire Selector)
            if (endlessResumeCheckpoint != null) {
                MenuSecondaryButton(
                    icon = Icons.Default.PlayArrow,
                    title = "CONTINUE ENDLESS — WAVE ${endlessResumeCheckpoint.currentWave}",
                    subtitle = "${endlessResumeCheckpoint.activeEmpire.name} • KILLS ${endlessResumeCheckpoint.totalRegularKills}/250,000 • BOSSES ${endlessResumeCheckpoint.bossesDefeated}",
                    accentColor = HealthGreen,
                    onClick = onContinueEndless,
                    tag = "menu_continue_endless"
                )
                Spacer(modifier = Modifier.height(6.dp))
            }

            val endlessSubtitle = if (endlessRecord.bestWaveAcrossEmpires > 0 || endlessRecord.cappedFourEmpireKills > 0) {
                "${endlessRecord.cappedFourEmpireKills}/1,000,000 • ${endlessRecord.conqueredEmpireCount}/4 Empires • Bosses ${endlessRecord.totalBossesAcrossEmpires} • W${endlessRecord.bestWaveAcrossEmpires}"
            } else {
                "4 Empires × 250,000 Kills • Flagship Boss Every 100 Kills"
            }

            MenuSecondaryButton(
                icon = Icons.Default.FlashOn,
                title = "ENDLESS BATTLE",
                subtitle = endlessSubtitle,
                accentColor = ThreatRed,
                onClick = onEndlessBattle,
                tag = "menu_endless_battle"
            )

            Spacer(modifier = Modifier.height(6.dp))

            // 4. HELICOPTER GARAGE
            MenuSecondaryButton(
                icon = Icons.Default.Flight,
                title = "HELICOPTER GARAGE",
                subtitle = "Fleet Hangars, Armor & Specs",
                accentColor = Color(0xFF64B5F6),
                onClick = onGarage,
                tag = "menu_helicopter_garage"
            )

            Spacer(modifier = Modifier.height(6.dp))

            // 5. WEAPONS & UPGRADES
            MenuSecondaryButton(
                icon = Icons.Default.Build,
                title = "WEAPONS & UPGRADES",
                subtitle = "Gatling, Hellfire Missiles, Shielding",
                accentColor = MilitaryGold,
                onClick = onWeaponsUpgrades,
                tag = "menu_weapons_upgrades"
            )

            Spacer(modifier = Modifier.height(6.dp))

            // 6. WAR COMMAND
            MenuSecondaryButton(
                icon = Icons.AutoMirrored.Filled.Assignment,
                title = "WAR COMMAND",
                subtitle = "Live Campaign Orders & Bounties",
                accentColor = Color(0xFFA78BFA),
                onClick = onWarCommand,
                tag = "menu_war_command"
            )

            Spacer(modifier = Modifier.height(6.dp))

            // 7. PILOT COMBAT RECORD (Zero-Trust Cloud Dossier)
            MenuSecondaryButton(
                icon = Icons.Default.Leaderboard,
                title = "PILOT COMBAT RECORD",
                subtitle = "Verified Firestore Stats & Theater Dossier",
                accentColor = HealthGreen,
                onClick = onLeaderboard,
                tag = "menu_online_leaderboard"
            )

            Spacer(modifier = Modifier.height(6.dp))

            // 8. REWARDED SUPPLY DROP
            MenuSecondaryButton(
                icon = Icons.Default.CardGiftcard,
                title = "SUPPLY AIRDROP (+${AdMobManager.REWARDED_CREDITS_BONUS} CR)",
                subtitle = supplyAdStatus
                    ?: when {
                        isRewardedReady -> "Rewarded Video Ready — Boost War Credits"
                        isRewardedFetching -> "Preparing Supply Video Ad..."
                        else -> "Tap to Retry Loading Supply Video Ad"
                    },
                accentColor = MilitaryGold,
                onClick = onWatchSupplyAd,
                tag = "menu_rewarded_supply_ad"
            )

            Spacer(modifier = Modifier.height(6.dp))

            // 9. SETTINGS
            MenuSecondaryButton(
                icon = Icons.Default.Settings,
                title = "SETTINGS",
                subtitle = "Audio, Sensitivity, Network Link",
                accentColor = Color(0xFF90A4AE),
                onClick = onSettings,
                tag = "menu_settings"
            )

            Spacer(modifier = Modifier.height(10.dp))
            }

            AdMobBannerBar()
        }

        if (showNewGameConfirmDialog) {
            AlertDialog(
                onDismissRequest = { showNewGameConfirmDialog = false },
                containerColor = CarbonSurface,
                titleContentColor = AmberWarning,
                textContentColor = Color.White,
                title = {
                    Text(
                        text = stringResource(R.string.new_game_dialog_title),
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace
                    )
                },
                text = {
                    Text(
                        text = stringResource(R.string.new_game_dialog_message),
                        fontSize = 13.sp,
                        color = Color(0xFFCFD8DC)
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            showNewGameConfirmDialog = false
                            onNewGame()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ThreatRed),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("confirm_new_game_button")
                    ) {
                        Text(
                            text = stringResource(R.string.new_game_confirm),
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace,
                            color = Color.White
                        )
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { showNewGameConfirmDialog = false },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("cancel_new_game_button")
                    ) {
                        Text(
                            text = stringResource(R.string.new_game_cancel),
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = CyberCyan
                        )
                    }
                },
                modifier = Modifier.testTag("new_game_confirm_dialog")
            )
        }
    }
}

@Composable
private fun PlayerProfileHeader(
    profile: PlayerProfile,
    soundAndMusicEnabled: Boolean = true,
    onToggleSoundAndMusic: ((Boolean) -> Unit)? = null
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color(0xDD0D1520),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF2B3A4F)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .background(Color(0xFF1E2836), CircleShape)
                        .border(1.5.dp, CyberCyan, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.MilitaryTech,
                        contentDescription = "Rank",
                        tint = AmberWarning,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Column {
                    Text(
                        text = profile.callsign,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = profile.rank,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = AmberWarning,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onToggleSoundAndMusic != null) {
                    IconButton(
                        onClick = { onToggleSoundAndMusic(!soundAndMusicEnabled) },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("menu_global_audio_toggle")
                    ) {
                        Icon(
                            imageVector = if (soundAndMusicEnabled) {
                                Icons.AutoMirrored.Filled.VolumeUp
                            } else {
                                Icons.AutoMirrored.Filled.VolumeOff
                            },
                            contentDescription = if (soundAndMusicEnabled) {
                                "Disable Game Sound and Music"
                            } else {
                                "Enable Game Sound and Music"
                            },
                            tint = if (soundAndMusicEnabled) CyberCyan else Color(0xFF78909C),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                }

                Column(horizontalAlignment = Alignment.End) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.FiberManualRecord,
                            contentDescription = "Online",
                            tint = HealthGreen,
                            modifier = Modifier.size(8.dp)
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = "ONLINE",
                            fontSize = 8.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = HealthGreen,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Text(
                        text = "${profile.credits} CR",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Black,
                        color = MilitaryGold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun MenuSecondaryButton(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accentColor: Color,
    onClick: () -> Unit,
    tag: String
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = Color(0xCC111822),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF263238)),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(tag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .background(accentColor.copy(alpha = 0.15f), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(17.dp)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column {
                    Text(
                        text = title,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = subtitle,
                        fontSize = 8.5.sp,
                        color = Color(0xFF90A4AE),
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}
