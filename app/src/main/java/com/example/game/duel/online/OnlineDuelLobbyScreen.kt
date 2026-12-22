package com.example.game.duel.online

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.R
import com.example.game.ads.AdMobBannerBar
import com.example.game.duel.model.DuelStatBalanceMode
import com.example.game.model.EmpireType
import com.example.game.model.PlayerProfile
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ArmorCard
import com.example.ui.theme.CarbonSurface
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.GunmetalBlack
import com.example.ui.theme.HealthGreen
import com.example.ui.theme.MilitaryGold
import com.example.ui.theme.TacticalBorder
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.ThreatRed

/**
 * Dedicated GLOBAL 1v1 PLAYER MATCH experience hosting 4 distinct screen views inside the
 * single isolated `ONLINE_DUEL_LOBBY` route:
 *  1. Global 1v1 Lobby (`OnlineLobbyIdleView`)
 *  2. Matchmaking / Finding Opponent (`OnlineFindingOpponentView`)
 *  3. Waiting for Next Challenger (`OnlineWaitingChallengerView` — winner auto-requeue)
 *  4. Match Found (`OnlineMatchFoundView` — explicit HUMAN PILOT vs AI FALLBACK badge)
 *
 * Countdown, Online 1v1 Battle, and Match Results live in `OnlineDuelPlayScreen`.
 */
@Composable
fun OnlineDuelLobbyScreen(
    profile: PlayerProfile,
    uiState: OnlineDuelUiState,
    onUpdateEndpoint: (String) -> Unit,
    onSelectBalanceMode: (DuelStatBalanceMode) -> Unit,
    onSelectEmpire: (EmpireType) -> Unit,
    onFindMatch: () -> Unit,
    onCancelMatch: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isEndpointValid = remember(uiState.serverEndpoint) {
        OnlineServerConfig.isValidEndpoint(uiState.serverEndpoint, allowCleartextLocal = BuildConfig.DEBUG)
    }

    var showEndpointEditor by remember { mutableStateOf(false) }
    var endpointDraft by remember(uiState.serverEndpoint) { mutableStateOf(uiState.serverEndpoint) }
    var endpointError by remember { mutableStateOf<String?>(null) }

    val handleExitToMenu = {
        if (uiState.phase == OnlineDuelState.SEARCHING ||
            uiState.phase == OnlineDuelState.CONNECTING ||
            uiState.phase == OnlineDuelState.AUTHENTICATING ||
            uiState.waitingForNextChallenger
        ) {
            onCancelMatch()
        }
        onBack()
    }

    BackHandler { handleExitToMenu() }

    LaunchedEffect(uiState.serverEndpoint) {
        if (endpointDraft.isEmpty() && uiState.serverEndpoint.isNotEmpty()) {
            endpointDraft = uiState.serverEndpoint
        }
    }

    val isMatchFoundView = uiState.phase == OnlineDuelState.MATCHED && uiState.opponent != null
    val isWaitingChallengerView = !isMatchFoundView && uiState.waitingForNextChallenger && (
        uiState.phase == OnlineDuelState.SEARCHING ||
            uiState.phase == OnlineDuelState.CONNECTING ||
            uiState.phase == OnlineDuelState.AUTHENTICATING ||
            uiState.phase == OnlineDuelState.DISCONNECTED
        )
    val isFindingOpponentView = !isMatchFoundView && !isWaitingChallengerView && (
        uiState.phase == OnlineDuelState.SEARCHING ||
            uiState.phase == OnlineDuelState.CONNECTING ||
            uiState.phase == OnlineDuelState.AUTHENTICATING
        )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(GunmetalBlack, Color(0xFF0E1726), GunmetalBlack)
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars)
        ) {
            // Persistent Top Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                IconButton(
                    onClick = handleExitToMenu,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("online_lobby_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.online_lobby_back_desc),
                        tint = Color.White
                    )
                }

                Column(modifier = Modifier.weight(1f).padding(horizontal = 6.dp)) {
                    Text(
                        text = stringResource(R.string.online_lobby_title),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace,
                        color = CyberCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.online_lobby_subtitle),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                ConnectionStatusBadge(phase = uiState.phase, rttMs = uiState.rttMs)
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp)
                ) {
                    when {
                        isMatchFoundView -> {
                            OnlineMatchFoundView(
                                profile = profile,
                                uiState = uiState,
                                opponent = uiState.opponent!!
                            )
                        }

                        isWaitingChallengerView -> {
                            OnlineWaitingChallengerView(
                                profile = profile,
                                uiState = uiState,
                                isEndpointValid = isEndpointValid,
                                onFindMatch = onFindMatch,
                                onCancelWaiting = onCancelMatch,
                                onBackToMenu = handleExitToMenu
                            )
                        }

                        isFindingOpponentView -> {
                            OnlineFindingOpponentView(
                                profile = profile,
                                uiState = uiState,
                                onCancelMatch = onCancelMatch
                            )
                        }

                        else -> {
                            OnlineLobbyIdleView(
                                profile = profile,
                                uiState = uiState,
                                isEndpointValid = isEndpointValid,
                                showEndpointEditor = showEndpointEditor,
                                endpointDraft = endpointDraft,
                                endpointError = endpointError,
                                onToggleEndpointEditor = {
                                    endpointDraft = uiState.serverEndpoint
                                    endpointError = null
                                    showEndpointEditor = !showEndpointEditor
                                },
                                onEndpointDraftChange = {
                                    endpointDraft = it
                                    endpointError = null
                                },
                                onSaveEndpoint = {
                                    val candidate = endpointDraft.trim()
                                    if (candidate.isNotEmpty() &&
                                        !OnlineServerConfig.isValidEndpoint(candidate, allowCleartextLocal = BuildConfig.DEBUG)
                                    ) {
                                        endpointError = context.getString(R.string.online_lobby_endpoint_invalid)
                                        return@OnlineLobbyIdleView
                                    }
                                    OnlineServerConfig.saveEndpoint(context, candidate)
                                    onUpdateEndpoint(candidate)
                                    showEndpointEditor = false
                                },
                                onClearEndpoint = {
                                    OnlineServerConfig.saveEndpoint(context, "")
                                    endpointDraft = ""
                                    endpointError = null
                                    onUpdateEndpoint("")
                                },
                                onSelectBalanceMode = onSelectBalanceMode,
                                onSelectEmpire = onSelectEmpire,
                                onFindMatch = onFindMatch
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                }
            }

            AdMobBannerBar()
        }
    }
}

/**
 * View 1: Dedicated Global 1v1 Lobby (endpoint config, hangar aircraft, format, empire, search CTA).
 */
@Composable
private fun OnlineLobbyIdleView(
    profile: PlayerProfile,
    uiState: OnlineDuelUiState,
    isEndpointValid: Boolean,
    showEndpointEditor: Boolean,
    endpointDraft: String,
    endpointError: String?,
    onToggleEndpointEditor: () -> Unit,
    onEndpointDraftChange: (String) -> Unit,
    onSaveEndpoint: () -> Unit,
    onClearEndpoint: () -> Unit,
    onSelectBalanceMode: (DuelStatBalanceMode) -> Unit,
    onSelectEmpire: (EmpireType) -> Unit,
    onFindMatch: () -> Unit
) {
    // Server endpoint status / configuration card
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isEndpointValid) ArmorCard else Color(0x33F59E0B),
        border = BorderStroke(1.dp, if (isEndpointValid) TacticalBorder else AmberWarning),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (isEndpointValid) Icons.Default.Dns else Icons.Default.CloudOff,
                        contentDescription = null,
                        tint = if (isEndpointValid) CyberCyan else AmberWarning,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isEndpointValid) {
                                stringResource(R.string.online_lobby_configure_server)
                            } else {
                                stringResource(R.string.online_lobby_server_unconfigured)
                            },
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace,
                            color = if (isEndpointValid) Color.White else AmberWarning
                        )
                        Text(
                            text = if (isEndpointValid) {
                                uiState.serverEndpoint
                            } else {
                                stringResource(R.string.online_lobby_server_unconfigured_hint)
                            },
                            fontSize = 11.sp,
                            color = TextSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                OutlinedButton(
                    onClick = onToggleEndpointEditor,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("online_configure_endpoint_button")
                ) {
                    Text(
                        text = if (showEndpointEditor) "HIDE" else "SET",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            if (showEndpointEditor) {
                OutlinedTextField(
                    value = endpointDraft,
                    onValueChange = onEndpointDraftChange,
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = stringResource(R.string.online_lobby_endpoint_hint),
                            fontSize = 12.sp,
                            color = TextSecondary
                        )
                    },
                    isError = endpointError != null,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CyberCyan,
                        unfocusedBorderColor = TacticalBorder,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("online_endpoint_input")
                )
                if (endpointError != null) {
                    Text(
                        text = endpointError,
                        fontSize = 11.sp,
                        color = ThreatRed
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onSaveEndpoint,
                        colors = ButtonDefaults.buttonColors(containerColor = CyberCyan),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("online_endpoint_save_button")
                    ) {
                        Text(
                            text = stringResource(R.string.online_lobby_save_endpoint),
                            color = GunmetalBlack,
                            fontWeight = FontWeight.Black
                        )
                    }
                    OutlinedButton(
                        onClick = onClearEndpoint,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("online_endpoint_clear_button")
                    ) {
                        Text(text = stringResource(R.string.online_lobby_clear_endpoint))
                    }
                }
            }
        }
    }

    PilotAircraftCard(profile = profile)

    // Match Format Selector
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = CarbonSurface,
        border = BorderStroke(1.dp, TacticalBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.online_lobby_balance_mode),
                fontSize = 11.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                color = MilitaryGold
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                listOf(
                    DuelStatBalanceMode.STANDARDIZED to "STANDARD",
                    DuelStatBalanceMode.POWER_BRACKET to "BRACKET",
                    DuelStatBalanceMode.HANGAR_SCALED to "HANGAR"
                ).forEach { (mode, label) ->
                    val selected = uiState.selectedBalanceMode == mode
                    Surface(
                        onClick = { onSelectBalanceMode(mode) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) Color(0x3300E5FF) else Color(0x221E293B),
                        border = BorderStroke(1.dp, if (selected) CyberCyan else TacticalBorder),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("online_balance_${mode.name.lowercase()}")
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
                            Text(
                                text = label,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace,
                                color = if (selected) CyberCyan else Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }

    // War Zone Selector (4 Empires)
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = CarbonSurface,
        border = BorderStroke(1.dp, TacticalBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.online_lobby_war_zone),
                fontSize = 11.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                color = MilitaryGold
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                EmpireType.entries.forEach { empire ->
                    val selected = uiState.selectedEmpire == empire
                    Surface(
                        onClick = { onSelectEmpire(empire) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) Color(0x33FFD600) else Color(0x221E293B),
                        border = BorderStroke(1.dp, if (selected) MilitaryGold else TacticalBorder),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("online_empire_${empire.name.lowercase()}")
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 2.dp)) {
                            Text(
                                text = empire.name,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace,
                                color = if (selected) MilitaryGold else Color.White,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }

    StatusNoticeBanner(errorMessage = uiState.errorMessage, statusNotice = uiState.statusNotice)

    Button(
        onClick = onFindMatch,
        enabled = isEndpointValid,
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = CyberCyan,
            disabledContainerColor = Color(0x44334155)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .testTag("online_find_match_button")
    ) {
        Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            tint = if (isEndpointValid) GunmetalBlack else TextSecondary
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.online_lobby_find_match),
            color = if (isEndpointValid) GunmetalBlack else TextSecondary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Black,
            fontFamily = FontFamily.Monospace
        )
    }
}

/**
 * View 2: Dedicated Matchmaking / Finding Opponent screen.
 */
@Composable
private fun OnlineFindingOpponentView(
    profile: PlayerProfile,
    uiState: OnlineDuelUiState,
    onCancelMatch: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color(0x2600E5FF),
        border = BorderStroke(1.5.dp, CyberCyan),
        modifier = Modifier.fillMaxWidth().testTag("online_searching_card")
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.padding(24.dp)
        ) {
            CircularProgressIndicator(
                color = CyberCyan,
                strokeWidth = 4.dp,
                modifier = Modifier.size(56.dp)
            )
            Text(
                text = when (uiState.phase) {
                    OnlineDuelState.CONNECTING -> stringResource(R.string.online_status_connecting)
                    OnlineDuelState.AUTHENTICATING -> stringResource(R.string.online_status_authenticating)
                    else -> stringResource(R.string.online_lobby_searching)
                },
                fontSize = 16.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                color = CyberCyan,
                textAlign = TextAlign.Center
            )
            if (uiState.phase == OnlineDuelState.SEARCHING) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0x660D1B2A),
                    border = BorderStroke(1.dp, TacticalBorder)
                ) {
                    Text(
                        text = "Queue #${uiState.queuePosition}  •  ${uiState.queueElapsedSec}s  •  AI Fallback at ${uiState.aiFallbackAfterSec}s",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
            Text(
                text = "Searching worldwide pilots for your ${uiState.selectedBalanceMode.name.replace('_', ' ')} duel in ${uiState.selectedEmpire.name}.",
                fontSize = 12.sp,
                color = TextSecondary,
                textAlign = TextAlign.Center
            )
        }
    }

    PilotAircraftCard(profile = profile)

    MatchSetupSummaryRow(
        balanceMode = uiState.selectedBalanceMode,
        empire = uiState.selectedEmpire
    )

    StatusNoticeBanner(errorMessage = uiState.errorMessage, statusNotice = uiState.statusNotice)

    OutlinedButton(
        onClick = onCancelMatch,
        border = BorderStroke(1.5.dp, ThreatRed),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .testTag("online_cancel_search_button")
    ) {
        Icon(Icons.Default.Close, contentDescription = null, tint = ThreatRed)
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.online_lobby_cancel_search),
            color = ThreatRed,
            fontSize = 14.sp,
            fontWeight = FontWeight.Black,
            fontFamily = FontFamily.Monospace
        )
    }
}

/**
 * View 3: Dedicated Waiting for Next Challenger screen for Match Winners.
 * Winners automatically remain queued and are notified when a new opponent matches (no ad).
 */
@Composable
private fun OnlineWaitingChallengerView(
    profile: PlayerProfile,
    uiState: OnlineDuelUiState,
    isEndpointValid: Boolean,
    onFindMatch: () -> Unit,
    onCancelWaiting: () -> Unit,
    onBackToMenu: () -> Unit
) {
    val isActivelyQueued = uiState.phase == OnlineDuelState.SEARCHING ||
        uiState.phase == OnlineDuelState.CONNECTING ||
        uiState.phase == OnlineDuelState.AUTHENTICATING

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color(0x2822C55E),
        border = BorderStroke(1.8.dp, HealthGreen),
        modifier = Modifier.fillMaxWidth().testTag("online_winner_waiting_banner")
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(24.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = Color(0x3322C55E),
                border = BorderStroke(1.5.dp, HealthGreen),
                modifier = Modifier.size(64.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.EmojiEvents,
                        contentDescription = stringResource(R.string.online_lobby_waiting_challenger),
                        tint = HealthGreen,
                        modifier = Modifier.size(34.dp)
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = HealthGreen, modifier = Modifier.size(16.dp))
                Text(
                    text = stringResource(R.string.online_lobby_waiting_challenger),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    color = HealthGreen,
                    textAlign = TextAlign.Center
                )
            }

            Text(
                text = stringResource(R.string.online_lobby_waiting_subtitle),
                fontSize = 12.sp,
                color = Color.White,
                textAlign = TextAlign.Center
            )

            Text(
                text = stringResource(R.string.online_outcome_winner_note),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = Color(0xFFBBF7D0),
                textAlign = TextAlign.Center
            )

            if (isActivelyQueued) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(top = 4.dp)
                ) {
                    CircularProgressIndicator(
                        color = HealthGreen,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = when (uiState.phase) {
                            OnlineDuelState.CONNECTING -> stringResource(R.string.online_status_connecting)
                            OnlineDuelState.AUTHENTICATING -> stringResource(R.string.online_status_authenticating)
                            else -> "AUTO-MATCHING • Queue #${uiState.queuePosition} • ${uiState.queueElapsedSec}s"
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = HealthGreen
                    )
                }
            }
        }
    }

    PilotAircraftCard(profile = profile)

    MatchSetupSummaryRow(
        balanceMode = uiState.selectedBalanceMode,
        empire = uiState.selectedEmpire
    )

    StatusNoticeBanner(errorMessage = uiState.errorMessage, statusNotice = null)

    if (isActivelyQueued) {
        OutlinedButton(
            onClick = onCancelWaiting,
            border = BorderStroke(1.5.dp, ThreatRed),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 54.dp)
                .testTag("online_cancel_search_button")
        ) {
            Icon(Icons.Default.Close, contentDescription = null, tint = ThreatRed)
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.online_lobby_cancel_waiting),
                color = ThreatRed,
                fontSize = 14.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace
            )
        }
    } else {
        Button(
            onClick = onFindMatch,
            enabled = isEndpointValid,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = CyberCyan,
                disabledContainerColor = Color(0x44334155)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 54.dp)
                .testTag("online_find_match_button")
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = if (isEndpointValid) GunmetalBlack else TextSecondary
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.online_lobby_find_next),
                color = if (isEndpointValid) GunmetalBlack else TextSecondary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace
            )
        }
    }

    OutlinedButton(
        onClick = onBackToMenu,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag("online_waiting_menu_button")
    ) {
        Text(
            text = stringResource(R.string.online_outcome_menu),
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
    }
}

/**
 * View 4: Dedicated Match Found screen showing local aircraft vs verified opponent badge
 * before the synchronized 5-second countdown screen starts.
 */
@Composable
private fun OnlineMatchFoundView(
    profile: PlayerProfile,
    uiState: OnlineDuelUiState,
    opponent: OnlineOpponentSummary
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0x2B22C55E),
        border = BorderStroke(1.8.dp, HealthGreen),
        modifier = Modifier.fillMaxWidth().testTag("online_match_found_screen")
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(18.dp)
        ) {
            Text(
                text = stringResource(R.string.online_lobby_matched),
                fontSize = 15.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                color = HealthGreen,
                textAlign = TextAlign.Center
            )
            Text(
                text = "WAR ZONE: ${uiState.selectedEmpire.name}  •  ${uiState.selectedBalanceMode.name.replace('_', ' ')}",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = MilitaryGold,
                textAlign = TextAlign.Center
            )
        }
    }

    PilotAircraftCard(profile = profile)

    Text(
        text = "VS",
        fontSize = 18.sp,
        fontWeight = FontWeight.Black,
        fontFamily = FontFamily.Monospace,
        color = MilitaryGold,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth()
    )

    OpponentIdentityCard(opponent = opponent)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0x3300E5FF),
        border = BorderStroke(1.2.dp, CyberCyan),
        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(14.dp)
        ) {
            CircularProgressIndicator(
                color = CyberCyan,
                strokeWidth = 3.dp,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.online_lobby_waiting_ready),
                color = CyberCyan,
                fontSize = 13.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
private fun PilotAircraftCard(profile: PlayerProfile) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = ArmorCard,
        border = BorderStroke(1.dp, TacticalBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = Color(0x3300E5FF),
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Flight, contentDescription = null, tint = CyberCyan)
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "YOUR AIRCRAFT • ${profile.callsign.uppercase()}",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = TextSecondary
                )
                Text(
                    text = profile.selectedHelicopterClass.title.uppercase(),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    color = Color.White
                )
            }
        }
    }
}

@Composable
private fun MatchSetupSummaryRow(
    balanceMode: DuelStatBalanceMode,
    empire: EmpireType
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = CarbonSurface,
            border = BorderStroke(1.dp, TacticalBorder),
            modifier = Modifier.weight(1f)
        ) {
            Column(modifier = Modifier.padding(10.dp)) {
                Text(
                    text = stringResource(R.string.online_lobby_balance_mode),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = TextSecondary
                )
                Text(
                    text = balanceMode.name.replace('_', ' '),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    color = CyberCyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = CarbonSurface,
            border = BorderStroke(1.dp, TacticalBorder),
            modifier = Modifier.weight(1f)
        ) {
            Column(modifier = Modifier.padding(10.dp)) {
                Text(
                    text = stringResource(R.string.online_lobby_war_zone),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = TextSecondary
                )
                Text(
                    text = empire.name,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    color = MilitaryGold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun StatusNoticeBanner(
    errorMessage: String?,
    statusNotice: String?
) {
    val bannerMessage = errorMessage ?: statusNotice
    if (bannerMessage.isNullOrBlank()) return
    val isError = errorMessage != null
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isError) Color(0x33EF4444) else Color(0x2200E5FF),
        border = BorderStroke(1.dp, if (isError) ThreatRed else CyberCyan),
        modifier = Modifier.fillMaxWidth().testTag("online_status_banner")
    ) {
        Text(
            text = bannerMessage,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = Color.White,
            modifier = Modifier.padding(12.dp)
        )
    }
}

@Composable
private fun OpponentIdentityCard(opponent: OnlineOpponentSummary) {
    val isAi = opponent.isAiOpponent
    val accent = if (isAi) AmberWarning else HealthGreen
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isAi) Color(0x28F59E0B) else Color(0x2822C55E),
        border = BorderStroke(1.5.dp, accent),
        modifier = Modifier.fillMaxWidth().testTag("online_opponent_card")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Icon(
                imageVector = if (isAi) Icons.Default.SmartToy else Icons.Default.Public,
                contentDescription = if (isAi) "AI fallback opponent" else "Human opponent",
                tint = accent,
                modifier = Modifier.size(32.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = accent,
                        modifier = Modifier.testTag(if (isAi) "online_ai_fallback_badge" else "online_human_badge")
                    ) {
                        Text(
                            text = if (isAi) {
                                val diff = opponent.aiDifficulty?.title ?: "VETERAN"
                                "${stringResource(R.string.online_lobby_opponent_ai_badge)} • $diff"
                            } else {
                                stringResource(R.string.online_lobby_opponent_human_badge)
                            },
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace,
                            color = GunmetalBlack,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = opponent.displayName.uppercase(),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${opponent.loadout.helicopterClass.title} • ${opponent.loadout.empire.name}",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = TextSecondary
                )
            }
        }
    }
}

@Composable
private fun ConnectionStatusBadge(phase: OnlineDuelState, rttMs: Long?) {
    val (label, color) = when (phase) {
        OnlineDuelState.DISCONNECTED -> stringResource(R.string.online_status_disconnected) to TextSecondary
        OnlineDuelState.CONNECTING -> stringResource(R.string.online_status_connecting) to AmberWarning
        OnlineDuelState.AUTHENTICATING -> stringResource(R.string.online_status_authenticating) to AmberWarning
        OnlineDuelState.SEARCHING -> stringResource(R.string.online_status_searching) to CyberCyan
        OnlineDuelState.MATCHED -> stringResource(R.string.online_status_matched) to HealthGreen
        OnlineDuelState.COUNTDOWN -> stringResource(R.string.online_status_countdown) to MilitaryGold
        OnlineDuelState.ACTIVE -> stringResource(R.string.online_status_active) to HealthGreen
        OnlineDuelState.RECONNECTING -> stringResource(R.string.online_status_reconnecting) to AmberWarning
        OnlineDuelState.FINISHED -> stringResource(R.string.online_status_finished) to CyberCyan
        OnlineDuelState.ERROR -> stringResource(R.string.online_status_error) to ThreatRed
    }
    val text = if (rttMs != null && phase != OnlineDuelState.DISCONNECTED && phase != OnlineDuelState.ERROR) {
        "$label • ${rttMs}ms"
    } else {
        label
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color(0xCC0D1B2A),
        border = BorderStroke(1.dp, color),
        modifier = Modifier.testTag("online_connection_badge")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(color, CircleShape)
            )
            Text(
                text = text,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = color,
                maxLines = 1
            )
        }
    }
}
