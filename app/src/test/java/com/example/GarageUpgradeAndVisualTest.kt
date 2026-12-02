package com.example

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.game.ads.AdConsentManager
import com.example.game.ads.AdMobManager
import com.example.game.engine.GameEngine
import com.example.game.engine.Renderer3D
import com.example.game.model.EmpireType
import com.example.game.model.HelicopterClass
import com.example.game.model.HelicopterSkin
import com.example.game.model.PlayerProfile
import com.example.game.network.GlobalCampaignState
import com.example.game.network.LeaderboardRecord
import com.example.game.ui.GarageScreen
import com.example.game.ui.LeaderboardScreen
import com.example.game.ui.UpgradeType
import com.example.ui.theme.MyApplicationTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GarageUpgradeAndVisualTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun setUp() {
        AdConsentManager.resetForTest()
        AdMobManager.resetForTest()
        AdConsentManager.setConsentStateForTest(
            canRequestAds = false,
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
    fun garageScreen_opensUpgradesTabShowsLockedBannerAndJumpsToFleet() {
        val profile = PlayerProfile(
            credits = 20_000,
            selectedHelicopterClass = HelicopterClass.SCOUT
        )

        composeRule.setContent {
            MyApplicationTheme {
                GarageScreen(
                    profile = profile,
                    onProfileUpdated = {},
                    onBack = {},
                    initialTab = 1,
                    enablePreviewAnimation = false
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("upgrade_engine").performScrollTo().assertIsDisplayed()

        // Switch to Fleet tab, inspect locked HEAVY_GUNSHIP, then switch back to Upgrades
        composeRule.onNodeWithTag("tab_fleet").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("helo_card_${HelicopterClass.HEAVY_GUNSHIP.id}")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("tab_upgrades").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("locked_upgrade_banner").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("AIRFRAME LOCKED — UNLOCK IN FLEET TAB")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("go_to_fleet_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        // Back on Fleet tab: unlock button for Heavy Gunship should be visible
        composeRule.onNodeWithTag("unlock_btn_${HelicopterClass.HEAVY_GUNSHIP.id}")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun garageScreen_invokesCloudHangarCallbacksForUnlockUpgradeAndSkin() {
        var unlockedClass: HelicopterClass? = null
        var upgradedPair: Pair<HelicopterClass, UpgradeType>? = null
        var equippedPair: Pair<HelicopterClass, HelicopterSkin>? = null

        val profile = PlayerProfile(
            credits = 30_000,
            selectedHelicopterClass = HelicopterClass.SCOUT
        )

        composeRule.setContent {
            MyApplicationTheme {
                GarageScreen(
                    profile = profile,
                    onProfileUpdated = {},
                    onBack = {},
                    quarantineNotice = "Legacy records preserved.",
                    onUnlockHelicopterAsync = { cls, onDone ->
                        unlockedClass = cls
                        onDone(true, "UNLOCKED")
                    },
                    onUpgradeComponentAsync = { cls, cat, onDone ->
                        upgradedPair = cls to cat
                        onDone(true, "UPGRADED")
                    },
                    onEquipLoadoutAsync = { cls, skin, onDone ->
                        equippedPair = cls to skin
                        onDone(true, "EQUIPPED")
                    },
                    enablePreviewAnimation = false
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("hangar_quarantine_notice").performScrollTo().assertIsDisplayed()

        // 1. Unlock Heavy Gunship via cloud callback
        composeRule.onNodeWithTag("unlock_btn_${HelicopterClass.HEAVY_GUNSHIP.id}")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(HelicopterClass.HEAVY_GUNSHIP, unlockedClass)

        // 2. Upgrade Engine on unlocked Scout via cloud callback
        composeRule.onNodeWithTag("tab_upgrades").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("upgrade_engine").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertNotNull(upgradedPair)
        assertEquals(UpgradeType.ENGINE, upgradedPair!!.second)

        // 3. Equip Desert Mirage skin via cloud callback
        composeRule.onNodeWithTag("tab_paints").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("skin_${HelicopterSkin.MILITARY_CAMO.id}")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertNotNull(equippedPair)
        assertEquals(HelicopterSkin.MILITARY_CAMO, equippedPair!!.second)
    }

    @Test
    fun leaderboardScreen_rendersGlobalTop5PilotsYouBadgeAndRefreshAction() {
        var refreshCount = 0
        val top5 = listOf(
            LeaderboardRecord(id = "u1", callsign = "ACE-ONE", highScore = 950_000, totalBarracksDestroyed = 200, hqClearedCount = 4),
            LeaderboardRecord(id = "u_me", callsign = "VIPER-7", highScore = 710_000, totalBarracksDestroyed = 152, hqClearedCount = 3),
            LeaderboardRecord(id = "u3", callsign = "GHOST-3", highScore = 540_000, totalBarracksDestroyed = 110, hqClearedCount = 2),
            LeaderboardRecord(id = "u4", callsign = "TITAN-4", highScore = 320_000, totalBarracksDestroyed = 64, hqClearedCount = 1),
            LeaderboardRecord(id = "u5", callsign = "ROOKIE-5", highScore = 120_000, totalBarracksDestroyed = 20, hqClearedCount = 0)
        )

        composeRule.setContent {
            MyApplicationTheme {
                LeaderboardScreen(
                    profile = PlayerProfile(callsign = "VIPER-7"),
                    campaignState = GlobalCampaignState(
                        authenticatedUserId = "u_me",
                        highScore = 710_000,
                        isServerConnected = true
                    ),
                    onBack = {},
                    onFetchTopLeaderboard = {
                        refreshCount++
                        Result.success(top5)
                    },
                    initialTopLeaderboard = top5
                )
            }
        }
        composeRule.waitForIdle()

        val listNode = composeRule.onNodeWithTag("leaderboard_scroll_list")
        listNode.performScrollToNode(androidx.compose.ui.test.hasText("GLOBAL TOP 5 PILOTS"))
        composeRule.onNodeWithText("GLOBAL TOP 5 PILOTS").assertIsDisplayed()

        listNode.performScrollToNode(androidx.compose.ui.test.hasTestTag("leaderboard_rank_row_1"))
        composeRule.onNodeWithTag("leaderboard_rank_row_1").assertIsDisplayed()
        composeRule.onNodeWithText("ACE-ONE").assertIsDisplayed()

        listNode.performScrollToNode(androidx.compose.ui.test.hasTestTag("leaderboard_rank_row_2"))
        composeRule.onNodeWithText("YOU").assertIsDisplayed()

        listNode.performScrollToNode(androidx.compose.ui.test.hasTestTag("leaderboard_rank_row_5"))
        composeRule.onNodeWithTag("leaderboard_rank_row_5").assertIsDisplayed()

        composeRule.onNodeWithTag("leaderboard_refresh_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, refreshCount)
    }

    @Test
    fun renderer3D_smokeRendersAllEmpiresHelicopterClassesAndSkins() {
        val renderer = Renderer3D()
        val nativeBitmap = android.graphics.Bitmap.createBitmap(
            320,
            240,
            android.graphics.Bitmap.Config.ARGB_8888
        )
        val imageBitmap = nativeBitmap.asImageBitmap()
        val canvas = Canvas(imageBitmap)
        val drawScope = CanvasDrawScope()
        val density = Density(1f)

        var renderCount = 0
        for (empire in EmpireType.entries) {
            for (heloClass in HelicopterClass.entries) {
                for (skin in HelicopterSkin.entries) {
                    val engine = GameEngine(
                        selectedEmpire = empire,
                        initialHeloClass = heloClass,
                        initialSkin = skin
                    )
                    drawScope.draw(density, LayoutDirection.Ltr, canvas, Size(320f, 240f)) {
                        renderer.render(this, engine, size.width, size.height)
                    }
                    renderCount++
                }
            }
        }
        assertEquals(80, renderCount)
    }

    @Test
    fun renderer3D_smokeRendersAltitudeParallaxAndAllEnemyTypesAcrossEmpires() {
        val renderer = Renderer3D()
        val nativeBitmap = android.graphics.Bitmap.createBitmap(
            640,
            360,
            android.graphics.Bitmap.Config.ARGB_8888
        )
        val imageBitmap = nativeBitmap.asImageBitmap()
        val canvas = Canvas(imageBitmap)
        val drawScope = CanvasDrawScope()
        val density = Density(1f)

        val altitudes = listOf(7.8f, 9.5f, 12.6f)
        var frames = 0
        for (empire in EmpireType.entries) {
            val engine = GameEngine(selectedEmpire = empire)
            engine.spawnEmpireBoss()
            engine.enemies.clear()
            com.example.game.engine.EnemyCategory.entries.forEachIndexed { idx, cat ->
                val isGround = cat != com.example.game.engine.EnemyCategory.ATTACK_HELICOPTER &&
                    cat != com.example.game.engine.EnemyCategory.FIGHTER_AIRCRAFT
                engine.enemies.add(
                    com.example.game.engine.EnemyTarget(
                        id = "E_$idx",
                        empire = empire,
                        category = cat,
                        pos = com.example.game.engine.Vector3D((idx - 3) * 6f, 22f + idx * 3f, if (isGround) 0.1f else 9.5f),
                        velocity = com.example.game.engine.Vector3D(0f, 0f, 0f),
                        health = 100f,
                        maxHealth = 100f,
                        scoreValue = 100,
                        unitName = cat.label,
                        isGroundUnit = isGround,
                        isAlerted = true
                    )
                )
            }
            for ((altIdx, alt) in altitudes.withIndex()) {
                engine.player.pos.z = alt
                engine.camera.x = (altIdx - 1) * 75f
                engine.camera.updateFollow(engine.player.pos.x, engine.player.pos.y, 0.1f, 0f, 0f, alt, 0f)
                drawScope.draw(density, LayoutDirection.Ltr, canvas, Size(640f, 360f)) {
                    renderer.render(this, engine, size.width, size.height)
                }
                frames++
            }
        }
        assertEquals(12, frames)
    }

    @Test
    fun garageScreen_ah64TitanGunshipPurchaseRequires8000Cr_andSupplyAirdropInvokesCallback() {
        var unlockCalls = 0
        var supplyAdCalls = 0
        val insufficientProfile = PlayerProfile(
            credits = 7_999,
            selectedHelicopterClass = HelicopterClass.SCOUT
        )

        composeRule.setContent {
            MyApplicationTheme {
                GarageScreen(
                    profile = insufficientProfile,
                    onProfileUpdated = {},
                    onBack = {},
                    onWatchSupplyAd = { onStatus ->
                        supplyAdCalls++
                        onStatus("SUPPLY DROP CREDITED: +1000 CR")
                    },
                    onUnlockHelicopterAsync = { _, onDone ->
                        unlockCalls++
                        onDone(true, "UNLOCKED")
                    },
                    enablePreviewAnimation = false
                )
            }
        }
        composeRule.waitForIdle()

        // Verify AH-64 TITAN GUNSHIP card & 8000 CR price are displayed
        composeRule.onNodeWithText("AH-64 TITAN GUNSHIP").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("UNLOCK AIRFRAME (8000 CR)").performScrollTo().assertIsDisplayed()

        // Attempting unlock with 7999 CR must block locally and NOT invoke cloud unlock
        composeRule.onNodeWithTag("unlock_btn_${HelicopterClass.HEAVY_GUNSHIP.id}")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(0, unlockCalls)
        composeRule.onNodeWithText("INSUFFICIENT CREDITS: NEED 8000 CR").performScrollTo().assertIsDisplayed()

        // Clicking Supply Airdrop strip invokes callback and displays +1000 CR credit confirmation
        composeRule.onNodeWithTag("garage_rewarded_ad_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1, supplyAdCalls)
        composeRule.onNodeWithText("SUPPLY DROP CREDITED: +1000 CR").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp", sdk = [36])
    fun garageScreen_narrowPortrait_creditsStaySingleLineUnclipped_andBannerDismisses() {
        composeRule.setContent {
            MyApplicationTheme {
                GarageScreen(
                    profile = PlayerProfile(
                        credits = 18_500,
                        selectedHelicopterClass = HelicopterClass.SCOUT
                    ),
                    onProfileUpdated = {},
                    onBack = {},
                    onWatchSupplyAd = { onStatus ->
                        onStatus("CLOUD FUNCTION NOT DEPLOYED (NOT_FOUND) — BACKEND DEPLOYMENT REQUIRED")
                    },
                    enablePreviewAnimation = false
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("MILITARY HANGAR").assertIsDisplayed()
        composeRule.onNodeWithText("WAR CREDITS").assertIsDisplayed()
        val creditsNode = composeRule.onNodeWithTag("credits_display")
        creditsNode.assertIsDisplayed()

        // Verify "18500 CR" fits on a single unclipped line inside the 360dp portrait width
        val creditsBounds = creditsNode.getUnclippedBoundsInRoot()
        assertTrue("Credits pill should render on one line (height=${creditsBounds.height})", creditsBounds.height < 28.dp)
        assertTrue("Credits pill should stay within narrow 360dp viewport (right=${creditsBounds.right})", creditsBounds.right <= 360.dp)
        assertTrue("Credits pill should sit cleanly to the right of title (left=${creditsBounds.left})", creditsBounds.left > 0.dp)

        // Supply Airdrop strip fits cleanly on narrow portrait
        composeRule.onNodeWithTag("garage_rewarded_ad_button").assertIsDisplayed()
        composeRule.onNodeWithText("SUPPLY AIRDROP: +1000 CR").assertIsDisplayed()

        // Trigger status banner and verify dismiss icon removes it
        composeRule.onNodeWithTag("garage_rewarded_ad_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("garage_transaction_message").assertIsDisplayed()
        composeRule.onNodeWithTag("dismiss_transaction_message").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("garage_transaction_message").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp", sdk = [36])
    fun garageScreen_narrowPortrait_largeSevenDigitCreditsStaySingleLine() {
        composeRule.setContent {
            MyApplicationTheme {
                GarageScreen(
                    profile = PlayerProfile(
                        credits = 1_000_000,
                        selectedHelicopterClass = HelicopterClass.SCOUT
                    ),
                    onProfileUpdated = {},
                    onBack = {},
                    enablePreviewAnimation = false
                )
            }
        }
        composeRule.waitForIdle()

        val creditsNode = composeRule.onNodeWithTag("credits_display")
        creditsNode.assertIsDisplayed()
        val bounds = creditsNode.getUnclippedBoundsInRoot()
        assertTrue("7-digit credits must not wrap vertically (height=${bounds.height})", bounds.height < 28.dp)
        assertTrue("7-digit credits must stay inside 360dp viewport (right=${bounds.right})", bounds.right <= 360.dp)
    }

    @Test
    fun renderer3D_hangarShowcaseModeRendersCleanlyWithoutEnemies() {
        val renderer = Renderer3D()
        val nativeBitmap = android.graphics.Bitmap.createBitmap(360, 176, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = Canvas(nativeBitmap.asImageBitmap())
        val drawScope = CanvasDrawScope()
        val engine = GameEngine(
            initialHeloClass = HelicopterClass.SCOUT,
            initialSkin = HelicopterSkin.TACTICAL_BLACK
        ).apply {
            enemies.clear()
            hazards.clear()
            allBarracks.clear()
            bullets.clear()
            rockets.clear()
            missiles.clear()
            particles.clear()
            enemyHeadquarters = null
            activeBoss = null
            camera.y = -22f
            camera.z = 40f
        }

        assertTrue(engine.enemies.isEmpty())
        assertTrue(engine.allBarracks.isEmpty())
        assertEquals(null, engine.enemyHeadquarters)
        assertEquals(null, engine.activeBoss)

        drawScope.draw(Density(1f), LayoutDirection.Ltr, canvas, Size(360f, 176f)) {
            renderer.render(this, engine, size.width, size.height)
        }
    }
}
