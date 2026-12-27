package com.example

import com.example.game.duel.engine.DuelEngine
import com.example.game.duel.model.DuelConfig
import com.example.game.duel.model.DuelInputState
import com.example.game.duel.model.DuelMovementTuning
import com.example.game.duel.model.DuelPilotLoadout
import com.example.game.duel.model.DuelStatBalanceMode
import com.example.game.engine.GameEngine
import com.example.game.engine.GameMode
import com.example.game.model.EmpireType
import com.example.game.model.HelicopterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class Phase2DMovementTest {

    private fun newEndlessEngine(empire: EmpireType = EmpireType.DRAGON): GameEngine {
        return GameEngine(selectedEmpire = empire, gameMode = GameMode.ENDLESS_SURVIVAL).apply {
            enemies.clear()
            player.invulnerableTimer = 10f
        }
    }

    private fun newDuelEngine(
        heloClassP1: HelicopterClass = HelicopterClass.SCOUT,
        heloClassP2: HelicopterClass = HelicopterClass.SCOUT,
        endlessArena: Boolean = true,
        minX: Float = -240f,
        maxX: Float = 240f,
        minY: Float = -240f,
        maxY: Float = 240f
    ): DuelEngine {
        val config = DuelConfig(
            minX = minX,
            maxX = maxX,
            minY = minY,
            maxY = maxY,
            countdownSec = 0f,
            endlessArena = endlessArena,
            statBalanceMode = DuelStatBalanceMode.STANDARDIZED
        )
        return DuelEngine(
            config = config,
            player1Loadout = DuelPilotLoadout("P1", "P1", heloClassP1),
            player2Loadout = DuelPilotLoadout("P2", "P2", heloClassP2)
        )
    }

    @Test
    fun endless_immediateResponseWithoutVelocityTeleportJump() {
        val engine = newEndlessEngine()
        val maxSpeed = engine.player.flightSpeed
        val startX = engine.player.pos.x

        engine.setJoystickInput(1f, 0f)
        engine.update(1f / 60f)
        val velAfter1Frame = engine.player.velocity.x
        val dxAfter1Frame = engine.player.pos.x - startX

        assertTrue("First frame must respond promptly (vx=$velAfter1Frame, max=$maxSpeed)", velAfter1Frame > maxSpeed * 0.20f)
        assertTrue("First frame must preserve momentum (not teleport to max speed)", velAfter1Frame < maxSpeed * 0.55f)
        assertTrue("First frame must produce positive displacement ($dxAfter1Frame)", dxAfter1Frame > 0.05f)

        repeat(2) {
            engine.player.invulnerableTimer = 10f
            engine.update(1f / 60f)
        }
        val velAfter3Frames = engine.player.velocity.x
        assertTrue("Velocity builds smoothly by frame 3 ($velAfter3Frames vs $velAfter1Frame)", velAfter3Frames > velAfter1Frame)
        assertTrue("Velocity never exceeds max speed ($velAfter3Frames vs $maxSpeed)", velAfter3Frames <= maxSpeed + 0.01f)
    }

    @Test
    fun endless_smoothAccelerationAndControlledStoppingWithZeroDrift() {
        val engine = newEndlessEngine()
        val maxSpeed = engine.player.flightSpeed

        engine.setJoystickInput(1f, 1f)
        repeat(45) {
            engine.player.invulnerableTimer = 10f
            engine.update(1f / 60f)
        }
        val cruiseSpeed = hypot(engine.player.velocity.x, engine.player.velocity.y)
        assertTrue("Cruise diagonal speed approaches maxSpeed ($cruiseSpeed vs $maxSpeed)", cruiseSpeed > maxSpeed * 0.96f)
        assertTrue("Cruise diagonal speed stays normalized ($cruiseSpeed vs $maxSpeed)", cruiseSpeed <= maxSpeed + 0.05f)

        // Release stick: controlled stopping without abrupt single-frame halt
        engine.setJoystickInput(0f, 0f)
        engine.update(1f / 60f)
        val speedAfter1Idle = hypot(engine.player.velocity.x, engine.player.velocity.y)
        assertTrue("Should decelerate smoothly on first idle frame ($speedAfter1Idle vs $cruiseSpeed)", speedAfter1Idle in 1f..cruiseSpeed * 0.85f)

        // Within ~0.35s (21 frames) velocity settles to exact 0f
        repeat(20) {
            engine.player.invulnerableTimer = 10f
            engine.update(1f / 60f)
        }
        assertEquals("Horizontal velocity must settle to exact zero", 0f, engine.player.velocity.x, 0f)
        assertEquals("Vertical velocity must settle to exact zero", 0f, engine.player.velocity.y, 0f)

        // Zero unintended drift after settling (only constant auto-scroll remains on Y)
        val settledX = engine.player.pos.x
        val settledY = engine.player.pos.y
        repeat(30) {
            engine.player.invulnerableTimer = 10f
            engine.update(1f / 60f)
        }
        assertEquals("No lateral drift after stop", settledX, engine.player.pos.x, 0.0001f)
        val expectedAutoScroll = GameEngine.AUTO_SCROLL_SPEED * 0.5f
        assertEquals("Only auto-scroll advances Y after stop", expectedAutoScroll, engine.player.pos.y - settledY, 0.05f)
    }

    @Test
    fun endless_directionReversalIsCrispAndBoundedAcrossBothAxes() {
        val engine = newEndlessEngine()
        val maxSpeed = engine.player.flightSpeed

        // Build full +X velocity
        engine.setJoystickInput(1f, 0f)
        repeat(45) {
            engine.player.invulnerableTimer = 10f
            engine.update(1f / 60f)
        }
        assertTrue(engine.player.velocity.x > maxSpeed * 0.95f)

        // Flip to -X and verify faster turnaround than normal accel without overshoot
        engine.setJoystickInput(-1f, 0f)
        repeat(6) {
            engine.player.invulnerableTimer = 10f
            engine.update(1f / 60f)
            assertTrue("X velocity never overshoots max speed during reversal", abs(engine.player.velocity.x) <= maxSpeed + 0.05f)
        }
        assertTrue("Reversal on X clears positive momentum swiftly (vx=${engine.player.velocity.x})", engine.player.velocity.x < -maxSpeed * 0.55f)

        // Build full +Y velocity then flip to -Y
        engine.setJoystickInput(0f, 1f)
        repeat(45) {
            engine.player.invulnerableTimer = 10f
            engine.update(1f / 60f)
        }
        assertTrue(engine.player.velocity.y > maxSpeed * 0.95f)

        engine.setJoystickInput(0f, -1f)
        repeat(6) {
            engine.player.invulnerableTimer = 10f
            engine.update(1f / 60f)
            assertTrue("Y velocity never overshoots max speed during reversal", abs(engine.player.velocity.y) <= maxSpeed + 0.05f)
        }
        assertTrue("Reversal on Y clears positive momentum swiftly (vy=${engine.player.velocity.y})", engine.player.velocity.y < -maxSpeed * 0.50f)
    }

    @Test
    fun endless_diagonalMovementMatchesCardinalSpeedNormalization() {
        val cardinal = newEndlessEngine()
        val diagonal = newEndlessEngine()

        cardinal.setJoystickInput(1f, 0f)
        diagonal.setJoystickInput(1f, 1f)

        repeat(48) {
            cardinal.player.invulnerableTimer = 10f
            diagonal.player.invulnerableTimer = 10f
            cardinal.update(1f / 60f)
            diagonal.update(1f / 60f)
        }

        val cardinalSpeed = hypot(cardinal.player.velocity.x, cardinal.player.velocity.y)
        val diagonalSpeed = hypot(diagonal.player.velocity.x, diagonal.player.velocity.y)
        assertTrue(
            "Diagonal speed ($diagonalSpeed) must not exceed cardinal max speed ($cardinalSpeed)",
            diagonalSpeed <= cardinalSpeed + 0.1f
        )
        assertEquals("Diagonal speed tracks normalized cardinal speed", cardinalSpeed, diagonalSpeed, 0.25f)
    }

    @Test
    fun endless_frameRateConsistencyAcross60_90_120Hz() {
        fun simulateAtHz(hz: Int): Pair<Float, Float> {
            val engine = newEndlessEngine()
            val dt = 1f / hz
            val frames = (0.8f * hz).toInt()
            val startX = engine.player.pos.x
            val startY = engine.player.pos.y
            engine.setJoystickInput(1f, 1f)
            repeat(frames) {
                engine.player.invulnerableTimer = 10f
                engine.update(dt)
            }
            return (engine.player.pos.x - startX) to (engine.player.pos.y - startY)
        }

        val (dx60, dy60) = simulateAtHz(60)
        val (dx90, dy90) = simulateAtHz(90)
        val (dx120, dy120) = simulateAtHz(120)

        assertTrue("60Hz vs 90Hz dx consistent ($dx60 vs $dx90)", abs(dx60 - dx90) < 0.35f)
        assertTrue("60Hz vs 120Hz dx consistent ($dx60 vs $dx120)", abs(dx60 - dx120) < 0.35f)
        assertTrue("90Hz vs 120Hz dx consistent ($dx90 vs $dx120)", abs(dx90 - dx120) < 0.25f)

        assertTrue("60Hz vs 90Hz dy consistent ($dy60 vs $dy90)", abs(dy60 - dy90) < 0.35f)
        assertTrue("60Hz vs 120Hz dy consistent ($dy60 vs $dy120)", abs(dy60 - dy120) < 0.35f)
        assertTrue("90Hz vs 120Hz dy consistent ($dy90 vs $dy120)", abs(dy90 - dy120) < 0.25f)
    }

    @Test
    fun endless_worldBoundariesClampAndClearWallPushVelocity() {
        val engine = newEndlessEngine()
        engine.player.pos.x = engine.maxX - 0.1f
        engine.player.velocity.x = 30f
        engine.setJoystickInput(1f, 0f)
        engine.update(1f / 60f)

        assertEquals("Right boundary clamps X", engine.maxX, engine.player.pos.x, 0.001f)
        assertEquals("Wall-push velocity cleared at maxX", 0f, engine.player.velocity.x, 0f)

        // Pulling away from edge responds immediately with negative velocity
        engine.setJoystickInput(-1f, 0f)
        engine.update(1f / 60f)
        assertTrue("Pulling away from maxX immediately moves left (vx=${engine.player.velocity.x})", engine.player.velocity.x < -3f)
        assertTrue("Player departs maxX on first pull-away frame", engine.player.pos.x < engine.maxX)

        // Left boundary
        engine.player.pos.x = engine.minX + 0.1f
        engine.player.velocity.x = -30f
        engine.setJoystickInput(-1f, 0f)
        engine.update(1f / 60f)
        assertEquals("Left boundary clamps X", engine.minX, engine.player.pos.x, 0.001f)
        assertEquals("Wall-push velocity cleared at minX", 0f, engine.player.velocity.x, 0f)

        // Bottom boundary
        engine.player.pos.y = engine.minY + 0.05f
        engine.player.velocity.y = -30f
        engine.setJoystickInput(0f, -1f)
        engine.update(1f / 60f)
        assertEquals("Bottom boundary clamps Y", engine.minY, engine.player.pos.y, 0.001f)
        assertEquals("Downward wall-push velocity cleared at minY", 0f, engine.player.velocity.y, 0f)
    }

    @Test
    fun endless_allFourEmpiresPreserveResponsiveMovementAndFiniteSafety() {
        for (empire in EmpireType.entries) {
            val engine = newEndlessEngine(empire)
            engine.player.velocity.x = Float.NaN
            engine.player.velocity.y = Float.POSITIVE_INFINITY
            engine.player.velocity.z = Float.NEGATIVE_INFINITY
            engine.setJoystickInput(Float.NaN, Float.POSITIVE_INFINITY)
            engine.update(1f / 60f)

            assertTrue("$empire pos.x finite", engine.player.pos.x.isFinite())
            assertTrue("$empire pos.y finite", engine.player.pos.y.isFinite())
            assertTrue("$empire pos.z finite", engine.player.pos.z.isFinite())
            assertTrue("$empire velocity.x finite", engine.player.velocity.x.isFinite())
            assertTrue("$empire velocity.y finite", engine.player.velocity.y.isFinite())
            assertTrue("$empire velocity.z finite", engine.player.velocity.z.isFinite())

            val startX = engine.player.pos.x
            engine.setJoystickInput(1f, 0f)
            repeat(15) {
                engine.player.invulnerableTimer = 10f
                engine.update(1f / 60f)
            }
            assertTrue("$empire responds cleanly after non-finite recovery", engine.player.pos.x - startX > 3f)
        }
    }

    @Test
    fun duel_frameRateConsistencyAcross60_90_120Hz() {
        fun simulateAtHz(hz: Int): Pair<Float, Float> {
            val engine = newDuelEngine(HelicopterClass.SCOUT, HelicopterClass.SCOUT)
            val dt = 1f / hz
            val frames = (0.8f * hz).toInt()
            val startX = engine.player1.pos.x
            val startY = engine.player1.pos.y
            val input = DuelInputState(moveX = 1f, moveY = 1f)
            repeat(frames) {
                engine.update(dt, p1Input = input, p2Input = DuelInputState())
            }
            return (engine.player1.pos.x - startX) to (engine.player1.pos.y - startY)
        }

        val (dx60, dy60) = simulateAtHz(60)
        val (dx90, dy90) = simulateAtHz(90)
        val (dx120, dy120) = simulateAtHz(120)

        assertTrue("Duel 60Hz vs 90Hz dx consistent ($dx60 vs $dx90)", abs(dx60 - dx90) < 0.9f)
        assertTrue("Duel 60Hz vs 120Hz dx consistent ($dx60 vs $dx120)", abs(dx60 - dx120) < 0.9f)
        assertTrue("Duel 60Hz vs 90Hz dy consistent ($dy60 vs $dy90)", abs(dy60 - dy90) < 0.9f)
        assertTrue("Duel 60Hz vs 120Hz dy consistent ($dy60 vs $dy120)", abs(dy60 - dy120) < 0.9f)
    }

    @Test
    fun duel_allFourClassesPreserveHierarchyControlledStopDiagonalAndBounds() {
        val tuning = DuelMovementTuning()
        assertTrue(
            "Scout > Stealth > UltimateWar > HeavyGunship decel responsiveness preserved",
            tuning.scout.decelRate > tuning.stealth.decelRate &&
                tuning.stealth.decelRate > tuning.ultimateWar.decelRate &&
                tuning.ultimateWar.decelRate > tuning.heavyGunship.decelRate
        )
        assertTrue(
            "Reverse acceleration stronger than normal acceleration for every class",
            HelicopterClass.entries.all { cls ->
                val t = tuning.forClass(cls)
                t.reverseAccelRate > t.normalAccelRate && t.decelRate > 0f
            }
        )

        val cruiseSpeeds = mutableMapOf<HelicopterClass, Float>()
        for (cls in HelicopterClass.entries) {
            val engine = newDuelEngine(cls, cls)
            val cardinalInput = DuelInputState(moveX = 1f, moveY = 0f)
            val diagEngine = newDuelEngine(cls, cls)
            val diagInput = DuelInputState(moveX = 1f, moveY = 1f)

            repeat(50) {
                engine.stepFixed(p1Input = cardinalInput, p2Input = DuelInputState(moveX = -1f))
                diagEngine.stepFixed(p1Input = diagInput, p2Input = DuelInputState())
            }
            val cardinalSpeed = hypot(engine.player1.velocity.x, engine.player1.velocity.y)
            val diagonalSpeed = hypot(diagEngine.player1.velocity.x, diagEngine.player1.velocity.y)
            cruiseSpeeds[cls] = cardinalSpeed

            assertEquals(
                "$cls P1/P2 acceleration symmetry",
                abs(engine.player1.velocity.x),
                abs(engine.player2.velocity.x),
                0.001f
            )
            assertTrue(
                "$cls diagonal speed ($diagonalSpeed) must not exceed cardinal ($cardinalSpeed)",
                diagonalSpeed <= cardinalSpeed + 0.1f
            )

            // Release to controlled stop (exact 0f within 0.4s for agile classes, 0.5s for heavy)
            val settleSteps = if (cls == HelicopterClass.HEAVY_GUNSHIP) 30 else 24
            repeat(settleSteps) {
                engine.stepFixed(p1Input = DuelInputState(), p2Input = DuelInputState())
            }
            assertEquals("$cls settles X velocity to exact zero", 0f, engine.player1.velocity.x, 0f)
            assertEquals("$cls settles Y velocity to exact zero", 0f, engine.player1.velocity.y, 0f)
        }

        assertTrue(
            "Class speed hierarchy preserved ($cruiseSpeeds)",
            cruiseSpeeds[HelicopterClass.SCOUT]!! > cruiseSpeeds[HelicopterClass.ULTIMATE_WAR]!! &&
                cruiseSpeeds[HelicopterClass.ULTIMATE_WAR]!! > cruiseSpeeds[HelicopterClass.STEALTH]!! &&
                cruiseSpeeds[HelicopterClass.STEALTH]!! > cruiseSpeeds[HelicopterClass.HEAVY_GUNSHIP]!!
        )

        // Bounded arena clamp + wall-push velocity clear + non-finite recovery
        val bounded = newDuelEngine(
            heloClassP1 = HelicopterClass.SCOUT,
            heloClassP2 = HelicopterClass.SCOUT,
            endlessArena = false,
            minX = -100f,
            maxX = 100f,
            minY = -100f,
            maxY = 100f
        )
        bounded.player1.pos.x = 99.5f
        bounded.player1.velocity.x = 40f
        bounded.stepFixed(p1Input = DuelInputState(moveX = 1f))
        assertEquals("Bounded duel clamps P1 at maxX", 100f, bounded.player1.pos.x, 0.001f)
        assertEquals("Bounded duel clears wall-push velocity at maxX", 0f, bounded.player1.velocity.x, 0f)

        bounded.player1.velocity.x = Float.NaN
        bounded.player1.velocity.y = Float.POSITIVE_INFINITY
        bounded.stepFixed(p1Input = DuelInputState(moveX = Float.NaN, moveY = Float.NEGATIVE_INFINITY))
        assertTrue("Duel P1 pos.x finite after NaN input/velocity", bounded.player1.pos.x.isFinite())
        assertTrue("Duel P1 pos.y finite after Inf input/velocity", bounded.player1.pos.y.isFinite())
        assertTrue("Duel P1 velocity.x finite after NaN input/velocity", bounded.player1.velocity.x.isFinite())
        assertTrue("Duel P1 velocity.y finite after Inf input/velocity", bounded.player1.velocity.y.isFinite())
    }
}
