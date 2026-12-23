package com.example.game.duel.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.game.duel.ai.DuelAiDifficulty
import com.example.game.duel.model.DuelStatBalanceMode
import com.example.game.duel.model.DuelStatCalculator
import com.example.game.model.EmpireType
import com.example.game.model.HelicopterClass
import com.example.game.model.HelicopterUpgrades
import com.example.game.model.PlayerProfile
import com.example.game.network.CampaignProgressionManager
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ArmorCard
import com.example.ui.theme.CarbonSurface
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.GunmetalBlack
import com.example.ui.theme.HealthGreen
import com.example.ui.theme.MilitaryGold
import com.example.ui.theme.TacticalBorder
import com.example.ui.theme.TextSecondary

@Composable
fun DuelSetupScreen(
    profile: PlayerProfile,
    selectedAiClass: HelicopterClass,
    onSelectAiClass: (HelicopterClass) -> Unit,
    selectedDifficulty: DuelAiDifficulty,
    onSelectDifficulty: (DuelAiDifficulty) -> Unit,
    selectedBalanceMode: DuelStatBalanceMode,
    onSelectBalanceMode: (DuelStatBalanceMode) -> Unit,
    selectedArena: EmpireType,
    onSelectArena: (EmpireType) -> Unit,
    onLaunchDuel: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val playerUpgrades = remember(profile) {
        profile.getUpgrades(profile.selectedHelicopterClass).copy()
    }
    val playerDuelStats = remember(profile.selectedHelicopterClass, playerUpgrades, selectedBalanceMode) {
        DuelStatCalculator.computeStats(
            heloClass = profile.selectedHelicopterClass,
            upgrades = playerUpgrades,
            balanceMode = selectedBalanceMode
        )
    }
    val matchedAiUpgrades = remember(playerUpgrades) {
        val avgLevel = (
            playerUpgrades.engineLevel +
                playerUpgrades.armorLevel +
                playerUpgrades.weaponLevel +
                playerUpgrades.defenseLevel +
                playerUpgrades.radarLevel
            ) / 5
        val clamped = avgLevel.coerceIn(1, 5)
        HelicopterUpgrades(
            engineLevel = clamped,
            armorLevel = clamped,
            weaponLevel = clamped,
            defenseLevel = clamped,
            radarLevel = clamped
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(GunmetalBlack, Color(0xFF0E1624), GunmetalBlack)
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .widthIn(max = 620.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("duel_setup_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.duel_setup_back_desc),
                            tint = CyberCyan
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        val pilotLabel = profile.callsign.trim().ifEmpty { "PLAYER" }.uppercase()
                        Text(
                            text = "$pilotLabel VS AI",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stringResource(R.string.duel_setup_subheader),
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = CyberCyan
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Player Hangar Aircraft Summary (Read-Only)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = CarbonSurface,
                        border = BorderStroke(1.2.dp, profile.selectedHelicopterClass.themeColor.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("duel_setup_player_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.duel_setup_player_card),
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Black,
                                    fontFamily = FontFamily.Monospace,
                                    color = CyberCyan
                                )
                                Text(
                                    text = "PWR ${playerDuelStats.powerRating}",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Black,
                                    fontFamily = FontFamily.Monospace,
                                    color = MilitaryGold
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Flight,
                                    contentDescription = null,
                                    tint = profile.selectedHelicopterClass.themeColor,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${profile.callsign} • ${profile.selectedHelicopterClass.title}",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Black,
                                        fontFamily = FontFamily.Monospace,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "SKIN: ${profile.selectedSkin.label.uppercase()} • ENG L${playerUpgrades.engineLevel} ARM L${playerUpgrades.armorLevel} WPN L${playerUpgrades.weaponLevel} DEF L${playerUpgrades.defenseLevel} RDR L${playerUpgrades.radarLevel}",
                                        fontSize = 8.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                StatPill(
                                    icon = Icons.Default.Shield,
                                    text = "HP ${playerDuelStats.maxHealth.toInt()} / ARM ${playerDuelStats.maxArmor.toInt()} / SHD ${playerDuelStats.maxShield.toInt()}",
                                    tint = HealthGreen,
                                    modifier = Modifier.weight(1f)
                                )
                                StatPill(
                                    icon = Icons.Default.Speed,
                                    text = "SPD ${playerDuelStats.flightSpeed.toInt()}",
                                    tint = AmberWarning
                                )
                            }
                        }
                    }

                    // Opponent Aircraft Class (All 4 existing HelicopterClass characters)
                    DuelSectionLabel(text = stringResource(R.string.duel_setup_ai_class))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        HelicopterClass.entries.chunked(2).forEach { rowClasses ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                rowClasses.forEach { helo ->
                                    val isSelected = helo == selectedAiClass
                                    val aiPreviewStats = remember(helo, matchedAiUpgrades, selectedBalanceMode) {
                                        DuelStatCalculator.computeStats(helo, matchedAiUpgrades, selectedBalanceMode)
                                    }
                                    Surface(
                                        onClick = { onSelectAiClass(helo) },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (isSelected) helo.themeColor.copy(alpha = 0.18f) else ArmorCard,
                                        border = BorderStroke(
                                            width = if (isSelected) 1.8.dp else 1.dp,
                                            color = if (isSelected) helo.themeColor else TacticalBorder
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 66.dp)
                                            .testTag("duel_ai_class_${helo.name}")
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = helo.name.replace("_", " "),
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Black,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = if (isSelected) helo.themeColor else Color.White,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Text(
                                                    text = "PWR ${aiPreviewStats.powerRating}",
                                                    fontSize = 8.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = MilitaryGold
                                                )
                                            }
                                            Text(
                                                text = helo.title,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = FontFamily.Monospace,
                                                color = Color.White,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = helo.role,
                                                fontSize = 7.5.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = TextSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // AI Pilot Difficulty
                    DuelSectionLabel(text = stringResource(R.string.duel_setup_ai_difficulty))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DuelAiDifficulty.entries.forEach { diff ->
                            val isSelected = diff == selectedDifficulty
                            Surface(
                                onClick = { onSelectDifficulty(diff) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) CyberCyan.copy(alpha = 0.20f) else ArmorCard,
                                border = BorderStroke(
                                    width = if (isSelected) 1.6.dp else 1.dp,
                                    color = if (isSelected) CyberCyan else TacticalBorder
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 52.dp)
                                    .testTag("duel_ai_difficulty_${diff.name}")
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp, vertical = 8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Text(
                                        text = diff.title,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Black,
                                        fontFamily = FontFamily.Monospace,
                                        color = if (isSelected) CyberCyan else Color.White,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        text = selectedDifficulty.subtitle,
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace,
                        color = TextSecondary
                    )

                    // Stat Balance Mode
                    DuelSectionLabel(text = stringResource(R.string.duel_setup_balance_mode))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val balanceOptions = listOf(
                            Triple(
                                DuelStatBalanceMode.HANGAR_SCALED,
                                stringResource(R.string.duel_setup_balance_hangar_title),
                                stringResource(R.string.duel_setup_balance_hangar_sub)
                            ),
                            Triple(
                                DuelStatBalanceMode.STANDARDIZED,
                                stringResource(R.string.duel_setup_balance_std_title),
                                stringResource(R.string.duel_setup_balance_std_sub)
                            )
                        )
                        balanceOptions.forEach { (mode, title, sub) ->
                            val isSelected = mode == selectedBalanceMode
                            Surface(
                                onClick = { onSelectBalanceMode(mode) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) AmberWarning.copy(alpha = 0.18f) else ArmorCard,
                                border = BorderStroke(
                                    width = if (isSelected) 1.6.dp else 1.dp,
                                    color = if (isSelected) AmberWarning else TacticalBorder
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 60.dp)
                                    .testTag("duel_balance_${mode.name}")
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = title,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Black,
                                        fontFamily = FontFamily.Monospace,
                                        color = if (isSelected) AmberWarning else Color.White,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = sub,
                                        fontSize = 8.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = TextSecondary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    // Battle Arena Selection (Reuses 4 existing Empire Arenas)
                    DuelSectionLabel(text = stringResource(R.string.duel_setup_arena))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CampaignProgressionManager.EMPIRE_ORDER.forEach { empire ->
                            val isSelected = empire == selectedArena
                            Surface(
                                onClick = { onSelectArena(empire) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) empire.primaryColor.copy(alpha = 0.22f) else ArmorCard,
                                border = BorderStroke(
                                    width = if (isSelected) 1.6.dp else 1.dp,
                                    color = if (isSelected) empire.primaryColor else TacticalBorder
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 52.dp)
                                    .testTag("duel_arena_${empire.name}")
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp, vertical = 8.dp),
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
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Launch Duel CTA
                Button(
                    onClick = onLaunchDuel,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AmberWarning),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("duel_launch_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = Color.Black,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.duel_setup_launch),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace,
                        color = Color.Black
                    )
                }
            }
        }
    }
}

@Composable
private fun DuelSectionLabel(text: String) {
    Text(
        text = text,
        fontSize = 10.sp,
        fontWeight = FontWeight.Black,
        fontFamily = FontFamily.Monospace,
        color = CyberCyan,
        letterSpacing = 1.sp
    )
}

@Composable
private fun StatPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .background(Color(0xFF141E2B), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(13.dp)
        )
        Text(
            text = text,
            fontSize = 8.5.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
