package com.example

import com.example.game.engine.Camera3D
import com.example.game.engine.FramePerfMonitor
import com.example.game.engine.GameEngine
import com.example.game.engine.GameMode
import com.example.game.model.EmpireType
import com.example.game.network.EndlessCheckpoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil

/**
 * Phase 1 deterministic JVM benchmark measuring GameEngine.update() frame-time
 * distribution across all four empires under sustained Endless combat, plus
 * finite-value and bounded-loop regression tests.
 */
class Phase1FreezeAuditBenchmarkTest {

    @Test
    fun benchmark_engineUpdate_allEmpires_percentilesAndLongFrames() {
        val framesPerEmpire = 600 // 10 seconds @ 60Hz per empire
        val allNanos = LongArray(framesPerEmpire * EmpireType.entries.size)
        var cursor = 0

        for (empire in EmpireType.entries) {
            val engine = GameEngine(
                selectedEmpire = empire,
                audioSystem = null,
                gameMode = GameMode.ENDLESS_SURVIVAL
            )
            // Warm up JIT for stable timing
            repeat(60) {
                engine.setJoystickInput(0.5f, 0.7f)
                engine.fireManualBullets(respectFireRate = true)
                engine.update(1f / 60f)
            }

            var long16 = 0
            var long33 = 0
            var long50 = 0
            val empNanos = LongArray(framesPerEmpire)
            for (i in 0 until framesPerEmpire) {
                val moveX = if ((i / 45) % 2 == 0) 0.7f else -0.7f
                engine.setJoystickInput(moveX, 0.8f)
                engine.fireManualBullets(respectFireRate = true)
                if (i % 90 == 0) engine.launchRocketBarrage()
                if (i % 150 == 0) engine.launchMissiles()

                val t0 = System.nanoTime()
                engine.update(1f / 60f)
                val dtNs = System.nanoTime() - t0
                empNanos[i] = dtNs
                allNanos[cursor++] = dtNs
                val ms = dtNs / 1_000_000.0
                if (ms > 16.67) long16++
                if (ms > 33.33) long33++
                if (ms > 50.0) long50++
            }
            printStats("ENGINE[$empire]", empNanos, long16, long33, long50)
        }

        var total16 = 0
        var total33 = 0
        var total50 = 0
        for (ns in allNanos) {
            val ms = ns / 1_000_000.0
            if (ms > 16.67) total16++
            if (ms > 33.33) total33++
            if (ms > 50.0) total50++
        }
        printStats("ENGINE[ALL_4_EMPIRES]", allNanos, total16, total33, total50)
        assertTrue(allNanos.isNotEmpty())
    }

    @Test
    fun framePerfMonitor_computesPercentilesAndLongFrameCounts() {
        val monitor = FramePerfMonitor(streamLabel = "TEST", capacity = 100)
        for (ms in 1L..100L) {
            monitor.recordUpdateNanos(ms * 1_000_000L, isDebug = false)
        }
        val snap = monitor.updateSnapshot()
        assertEquals(100, snap.sampleCount)
        assertEquals(100L, snap.totalFrames)
        assertEquals(50.0, snap.p50Ms, 0.01)
        assertEquals(90.0, snap.p90Ms, 0.01)
        assertEquals(95.0, snap.p95Ms, 0.01)
        assertEquals(99.0, snap.p99Ms, 0.01)
        assertEquals(100.0, snap.maxMs, 0.01)
        assertEquals(84L, snap.over16Ms) // 17..100
        assertEquals(67L, snap.over33Ms) // 34..100
        assertEquals(50L, snap.over50Ms) // 51..100
    }

    @Test
    fun camera3D_updateFollow_recoversFromNonFiniteInputsAndState() {
        val camera = Camera3D(
            x = Float.NaN,
            y = Float.POSITIVE_INFINITY,
            z = Float.NEGATIVE_INFINITY
        )
        camera.zoom = Float.NaN
        camera.targetZoom = Float.POSITIVE_INFINITY
        camera.screenShake = Float.NaN

        camera.updateFollow(
            targetX = Float.NaN,
            targetY = Float.POSITIVE_INFINITY,
            delta = Float.NaN,
            velX = Float.POSITIVE_INFINITY,
            velY = Float.NEGATIVE_INFINITY,
            targetZ = Float.NaN,
            velZ = Float.NaN
        )

        assertTrue(camera.x.isFinite())
        assertTrue(camera.y.isFinite())
        assertTrue(camera.z.isFinite())
        assertTrue(camera.zoom.isFinite())
        assertTrue(camera.targetZoom.isFinite())
        assertTrue(camera.screenShake.isFinite())
    }

    @Test
    fun gameEngine_extremeAndNonFiniteCoordinates_neverHangEnvironmentLoop() {
        val engine = GameEngine(
            selectedEmpire = EmpireType.DRAGON,
            audioSystem = null,
            gameMode = GameMode.ENDLESS_SURVIVAL
        )

        // 1. Non-finite checkpoint coordinates
        engine.restoreFromEndlessCheckpoint(
            testCheckpoint(
                empire = EmpireType.DRAGON,
                playerX = Float.NaN,
                playerY = Float.POSITIVE_INFINITY
            )
        )
        assertTrue(engine.player.pos.x.isFinite())
        assertTrue(engine.player.pos.y.isFinite())
        assertTrue(engine.structures.size <= GameEngine.MAX_STRUCTURES)

        // 2. Huge jump that previously looped millions of times
        engine.restoreFromEndlessCheckpoint(
            testCheckpoint(
                empire = EmpireType.HUMAN,
                playerX = 0f,
                playerY = 1_000_000f
            )
        )
        engine.update(1f / 60f)
        assertTrue(engine.player.pos.y.isFinite())
        assertTrue(engine.structures.size <= GameEngine.MAX_STRUCTURES)

        // 3. Float precision stall regime where (y + 30f == y)
        engine.restoreFromEndlessCheckpoint(
            testCheckpoint(
                empire = EmpireType.ORC,
                playerX = 0f,
                playerY = 1.0e9f
            )
        )
        engine.update(1f / 60f)
        assertTrue(engine.structures.size <= GameEngine.MAX_STRUCTURES)
    }

    private fun testCheckpoint(
        empire: EmpireType,
        playerX: Float,
        playerY: Float
    ) = EndlessCheckpoint(
        currentWave = 1,
        wavesCompleted = 0,
        activeEmpire = empire,
        playerX = playerX,
        playerY = playerY,
        hearts = 5,
        hitsRemainingInHeart = 10,
        score = 0,
        kills = 0,
        confirmedCreditsEarned = 0,
        waveEnemiesDefeated = 0,
        waveTotalEnemies = 5
    )

    private fun printStats(label: String, samples: LongArray, l16: Int, l33: Int, l50: Int) {
        val sorted = samples.copyOf().apply { sort() }
        fun pct(p: Double): Double {
            if (sorted.isEmpty()) return 0.0
            val idx = (ceil(p * sorted.size).toInt() - 1).coerceIn(0, sorted.lastIndex)
            return sorted[idx] / 1_000_000.0
        }
        val maxMs = sorted.last() / 1_000_000.0
        println(
            "$label n=${sorted.size} " +
                "P50=${"%.3f".format(pct(0.50))}ms " +
                "P90=${"%.3f".format(pct(0.90))}ms " +
                "P95=${"%.3f".format(pct(0.95))}ms " +
                "P99=${"%.3f".format(pct(0.99))}ms " +
                "MAX=${"%.3f".format(maxMs)}ms " +
                ">16.7ms=$l16 >33.3ms=$l33 >50ms=$l50"
        )
    }
}
