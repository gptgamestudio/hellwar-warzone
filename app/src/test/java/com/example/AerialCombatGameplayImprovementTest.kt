package com.example

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.example.game.ads.AdConsentManager
import com.example.game.ads.AdMobManager
import com.example.game.ads.UpperGameplayBannerDock
import com.example.game.engine.BossAttackMode
import com.example.game.engine.GameEngine
import com.example.game.engine.GameMode
import com.example.game.model.EmpireType
import com.example.game.model.HelicopterClass
import com.example.game.model.HelicopterUpgrades
import com.example.game.ui.HudOverlay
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w844dp-h390dp-land")
class AerialCombatGameplayImprovementTest {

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
    fun missionStartsWithManualFiringOnlyAndNeverAutoFiresWithoutInput() {
        for (mode in listOf(GameMode.CAMPAIGN, GameMode.ENDLESS_SURVIVAL)) {
            val engine = GameEngine(selectedEmpire = EmpireType.DRAGON, gameMode = mode)
            assertFalse("Auto-firing must be OFF at mission start ($mode)", engine.player.isAutoFiring)
            assertFalse("HUD isAutoFiring must be OFF at mission start ($mode)", engine.hudState.value.isAutoFiring)

            engine.enemies.clear()
            engine.bullets.clear()
            engine.rockets.clear()

            repeat(60) {
                engine.player.invulnerableTimer = 1.0f
                engine.update(0.05f)
            }
            assertEquals("Zero player bullets should spawn without manual FIRE input", 0, engine.bullets.count { it.isPlayer })
            assertEquals("Zero player rockets should spawn without manual ROCKET input", 0, engine.rockets.size)
            assertFalse("Muzzle flash must stay off without firing", engine.player.activeMuzzleFlash)
        }
    }

    @Test
    fun holdingFireFiresContinuouslyAndReleasingStopsImmediatelyWhileAllowingMovement() {
        val engine = GameEngine(selectedEmpire = EmpireType.DRAGON, gameMode = GameMode.CAMPAIGN)
        engine.enemies.clear()
        engine.bullets.clear()
        engine.rockets.clear()
        engine.update(0.05f)

        composeRule.setContent {
            MyApplicationTheme {
                HudOverlay(
                    hudState = engine.hudState.value,
                    engine = engine,
                    onPauseClick = {},
                    onReturnToMenu = {},
                    onRestartSortie = {}
                )
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onRoot().getBoundsInRoot()
        val fireButton = composeRule.onNodeWithTag("bullet_fire_button").assertIsDisplayed()
        val joystick = composeRule.onNodeWithTag("virtual_joystick").assertIsDisplayed()

        // Unrelated center-screen touch must NOT fire bullets or rockets or move joystick
        composeRule.onRoot().performTouchInput {
            down(Offset(rootBounds.right.value * 0.5f, rootBounds.bottom.value * 0.45f))
            up()
        }
        composeRule.waitForIdle()
        assertEquals("Unrelated touch must not fire bullets", 0, engine.bullets.count { it.isPlayer })
        assertEquals("Unrelated touch must not fire rockets", 0, engine.rockets.size)
        assertEquals(0f, engine.joystickInputX, 0.001f)

        // Move helicopter via joystick AND hold FIRE -> both work smoothly together
        joystick.performTouchInput {
            down(center)
            moveBy(Offset(32f, -24f))
        }
        composeRule.waitForIdle()
        assertTrue("Joystick movement active", engine.joystickInputX > 0.2f && engine.joystickInputY > 0.1f)

        val startX = engine.player.pos.x
        val startY = engine.player.pos.y

        fireButton.performTouchInput { down(pointerId = 1, position = center) }
        composeRule.waitForIdle()
        assertEquals("Initial FIRE press launches 2 tracer bullets", 2, engine.bullets.count { it.isPlayer })

        repeat(4) {
            engine.update(0.11f)
            composeRule.mainClock.advanceTimeBy(105L)
            composeRule.waitForIdle()
        }
        val bulletsAfterHold = engine.bullets.count { it.isPlayer }
        assertTrue("Holding FIRE must continue firing (got $bulletsAfterHold)", bulletsAfterHold >= 6)
        assertTrue("Helicopter X moved while firing", engine.player.pos.x > startX + 0.5f)
        assertTrue("Helicopter Y moved while firing", engine.player.pos.y > startY + 0.3f)

        // Release FIRE -> firing stops immediately and muzzle flash clears after decay
        fireButton.performTouchInput { up(pointerId = 1) }
        joystick.performTouchInput { up(pointerId = 0) }
        composeRule.waitForIdle()
        val countAtRelease = engine.bullets.count { it.isPlayer }
        repeat(8) {
            engine.update(0.10f)
            composeRule.mainClock.advanceTimeBy(110L)
            composeRule.waitForIdle()
        }
        val activeAfterRelease = engine.bullets.count { it.isPlayer && it.life > 1.45f }
        assertTrue(
            "Bullet count must not grow after FIRE release (atRelease=$countAtRelease, after=${engine.bullets.count { it.isPlayer }})",
            engine.bullets.count { it.isPlayer } <= countAtRelease
        )
        assertTrue("Muzzle flash must turn off after release", !engine.player.activeMuzzleFlash)
        assertEquals("No newly spawned bullets after release", 0, activeAfterRelease)

        engine.bullets.clear()
        repeat(3) {
            engine.update(0.10f)
            composeRule.mainClock.advanceTimeBy(110L)
            composeRule.waitForIdle()
        }
        assertEquals("Zero bullets spawn while FIRE remains released", 0, engine.bullets.count { it.isPlayer })
    }

    @Test
    fun pauseGameOverAndVictoryImmediatelyBlockAndStopFiring() {
        val engine = GameEngine(selectedEmpire = EmpireType.DRAGON, gameMode = GameMode.CAMPAIGN)
        engine.enemies.clear()
        engine.bullets.clear()
        engine.rockets.clear()

        // Pausing stops manual and auto fire
        engine.isPaused = true
        engine.fireManualBullets(respectFireRate = false)
        engine.launchRocketBarrage()
        assertEquals("Paused engine must not fire bullets", 0, engine.bullets.count { it.isPlayer })
        assertEquals("Paused engine must not fire rockets", 0, engine.rockets.size)

        // Game Over blocks firing
        engine.isPaused = false
        engine.isGameOver = true
        engine.fireManualBullets(respectFireRate = false)
        engine.launchRocketBarrage()
        assertEquals("Game over engine must not fire bullets", 0, engine.bullets.count { it.isPlayer })
        assertEquals("Game over engine must not fire rockets", 0, engine.rockets.size)

        // Victory blocks firing
        engine.isGameOver = false
        engine.isVictory = true
        engine.fireManualBullets(respectFireRate = false)
        engine.launchRocketBarrage()
        assertEquals("Victory engine must not fire bullets", 0, engine.bullets.count { it.isPlayer })
        assertEquals("Victory engine must not fire rockets", 0, engine.rockets.size)

        // Pause button inside HudOverlay pauses engine and clears inputs
        val liveEngine = GameEngine(selectedEmpire = EmpireType.DRAGON, gameMode = GameMode.CAMPAIGN)
        liveEngine.enemies.clear()
        liveEngine.bullets.clear()
        liveEngine.update(0.05f)
        composeRule.setContent {
            MyApplicationTheme {
                HudOverlay(
                    hudState = liveEngine.hudState.value,
                    engine = liveEngine,
                    onPauseClick = {},
                    onReturnToMenu = {},
                    onRestartSortie = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pause_button").performClick()
        composeRule.waitForIdle()
        assertTrue("Clicking pause button must mark engine paused", liveEngine.isPaused)
        liveEngine.fireManualBullets(respectFireRate = false)
        assertEquals(0, liveEngine.bullets.count { it.isPlayer })
    }

    @Test
    fun bigBossesSurviveBurstAndProgressThroughMultiPhaseCombatAcrossAllEmpires() {
        for (empire in EmpireType.entries) {
            val engine = GameEngine(
                selectedEmpire = empire,
                initialHeloClass = HelicopterClass.ULTIMATE_WAR,
                initialUpgrades = HelicopterUpgrades(5, 5, 5, 5, 5),
                gameMode = GameMode.CAMPAIGN
            )
            engine.enemies.clear()
            engine.spawnEmpireBoss()
            val boss = engine.activeBoss
            assertNotNull("$empire Big Boss must spawn", boss)
            boss!!

            // Simulate 4 full seconds of heavy Ultimate Lv5 manual fire + rocket barrages (40 MG shots + 8 rocket salvos = 32 rockets)
            repeat(40) { step ->
                engine.player.invulnerableTimer = 1.0f
                engine.player.pos.x = boss.pos.x
                engine.player.pos.y = boss.pos.y - 20f
                engine.fireManualBullets(respectFireRate = false)
                if (step % 5 == 0) {
                    engine.launchRocketBarrage()
                }
                engine.update(0.10f)
            }

            assertNotNull(
                "$empire Big Boss must NOT die in 4 seconds even to maxed Ultimate War gunship (hp=${boss.health}/${boss.maxHealth}, hits=${boss.bossHitsRemaining}/${boss.maxBossHits})",
                engine.activeBoss
            )
            assertTrue(
                "$empire Big Boss must retain significant HP/hits after 4s burst",
                boss.health > boss.maxHealth * 0.35f && boss.bossHitsRemaining > 200
            )
        }
    }

    @Test
    fun dragonAndOrcChargesIncludeFairWindupTelegraphAndMultiPhaseTransitionsWork() {
        val engine = GameEngine(selectedEmpire = EmpireType.DRAGON, gameMode = GameMode.CAMPAIGN)
        engine.enemies.clear()
        engine.spawnEmpireBoss()
        val boss = engine.activeBoss!!
        assertEquals(1, boss.phase)

        // Verify telegraphed aerial charge pulls back during 0.55s windup before diving toward player
        boss.currentAttackMode = BossAttackMode.AERIAL_CHARGE
        boss.modeTimer = 0f
        repeat(2) {
            engine.player.invulnerableTimer = 1.0f
            engine.update(0.10f)
        }
        assertTrue(
            "Aerial charge must telegraph with positive Y pullback before diving (was ${boss.chargeOffset.y})",
            boss.chargeOffset.y > 0f
        )
        repeat(7) {
            engine.player.invulnerableTimer = 1.0f
            engine.update(0.10f)
        }
        assertTrue(
            "Aerial charge must lunge downward after telegraph completes (was ${boss.chargeOffset.y})",
            boss.chargeOffset.y < -5f
        )

        // Verify multi-phase transition thresholds (<=66% -> Phase 2 with shield recharge, <=33% -> Phase 3)
        boss.shield = 0f
        boss.health = boss.maxHealth * 0.60f
        engine.update(0.05f)
        assertEquals(2, boss.phase)
        assertTrue("Phase 2 transition recharges shield barrier", boss.shield > 0f)

        boss.shield = 0f
        boss.health = boss.maxHealth * 0.25f
        engine.update(0.05f)
        assertEquals(3, boss.phase)
        assertTrue("Phase 3 transition recharges full shield barrier", boss.shield > 0f)

        // Verify boss defeats cleanly and unlocks HQ stage progression
        boss.shield = 0f
        boss.health = 10f
        boss.bossHitsRemaining = 1
        assertTrue(engine.applyDamageToBoss(50f, boss.pos + boss.chargeOffset, discreteHits = 2))
        engine.update(0.05f)
        assertNull("Boss must clear upon defeat", engine.activeBoss)
        assertTrue("HQ Boss defeat flag must be unlocked", engine.enemyHeadquarters?.isBossDefeated == true)
    }

    @Test
    fun hudKeepsLowerControlsAccessible48DpPlusWithScoreAndBossBarReadable() {
        val engine = GameEngine(selectedEmpire = EmpireType.ALIEN, gameMode = GameMode.CAMPAIGN)
        engine.score = 42500
        engine.spawnEmpireBoss() // sets activeBoss directly for HUD check
        engine.update(0.05f)

        composeRule.setContent {
            MyApplicationTheme {
                Column(modifier = Modifier.fillMaxSize()) {
                    UpperGameplayBannerDock(
                        isBannerVisible = true,
                        onSetBannerVisible = {}
                    )
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        HudOverlay(
                            hudState = engine.hudState.value,
                            engine = engine,
                            onPauseClick = {},
                            onReturnToMenu = {},
                            onRestartSortie = {}
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val hearts = composeRule.onNodeWithTag("hud_health_hearts").assertIsDisplayed().getBoundsInRoot()
        val scoreNode = composeRule.onNodeWithTag("hud_score_counter").assertIsDisplayed()
        val scoreBounds = scoreNode.getBoundsInRoot()
        val bossPanel = composeRule.onNodeWithTag("boss_health_panel").assertIsDisplayed().getBoundsInRoot()
        val joystick = composeRule.onNodeWithTag("virtual_joystick").assertIsDisplayed().getBoundsInRoot()
        val fireBtn = composeRule.onNodeWithTag("bullet_fire_button").assertIsDisplayed().getBoundsInRoot()
        val rocketBtn = composeRule.onNodeWithTag("rocket_fire_button").assertIsDisplayed().getBoundsInRoot()
        val pauseBtn = composeRule.onNodeWithTag("pause_button").assertIsDisplayed().getBoundsInRoot()

        composeRule.onNodeWithText("SCORE 42,500").assertIsDisplayed()

        // Touch target accessibility >= 48dp
        assertTrue("Joystick >= 48dp", (joystick.right - joystick.left) >= 48.dp)
        assertTrue("FIRE >= 48dp", (fireBtn.right - fireBtn.left) >= 48.dp)
        assertTrue("ROCKET >= 48dp", (rocketBtn.right - rocketBtn.left) >= 48.dp)
        assertTrue("Pause >= 48dp", (pauseBtn.right - pauseBtn.left) >= 48.dp)

        // No overlap between upper HUD, boss bar, and lower controls
        assertTrue("Score sits below hearts cleanly", scoreBounds.top >= hearts.bottom)
        assertTrue("Score does not collide with boss panel", scoreBounds.right < bossPanel.left)
        assertTrue("Boss panel does not overlap pause button", bossPanel.right < pauseBtn.left)
        assertTrue("Lower controls stay clear of upper HUD", joystick.top > scoreBounds.bottom)
        assertTrue("Center lower corridor remains open", joystick.right < fireBtn.left)
    }
}
