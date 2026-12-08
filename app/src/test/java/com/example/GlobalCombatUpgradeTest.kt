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
import com.example.game.network.CampaignProgressionManager
import com.example.game.network.EndlessCheckpoint
import com.example.game.network.EndlessSurvivalRecord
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
            val endlessEngine = GameEngine(selectedEmpire = empire, gameMode = GameMode.ENDLESS_SURVIVAL)
            endlessEngine.player.isAutoFiring = false
            repeat(155) {
                endlessEngine.player.invulnerableTimer = 1.0f
                endlessEngine.update(0.10f)
            }
            assertEquals(BossEncounterState.NORMAL_WAVE, endlessEngine.bossEncounterState)
            assertTrue("${empire.name} Endless must spawn initial formation", endlessEngine.enemies.size >= 4)

            val minX = endlessEngine.enemies.minOf { it.pos.x }
            val maxX = endlessEngine.enemies.maxOf { it.pos.x }
            val spanX = maxX - minX
            assertTrue("${empire.name} Endless formation must span wide battlefield width (span=$spanX)", spanX >= 45f)

            val distinctRows = endlessEngine.enemies.map { it.formationRow }.toSet()
            assertTrue("${empire.name} Endless formation must use multiple staggered rows ($distinctRows)", distinctRows.size >= 2)

            val entryTimers = endlessEngine.enemies.map { it.incomingEntryTimer }.toSet()
            assertTrue("${empire.name} Endless entry timers must be staggered ($entryTimers)", entryTimers.size >= 2)

            for (i in endlessEngine.enemies.indices) {
                val a = endlessEngine.enemies[i]
                val distPlayer = hypot(a.pos.x - endlessEngine.player.pos.x, a.pos.y - endlessEngine.player.pos.y)
                assertTrue(
                    "${empire.name} enemy ${a.id} must maintain safe standoff (dist=$distPlayer)",
                    distPlayer >= 11.5f
                )
                for (j in i + 1 until endlessEngine.enemies.size) {
                    val b = endlessEngine.enemies[j]
                    val pairDist = hypot(a.pos.x - b.pos.x, a.pos.y - b.pos.y)
                    assertTrue(
                        "${empire.name} enemies ${a.id} & ${b.id} must not overlap or stack (dist=$pairDist)",
                        pairDist >= GameEngine.MIN_AIRCRAFT_SEPARATION - 0.5f
                    )
                }
            }
        }
    }

    @Test
    fun task2_distributedTheaterLaneAI_preventsClusteringAroundMovingPlayerAcrossEmpires() {
        for (empire in EmpireType.entries) {
            val engine = GameEngine(selectedEmpire = empire, gameMode = GameMode.ENDLESS_SURVIVAL)
            engine.player.isAutoFiring = false
            repeat(155) {
                engine.player.invulnerableTimer = 1.0f
                engine.update(0.10f)
            }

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
    fun task3_fourSecondWaveCooldown_worksInEndless_pausesCleanly_andRendersHudBanner() {
        // 1. Endless Mode 4-second wave clear cooldown + pause freezing
        val endless = GameEngine(selectedEmpire = EmpireType.ORC, gameMode = GameMode.ENDLESS_SURVIVAL)
        endless.player.isAutoFiring = false
        repeat(155) {
            endless.player.invulnerableTimer = 1.0f
            endless.update(0.10f)
        }
        assertEquals(1, endless.currentWave)
        assertTrue(endless.enemies.isNotEmpty())

        // Clear Wave 1
        endless.enemies.forEach { it.health = 0f }
        endless.player.invulnerableTimer = 1.0f
        endless.update(0.10f)

        assertEquals(BossEncounterState.WAVE_COOLDOWN, endless.bossEncounterState)
        assertTrue(endless.hudState.value.isWaveCooldownActive)
        assertEquals(4, endless.hudState.value.nextWaveCountdownSec)
        assertTrue(endless.enemies.isEmpty())

        // Verify pause freezes cooldown countdown completely
        endless.isPaused = true
        repeat(20) { endless.update(0.10f) }
        assertEquals(BossEncounterState.WAVE_COOLDOWN, endless.bossEncounterState)
        assertEquals(4, endless.hudState.value.nextWaveCountdownSec)
        endless.isPaused = false

        // Step 1.1s -> countdown shows 3; still zero enemies
        repeat(11) {
            endless.player.invulnerableTimer = 1.0f
            endless.update(0.10f)
            assertTrue("Endless must NOT spawn enemies during cooldown", endless.enemies.isEmpty())
        }
        assertEquals(3, endless.hudState.value.nextWaveCountdownSec)

        // Step 1.0s -> countdown shows 2
        repeat(10) {
            endless.player.invulnerableTimer = 1.0f
            endless.update(0.10f)
        }
        assertEquals(2, endless.hudState.value.nextWaveCountdownSec)

        // Step 1.0s -> countdown shows 1
        repeat(10) {
            endless.player.invulnerableTimer = 1.0f
            endless.update(0.10f)
        }
        assertEquals(1, endless.hudState.value.nextWaveCountdownSec)

        // Complete final 1.0s -> transitions to Wave 2 and spawns new formation
        repeat(10) {
            endless.player.invulnerableTimer = 1.0f
            endless.update(0.10f)
        }
        assertEquals(BossEncounterState.NORMAL_WAVE, endless.bossEncounterState)
        assertFalse(endless.hudState.value.isWaveCooldownActive)
        assertNull(endless.hudState.value.nextWaveCountdownSec)
        assertEquals(2, endless.currentWave)
        assertTrue("Wave 2 must spawn enemies after 4s cooldown", endless.enemies.isNotEmpty())

        // 2. Compose HUD Banner check during cooldown (no overlap with pause_button / joystick)
        val cooldownEngine = GameEngine(selectedEmpire = EmpireType.DRAGON, gameMode = GameMode.ENDLESS_SURVIVAL)
        repeat(155) {
            cooldownEngine.player.invulnerableTimer = 1.0f
            cooldownEngine.update(0.10f)
        }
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

        val engine = GameEngine(selectedEmpire = EmpireType.ALIEN, gameMode = GameMode.ENDLESS_SURVIVAL)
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
        assertTrue("Endless auto-scroll must move helicopter forward ($autoDist)", autoDist in 5.8f..7.2f)
        assertEquals(startX, engine.player.pos.x, 0.05f)
        assertEquals("Manual velocity remains zero during pure auto-scroll", 0f, engine.player.velocity.y, 0.01f)

        // Diagonal input stays normalized and reverses smoothly
        val flight = GameEngine(selectedEmpire = EmpireType.HUMAN, gameMode = GameMode.ENDLESS_SURVIVAL)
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
    fun task7_and_task8_endlessWave37CooldownCheckpoint_offlineReconnect_andFourEmpireSelectorMenu() {
        val manager = CampaignProgressionManager(prefs = null, nowProvider = { 5_000_000L })
        val uid = "pilot_global_test"

        // 1. Endless Wave 37 + cooldown offline break -> reconnect resumes exact Wave 37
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
            waveCooldownRemainingSec = 2.6f
        )
        manager.saveEndlessCheckpoint(uid, wave37Checkpoint)
        manager.saveActiveFlightSession(
            uid,
            ActiveFlightSession(
                gameMode = GameMode.ENDLESS_SURVIVAL,
                empire = EmpireType.ALIEN,
                wasInterruptedInBattle = true
            )
        )

        val reconnect = StageContinuationResolver.resolveInterruptedReconnect(
            uid = uid,
            session = manager.loadActiveFlightSession(uid)!!,
            progressionManager = manager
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

        // 2. MainMenuScreen displays all 4 unlocked empire selectors, Continue Endless, and Deploy Endless
        var selectedEmp = EmpireType.DRAGON
        var deployedEmp: EmpireType? = null
        var continued = false
        composeRule.setContent {
            MyApplicationTheme {
                MainMenuScreen(
                    profile = PlayerProfile(),
                    selectedEmpire = selectedEmp,
                    onSelectEmpire = { selectedEmp = it },
                    onDeployEndless = { deployedEmp = it },
                    onEndlessBattle = {},
                    onGarage = {},
                    onWeaponsUpgrades = {},
                    onLeaderboard = {},
                    onSettings = {},
                    endlessResumeCheckpoint = wave37Checkpoint,
                    checkpointsByEmpire = mapOf(EmpireType.ALIEN to wave37Checkpoint),
                    onContinueEndless = { continued = true },
                    endlessRecord = EndlessSurvivalRecord(highestWave = 37, totalRegularKills = 278)
                )
            }
        }

        for (empire in EmpireType.entries) {
            composeRule.onNodeWithTag("menu_select_empire_${empire.name}").performScrollTo().assertIsDisplayed()
        }
        composeRule.onNodeWithTag("menu_select_empire_HUMAN").performScrollTo().performClick()
        assertEquals(EmpireType.HUMAN, selectedEmp)

        composeRule.onNodeWithTag("menu_deploy_endless").performScrollTo().assertIsDisplayed().performClick()
        assertNotNull(deployedEmp)

        composeRule.onNodeWithTag("menu_continue_endless").performScrollTo().assertIsDisplayed().performClick()
        assertTrue(continued)
    }
}
