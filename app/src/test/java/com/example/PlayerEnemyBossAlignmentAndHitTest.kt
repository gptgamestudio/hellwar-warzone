package com.example

import com.example.game.engine.BossEncounterState
import com.example.game.engine.EnemyCategory
import com.example.game.engine.GameEngine
import com.example.game.engine.GameMode
import com.example.game.model.EmpireType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerEnemyBossAlignmentAndHitTest {

    private fun advanceToStage1Wave1(engine: GameEngine) {
        var guard = 0
        while (engine.bossEncounterState != BossEncounterState.NORMAL_WAVE && guard < 240) {
            engine.player.invulnerableTimer = 1.0f
            engine.update(0.10f)
            guard++
        }
    }

    private fun advanceStage1ToActiveBoss(engine: GameEngine) {
        var guard = 0
        while (engine.endlessTotalRegularKills < 100 && guard < 4000) {
            engine.player.invulnerableTimer = 1.0f
            if (engine.bossEncounterState == BossEncounterState.NORMAL_WAVE && engine.enemies.isNotEmpty()) {
                val needed = 100 - engine.endlessTotalRegularKills
                engine.enemies.take(needed).forEach { it.health = 0f }
            }
            engine.update(0.15f)
            guard++
        }
        assertEquals(100, engine.endlessTotalRegularKills)

        var bossGuard = 0
        while (engine.bossEncounterState != BossEncounterState.BOSS_ACTIVE && bossGuard < 100) {
            engine.player.invulnerableTimer = 1.0f
            engine.update(0.15f)
            bossGuard++
        }
        assertEquals(BossEncounterState.BOSS_ACTIVE, engine.bossEncounterState)
        assertNotNull(engine.activeBoss)
    }

    private fun totalPlayerSurvivalPool(engine: GameEngine): Float {
        val p = engine.player
        return p.shield + p.armor + (p.hearts * p.hitsPerHeart + p.hitsRemainingInHeart) * 20f
    }

    @Test
    fun playerHelicopterRemainsAlignedOrBelowEnemiesAndBigBossAcrossAllEmpiresAndStage1() {
        val modes = listOf(GameMode.CAMPAIGN, GameMode.ENDLESS_SURVIVAL)
        for (mode in modes) {
            for (empire in EmpireType.entries) {
                val engine = GameEngine(
                    selectedEmpire = empire,
                    gameMode = mode,
                    isRoadToMillionMode = (mode == GameMode.ENDLESS_SURVIVAL)
                )
                engine.player.isAutoFiring = false
                if (mode == GameMode.ENDLESS_SURVIVAL) {
                    advanceToStage1Wave1(engine)
                }

                // Exercise hover, forward climb, lateral strafe, and reverse flight
                val inputs = listOf(0f to 0f, 0f to 1f, 1f to 0.4f, 0f to -1f, 0f to 0f)
                for ((ix, iy) in inputs) {
                    engine.setJoystickInput(ix, iy)
                    repeat(25) {
                        engine.player.invulnerableTimer = 1.0f
                        engine.update(0.05f)
                    }
                    val activeHelis = engine.enemies.filter { it.category == EnemyCategory.ATTACK_HELICOPTER }
                    val activeJets = engine.enemies.filter { it.category == EnemyCategory.FIGHTER_AIRCRAFT }
                    assertTrue("$mode/$empire should have active air enemies", activeHelis.isNotEmpty() || activeJets.isNotEmpty())

                    for (enemy in engine.enemies) {
                        assertTrue(
                            "$mode/$empire ${enemy.category} (z=${enemy.pos.z}) must stay aligned or above player (z=${engine.player.pos.z})",
                            enemy.pos.z >= engine.player.pos.z - 0.15f
                        )
                        val pProj = engine.camera.project(engine.player.pos, 1280f, 720f)!!
                        val eProj = engine.camera.project(enemy.pos, 1280f, 720f)
                        if (eProj != null && enemy.pos.y > engine.player.pos.y + 8f) {
                            assertTrue(
                                "$mode/$empire player screenY (${pProj.screenPos.y}) must sit below enemy screenY (${eProj.screenPos.y})",
                                pProj.screenPos.y > eProj.screenPos.y + 24f
                            )
                        }
                    }
                }

                // Now engage Big Boss and verify alignment + screen separation
                engine.setJoystickInput(0f, 0.5f)
                if (mode == GameMode.ENDLESS_SURVIVAL) {
                    advanceStage1ToActiveBoss(engine)
                } else {
                    engine.enemies.clear()
                    engine.spawnEmpireBoss()
                }
                val boss = engine.activeBoss
                assertNotNull("$mode/$empire boss must spawn", boss)
                boss!!

                repeat(30) {
                    engine.player.invulnerableTimer = 1.0f
                    engine.update(0.05f)
                    assertTrue(
                        "$mode/$empire Big Boss (z=${boss.pos.z}) must remain above player (z=${engine.player.pos.z})",
                        boss.pos.z > engine.player.pos.z + 0.4f
                    )
                    assertTrue(
                        "$mode/$empire Big Boss (y=${boss.pos.y}) must maintain forward separation ahead of player (y=${engine.player.pos.y})",
                        boss.pos.y >= engine.player.pos.y + 24f
                    )
                    val pProj = engine.camera.project(engine.player.pos, 1280f, 720f)!!
                    val bProj = engine.camera.project(boss.pos, 1280f, 720f)!!
                    assertTrue(
                        "$mode/$empire player screenY (${pProj.screenPos.y}) must remain clearly below Big Boss screenY (${bProj.screenPos.y})",
                        pProj.screenPos.y > bProj.screenPos.y + 70f
                    )
                }
            }
        }
    }

    @Test
    fun regularEnemyHelicoptersAndFighterJetsReliablyHitPlayerAcrossAllEmpiresAndStage1() {
        val modes = listOf(GameMode.CAMPAIGN, GameMode.ENDLESS_SURVIVAL)
        for (mode in modes) {
            for (empire in EmpireType.entries) {
                val engine = GameEngine(
                    selectedEmpire = empire,
                    gameMode = mode,
                    isRoadToMillionMode = (mode == GameMode.ENDLESS_SURVIVAL)
                )
                engine.player.isAutoFiring = false
                if (mode == GameMode.ENDLESS_SURVIVAL) {
                    advanceToStage1Wave1(engine)
                }
                engine.player.invulnerableTimer = 0f
                val initialPool = totalPlayerSurvivalPool(engine)

                // Let enemy formation engage un-evaded player for up to 7 seconds
                var damaged = false
                repeat(140) {
                    engine.update(0.05f)
                    if (totalPlayerSurvivalPool(engine) < initialPool) {
                        damaged = true
                    }
                }
                assertTrue(
                    "$mode/$empire regular enemies must reliably hit stationary un-evaded player (initial=$initialPool, now=${totalPlayerSurvivalPool(engine)})",
                    damaged
                )
            }
        }
    }

    @Test
    fun bigBossAttacksReliablyHitPlayerAndPlayerWeaponsHitHigherBossAcrossAllEmpires() {
        val modes = listOf(GameMode.CAMPAIGN, GameMode.ENDLESS_SURVIVAL)
        for (mode in modes) {
            for (empire in EmpireType.entries) {
                val engine = GameEngine(
                    selectedEmpire = empire,
                    gameMode = mode,
                    isRoadToMillionMode = (mode == GameMode.ENDLESS_SURVIVAL)
                )
                engine.player.isAutoFiring = false
                if (mode == GameMode.ENDLESS_SURVIVAL) {
                    advanceStage1ToActiveBoss(engine)
                } else {
                    engine.enemies.clear()
                    engine.spawnEmpireBoss()
                }
                val boss = engine.activeBoss!!
                engine.player.invulnerableTimer = 0f
                val initialPool = totalPlayerSurvivalPool(engine)
                val initialBossHp = boss.health

                // Let Big Boss patrol and run full attack cycles for up to 8 seconds against un-evaded player
                var bossHitPlayer = false
                repeat(160) {
                    engine.update(0.05f)
                    if (totalPlayerSurvivalPool(engine) < initialPool) {
                        bossHitPlayer = true
                    }
                }
                assertTrue(
                    "$mode/$empire Big Boss must reliably hit stationary un-evaded player (initial=$initialPool, now=${totalPlayerSurvivalPool(engine)})",
                    bossHitPlayer
                )

                // Also verify player bullets & rockets still hit the higher-altitude Big Boss cleanly
                engine.player.pos.x = boss.pos.x
                repeat(15) { step ->
                    engine.player.invulnerableTimer = 1.0f
                    engine.player.pos.x = boss.pos.x
                    engine.fireManualBullets(respectFireRate = false)
                    if (step == 0) engine.launchRocketBarrage()
                    engine.update(0.05f)
                }
                assertTrue(
                    "$mode/$empire player autocannon & rockets must still hit slightly-higher Big Boss",
                    boss.health < initialBossHp || boss.shield < boss.maxShield
                )
            }
        }
    }
}
