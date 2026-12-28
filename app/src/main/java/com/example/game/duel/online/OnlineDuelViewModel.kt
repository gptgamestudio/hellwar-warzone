package com.example.game.duel.online

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.game.duel.model.DuelMatchStatus
import com.example.game.duel.model.DuelStatBalanceMode
import com.example.game.duel.model.DuelWinReason
import com.example.game.duel.model.PilotSlot
import com.example.game.engine.Vector3D
import com.example.game.model.EmpireType
import com.example.game.model.HelicopterClass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.exp

enum class OnlineDuelState {
    DISCONNECTED,
    CONNECTING,
    AUTHENTICATING,
    SEARCHING,
    MATCHED,
    COUNTDOWN,
    ACTIVE,
    RECONNECTING,
    FINISHED,
    ERROR
}

enum class OnlineOutcomeVerdict {
    NONE,
    WIN,
    LOSS,
    DRAW
}

data class OnlineMatchResultState(
    val matchId: String,
    val verdict: OnlineOutcomeVerdict,
    val reason: DuelWinReason,
    val isAiOpponent: Boolean,
    val winnerSlot: PilotSlot?,
    val isDraw: Boolean,
    val shouldShowLoserAd: Boolean,
    val aiStageNumber: Int = 1,
    val aiStageCleared: Boolean = false
)

data class OnlineDuelUiState(
    val phase: OnlineDuelState = OnlineDuelState.DISCONNECTED,
    val serverEndpoint: String = "",
    val authenticatedUid: String? = null,
    val displayName: String? = null,
    val selectedEmpire: EmpireType = EmpireType.DRAGON,
    val selectedBalanceMode: DuelStatBalanceMode = DuelStatBalanceMode.STANDARDIZED,
    val selectedHelicopterClass: HelicopterClass = HelicopterClass.SCOUT,
    val selectedAiEnemyClass: HelicopterClass = HelicopterClass.STEALTH,
    val selectedAiDifficulty: com.example.game.duel.ai.DuelAiDifficulty = com.example.game.duel.ai.DuelAiDifficulty.VETERAN,
    val queuePosition: Int = 0,
    val queueElapsedSec: Int = 0,
    val aiFallbackAfterSec: Int = 25,
    val matchId: String? = null,
    val localSlot: PilotSlot = PilotSlot.PLAYER_1,
    val opponent: OnlineOpponentSummary? = null,
    val isAiOpponent: Boolean = false,
    val enforceAiStandoff: Boolean = false,
    val aiMinSeparationDistance: Float = 108f,
    val countdownRemainingSec: Float = 0f,
    val matchDurationSec: Float = 180f,
    val opponentDisconnectedGraceSec: Int? = null,
    val rttMs: Long? = null,
    val latestSnapshot: OnlineServerMessage.StateSnapshot? = null,
    val matchResult: OnlineMatchResultState? = null,
    val errorMessage: String? = null,
    val waitingForNextChallenger: Boolean = false,
    val isReconnectAttempt: Boolean = false,
    val reconnectAttemptCount: Int = 0,
    val statusNotice: String? = null,
    val lastSnapshotReceivedMs: Long = 0L,
    val onlineAiStage: Int = 1,
    val onlineAiDefeatedInStage: Int = 0
)

/**
 * Pure visual interpolation state between server-authoritative position snapshots.
 * Never alters authoritative health, shield, armor, hits, cooldowns, timer, or match outcome.
 */
class OnlineVisualInterpolator {
    private var prevP1: Vector3D? = null
    private var prevP2: Vector3D? = null
    private var targetP1: Vector3D? = null
    private var targetP2: Vector3D? = null

    fun onServerSnapshot(snap: OnlineServerMessage.StateSnapshot) {
        val nextP1 = Vector3D(snap.player1.x, snap.player1.y, snap.player1.z)
        val nextP2 = Vector3D(snap.player2.x, snap.player2.y, snap.player2.z)
        if (prevP1 == null) prevP1 = nextP1.copy()
        if (prevP2 == null) prevP2 = nextP2.copy()
        targetP1 = nextP1
        targetP2 = nextP2
    }

    fun stepVisual(deltaSec: Float): Pair<Vector3D?, Vector3D?> {
        val tp1 = targetP1
        val tp2 = targetP2
        if (tp1 == null || tp2 == null) return null to null
        val alpha = (1f - exp(-18f * deltaSec.coerceIn(0.001f, 0.08f))).coerceIn(0f, 1f)
        val p1 = prevP1 ?: tp1.copy()
        val p2 = prevP2 ?: tp2.copy()

        // Snap on large discontinuities (e.g. reconnect after packet gap)
        val dx1 = tp1.x - p1.x
        val dy1 = tp1.y - p1.y
        if (dx1 * dx1 + dy1 * dy1 > 120f * 120f) {
            p1.x = tp1.x; p1.y = tp1.y; p1.z = tp1.z
        } else {
            p1.x += dx1 * alpha
            p1.y += dy1 * alpha
            p1.z += (tp1.z - p1.z) * alpha
        }

        val dx2 = tp2.x - p2.x
        val dy2 = tp2.y - p2.y
        if (dx2 * dx2 + dy2 * dy2 > 120f * 120f) {
            p2.x = tp2.x; p2.y = tp2.y; p2.z = tp2.z
        } else {
            p2.x += dx2 * alpha
            p2.y += dy2 * alpha
            p2.z += (tp2.z - p2.z) * alpha
        }

        prevP1 = p1
        prevP2 = p2
        return p1.copy() to p2.copy()
    }

    fun reset() {
        prevP1 = null
        prevP2 = null
        targetP1 = null
        targetP2 = null
    }
}

class OnlineDuelViewModel(
    private val transport: OnlineTransport = OnlineWebSocketClient(),
    private val tokenProvider: suspend (forceRefresh: Boolean) -> String? = { null },
    private val allowCleartextLocal: Boolean = true,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val reconnectDelaysMs: List<Long> = listOf(1_000L, 2_000L, 3_500L, 5_000L, 6_000L),
    private val externalScope: CoroutineScope? = null
) : ViewModel() {

    private val workScope: CoroutineScope = externalScope ?: CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _uiState = MutableStateFlow(OnlineDuelUiState())
    val uiState: StateFlow<OnlineDuelUiState> = _uiState.asStateFlow()

    val visualInterpolator = OnlineVisualInterpolator()

    private var eventCollectorJob: Job? = null
    private var queueTimerJob: Job? = null
    private var reconnectJob: Job? = null
    private var authJob: Job? = null

    private var pendingQueueAfterAuth = false
    private var userRequestedDisconnect = false
    private var handledResultMatchIds = mutableSetOf<String>()
    private var consumedAdMatchIds = mutableSetOf<String>()
    private var lastAcceptedSnapshotTick = -1L
    private var lastInputSentMs = 0L
    private var clientTickCounter = 0L
    private var lastSentPrimary = false
    private var lastSentMoveX = 0f
    private var lastSentMoveY = 0f
    private var currentTokenProvider: suspend (Boolean) -> String? = tokenProvider

    init {
        eventCollectorJob = workScope.launch {
            transport.events.collect { event ->
                handleSocketEvent(event)
            }
        }
    }

    fun configureSession(
        serverEndpoint: String,
        helicopterClass: HelicopterClass,
        empire: EmpireType,
        balanceMode: DuelStatBalanceMode,
        tokenFetcher: suspend (forceRefresh: Boolean) -> String?
    ) {
        currentTokenProvider = tokenFetcher
        _uiState.update { state ->
            state.copy(
                serverEndpoint = serverEndpoint.trim(),
                selectedHelicopterClass = helicopterClass,
                selectedEmpire = empire,
                selectedBalanceMode = balanceMode
            )
        }
    }

    fun updateServerEndpoint(rawUrl: String) {
        _uiState.update {
            it.copy(
                serverEndpoint = rawUrl.trim(),
                errorMessage = if (it.phase == OnlineDuelState.ERROR) null else it.errorMessage,
                phase = if (it.phase == OnlineDuelState.ERROR) OnlineDuelState.DISCONNECTED else it.phase
            )
        }
    }

    fun updateSelection(
        helicopterClass: HelicopterClass = _uiState.value.selectedHelicopterClass,
        empire: EmpireType = _uiState.value.selectedEmpire,
        balanceMode: DuelStatBalanceMode = _uiState.value.selectedBalanceMode
    ) {
        val currentPhase = _uiState.value.phase
        if (currentPhase == OnlineDuelState.SEARCHING ||
            currentPhase == OnlineDuelState.MATCHED ||
            currentPhase == OnlineDuelState.COUNTDOWN ||
            currentPhase == OnlineDuelState.ACTIVE
        ) {
            return
        }
        _uiState.update {
            it.copy(
                selectedHelicopterClass = helicopterClass,
                selectedEmpire = empire,
                selectedBalanceMode = balanceMode
            )
        }
    }

    fun updateAiChallenger(
        enemyClass: HelicopterClass = _uiState.value.selectedAiEnemyClass,
        difficulty: com.example.game.duel.ai.DuelAiDifficulty = _uiState.value.selectedAiDifficulty
    ) {
        _uiState.update {
            it.copy(
                selectedAiEnemyClass = enemyClass,
                selectedAiDifficulty = difficulty
            )
        }
    }

    /**
     * Entry point for starting matchmaking. Guards against duplicate queue joins and active matches.
     */
    fun findMatch() {
        val state = _uiState.value
        when (state.phase) {
            OnlineDuelState.CONNECTING,
            OnlineDuelState.AUTHENTICATING,
            OnlineDuelState.SEARCHING,
            OnlineDuelState.MATCHED,
            OnlineDuelState.COUNTDOWN,
            OnlineDuelState.ACTIVE,
            OnlineDuelState.RECONNECTING -> return
            OnlineDuelState.DISCONNECTED,
            OnlineDuelState.FINISHED,
            OnlineDuelState.ERROR -> Unit
        }

        val endpoint = state.serverEndpoint.trim()
        if (!OnlineServerConfig.isValidEndpoint(endpoint, allowCleartextLocal = allowCleartextLocal)) {
            _uiState.update {
                it.copy(
                    phase = OnlineDuelState.ERROR,
                    errorMessage = "Configure a valid wss:// server endpoint before searching."
                )
            }
            return
        }

        userRequestedDisconnect = false
        reconnectJob?.cancel()
        pendingQueueAfterAuth = true
        visualInterpolator.reset()
        lastAcceptedSnapshotTick = -1L

        _uiState.update {
            it.copy(
                errorMessage = null,
                statusNotice = null,
                matchResult = null,
                waitingForNextChallenger = false,
                opponent = null,
                matchId = null,
                latestSnapshot = null,
                opponentDisconnectedGraceSec = null,
                queueElapsedSec = 0,
                isReconnectAttempt = false,
                reconnectAttemptCount = 0
            )
        }

        if (transport.isConnected.value && !state.authenticatedUid.isNullOrBlank()) {
            sendQueueJoin()
        } else {
            _uiState.update { it.copy(phase = OnlineDuelState.CONNECTING) }
            transport.connect(endpoint)
        }
    }

    fun cancelMatchmaking() {
        val state = _uiState.value
        pendingQueueAfterAuth = false
        stopQueueTimer()
        if (state.phase == OnlineDuelState.SEARCHING && transport.isConnected.value) {
            transport.sendText(OnlineProtocol.encodeQueueCancel())
        }
        if (state.phase == OnlineDuelState.SEARCHING ||
            state.phase == OnlineDuelState.CONNECTING ||
            state.phase == OnlineDuelState.AUTHENTICATING ||
            state.waitingForNextChallenger
        ) {
            if (state.phase != OnlineDuelState.SEARCHING) {
                userRequestedDisconnect = true
                transport.disconnect(1000, "Cancelled matchmaking")
            }
            _uiState.update {
                it.copy(
                    phase = OnlineDuelState.DISCONNECTED,
                    queuePosition = 0,
                    queueElapsedSec = 0,
                    waitingForNextChallenger = false,
                    statusNotice = null
                )
            }
        }
    }

    /**
     * Throttles continuous joystick/MG state to ~25 Hz while sending immediate edge packets
     * whenever one-shot weapon triggers (rocket, missile, flare) or primary-fire transitions happen.
     */
    fun sendGameplayInput(
        moveX: Float,
        moveY: Float,
        firePrimary: Boolean,
        fireRocket: Boolean,
        fireMissile: Boolean,
        deployFlare: Boolean
    ): Boolean {
        val state = _uiState.value
        val matchId = state.matchId ?: return false
        if (state.phase != OnlineDuelState.ACTIVE) return false

        val hasOneShot = fireRocket || fireMissile || deployFlare
        val fireEdgeChanged = firePrimary != lastSentPrimary
        val nowMs = clockMs()
        val moveChanged = kotlin.math.abs(moveX - lastSentMoveX) > 0.015f ||
            kotlin.math.abs(moveY - lastSentMoveY) > 0.015f
        val stoppedNow = (moveX == 0f && moveY == 0f) && (lastSentMoveX != 0f || lastSentMoveY != 0f)

        val minIntervalMs = if (moveChanged || firePrimary) 16L else 80L // ~60 Hz active, 12.5 Hz idle
        if (!hasOneShot && !fireEdgeChanged && !stoppedNow && (nowMs - lastInputSentMs) < minIntervalMs) {
            return false
        }

        lastInputSentMs = nowMs
        lastSentPrimary = firePrimary
        lastSentMoveX = moveX
        lastSentMoveY = moveY
        clientTickCounter++

        val seq = transport.nextInputSequence()
        val payload = OnlineProtocol.encodePlayerInput(
            matchId = matchId,
            sequence = seq,
            input = OnlinePlayerInput(
                moveX = moveX,
                moveY = moveY,
                firePrimary = firePrimary,
                fireRocket = fireRocket,
                fireMissile = fireMissile,
                deployFlare = deployFlare,
                clientTick = clientTickCounter
            )
        )
        return transport.sendText(payload)
    }

    /**
     * Marks the post-match loser interstitial ad consumed for this matchId so it can never repeat.
     */
    fun markLoserAdConsumed(matchId: String): Boolean {
        if (!consumedAdMatchIds.add(matchId)) return false
        _uiState.update { state ->
            val mr = state.matchResult
            if (mr != null && mr.matchId == matchId) {
                state.copy(matchResult = mr.copy(shouldShowLoserAd = false))
            } else {
                state
            }
        }
        return true
    }

    /**
     * Returns from finished match back to the Global 1v1 lobby.
     * - Winners stay in the dedicated GLOBAL 1v1 lobby in Waiting-for-Challenger mode
     *   and automatically re-join the matchmaking queue to be notified of the next opponent (no ad).
     * - Losers return disconnected/idle ready to immediately search for another opponent.
     */
    fun returnToLobbyFromFinished(
        autoWaitForWinner: Boolean = true,
        autoQueueForLoser: Boolean = false
    ) {
        val state = _uiState.value
        val wasWinner = state.matchResult?.verdict == OnlineOutcomeVerdict.WIN
        visualInterpolator.reset()
        lastAcceptedSnapshotTick = -1L
        transport.resetInputSequence()

        val shouldAutoWait = ((wasWinner && autoWaitForWinner) || (!wasWinner && autoQueueForLoser)) &&
            OnlineServerConfig.isValidEndpoint(state.serverEndpoint, allowCleartextLocal = allowCleartextLocal)

        _uiState.update {
            it.copy(
                phase = OnlineDuelState.DISCONNECTED,
                matchId = null,
                opponent = null,
                latestSnapshot = null,
                opponentDisconnectedGraceSec = null,
                countdownRemainingSec = 0f,
                waitingForNextChallenger = wasWinner || shouldAutoWait,
                statusNotice = if (wasWinner || shouldAutoWait) "Waiting for next challenger…" else null,
                errorMessage = null
            )
        }

        if (shouldAutoWait) {
            userRequestedDisconnect = false
            pendingQueueAfterAuth = true
            if (transport.isConnected.value && !state.authenticatedUid.isNullOrBlank()) {
                sendQueueJoin()
                _uiState.update { it.copy(waitingForNextChallenger = true) }
            } else {
                _uiState.update { it.copy(phase = OnlineDuelState.CONNECTING, waitingForNextChallenger = true) }
                transport.connect(state.serverEndpoint)
            }
        }
    }

    fun leaveActiveMatchAndDisconnect() {
        userRequestedDisconnect = true
        pendingQueueAfterAuth = false
        stopQueueTimer()
        reconnectJob?.cancel()
        authJob?.cancel()
        transport.disconnect(1000, "Player left match")
        visualInterpolator.reset()
        lastAcceptedSnapshotTick = -1L
        transport.resetInputSequence()
        _uiState.update {
            it.copy(
                phase = OnlineDuelState.DISCONNECTED,
                matchId = null,
                opponent = null,
                latestSnapshot = null,
                opponentDisconnectedGraceSec = null,
                countdownRemainingSec = 0f,
                isReconnectAttempt = false,
                reconnectAttemptCount = 0,
                statusNotice = null
            )
        }
    }

    fun onAppPaused() {
        // Send neutral input when app goes to background during live combat.
        if (_uiState.value.phase == OnlineDuelState.ACTIVE) {
            sendGameplayInput(0f, 0f, firePrimary = false, fireRocket = false, fireMissile = false, deployFlare = false)
        }
    }

    fun onAppResumed() {
        val state = _uiState.value
        if (!userRequestedDisconnect &&
            state.phase == OnlineDuelState.RECONNECTING &&
            !transport.isConnected.value
        ) {
            attemptReconnectIfNeeded()
        }
    }

    fun disposeResources() {
        userRequestedDisconnect = true
        eventCollectorJob?.cancel()
        queueTimerJob?.cancel()
        reconnectJob?.cancel()
        authJob?.cancel()
        transport.shutdown()
    }

    override fun onCleared() {
        disposeResources()
        super.onCleared()
    }

    private fun handleSocketEvent(event: OnlineSocketEvent) {
        when (event) {
            OnlineSocketEvent.SocketOpened -> onSocketOpened()
            is OnlineSocketEvent.Message -> handleServerMessage(event.payload)
            is OnlineSocketEvent.InvalidMessage -> {
                // Drop invalid/malformed frames safely without crashing or mutating match state.
            }
            is OnlineSocketEvent.SocketClosed -> onSocketDropped("Connection closed (${event.code}).")
            is OnlineSocketEvent.SocketFailed -> onSocketDropped(event.errorSummary)
            is OnlineSocketEvent.RttMeasured -> _uiState.update { it.copy(rttMs = event.rttMs) }
        }
    }

    private fun onSocketOpened() {
        val reconnectMatchId = _uiState.value.matchId?.takeIf {
            _uiState.value.phase == OnlineDuelState.RECONNECTING
        }
        _uiState.update {
            it.copy(
                phase = OnlineDuelState.AUTHENTICATING,
                errorMessage = null
            )
        }
        authJob?.cancel()
        authJob = workScope.launch {
            val token = try {
                currentTokenProvider(reconnectMatchId != null)
            } catch (_: Throwable) {
                null
            }
            if (token.isNullOrBlank()) {
                userRequestedDisconnect = true
                transport.disconnect(1000, "Missing auth token")
                _uiState.update {
                    it.copy(
                        phase = OnlineDuelState.ERROR,
                        errorMessage = "Sign-in token unavailable. Please reconnect Google Sign-In."
                    )
                }
                return@launch
            }
            transport.sendText(OnlineProtocol.encodeAuth(token, reconnectMatchId))
        }
    }

    private fun onSocketDropped(reason: String) {
        stopQueueTimer()
        val state = _uiState.value
        val wasInLiveMatch = state.matchId != null && (
            state.phase == OnlineDuelState.MATCHED ||
                state.phase == OnlineDuelState.COUNTDOWN ||
                state.phase == OnlineDuelState.ACTIVE ||
                state.phase == OnlineDuelState.RECONNECTING
            )

        if (userRequestedDisconnect) {
            return
        }

        if (wasInLiveMatch) {
            _uiState.update {
                it.copy(
                    phase = OnlineDuelState.RECONNECTING,
                    isReconnectAttempt = true,
                    statusNotice = "Connection interrupted — reconnecting…"
                )
            }
            attemptReconnectIfNeeded()
        } else if (state.phase != OnlineDuelState.FINISHED) {
            pendingQueueAfterAuth = false
            _uiState.update {
                it.copy(
                    phase = OnlineDuelState.ERROR,
                    errorMessage = reason,
                    queuePosition = 0,
                    queueElapsedSec = 0
                )
            }
        }
    }

    private fun attemptReconnectIfNeeded() {
        val state = _uiState.value
        val endpoint = state.serverEndpoint
        if (userRequestedDisconnect || state.matchId.isNullOrBlank()) return
        if (!OnlineServerConfig.isValidEndpoint(endpoint, allowCleartextLocal = allowCleartextLocal)) return
        if (reconnectJob?.isActive == true) return

        val attemptIdx = state.reconnectAttemptCount
        if (attemptIdx >= reconnectDelaysMs.size) {
            _uiState.update {
                it.copy(
                    phase = OnlineDuelState.ERROR,
                    isReconnectAttempt = false,
                    errorMessage = "Reconnect window expired. Returning to lobby."
                )
            }
            return
        }

        val delayMs = reconnectDelaysMs[attemptIdx]
        reconnectJob = workScope.launch {
            delay(delayMs)
            if (userRequestedDisconnect || transport.isConnected.value) return@launch
            _uiState.update { it.copy(reconnectAttemptCount = attemptIdx + 1) }
            transport.connect(endpoint)
        }
    }

    private fun sendQueueJoin() {
        val state = _uiState.value
        val loadout = OnlinePilotLoadout(
            helicopterClass = state.selectedHelicopterClass,
            empire = state.selectedEmpire,
            balanceMode = state.selectedBalanceMode
        )
        val sent = transport.sendText(OnlineProtocol.encodeQueueJoin(loadout))
        if (sent) {
            pendingQueueAfterAuth = false
            _uiState.update {
                it.copy(
                    phase = OnlineDuelState.SEARCHING,
                    queueElapsedSec = 0,
                    errorMessage = null
                )
            }
            startQueueTimer()
        } else {
            _uiState.update {
                it.copy(
                    phase = OnlineDuelState.ERROR,
                    errorMessage = "Unable to send matchmaking request."
                )
            }
        }
    }

    private fun handleServerMessage(msg: OnlineServerMessage) {
        when (msg) {
            is OnlineServerMessage.AuthSuccess -> {
                reconnectJob?.cancel()
                val wasReconnectAttempt = _uiState.value.isReconnectAttempt ||
                    _uiState.value.phase == OnlineDuelState.RECONNECTING
                _uiState.update {
                    it.copy(
                        authenticatedUid = msg.uid,
                        displayName = msg.displayName,
                        reconnectAttemptCount = 0,
                        isReconnectAttempt = false,
                        errorMessage = null
                    )
                }
                if (msg.reconnectedMatchId != null) {
                    _uiState.update {
                        it.copy(
                            matchId = msg.reconnectedMatchId,
                            statusNotice = "Reconnected to live match."
                        )
                    }
                } else if (pendingQueueAfterAuth) {
                    sendQueueJoin()
                } else if (wasReconnectAttempt) {
                    _uiState.update {
                        it.copy(
                            phase = OnlineDuelState.ERROR,
                            matchId = null,
                            isReconnectAttempt = false,
                            statusNotice = null,
                            errorMessage = "Match ended while reconnecting. Return to lobby to queue again."
                        )
                    }
                }
            }

            is OnlineServerMessage.AuthFailed -> {
                pendingQueueAfterAuth = false
                userRequestedDisconnect = true
                transport.disconnect(1000, "Auth rejected")
                _uiState.update {
                    it.copy(
                        phase = OnlineDuelState.ERROR,
                        errorMessage = "Authentication failed: ${msg.reason}"
                    )
                }
            }

            is OnlineServerMessage.QueueJoined -> {
                _uiState.update {
                    it.copy(
                        phase = OnlineDuelState.SEARCHING,
                        queuePosition = msg.queuePosition,
                        aiFallbackAfterSec = msg.aiFallbackAfterSec
                    )
                }
            }

            is OnlineServerMessage.MatchFound -> {
                stopQueueTimer()
                lastAcceptedSnapshotTick = -1L
                transport.resetInputSequence()
                visualInterpolator.reset()
                _uiState.update {
                    it.copy(
                        phase = OnlineDuelState.MATCHED,
                        matchId = msg.matchId,
                        matchResult = null,
                        opponent = msg.opponent,
                        isAiOpponent = msg.isAiOpponent,
                        waitingForNextChallenger = false,
                        opponentDisconnectedGraceSec = null,
                        errorMessage = null,
                        statusNotice = if (msg.isAiOpponent) {
                            "AI Fallback opponent assigned (${msg.opponent.aiDifficulty?.title ?: "VETERAN"})."
                        } else {
                            "Challenger found!"
                        }
                    )
                }
                // Automatically acknowledge ready once match metadata is validated.
                transport.sendText(OnlineProtocol.encodePlayerReady(msg.matchId, true))
            }

            is OnlineServerMessage.MatchAssigned -> {
                _uiState.update {
                    it.copy(
                        matchId = msg.matchId,
                        localSlot = msg.localSlot,
                        isAiOpponent = msg.isAiOpponent,
                        enforceAiStandoff = msg.enforceAiStandoff,
                        aiMinSeparationDistance = msg.aiMinSeparationDistance,
                        countdownRemainingSec = msg.countdownSec,
                        matchDurationSec = msg.matchDurationSec
                    )
                }
            }

            is OnlineServerMessage.Countdown -> {
                if (msg.matchId != _uiState.value.matchId) return
                _uiState.update {
                    it.copy(
                        phase = OnlineDuelState.COUNTDOWN,
                        countdownRemainingSec = msg.secondsRemaining,
                        statusNotice = null
                    )
                }
            }

            is OnlineServerMessage.MatchStart -> {
                if (msg.matchId != _uiState.value.matchId) return
                _uiState.update {
                    it.copy(
                        phase = OnlineDuelState.ACTIVE,
                        countdownRemainingSec = 0f,
                        matchDurationSec = msg.matchDurationSec,
                        statusNotice = null
                    )
                }
            }

            is OnlineServerMessage.StateSnapshot -> {
                val state = _uiState.value
                if (state.matchId != null && msg.matchId != state.matchId) return
                // Reject stale/out-of-order snapshots strictly
                if (msg.tick < lastAcceptedSnapshotTick) return
                lastAcceptedSnapshotTick = msg.tick
                visualInterpolator.onServerSnapshot(msg)

                val mappedPhase = when (msg.status) {
                    DuelMatchStatus.WAITING -> OnlineDuelState.MATCHED
                    DuelMatchStatus.COUNTDOWN -> OnlineDuelState.COUNTDOWN
                    DuelMatchStatus.ACTIVE -> OnlineDuelState.ACTIVE
                    DuelMatchStatus.FINISHED -> OnlineDuelState.FINISHED
                }

                _uiState.update {
                    it.copy(
                        phase = if (it.phase == OnlineDuelState.FINISHED) OnlineDuelState.FINISHED else mappedPhase,
                        matchId = msg.matchId,
                        latestSnapshot = msg,
                        lastSnapshotReceivedMs = clockMs(),
                        statusNotice = if (it.phase == OnlineDuelState.RECONNECTING) null else it.statusNotice
                    )
                }
            }

            is OnlineServerMessage.OpponentDisconnected -> {
                if (msg.matchId != _uiState.value.matchId) return
                _uiState.update {
                    it.copy(opponentDisconnectedGraceSec = msg.gracePeriodSec)
                }
            }

            is OnlineServerMessage.OpponentReconnecting -> {
                if (msg.matchId != _uiState.value.matchId) return
                _uiState.update {
                    it.copy(opponentDisconnectedGraceSec = msg.remainingGraceSec)
                }
            }

            is OnlineServerMessage.OpponentReconnected -> {
                if (msg.matchId != _uiState.value.matchId) return
                _uiState.update {
                    it.copy(
                        opponentDisconnectedGraceSec = null,
                        statusNotice = "Opponent reconnected."
                    )
                }
            }

            is OnlineServerMessage.MatchResult -> {
                stopQueueTimer()
                if (!handledResultMatchIds.add(msg.matchId)) return
                val state = _uiState.value
                val localUid = state.authenticatedUid
                val verdict = when {
                    msg.isDraw -> OnlineOutcomeVerdict.DRAW
                    localUid != null && msg.winnerUid == localUid -> OnlineOutcomeVerdict.WIN
                    msg.winnerSlot != null && msg.winnerSlot == state.localSlot -> OnlineOutcomeVerdict.WIN
                    else -> OnlineOutcomeVerdict.LOSS
                }
                val shouldShowLoserAd = verdict == OnlineOutcomeVerdict.LOSS &&
                    !consumedAdMatchIds.contains(msg.matchId)

                val completedStage = state.onlineAiStage
                var nextStage = state.onlineAiStage
                var nextDefeated = state.onlineAiDefeatedInStage
                var aiStageCleared = false
                if (msg.isAiOpponent && verdict == OnlineOutcomeVerdict.WIN) {
                    nextDefeated += 1
                    if (nextDefeated >= 4) {
                        aiStageCleared = true
                        nextStage += 1
                        nextDefeated = 0
                    }
                }

                _uiState.update {
                    it.copy(
                        phase = OnlineDuelState.FINISHED,
                        opponentDisconnectedGraceSec = null,
                        onlineAiStage = nextStage,
                        onlineAiDefeatedInStage = nextDefeated,
                        matchResult = OnlineMatchResultState(
                            matchId = msg.matchId,
                            verdict = verdict,
                            reason = msg.reason,
                            isAiOpponent = msg.isAiOpponent,
                            winnerSlot = msg.winnerSlot,
                            isDraw = msg.isDraw,
                            shouldShowLoserAd = shouldShowLoserAd,
                            aiStageNumber = completedStage,
                            aiStageCleared = aiStageCleared
                        )
                    )
                }
            }

            is OnlineServerMessage.Pong -> Unit

            is OnlineServerMessage.ServerError -> {
                if (msg.code == "ALREADY_IN_QUEUE") {
                    _uiState.update { it.copy(phase = OnlineDuelState.SEARCHING, errorMessage = null) }
                    return
                }
                if (msg.code == "MATCH_NOT_FOUND" || msg.code == "NOT_MATCH_PARTICIPANT") {
                    val current = _uiState.value
                    if (current.phase == OnlineDuelState.FINISHED || current.matchResult != null) {
                        return
                    }
                    val snap = current.latestSnapshot
                    val isSameMatch = snap != null && (current.matchId == null || snap.matchId == current.matchId)
                    if (isSameMatch && snap != null &&
                        (snap.status == DuelMatchStatus.FINISHED || !snap.player1.alive || !snap.player2.alive)
                    ) {
                        stopQueueTimer()
                        val outcome = snap.outcome
                        val isDraw = outcome?.isDraw ?: (!snap.player1.alive && !snap.player2.alive)
                        val winnerSlot = when {
                            isDraw -> null
                            outcome?.winnerSlot != null -> outcome.winnerSlot
                            snap.player1.alive && !snap.player2.alive -> PilotSlot.PLAYER_1
                            snap.player2.alive && !snap.player1.alive -> PilotSlot.PLAYER_2
                            else -> null
                        }
                        val verdict = when {
                            isDraw -> OnlineOutcomeVerdict.DRAW
                            winnerSlot == current.localSlot -> OnlineOutcomeVerdict.WIN
                            else -> OnlineOutcomeVerdict.LOSS
                        }
                        val reason = outcome?.reason ?: DuelWinReason.OPPONENT_DESTROYED
                        val shouldShowLoserAd = verdict == OnlineOutcomeVerdict.LOSS &&
                            !consumedAdMatchIds.contains(snap.matchId)
                        val completedStage = current.onlineAiStage
                        var nextStage = current.onlineAiStage
                        var nextDefeated = current.onlineAiDefeatedInStage
                        var aiStageCleared = false
                        if (handledResultMatchIds.add(snap.matchId) && current.isAiOpponent && verdict == OnlineOutcomeVerdict.WIN) {
                            nextDefeated += 1
                            if (nextDefeated >= 4) {
                                aiStageCleared = true
                                nextStage += 1
                                nextDefeated = 0
                            }
                        }
                        _uiState.update {
                            it.copy(
                                phase = OnlineDuelState.FINISHED,
                                opponentDisconnectedGraceSec = null,
                                onlineAiStage = nextStage,
                                onlineAiDefeatedInStage = nextDefeated,
                                matchResult = it.matchResult ?: OnlineMatchResultState(
                                    matchId = snap.matchId,
                                    verdict = verdict,
                                    reason = reason,
                                    isAiOpponent = it.isAiOpponent,
                                    winnerSlot = winnerSlot,
                                    isDraw = isDraw,
                                    shouldShowLoserAd = shouldShowLoserAd,
                                    aiStageNumber = completedStage,
                                    aiStageCleared = aiStageCleared
                                )
                            )
                        }
                        return
                    }
                    stopQueueTimer()
                    _uiState.update {
                        it.copy(
                            phase = OnlineDuelState.ERROR,
                            matchId = null,
                            errorMessage = msg.message
                        )
                    }
                    return
                }
                _uiState.update {
                    it.copy(
                        statusNotice = msg.message,
                        errorMessage = if (it.phase != OnlineDuelState.ACTIVE) msg.message else it.errorMessage
                    )
                }
            }
        }
    }

    private fun startQueueTimer() {
        stopQueueTimer()
        queueTimerJob = workScope.launch {
            while (_uiState.value.phase == OnlineDuelState.SEARCHING) {
                delay(1_000L)
                if (_uiState.value.phase == OnlineDuelState.SEARCHING) {
                    _uiState.update { it.copy(queueElapsedSec = it.queueElapsedSec + 1) }
                }
            }
        }
    }

    private fun stopQueueTimer() {
        queueTimerJob?.cancel()
        queueTimerJob = null
    }
}
