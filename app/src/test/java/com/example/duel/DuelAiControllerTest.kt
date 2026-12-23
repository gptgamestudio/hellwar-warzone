package com.example.duel

import com.example.game.duel.ai.DuelAiController
import com.example.game.duel.ai.DuelAiDifficulty
import com.example.game.duel.ai.DuelAiPosture
import com.example.game.duel.engine.DuelEngine
import com.example.game.duel.model.DuelConfig
import com.example.game.duel.model.DuelInputState
import com.example.game.duel.model.DuelMatchStatus
import com.example.game.duel.model.DuelPilotLoadout
import com.example.game.duel.model.DuelProjectile
import com.example.game.duel.model.DuelProjectileKind
import com.example.game.duel.model.DuelStatBalanceMode
import com.example.game.duel.model.PilotSlot
import com.example.game.duel.ui.DuelCameraFraming
import com.example.game.engine.Camera3D
import com.example.game.engine.Vector3D
import com.example.game.model.HelicopterClass
import com.example.game.model.HelicopterUpgrades
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

class DuelAiControllerTest {

    @Test
    fun `five second countdown locks AI and combat until exact START transition`() {
        val config = DuelConfig(
            countdownSec = 5.0f,
            matchDurationSec = 120f,
            startingDistance = 84f
        )
        val engine = DuelEngine(
            config = config,
            player1Loadout = DuelPilotLoadout(pilotId = "P1", callsign = "HUMAN"),
            player2Loadout = DuelPilotLoadout(pilotId = "AI_2", callsign = "AI")
        )
        val ai = DuelAiController(
            difficulty = DuelAiDifficulty.ACE,
            aiSlot = PilotSlot.PLAYER_2
        )

        val p1Start = engine.player1.pos.copy()
        val p2Start = engine.player2.pos.copy()

        val aggressivePlayerInput = DuelInputState(
            moveX = 1f,
            moveY = 1f,
            isFiringMg = true,
            fireRockets = true,
            fireMissile = true,
            activateFlare = true,
            activateOverdrive = false
        )

        // Steps 1..299 remain inside 5.0s countdown (299 * 1/60 = 4.9833s)
        repeat(299) { step ->
            val aiInput = ai.computeInput(engine.state.value, config, DuelEngine.FIXED_DT)
            assertEquals("AI must return zero input during countdown step $step", DuelInputState(), aiInput)

            engine.stepFixed(p1Input = aggressivePlayerInput, p2Input = aiInput)
            assertEquals(DuelMatchStatus.COUNTDOWN, engine.status)
            assertEquals(120f, engine.matchTimeRemainingSec, 0.001f)
            assertTrue("No projectiles may spawn during countdown", engine.projectiles.isEmpty())
            assertEquals(p1Start.x, engine.player1.pos.x, 0.001f)
            assertEquals(p1Start.y, engine.player1.pos.y, 0.001f)
            assertEquals(p2Start.x, engine.player2.pos.x, 0.001f)
            assertEquals(p2Start.y, engine.player2.pos.y, 0.001f)
        }

        // Step 300 completes 5.0s and unlocks ACTIVE status for START!
        val transitionAiInput = ai.computeInput(engine.state.value, config, DuelEngine.FIXED_DT)
        assertEquals(DuelInputState(), transitionAiInput)
        engine.stepFixed(p1Input = aggressivePlayerInput, p2Input = transitionAiInput)
        assertEquals(DuelMatchStatus.ACTIVE, engine.status)
        assertEquals(0f, engine.countdownRemainingSec, 0.001f)

        // Step 301 is the first live combat step: AI & timer become active
        val firstActiveAiInput = ai.computeInput(engine.state.value, config, DuelEngine.FIXED_DT)
        assertFalse(firstActiveAiInput.activateOverdrive)
        assertTrue(
            "AI must immediately take tactical action once START unlocks",
            abs(firstActiveAiInput.moveX) > 0.01f ||
                abs(firstActiveAiInput.moveY) > 0.01f ||
                firstActiveAiInput.isFiringMg
        )
        engine.stepFixed(p1Input = DuelInputState(), p2Input = firstActiveAiInput)
        assertTrue("Match timer must start counting down after START!", engine.matchTimeRemainingSec < 120f)
    }

    @Test
    fun `overdrive plasma remains permanently disabled for AI across all difficulties`() {
        for (difficulty in DuelAiDifficulty.entries) {
            val config = DuelConfig(countdownSec = 0f, statBalanceMode = DuelStatBalanceMode.HANGAR_SCALED)
            val engine = DuelEngine(config = config)
            val ai = DuelAiController(difficulty = difficulty, aiSlot = PilotSlot.PLAYER_2)

            // Force 100% Overdrive charge to verify AI never triggers activateOverdrive
            engine.player2.overdriveCharge = 100f

            repeat(60) {
                engine.player2.overdriveCharge = 100f
                val aiInput = ai.computeInput(engine.state.value, config, DuelEngine.FIXED_DT)
                assertFalse(
                    "Overdrive must remain disabled for $difficulty",
                    aiInput.activateOverdrive
                )
                engine.stepFixed(p1Input = DuelInputState(), p2Input = aiInput)
                assertTrue(
                    "No Overdrive plasma bolts may be fired in Phase 2",
                    engine.projectiles.none { it.kind == DuelProjectileKind.PLASMA_OVERDRIVE }
                )
            }
        }
    }

    @Test
    fun `all four helicopter classes operate tactically within bounded arena`() {
        val upgrades = HelicopterUpgrades(
            engineLevel = 3,
            armorLevel = 3,
            weaponLevel = 3,
            defenseLevel = 3,
            radarLevel = 3
        )
        for (heloClass in HelicopterClass.entries) {
            for (balanceMode in listOf(DuelStatBalanceMode.HANGAR_SCALED, DuelStatBalanceMode.STANDARDIZED)) {
                val config = DuelConfig(countdownSec = 0f, statBalanceMode = balanceMode, endlessArena = false)
                val engine = DuelEngine(
                    config = config,
                    player1Loadout = DuelPilotLoadout(
                        pilotId = "P1",
                        callsign = "PLAYER",
                        heloClass = HelicopterClass.SCOUT,
                        upgrades = upgrades
                    ),
                    player2Loadout = DuelPilotLoadout(
                        pilotId = "AI_2",
                        callsign = "AI_${heloClass.name}",
                        heloClass = heloClass,
                        upgrades = upgrades
                    )
                )
                val ai = DuelAiController(difficulty = DuelAiDifficulty.VETERAN, aiSlot = PilotSlot.PLAYER_2)
                val initialPos = engine.player2.pos.copy()

                repeat(240) { step ->
                    val playerStrafe = sin(step * 0.05f) * 0.85f
                    val p1Input = DuelInputState(
                        moveX = playerStrafe,
                        moveY = 0.25f,
                        isFiringMg = step % 2 == 0
                    )
                    val p2Input = ai.computeInput(engine.state.value, config, DuelEngine.FIXED_DT)
                    assertTrue(p2Input.moveX in -1f..1f)
                    assertTrue(p2Input.moveY in -1f..1f)
                    assertFalse(p2Input.activateOverdrive)

                    engine.stepFixed(p1Input = p1Input, p2Input = p2Input)
                    assertTrue(engine.player2.pos.x in config.minX..config.maxX)
                    assertTrue(engine.player2.pos.y in config.minY..config.maxY)
                }

                val movedDist = kotlin.math.hypot(
                    engine.player2.pos.x - initialPos.x,
                    engine.player2.pos.y - initialPos.y
                )
                assertTrue(
                    "AI flying $heloClass ($balanceMode) must actively maneuver (moved=$movedDist)",
                    movedDist > 2.0f
                )
            }
        }
    }

    @Test
    fun `ai dodges incoming guided missile corridor and triggers countermeasure flares`() {
        val config = DuelConfig(countdownSec = 0f)
        val engine = DuelEngine(config = config)
        val ai = DuelAiController(difficulty = DuelAiDifficulty.VETERAN, aiSlot = PilotSlot.PLAYER_2)

        // Inject an incoming P1 guided missile closing on AI from 18 units away
        engine.projectiles.add(
            DuelProjectile(
                id = "incoming_missile",
                ownerId = engine.player1.pilotId,
                targetId = engine.player2.pilotId,
                kind = DuelProjectileKind.GUIDED_MISSILE,
                pos = Vector3D(0.1f, engine.player2.pos.y - 18f, 9.5f),
                velocity = Vector3D(0f, 48f, 0f),
                damage = 28f,
                splashRadius = 4f,
                life = 3f,
                homingTurnRate = 6.4f,
                maxSpeed = 52f
            )
        )
        // Step once without moving AI so the snapshot includes the closing projectile cleanly
        engine.stepFixed(DuelInputState(), DuelInputState())

        val aiInput = ai.computeInput(engine.state.value, config, DuelEngine.FIXED_DT)
        assertTrue("AI should deploy flares against incoming locked missile", aiInput.activateFlare)
        assertTrue("AI should laterally evade incoming missile corridor", abs(aiInput.moveX) > 0.25f)

        // Execute the AI's flare input and confirm the missile is intercepted
        engine.stepFixed(p1Input = DuelInputState(), p2Input = aiInput)
        assertTrue("AI flare timer should become active", engine.player2.flareActiveTimer > 0f)
        assertTrue(
            "Active flare should intercept close incoming guided missile",
            engine.projectiles.none { it.id == "incoming_missile" }
        )
    }

    @Test
    fun `ai launches guided missiles on sufficient lock and holds fire when player flares`() {
        val config = DuelConfig(countdownSec = 0f)
        val engine = DuelEngine(config = config)
        val ai = DuelAiController(difficulty = DuelAiDifficulty.VETERAN, aiSlot = PilotSlot.PLAYER_2)

        // Position opponent directly ahead within radar range
        engine.player1.pos = Vector3D(0f, -8f, 9.5f)
        engine.player2.pos = Vector3D(0f, 40f, 9.5f)
        val baseSnapshot = engine.state.value

        // 1. Insufficient target lock progress -> must NOT fire guided missiles
        val lowLockSnapshot = baseSnapshot.copy(
            player1 = baseSnapshot.player1.copy(pos = Vector3D(0f, -8f, 9.5f), flareActiveTimer = 0f),
            player2 = baseSnapshot.player2.copy(
                pos = Vector3D(0f, 40f, 9.5f),
                lockedTargetId = baseSnapshot.player1.pilotId,
                lockProgress = 0.40f
            )
        )
        val lowLockInput = ai.computeInput(lowLockSnapshot, config, DuelEngine.FIXED_DT)
        assertFalse("AI must not waste missiles before reaching lock threshold", lowLockInput.fireMissile)

        // 2. Sufficient target lock + opponent not flaring -> fires guided missiles
        ai.reset()
        val lockedSnapshot = baseSnapshot.copy(
            player1 = baseSnapshot.player1.copy(pos = Vector3D(0f, -8f, 9.5f), flareActiveTimer = 0f),
            player2 = baseSnapshot.player2.copy(
                pos = Vector3D(0f, 40f, 9.5f),
                lockedTargetId = baseSnapshot.player1.pilotId,
                lockProgress = 0.85f
            )
        )
        val lockedInput = ai.computeInput(lockedSnapshot, config, DuelEngine.FIXED_DT)
        assertTrue("AI must launch guided missiles once target lock is established", lockedInput.fireMissile)
        assertTrue("AI should also engage aligned rockets", lockedInput.fireRockets)

        // 3. Opponent actively flaring -> suppress both missiles and rockets
        ai.reset()
        val flaringOpponentSnapshot = baseSnapshot.copy(
            player1 = baseSnapshot.player1.copy(pos = Vector3D(0f, -8f, 9.5f), flareActiveTimer = 0.9f),
            player2 = baseSnapshot.player2.copy(
                pos = Vector3D(0f, 40f, 9.5f),
                lockedTargetId = baseSnapshot.player1.pilotId,
                lockProgress = 0.95f
            )
        )
        val suppressInput = ai.computeInput(flaringOpponentSnapshot, config, DuelEngine.FIXED_DT)
        assertFalse("AI must hold guided missiles while opponent flares are active", suppressInput.fireMissile)
        assertFalse("AI must hold rocket salvo while opponent flares are active", suppressInput.fireRockets)
    }

    @Test
    fun `ai adapts tactical posture between shield recovery kiting and pressure`() {
        val config = DuelConfig(countdownSec = 0f)
        val engine = DuelEngine(config = config)
        val baseSnapshot = engine.state.value

        // Depleted AI shield & damaged hull vs healthy opponent -> RECOVER_SHIELDS
        val kitingAi = DuelAiController(difficulty = DuelAiDifficulty.VETERAN, aiSlot = PilotSlot.PLAYER_2)
        val damagedSnapshot = baseSnapshot.copy(
            player2 = baseSnapshot.player2.copy(
                shield = baseSnapshot.player2.maxShield * 0.08f,
                armor = baseSnapshot.player2.maxArmor * 0.45f,
                health = baseSnapshot.player2.maxHealth * 0.70f
            )
        )
        kitingAi.computeInput(damagedSnapshot, config, DuelEngine.FIXED_DT)
        assertEquals(DuelAiPosture.RECOVER_SHIELDS, kitingAi.currentPosture)

        // Opponent shields down while AI maintains strong shields -> PRESSURE
        val pressureAi = DuelAiController(difficulty = DuelAiDifficulty.VETERAN, aiSlot = PilotSlot.PLAYER_2)
        val pressureSnapshot = baseSnapshot.copy(
            player1 = baseSnapshot.player1.copy(shield = 0f),
            player2 = baseSnapshot.player2.copy(shield = baseSnapshot.player2.maxShield * 0.90f)
        )
        pressureAi.computeInput(pressureSnapshot, config, DuelEngine.FIXED_DT)
        assertEquals(DuelAiPosture.PRESSURE, pressureAi.currentPosture)
    }

    @Test
    fun `difficulty presets scale reaction speed lead aiming and flare sensitivity`() {
        assertTrue(DuelAiDifficulty.ACE.decisionIntervalSec < DuelAiDifficulty.VETERAN.decisionIntervalSec)
        assertTrue(DuelAiDifficulty.VETERAN.decisionIntervalSec < DuelAiDifficulty.TACTICAL.decisionIntervalSec)
        assertTrue(DuelAiDifficulty.TACTICAL.decisionIntervalSec < DuelAiDifficulty.ROOKIE.decisionIntervalSec)

        assertTrue(DuelAiDifficulty.ACE.leadPredictionFactor > DuelAiDifficulty.ROOKIE.leadPredictionFactor)
        assertTrue(DuelAiDifficulty.ACE.flareReactionRadius > DuelAiDifficulty.ROOKIE.flareReactionRadius)

        val config = DuelConfig(countdownSec = 0f)
        val engine = DuelEngine(config = config)
        val baseSnapshot = engine.state.value
        val fastLateralPlayer = baseSnapshot.copy(
            player1 = baseSnapshot.player1.copy(
                pos = Vector3D(18f, -55f, 9.5f),
                velocity = Vector3D(18f, 0f, 0f)
            ),
            player2 = baseSnapshot.player2.copy(
                pos = Vector3D(18f, 35f, 9.5f)
            )
        )

        val rookieAi = DuelAiController(difficulty = DuelAiDifficulty.ROOKIE, aiSlot = PilotSlot.PLAYER_2)
        val aceAi = DuelAiController(difficulty = DuelAiDifficulty.ACE, aiSlot = PilotSlot.PLAYER_2)

        val rookieInput = rookieAi.computeInput(fastLateralPlayer, config, DuelEngine.FIXED_DT)
        val aceInput = aceAi.computeInput(fastLateralPlayer, config, DuelEngine.FIXED_DT)

        assertTrue(
            "ACE lead prediction should track further ahead in +X than ROOKIE (ace=${aceInput.moveX}, rookie=${rookieInput.moveX})",
            aceInput.moveX > rookieInput.moveX
        )
    }

    @Test
    fun `dual helicopter camera framing keeps both aircraft visible on landscape viewports at 10x distance`() {
        val defaultCfg = DuelConfig()
        val (p1Y, p2Y) = defaultCfg.computeSpawnYCoordinates()
        assertEquals(-420f, p1Y, 0.001f)
        assertEquals(420f, p2Y, 0.001f)

        val p1Spawn = Vector3D(0f, p1Y, 9.5f)
        val p2Spawn = Vector3D(0f, p2Y, 9.5f)
        val camTarget = DuelCameraFraming.computeCameraTarget(p1Spawn, p2Spawn, defaultCfg)
        val camera = Camera3D(x = camTarget.x, y = camTarget.y, z = camTarget.z)

        val viewports = listOf(
            1920f to 1080f,
            2400f to 1080f,
            800f to 400f
        )

        for ((width, height) in viewports) {
            val p1Proj = camera.project(p1Spawn, width, height)
            val p2Proj = camera.project(p2Spawn, width, height)
            assertNotNull("Player 1 must be projected in viewport ${width}x$height", p1Proj)
            assertNotNull("AI Opponent must be projected in viewport ${width}x$height", p2Proj)

            val p1Screen = p1Proj!!.screenPos
            val p2Screen = p2Proj!!.screenPos
            assertTrue(p1Screen.x in 0f..width)
            assertTrue(p1Screen.y in 0f..height)
            assertTrue(p2Screen.x in 0f..width)
            assertTrue(p2Screen.y in 0f..height)
            assertTrue("Opponent must render above player in landscape duel frame", p2Screen.y < p1Screen.y)
        }

        // Verify exploring far edges and flying past opponent still keeps local pilot centered in viewport
        val edgeCases = listOf(
            Vector3D(-200f, -300f, 9.5f) to Vector3D(200f, 350f, 9.5f),
            Vector3D(180f, 220f, 9.5f) to Vector3D(-120f, -240f, 9.5f)
        )
        for ((p1Pos, p2Pos) in edgeCases) {
            val target = DuelCameraFraming.computeCameraTarget(p1Pos, p2Pos, defaultCfg)
            val edgeCam = Camera3D(x = target.x, y = target.y, z = target.z)
            val p1Proj = edgeCam.project(p1Pos, 1920f, 1080f)
            assertNotNull("Local pilot must remain projected when exploring", p1Proj)
            assertTrue(p1Proj!!.screenPos.x in 0f..1920f)
            assertTrue(p1Proj.screenPos.y in 0f..1080f)
        }
    }

    @Test
    fun `ai launches single guided missile with 1 ammo remaining without firing overdrive`() {
        val config = DuelConfig(countdownSec = 0f)
        val engine = DuelEngine(config = config)
        val ai = DuelAiController(difficulty = DuelAiDifficulty.VETERAN, aiSlot = PilotSlot.PLAYER_2)

        engine.player1.pos = Vector3D(0f, -8f, 9.5f)
        engine.player2.pos = Vector3D(0f, 40f, 9.5f)
        engine.player2.missileAmmo = 1
        engine.player2.missileCooldown = 0f
        engine.player2.lockedTargetId = engine.player1.pilotId
        engine.player2.lockProgress = 0.90f

        val baseSnapshot = engine.state.value
        val readySnapshot = baseSnapshot.copy(
            player1 = engine.player1.copySnapshot(),
            player2 = engine.player2.copySnapshot()
        )

        val aiInput = ai.computeInput(readySnapshot, config, DuelEngine.FIXED_DT)
        assertTrue("AI must launch guided missile when exactly 1 missile remains", aiInput.fireMissile)
        assertFalse(aiInput.activateOverdrive)

        engine.stepFixed(p1Input = DuelInputState(), p2Input = aiInput)
        assertEquals(0, engine.player2.missileAmmo)
        assertEquals(
            1,
            engine.projectiles.count { it.ownerId == engine.player2.pilotId && it.kind == DuelProjectileKind.GUIDED_MISSILE }
        )
    }

    @Test
    fun `ai closes 10x starting distance in endless airspace maintains standoff and finishes winnable battle`() {
        val config = DuelConfig(countdownSec = 0f, statBalanceMode = DuelStatBalanceMode.HANGAR_SCALED)
        assertTrue(config.endlessArena)
        assertTrue(config.enforceAiStandoff)
        assertEquals(840f, config.resolveClampedStartingDistance(), 0.001f)
        val minSep = config.resolveAiMinSeparationDistance()

        val engine = DuelEngine(
            config = config,
            player1Loadout = DuelPilotLoadout("P1", "HUMAN", HelicopterClass.SCOUT),
            player2Loadout = DuelPilotLoadout("AI_2", "AI", HelicopterClass.SCOUT)
        )
        val ai1 = DuelAiController(difficulty = DuelAiDifficulty.TACTICAL, aiSlot = PilotSlot.PLAYER_1)
        val ai2 = DuelAiController(difficulty = DuelAiDifficulty.VETERAN, aiSlot = PilotSlot.PLAYER_2)

        // Simulate up to full 180s match at 60 FPS
        var reachedCombatRange = false
        for (step in 1..(180 * 60)) {
            val snap = engine.state.value
            val p1In = ai1.computeInput(snap, config, DuelEngine.FIXED_DT)
            val p2In = ai2.computeInput(snap, config, DuelEngine.FIXED_DT)
            engine.stepFixed(p1In, p2In)

            val sep = abs(engine.player2.pos.y - engine.player1.pos.y)
            assertTrue(
                "AI standoff must remain >= $minSep (actual=$sep, p1Y=${engine.player1.pos.y}, p2Y=${engine.player2.pos.y})",
                engine.player2.pos.y >= engine.player1.pos.y + minSep - 0.5f
            )
            if (sep <= minSep + 20f) {
                reachedCombatRange = true
            }
            if (engine.status == DuelMatchStatus.FINISHED) {
                break
            }
        }

        assertTrue("Opponents must close 840u starting distance into combat range", reachedCombatRange)
        assertEquals(DuelMatchStatus.FINISHED, engine.status)
        assertTrue(
            "10x distance + high HP duel should last beyond 12s (actual=${engine.elapsedMatchSec}s)",
            engine.elapsedMatchSec > 12f
        )
    }

    @Test
    fun `camera smoothly follows player across full arena independent of heading and opponent position`() {
        val cfg = DuelConfig()
        val cam = Camera3D(x = 0f, y = -420f + Camera3D.DEFAULT_FOLLOW_Y, z = Camera3D.DEFAULT_FOLLOW_Z)

        // Flying to far East/North wall while opponent stays far South-West -> camera tracks player freely, never tethered back to P2
        val p1Corner = Vector3D(cfg.maxX, cfg.maxY - 10f, 9.5f)
        val p2Opposite = Vector3D(cfg.minX, cfg.minY + 10f, 9.5f)
        val cornerTarget = DuelCameraFraming.computeCameraTarget(
            p1Pos = p1Corner,
            p2Pos = p2Opposite,
            config = cfg,
            p1Vel = Vector3D(35f, 20f, 0f),
            p1HeadingAngle = kotlin.math.PI.toFloat() * 0.25f
        )
        assertTrue(
            "Camera must follow player out to maxX without artificial X clamp blocking arena exploration (targetX=${cornerTarget.x})",
            cornerTarget.x >= cfg.maxX
        )
        assertTrue(
            "Camera must track player near maxY without being dragged backward by opponent (targetY=${cornerTarget.y})",
            cornerTarget.y > cfg.maxY - 40f
        )

        // Turning South shifts camera follow Y smoothly so player remains clear of lower HUD without jumping
        val northTarget = DuelCameraFraming.computeCameraTarget(
            p1Pos = Vector3D(0f, 0f, 9.5f),
            p2Pos = Vector3D(0f, -60f, 9.5f),
            config = cfg,
            p1Vel = Vector3D(0f, 30f, 0f),
            p1HeadingAngle = 0f
        )
        val southTarget = DuelCameraFraming.computeCameraTarget(
            p1Pos = Vector3D(0f, 0f, 9.5f),
            p2Pos = Vector3D(0f, -60f, 9.5f),
            config = cfg,
            p1Vel = Vector3D(0f, -30f, 0f),
            p1HeadingAngle = kotlin.math.PI.toFloat()
        )
        assertTrue(
            "Turning South adjusts camera Y framing smoothly for clear South visibility",
            southTarget.y < northTarget.y - 12f
        )

        repeat(40) {
            DuelCameraFraming.updateCamera(
                camera = cam,
                p1Pos = Vector3D(120f, 180f, 9.5f),
                p2Pos = p2Opposite,
                deltaSec = DuelEngine.FIXED_DT,
                config = cfg,
                p1Vel = Vector3D(25f, 15f, 0f),
                p1HeadingAngle = 0.8f
            )
        }
        assertTrue("Smooth follow camera catches up toward player position", cam.x > 80f && cam.y > 100f)
    }

    @Test
    fun `ai maintains fixed opposing facing and standoff distance while strafing up down left right`() {
        val config = DuelConfig(countdownSec = 0f)
        val minSep = config.resolveAiMinSeparationDistance()
        val engine = DuelEngine(
            config = config,
            player1Loadout = DuelPilotLoadout("P1", "PLAYER", HelicopterClass.SCOUT),
            player2Loadout = DuelPilotLoadout("AI_2", "AI", HelicopterClass.HEAVY_GUNSHIP)
        )
        val ai = DuelAiController(difficulty = DuelAiDifficulty.VETERAN, aiSlot = PilotSlot.PLAYER_2)

        engine.player1.pos = Vector3D(0f, -40f, 9.5f)
        engine.player2.pos = Vector3D(0f, 40f, 9.5f)
        val p1StartY = engine.player1.pos.y

        // Even when faster Scout rushes straight +Y and weaves laterally, both keep fixed facing (no 360 rotation)
        repeat(180) { step ->
            val p1In = DuelInputState(moveX = sin(step * 0.08f) * 0.8f, moveY = 1f)
            val aiInput = ai.computeInput(engine.state.value, config, DuelEngine.FIXED_DT)
            engine.stepFixed(p1Input = p1In, p2Input = aiInput)

            assertEquals("P1 must stay facing North (0 rad)", 0f, engine.player1.headingAngle, 0.001f)
            assertEquals("AI must stay facing South (PI rad)", kotlin.math.PI.toFloat(), engine.player2.headingAngle, 0.001f)
            assertTrue(
                "Heavy AI must never let rushing Scout close inside minSep (p1Y=${engine.player1.pos.y}, p2Y=${engine.player2.pos.y})",
                engine.player2.pos.y >= engine.player1.pos.y + minSep - 0.5f
            )
        }
        assertTrue("Player must move freely +Y without restriction", engine.player1.pos.y > p1StartY + 50f)
    }

    @Test
    fun `ai minimum separation distance is derived from 10x starting distance and configurable`() {
        val defaultCfg = DuelConfig()
        assertEquals(840f, defaultCfg.resolveClampedStartingDistance(), 0.001f)
        assertEquals(DuelConfig.DEFAULT_AI_MIN_SEPARATION_DISTANCE, defaultCfg.resolveAiMinSeparationDistance(), 0.001f)
        assertEquals(108f, defaultCfg.resolveAiMinSeparationDistance(), 0.001f)

        val customCfg = DuelConfig(aiMinSeparationDistance = 96f)
        assertEquals(96f, customCfg.resolveAiMinSeparationDistance(), 0.001f)

        val tooLowCfg = DuelConfig(aiMinSeparationDistance = 2f)
        assertEquals(DuelConfig.MIN_AI_SEPARATION_FLOOR, tooLowCfg.resolveAiMinSeparationDistance(), 0.001f)

        val boundedTooHighCfg = DuelConfig(endlessArena = false, aiMinSeparationDistance = 500f)
        assertTrue(boundedTooHighCfg.resolveAiMinSeparationDistance() <= (defaultCfg.maxX - defaultCfg.minX) * 0.45f + 0.001f)

        val overrideAi = DuelAiController(
            difficulty = DuelAiDifficulty.VETERAN,
            aiSlot = PilotSlot.PLAYER_2,
            minSeparationDistanceOverride = 60f
        )
        assertEquals(60f, overrideAi.resolveMinSeparationDistance(defaultCfg), 0.001f)
    }

    @Test
    fun `ai never enters minimum separation radius across all classes and difficulties`() {
        for (difficulty in DuelAiDifficulty.entries) {
            for (heloClass in HelicopterClass.entries) {
                val config = DuelConfig(countdownSec = 0f, statBalanceMode = DuelStatBalanceMode.STANDARDIZED)
                val minSep = config.resolveAiMinSeparationDistance()
                val engine = DuelEngine(
                    config = config,
                    player1Loadout = DuelPilotLoadout("P1", "PLAYER", HelicopterClass.SCOUT),
                    player2Loadout = DuelPilotLoadout("AI_2", "AI", heloClass)
                )
                val ai = DuelAiController(difficulty = difficulty, aiSlot = PilotSlot.PLAYER_2)

                // Start at combat approach distance just outside radar range with stationary player
                engine.player1.pos = Vector3D(0f, -40f, 9.5f)
                engine.player2.pos = Vector3D(0f, 60f, 9.5f)
                var closestObserved = Float.MAX_VALUE
                var firedWeaponAtDistance = false

                repeat(300) {
                    val snapshot = engine.state.value.copy(
                        player1 = engine.player1.copySnapshot(),
                        player2 = engine.player2.copySnapshot()
                    )
                    val aiInput = ai.computeInput(snapshot, config, DuelEngine.FIXED_DT)
                    if (aiInput.isFiringMg || aiInput.fireRockets || aiInput.fireMissile) {
                        firedWeaponAtDistance = true
                    }
                    engine.stepFixed(p1Input = DuelInputState(), p2Input = aiInput)
                    if (engine.status != DuelMatchStatus.ACTIVE) return@repeat

                    val dist = kotlin.math.hypot(
                        engine.player2.pos.x - engine.player1.pos.x,
                        engine.player2.pos.y - engine.player1.pos.y
                    )
                    if (dist < closestObserved) closestObserved = dist
                    assertTrue(
                        "AI ($difficulty/$heloClass) breached protected minimum radius (dist=$dist, minSep=$minSep)",
                        dist >= minSep - 0.5f
                    )
                }
                assertTrue(
                    "AI ($difficulty/$heloClass) must remain able to attack from standoff distance (closest=$closestObserved)",
                    firedWeaponAtDistance
                )
            }
        }
    }

    @Test
    fun `ai smoothly turns away from all eight directions when inside minimum separation radius`() {
        val config = DuelConfig(countdownSec = 0f, aiMinSeparationDistance = 42f, enforceAiStandoff = false)
        val minSep = config.resolveAiMinSeparationDistance()
        val directions = listOf(
            0f to 1f,
            0f to -1f,
            1f to 0f,
            -1f to 0f,
            0.7071f to 0.7071f,
            -0.7071f to 0.7071f,
            0.7071f to -0.7071f,
            -0.7071f to -0.7071f
        )

        for ((dirX, dirY) in directions) {
            val engine = DuelEngine(
                config = config,
                player1Loadout = DuelPilotLoadout("P1", "PLAYER", HelicopterClass.SCOUT),
                player2Loadout = DuelPilotLoadout("AI_2", "AI", HelicopterClass.SCOUT)
            )
            val ai = DuelAiController(difficulty = DuelAiDifficulty.ROOKIE, aiSlot = PilotSlot.PLAYER_2)

            // Place AI 22 units away inside the 42f protected radius along each compass direction
            engine.player1.pos = Vector3D(0f, 0f, 9.5f)
            engine.player2.pos = Vector3D(dirX * 22f, dirY * 22f, 9.5f)
            var prevPos = engine.player2.pos.copy()

            repeat(90) { step ->
                val snapshot = engine.state.value.copy(
                    player1 = engine.player1.copySnapshot(),
                    player2 = engine.player2.copySnapshot()
                )
                val aiInput = ai.computeInput(snapshot, config, DuelEngine.FIXED_DT)
                val curDx = engine.player1.pos.x - engine.player2.pos.x
                val curDy = engine.player1.pos.y - engine.player2.pos.y
                val curDist = kotlin.math.hypot(curDx, curDy)
                if (curDist < minSep - 0.1f && curDist > 0.001f) {
                    val inwardCmd = aiInput.moveX * (curDx / curDist) + aiInput.moveY * (curDy / curDist)
                    assertTrue(
                        "AI inside minSep ($curDist < $minSep) dir=($dirX,$dirY) step=$step must not steer inward (dot=$inwardCmd)",
                        inwardCmd <= 0.01f
                    )
                }

                engine.stepFixed(p1Input = DuelInputState(), p2Input = aiInput)
                val stepJump = kotlin.math.hypot(
                    engine.player2.pos.x - prevPos.x,
                    engine.player2.pos.y - prevPos.y
                )
                assertTrue("AI movement must be smooth without teleportation (jump=$stepJump)", stepJump < 2.0f)
                prevPos = engine.player2.pos.copy()
            }

            val finalDist = kotlin.math.hypot(
                engine.player2.pos.x - engine.player1.pos.x,
                engine.player2.pos.y - engine.player1.pos.y
            )
            assertTrue(
                "AI starting inside minSep at dir=($dirX,$dirY) must recover outside protected radius (finalDist=$finalDist)",
                finalDist >= minSep - 0.5f
            )
        }
    }

    @Test
    fun `ai escapes tangentially when pinned near arena wall and evades charging player without disabling attacks`() {
        val config = DuelConfig(countdownSec = 0f, aiMinSeparationDistance = 42f, endlessArena = false, enforceAiStandoff = false)
        val engine = DuelEngine(
            config = config,
            player1Loadout = DuelPilotLoadout("P1", "PLAYER", HelicopterClass.SCOUT),
            player2Loadout = DuelPilotLoadout("AI_2", "AI", HelicopterClass.STEALTH)
        )
        val ai = DuelAiController(difficulty = DuelAiDifficulty.VETERAN, aiSlot = PilotSlot.PLAYER_2)

        // Pin AI near the East wall with player directly to its West inside minSep
        engine.player2.pos = Vector3D(config.maxX - 8f, 0f, 9.5f)
        engine.player1.pos = Vector3D(config.maxX - 38f, 0f, 9.5f)

        val initialY = engine.player2.pos.y
        var escapedMinDist = 0f
        repeat(120) {
            val snapshot = engine.state.value.copy(
                player1 = engine.player1.copySnapshot(),
                player2 = engine.player2.copySnapshot()
            )
            val aiInput = ai.computeInput(snapshot, config, DuelEngine.FIXED_DT)
            engine.stepFixed(p1Input = DuelInputState(), p2Input = aiInput)
            assertTrue(engine.player2.pos.x in config.minX..config.maxX)
            assertTrue(engine.player2.pos.y in config.minY..config.maxY)
            val dist = kotlin.math.hypot(
                engine.player2.pos.x - engine.player1.pos.x,
                engine.player2.pos.y - engine.player1.pos.y
            )
            if (dist > escapedMinDist) escapedMinDist = dist
        }
        assertTrue(
            "Wall-pinned AI must escape tangentially along open Y axis (deltaY=${abs(engine.player2.pos.y - initialY)})",
            abs(engine.player2.pos.y - initialY) > 15f
        )
        assertTrue(
            "Wall-pinned AI must restore separation beyond minSep (maxDist=$escapedMinDist)",
            escapedMinDist >= config.resolveAiMinSeparationDistance() - 0.5f
        )

        // Verify player movement remains completely unrestricted even when rushing directly toward AI
        engine.resetMatch()
        engine.player1.pos = Vector3D(0f, -60f, 9.5f)
        engine.player2.pos = Vector3D(0f, 0f, 9.5f)
        ai.reset()

        var playerMovedNorth = false
        var aiRetreatedNorth = false
        var aiAttackedFromDistance = false
        val p1StartY = engine.player1.pos.y
        val p2StartY = engine.player2.pos.y

        repeat(180) {
            val snapshot = engine.state.value.copy(
                player1 = engine.player1.copySnapshot(),
                player2 = engine.player2.copySnapshot()
            )
            val aiInput = ai.computeInput(snapshot, config, DuelEngine.FIXED_DT)
            if (aiInput.isFiringMg || aiInput.fireRockets || aiInput.fireMissile) {
                aiAttackedFromDistance = true
            }
            // Player holds full North throttle toward AI
            engine.stepFixed(p1Input = DuelInputState(moveY = 1f), p2Input = aiInput)
            if (engine.player1.pos.y > p1StartY + 35f) playerMovedNorth = true
            if (engine.player2.pos.y > p2StartY + 25f) aiRetreatedNorth = true
        }
        assertTrue("Player movement must remain completely unrestricted", playerMovedNorth)
        assertTrue("AI must smoothly retreat/reposition when player rushes directly at it", aiRetreatedNorth)
        assertTrue("AI must keep attacking from distance while retreating/orbiting", aiAttackedFromDistance)
    }

    @Test
    fun `ai launches missiles and autocannon effectively while holding standoff separation`() {
        val config = DuelConfig(countdownSec = 0f, statBalanceMode = DuelStatBalanceMode.STANDARDIZED)
        val minSep = config.resolveAiMinSeparationDistance()
        val engine = DuelEngine(
            config = config,
            player1Loadout = DuelPilotLoadout("P1", "PLAYER", HelicopterClass.SCOUT),
            player2Loadout = DuelPilotLoadout("AI_2", "AI", HelicopterClass.STEALTH)
        )
        val ai = DuelAiController(difficulty = DuelAiDifficulty.ACE, aiSlot = PilotSlot.PLAYER_2)

        engine.player1.pos = Vector3D(0f, -35f, 9.5f)
        engine.player2.pos = Vector3D(0f, 25f, 9.5f)
        val p1InitialDurability = engine.player1.health + engine.player1.armor + engine.player1.shield
        var sawMg = false
        var sawMissile = false

        repeat(420) {
            val snapshot = engine.state.value.copy(
                player1 = engine.player1.copySnapshot(),
                player2 = engine.player2.copySnapshot()
            )
            val aiInput = ai.computeInput(snapshot, config, DuelEngine.FIXED_DT)
            engine.stepFixed(p1Input = DuelInputState(), p2Input = aiInput)
            if (engine.projectiles.any { it.ownerId == engine.player2.pilotId && it.kind == DuelProjectileKind.AUTOCANNON }) {
                sawMg = true
            }
            if (engine.projectiles.any { it.ownerId == engine.player2.pilotId && it.kind == DuelProjectileKind.GUIDED_MISSILE }) {
                sawMissile = true
            }
            val dist = kotlin.math.hypot(
                engine.player2.pos.x - engine.player1.pos.x,
                engine.player2.pos.y - engine.player1.pos.y
            )
            assertTrue(
                "AI must respect minSep while attacking from distance (dist=$dist, minSep=$minSep)",
                dist >= minSep - 0.5f
            )
        }

        val p1FinalDurability = engine.player1.health + engine.player1.armor + engine.player1.shield
        assertTrue("AI must fire autocannon while maintaining standoff", sawMg)
        assertTrue("AI must fire guided missiles while maintaining standoff", sawMissile)
        assertTrue(
            "AI standoff attacks must damage opponent (before=$p1InitialDurability, after=$p1FinalDurability)",
            p1FinalDurability < p1InitialDurability - 10f
        )
    }
}
