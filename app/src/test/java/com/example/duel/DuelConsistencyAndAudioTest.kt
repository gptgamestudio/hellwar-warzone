package com.example.duel

import com.example.game.audio.CombatAudioSystem
import com.example.game.audio.RadioAnnouncementType
import com.example.game.duel.ai.DuelAiController
import com.example.game.duel.ai.DuelAiDifficulty
import com.example.game.duel.engine.DuelEngine
import com.example.game.duel.model.DuelConfig
import com.example.game.duel.model.DuelInputState
import com.example.game.duel.model.DuelMatchStatus
import com.example.game.duel.model.DuelOutcome
import com.example.game.duel.model.DuelPilotLoadout
import com.example.game.duel.model.DuelProjectileKind
import com.example.game.duel.model.DuelStatBalanceMode
import com.example.game.duel.model.DuelWinReason
import com.example.game.duel.model.PilotSlot
import com.example.game.duel.ui.DuelAudioCoordinator
import com.example.game.duel.ui.DuelCameraFraming
import com.example.game.engine.Camera3D
import com.example.game.engine.Vector3D
import com.example.game.model.EmpireType
import com.example.game.model.HelicopterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs

class DuelConsistencyAndAudioTest {

    @Test
    fun `all four helicopters and all four war zones follow identical endless up down left right and standoff rules`() {
        for (empire in EmpireType.entries) {
            for (heloClass in HelicopterClass.entries) {
                val config = DuelConfig(
                    countdownSec = 0f,
                    empire = empire,
                    statBalanceMode = DuelStatBalanceMode.STANDARDIZED
                )
                assertTrue("Endless airspace must be enabled in $empire", config.endlessArena)
                assertTrue("AI standoff must be enabled in $empire", config.enforceAiStandoff)
                assertEquals(108f, config.resolveAiMinSeparationDistance(), 0.001f)

                val engine = DuelEngine(
                    config = config,
                    player1Loadout = DuelPilotLoadout("P1", "PLAYER", heloClass),
                    player2Loadout = DuelPilotLoadout("AI_2", "AI", heloClass)
                )
                val ai = DuelAiController(difficulty = DuelAiDifficulty.TACTICAL, aiSlot = PilotSlot.PLAYER_2)

                // Move player laterally past old East wall and forward straight toward AI
                engine.player1.pos = Vector3D(config.maxX - 4f, -35f, 9.5f)
                engine.player2.pos = Vector3D(config.maxX - 4f, 45f, 9.5f)
                val p1StartY = engine.player1.pos.y

                var maxObservedX = engine.player1.pos.x
                repeat(90) { step ->
                    val p1In = DuelInputState(
                        moveX = if (step < 45) 1f else -1f,
                        moveY = 1f,
                        isFiringMg = step % 3 == 0,
                        fireMissile = step == 10,
                        fireRockets = step == 20
                    )
                    val p2In = ai.computeInput(engine.state.value, config, DuelEngine.FIXED_DT)
                    engine.stepFixed(p1In, p2In)
                    if (engine.player1.pos.x > maxObservedX) {
                        maxObservedX = engine.player1.pos.x
                    }

                    assertEquals("$empire/$heloClass P1 must always face North", 0f, engine.player1.headingAngle, 0.001f)
                    assertEquals("$empire/$heloClass AI must always face South", PI.toFloat(), engine.player2.headingAngle, 0.001f)
                    assertTrue(
                        "$empire/$heloClass AI must stay >= 108f ahead of P1",
                        engine.player2.pos.y >= engine.player1.pos.y + 108f - 0.5f
                    )
                }

                // Player moved freely past old East boundary and Northward
                assertTrue("$empire/$heloClass P1 must fly past old maxX in endless mode (maxX=$maxObservedX)", maxObservedX > config.maxX)
                assertTrue("$empire/$heloClass P1 must move freely North (y=${engine.player1.pos.y})", engine.player1.pos.y > p1StartY + 15f)

                // Camera stays upright and tracks player smoothly
                val cam = Camera3D(x = 0f, y = -35f + Camera3D.DEFAULT_FOLLOW_Y, z = Camera3D.DEFAULT_FOLLOW_Z)
                DuelCameraFraming.updateCamera(
                    camera = cam,
                    p1Pos = engine.player1.pos,
                    p2Pos = engine.player2.pos,
                    deltaSec = 0.05f,
                    config = config,
                    p1Vel = engine.player1.velocity,
                    p1HeadingAngle = engine.player1.headingAngle
                )
                assertTrue("$empire/$heloClass camera tracks player X freely", cam.x > 0f)
                assertTrue("$empire/$heloClass camera stays within valid Z envelope", cam.z in 34f..54f)

                // Mutual homing missiles & rockets always target opposing pilot
                engine.player1.missileAmmo = 2
                engine.player1.missileCooldown = 0f
                engine.player1.rocketAmmo = 8
                engine.player1.rocketCooldown = 0f
                engine.player2.missileAmmo = 2
                engine.player2.missileCooldown = 0f
                engine.player2.flareActiveTimer = 0f
                engine.player1.flareActiveTimer = 0f
                engine.projectiles.clear()

                engine.stepFixed(
                    p1Input = DuelInputState(fireMissile = true, fireRockets = true),
                    p2Input = DuelInputState(fireMissile = true)
                )
                val p1Missile = engine.projectiles.single { it.ownerId == "P1" && it.kind == DuelProjectileKind.GUIDED_MISSILE }
                val p2Missile = engine.projectiles.single { it.ownerId == "AI_2" && it.kind == DuelProjectileKind.GUIDED_MISSILE }
                val p1Rockets = engine.projectiles.filter { it.ownerId == "P1" && it.kind == DuelProjectileKind.MRL_ROCKET }
                assertEquals("AI_2", p1Missile.targetId)
                assertEquals("P1", p2Missile.targetId)
                assertTrue(p1Rockets.isNotEmpty() && p1Rockets.all { it.targetId == "AI_2" })
            }
        }
    }

    @Test
    fun `duel audio coordinator restores military radio voice cues combat sfx mute respect and reset`() {
        var fakeClockMs = 1_000L
        val audio = CombatAudioSystem(context = null, clockMsProvider = { fakeClockMs })
        val coordinator = DuelAudioCoordinator(localPilotId = "P1", clockMsProvider = { fakeClockMs })

        val engine = DuelEngine(
            config = DuelConfig(countdownSec = 0.05f, startingDistance = 80f)
        )

        // Baseline during countdown
        coordinator.onSnapshot(engine.state.value, audio)
        assertTrue(audio.radioHistory.isEmpty())

        // Advance into ACTIVE -> MISSION_START dispatched and ENEMY_DETECTION queued cleanly
        repeat(4) {
            fakeClockMs += 17L
            engine.stepFixed()
            coordinator.onSnapshot(engine.state.value, audio)
        }
        assertEquals(DuelMatchStatus.ACTIVE, engine.status)
        assertTrue(
            "Start transition must announce MISSION_START via radio voice",
            audio.radioHistory.contains(RadioAnnouncementType.MISSION_START.line)
        )
        audio.completeActiveRadioForTest()
        assertTrue(
            "Start transition must also dispatch ENEMY_DETECTION without overlap",
            audio.radioHistory.contains(RadioAnnouncementType.ENEMY_DETECTION.line)
        )
        audio.completeActiveRadioForTest()

        // Incoming AI missile triggers INCOMING_ATTACK warning
        fakeClockMs += 5_000L
        engine.stepFixed(p2Input = DuelInputState(fireMissile = true))
        coordinator.onSnapshot(engine.state.value, audio)
        assertTrue(
            "AI missile launch must announce incoming fire via radio voice",
            audio.radioHistory.contains(RadioAnnouncementType.INCOMING_ATTACK.line)
        )
        audio.completeActiveRadioForTest()

        // Victory triggers BIG_BOSS_DEFEATED ("Target eliminated! Airspace secured!")
        fakeClockMs += 5_000L
        engine.player2.shield = 0f
        engine.player2.armor = 0f
        engine.player2.health = 1f
        engine.player2.applySequentialDamage(5f)
        engine.stepFixed()
        assertEquals(DuelMatchStatus.FINISHED, engine.status)
        assertEquals(DuelOutcome.Victory("P1", "P2", DuelWinReason.OPPONENT_DESTROYED), engine.outcome)
        coordinator.onSnapshot(engine.state.value, audio)
        assertTrue(
            "Victory must announce target elimination via radio voice",
            audio.radioHistory.contains(RadioAnnouncementType.BIG_BOSS_DEFEATED.line)
        )

        // Independent radio mute must suppress radio announcements while keeping SFX enabled
        audio.setAudioEnabled(sfxEnabled = true, musicEnabled = true, radioEnabled = false)
        coordinator.reset(audio)
        assertFalse(audio.playRadioMissionStart())
        assertTrue(audio.isRadioMuted)
        assertFalse(audio.isMuted)

        // Releasing audio cleanly shuts down without exceptions
        audio.release()
        assertFalse(audio.playRadioEnemyDetection())
    }
}
