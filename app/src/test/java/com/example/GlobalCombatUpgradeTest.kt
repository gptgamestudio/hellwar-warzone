package com.example

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.game.ads.AdConsentManager
import com.example.game.ads.AdMobManager
import com.example.game.engine.BossEncounterState
import com.example.game.engine.Camera3D
import com.example.game.engine.EnemyCategory
import com.example.game.engine.EnemyTarget
import com.example.game.engine.GameEngine
import com.example.game.engine.GameMode
import com.example.game.engine.Vector3D
import com.example.game.model.EmpireType
import com.example.game.model.HelicopterClass
import com.example.game.model.PlayerProfile
import com.example.game.network.ActiveFlightSession
import com.example.game.network.CampaignEmpireProgress
import com.example.game.network.CampaignProgressionManager
import com.example.game.network.EndlessCheckpoint
import com.example.game.network.EndlessSurvivalRecord
import com.example.game.network.GlobalCampaignState
import com.example.game.network.SortieCheckpoint
import com.example.game.ui.HudOverlay
import com.example.game.ui.MainMenuScreen
import com.example.ui.theme.MyApplicationTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.math.hypot

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w844dp-h390dp-land")
class GlobalCombatUpgradeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun setUp() {
        AdConsentManager.resetForTest()
        AdMobManager.resetForTest()
        AdConsentManager.setConsentStateForTest(
            canRequestAds = true,
            isPrivacyOptionsRequired = false,
            isConsentGatheringComplete = true
        )
    }

    @After
    fun tearDown() {
        AdConsentManager.resetForTest()
        AdMobManager.resetForTest()
    }

    @Test
    fun task1_globalFormationSystem_distributesFullWidthStaggeredNonOverlappingAcrossAllFourEmpires() {
        for (empire in EmpireType.entries) {
            val campaignEngine = GameEngine(selectedEmpire = empire, gameMode = GameMode.CAMPAIGN)
            campaignEngine.player.isAutoFiring = false
            assertTrue("${empire.name} Campaign must spawn initial formation", campaignEngine.enemies.size >= 4)

            val minX = campaignEngine.enemies.minOf { it.pos.x }
            val maxX = campaignEngine.enemies.maxOf { it.pos.x }
            val spanX = maxX - minX
            assertTrue("${empire.name} Campaign formation must span wide battlefield width (span=$spanX)", spanX >= 45f)

            val distinctRows = campaignEngine.enemies.map { it.formationRow }.toSet()
            assertTrue("${empire.name} Campaign formation must use multiple staggered rows ($distinctRows)", distinctRows.size >= 2)

            val entryTimers = campaignEngine.enemies.map { it.incomingEntryTimer }.toSet()
            assertTrue("${empire.name} Campaign entry timers must be staggered ($entryTimers)", entryTimers.size >= 2)

            for (i in campaignEngine.enemies.indices) {
                val a = campaignEngine.enemies[i]
                val distPlayer = hypot(a.pos.x - campaignEngine.player.pos.x, a.pos.y - campaignEngine.player.pos.y)
                assertTrue(
                    "${empire.name} enemy ${a.id} must spawn far ahead with safe standoff (dist=$distPlayer)",
                    distPlayer >= GameEngine.MIN_PLAYER_AIRCRAFT_STANDOFF &&
                        (a.pos.y - campaignEngine.player.pos.y) >= GameEngine.DISTANT_SPAWN_MIN_AHEAD_Y - 1f
                )
                for (j in i + 1 until campaignEngine.enemies.size) {
                    val b = campaignEngine.enemies[j]
                    val pairDist = hypot(a.pos.x - b.pos.x, a.pos.y - b.pos.y)
                    assertTrue(
                        "${empire.name} enemies ${a.id} & ${b.id} must not overlap or stack (dist=$pairDist)",
                        pairDist >= GameEngine.MIN_AIRCRAFT_SEPARATION - 0.5f
                    )
                }
            }

            // Also verify Endless Wave 2 (10-enemy pool) distributes evenly across full width
            val endlessEngine = GameEngine(selectedEmpire = empire, gameMode = GameMode.ENDLESS_SURVIVAL)
            endlessEngine.player.isAutoFiring = false
            repeat(155) {
                endlessEngine.player.invulnerableTimer = 1.0f
                endlessEngine.update(0.10f)
            }
            assertEquals(BossEncounterState.NORMAL_WAVE, endlessEngine.bossEncounterState)
            val endlessSpan = endlessEngine.enemies.maxOf { it.pos.x } - endlessEngine.enemies.minOf { it.pos.x }
            assertTrue("${empire.name} Endless formation must span wide battlefield width (span=$endlessSpan)", endlessSpan >= 45f)
        }
    }

    @Test
    fun task2_distributedTheaterLaneAI_preventsClusteringAroundMovingPlayerAcrossEmpires() {
        for (empire in EmpireType.entries) {
            val engine = GameEngine(selectedEmpire = empire, gameMode = GameMode.CAMPAIGN)
            engine.player.isAutoFiring = false

            // Move player sharply left & right while enemies maneuver and attack
            engine.setJoystickInput(-1f, 0.25f)
            repeat(60) {
                engine.player.invulnerableTimer = 1.0f
                engine.update(0.032f)
            }
            engine.setJoystickInput(1f, 0.1f)
            repeat(60) {
                engine.player.invulnerableTimer = 1.0f
                engine.update(0.032f)
            }

            val airborne = engine.enemies.filter { !it.isGroundUnit }
            if (airborne.size >= 3) {
                val spreadX = airborne.maxOf { it.pos.x } - airborne.minOf { it.pos.x }
                assertTrue("${empire.name} AI must maintain wide tactical spread ($spreadX)", spreadX >= 30f)

                for (i in airborne.indices) {
                    val distToPlayer = hypot(airborne[i].pos.x - engine.player.pos.x, airborne[i].pos.y - engine.player.pos.y)
                    assertTrue(
                        "${empire.name} AI aircraft must respect player standoff ($distToPlayer)",
                        distToPlayer >= 11.5f
                    )
                    for (j in i + 1 until airborne.size) {
                        val sep = hypot(airborne[i].pos.x - airborne[j].pos.x, airborne[i].pos.y - airborne[j].pos.y)
                        assertTrue("${empire.name} AI aircraft must keep safe separation (sep=$sep)", sep >= 9.0f)
                    }
                }
            }
        }
    }

    @Test
    fun task3_fourSecondWaveCooldown_worksInCampaignAndEndless_pausesCleanly_andRendersHudBanner() {
        // 1. Campaign Mode 4-second wave clear cooldown + pause freezing
        val campaign = GameEngine(selectedEmpire = EmpireType.ORC, gameMode = GameMode.CAMPAIGN)
        campaign.player.isAutoFiring = false
        assertEquals(1, campaign.hudState.value.campaignWave)
        assertTrue(campaign.enemies.isNotEmpty())

        // Clear Wave 1
        campaign.enemies.forEach { it.health = 0f }
        campaign.player.invulnerableTimer = 1.0f
        campaign.update(0.10f)

        assertEquals(BossEncounterState.WAVE_COOLDOWN, campaign.bossEncounterState)
        assertTrue(campaign.hudState.value.isWaveCooldownActive)
        assertEquals(4, campaign.hudState.value.nextWaveCountdownSec)
        assertTrue(campaign.enemies.isEmpty())

        // Verify pause freezes cooldown countdown completely
        campaign.isPaused = true
        repeat(20) { campaign.update(0.10f) }
        assertEquals(BossEncounterState.WAVE_COOLDOWN, campaign.bossEncounterState)
        assertEquals(4, campaign.hudState.value.nextWaveCountdownSec)
        campaign.isPaused = false

        // Step 1.1s -> countdown shows 3; still zero enemies
        repeat(11) {
            campaign.player.invulnerableTimer = 1.0f
            campaign.update(0.10f)
            assertTrue("Campaign must NOT spawn enemies during cooldown", campaign.enemies.isEmpty())
        }
        assertEquals(3, campaign.hudState.value.nextWaveCountdownSec)

        // Step 1.0s -> countdown shows 2
        repeat(10) {
            campaign.player.invulnerableTimer = 1.0f
            campaign.update(0.10f)
        }
        assertEquals(2, campaign.hudState.value.nextWaveCountdownSec)

        // Step 1.0s -> countdown shows 1
        repeat(10) {
            campaign.player.invulnerableTimer = 1.0f
            campaign.update(0.10f)
        }
        assertEquals(1, campaign.hudState.value.nextWaveCountdownSec)

        // Complete final 1.0s -> transitions to Wave 2 and spawns new formation
        repeat(10) {
            campaign.player.invulnerableTimer = 1.0f
            campaign.update(0.10f)
        }
        assertEquals(BossEncounterState.NORMAL_WAVE, campaign.bossEncounterState)
        assertFalse(campaign.hudState.value.isWaveCooldownActive)
        assertNull(campaign.hudState.value.nextWaveCountdownSec)
        assertEquals(2, campaign.campaignWaveNumber)
        assertTrue("Wave 2 must spawn enemies after 4s cooldown", campaign.enemies.isNotEmpty())

        // 2. Compose HUD Banner check during cooldown (no overlap with pause_button / joystick)
        val cooldownEngine = GameEngine(selectedEmpire = EmpireType.DRAGON, gameMode = GameMode.CAMPAIGN)
        cooldownEngine.enemies.forEach { it.health = 0f }
        cooldownEngine.update(0.10f)
        assertEquals(BossEncounterState.WAVE_COOLDOWN, cooldownEngine.bossEncounterState)

        composeRule.setContent {
            MyApplicationTheme {
                HudOverlay(
                    hudState = cooldownEngine.hudState.value,
                    engine = cooldownEngine,
                    onPauseClick = {},
                    onReturnToMenu = {},
                    onRestartSortie = {}
                )
            }
        }
        composeRule.onNodeWithTag("wave_cooldown_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("wave_cooldown_countdown_text").assertIsDisplayed()
        composeRule.onNodeWithText("NEXT WAVE IN: 4").assertIsDisplayed()
        composeRule.onNodeWithTag("pause_button").assertIsDisplayed()
        composeRule.onNodeWithTag("virtual_joystick").assertIsDisplayed()
    }

    @Test
    fun task4_and_task5_automaticBattlefieldScroll_andFasterResponsiveFlightAcrossAllClasses() {
        for (heloClass in HelicopterClass.entries) {
            assertTrue("${heloClass.name} speed must be boosted >= 23f", heloClass.baseSpeed >= 23f)
        }
        assertEquals(35f, HelicopterClass.SCOUT.baseSpeed, 0.01f)
        assertEquals(23f, HelicopterClass.HEAVY_GUNSHIP.baseSpeed, 0.01f)
        assertEquals(30f, HelicopterClass.STEALTH.baseSpeed, 0.01f)
        assertEquals(33f, HelicopterClass.ULTIMATE_WAR.baseSpeed, 0.01f)

        for (mode in listOf(GameMode.CAMPAIGN, GameMode.ENDLESS_SURVIVAL)) {
            val engine = GameEngine(selectedEmpire = EmpireType.ALIEN, gameMode = mode)
            engine.enemies.clear()
            engine.setJoystickInput(0f, 0f)
            val startY = engine.player.pos.y
            val startX = engine.player.pos.x

            // Auto-scroll advances +Y smoothly even with zero manual input
            repeat(60) {
                engine.player.invulnerableTimer = 1.0f
                engine.update(0.016f)
            }
            val autoDist = engine.player.pos.y - startY
            assertTrue("$mode auto-scroll must move helicopter forward ($autoDist)", autoDist in 5.8f..7.2f)
            assertEquals(startX, engine.player.pos.x, 0.05f)
            assertEquals("Manual velocity remains zero during pure auto-scroll", 0f, engine.player.velocity.y, 0.01f)
        }

        // Diagonal input stays normalized and reverses smoothly
        val flight = GameEngine(selectedEmpire = EmpireType.HUMAN, gameMode = GameMode.CAMPAIGN)
        flight.enemies.clear()
        flight.setJoystickInput(1f, 1f)
        repeat(45) {
            flight.player.invulnerableTimer = 1.0f
            flight.update(0.016f)
        }
        val speed = hypot(flight.player.velocity.x, flight.player.velocity.y)
        assertTrue("Normalized diagonal cruise speed must stay bounded near flightSpeed ($speed)", speed in 28f..36f)
    }

    @Test
    fun task6_loweredCameraProjection_worksAcrossPhoneAndTabletViewports() {
        val camera = Camera3D(x = 0f, y = Camera3D.DEFAULT_FOLLOW_Y, z = Camera3D.DEFAULT_FOLLOW_Z)
        val phone = camera.project(Vector3D(0f, 0f, 9.5f), 2400f, 1080f)
        val tablet = camera.project(Vector3D(0f, 0f, 9.5f), 2560f, 1600f)

        assertNotNull(phone)
        assertNotNull(tablet)
        val phoneRatio = phone!!.screenPos.y / 1080f
        val tabletRatio = tablet!!.screenPos.y / 1600f
        assertTrue("Phone player framing lowered to bottom ~20% (was $phoneRatio)", phoneRatio in 0.78f..0.83f)
        assertTrue("Tablet player framing lowered to bottom ~20% (was $tabletRatio)", tabletRatio in 0.78f..0.83f)
    }

    @Test
    fun task7_and_task8_globalProgressionAutoSave_offlineReconnectExactWave_andExplicitNewGameDialog() {
        val manager = CampaignProgressionManager(prefs = null, nowProvider = { 5_000_000L })
        val uid = "pilot_global_test"

        // 1. Campaign wave & cooldown checkpoint round-trip + restore into GameEngine
        val campaignEngine = GameEngine(selectedEmpire = EmpireType.ORC, gameMode = GameMode.CAMPAIGN)
        campaignEngine.player.isAutoFiring = false
        campaignEngine.enemies.forEach { it.health = 0f }
        campaignEngine.update(0.10f) // enters Wave 2 cooldown (~3.9s left)
        repeat(14) { campaignEngine.update(0.10f) } // ~2.5s left

        val exportedSortie = campaignEngine.exportCheckpoint()
        assertEquals(2, exportedSortie.campaignWave)
        assertTrue(exportedSortie.waveCooldownRemainingSec in 2.2f..2.7f)
        manager.saveCheckpoint(uid, exportedSortie)

        val loadedSortie = manager.loadCheckpoint(uid)
        assertNotNull(loadedSortie)
        assertEquals(2, loadedSortie!!.campaignWave)
        assertEquals(exportedSortie.waveCooldownRemainingSec, loadedSortie.waveCooldownRemainingSec, 0.05f)

        val restoredCampaign = GameEngine(selectedEmpire = EmpireType.ORC, gameMode = GameMode.CAMPAIGN)
        restoredCampaign.restoreFromCheckpoint(loadedSortie)
        assertEquals(BossEncounterState.WAVE_COOLDOWN, restoredCampaign.bossEncounterState)
        assertEquals(2, restoredCampaign.campaignWaveNumber)
        assertEquals(3, restoredCampaign.hudState.value.nextWaveCountdownSec)

        // 2. Endless Wave 37 + cooldown offline break -> reconnect resumes exact Wave 37 (never Stage 1)
        val wave37Checkpoint = EndlessCheckpoint(
            currentWave = 37,
            wavesCompleted = 36,
            activeEmpire = EmpireType.ALIEN,
            playerX = -12f,
            playerY = 1480f,
            hearts = 4,
            hitsRemainingInHeart = 7,
            score = 245_000,
            kills = 278,
            confirmedCreditsEarned = 14_200,
            waveEnemiesDefeated = 0,
            waveTotalEnemies = 5,
            bossEncounterState = BossEncounterState.WAVE_COOLDOWN.name,
            totalRegularKills = 278,
            cycleKills = 78,
            bossesDefeated = 2,
            isRoadToMillion = true,
            waveCooldownRemainingSec = 2.6f
        )
        manager.saveEndlessCheckpoint(uid, wave37Checkpoint)
        manager.saveActiveFlightSession(
            uid,
            ActiveFlightSession(
                gameMode = GameMode.ENDLESS_SURVIVAL,
                empire = EmpireType.ALIEN,
                stageNumber = 2,
                isRoadToMillion = true,
                wasInterruptedInBattle = true
            )
        )
        // Simulate local higher Campaign stage achievement (Stage 3 ORC) despite stale cloud state (Stage 1 DRAGON)
        manager.saveHighestAchievedCampaignEmpire(uid, EmpireType.ORC)
        val staleCloudState = GlobalCampaignState(
            dragonProgress = CampaignEmpireProgress(EmpireType.DRAGON, 0, 50, false, false),
            alienProgress = CampaignEmpireProgress(EmpireType.ALIEN, 0, 50, false, false),
            orcProgress = CampaignEmpireProgress(EmpireType.ORC, 0, 50, false, false),
            humanProgress = CampaignEmpireProgress(EmpireType.HUMAN, 0, 50, false, false),
            isServerConnected = true
        )
        val effectiveHighest = StageContinuationResolver.higherStage(
            manager.getHighestUnlockedEmpire(staleCloudState, uid),
            manager.loadHighestAchievedCampaignEmpire(uid),
            manager
        )
        assertEquals("Higher local stage must never be overwritten by stale cloud state", EmpireType.ORC, effectiveHighest)

        val reconnect = StageContinuationResolver.resolveInterruptedReconnect(
            uid = uid,
            session = manager.loadActiveFlightSession(uid)!!,
            progressionManager = manager,
            campaignState = staleCloudState,
            roadToMillionEmpire = EmpireType.DRAGON
        )
        assertNotNull(reconnect)
        assertEquals(GameMode.ENDLESS_SURVIVAL, reconnect!!.gameMode)
        assertEquals(EmpireType.ALIEN, reconnect.targetEmpire)
        assertEquals(37, reconnect.endlessCheckpoint?.currentWave)
        assertEquals(2.6f, reconnect.endlessCheckpoint?.waveCooldownRemainingSec ?: 0f, 0.05f)

        val restoredEndless = GameEngine(selectedEmpire = EmpireType.ALIEN, gameMode = GameMode.ENDLESS_SURVIVAL)
        restoredEndless.restoreFromEndlessCheckpoint(reconnect.endlessCheckpoint!!)
        assertEquals(37, restoredEndless.currentWave)
        assertEquals(BossEncounterState.WAVE_COOLDOWN, restoredEndless.bossEncounterState)
        assertEquals(3, restoredEndless.hudState.value.nextWaveCountdownSec)

        // 3. MainMenuScreen NEW GAME button + confirmation dialog (Cancel preserves; Confirm triggers reset)
        var newGameConfirmedCount = 0
        composeRule.setContent {
            MyApplicationTheme {
                MainMenuScreen(
                    profile = PlayerProfile(),
                    onPlayWar = {},
                    onEmpireCampaign = {},
                    onEndlessBattle = {},
                    onGarage = {},
                    onWeaponsUpgrades = {},
                    onWarCommand = {},
                    onLeaderboard = {},
                    onSettings = {},
                    resumeCheckpoint = loadedSortie,
                    endlessResumeCheckpoint = wave37Checkpoint,
                    highestUnlockedEmpire = EmpireType.ORC,
                    highestStageNumber = 3,
                    endlessRecord = EndlessSurvivalRecord(highestWave = 37, totalRegularKills = 278),
                    hasSavedProgress = true,
                    onNewGame = { newGameConfirmedCount++ }
                )
            }
        }

        // Open dialog and press Cancel -> progress remains untouched
        composeRule.onNodeWithTag("menu_new_game").performScrollTo().performClick()
        composeRule.onNodeWithTag("new_game_confirm_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("cancel_new_game_button").performClick()
        assertEquals(0, newGameConfirmedCount)
        assertNotNull(manager.loadCheckpoint(uid))
        assertNotNull(manager.loadEndlessCheckpoint(uid, EmpireType.ALIEN))

        // Open dialog and press Confirm -> invokes onNewGame and resetForNewGame clears local checkpoints back to Stage 1
        composeRule.onNodeWithTag("menu_new_game").performScrollTo().performClick()
        composeRule.onNodeWithTag("confirm_new_game_button").performClick()
        assertEquals(1, newGameConfirmedCount)

        manager.resetForNewGame(uid)
        assertNull(manager.loadCheckpoint(uid))
        assertNull(manager.loadEndlessCheckpoint(uid, EmpireType.ALIEN))
        assertNull(manager.loadActiveFlightSession(uid))
        assertEquals(EmpireType.DRAGON, manager.getHighestUnlockedEmpire(null, uid))
    }
}
