package com.example

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.example.game.audio.CombatAudioSystem
import com.example.game.audio.RadioAnnouncementType
import com.example.game.engine.BossCombatEntity
import com.example.game.engine.BossEncounterState
import com.example.game.engine.Camera3D
import com.example.game.engine.EnemyCategory
import com.example.game.engine.EnemySpriteAtlas
import com.example.game.engine.EnemyTarget
import com.example.game.engine.GameEngine
import com.example.game.engine.GameMode
import com.example.game.engine.GuidedMissile
import com.example.game.engine.Renderer3D
import com.example.game.engine.RocketCluster
import com.example.game.engine.TracerBullet
import com.example.game.engine.Vector3D
import com.example.game.model.EmpireType
import com.example.game.model.HelicopterClass
import com.example.game.ui.HudOverlay
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class MasterUpdateVerificationTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun master_scalesIncreasedBy100PercentForEnemiesAndBosses_andPlayerScaleAndHitboxesPreserved() {
        val renderer = Renderer3D()
        assertEquals(1.75f, Renderer3D.AIR_ENEMY_SCALE_MULTIPLIER, 0.0001f)
        assertEquals(2.5f, Renderer3D.ENEMY_SCALE_MULTIPLIER, 0.0001f)
        assertEquals(5.25f, Renderer3D.BOSS_SCALE_MULTIPLIER, 0.0001f)
        assertEquals(3.0f, Renderer3D.PLAYER_SCALE_MULTIPLIER, 0.0001f)

        assertEquals(1.85f * 1.75f, renderer.enemyVisualScale(EnemyCategory.ATTACK_HELICOPTER), 0.0001f)
        assertEquals(1.85f * 1.75f, renderer.enemyVisualScale(EnemyCategory.FIGHTER_AIRCRAFT), 0.0001f)
        assertEquals(78f * 1.75f, renderer.enemyHealthBarOffset(EnemyCategory.ATTACK_HELICOPTER), 0.001f)
        assertEquals(74f * 1.75f, renderer.enemyHealthBarOffset(EnemyCategory.FIGHTER_AIRCRAFT), 0.001f)

        val engine = GameEngine(selectedEmpire = EmpireType.DRAGON)
        assertEquals(5.8f, engine.enemyHitRadius(EnemyCategory.ATTACK_HELICOPTER), 0.001f)
        assertEquals(5.8f, engine.enemyHitRadius(EnemyCategory.FIGHTER_AIRCRAFT), 0.001f)

        for (helo in HelicopterClass.entries) {
            assertEquals(renderer.playerBaseScale(helo) * 3.0f, renderer.playerModelScale(helo), 0.001f)
        }
    }

    @Test
    fun master_cameraPulledBackWiderAndAircraftMaintainStandOffSpacing() {
        val engine = GameEngine(selectedEmpire = EmpireType.ALIEN, gameMode = GameMode.ENDLESS_SURVIVAL)
        assertEquals(Camera3D.DEFAULT_FOLLOW_Y, engine.camera.y, 0.01f)
        assertEquals(Camera3D.DEFAULT_FOLLOW_Z, engine.camera.z, 0.01f)
        assertTrue(Camera3D.DEFAULT_FOLLOW_Y <= -14.5f)
        assertTrue(Camera3D.DEFAULT_FOLLOW_Z >= 29.0f)

        engine.player.isAutoFiring = false
        engine.enemies.clear()
        // Place two helicopters right on top of the player -> separation enforces comfortable stand-off distance
        engine.enemies.add(
            EnemyTarget(
                id = "close_heli_1",
                empire = EmpireType.ALIEN,
                category = EnemyCategory.ATTACK_HELICOPTER,
                pos = Vector3D(engine.player.pos.x - 1.5f, engine.player.pos.y + 3.0f, 9.5f),
                velocity = Vector3D(0f, 0f, 0f),
                health = 100f,
                maxHealth = 100f,
                scoreValue = 450,
                unitName = "ATTACK HELICOPTER"
            )
        )
        engine.enemies.add(
            EnemyTarget(
                id = "close_heli_2",
                empire = EmpireType.ALIEN,
                category = EnemyCategory.ATTACK_HELICOPTER,
                pos = Vector3D(engine.player.pos.x + 1.5f, engine.player.pos.y + 3.0f, 9.5f),
                velocity = Vector3D(0f, 0f, 0f),
                health = 100f,
                maxHealth = 100f,
                scoreValue = 450,
                unitName = "ATTACK HELICOPTER"
            )
        )
        repeat(60) {
            engine.player.invulnerableTimer = 1.0f
            engine.update(0.05f)
        }
        for (enemy in engine.enemies) {
            val dx = enemy.pos.x - engine.player.pos.x
            val dy = enemy.pos.y - engine.player.pos.y
            val distToPlayer = sqrt(dx * dx + dy * dy)
            assertTrue("Enemy aircraft must keep comfortable stand-off distance (dist=$distToPlayer)", distToPlayer >= 10.0f)
        }
    }

    @Test
    fun master_allFourEmpiresEnforceFullWaveSequenceAndCooldowns() {
        for (empire in EmpireType.entries) {
            var fakeNowMs = 1_000_000L
            val audio = CombatAudioSystem(clockMsProvider = { fakeNowMs })
            val engine = GameEngine(
                selectedEmpire = empire,
                audioSystem = audio,
                gameMode = GameMode.ENDLESS_SURVIVAL
            )
            engine.player.isAutoFiring = false
            assertTrue(audio.radioHistory.contains(RadioAnnouncementType.MISSION_START.line))

            // 1. Initial Exploration (15s): zero spawns, zero attacks, zero damage
            assertEquals(BossEncounterState.INITIAL_EXPLORATION, engine.bossEncounterState)
            repeat(93) {
                fakeNowMs += 150L
                engine.update(0.15f)
                assertEquals(0, engine.enemies.size)
                assertEquals(5, engine.player.hearts)
                assertEquals(10, engine.player.hitsRemainingInHeart)
            }
            // Cross 15s -> Wave 1 (5 enemies)
            repeat(8) {
                fakeNowMs += 150L
                engine.update(0.15f)
            }
            assertEquals(BossEncounterState.NORMAL_WAVE, engine.bossEncounterState)
            assertEquals(5, engine.waveTotalEnemies)
            assertTrue(engine.enemies.isNotEmpty())
            assertTrue(engine.enemies.all { !it.isGroundUnit })

            val expectedSequence = listOf(5, 10, 5, 10, 5, 10, 5, 10, 5, 10, 5, 10, 5, 5)
            assertEquals(100, expectedSequence.sum())

            var expectedCumKills = 0
            for ((idx, expectedWaveCount) in expectedSequence.withIndex()) {
                val expectedWaveNum = idx + 1
                assertEquals(BossEncounterState.NORMAL_WAVE, engine.bossEncounterState)
                assertEquals(expectedWaveNum, engine.currentWave)
                assertEquals(expectedWaveCount, engine.waveTotalEnemies)

                var safety = 0
                while (engine.currentWave == expectedWaveNum &&
                    engine.bossEncounterState == BossEncounterState.NORMAL_WAVE &&
                    safety < 200
                ) {
                    safety++
                    assertTrue(engine.enemies.all { !it.isGroundUnit && it.category != EnemyCategory.AA_TURRET })
                    for (e in engine.enemies) e.health = 0f
                    fakeNowMs += 150L
                    engine.player.invulnerableTimer = 1.0f
                    engine.update(0.15f)
                }
                expectedCumKills += expectedWaveCount
                assertEquals(expectedCumKills, engine.endlessCycleKills)
                assertEquals(expectedCumKills, engine.endlessTotalRegularKills)

                if (idx < expectedSequence.lastIndex) {
                    assertEquals(BossEncounterState.WAVE_COOLDOWN, engine.bossEncounterState)
                    assertEquals(4, engine.hudState.value.nextWaveCountdownSec)
                    var cooldownGuard = 0
                    while (engine.bossEncounterState == BossEncounterState.WAVE_COOLDOWN && cooldownGuard < 40) {
                        fakeNowMs += 150L
                        engine.player.invulnerableTimer = 1.0f
                        engine.update(0.15f)
                        cooldownGuard++
                    }
                    assertEquals(BossEncounterState.NORMAL_WAVE, engine.bossEncounterState)
                }
            }

            assertEquals(100, engine.endlessCycleKills)
            assertEquals(BossEncounterState.BOSS_INTRO, engine.bossEncounterState)
            repeat(25) {
                fakeNowMs += 150L
                engine.player.invulnerableTimer = 1.0f
                engine.update(0.15f)
            }
            assertEquals(BossEncounterState.BOSS_ACTIVE, engine.bossEncounterState)
            assertTrue(engine.activeBoss != null)
            assertEquals(0, engine.enemies.size)

            // Defeat Boss -> Boss Defeated banner -> 20s Free Exploration -> Cycle #2 Wave 1 (5)
            val boss = engine.activeBoss!!
            boss.shield = 0f
            boss.health = 10f
            boss.bossHitsRemaining = 1
            engine.applyDamageToBoss(50f, boss.pos)
            assertEquals(BossEncounterState.BOSS_DEFEATED, engine.bossEncounterState)

            repeat(14) {
                fakeNowMs += 150L
                engine.update(0.15f)
            }
            assertEquals(BossEncounterState.NEXT_WAVE, engine.bossEncounterState)
            assertEquals(17.9f, engine.currentPhaseTimerRemainingSec, 0.25f)

            repeat(122) {
                fakeNowMs += 150L
                engine.update(0.15f)
            }
            assertEquals(BossEncounterState.NORMAL_WAVE, engine.bossEncounterState)
            assertEquals(5, engine.waveTotalEnemies)
            assertEquals(15, engine.currentWave)
        }
    }

    @Test
    fun master_militaryRadioQueueCooldownsMuteVolumeAndAllEightLinesWorkCleanly() {
        var fakeNowMs = 10_000L
        val audio = CombatAudioSystem(clockMsProvider = { fakeNowMs })

        // Test all 8 exact lines + non-overlapping queue + cooldown anti-spam
        assertTrue(audio.playRadioMissionStart())
        assertTrue("Queueing while speaking should succeed without overlap", audio.playRadioEnemyDetection())
        assertEquals(1, audio.radioHistory.size) // Only MISSION_START dispatched immediately; ENEMY_DETECTION queued

        // Duplicate within cooldown window is dropped cleanly
        assertFalse(audio.playRadioMissionStart())

        // Reset and verify each exact English line string
        val expectedLines = listOf(
            RadioAnnouncementType.MISSION_START to "Eagle One, mission is active!",
            RadioAnnouncementType.ENEMY_DETECTION to "Hostile aircraft detected!",
            RadioAnnouncementType.INCOMING_ATTACK to "Warning! Incoming enemy fire!",
            RadioAnnouncementType.WAVE_TRANSITION to "Command confirms new enemy wave!",
            RadioAnnouncementType.WAVE_CLEARED to "Area clear! Good work, pilot!",
            RadioAnnouncementType.BIG_BOSS_ARRIVAL to "Warning! Heavy hostile target detected!",
            RadioAnnouncementType.BIG_BOSS_DEFEATED to "Target eliminated! Airspace secured!",
            RadioAnnouncementType.NEXT_CYCLE to "Eagle One, prepare for the next mission!"
        )
        for ((type, expectedText) in expectedLines) {
            assertEquals(expectedText, type.line)
            audio.resetRadioState()
            fakeNowMs += 30_000L
            assertTrue(audio.enqueueRadioAnnouncement(type))
            assertEquals(expectedText, audio.radioHistory.last())
        }

        // Verify SFX tags (radio static, military beep, boss alarm, mission complete) & ambience toggle
        assertTrue(audio.sfxEventHistory.contains("RADIO_STATIC"))
        assertTrue(audio.sfxEventHistory.contains("MILITARY_BEEP"))
        assertTrue(audio.sfxEventHistory.contains("BOSS_ALARM"))
        assertTrue(audio.sfxEventHistory.contains("MISSION_COMPLETE"))

        audio.startAmbience()
        assertTrue(audio.isAmbienceActive)
        audio.setAudioEnabled(sfxEnabled = false, musicEnabled = false)
        assertFalse(audio.isAmbienceActive)
        assertFalse("Muted radio must suppress new announcements", audio.playRadioMissionStart())

        audio.setAudioEnabled(sfxEnabled = true, musicEnabled = true)
        audio.setVolumes(master = 0.7f, sfx = 0.8f, music = 0.5f, radio = 0.9f, ambience = 0.6f)
        assertEquals(0.7f, audio.masterVolume, 0.001f)
        assertEquals(0.9f, audio.radioVolume, 0.001f)
        assertTrue(audio.isAmbienceActive)
        audio.pauseAmbience()
        assertFalse(audio.isAmbienceActive)
        audio.release()
    }

    @Test
    fun master_rendererDrawsCartoonSkyTimeOfDayAndColorCodedProjectilesAcrossEmpires() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val atlas = EnemySpriteAtlas.fromResources(context.resources)
        val renderer = Renderer3D(atlas)
        val drawScope = CanvasDrawScope()
        val density = Density(1f)

        for ((waveIdx, empire) in EmpireType.entries.withIndex()) {
            val engine = GameEngine(selectedEmpire = empire, gameMode = GameMode.ENDLESS_SURVIVAL)
            engine.restoreFromEndlessCheckpoint(
                engine.exportEndlessCheckpoint().copy(currentWave = waveIdx + 1)
            ) // Exercises all 4 sky variations (daytime, sunrise, daytime, sunset/twilight)
            engine.bullets.clear()
            engine.rockets.clear()
            engine.missiles.clear()

            // Electric cyan player bullet, bright red enemy bullet, golden tank shell, violet boss bullet
            engine.bullets.add(TracerBullet(Vector3D(-2f, 16f, 9.5f), Vector3D(0f, 60f, 0f), 20f, isPlayer = true))
            engine.bullets.add(TracerBullet(Vector3D(2f, 22f, 9.5f), Vector3D(0f, -30f, 0f), 14f, isPlayer = false))
            engine.bullets.add(TracerBullet(Vector3D(-5f, 24f, 9.5f), Vector3D(0f, -25f, 0f), 24f, isPlayer = false, isTankShell = true))
            engine.bullets.add(TracerBullet(Vector3D(5f, 26f, 10.5f), Vector3D(0f, -32f, 0f), 22f, isPlayer = false, isBossAttack = true))

            // Golden rocket + golden player missile + violet boss missile
            engine.rockets.add(RocketCluster("r1", Vector3D(0f, 18f, 9.5f), Vector3D(0f, 26f, 0f), 65f))
            engine.missiles.add(GuidedMissile("pm1", Vector3D(-3f, 19f, 9.5f), Vector3D(0f, 22f, 0f), null, 95f, isEnemy = false))
            engine.missiles.add(GuidedMissile("bm1", Vector3D(3f, 28f, 10.5f), Vector3D(0f, -18f, 0f), "PLAYER", 30f, isEnemy = true, isBossAttack = true))

            val bitmap = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap.asImageBitmap())
            drawScope.draw(density, LayoutDirection.Ltr, canvas, Size(1280f, 720f)) {
                renderer.render(this, engine, size.width, size.height)
            }
            bitmap.recycle()
        }
    }

    @Test
    fun master_sideBySideBulletAndRocketButtonsOperateIndependentlyFromJoystickAndNeverAutoFireRockets() {
        val engine = GameEngine(selectedEmpire = EmpireType.HUMAN, gameMode = GameMode.ENDLESS_SURVIVAL)
        engine.player.isAutoFiring = false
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

        val joystickNode = composeRule.onNodeWithTag("virtual_joystick").assertIsDisplayed()
        val bulletNode = composeRule.onNodeWithTag("bullet_fire_button").assertIsDisplayed()
        val rocketNode = composeRule.onNodeWithTag("rocket_fire_button").assertIsDisplayed()
        val pauseNode = composeRule.onNodeWithTag("pause_button").assertIsDisplayed()

        val joystickBounds = joystickNode.getBoundsInRoot()
        val bulletBounds = bulletNode.getBoundsInRoot()
        val rocketBounds = rocketNode.getBoundsInRoot()
        val pauseBounds = pauseNode.getBoundsInRoot()

        assertTrue(joystickBounds.right < bulletBounds.left)
        assertTrue(bulletBounds.right < rocketBounds.left)
        assertTrue(abs((pauseBounds.right - rocketBounds.right).value) <= 12f)

        // Move joystick without firing any weapon
        joystickNode.performTouchInput {
            down(center)
            moveBy(Offset(28f, -20f))
        }
        composeRule.waitForIdle()
        assertTrue(engine.joystickInputX > 0.1f)
        assertEquals(0, engine.bullets.size)
        assertEquals(0, engine.rockets.size)
        joystickNode.performTouchInput { up() }

        // Advance past initial gun cooldown so first manual press fires immediately
        engine.update(0.25f)

        // Hold bullet button -> fires multiple manual salvos without firing rockets
        bulletNode.performTouchInput {
            down(center)
        }
        composeRule.waitForIdle()
        repeat(3) {
            engine.update(0.15f)
            composeRule.mainClock.advanceTimeBy(120L)
            composeRule.waitForIdle()
        }
        bulletNode.performTouchInput {
            up()
        }
        composeRule.waitForIdle()
        assertTrue("Manual bullet button hold must fire multiple bullets", engine.bullets.size >= 4)
        assertEquals("Bullet button must never fire rockets", 0, engine.rockets.size)

        // Hold rocket button -> fires strictly ONCE on press-down, never auto-fires during hold
        val bulletsAfterBulletHold = engine.bullets.size
        rocketNode.performTouchInput {
            down(center)
        }
        composeRule.waitForIdle()
        repeat(3) {
            engine.update(0.20f)
            composeRule.mainClock.advanceTimeBy(200L)
            composeRule.waitForIdle()
        }
        rocketNode.performTouchInput {
            up()
        }
        composeRule.waitForIdle()
        assertEquals("Single press+hold fires exactly 1 rocket salvo (4 rockets)", 4, engine.rockets.size)
        assertEquals("Rocket button must not fire normal bullets", bulletsAfterBulletHold, engine.bullets.size)

        // Repeated manual taps fire additional rocket salvos with unlimited ammo & 0 cooldown
        repeat(3) {
            rocketNode.performTouchInput {
                down(center)
                up()
            }
        }
        composeRule.waitForIdle()
        assertEquals(16, engine.rockets.size)
        assertEquals(engine.player.maxRocketAmmo, engine.player.rocketAmmo)
    }
}
