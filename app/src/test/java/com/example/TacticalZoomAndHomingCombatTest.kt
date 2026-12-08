package com.example

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.example.game.engine.BossEncounterState
import com.example.game.engine.Camera3D
import com.example.game.engine.EnemyCategory
import com.example.game.engine.EnemySpriteAtlas
import com.example.game.engine.EnemyTarget
import com.example.game.engine.GameEngine
import com.example.game.engine.GameMode
import com.example.game.engine.Renderer3D
import com.example.game.engine.RocketCluster
import com.example.game.engine.Vector3D
import com.example.game.model.EmpireType
import com.example.game.ui.HudOverlay
import com.example.ui.theme.MyApplicationTheme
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
import kotlin.math.abs
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w844dp-h390dp-land")
class TacticalZoomAndHomingCombatTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun rectsOverlap(a: DpRect, b: DpRect, toleranceDp: Float = 1f): Boolean {
        val hOverlap = minOf(a.right.value, b.right.value) - maxOf(a.left.value, b.left.value) > toleranceDp
        val vOverlap = minOf(a.bottom.value, b.bottom.value) - maxOf(a.top.value, b.top.value) > toleranceDp
        return hOverlap && vOverlap
    }

    @Test
    fun item1_permanentZoomOutLeftAndZoomInRightButtons_clampZoomAndStayClearOfHudAndControls() {
        assertZoomButtonsLayoutAndClicks()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w640dp-h360dp-land")
    fun item1_permanentZoomButtonsFitCleanlyOnCompact16By9LandscapeWithoutOverlap() {
        assertZoomButtonsLayoutAndClicks()
    }

    private fun assertZoomButtonsLayoutAndClicks() {
        val engine = GameEngine(selectedEmpire = EmpireType.DRAGON, gameMode = GameMode.ENDLESS_SURVIVAL)
        engine.update(0.05f)

        composeRule.setContent {
            val hudState by engine.hudState.collectAsState()
            MyApplicationTheme {
                HudOverlay(
                    hudState = hudState,
                    engine = engine,
                    onPauseClick = {},
                    onReturnToMenu = {},
                    onRestartSortie = {}
                )
            }
        }
        composeRule.waitForIdle()

        val zoomOutNode = composeRule.onNodeWithTag("zoom_out_button").assertIsDisplayed().assertIsEnabled()
        val zoomInNode = composeRule.onNodeWithTag("zoom_in_button").assertIsDisplayed().assertIsEnabled()
        val heartsNode = composeRule.onNodeWithTag("hud_health_hearts").assertIsDisplayed()
        val scoreNode = composeRule.onNodeWithTag("hud_score_counter").assertIsDisplayed()
        val challengeNode = composeRule.onNodeWithTag("endless_challenge_hud").assertIsDisplayed()
        val pauseNode = composeRule.onNodeWithTag("pause_button").assertIsDisplayed()
        val joystickNode = composeRule.onNodeWithTag("virtual_joystick").assertIsDisplayed()
        val bulletNode = composeRule.onNodeWithTag("bullet_fire_button").assertIsDisplayed()
        val rocketNode = composeRule.onNodeWithTag("rocket_fire_button").assertIsDisplayed()

        val zoomOutBounds = zoomOutNode.getBoundsInRoot()
        val zoomInBounds = zoomInNode.getBoundsInRoot()

        assertTrue(
            "ZOOM OUT must be >= 48dp wide & tall",
            (zoomOutBounds.right - zoomOutBounds.left).value >= 48f &&
                (zoomOutBounds.bottom - zoomOutBounds.top).value >= 48f
        )
        assertTrue(
            "ZOOM IN must be >= 48dp wide & tall",
            (zoomInBounds.right - zoomInBounds.left).value >= 48f &&
                (zoomInBounds.bottom - zoomInBounds.top).value >= 48f
        )
        assertTrue("ZOOM OUT must sit on left side while ZOOM IN sits on right side", zoomOutBounds.right < zoomInBounds.left)

        val hudPeers = listOf(
            heartsNode.getBoundsInRoot(),
            scoreNode.getBoundsInRoot(),
            challengeNode.getBoundsInRoot(),
            pauseNode.getBoundsInRoot(),
            joystickNode.getBoundsInRoot(),
            bulletNode.getBoundsInRoot(),
            rocketNode.getBoundsInRoot()
        )
        for (peer in hudPeers) {
            assertFalse("ZOOM OUT overlaps HUD element $peer", rectsOverlap(zoomOutBounds, peer))
            assertFalse("ZOOM IN overlaps HUD element $peer", rectsOverlap(zoomInBounds, peer))
        }

        val defaultZoom = engine.camera.zoom
        assertEquals(Camera3D.DEFAULT_ZOOM, defaultZoom, 0.001f)

        zoomInNode.performClick()
        composeRule.waitForIdle()
        assertTrue("ZOOM IN click must increase camera zoom", engine.camera.zoom > defaultZoom)
        assertEquals(engine.camera.zoom, engine.hudState.value.cameraZoom, 0.001f)

        repeat(10) { zoomInNode.performClick() }
        composeRule.waitForIdle()
        assertEquals("ZOOM IN must clamp cleanly at MAX_ZOOM", Camera3D.MAX_ZOOM, engine.camera.zoom, 0.001f)

        repeat(15) { zoomOutNode.performClick() }
        composeRule.waitForIdle()
        assertEquals("ZOOM OUT must clamp cleanly at MIN_ZOOM", Camera3D.MIN_ZOOM, engine.camera.zoom, 0.001f)

        // Opening Pause menu cleanly disables zoom controls
        pauseNode.performClick()
        composeRule.waitForIdle()
        zoomInNode.assertIsNotEnabled()
        zoomOutNode.assertIsNotEnabled()
    }

    @Test
    fun item2_trueBattlefieldCameraZoomScalesAllWorldElementsWhileHudRemainsFixed() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val atlas = EnemySpriteAtlas.fromResources(context.resources)
        val renderer = Renderer3D(atlas)
        val drawScope = CanvasDrawScope()
        val density = Density(1f)

        val engine = GameEngine(selectedEmpire = EmpireType.ALIEN, gameMode = GameMode.ENDLESS_SURVIVAL)
        engine.update(0.05f)

        composeRule.setContent {
            val hudState by engine.hudState.collectAsState()
            MyApplicationTheme {
                HudOverlay(
                    hudState = hudState,
                    engine = engine,
                    onPauseClick = {},
                    onReturnToMenu = {},
                    onRestartSortie = {}
                )
            }
        }
        composeRule.waitForIdle()

        val initialJoystickBounds = composeRule.onNodeWithTag("virtual_joystick").getBoundsInRoot()
        val initialBulletBounds = composeRule.onNodeWithTag("bullet_fire_button").getBoundsInRoot()
        val initialZoomInBounds = composeRule.onNodeWithTag("zoom_in_button").getBoundsInRoot()

        val worldPlayer = Vector3D(engine.player.pos.x + 10f, engine.player.pos.y + 18f, engine.player.pos.z)
        val worldEnemy = Vector3D(engine.player.pos.x - 24f, engine.player.pos.y + 34f, 9.5f)
        val w = 1280f
        val h = 720f

        engine.camera.setZoomImmediate(Camera3D.MIN_ZOOM)
        val pMin = engine.camera.project(worldPlayer, w, h)!!
        val eMin = engine.camera.project(worldEnemy, w, h)!!

        engine.camera.setZoomImmediate(Camera3D.DEFAULT_ZOOM)
        val pDefault = engine.camera.project(worldPlayer, w, h)!!
        val eDefault = engine.camera.project(worldEnemy, w, h)!!

        engine.camera.setZoomImmediate(Camera3D.MAX_ZOOM)
        val pMax = engine.camera.project(worldPlayer, w, h)!!
        val eMax = engine.camera.project(worldEnemy, w, h)!!

        assertEquals(Camera3D.MAX_ZOOM / Camera3D.MIN_ZOOM, pMax.scale / pMin.scale, 0.01f)
        assertEquals(Camera3D.MAX_ZOOM / Camera3D.MIN_ZOOM, eMax.scale / eMin.scale, 0.01f)
        assertTrue(
            "Zooming in must proportionally expand screen-space separation between player and enemies",
            (pMax.screenPos - eMax.screenPos).getDistance() > (pDefault.screenPos - eDefault.screenPos).getDistance() &&
                (pDefault.screenPos - eDefault.screenPos).getDistance() > (pMin.screenPos - eMin.screenPos).getDistance()
        )

        // Trigger zoom through compose UI and verify HUD bounds remain completely fixed
        composeRule.onNodeWithTag("zoom_in_button").performClick()
        composeRule.waitForIdle()
        assertEquals(initialJoystickBounds, composeRule.onNodeWithTag("virtual_joystick").getBoundsInRoot())
        assertEquals(initialBulletBounds, composeRule.onNodeWithTag("bullet_fire_button").getBoundsInRoot())
        assertEquals(initialZoomInBounds, composeRule.onNodeWithTag("zoom_in_button").getBoundsInRoot())

        // Render battlefield cleanly across zoom extremes and all four empires
        for (zoomLevel in listOf(Camera3D.MIN_ZOOM, Camera3D.DEFAULT_ZOOM, Camera3D.MAX_ZOOM)) {
            for (empire in EmpireType.entries) {
                val testEngine = GameEngine(selectedEmpire = empire, gameMode = GameMode.ENDLESS_SURVIVAL)
                testEngine.camera.setZoomImmediate(zoomLevel)
                val bitmap = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap.asImageBitmap())
                drawScope.draw(density, LayoutDirection.Ltr, canvas, Size(1280f, 720f)) {
                    renderer.render(this, testEngine, size.width, size.height)
                }
                bitmap.recycle()
            }
        }
    }

    @Test
    fun item3_enemySpawnFormation_placesTwoFarLeftTwoFarRightOneCenterAcrossEmpires() {
        for (empire in EmpireType.entries) {
            // Endless Wave 1 spawns the 5-ship squadron after 15s initial exploration
            val endless = GameEngine(selectedEmpire = empire, gameMode = GameMode.ENDLESS_SURVIVAL)
            var guard = 0
            while (endless.bossEncounterState != BossEncounterState.NORMAL_WAVE && guard < 180) {
                endless.player.invulnerableTimer = 1.0f
                endless.update(0.10f)
                guard++
            }
            assertEquals(BossEncounterState.NORMAL_WAVE, endless.bossEncounterState)
            assertEquals(5, endless.enemies.size)
            assertExact221Formation(
                enemies = endless.enemies,
                playerX = endless.player.pos.x,
                label = "Endless-$empire"
            )
        }
    }

    private fun assertExact221Formation(enemies: List<EnemyTarget>, playerX: Float, label: String) {
        assertEquals("$label must spawn 5 enemies in initial formation", 5, enemies.size)
        assertTrue("$label must contain air-only units", enemies.all { !it.isGroundUnit })

        val relXs = enemies.map { it.pos.x - playerX }
        val farLeft = relXs.count { it <= -18.0f }
        val farRight = relXs.count { it >= 18.0f }
        val center = relXs.count { abs(it) <= 5.0f }

        assertEquals("$label expected 2 far-left enemies (relXs=$relXs)", 2, farLeft)
        assertEquals("$label expected 2 far-right enemies (relXs=$relXs)", 2, farRight)
        assertEquals("$label expected 1 center enemy (relXs=$relXs)", 1, center)

        for (i in enemies.indices) {
            for (j in i + 1 until enemies.size) {
                val d = (enemies[i].pos - enemies[j].pos).length()
                assertTrue("$label enemies must spawn cleanly separated (dist=$d)", d >= GameEngine.MIN_AIRCRAFT_SEPARATION)
            }
        }
    }

    @Test
    fun item4_coordinatedEnemyAiRepositionsActivelyAndAttacksWithoutClustering() {
        val engine = GameEngine(selectedEmpire = EmpireType.ORC, gameMode = GameMode.ENDLESS_SURVIVAL)
        engine.player.isAutoFiring = false
        var guard = 0
        while (engine.bossEncounterState != BossEncounterState.NORMAL_WAVE && guard < 180) {
            engine.player.invulnerableTimer = 1.0f
            engine.update(0.10f)
            guard++
        }
        assertEquals(BossEncounterState.NORMAL_WAVE, engine.bossEncounterState)

        val initialSnapshot = engine.enemies.associate { it.id to it.pos.copy() }
        assertEquals(5, initialSnapshot.size)
        var enemyAttackSeen = false
        var enemyRocketSeen = false

        // Simulate 4.5 seconds so coordinated repositioning periods (2.4s - 3.3s) & staggered firing both execute
        repeat(90) {
            engine.player.invulnerableTimer = 1.0f
            engine.update(0.05f)
            if (engine.bullets.any { !it.isPlayer }) enemyAttackSeen = true
            if (engine.rockets.any { it.isEnemy }) enemyRocketSeen = true
        }

        var repositionedCount = 0
        for (enemy in engine.enemies) {
            val startPos = initialSnapshot[enemy.id] ?: continue
            val movedDist = (enemy.pos - startPos).length()
            if (movedDist >= 1.5f) repositionedCount++
        }
        assertTrue("Coordinated squadron units must actively reposition over time ($repositionedCount moved)", repositionedCount >= 3)
        assertTrue("Squadron must engage player with coordinated gunfire", enemyAttackSeen)
        assertTrue("Squadron must launch coordinated homing rockets", enemyRocketSeen)

        // Ensure attack helicopters maintain clean separation during coordinated maneuvers
        val helis = engine.enemies.filter { it.category == EnemyCategory.ATTACK_HELICOPTER }
        for (i in helis.indices) {
            for (j in i + 1 until helis.size) {
                val dist = (helis[i].pos - helis[j].pos).length()
                assertTrue("Coordinated maneuvering units must stay separated (dist=$dist)", dist >= 9.0f)
            }
        }
    }

    @Test
    fun item5_playerAndEnemyAndBossRocketsHomeOntoAssignedTargets() {
        // 1. Player MRL rockets acquire and curve onto laterally offset enemy
        val engine = GameEngine(selectedEmpire = EmpireType.DRAGON, gameMode = GameMode.ENDLESS_SURVIVAL)
        engine.player.isAutoFiring = false
        var guard = 0
        while (engine.bossEncounterState != BossEncounterState.NORMAL_WAVE && guard < 180) {
            engine.player.invulnerableTimer = 1.0f
            engine.update(0.10f)
            guard++
        }
        engine.enemies.clear()
        engine.rockets.clear()

        val offsetEnemy = EnemyTarget(
            id = "offset_flank_target",
            empire = EmpireType.DRAGON,
            category = EnemyCategory.ATTACK_HELICOPTER,
            pos = Vector3D(engine.player.pos.x + 18.0f, engine.player.pos.y + 32.0f, 9.5f),
            velocity = Vector3D(0f, 0f, 0f),
            health = 80f,
            maxHealth = 80f,
            scoreValue = 450,
            unitName = "ATTACK HELICOPTER",
            isGroundUnit = false,
            isAlerted = true,
            formationSlot = 2
        )
        engine.enemies.add(offsetEnemy)

        engine.launchRocketBarrage()
        assertEquals(4, engine.rockets.size)
        assertTrue("All player MRL rockets must acquire target", engine.rockets.all { !it.isEnemy && it.targetId == offsetEnemy.id })

        var hitAndKilled = false
        repeat(60) {
            engine.player.invulnerableTimer = 1.0f
            engine.update(0.05f)
            if (engine.enemies.none { it.id == offsetEnemy.id }) {
                hitAndKilled = true
            }
        }
        assertTrue("Homing player MRL barrage must steer toward and eliminate off-center enemy", hitAndKilled)

        // 2. Enemy / Boss homing rocket curves smoothly toward horizontally offset player
        engine.rockets.clear()
        engine.particles.clear()
        engine.player.pos.x = 12f
        val enemyRocket = RocketCluster(
            id = "enemy_homing_1",
            pos = Vector3D(-10f, engine.player.pos.y + 36f, 9.5f),
            velocity = Vector3D(-4f, -20f, 0f),
            damage = 20f,
            splashRadius = 3.2f,
            life = 3.2f,
            targetId = "PLAYER",
            isEnemy = true,
            isBossAttack = true,
            homingTurnRate = 4.5f,
            maxSpeed = 34f
        )
        engine.rockets.add(enemyRocket)
        val initialVx = enemyRocket.velocity.x
        repeat(6) {
            engine.update(0.05f)
        }
        assertTrue(
            "Enemy homing rocket must curve toward player (+X direction): initialVx=$initialVx -> vx=${enemyRocket.velocity.x}",
            enemyRocket.velocity.x > initialVx + 3.0f
        )
    }

    @Test
    fun item6_evasiveMovementAndHomingHitMissExplosionAndFlareBehavior() {
        // A. Airborne enemy initiates lateral & vertical evasion when player rocket approaches
        val engine = GameEngine(selectedEmpire = EmpireType.HUMAN, gameMode = GameMode.ENDLESS_SURVIVAL)
        engine.player.isAutoFiring = false
        var guard = 0
        while (engine.bossEncounterState != BossEncounterState.NORMAL_WAVE && guard < 180) {
            engine.player.invulnerableTimer = 1.0f
            engine.update(0.10f)
            guard++
        }
        engine.enemies.clear()
        engine.rockets.clear()

        val target = EnemyTarget(
            id = "evader_1",
            empire = EmpireType.HUMAN,
            category = EnemyCategory.ATTACK_HELICOPTER,
            pos = Vector3D(engine.player.pos.x + 2.0f, engine.player.pos.y + 24.0f, 9.5f),
            velocity = Vector3D(0f, 0f, 0f),
            health = 300f,
            maxHealth = 300f,
            scoreValue = 450,
            unitName = "ATTACK HELICOPTER",
            isGroundUnit = false,
            isAlerted = true,
            formationSlot = 4
        )
        engine.enemies.add(target)
        engine.rockets.add(
            RocketCluster(
                id = "player_threat_rocket",
                pos = Vector3D(target.pos.x + 1.0f, target.pos.y - 11.0f, 9.5f),
                velocity = Vector3D(0f, 22f, 0f),
                damage = 40f,
                targetId = target.id,
                isEnemy = false
            )
        )
        engine.update(0.05f)
        assertTrue("Approaching rocket must trigger enemy evasion timer", target.dodgeTimer > 0f)
        assertTrue("Enemy must evade perpendicular away from incoming threat (+1 or -1)", abs(target.evadeDir) > 0.5f)

        // B. Overshoot / miss behavior when homing rocket passes evading player + timeout explosion
        engine.enemies.clear()
        engine.rockets.clear()
        engine.particles.clear()
        engine.player.invulnerableTimer = 0f
        val startHitsRemaining = engine.player.hitsRemainingInHeart
        val startHearts = engine.player.hearts

        val overshotRocket = RocketCluster(
            id = "overshot_enemy_rocket",
            pos = Vector3D(engine.player.pos.x + 8.0f, engine.player.pos.y - 6.0f, 9.5f),
            velocity = Vector3D(2.0f, -24.0f, 0f), // Already past player moving away (-Y)
            damage = 24f,
            splashRadius = 3.2f,
            life = 0.25f,
            targetId = "PLAYER",
            isEnemy = true,
            homingTurnRate = 4.0f,
            maxSpeed = 34f
        )
        engine.rockets.add(overshotRocket)
        repeat(8) {
            engine.update(0.05f)
        }
        assertNull("Overshot rocket must drop homing lock", overshotRocket.targetId)
        assertTrue("Rocket missing & expiring must remove itself from active projectiles", engine.rockets.isEmpty())
        assertTrue("Expired missing rocket must spawn airburst explosion particles", engine.particles.isNotEmpty())
        assertEquals(startHearts, engine.player.hearts)
        assertEquals(startHitsRemaining, engine.player.hitsRemainingInHeart)

        // C. Flare countermeasure breaks active lock and intercepts nearby enemy rockets
        engine.rockets.clear()
        engine.particles.clear()
        engine.player.flareCooldownTimer = 0f
        engine.rockets.add(
            RocketCluster(
                id = "flare_intercepted_rocket",
                pos = Vector3D(engine.player.pos.x + 3f, engine.player.pos.y + 15f, 9.5f),
                velocity = Vector3D(0f, -22f, 0f),
                damage = 25f,
                life = 2.0f,
                targetId = "PLAYER",
                isEnemy = true
            )
        )
        engine.activateFlareCountermeasure()
        assertTrue("Flare must intercept enemy homing rocket within 32u radius", engine.rockets.none { it.isEnemy })

        // D. Direct enemy homing rocket impact hits player cleanly and spawns explosion particles
        engine.rockets.clear()
        engine.particles.clear()
        engine.player.invulnerableTimer = 0f
        engine.player.flareActiveTimer = 0f
        engine.player.shield = 0f
        val hitsBeforeImpact = engine.player.hitsRemainingInHeart
        val incomingDirect = RocketCluster(
            id = "direct_hit_enemy_rocket",
            pos = Vector3D(engine.player.pos.x, engine.player.pos.y + 1.8f, engine.player.pos.z),
            velocity = Vector3D(0f, -24f, 0f),
            damage = 25f,
            splashRadius = 3.2f,
            life = 2.5f,
            targetId = "PLAYER",
            isEnemy = true
        )
        engine.rockets.add(incomingDirect)
        engine.update(0.05f)
        assertTrue("Direct enemy rocket impact must damage player", engine.player.hitsRemainingInHeart < hitsBeforeImpact || engine.player.hearts < startHearts)
        assertTrue("Direct enemy rocket impact must detonate and remove projectile", engine.rockets.isEmpty())
        assertTrue("Direct enemy rocket impact must spawn explosion particles", engine.particles.isNotEmpty())
    }
}
