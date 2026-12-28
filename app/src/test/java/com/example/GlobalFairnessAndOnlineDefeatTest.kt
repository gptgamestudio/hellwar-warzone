package com.example

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.example.game.duel.engine.DuelEngine
import com.example.game.duel.model.DuelConfig
import com.example.game.duel.model.DuelPilotLoadout
import com.example.game.duel.model.DuelPilotState
import com.example.game.duel.model.DuelStatBalanceMode
import com.example.game.duel.model.DuelStatCalculator
import com.example.game.duel.model.DuelWinReason
import com.example.game.duel.model.PilotSlot
import com.example.game.duel.online.OnlineDuelPlayScreen
import com.example.game.duel.online.OnlineDuelState
import com.example.game.duel.online.OnlineDuelViewModel
import com.example.game.duel.online.OnlineOpponentSummary
import com.example.game.duel.online.OnlineOutcomeVerdict
import com.example.game.duel.online.OnlinePilotLoadout
import com.example.game.duel.online.OnlineProtocol
import com.example.game.duel.online.OnlineServerMessage
import com.example.game.duel.online.OnlineSocketEvent
import com.example.game.duel.online.OnlineTransport
import com.example.game.engine.BossCombatEntity
import com.example.game.engine.BossSubsystem
import com.example.game.engine.GameEngine
import com.example.game.engine.PlayerHelo
import com.example.game.engine.Vector3D
import com.example.game.model.EmpireType
import com.example.game.model.HelicopterClass
import com.example.game.model.PlayerProfile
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicLong

private class FairnessFakeTransport : OnlineTransport {
    private val _events = MutableSharedFlow<OnlineSocketEvent>(extraBufferCapacity = 64)
    override val events: SharedFlow<OnlineSocketEvent> = _events.asSharedFlow()

    private val _isConnected = MutableStateFlow(false)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    val sentMessages = mutableListOf<String>()
    private val seq = AtomicLong(0L)

    override fun connect(url: String) {
        _isConnected.value = true
    }

    override fun sendText(json: String): Boolean {
        if (!_isConnected.value) return false
        sentMessages.add(json)
        return true
    }

    override fun nextInputSequence(): Long = seq.incrementAndGet()
    override fun resetInputSequence() = seq.set(0L)

    override fun disconnect(code: Int, reason: String) {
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
@Config(sdk = [36])
class GlobalFairnessAndOnlineDefeatTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun buildFinishedSnapshot(matchId: String = "m-snap-fin", tick: Int = 50): OnlineServerMessage.StateSnapshot {
        val p1 = JSONArray(
            listOf(
                0, -5.0, -80.0, 9.5, 0.0, 0.0, 0.0, 0.0, 0.0,
                0.0, 500.0, 0.0, 120.0, 0.0, 100.0,
                0, 0, 0, 0, 0.0, 0.0, 0.0, 0, 0.0, 0, 0.0, -1, -1
            )
        )
        val p2 = JSONArray(
            listOf(
                1, 5.0, 80.0, 9.5, 0.0, 0.0, 3.142, 0.0, 0.0,
                320.0, 500.0, 60.0, 120.0, 50.0, 100.0,
                1, 0, 4, 2, 0.0, 0.0, 0.0, 0, 0.0, 0, 0.0, -1, -1
            )
        )
        // Compact v2 out tuple: [winnerSlotIdx (1 = PLAYER_2), drawBit (0), reasonIdx (0 = OPPONENT_DESTROYED)]
        val outcome = JSONArray(listOf(1, 0, 0))
        val raw = JSONObject()
            .put("protocolVersion", 1)
            .put("type", "STATE_SNAPSHOT")
            .put("messageId", "snap-$tick")
            .put("sv", OnlineProtocol.SNAPSHOT_ENCODING_VERSION)
            .put("enc", OnlineProtocol.COMPACT_SNAPSHOT_ENCODING)
            .put("matchId", matchId)
            .put("tick", tick)
            .put("status", "FINISHED")
            .put("rem", 120.0)
            .put("auth", 1)
            .put("p1", p1)
            .put("p2", p2)
            .put("pr", JSONArray())
            .put("out", outcome)
            .put("serverTimeMs", 1700000005000L)
            .toString()
        val parsed = OnlineProtocol.parseServerMessage(raw) as OnlineProtocol.ParseResult.Ok
        return parsed.message as OnlineServerMessage.StateSnapshot
    }

    @Test
    fun `all four empires share consistent universal duel altitude and symmetric spawn`() {
        for (empire in EmpireType.entries) {
            val engine = DuelEngine(
                config = DuelConfig(
                    empire = empire,
                    enforceAiStandoff = false,
                    enforceSymmetricSpacing = true,
                    statBalanceMode = DuelStatBalanceMode.STANDARDIZED
                ),
                player1Loadout = DuelPilotLoadout("p1", "Alpha", HelicopterClass.SCOUT),
                player2Loadout = DuelPilotLoadout("p2", "Bravo", HelicopterClass.HEAVY_GUNSHIP)
            )
            val snap = engine.state.value
            assertEquals(DuelPilotState.DEFAULT_FLIGHT_ALTITUDE_Z, snap.player1.pos.z, 0.001f)
            assertEquals(DuelPilotState.DEFAULT_FLIGHT_ALTITUDE_Z, snap.player2.pos.z, 0.001f)
            assertEquals(-snap.player1.pos.y, snap.player2.pos.y, 0.001f)
            assertEquals(snap.player1.pos.x, snap.player2.pos.x, 0.001f)
        }
    }

    @Test
    fun `all fighter classes preserve shield-armor-health order and defeat cleanly at zero hp`() {
        for (heloClass in HelicopterClass.entries) {
            val pilot = DuelPilotState.create(
                loadout = DuelPilotLoadout("p-$heloClass", heloClass.title, heloClass),
                slot = PilotSlot.PLAYER_1,
                spawnY = -100f,
                balanceMode = DuelStatBalanceMode.STANDARDIZED
            )
            val expectedStats = DuelStatCalculator.computeStandardizedStats(heloClass)
            assertEquals(expectedStats.maxShield, pilot.maxShield, 0.01f)
            assertEquals(expectedStats.maxArmor, pilot.maxArmor, 0.01f)
            assertEquals(expectedStats.maxHealth, pilot.maxHealth, 0.01f)

            val shieldHit = pilot.applySequentialDamage(pilot.maxShield * 0.5f)
            assertEquals(0f, shieldHit.armorAbsorbed, 0.001f)
            assertEquals(0f, shieldHit.healthDamage, 0.001f)
            assertTrue(pilot.isAlive)

            val overkill = pilot.shield + pilot.armor + pilot.health + 50f
            val fatal = pilot.applySequentialDamage(overkill)
            assertTrue(fatal.defeated)
            assertFalse(pilot.isAlive)
            assertEquals(0f, pilot.shield, 0.001f)
            assertEquals(0f, pilot.armor, 0.001f)
            assertEquals(0f, pilot.health, 0.001f)
            assertEquals(0f, pilot.effectiveDurabilityRatio(), 0.001f)
        }
    }

    @Test
    fun `non-finite damage never poisons duel pilot or endless combat entities`() {
        val nonFiniteInputs = listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -10f)

        // DuelPilotState
        val pilot = DuelPilotState.create(
            loadout = DuelPilotLoadout("p1", "Alpha", HelicopterClass.SCOUT),
            slot = PilotSlot.PLAYER_1,
            spawnY = -80f,
            balanceMode = DuelStatBalanceMode.STANDARDIZED
        )
        val initialPool = pilot.health + pilot.armor + pilot.shield
        for (bad in nonFiniteInputs) {
            val res = pilot.applySequentialDamage(bad)
            assertEquals(0f, res.shieldAbsorbed, 0.001f)
            assertEquals(0f, res.armorAbsorbed, 0.001f)
            assertEquals(0f, res.healthDamage, 0.001f)
            assertTrue(pilot.isAlive)
            assertTrue(pilot.health.isFinite() && pilot.armor.isFinite() && pilot.shield.isFinite())
        }
        assertEquals(initialPool, pilot.health + pilot.armor + pilot.shield, 0.001f)

        // Corrupt existing pool value and verify recovery on next finite hit
        pilot.shield = Float.NaN
        assertEquals(0f, pilot.effectiveDurabilityRatio(), 0.001f)
        pilot.applySequentialDamage(10f)
        assertTrue(pilot.shield.isFinite() && pilot.armor.isFinite() && pilot.health.isFinite())

        // PlayerHelo
        val helo = PlayerHelo(health = 75f, maxHealth = 75f, armor = 35f, maxArmor = 35f, shield = 40f, maxShield = 40f)
        for (bad in nonFiniteInputs) {
            assertEquals(75f, helo.takeDamage(bad), 0.001f)
            assertEquals(40f, helo.shield, 0.001f)
            assertEquals(35f, helo.armor, 0.001f)
        }

        // BossSubsystem & BossCombatEntity
        val sub = BossSubsystem(id = "s1", name = "Turret", health = 200f, maxHealth = 200f, offset = Vector3D(0f, 0f, 0f))
        for (bad in nonFiniteInputs) {
            assertFalse(sub.takeDamage(bad))
            assertEquals(200f, sub.health, 0.001f)
        }
        val boss = BossCombatEntity(
            id = "b1",
            empire = EmpireType.DRAGON,
            name = "Ignis",
            pos = Vector3D(0f, 100f, 9.5f),
            health = 5000f,
            maxHealth = 5000f,
            shield = 200f,
            maxShield = 200f
        )
        for (bad in nonFiniteInputs) {
            assertEquals(0f, boss.takeDamage(bad), 0.001f)
            assertEquals(5000f, boss.health, 0.001f)
            assertEquals(200f, boss.shield, 0.001f)
        }

        // GameEngine.applyPlayerIncomingDamage across all 4 empires
        for (empire in EmpireType.entries) {
            val gameEngine = GameEngine(selectedEmpire = empire)
            val startShield = gameEngine.player.shield
            val startArmor = gameEngine.player.armor
            val startHearts = gameEngine.player.hearts
            val startHits = gameEngine.player.hitsRemainingInHeart
            for (bad in nonFiniteInputs) {
                gameEngine.applyPlayerIncomingDamage(bad)
            }
            assertEquals(startShield, gameEngine.player.shield, 0.001f)
            assertEquals(startArmor, gameEngine.player.armor, 0.001f)
            assertEquals(startHearts, gameEngine.player.hearts)
            assertEquals(startHits, gameEngine.player.hitsRemainingInHeart)
        }
    }

    @Test
    fun `auth success without reconnected match exits permanent RECONNECTING freeze`() = runTest {
        val fake = FairnessFakeTransport()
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
        fake.emit(OnlineSocketEvent.Message(OnlineServerMessage.AuthSuccess("u-1", "Alpha", null, 1L)))
        runCurrent()
        fake.emit(
            OnlineSocketEvent.Message(
                OnlineServerMessage.MatchFound(
                    matchId = "m-gone",
                    isAiOpponent = false,
                    opponentType = "HUMAN",
                    readyTimeoutSec = 15,
                    opponent = OnlineOpponentSummary(
                        displayName = "Bravo",
                        isAiOpponent = false,
                        opponentType = "HUMAN",
                        aiDifficulty = null,
                        loadout = OnlinePilotLoadout(HelicopterClass.SCOUT, EmpireType.ORC, DuelStatBalanceMode.STANDARDIZED)
                    ),
                    serverTimeMs = 2L
                )
            )
        )
        runCurrent()
        fake.emit(OnlineSocketEvent.Message(OnlineServerMessage.MatchStart("m-gone", 180f, true, 3L)))
        runCurrent()

        // Socket drops right as match ends and server deletes the finished room
        fake.emit(OnlineSocketEvent.SocketClosed(1006, "Drop"))
        runCurrent()
        assertEquals(OnlineDuelState.RECONNECTING, vm.uiState.value.phase)

        advanceTimeBy(150L)
        runCurrent()
        fake.emit(OnlineSocketEvent.SocketOpened)
        runCurrent()
        // Server confirms no live match exists to reconnect to
        fake.emit(OnlineSocketEvent.Message(OnlineServerMessage.AuthSuccess("u-1", "Alpha", null, 5L)))
        runCurrent()

        assertEquals(OnlineDuelState.ERROR, vm.uiState.value.phase)
        assertNull(vm.uiState.value.matchId)
        assertFalse(vm.uiState.value.isReconnectAttempt)
        assertNotNull(vm.uiState.value.errorMessage)

        vm.disposeResources()
    }

    @Test
    fun `new match found clears stale matchResult from previous match`() = runTest {
        val fake = FairnessFakeTransport()
        val testScope = TestScope(StandardTestDispatcher(testScheduler))
        val vm = OnlineDuelViewModel(
            transport = fake,
            allowCleartextLocal = true,
            externalScope = testScope
        )
        runCurrent()
        vm.configureSession("wss://srv.example/ws", HelicopterClass.SCOUT, EmpireType.ALIEN, DuelStatBalanceMode.STANDARDIZED) { "tok" }
        vm.findMatch()
        fake.emit(OnlineSocketEvent.SocketOpened)
        runCurrent()
        fake.emit(OnlineSocketEvent.Message(OnlineServerMessage.AuthSuccess("u-1", "Alpha", null, 1L)))
        runCurrent()
        fake.emit(
            OnlineSocketEvent.Message(
                OnlineServerMessage.MatchResult("m-old", "u-2", "u-1", PilotSlot.PLAYER_2, false, false, DuelWinReason.OPPONENT_DESTROYED, 2L)
            )
        )
        runCurrent()
        assertEquals(OnlineOutcomeVerdict.LOSS, vm.uiState.value.matchResult?.verdict)

        fake.emit(
            OnlineSocketEvent.Message(
                OnlineServerMessage.MatchFound(
                    matchId = "m-new",
                    isAiOpponent = false,
                    opponentType = "HUMAN",
                    readyTimeoutSec = 15,
                    opponent = OnlineOpponentSummary(
                        displayName = "Next",
                        isAiOpponent = false,
                        opponentType = "HUMAN",
                        aiDifficulty = null,
                        loadout = OnlinePilotLoadout(HelicopterClass.STEALTH, EmpireType.HUMAN, DuelStatBalanceMode.STANDARDIZED)
                    ),
                    serverTimeMs = 3L
                )
            )
        )
        runCurrent()
        assertEquals(OnlineDuelState.MATCHED, vm.uiState.value.phase)
        assertNull(vm.uiState.value.matchResult)

        vm.disposeResources()
    }

    @Test
    fun `finished snapshot without matchResult renders recovery overlay with working lobby button`() = runTest {
        val fake = FairnessFakeTransport()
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
        fake.emit(OnlineSocketEvent.Message(OnlineServerMessage.AuthSuccess("u-1", "Alpha", null, 1L)))
        runCurrent()
        fake.emit(OnlineSocketEvent.Message(buildFinishedSnapshot()))
        runCurrent()
        assertEquals(OnlineDuelState.FINISHED, vm.uiState.value.phase)
        assertNull(vm.uiState.value.matchResult)

        var returnedToLobby = false
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            OnlineDuelPlayScreen(
                profile = PlayerProfile(),
                viewModel = vm,
                onReturnToLobby = { returnedToLobby = true },
                onReturnToMainMenu = {}
            )
        }
        composeRule.mainClock.advanceTimeBy(100L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("online_finished_recovery_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("online_finished_recovery_lobby_button").performClick()
        assertTrue(returnedToLobby)

        vm.disposeResources()
    }

    @Test
    fun `error state renders recovery overlay with working return to lobby button`() = runTest {
        val fake = FairnessFakeTransport()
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
        fake.emit(OnlineSocketEvent.Message(OnlineServerMessage.AuthFailed("EXPIRED", "Session expired", 1L)))
        runCurrent()
        assertEquals(OnlineDuelState.ERROR, vm.uiState.value.phase)

        var returnedToLobby = false
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            OnlineDuelPlayScreen(
                profile = PlayerProfile(),
                viewModel = vm,
                onReturnToLobby = { returnedToLobby = true },
                onReturnToMainMenu = {}
            )
        }
        composeRule.mainClock.advanceTimeBy(100L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("online_error_recovery_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("online_error_recovery_lobby_button").performClick()
        assertTrue(returnedToLobby)

        vm.disposeResources()
    }

    @Test
    fun `losing player defeat overlay consumes loser ad flag once and remains stable`() = runTest {
        val fake = FairnessFakeTransport()
        val testScope = TestScope(StandardTestDispatcher(testScheduler))
        val vm = OnlineDuelViewModel(
            transport = fake,
            allowCleartextLocal = true,
            externalScope = testScope
        )
        runCurrent()
        vm.configureSession("wss://srv.example/ws", HelicopterClass.SCOUT, EmpireType.HUMAN, DuelStatBalanceMode.STANDARDIZED) { "tok" }
        vm.findMatch()
        fake.emit(OnlineSocketEvent.SocketOpened)
        runCurrent()
        fake.emit(OnlineSocketEvent.Message(OnlineServerMessage.AuthSuccess("u-loser", "Pilot", null, 1L)))
        runCurrent()
        fake.emit(
            OnlineSocketEvent.Message(
                OnlineServerMessage.MatchResult("m-loss-ui", "u-win", "u-loser", PilotSlot.PLAYER_2, false, false, DuelWinReason.OPPONENT_DESTROYED, 2L)
            )
        )
        runCurrent()
        assertEquals(OnlineOutcomeVerdict.LOSS, vm.uiState.value.matchResult?.verdict)
        assertTrue(vm.uiState.value.matchResult!!.shouldShowLoserAd)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            OnlineDuelPlayScreen(
                profile = PlayerProfile(),
                viewModel = vm,
                onReturnToLobby = {},
                onReturnToMainMenu = {}
            )
        }
        composeRule.mainClock.advanceTimeBy(1_200L)
        composeRule.waitForIdle()

        // Consumed once by the single LaunchedEffect(matchResult?.matchId) without self-cancelling
        assertFalse(vm.uiState.value.matchResult!!.shouldShowLoserAd)
        composeRule.onNodeWithTag("online_outcome_overlay").assertIsDisplayed()

        vm.disposeResources()
    }

    @Test
    fun `late MATCH_NOT_FOUND after opponent elimination preserves VICTORY instead of ERROR`() = runTest {
        // Case 1: MatchResult(WIN) already arrived, then late MATCH_NOT_FOUND arrives
        val fake1 = FairnessFakeTransport()
        val scope1 = TestScope(StandardTestDispatcher(testScheduler))
        val vm1 = OnlineDuelViewModel(transport = fake1, allowCleartextLocal = true, externalScope = scope1)
        runCurrent()
        vm1.configureSession("wss://srv.example/ws", HelicopterClass.SCOUT, EmpireType.DRAGON, DuelStatBalanceMode.STANDARDIZED) { "tok" }
        vm1.findMatch()
        fake1.emit(OnlineSocketEvent.SocketOpened)
        runCurrent()
        fake1.emit(OnlineSocketEvent.Message(OnlineServerMessage.AuthSuccess("u-win", "Hero", null, 1L)))
        runCurrent()
        fake1.emit(
            OnlineSocketEvent.Message(
                OnlineServerMessage.MatchResult("m-win-late-err", "u-win", null, PilotSlot.PLAYER_1, false, true, DuelWinReason.OPPONENT_DESTROYED, 2L)
            )
        )
        runCurrent()
        fake1.emit(
            OnlineSocketEvent.Message(
                OnlineServerMessage.ServerError("MATCH_NOT_FOUND", "Match does not exist.", "m-win-late-err", 3L)
            )
        )
        runCurrent()
        assertEquals(OnlineDuelState.FINISHED, vm1.uiState.value.phase)
        assertEquals(OnlineOutcomeVerdict.WIN, vm1.uiState.value.matchResult?.verdict)
        assertNull(vm1.uiState.value.errorMessage)
        vm1.disposeResources()

        // Case 2: Eliminated-opponent snapshot arrived, then MATCH_NOT_FOUND arrived before MatchResult
        val fake2 = FairnessFakeTransport()
        val scope2 = TestScope(StandardTestDispatcher(testScheduler))
        val vm2 = OnlineDuelViewModel(transport = fake2, allowCleartextLocal = true, externalScope = scope2)
        runCurrent()
        vm2.configureSession("wss://srv.example/ws", HelicopterClass.SCOUT, EmpireType.DRAGON, DuelStatBalanceMode.STANDARDIZED) { "tok" }
        vm2.findMatch()
        fake2.emit(OnlineSocketEvent.SocketOpened)
        runCurrent()
        fake2.emit(OnlineSocketEvent.Message(OnlineServerMessage.AuthSuccess("u-win", "Hero", null, 1L)))
        runCurrent()
        val p1Alive = JSONArray(
            listOf(0, 0.0, -54.0, 9.5, 0.0, 0.0, 0.0, 0.0, 0.0, 300.0, 300.0, 150.0, 150.0, 150.0, 150.0, 1, 0, 12, 6, 0.0, 0.0, 0.0, 0, 0.0, 0, 0.0, -1, -1)
        )
        val p2Dead = JSONArray(
            listOf(1, 0.0, 54.0, 9.5, 0.0, 0.0, 3.142, 0.0, 0.0, 0.0, 300.0, 0.0, 150.0, 0.0, 150.0, 0, 1, 0, 0, 0.0, 0.0, 0.0, 0, 0.0, 0, 0.0, -1, -1)
        )
        val winSnapRaw = JSONObject()
            .put("protocolVersion", 1)
            .put("type", "STATE_SNAPSHOT")
            .put("messageId", "snap-win-99")
            .put("sv", OnlineProtocol.SNAPSHOT_ENCODING_VERSION)
            .put("enc", OnlineProtocol.COMPACT_SNAPSHOT_ENCODING)
            .put("matchId", "m-snap-win")
            .put("tick", 99)
            .put("status", "ACTIVE")
            .put("rem", 150.0)
            .put("auth", 1)
            .put("p1", p1Alive)
            .put("p2", p2Dead)
            .put("pr", JSONArray())
            .put("serverTimeMs", 1700000006000L)
            .toString()
        val parsedSnap = (OnlineProtocol.parseServerMessage(winSnapRaw) as OnlineProtocol.ParseResult.Ok).message
        fake2.emit(OnlineSocketEvent.Message(parsedSnap))
        runCurrent()
        fake2.emit(
            OnlineSocketEvent.Message(
                OnlineServerMessage.ServerError("MATCH_NOT_FOUND", "Match does not exist.", "m-snap-win", 4L)
            )
        )
        runCurrent()
        assertEquals(OnlineDuelState.FINISHED, vm2.uiState.value.phase)
        assertEquals(OnlineOutcomeVerdict.WIN, vm2.uiState.value.matchResult?.verdict)
        assertEquals(DuelWinReason.OPPONENT_DESTROYED, vm2.uiState.value.matchResult?.reason)
        vm2.disposeResources()
    }
}
