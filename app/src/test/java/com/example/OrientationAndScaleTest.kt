package com.example

import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.example.game.ads.AdConsentManager
import com.example.game.ads.AdMobManager
import com.example.game.ads.UpperGameplayBannerDock
import com.example.game.engine.BossCombatEntity
import com.example.game.engine.EndlessBossType
import com.example.game.engine.EnemyCategory
import com.example.game.engine.EnemySpriteAtlas
import com.example.game.engine.EnemyTarget
import com.example.game.engine.GameEngine
import com.example.game.engine.GameMode
import com.example.game.engine.Renderer3D
import com.example.game.engine.Vector3D
import com.example.game.model.EmpireType
import com.example.game.model.HelicopterClass
import com.example.game.ui.GamePlayScreen
import com.example.game.ui.HudOverlay
import com.example.ui.theme.MyApplicationTheme
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w844dp-h390dp-land")
class OrientationAndScaleTest {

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
    fun mainActivity_switchesPortraitAndStrictLandscapeAndLocksAcrossConfigChanges() {
        val context: Context = ApplicationProvider.getApplicationContext()
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId("com.hellwar.game")
                    .setProjectId("demo-heliwar-test")
                    .setApiKey("fake-api-key")
                    .build()
            )
        }

        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val activity = controller.get()
        try {
            // Default menu/auth state is strict Portrait
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, activity.requestedOrientation)

            // Config change outside gameplay keeps Portrait locked
            activity.onConfigurationChanged(Configuration().apply {
                orientation = Configuration.ORIENTATION_LANDSCAPE
            })
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, activity.requestedOrientation)

            // Entering gameplay switches strictly to Landscape (no sensorLandscape)
            activity.updateScreenOrientation(isGameplay = true)
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, activity.requestedOrientation)

            // Sensor/device orientation change during battle must keep strict Landscape
            activity.onConfigurationChanged(Configuration().apply {
                orientation = Configuration.ORIENTATION_PORTRAIT
            })
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, activity.requestedOrientation)

            // Leaving battle restores Portrait
            activity.updateScreenOrientation(isGameplay = false)
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, activity.requestedOrientation)
        } finally {
            controller.destroy()
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w390dp-h844dp-port")
    fun gamePlayScreen_waitsForStableLandscapeViewportBeforeRenderingHud() {
        composeRule.setContent {
            MyApplicationTheme {
                GamePlayScreen(
                    selectedEmpire = EmpireType.DRAGON,
                    gameMode = GameMode.CAMPAIGN,
                    onReturnToMenu = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Upper banner dock mounts immediately while battlefield HUD waits for landscape viewport (width > height)
        composeRule.onNodeWithTag("movable_banner_dock").assertIsDisplayed()
        composeRule.onNodeWithTag("hud_health_hearts").assertDoesNotExist()
        composeRule.onNodeWithTag("virtual_joystick").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w640dp-h360dp-land")
    fun responsiveHudFitsCleanlyIn16By9Landscape() {
        assertResponsiveLandscapeHud()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w844dp-h390dp-land")
    fun responsiveHudFitsCleanlyIn19Point5By9Landscape() {
        assertResponsiveLandscapeHud()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w915dp-h412dp-land")
    fun responsiveHudFitsCleanlyIn20By9Landscape() {
        assertResponsiveLandscapeHud()
    }

    private fun assertResponsiveLandscapeHud() {
        val engine = GameEngine(selectedEmpire = EmpireType.DRAGON, gameMode = GameMode.CAMPAIGN)
        engine.player.lockedTargetId = "target_1"
        engine.player.lockProgress = 1.0f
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

        val rootBounds = composeRule.onRoot().getBoundsInRoot()
        val dockBounds = composeRule.onNodeWithTag("movable_banner_dock").assertIsDisplayed().getBoundsInRoot()
        val heartsBounds = composeRule.onNodeWithTag("hud_health_hearts").assertIsDisplayed().getBoundsInRoot()
        val pauseBounds = composeRule.onNodeWithTag("pause_button").assertIsDisplayed().getBoundsInRoot()
        val joystickBounds = composeRule.onNodeWithTag("virtual_joystick").assertIsDisplayed().getBoundsInRoot()
        val bulletBounds = composeRule.onNodeWithTag("bullet_fire_button").assertIsDisplayed().getBoundsInRoot()
        val rocketBounds = composeRule.onNodeWithTag("rocket_fire_button").assertIsDisplayed().getBoundsInRoot()

        composeRule.onNodeWithTag("tactical_radar_minimap").assertDoesNotExist()
        composeRule.onNodeWithTag("overdrive_button").assertDoesNotExist()
        composeRule.onNodeWithTag("missile_attack_button").assertDoesNotExist()

        // Zero clipping outside viewport bounds
        assertTrue(heartsBounds.left >= rootBounds.left)
        assertTrue(joystickBounds.left >= rootBounds.left)
        assertTrue(joystickBounds.bottom <= rootBounds.bottom)
        assertTrue(pauseBounds.right <= rootBounds.right)
        assertTrue(rocketBounds.right <= rootBounds.right)
        assertTrue(rocketBounds.bottom <= rootBounds.bottom)
        assertTrue(bulletBounds.bottom <= rootBounds.bottom)

        // Banner dock never overlaps HUD controls
        assertTrue(dockBounds.bottom <= heartsBounds.top)
        assertTrue(dockBounds.bottom <= pauseBounds.top)

        // Center battlefield remains completely clear between left and right HUD controls
        assertTrue(heartsBounds.right < pauseBounds.left)
        assertTrue(joystickBounds.right < bulletBounds.left)
        assertTrue(bulletBounds.right < rocketBounds.left)

        // Pause and right-most rocket button align cleanly on the right edge
        assertTrue(abs((pauseBounds.right - rocketBounds.right).value) <= 12f)
    }

    @Test
    fun renderer3D_usesEnlargedCharacterScalesAndRendersAcrossAspectRatios() {
        val renderer = Renderer3D()

        // Player helicopter: 3x original base scales (1.78, 1.64, 1.72, 1.68)
        assertEquals(1.78f * 3.0f, renderer.playerModelScale(HelicopterClass.SCOUT), 0.001f)
        assertEquals(1.64f * 3.0f, renderer.playerModelScale(HelicopterClass.HEAVY_GUNSHIP), 0.001f)
        assertEquals(1.72f * 3.0f, renderer.playerModelScale(HelicopterClass.STEALTH), 0.001f)
        assertEquals(1.68f * 3.0f, renderer.playerModelScale(HelicopterClass.ULTIMATE_WAR), 0.001f)

        // All enemies reduced by exact 50%: air multiplier 1.75f -> 0.875f, ground multiplier 5.0f -> 2.5f
        assertEquals(1.85f * 0.875f, renderer.enemyVisualScale(EnemyCategory.ATTACK_HELICOPTER), 0.001f)
        assertEquals(1.85f * 0.875f, renderer.enemyVisualScale(EnemyCategory.FIGHTER_AIRCRAFT), 0.001f)
        assertEquals(2.45f * 2.5f, renderer.enemyVisualScale(EnemyCategory.INFANTRY_SOLDIER), 0.001f)
        assertEquals(2.35f * 2.5f, renderer.enemyVisualScale(EnemyCategory.ROCKET_SOLDIER), 0.001f)
        assertEquals(2.05f * 2.5f, renderer.enemyVisualScale(EnemyCategory.WATCHTOWER_SNIPER), 0.001f)
        assertEquals(1.95f * 2.5f, renderer.enemyVisualScale(EnemyCategory.AA_TURRET), 0.001f)
        assertEquals(1.85f * 2.5f, renderer.enemyVisualScale(EnemyCategory.MISSILE_LAUNCHER), 0.001f)
        assertEquals(1.85f * 2.5f, renderer.enemyVisualScale(EnemyCategory.GROUND_TANK), 0.001f)

        assertEquals(78f * 0.875f, renderer.enemyHealthBarOffset(EnemyCategory.ATTACK_HELICOPTER), 0.001f)
        assertEquals(74f * 0.875f, renderer.enemyHealthBarOffset(EnemyCategory.FIGHTER_AIRCRAFT), 0.001f)

        val viewports = listOf(1280 to 720, 2340 to 1080, 2400 to 1080)
        val drawScope = CanvasDrawScope()
        val density = Density(1f)

        // Verify rendering across all 4 Empires, Campaign & Endless modes, flagship bosses, and air enemies
        val combinations = listOf(
            EmpireType.DRAGON to GameMode.CAMPAIGN,
            EmpireType.ALIEN to GameMode.ENDLESS_SURVIVAL,
            EmpireType.ORC to GameMode.CAMPAIGN,
            EmpireType.HUMAN to GameMode.ENDLESS_SURVIVAL
        )

        for ((idxEmpire, pair) in combinations.withIndex()) {
            val (w, h) = viewports[idxEmpire % viewports.size]
            val (empire, mode) = pair
            val bitmap = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap.asImageBitmap())
            val engine = GameEngine(selectedEmpire = empire, gameMode = mode)
            engine.spawnEmpireBoss()
            val boss = engine.activeBoss!!
            assertEquals(2.625f, renderer.bossVisualScale(boss), 0.001f)
            assertTrue(
                "Boss health bar offset must scale with 2.625x boss silhouette",
                renderer.bossHealthBarOffset(boss) >= 54f * 2.625f - 0.01f
            )

            engine.enemies.clear()
            listOf(EnemyCategory.ATTACK_HELICOPTER, EnemyCategory.FIGHTER_AIRCRAFT).forEachIndexed { idx, category ->
                engine.enemies.add(
                    EnemyTarget(
                        id = "air_$idx",
                        empire = empire,
                        category = category,
                        pos = Vector3D((idx - 0.5f) * 14f, 20f + idx * 6f, 9.5f),
                        velocity = Vector3D(0f, 0f, 0f),
                        health = 100f,
                        maxHealth = 100f,
                        scoreValue = category.scoreVal,
                        unitName = category.label,
                        isGroundUnit = false,
                        isAlerted = true
                    )
                )
            }
            engine.player.lockedTargetId = "air_0"
            engine.player.lockProgress = 1.0f

            drawScope.draw(density, LayoutDirection.Ltr, canvas, Size(w.toFloat(), h.toFloat())) {
                renderer.render(this, engine, size.width, size.height)
            }
            bitmap.recycle()
        }

        // Verify all EndlessBossType variants also receive exact 50% size reduction (2.625f) and render cleanly
        for (bossType in EndlessBossType.entries) {
            val variantBoss = BossCombatEntity(
                id = "variant_${bossType.name}",
                empire = EmpireType.ORC,
                name = bossType.title,
                pos = Vector3D(0f, 30f, 10.5f),
                health = 1000f,
                maxHealth = 1000f,
                endlessBossType = bossType
            )
            assertEquals(2.625f, renderer.bossVisualScale(variantBoss), 0.001f)
            assertTrue(renderer.bossHealthBarOffset(variantBoss) >= 56f * 2.625f - 0.01f)

            val bitmap = android.graphics.Bitmap.createBitmap(1280, 720, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap.asImageBitmap())
            val engine = GameEngine(selectedEmpire = EmpireType.ORC, gameMode = GameMode.ENDLESS_SURVIVAL)
            engine.activeBoss = variantBoss
            drawScope.draw(density, LayoutDirection.Ltr, canvas, Size(1280f, 720f)) {
                renderer.render(this, engine, size.width, size.height)
            }
            bitmap.recycle()
        }
    }

    @Test
    fun collisionHitboxes_remainUnchangedOnAirSizeReduction() {
        val engine = GameEngine(selectedEmpire = EmpireType.DRAGON, gameMode = GameMode.CAMPAIGN)
        assertEquals(5.8f, engine.enemyHitRadius(EnemyCategory.ATTACK_HELICOPTER), 0.001f)
        assertEquals(5.8f, engine.enemyHitRadius(EnemyCategory.FIGHTER_AIRCRAFT), 0.001f)

        engine.spawnEmpireBoss()
        val boss = engine.activeBoss!!
        val initialShield = boss.shield
        // Impact along expanded 5x wing hull must register cleanly
        assertTrue(engine.applyDamageToBoss(50f, Vector3D(boss.pos.x + 11.5f, boss.pos.y, boss.pos.z)))
        assertTrue(boss.shield < initialShield || boss.health < boss.maxHealth)
    }

    @Test
    fun airOnlySpawning_andFormationSeparation_preventGroundUnitsAndAircraftClustering() {
        val campaignEngine = GameEngine(selectedEmpire = EmpireType.HUMAN, gameMode = GameMode.CAMPAIGN)
        assertTrue(campaignEngine.enemies.isNotEmpty())
        assertTrue(
            "Campaign must only spawn Attack Helicopters and Fighter Aircraft",
            campaignEngine.enemies.all {
                it.category == EnemyCategory.ATTACK_HELICOPTER || it.category == EnemyCategory.FIGHTER_AIRCRAFT
            }
        )

        // Advance Campaign and simulate 4 clustered helicopters starting close together -> smoothly separate
        campaignEngine.player.isAutoFiring = false
        campaignEngine.enemies.clear()
        for (i in 0 until 4) {
            campaignEngine.enemies.add(
                EnemyTarget(
                    id = "cluster_heli_$i",
                    empire = EmpireType.HUMAN,
                    category = EnemyCategory.ATTACK_HELICOPTER,
                    pos = Vector3D((i - 1.5f) * 1.0f, 22f, 9.5f),
                    velocity = Vector3D(0f, 0f, 0f),
                    health = 85f,
                    maxHealth = 85f,
                    scoreValue = 450,
                    unitName = "ATTACK HELICOPTER",
                    isGroundUnit = false,
                    isAlerted = true
                )
            )
        }
        repeat(60) {
            campaignEngine.player.invulnerableTimer = 1.0f
            campaignEngine.update(0.05f)
        }
        val helis = campaignEngine.enemies.filter { it.category == EnemyCategory.ATTACK_HELICOPTER }
        assertTrue("All 4 test helicopters stay active in formation", helis.size >= 4)
        for (i in helis.indices) {
            for (j in i + 1 until helis.size) {
                val dx = helis[i].pos.x - helis[j].pos.x
                val dy = helis[i].pos.y - helis[j].pos.y
                val dist = kotlin.math.sqrt(dx * dx + dy * dy)
                assertTrue(
                    "Attack helicopters must separate smoothly without clustering (dist=$dist)",
                    dist >= 9.0f
                )
            }
        }

        // Simulate 3 Fighter Aircraft starting clustered on approach -> maintain lateral lane spacing
        campaignEngine.enemies.clear()
        for (i in 0 until 3) {
            campaignEngine.enemies.add(
                EnemyTarget(
                    id = "cluster_jet_$i",
                    empire = EmpireType.ALIEN,
                    category = EnemyCategory.FIGHTER_AIRCRAFT,
                    pos = Vector3D((i - 1) * 1.0f, 45f + i * 0.5f, 9.5f),
                    velocity = Vector3D(0f, -26.0f, 0f),
                    health = 65f,
                    maxHealth = 65f,
                    scoreValue = 550,
                    unitName = "FIGHTER AIRCRAFT",
                    isGroundUnit = false,
                    isAlerted = true
                )
            )
        }
        repeat(16) {
            campaignEngine.player.invulnerableTimer = 1.0f
            campaignEngine.update(0.05f)
        }
        val jets = campaignEngine.enemies.filter { it.category == EnemyCategory.FIGHTER_AIRCRAFT }
        assertTrue("Fighter squadron stays active during pass", jets.size >= 3)
        for (i in jets.indices) {
            for (j in i + 1 until jets.size) {
                val dx = jets[i].pos.x - jets[j].pos.x
                val dy = jets[i].pos.y - jets[j].pos.y
                val dist = kotlin.math.sqrt(dx * dx + dy * dy)
                assertTrue(
                    "Fighter aircraft must spread cleanly without overlapping (dist=$dist)",
                    dist >= 6.5f
                )
            }
        }
    }

    @Test
    fun allFourEmpires_spawnAirOnlyEnemiesAcrossCampaignAndEndless() {
        for (empire in EmpireType.entries) {
            val campaign = GameEngine(selectedEmpire = empire, gameMode = GameMode.CAMPAIGN)
            campaign.player.isAutoFiring = false
            assertTrue("${empire.name} Campaign must spawn initial air enemies", campaign.enemies.isNotEmpty())
            assertTrue(
                "${empire.name} Campaign must spawn air-only enemies",
                campaign.enemies.all {
                    !it.isGroundUnit &&
                        (it.category == EnemyCategory.ATTACK_HELICOPTER || it.category == EnemyCategory.FIGHTER_AIRCRAFT)
                }
            )

            val endless = GameEngine(selectedEmpire = empire, gameMode = GameMode.ENDLESS_SURVIVAL)
            endless.player.isAutoFiring = false
            // Step 18.0s (120 * 0.15f, within 0.16f safeDelta clamp) past 15s initial exploration
            repeat(120) {
                endless.player.invulnerableTimer = 1.0f
                endless.update(0.15f)
                assertTrue(
                    "${empire.name} Endless must spawn air-only enemies",
                    endless.enemies.all {
                        !it.isGroundUnit &&
                            (it.category == EnemyCategory.ATTACK_HELICOPTER || it.category == EnemyCategory.FIGHTER_AIRCRAFT)
                    }
                )
            }
            assertTrue("${empire.name} Endless must spawn air enemies after 15s exploration", endless.enemies.isNotEmpty())
        }
    }

    @Test
    fun bigBoss_remainsAirborneAcrossAllEmpiresAndMaintainsAircraftSpacing() {
        // Verify Campaign flagship bosses across all 4 Empires stay airborne across approach, attack, evade, and retreat
        for (empire in EmpireType.entries) {
            val engine = GameEngine(selectedEmpire = empire, gameMode = GameMode.CAMPAIGN)
            engine.player.isAutoFiring = false
            engine.enemies.clear()
            engine.spawnEmpireBoss()
            val boss = engine.activeBoss!!
            boss.isEvading = true
            boss.evadeTimer = 0.6f
            boss.evadeDirection = 1f

            repeat(30) {
                engine.player.invulnerableTimer = 1.0f
                // Move player laterally/forward to exercise approach, turning, and retreat
                engine.player.pos.y += 0.4f
                engine.update(0.05f)
                val currentPos = boss.pos + boss.chargeOffset
                assertTrue(
                    "${empire.name} Big Boss must remain airborne (z=${boss.pos.z}, effectiveZ=${currentPos.z})",
                    boss.pos.z >= 9.0f && currentPos.z >= 5.5f
                )
            }
        }

        // Verify Endless boss variants stay airborne (no ground-locked behavior) and regular aircraft separate from boss
        for (bossType in EndlessBossType.entries) {
            val engine = GameEngine(selectedEmpire = EmpireType.DRAGON, gameMode = GameMode.ENDLESS_SURVIVAL)
            engine.player.isAutoFiring = false
            engine.enemies.clear()
            engine.bossSpawned = true
            val boss = BossCombatEntity(
                id = "airborne_${bossType.name}",
                empire = EmpireType.DRAGON,
                name = bossType.title,
                pos = Vector3D(0f, engine.player.pos.y + 24f, 10.5f),
                health = 5000f,
                maxHealth = 5000f,
                endlessBossType = bossType
            )
            engine.activeBoss = boss
            engine.enemies.add(
                EnemyTarget(
                    id = "near_boss_heli",
                    empire = EmpireType.DRAGON,
                    category = EnemyCategory.ATTACK_HELICOPTER,
                    pos = Vector3D(boss.pos.x + 1.0f, boss.pos.y + 1.0f, 9.5f),
                    velocity = Vector3D(0f, 0f, 0f),
                    health = 100f,
                    maxHealth = 100f,
                    scoreValue = 450,
                    unitName = "ATTACK HELICOPTER",
                    isGroundUnit = false,
                    isAlerted = true
                )
            )

            repeat(40) {
                engine.player.invulnerableTimer = 1.0f
                engine.update(0.05f)
                assertTrue(
                    "${bossType.name} Big Boss must remain airborne (z=${boss.pos.z})",
                    boss.pos.z >= 9.0f
                )
            }
            val heli = engine.enemies.first { it.id == "near_boss_heli" }
            val bossPos = boss.pos + boss.chargeOffset
            val dx = heli.pos.x - bossPos.x
            val dy = heli.pos.y - bossPos.y
            val dist = kotlin.math.sqrt(dx * dx + dy * dy)
            assertTrue(
                "Aircraft must separate from ${bossType.name} without overlapping (dist=$dist)",
                dist >= 10.0f
            )
        }
    }

    @Test
    fun renderer3D_loadsAndRendersCartoonEnemyAndBossSpritesAcrossAllFourEmpires() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val atlas = EnemySpriteAtlas.fromResources(context.resources)

        assertEquals(8, atlas.loadedEnemyCount())
        assertEquals(4, atlas.loadedBossCount())

        for (empire in EmpireType.entries) {
            val heliSprite = atlas.getEnemySprite(empire, EnemyCategory.ATTACK_HELICOPTER)
            val jetSprite = atlas.getEnemySprite(empire, EnemyCategory.FIGHTER_AIRCRAFT)
            val bossSprite = atlas.getBossSprite(empire)

            assertNotNull("${empire.name} heli sprite must decode", heliSprite)
            assertNotNull("${empire.name} jet sprite must decode", jetSprite)
            assertNotNull("${empire.name} boss sprite must decode", bossSprite)

            assertTrue(heliSprite!!.width > 0 && heliSprite.height > 0)
            assertTrue(jetSprite!!.width > 0 && jetSprite.height > 0)
            assertTrue(bossSprite!!.width > 0 && bossSprite.height > 0)
        }

        val renderer = Renderer3D(atlas)
        val drawScope = CanvasDrawScope()
        val density = Density(1f)

        // Ensure scales remain exact after 50% enemy size reduction while player stays 3.0f
        assertEquals(1.85f * 0.875f, renderer.enemyVisualScale(EnemyCategory.ATTACK_HELICOPTER), 0.001f)
        assertEquals(1.85f * 0.875f, renderer.enemyVisualScale(EnemyCategory.FIGHTER_AIRCRAFT), 0.001f)
        assertEquals(1.78f * 3.0f, renderer.playerModelScale(HelicopterClass.SCOUT), 0.001f)

        for (empire in EmpireType.entries) {
            val engine = GameEngine(selectedEmpire = empire, gameMode = GameMode.ENDLESS_SURVIVAL)
            engine.enemies.clear()
            engine.enemies.add(
                EnemyTarget(
                    id = "${empire.name}_heli_sprite",
                    empire = empire,
                    category = EnemyCategory.ATTACK_HELICOPTER,
                    pos = Vector3D(-10f, engine.player.pos.y + 38f, 9.5f),
                    velocity = Vector3D(3.5f, -1f, 0f),
                    health = 85f,
                    maxHealth = 85f,
                    scoreValue = 450,
                    unitName = "ATTACK HELICOPTER",
                    strafePhase = 1.2f,
                    rotorAngle = 0.8f,
                    isGroundUnit = false,
                    isAlerted = true,
                    hitFlashTimer = 0.1f
                )
            )
            engine.enemies.add(
                EnemyTarget(
                    id = "${empire.name}_jet_sprite",
                    empire = empire,
                    category = EnemyCategory.FIGHTER_AIRCRAFT,
                    pos = Vector3D(12f, engine.player.pos.y + 44f, 10.5f),
                    velocity = Vector3D(-4f, -2f, 0f),
                    health = 65f,
                    maxHealth = 65f,
                    scoreValue = 550,
                    unitName = "FIGHTER AIRCRAFT",
                    strafePhase = 2.4f,
                    isGroundUnit = false,
                    isAlerted = true
                )
            )
            engine.spawnEmpireBoss()
            val boss = engine.activeBoss!!
            assertEquals(2.625f, renderer.bossVisualScale(boss), 0.001f)
            boss.hitFlashTimer = 0.1f

            val bitmap = android.graphics.Bitmap.createBitmap(1280, 720, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap.asImageBitmap())
            drawScope.draw(density, LayoutDirection.Ltr, canvas, Size(1280f, 720f)) {
                renderer.render(this, engine, size.width, size.height)
            }
            bitmap.recycle()
        }
    }

    @Test
    fun groundTurrets_neverSpawnAcrossAllEmpires_andRendererSkipsGroundTurrets() {
        val renderer = Renderer3D()
        val drawScope = CanvasDrawScope()
        val density = Density(1f)

        for (empire in EmpireType.entries) {
            val engine = GameEngine(selectedEmpire = empire, gameMode = GameMode.ENDLESS_SURVIVAL)
            repeat(120) {
                engine.player.invulnerableTimer = 1.0f
                engine.update(0.15f)
                assertTrue(
                    "${empire.name} must never spawn AA_TURRET or any ground unit",
                    engine.enemies.none { it.category == EnemyCategory.AA_TURRET || it.isGroundUnit }
                )
            }
            // Even if an AA_TURRET entity existed in memory, Renderer3D skips it cleanly without crashing
            engine.enemies.add(
                EnemyTarget(
                    id = "legacy_turret_${empire.name}",
                    empire = empire,
                    category = EnemyCategory.AA_TURRET,
                    pos = Vector3D(0f, engine.player.pos.y + 20f, 0.1f),
                    velocity = Vector3D(0f, 0f, 0f),
                    health = 100f,
                    maxHealth = 100f,
                    scoreValue = 500,
                    unitName = "AA TURRET",
                    isGroundUnit = true
                )
            )
            val bitmap = android.graphics.Bitmap.createBitmap(1280, 720, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap.asImageBitmap())
            drawScope.draw(density, LayoutDirection.Ltr, canvas, Size(1280f, 720f)) {
                renderer.render(this, engine, size.width, size.height)
            }
            bitmap.recycle()
        }
    }
}
