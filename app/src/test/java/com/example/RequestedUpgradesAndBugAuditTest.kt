package com.example

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.example.game.engine.BossCombatEntity
import com.example.game.engine.BossEncounterState
import com.example.game.engine.EnemyCategory
import com.example.game.engine.EnemySpriteAtlas
import com.example.game.engine.EnemyTarget
import com.example.game.engine.FighterPassState
import com.example.game.engine.GameEngine
import com.example.game.engine.GameMode
import com.example.game.engine.Renderer3D
import com.example.game.engine.Vector3D
import com.example.game.model.EmpireType
import com.example.game.model.HelicopterClass
import com.example.game.network.ActiveFlightSession
import com.example.game.network.CampaignProgressionManager
import com.example.game.network.EndlessCheckpoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w844dp-h390dp-land")
class RequestedUpgradesAndBugAuditTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(CampaignProgressionManager.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun airEnemiesPlus75Percent_bigBossPlus50Percent_playerScaleUnchangedAcrossAllStagesAndModes() {
        val atlas = EnemySpriteAtlas.fromResources(context.resources)
        val renderer = Renderer3D(atlas)
        val drawScope = CanvasDrawScope()
        val density = Density(1f)

        assertEquals(1.75f, Renderer3D.AIR_ENEMY_SIZE_ENHANCEMENT, 0.0001f)
        assertEquals(1.50f, Renderer3D.BOSS_SIZE_ENHANCEMENT, 0.0001f)
        assertEquals(3.0f, Renderer3D.PLAYER_SCALE_MULTIPLIER, 0.0001f)

        for (heloClass in HelicopterClass.entries) {
            assertEquals(
                renderer.playerBaseScale(heloClass) * 3.0f,
                renderer.playerModelScale(heloClass),
                0.0001f
            )
        }

        val viewports = listOf(1280 to 720, 2400 to 1080)
        for ((idx, empire) in EmpireType.entries.withIndex()) {
            val heli = EnemyTarget(
                id = "h_${empire.name}",
                empire = empire,
                category = EnemyCategory.ATTACK_HELICOPTER,
                pos = Vector3D(-8f, 34f, 9.5f),
                velocity = Vector3D(2f, -1f, 0f),
                health = 100f,
                maxHealth = 100f,
                scoreValue = 450,
                unitName = "ATTACK HELICOPTER"
            )
            val jet = EnemyTarget(
                id = "j_${empire.name}",
                empire = empire,
                category = EnemyCategory.FIGHTER_AIRCRAFT,
                pos = Vector3D(10f, 38f, 10.5f),
                velocity = Vector3D(-2f, -4f, 0f),
                health = 80f,
                maxHealth = 80f,
                scoreValue = 550,
                unitName = "FIGHTER AIRCRAFT"
            )
            val boss = BossCombatEntity(
                id = "b_${empire.name}",
                empire = empire,
                name = empire.bossName,
                pos = Vector3D(0f, 44f, 12.2f),
                health = 12000f,
                maxHealth = 12000f
            )

            // Air enemies receive +75% enhancement over base air draw scale
            assertEquals(
                renderer.enemyVisualScale(EnemyCategory.ATTACK_HELICOPTER) * 1.16f * 1.75f,
                renderer.airEnemyDrawScale(heli),
                0.001f
            )
            assertEquals(
                renderer.enemyVisualScale(EnemyCategory.FIGHTER_AIRCRAFT) * 1.16f * 1.75f,
                renderer.airEnemyDrawScale(jet),
                0.001f
            )
            // Big Boss receives +50% enhancement over base boss scale (5.25f * 1.50f = 7.875f)
            assertEquals(5.25f * 1.50f, renderer.bossDrawScale(boss), 0.001f)

            val engine = GameEngine(selectedEmpire = empire, gameMode = GameMode.ENDLESS_SURVIVAL)
            engine.enemies.clear()
            engine.enemies.add(heli)
            engine.enemies.add(jet)
            engine.activeBoss = boss
            engine.player.lockedTargetId = boss.id
            engine.player.lockProgress = 1.0f

            val (w, h) = viewports[idx % viewports.size]
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap.asImageBitmap())
            drawScope.draw(density, LayoutDirection.Ltr, canvas, Size(w.toFloat(), h.toFloat())) {
                renderer.render(this, engine, size.width, size.height)
            }
            bitmap.recycle()
        }
    }

    @Test
    fun navigationDodgeAttackAndEnemyAiTacticsRemainIntact() {
        val engine = GameEngine(selectedEmpire = EmpireType.ORC, gameMode = GameMode.ENDLESS_SURVIVAL)
        engine.player.isAutoFiring = false
        repeat(160) {
            engine.player.invulnerableTimer = 1.0f
            engine.update(0.10f)
        }
        engine.enemies.clear()

        // Smooth delta-time navigation in all 4 directions
        engine.setJoystickInput(1f, 0f)
        repeat(15) { engine.update(0.016f) }
        assertTrue(engine.player.velocity.x > 4f)
        engine.setJoystickInput(-1f, -1f)
        repeat(25) { engine.update(0.016f) }
        assertTrue(engine.player.velocity.x < -3f && engine.player.velocity.y < -3f)

        // Fighter jet incoming pass -> flyby bank -> return loop AI intact
        val jet = EnemyTarget(
            id = "ai_jet",
            empire = EmpireType.ORC,
            category = EnemyCategory.FIGHTER_AIRCRAFT,
            pos = Vector3D(6f, engine.player.pos.y + 38f, 10.2f),
            velocity = Vector3D(0f, -26f, 0f),
            health = 90f,
            maxHealth = 90f,
            scoreValue = 550,
            unitName = "FIGHTER AIRCRAFT",
            fighterPassState = FighterPassState.INCOMING_PASS,
            fighterPassesRemaining = 2
        )
        engine.enemies.add(jet)
        var sawBank = false
        repeat(80) {
            engine.player.invulnerableTimer = 1.0f
            engine.update(0.08f)
            if (jet.fighterPassState == FighterPassState.FLYBY_BANK) sawBank = true
        }
        assertTrue("Enemy jet flyby bank AI must stay intact", sawBank)

        // Attack & Rocket fire remain responsive
        val beforePlayerRockets = engine.rockets.count { !it.isEnemy }
        engine.launchRocketBarrage()
        assertEquals(beforePlayerRockets + 4, engine.rockets.count { !it.isEnemy })
    }

    @Test
    fun enemiesAndBigBossAlternateAcrossAllFourCharactersAfterEveryFinishedStage() {
        val engine = GameEngine(selectedEmpire = EmpireType.DRAGON, gameMode = GameMode.ENDLESS_SURVIVAL)
        val seenVisualEmpires = mutableListOf<EmpireType>()

        for (stageCycle in 0 until 4) {
            val expectedCharacter = CampaignProgressionManager.EMPIRE_ORDER[stageCycle]
            assertEquals(expectedCharacter, engine.currentEndlessCharacterEmpire())

            // Advance past exploration/cooldown until regular wave enemies spawn
            var spawnGuard = 0
            while (engine.enemies.isEmpty() && spawnGuard < 200) {
                engine.player.invulnerableTimer = 1.0f
                engine.update(0.15f)
                spawnGuard++
            }
            assertTrue("Cycle $stageCycle must spawn air enemies", engine.enemies.isNotEmpty())
            assertTrue(
                "Cycle $stageCycle enemy helos/jets must wear alternating character $expectedCharacter",
                engine.enemies.all { it.visualEmpire == expectedCharacter }
            )

            // Finish all 100 kills of this cycle
            val targetTotalKills = (stageCycle + 1) * 100
            var killGuard = 0
            while (engine.endlessTotalRegularKills < targetTotalKills && killGuard < 4000) {
                engine.player.invulnerableTimer = 1.0f
                val rem = targetTotalKills - engine.endlessTotalRegularKills
                if (engine.bossEncounterState == BossEncounterState.NORMAL_WAVE && engine.enemies.isNotEmpty()) {
                    engine.enemies.take(rem).forEach { it.health = 0f }
                }
                engine.update(0.15f)
                killGuard++
            }

            // Advance into Big Boss Active
            var bossGuard = 0
            while (engine.bossEncounterState != BossEncounterState.BOSS_ACTIVE && bossGuard < 80) {
                engine.player.invulnerableTimer = 1.0f
                engine.update(0.15f)
                bossGuard++
            }
            val boss = engine.activeBoss
            assertNotNull("Cycle $stageCycle must spawn Big Boss", boss)
            assertEquals(
                "Cycle $stageCycle Big Boss must alternate to character $expectedCharacter",
                expectedCharacter,
                boss!!.visualEmpire
            )
            seenVisualEmpires.add(boss.visualEmpire)

            // Defeat Big Boss -> finish stage and enter next cycle
            engine.applyDamageToBoss(
                damage = boss.maxHealth * 5f,
                hitPos = boss.pos.copy(),
                discreteHits = boss.maxBossHits + 10
            )
            var nextGuard = 0
            while (engine.bossEncounterState != BossEncounterState.NORMAL_WAVE && nextGuard < 200) {
                engine.player.invulnerableTimer = 1.0f
                engine.update(0.15f)
                nextGuard++
            }
        }

        assertEquals(
            listOf(EmpireType.DRAGON, EmpireType.ALIEN, EmpireType.ORC, EmpireType.HUMAN),
            seenVisualEmpires
        )
        // After 4 finished stages, Cycle 5 wraps smoothly back to DRAGON
        assertEquals(EmpireType.DRAGON, engine.currentEndlessCharacterEmpire())
    }

    @Test
    fun offlineDisconnectAndLegacyCampaignSessionMigrateCleanlyAndEnforceEndlessContinuation() {
        val prefs = context.getSharedPreferences(CampaignProgressionManager.PREFS_NAME, Context.MODE_PRIVATE)
        val manager = CampaignProgressionManager(prefs = prefs)
        val uidLegacy = "pilot_legacy_campaign_migrate"

        // 1. Legacy persisted CAMPAIGN ActiveFlightSession must migrate safely into ENDLESS_SURVIVAL without crash or loss
        val legacyJson = org.json.JSONObject().apply {
            put("gameMode", "CAMPAIGN")
            put("empire", EmpireType.ORC.name)
            put("stageNumber", 3)
            put("isRoadToMillion", false)
            put("wasInterruptedInBattle", true)
            put("updatedAtMs", 1000L)
        }.toString()
        prefs.edit().putString("active_flight_session_json_$uidLegacy", legacyJson).commit()

        val migratedSession = manager.loadActiveFlightSession(uidLegacy)
        assertNotNull(migratedSession)
        assertEquals(GameMode.ENDLESS_SURVIVAL, migratedSession!!.gameMode)
        assertEquals(EmpireType.ORC, migratedSession.empire)
        assertTrue(migratedSession.wasInterruptedInBattle)

        val migratedReconnect = StageContinuationResolver.resolveInterruptedReconnect(
            uid = uidLegacy,
            session = migratedSession,
            progressionManager = manager
        )
        assertNotNull(migratedReconnect)
        assertEquals(GameMode.ENDLESS_SURVIVAL, migratedReconnect!!.gameMode)
        assertEquals(EmpireType.ORC, migratedReconnect.targetEmpire)

        // 2. Test Endless Battle 4-Empire checkpoint offline drop & enforced continuation
        val uidEndless = "pilot_endless_offline"
        val alienEndlessCp = EndlessCheckpoint(
            currentWave = 9,
            wavesCompleted = 8,
            activeEmpire = EmpireType.ALIEN,
            playerX = -6f,
            playerY = 410f,
            hearts = 5,
            hitsRemainingInHeart = 9,
            score = 88500,
            kills = 62,
            confirmedCreditsEarned = 900,
            waveEnemiesDefeated = 3,
            waveTotalEnemies = 5,
            totalRegularKills = 62,
            cycleKills = 62,
            bossesDefeated = 1
        )
        manager.saveEndlessCheckpoint(uidEndless, alienEndlessCp)
        manager.saveActiveFlightSession(
            uidEndless,
            ActiveFlightSession(
                gameMode = GameMode.ENDLESS_SURVIVAL,
                empire = EmpireType.ALIEN,
                wasInterruptedInBattle = true
            )
        )

        val loadedEndlessCp = manager.loadEndlessCheckpoint(uidEndless, EmpireType.ALIEN)
        assertNotNull(loadedEndlessCp)
        assertEquals(9, loadedEndlessCp!!.currentWave)

        val endlessReconnect = StageContinuationResolver.resolveInterruptedReconnect(
            uid = uidEndless,
            session = manager.loadActiveFlightSession(uidEndless)!!,
            progressionManager = manager
        )
        assertNotNull(endlessReconnect)
        assertEquals(GameMode.ENDLESS_SURVIVAL, endlessReconnect!!.gameMode)
        assertEquals(EmpireType.ALIEN, endlessReconnect.targetEmpire)
        assertEquals(9, endlessReconnect.endlessCheckpoint?.currentWave)
        assertEquals(1, endlessReconnect.endlessCheckpoint?.bossesDefeated)

        // Manual break (clearing interrupted flag) preserves Endless checkpoint while cancelling forced auto-resume
        manager.clearInterruptedFlightFlag(uidEndless)
        val pausedSession = manager.loadActiveFlightSession(uidEndless)!!
        assertFalse(pausedSession.wasInterruptedInBattle)
        assertNull(StageContinuationResolver.resolveInterruptedReconnect(uidEndless, pausedSession, manager))
        assertNotNull(manager.loadEndlessCheckpoint(uidEndless, EmpireType.ALIEN))
    }
}
