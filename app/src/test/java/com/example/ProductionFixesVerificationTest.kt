package com.example

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.game.ads.AdConsentManager
import com.example.game.ads.AdMobManager
import com.example.game.ads.UpperGameplayBannerDock
import com.example.game.engine.GameEngine
import com.example.game.engine.GameMode
import com.example.game.model.EmpireType
import com.example.game.model.PlayerProfile
import com.example.game.network.EmpireEndlessCloudStats
import com.example.game.network.EndlessCloudStats
import com.example.game.network.EndlessWaveSettlementOutcome
import com.example.game.network.HangarPersistenceManager
import com.example.game.ui.HudOverlay
import com.example.ui.theme.MyApplicationTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.hypot

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-port")
class ProductionFixesVerificationTest {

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
    fun playerProfileDefaultsHaveCleanRecruitStatsWithoutPlaceholderInflation() {
        val profile = PlayerProfile()
        assertEquals("RECRUIT", profile.rank)
        assertEquals(0, profile.battleRating)
        assertEquals(0, profile.totalKills)
        assertEquals(0, profile.highScore)
        assertEquals(0, profile.missionsCompleted)
    }

    @Test
    fun endlessCloudStatsAndSettlementOutcomePreserveCycleKillsAndBossesDefeated() {
        val empStats = EmpireEndlessCloudStats(
            empire = EmpireType.DRAGON,
            highestWave = 9,
            bestSurvivalScore = 42_000,
            totalWavesCompleted = 18,
            totalCreditsEarned = 14_500,
            totalKills = 215,
            bossesDefeated = 2,
            cycleKills = 15
        )
        val cloudStats = EndlessCloudStats(
            highestWave = 9,
            bestSurvivalScore = 42_000,
            totalWavesCompleted = 18,
            totalEndlessCreditsEarned = 14_500,
            totalBossesDefeated = 2,
            empireStats = mapOf(EmpireType.DRAGON to empStats)
        )
        val outcome = EndlessWaveSettlementOutcome(
            alreadyClaimed = false,
            waveNumber = 9,
            empire = "DRAGON",
            nextEmpire = "DRAGON",
            creditsAwarded = 500,
            scoreAwarded = 3_200,
            newTotalCredits = 2_500,
            sessionScore = 42_000,
            highestWave = 9,
            bestSurvivalScore = 42_000,
            bossesDefeated = 2,
            cycleKills = 15
        )

        assertEquals(2, cloudStats.totalBossesDefeated)
        assertEquals(15, cloudStats.empireStats.getValue(EmpireType.DRAGON).cycleKills)
        assertEquals(2, outcome.bossesDefeated)
        assertEquals(15, outcome.cycleKills)
    }

    @Test
    fun hangarLocalBonusCreditsSurviveReloadsWhenPositive() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("prod_fix_hangar_${System.nanoTime()}", Context.MODE_PRIVATE)
        val manager = HangarPersistenceManager(prefs)
        val uid = "pilot_bonus_sync"

        manager.addLocalBonusCredits(uid, 1250)
        val reloaded = HangarPersistenceManager(prefs).loadState(uid)
        assertEquals(1250, reloaded.localBonusCredits)
    }

    @Test
    fun endlessEnemiesDistributeAcrossLeftAndRightOfShiftedPlayerAndMaintainSpacing() {
        val engine = GameEngine(selectedEmpire = EmpireType.DRAGON, gameMode = GameMode.ENDLESS_SURVIVAL)
        engine.player.pos.x = 52f
        engine.player.invulnerableTimer = 30f

        // Advance past initial 15s exploration into active Wave 1 spawning (~18s total)
        repeat(360) {
            engine.player.invulnerableTimer = 30f
            engine.player.pos.x = 52f
            engine.update(0.05f)
        }

        val activeAir = engine.enemies.filter { it.health > 0f && !it.isGroundUnit }
        assertTrue("Expected multiple air enemies in active Endless wave (found ${activeAir.size})", activeAir.size >= 4)

        val leftOfPlayer = activeAir.count { it.pos.x < engine.player.pos.x }
        val rightOfPlayer = activeAir.count { it.pos.x > engine.player.pos.x }
        assertTrue("Expected enemies on left side of player (left=$leftOfPlayer, right=$rightOfPlayer)", leftOfPlayer >= 1)
        assertTrue("Expected enemies on right side of player (left=$leftOfPlayer, right=$rightOfPlayer)", rightOfPlayer >= 1)

        var minPairDist = Float.MAX_VALUE
        for (i in activeAir.indices) {
            for (j in i + 1 until activeAir.size) {
                val dist = hypot(
                    (activeAir[i].pos.x - activeAir[j].pos.x).toDouble(),
                    (activeAir[i].pos.y - activeAir[j].pos.y).toDouble()
                ).toFloat()
                if (dist < minPairDist) minPairDist = dist
            }
        }
        assertTrue(
            "Expected live aircraft separation >= 12.0 world units, was $minPairDist",
            minPairDist >= 12.0f
        )
    }

    @Test
    fun bannerDockHandleMeets48dpAccessibilityTargetWithoutOverlappingHud() {
        val engine = GameEngine(selectedEmpire = EmpireType.HUMAN, gameMode = GameMode.ENDLESS_SURVIVAL)
        engine.update(0.05f)
        composeRule.setContent {
            val hud by engine.hudState.collectAsState()
            MyApplicationTheme {
                Column(modifier = Modifier.fillMaxSize()) {
                    UpperGameplayBannerDock(
                        isBannerVisible = true,
                        onSetBannerVisible = {},
                        modifier = Modifier.fillMaxWidth()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        HudOverlay(
                            hudState = hud,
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
        composeRule.onNodeWithTag("banner_dock_handle").assertIsDisplayed()
        val handleBounds = composeRule.onNodeWithTag("banner_dock_handle").getBoundsInRoot()
        val handleHeight = handleBounds.bottom - handleBounds.top
        assertTrue(
            "Banner dock toggle height ($handleHeight) must be >= 48.dp",
            handleHeight >= 47.5.dp
        )

        val dockBounds = composeRule.onNodeWithTag("movable_banner_dock").getBoundsInRoot()
        val heartsBounds = composeRule.onNodeWithTag("hud_health_hearts").getBoundsInRoot()
        val pauseBounds = composeRule.onNodeWithTag("pause_button").getBoundsInRoot()
        assertTrue(
            "Banner dock bottom (${dockBounds.bottom}) must stay above HUD hearts (${heartsBounds.top})",
            dockBounds.bottom <= heartsBounds.top + 1.dp
        )
        assertTrue(
            "Banner dock bottom (${dockBounds.bottom}) must stay above HUD pause (${pauseBounds.top})",
            dockBounds.bottom <= pauseBounds.top + 1.dp
        )
    }
}
