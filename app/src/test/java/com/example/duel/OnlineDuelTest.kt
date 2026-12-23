package com.example.duel

import com.example.game.duel.ai.DuelAiDifficulty
import com.example.game.duel.model.DuelMatchStatus
import com.example.game.duel.model.DuelProjectileKind
import com.example.game.duel.model.DuelStatBalanceMode
import com.example.game.duel.model.DuelWinReason
import com.example.game.duel.model.PilotSlot
import com.example.game.duel.online.OnlineDuelState
import com.example.game.duel.online.OnlineDuelViewModel
import com.example.game.duel.online.OnlineOpponentSummary
import com.example.game.duel.online.OnlineOutcomeVerdict
import com.example.game.duel.online.OnlinePilotLoadout
import com.example.game.duel.online.OnlinePlayerInput
import com.example.game.duel.online.OnlineProtocol
import com.example.game.duel.online.OnlineServerConfig
import com.example.game.duel.online.OnlineServerMessage
import com.example.game.duel.online.OnlineSnapshotMapper
import com.example.game.duel.online.OnlineSocketEvent
import com.example.game.duel.online.OnlineTransport
import com.example.game.model.EmpireType
import com.example.game.model.HelicopterClass
import com.example.game.model.HelicopterSkin
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicLong

private class FakeOnlineTransport : OnlineTransport {
    private val _events = MutableSharedFlow<OnlineSocketEvent>(extraBufferCapacity = 64)
    override val events: SharedFlow<OnlineSocketEvent> = _events.asSharedFlow()

    private val _isConnected = MutableStateFlow(false)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    val sentMessages = mutableListOf<String>()
    var connectCalls = 0
    var disconnectCalls = 0
    private val seq = AtomicLong(0L)

    override fun connect(url: String) {
        connectCalls++
        _isConnected.value = true
    }

    override fun sendText(json: String): Boolean {
        if (!_isConnected.value) return false
        sentMessages.add(json)
        return true
    }

    override fun nextInputSequence(): Long = seq.incrementAndGet()

    override fun resetInputSequence() {
        seq.set(0L)
    }

    override fun disconnect(code: Int, reason: String) {
        disconnectCalls++
        _isConnected.value = false
    }

    override fun shutdown() {
        _isConnected.value = false
    }

    fun emit(event: OnlineSocketEvent) {
        if (event is OnlineSocketEvent.SocketClosed || event is OnlineSocketEvent.SocketFailed) {
            _isConnected.value = false
        }
        _events.tryEmit(event)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class OnlineDuelTest {

    private fun buildCompactSnapshotJson(
        matchId: String = "match-1",
        tick: Int = 10,
        status: String = "ACTIVE",
        sv: Int = OnlineProtocol.SNAPSHOT_ENCODING_VERSION,
        enc: String = OnlineProtocol.COMPACT_SNAPSHOT_ENCODING,
        projectiles: JSONArray = JSONArray()
            .put(JSONArray(listOf(1, 0, 0, 1.5, -20.0, 9.5, 0.0, 180.0, 0.0, -1)))
            .put(JSONArray(listOf(2, 1, 3, -3.2, 40.5, 9.5, 1.2, -120.0, 0.0, 0))),
        outcome: Any? = JSONObject.NULL
    ): String {
        val p1 = JSONArray(
            listOf(
                0, -5.5, -400.0, 9.5, 2.0, 8.0, 0.0, -0.1, 0.05,
                420.0, 500.0, 90.0, 120.0, 55.0, 100.0,
                1, 0, 8, 5, 1.2, 2.1, 0.0, 1, 1.0, 0, 0.85, 1, 7
            )
        )
        val p2 = JSONArray(
            listOf(
                1, 12.0, 390.0, 9.5, -3.0, -4.0, 3.142, 0.08, -0.02,
                380.0, 500.0, 80.0, 120.0, 40.0, 100.0,
                1, 1, 12, 6, 0.0, 0.0, 4.5, 0, 0.0, 1, 0.0, -1, -1
            )
        )
        return JSONObject()
            .put("protocolVersion", 1)
            .put("type", "STATE_SNAPSHOT")
            .put("messageId", "snap-$tick")
            .put("sv", sv)
            .put("enc", enc)
            .put("matchId", matchId)
            .put("tick", tick)
            .put("status", status)
            .put("rem", 142.5)
            .put("auth", 1)
            .put("p1", p1)
            .put("p2", p2)
            .put("pr", projectiles)
            .put("out", outcome ?: JSONObject.NULL)
            .put("serverTimeMs", 1700000001000L)
            .toString()
    }

    @Test
    fun `parses valid compact v2 snapshot and rejects malformed or unsupported frames`() {
        val ok = OnlineProtocol.parseServerMessage(buildCompactSnapshotJson())
        assertTrue(ok is OnlineProtocol.ParseResult.Ok)
        val snap = (ok as OnlineProtocol.ParseResult.Ok).message as OnlineServerMessage.StateSnapshot
        assertEquals("match-1", snap.matchId)
        assertEquals(10L, snap.tick)
        assertEquals(DuelMatchStatus.ACTIVE, snap.status)
        assertTrue(snap.simulationAuthoritative)
        assertEquals(2, snap.projectiles.size)
        assertEquals(DuelProjectileKind.AUTOCANNON, snap.projectiles[0].kind)
        assertEquals(DuelProjectileKind.GUIDED_MISSILE, snap.projectiles[1].kind)
        assertEquals(PilotSlot.PLAYER_1, snap.projectiles[1].targetSlot)
        assertTrue(snap.player1.flareActive)
        assertTrue(snap.player2.isAi)
        assertEquals(PilotSlot.PLAYER_2, snap.player1.lockedTargetSlot)

        // Wrong snapshot encoding version
        assertTrue(OnlineProtocol.parseServerMessage(buildCompactSnapshotJson(sv = 99)) is OnlineProtocol.ParseResult.Invalid)
        assertTrue(OnlineProtocol.parseServerMessage(buildCompactSnapshotJson(enc = "legacy")) is OnlineProtocol.ParseResult.Invalid)
        // Truncated projectile tuple
        val badProj = JSONArray().put(JSONArray(listOf(1, 0, 0, 1.0)))
        assertTrue(OnlineProtocol.parseServerMessage(buildCompactSnapshotJson(projectiles = badProj)) is OnlineProtocol.ParseResult.Invalid)
        // Out-of-range projectile kind index
        val badKind = JSONArray().put(JSONArray(listOf(1, 0, 7, 0.0, 0.0, 9.5, 0.0, 10.0, 0.0, -1)))
        assertTrue(OnlineProtocol.parseServerMessage(buildCompactSnapshotJson(projectiles = badKind)) is OnlineProtocol.ParseResult.Invalid)
        // Malformed JSON
        assertTrue(OnlineProtocol.parseServerMessage("{not json") is OnlineProtocol.ParseResult.Invalid)
        // Invalid outcome reason index
        assertTrue(
            OnlineProtocol.parseServerMessage(buildCompactSnapshotJson(outcome = JSONArray(listOf(0, 0, 99))))
                is OnlineProtocol.ParseResult.Invalid
        )
    }

    @Test
    fun `player input serialization clamps vectors and omits forbidden authoritative fields`() {
        val raw = OnlineProtocol.encodePlayerInput(
            matchId = "m-42",
            sequence = 9L,
            input = OnlinePlayerInput(
                moveX = 5.0f,
                moveY = -3.0f,
                firePrimary = true,
                fireRocket = false,
                fireMissile = true,
                deployFlare = false,
                clientTick = 12L
            )
        )
        val json = JSONObject(raw)
        assertEquals("PLAYER_INPUT", json.getString("type"))
        assertEquals(9L, json.getLong("sequence"))
        val inp = json.getJSONObject("input")
        assertEquals(1.0, inp.getDouble("moveX"), 1e-4)
        assertEquals(-1.0, inp.getDouble("moveY"), 1e-4)
        listOf("hp", "health", "armor", "shield", "damage", "x", "y", "vx", "vy", "hitConfirm", "winner").forEach { forbidden ->
            assertFalse("Forbidden field $forbidden leaked", inp.has(forbidden))
        }
    }

    @Test
    fun `endpoint validator enforces wss in release and loopback-only ws in debug`() {
        assertTrue(OnlineServerConfig.isValidEndpoint("wss://duel.example.com/ws", allowCleartextLocal = false))
        assertFalse(OnlineServerConfig.isValidEndpoint("ws://127.0.0.1:8080/ws", allowCleartextLocal = false))
        assertTrue(OnlineServerConfig.isValidEndpoint("ws://127.0.0.1:8080/ws", allowCleartextLocal = true))
        assertTrue(OnlineServerConfig.isValidEndpoint("ws://10.0.2.2:8080/ws", allowCleartextLocal = true))
        assertFalse(OnlineServerConfig.isValidEndpoint("ws://evil.example.com/ws", allowCleartextLocal = true))
        assertFalse(OnlineServerConfig.isValidEndpoint("http://duel.example.com", allowCleartextLocal = true))
        assertFalse(OnlineServerConfig.isValidEndpoint("", allowCleartextLocal = true))
        assertEquals("wss://duel.example.com/ws", OnlineServerConfig.normalizeWebSocketUrl("wss://duel.example.com"))
        assertEquals("wss://duel.example.com/ws", OnlineServerConfig.normalizeWebSocketUrl("wss://duel.example.com/ws/"))
        assertEquals("wss://heliwar-online-duel.fly.dev/ws", OnlineServerConfig.normalizeUserInput("heliwar-online-duel.fly.dev", allowCleartextLocal = false))
        assertEquals("wss://my-app.up.railway.app/ws", OnlineServerConfig.normalizeUserInput("https://my-app.up.railway.app/", allowCleartextLocal = false))
        assertEquals("ws://127.0.0.1:8080/ws", OnlineServerConfig.normalizeUserInput("127.0.0.1:8080", allowCleartextLocal = true))
        assertEquals("wss://127.0.0.1:8080/ws", OnlineServerConfig.normalizeUserInput("127.0.0.1:8080", allowCleartextLocal = false))
        assertEquals("https://duel.example.com/ready", OnlineServerConfig.toReadyCheckUrl("wss://duel.example.com/ws"))
        assertEquals("http://127.0.0.1:8080/ready", OnlineServerConfig.toReadyCheckUrl("ws://127.0.0.1:8080/ws"))
        assertNull(OnlineServerConfig.toReadyCheckUrl(""))
        assertTrue(OnlineServerConfig.isValidEndpoint(OnlineServerConfig.DEFAULT_ENDPOINT, allowCleartextLocal = false))
        assertEquals("https://heliwar-online-duel.fly.dev/ready", OnlineServerConfig.toReadyCheckUrl(OnlineServerConfig.DEFAULT_ENDPOINT))
    }

    @Test
    fun `viewmodel supports selecting all four aircraft and AI challenger backup`() = runTest {
        val fake = FakeOnlineTransport()
        val testScope = TestScope(StandardTestDispatcher(testScheduler))
        val vm = OnlineDuelViewModel(
            transport = fake,
            allowCleartextLocal = true,
            externalScope = testScope
        )
        runCurrent()
        HelicopterClass.entries.forEach { helo ->
            vm.updateSelection(helicopterClass = helo)
            assertEquals(helo, vm.uiState.value.selectedHelicopterClass)
            vm.updateAiChallenger(enemyClass = helo, difficulty = DuelAiDifficulty.ACE)
            assertEquals(helo, vm.uiState.value.selectedAiEnemyClass)
            assertEquals(DuelAiDifficulty.ACE, vm.uiState.value.selectedAiDifficulty)
        }
        vm.disposeResources()
    }

    @Test
    fun `viewmodel runs full lifecycle, guards duplicate queues, drops stale snapshots, and handles reconnect`() = runTest {
        val fake = FakeOnlineTransport()
        var fakeClock = 1_000L
        val testScope = TestScope(StandardTestDispatcher(testScheduler))
        val vm = OnlineDuelViewModel(
            transport = fake,
            tokenProvider = { "tok-valid" },
            allowCleartextLocal = true,
            clockMs = { fakeClock },
            reconnectDelaysMs = listOf(100L, 200L),
            externalScope = testScope
        )
        runCurrent()

        vm.configureSession(
            serverEndpoint = "ws://127.0.0.1:8080/ws",
            helicopterClass = HelicopterClass.SCOUT,
            empire = EmpireType.DRAGON,
            balanceMode = DuelStatBalanceMode.STANDARDIZED,
            tokenFetcher = { "tok-valid" }
        )
        assertEquals(OnlineDuelState.DISCONNECTED, vm.uiState.value.phase)

        vm.findMatch()
        assertEquals(OnlineDuelState.CONNECTING, vm.uiState.value.phase)
        // Duplicate findMatch during CONNECTING must be ignored
        vm.findMatch()
        assertEquals(1, fake.connectCalls)

        fake.emit(OnlineSocketEvent.SocketOpened)
        runCurrent()
        assertEquals(OnlineDuelState.AUTHENTICATING, vm.uiState.value.phase)
        assertTrue(fake.sentMessages.last().contains("\"AUTH\""))

        fake.emit(OnlineSocketEvent.Message(OnlineServerMessage.AuthSuccess("u-1", "Alpha", null, 1000L)))
        runCurrent()
        assertEquals(OnlineDuelState.SEARCHING, vm.uiState.value.phase)
        assertTrue(fake.sentMessages.last().contains("\"QUEUE_JOIN\""))

        // Explicit AI Fallback match found
        val aiOpp = OnlineOpponentSummary(
            displayName = "AI ACE",
            isAiOpponent = true,
            opponentType = "AI_FALLBACK",
            aiDifficulty = DuelAiDifficulty.ACE,
            loadout = OnlinePilotLoadout(HelicopterClass.STEALTH, EmpireType.DRAGON, DuelStatBalanceMode.STANDARDIZED)
        )
        fake.emit(OnlineSocketEvent.Message(OnlineServerMessage.MatchFound("m-1", true, "AI_FALLBACK", 15, aiOpp, 1001L)))
        runCurrent()
        assertEquals(OnlineDuelState.MATCHED, vm.uiState.value.phase)
        assertTrue(vm.uiState.value.isAiOpponent)
        assertEquals(DuelAiDifficulty.ACE, vm.uiState.value.opponent?.aiDifficulty)
        assertTrue(fake.sentMessages.last().contains("\"PLAYER_READY\""))

        fake.emit(OnlineSocketEvent.Message(OnlineServerMessage.Countdown("m-1", 3f, 1002L)))
        runCurrent()
        assertEquals(OnlineDuelState.COUNTDOWN, vm.uiState.value.phase)

        fake.emit(OnlineSocketEvent.Message(OnlineServerMessage.MatchStart("m-1", 180f, true, 1005L)))
        runCurrent()
        assertEquals(OnlineDuelState.ACTIVE, vm.uiState.value.phase)

        // Newer snapshot accepted, stale lower tick dropped
        val s10 = (OnlineProtocol.parseServerMessage(buildCompactSnapshotJson(matchId = "m-1", tick = 10)) as OnlineProtocol.ParseResult.Ok).message
        val s5 = (OnlineProtocol.parseServerMessage(buildCompactSnapshotJson(matchId = "m-1", tick = 5)) as OnlineProtocol.ParseResult.Ok).message
        fake.emit(OnlineSocketEvent.Message(s10))
        fake.emit(OnlineSocketEvent.Message(s5))
        runCurrent()
        assertEquals(10L, vm.uiState.value.latestSnapshot?.tick)

        // Connection drop triggers RECONNECTING and auto-retry
        fake.emit(OnlineSocketEvent.SocketClosed(1006, "Abnormal"))
        runCurrent()
        assertEquals(OnlineDuelState.RECONNECTING, vm.uiState.value.phase)
        advanceTimeBy(150L)
        runCurrent()
        assertEquals(2, fake.connectCalls)

        // Reconnect succeeds
        fake.emit(OnlineSocketEvent.SocketOpened)
        runCurrent()
        assertTrue(fake.sentMessages.last().contains("\"reconnectMatchId\":\"m-1\""))
        fake.emit(OnlineSocketEvent.Message(OnlineServerMessage.AuthSuccess("u-1", "Alpha", "m-1", 2000L)))
        runCurrent()

        // WINNER result: NO interstitial ad!
        fake.emit(
            OnlineSocketEvent.Message(
                OnlineServerMessage.MatchResult("m-1", "u-1", null, PilotSlot.PLAYER_1, false, true, DuelWinReason.OPPONENT_DESTROYED, 3000L)
            )
        )
        runCurrent()
        assertEquals(OnlineDuelState.FINISHED, vm.uiState.value.phase)
        assertEquals(OnlineOutcomeVerdict.WIN, vm.uiState.value.matchResult?.verdict)
        assertFalse(vm.uiState.value.matchResult!!.shouldShowLoserAd)

        // Return to waiting-for-next-challenger lobby — Winner auto-requeues without ad!
        vm.returnToLobbyFromFinished()
        assertTrue(vm.uiState.value.waitingForNextChallenger)
        assertEquals(OnlineDuelState.SEARCHING, vm.uiState.value.phase)
        assertTrue(fake.sentMessages.last().contains("\"QUEUE_JOIN\""))

        // Winner receives next challenger MatchFound and clears stale waiting flag
        fake.emit(
            OnlineSocketEvent.Message(
                OnlineServerMessage.MatchFound(
                    matchId = "m-2",
                    isAiOpponent = false,
                    opponentType = "HUMAN",
                    readyTimeoutSec = 15,
                    opponent = OnlineOpponentSummary(
                        displayName = "Challenger2",
                        isAiOpponent = false,
                        opponentType = "HUMAN",
                        aiDifficulty = null,
                        loadout = OnlinePilotLoadout(HelicopterClass.SCOUT, EmpireType.DRAGON, DuelStatBalanceMode.STANDARDIZED)
                    ),
                    serverTimeMs = 4000L
                )
            )
        )
        runCurrent()
        assertEquals(OnlineDuelState.MATCHED, vm.uiState.value.phase)
        assertFalse(vm.uiState.value.waitingForNextChallenger)
        assertFalse(vm.uiState.value.isAiOpponent)

        vm.disposeResources()
    }

    @Test
    fun `winner can cancel waiting state and loser returns idle ready to search`() = runTest {
        val fake = FakeOnlineTransport()
        val testScope = TestScope(StandardTestDispatcher(testScheduler))
        val vm = OnlineDuelViewModel(
            transport = fake,
            allowCleartextLocal = true,
            externalScope = testScope
        )
        runCurrent()
        vm.configureSession("wss://srv.example/ws", HelicopterClass.SCOUT, EmpireType.DRAGON, DuelStatBalanceMode.STANDARDIZED) { "tok" }
        vm.findMatch()
        fake.emit(OnlineSocketEvent.SocketOpened)
        runCurrent()
        fake.emit(OnlineSocketEvent.Message(OnlineServerMessage.AuthSuccess("u-p1", "Champ", null, 1L)))
        runCurrent()

        // Winner with autoWaitForWinner = false stays idle with waitingForNextChallenger=true, then cancels cleanly
        fake.emit(
            OnlineSocketEvent.Message(
                OnlineServerMessage.MatchResult("m-w1", "u-p1", "u-p2", PilotSlot.PLAYER_1, false, false, DuelWinReason.OPPONENT_DESTROYED, 2L)
            )
        )
        runCurrent()
        vm.returnToLobbyFromFinished(autoWaitForWinner = false)
        assertEquals(OnlineDuelState.DISCONNECTED, vm.uiState.value.phase)
        assertTrue(vm.uiState.value.waitingForNextChallenger)
        vm.cancelMatchmaking()
        assertFalse(vm.uiState.value.waitingForNextChallenger)
        assertEquals(OnlineDuelState.DISCONNECTED, vm.uiState.value.phase)

        // Loser returns to idle lobby ready to search immediately (no waiting mode)
        fake.emit(
            OnlineSocketEvent.Message(
                OnlineServerMessage.MatchResult("m-l1", "u-p2", "u-p1", PilotSlot.PLAYER_2, false, false, DuelWinReason.OPPONENT_DESTROYED, 3L)
            )
        )
        runCurrent()
        assertEquals(OnlineOutcomeVerdict.LOSS, vm.uiState.value.matchResult?.verdict)
        vm.returnToLobbyFromFinished()
        assertEquals(OnlineDuelState.DISCONNECTED, vm.uiState.value.phase)
        assertFalse(vm.uiState.value.waitingForNextChallenger)
        assertNull(vm.uiState.value.matchId)

        vm.disposeResources()
    }

    @Test
    fun `loser gets single interstitial flag once and duplicates are ignored`() = runTest {
        val fake = FakeOnlineTransport()
        val testScope = TestScope(StandardTestDispatcher(testScheduler))
        val vm = OnlineDuelViewModel(
            transport = fake,
            allowCleartextLocal = true,
            externalScope = testScope
        )
        runCurrent()
        vm.configureSession("wss://srv.example/ws", HelicopterClass.SCOUT, EmpireType.ORC, DuelStatBalanceMode.STANDARDIZED) { "tok" }
        vm.findMatch()
        fake.emit(OnlineSocketEvent.SocketOpened)
        runCurrent()
        fake.emit(OnlineSocketEvent.Message(OnlineServerMessage.AuthSuccess("u-loser", "Loser", null, 1L)))
        runCurrent()

        fake.emit(
            OnlineSocketEvent.Message(
                OnlineServerMessage.MatchResult("m-loss", "u-win", "u-loser", PilotSlot.PLAYER_2, false, false, DuelWinReason.OPPONENT_DESTROYED, 2L)
            )
        )
        runCurrent()
        assertEquals(OnlineOutcomeVerdict.LOSS, vm.uiState.value.matchResult?.verdict)
        assertTrue(vm.uiState.value.matchResult!!.shouldShowLoserAd)
        assertTrue(vm.markLoserAdConsumed("m-loss"))
        assertFalse(vm.markLoserAdConsumed("m-loss"))
        assertFalse(vm.uiState.value.matchResult!!.shouldShowLoserAd)

        // Replayed MATCH_RESULT cannot re-trigger ad
        fake.emit(
            OnlineSocketEvent.Message(
                OnlineServerMessage.MatchResult("m-loss", "u-win", "u-loser", PilotSlot.PLAYER_2, false, false, DuelWinReason.OPPONENT_DESTROYED, 3L)
            )
        )
        runCurrent()
        assertFalse(vm.uiState.value.matchResult!!.shouldShowLoserAd)

        vm.disposeResources()
    }

    @Test
    fun `auth failure and queue cancel transition cleanly`() = runTest {
        val fake = FakeOnlineTransport()
        val testScope = TestScope(StandardTestDispatcher(testScheduler))
        val vm = OnlineDuelViewModel(
            transport = fake,
            allowCleartextLocal = true,
            externalScope = testScope
        )
        runCurrent()
        vm.configureSession("wss://srv.example/ws", HelicopterClass.SCOUT, EmpireType.ALIEN, DuelStatBalanceMode.STANDARDIZED) { "bad-tok" }
        vm.findMatch()
        fake.emit(OnlineSocketEvent.SocketOpened)
        runCurrent()
        fake.emit(OnlineSocketEvent.Message(OnlineServerMessage.AuthFailed("TOKEN_INVALID", "Expired", 1L)))
        runCurrent()
        assertEquals(OnlineDuelState.ERROR, vm.uiState.value.phase)
        assertNotNull(vm.uiState.value.errorMessage)

        // Re-try and cancel while searching
        vm.findMatch()
        fake.emit(OnlineSocketEvent.SocketOpened)
        runCurrent()
        fake.emit(OnlineSocketEvent.Message(OnlineServerMessage.AuthSuccess("u-1", "Alpha", null, 2L)))
        runCurrent()
        assertEquals(OnlineDuelState.SEARCHING, vm.uiState.value.phase)
        vm.cancelMatchmaking()
        assertTrue(fake.sentMessages.last().contains("\"QUEUE_CANCEL\""))
        assertEquals(OnlineDuelState.DISCONNECTED, vm.uiState.value.phase)
        assertNull(vm.uiState.value.matchId)

        vm.disposeResources()
    }

    @Test
    fun `snapshot mapper projects local perspective accurately for PLAYER_1 and PLAYER_2`() {
        val parsed = (OnlineProtocol.parseServerMessage(buildCompactSnapshotJson(matchId = "m-map", tick = 4))
            as OnlineProtocol.ParseResult.Ok).message as OnlineServerMessage.StateSnapshot
        val world = OnlineSnapshotMapper.toDuelStateSnapshot(
            snap = parsed,
            p1Callsign = "PILOT_ONE",
            p2Callsign = "PILOT_TWO",
            p1Class = HelicopterClass.SCOUT,
            p2Class = HelicopterClass.HEAVY_GUNSHIP,
            p1Skin = HelicopterSkin.TACTICAL_BLACK,
            elapsedMatchSec = 10f
        )
        assertEquals("PILOT_ONE", world.player1.callsign)
        assertEquals("PILOT_TWO", world.player2.callsign)

        val hudP1 = OnlineSnapshotMapper.toLocalPerspectiveHudSnapshot(world, PilotSlot.PLAYER_1)
        assertEquals("PILOT_ONE", hudP1.player1.callsign)

        val hudP2 = OnlineSnapshotMapper.toLocalPerspectiveHudSnapshot(world, PilotSlot.PLAYER_2)
        assertEquals("PILOT_TWO", hudP2.player1.callsign)
        assertEquals("PILOT_ONE", hudP2.player2.callsign)
    }
}
