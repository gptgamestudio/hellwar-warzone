package com.example.game.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.example.game.network.CampaignProgressionManager
import com.example.game.network.EndlessCheckpoint
import com.example.game.network.EndlessSurvivalRecord
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.HealthGreen
import com.example.ui.theme.MilitaryGold
import com.example.ui.theme.ThreatRed
import java.text.NumberFormat
import java.util.Locale

@Composable
fun MainMenuScreen(
    profile: PlayerProfile,
    selectedEmpire: EmpireType = EmpireType.DRAGON,
    onSelectEmpire: (EmpireType) -> Unit = {},
    onDeployEndless: (EmpireType) -> Unit = {},
    onEndlessBattle: () -> Unit,
    onDuelVsAi: () -> Unit = {},
    onOnlineDuel: () -> Unit = {},
    onGarage: () -> Unit,
    onWeaponsUpgrades: () -> Unit,
    onLeaderboard: () -> Unit,
    onSettings: () -> Unit,
    onWatchSupplyAd: () -> Unit = {},
    supplyAdStatus: String? = null,
    endlessResumeCheckpoint: EndlessCheckpoint? = null,
    checkpointsByEmpire: Map<EmpireType, EndlessCheckpoint> = emptyMap(),
    onContinueEndless: () -> Unit = {},
    endlessRecord: EndlessSurvivalRecord = EndlessSurvivalRecord(),
    soundAndMusicEnabled: Boolean = true,
    onToggleSoundAndMusic: ((Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val isRewardedReady by AdMobManager.isRewardedReady.collectAsState()
    val isRewardedFetching by AdMobManager.isRewardedFetching.collectAsState()
    val formatter = remember { NumberFormat.getIntegerInstance(Locale.US) }
    val selectedCheckpoint = checkpointsByEmpire[selectedEmpire]
    val selectedProgress = endlessRecord.progressFor(selectedEmpire)

    Box(modifier = modifier.fillMaxSize().background(Color(0xFF090D14))) {
        Image(
            painter = painterResource(id = R.drawable.bg_hangar_warfare_1794118009655),
            contentDescription = "Hangar Combat Helicopter",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )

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
                PlayerProfileHeader(
                    profile = profile,
                    soundAndMusicEnabled = soundAndMusicEnabled,
                    onToggleSoundAndMusic = onToggleSoundAndMusic
                )

                Spacer(modifier = Modifier.height(8.dp))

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
                        text = "ALL 4 EMPIRES UNLOCKED // BOSS EVERY 100 KILLS",
                        fontSize = 8.sp,
                        color = Color(0xFF90A4AE),
                        fontFamily = FontFamily.Monospace
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Resume Last Active Endless Checkpoint CTA (when present)
                if (endlessResumeCheckpoint != null) {
                    Button(
                        onClick = onContinueEndless,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = HealthGreen),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("menu_continue_endless")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = Color.Black,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "CONTINUE ENDLESS — ${endlessResumeCheckpoint.activeEmpire.name} W${endlessResumeCheckpoint.currentWave}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace,
                                color = Color.Black,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "KILLS ${formatter.format(endlessResumeCheckpoint.totalRegularKills)} • NEXT BOSS ${endlessResumeCheckpoint.cycleKills}/100 • BOSSES ${endlessResumeCheckpoint.bossesDefeated}",
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xDD000000),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }

                // Four-Empire Immediate Selector Strip
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xCC0D1520),
                    border = BorderStroke(1.dp, selectedEmpire.primaryColor.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("menu_empire_selector_panel")
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "SELECT EMPIRE WARFRONT",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace,
                                color = CyberCyan
                            )
                            Text(
                                text = "${selectedEmpire.title.uppercase()} • ${formatter.format(selectedProgress.regularKills)} KILLS",
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = selectedEmpire.primaryColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            CampaignProgressionManager.EMPIRE_ORDER.forEach { empire ->
                                val isSelected = empire == selectedEmpire
                                val hasCp = checkpointsByEmpire[empire] != null
                                Surface(
                                    onClick = { onSelectEmpire(empire) },
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (isSelected) empire.primaryColor.copy(alpha = 0.22f) else Color(0xFF141E2B),
                                    border = BorderStroke(
                                        width = if (isSelected) 1.6.dp else 1.dp,
                                        color = if (isSelected) empire.primaryColor else Color(0xFF283548)
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("menu_select_empire_${empire.name}")
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 4.dp, vertical = 6.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Text(
                                            text = empire.name,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Black,
                                            fontFamily = FontFamily.Monospace,
                                            color = if (isSelected) empire.primaryColor else Color.White,
                                            maxLines = 1
                                        )
                                        Text(
                                            text = if (hasCp) "W${checkpointsByEmpire[empire]!!.currentWave}" else "W${endlessRecord.progressFor(empire).highestWave.coerceAtLeast(1)}",
                                            fontSize = 8.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace,
                                            color = if (hasCp) HealthGreen else Color(0xFF90A4AE),
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }

                        // Primary Play Endless Action for Selected Empire
                        Button(
                            onClick = { onDeployEndless(selectedEmpire) },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AmberWarning),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("menu_deploy_endless")
                        ) {
                            Icon(
                                imageVector = Icons.Default.FlashOn,
                                contentDescription = null,
                                tint = Color.Black,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (selectedCheckpoint != null) {
                                        "RESUME ${selectedEmpire.name} — WAVE ${selectedCheckpoint.currentWave}"
                                    } else {
                                        "PLAY ENDLESS — ${selectedEmpire.name}"
                                    },
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Black,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color.Black,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "NEXT BOSS: ${selectedProgress.cycleKills}/100 • BOSSES SLAIN: ${selectedProgress.bossesDefeated}",
                                    fontSize = 8.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xCC000000),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(7.dp))

                // All 4 Endless Battle Theaters & Per-Empire Checkpoints
                val endlessSubtitle = if (endlessRecord.bestWaveAcrossEmpires > 0 || endlessRecord.uncappedFourEmpireKills > 0) {
                    "${formatter.format(endlessRecord.uncappedFourEmpireKills)} Kills • Bosses ${endlessRecord.totalBossesAcrossEmpires} • Best W${endlessRecord.bestWaveAcrossEmpires}"
                } else {
                    "Browse 4 Empires, Saved Waves & Boss Progress"
                }

                MenuSecondaryButton(
                    icon = Icons.Default.Public,
                    title = "ENDLESS BATTLE THEATERS",
                    subtitle = endlessSubtitle,
                    accentColor = ThreatRed,
                    onClick = onEndlessBattle,
                    tag = "menu_endless_battle"
                )

                Spacer(modifier = Modifier.height(6.dp))

                val pilotLabel = profile.callsign.trim().ifEmpty { "PLAYER" }.uppercase(Locale.ROOT)
                MenuSecondaryButton(
                    icon = Icons.Default.FlashOn,
                    title = "$pilotLabel VS AI",
                    subtitle = stringResource(R.string.menu_duel_ai_subtitle),
                    accentColor = CyberCyan,
                    onClick = onDuelVsAi,
                    tag = "menu_duel_vs_ai"
                )

                Spacer(modifier = Modifier.height(6.dp))

                MenuSecondaryButton(
                    icon = Icons.Default.Public,
                    title = stringResource(R.string.menu_global_online_title),
                    subtitle = stringResource(R.string.menu_global_online_subtitle),
                    accentColor = HealthGreen,
                    onClick = onOnlineDuel,
                    tag = "menu_global_online"
                )

                Spacer(modifier = Modifier.height(6.dp))

                MenuSecondaryButton(
                    icon = Icons.Default.Flight,
                    title = "HELICOPTER GARAGE",
                    subtitle = "Fleet Hangars, Armor & Specs",
                    accentColor = Color(0xFF64B5F6),
                    onClick = onGarage,
                    tag = "menu_helicopter_garage"
                )

                Spacer(modifier = Modifier.height(6.dp))

                MenuSecondaryButton(
                    icon = Icons.Default.Build,
                    title = "WEAPONS & UPGRADES",
                    subtitle = "Gatling, Hellfire Missiles, Shielding",
                    accentColor = MilitaryGold,
                    onClick = onWeaponsUpgrades,
                    tag = "menu_weapons_upgrades"
                )

                Spacer(modifier = Modifier.height(6.dp))

                MenuSecondaryButton(
                    icon = Icons.Default.Leaderboard,
                    title = "PILOT COMBAT RECORD",
                    subtitle = "Verified Firestore Stats & Endless Dossier",
                    accentColor = HealthGreen,
                    onClick = onLeaderboard,
                    tag = "menu_online_leaderboard"
                )

                Spacer(modifier = Modifier.height(6.dp))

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
        border = BorderStroke(1.dp, Color(0xFF2B3A4F)),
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
                        text = "${NumberFormat.getIntegerInstance(Locale.US).format(profile.credits)} CR",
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
        border = BorderStroke(1.dp, Color(0xFF263238)),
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
