package com.example.game.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MilitaryTech
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.game.engine.GameEngine
import com.example.game.model.PlayerProfile
import com.example.game.network.CampaignProgressionManager
import com.example.game.network.EmpireEndlessProgress
import com.example.game.network.EndlessSurvivalRecord
import com.example.game.network.FirestoreCampaignRepository
import com.example.game.network.GlobalCampaignState
import com.example.game.network.LeaderboardRecord
import com.example.game.network.SafeLog
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.GunmetalBlack
import com.example.ui.theme.HealthGreen
import com.example.ui.theme.MilitaryGold
import com.example.ui.theme.ThreatRed
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import java.text.NumberFormat
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LeaderboardScreen(
    profile: PlayerProfile = PlayerProfile(),
    campaignState: GlobalCampaignState = GlobalCampaignState(),
    endlessRecord: EndlessSurvivalRecord = EndlessSurvivalRecord(),
    onBack: () -> Unit,
    onFetchTopLeaderboard: (suspend () -> Result<List<LeaderboardRecord>>)? = null,
    initialTopLeaderboard: List<LeaderboardRecord>? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val formatter = remember { NumberFormat.getIntegerInstance(Locale.US) }
    val empireBreakdown = remember(endlessRecord) {
        CampaignProgressionManager.EMPIRE_ORDER.map { endlessRecord.progressFor(it) }
    }

    var topEntries by remember(initialTopLeaderboard) {
        mutableStateOf(initialTopLeaderboard ?: emptyList())
    }
    var isLoadingLeaderboard by remember { mutableStateOf(initialTopLeaderboard == null) }
    var leaderboardError by remember { mutableStateOf<String?>(null) }
    var refreshTrigger by remember { mutableIntStateOf(0) }

    LaunchedEffect(refreshTrigger, onFetchTopLeaderboard) {
        if (initialTopLeaderboard != null && refreshTrigger == 0) {
            isLoadingLeaderboard = false
            return@LaunchedEffect
        }
        isLoadingLeaderboard = true
        leaderboardError = null
        val fetcher: suspend () -> Result<List<LeaderboardRecord>> = onFetchTopLeaderboard
            ?: {
                val repo = FirestoreCampaignRepository(context.applicationContext)
                if (Firebase.auth.currentUser != null) {
                    val bestLocalScore = maxOf(
                        campaignState.highScore,
                        endlessRecord.bestScoreAcrossEmpires.toLong()
                    )
                    runCatching {
                        repo.syncHighScoreAndLeaderboard(
                            highScore = bestLocalScore,
                            callsign = profile.callsign
                        )
                    }
                }
                repo.getTopLeaderboardEntries(100L)
            }
        val result = runCatching { fetcher() }.getOrElse { Result.failure(it) }
        result.onSuccess { list ->
            topEntries = list.sortedByDescending { it.highScore }.take(100)
            leaderboardError = null
        }.onFailure { err ->
            leaderboardError = SafeLog.safeThrowableSummary(err)
        }
        isLoadingLeaderboard = false
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0),
                title = {
                    Text(
                        text = "PILOT COMBAT RECORD",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace,
                        color = AmberWarning,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("leaderboard_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = Color.White
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { refreshTrigger++ },
                        enabled = !isLoadingLeaderboard,
                        modifier = Modifier
                            .size(48.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("leaderboard_refresh_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh Global Leaderboard",
                            tint = CyberCyan
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF0C121A))
            )
        },
        bottomBar = { com.example.game.ads.AdMobBannerBar() },
        containerColor = GunmetalBlack,
        modifier = modifier.fillMaxSize()
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 620.dp)
                    .testTag("leaderboard_scroll_list")
            ) {
                item(key = "dossier_header") {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "VERIFIED FIRESTORE SERVICE DOSSIER",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = CyberCyan,
                                fontFamily = FontFamily.Monospace
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.FiberManualRecord,
                                    contentDescription = null,
                                    tint = if (campaignState.isServerConnected) HealthGreen else AmberWarning,
                                    modifier = Modifier.size(8.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (campaignState.isServerConnected) "UID SYNCED" else "CONNECTING",
                                    fontSize = 9.sp,
                                    color = if (campaignState.isServerConnected) HealthGreen else AmberWarning,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFF132030),
                            border = BorderStroke(1.5.dp, CyberCyan),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(11.dp),
                                verticalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Default.MilitaryTech,
                                            contentDescription = "Pilot Rank",
                                            tint = AmberWarning,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Column {
                                            Text(
                                                text = profile.callsign,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Black,
                                                color = Color.White,
                                                fontFamily = FontFamily.Monospace
                                            )
                                            Text(
                                                text = "ACTIVE GUNSHIP: ${profile.selectedHelicopterClass.title}",
                                                fontSize = 8.5.sp,
                                                color = CyberCyan,
                                                fontFamily = FontFamily.Monospace
                                            )
                                        }
                                    }
                                    Text(
                                        text = "WAVE ${endlessRecord.bestWaveAcrossEmpires.coerceAtLeast(1)} BEST",
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Black,
                                        color = HealthGreen,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    StatTile("HIGH SCORE", formatter.format(maxOf(campaignState.highScore, endlessRecord.bestScoreAcrossEmpires.toLong())), AmberWarning, Modifier.weight(1f))
                                    StatTile("CAREER CR", formatter.format(campaignState.credits), MilitaryGold, Modifier.weight(1f))
                                    StatTile("KILLS", formatter.format(endlessRecord.uncappedFourEmpireKills), HealthGreen, Modifier.weight(1f))
                                    StatTile("BOSSES", formatter.format(endlessRecord.totalBossesAcrossEmpires), CyberCyan, Modifier.weight(1f))
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(Color(0xFF0B131E), RoundedCornerShape(8.dp))
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Lock,
                                        contentDescription = null,
                                        tint = HealthGreen,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "PUBLIC LEADERBOARD: Top 100 rankings expose only callsign & high score (zero PII). Personal saves remain strictly owner-isolated.",
                                        fontSize = 9.sp,
                                        color = Color(0xFF90A4AE),
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "global_top5_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.EmojiEvents,
                                contentDescription = "Global Top 100 Pilots",
                                tint = MilitaryGold,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "GLOBAL TOP 100 PILOTS",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = MilitaryGold,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Text(
                            text = "LIVE RANKINGS",
                            fontSize = 8.5.sp,
                            color = Color(0xFF90A4AE),
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }

                when {
                    isLoadingLeaderboard -> {
                        item(key = "leaderboard_loading") {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFF0F1722),
                                border = BorderStroke(1.dp, Color(0xFF1E2836)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("leaderboard_loading_card")
                            ) {
                                Row(
                                    modifier = Modifier.padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        color = CyberCyan,
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = "FETCHING TOP 100 GLOBAL PILOTS...",
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = Color(0xFFCFD8DC)
                                    )
                                }
                            }
                        }
                    }

                    leaderboardError != null -> {
                        item(key = "leaderboard_error") {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0x22FF1744),
                                border = BorderStroke(1.dp, ThreatRed),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("leaderboard_error_card")
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Warning,
                                            contentDescription = null,
                                            tint = ThreatRed,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "RANKINGS UNAVAILABLE (${leaderboardError ?: "NETWORK ERROR"})",
                                            fontSize = 9.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = Color.White
                                        )
                                    }
                                    Button(
                                        onClick = { refreshTrigger++ },
                                        colors = ButtonDefaults.buttonColors(containerColor = AmberWarning),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("leaderboard_retry_button")
                                    ) {
                                        Text("RETRY", fontSize = 10.sp, fontWeight = FontWeight.Black, color = Color.Black)
                                    }
                                }
                            }
                        }
                    }

                    topEntries.isEmpty() -> {
                        item(key = "leaderboard_empty") {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFF0F1722),
                                border = BorderStroke(1.dp, Color(0xFF1E2836)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("leaderboard_empty_card")
                            ) {
                                Text(
                                    text = "NO GLOBAL RANKINGS YET — DEPLOY IN ENDLESS BATTLE TO CLAIM RANK #1.",
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color(0xFF90A4AE),
                                    modifier = Modifier.padding(14.dp)
                                )
                            }
                        }
                    }

                    else -> {
                        itemsIndexed(
                            items = topEntries,
                            key = { index, item -> item.id.ifBlank { "rank_${index}_${item.callsign}" } }
                        ) { index, entry ->
                            val isCurrentUser = campaignState.authenticatedUserId.isNotBlank() &&
                                entry.id == campaignState.authenticatedUserId
                            GlobalPilotRankCard(
                                rank = index + 1,
                                entry = entry,
                                isCurrentUser = isCurrentUser,
                                formatter = formatter
                            )
                        }
                    }
                }

                item(key = "theater_header") {
                    Text(
                        text = "FOUR-EMPIRE ENDLESS RECORD",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = AmberWarning,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }

                items(empireBreakdown, key = { it.empire.name }) { progress ->
                    EmpireEndlessRecordCard(
                        progress = progress,
                        formatter = formatter
                    )
                }
            }
        }
    }
}

@Composable
private fun GlobalPilotRankCard(
    rank: Int,
    entry: LeaderboardRecord,
    isCurrentUser: Boolean,
    formatter: NumberFormat
) {
    val rankAccent = when (rank) {
        1 -> MilitaryGold
        2 -> Color(0xFFE2E8F0)
        3 -> Color(0xFFFB923C)
        else -> CyberCyan
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (isCurrentUser) Color(0xFF142436) else Color(0xFF0F1722),
        border = BorderStroke(
            width = if (isCurrentUser || rank == 1) 1.5.dp else 1.dp,
            color = if (isCurrentUser) HealthGreen else rankAccent.copy(alpha = 0.55f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("leaderboard_rank_row_$rank")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .background(rankAccent.copy(alpha = 0.18f), RoundedCornerShape(8.dp))
                        .border(1.dp, rankAccent, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "#$rank",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace,
                        color = rankAccent
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = entry.callsign.ifBlank { "VIPER-7" },
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace,
                            color = Color.White
                        )
                        if (isCurrentUser) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .background(HealthGreen, RoundedCornerShape(4.dp))
                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    text = "YOU",
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Black,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color.Black
                                )
                            }
                        }
                    }
                    Text(
                        text = "ENDLESS ACE PILOT • RANK #$rank",
                        fontSize = 8.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = Color(0xFF90A4AE)
                    )
                }
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = formatter.format(entry.highScore),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    color = rankAccent
                )
                Text(
                    text = "PTS",
                    fontSize = 7.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = Color(0xFF78909C)
                )
            }
        }
    }
}

@Composable
private fun StatTile(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(Color(0xFF0C131D), RoundedCornerShape(8.dp))
            .border(1.dp, Color(0xFF233245), RoundedCornerShape(8.dp))
            .padding(horizontal = 6.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            fontSize = 7.5.sp,
            color = Color(0xFF90A4AE),
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Black,
            color = valueColor,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun EmpireEndlessRecordCard(
    progress: EmpireEndlessProgress,
    formatter: NumberFormat
) {
    val bossName = GameEngine.endlessThemedBossName(progress.empire)
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFF0F1722),
        border = BorderStroke(
            1.2.dp,
            progress.empire.primaryColor.copy(alpha = 0.55f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(11.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = progress.empire.title,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    color = progress.empire.primaryColor
                )
                Text(
                    text = "BEST WAVE ${progress.highestWave.coerceAtLeast(1)} • BOSSES ${progress.bossesDefeated}",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = HealthGreen
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { progress.cycleProgressFraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = progress.empire.primaryColor,
                trackColor = Color(0x22FFFFFF)
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "BOSS: $bossName (${progress.cycleKills}/100)",
                    fontSize = 9.sp,
                    color = Color(0xFF90A4AE),
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "${formatter.format(progress.regularKills)} KILLS",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}
