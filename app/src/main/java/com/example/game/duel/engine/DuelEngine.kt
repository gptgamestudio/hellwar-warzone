package com.example.game.duel.engine

import androidx.compose.ui.graphics.Color
import com.example.game.duel.model.DuelConfig
import com.example.game.duel.model.DuelInputState
import com.example.game.duel.model.DuelMatchStatus
import com.example.game.duel.model.DuelOutcome
import com.example.game.duel.model.DuelParticle
import com.example.game.duel.model.DuelPilotLoadout
import com.example.game.duel.model.DuelPilotState
import com.example.game.duel.model.DuelProjectile
import com.example.game.duel.model.DuelProjectileKind
import com.example.game.duel.model.DuelStateSnapshot
import com.example.game.duel.model.DuelWinReason
import com.example.game.duel.model.PilotSlot
import com.example.game.engine.Vector3D
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Isolated, headless, deterministic 1v1 bounded-arena combat simulation.
 * Completely independent from Endless Battle's GameEngine, auto-scroll, wave spawning, and 5-heart logic.
 */
class DuelEngine(
    val config: DuelConfig = DuelConfig(),
    private val player1Loadout: DuelPilotLoadout = DuelPilotLoadout(
        pilotId = "P1",
        callsign = "PLAYER 1"
    ),
    private val player2Loadout: DuelPilotLoadout = DuelPilotLoadout(
        pilotId = "P2",
        callsign = "PLAYER 2"
    )
) {
    lateinit var player1: DuelPilotState
        private set
    lateinit var player2: DuelPilotState
        private set

    val projectiles = mutableListOf<DuelProjectile>()
    val particles = mutableListOf<DuelParticle>()

    var status: DuelMatchStatus = DuelMatchStatus.COUNTDOWN
        private set
    var countdownRemainingSec: Float = 0f
        private set
    var matchTimeRemainingSec: Float = config.matchDurationSec
        private set
    var elapsedMatchSec: Float = 0f
        private set
    var outcome: DuelOutcome = DuelOutcome.None
        private set
    var fixedStepCount: Long = 0L
        private set

    private var rng: Random = Random(config.seed)
    private var nextProjectileSequence: Long = 0L
    private var stepAccumulatorSec: Float = 0f

    private val _state: MutableStateFlow<DuelStateSnapshot>

    init {
        initMatchState(config.seed)
        _state = MutableStateFlow(buildSnapshot())
    }

    val state: StateFlow<DuelStateSnapshot> = _state.asStateFlow()

    private fun initMatchState(seed: Long) {
        val (p1SpawnY, p2SpawnY) = config.computeSpawnYCoordinates()
        val rawP1 = DuelPilotState.create(
            loadout = player1Loadout,
            slot = PilotSlot.PLAYER_1,
            spawnY = p1SpawnY,
            balanceMode = config.statBalanceMode
        )
        val rawP2 = DuelPilotState.create(
            loadout = player2Loadout,
            slot = PilotSlot.PLAYER_2,
            spawnY = p2SpawnY,
            balanceMode = config.statBalanceMode
        )
        val sharedMaxHealth = max(rawP1.maxHealth, rawP2.maxHealth)
        val sharedMaxArmor = max(rawP1.maxArmor, rawP2.maxArmor)
        val sharedMaxShield = max(rawP1.maxShield, rawP2.maxShield)
        player1 = rawP1.copy(
            health = sharedMaxHealth,
            maxHealth = sharedMaxHealth,
            armor = sharedMaxArmor,
            maxArmor = sharedMaxArmor,
            shield = sharedMaxShield,
            maxShield = sharedMaxShield
        )
        player2 = rawP2.copy(
            health = sharedMaxHealth,
            maxHealth = sharedMaxHealth,
            armor = sharedMaxArmor,
            maxArmor = sharedMaxArmor,
            shield = sharedMaxShield,
            maxShield = sharedMaxShield
        )
        projectiles.clear()
        particles.clear()

        countdownRemainingSec = config.countdownSec.coerceAtLeast(0f)
        status = if (countdownRemainingSec > 0f) {
            DuelMatchStatus.COUNTDOWN
        } else {
            DuelMatchStatus.ACTIVE
        }
        matchTimeRemainingSec = config.matchDurationSec.coerceAtLeast(1f)
        elapsedMatchSec = 0f
        outcome = DuelOutcome.None
        fixedStepCount = 0L
        nextProjectileSequence = 0L
        stepAccumulatorSec = 0f
        rng = Random(seed)
    }

    fun resetMatch(seed: Long = config.seed) {
        initMatchState(seed)
        publishSnapshot()
    }

    fun startMatchNow() {
        if (status == DuelMatchStatus.COUNTDOWN || status == DuelMatchStatus.WAITING) {
            countdownRemainingSec = 0f
            status = DuelMatchStatus.ACTIVE
            publishSnapshot()
        }
    }

    /**
     * Advances simulation using a deterministic fixed-timestep accumulator (1/60s).
     */
    fun update(
        deltaSec: Float,
        p1Input: DuelInputState = DuelInputState(),
        p2Input: DuelInputState = DuelInputState()
    ) {
        if (!deltaSec.isFinite() || deltaSec <= 0f) return
        if (status == DuelMatchStatus.FINISHED || status == DuelMatchStatus.WAITING) return

        val clampedDelta = deltaSec.coerceIn(0f, MAX_FRAME_DELTA_SEC)
        stepAccumulatorSec += clampedDelta

        var stepP1 = p1Input
        var stepP2 = p2Input
        var stepsExecuted = 0
        while (stepAccumulatorSec + FIXED_DT_EPSILON >= FIXED_DT &&
            stepsExecuted < MAX_SUBSTEPS_PER_UPDATE &&
            status != DuelMatchStatus.FINISHED
        ) {
            val statusBeforeStep = status
            stepAccumulatorSec = (stepAccumulatorSec - FIXED_DT).coerceAtLeast(0f)
            runFixedStep(stepP1, stepP2)
            stepsExecuted++
            if (statusBeforeStep == DuelMatchStatus.ACTIVE) {
                stepP1 = stepP1.copy(
                    fireMgTap = false,
                    fireRockets = false,
                    fireMissile = false,
                    activateFlare = false
                )
                stepP2 = stepP2.copy(
                    fireMgTap = false,
                    fireRockets = false,
                    fireMissile = false,
                    activateFlare = false
                )
            }
        }

        if (stepsExecuted > 0) {
            publishSnapshot()
        }
    }

    /**
     * Executes exactly one fixed timestep (1/60s). Exposed for deterministic verification tests.
     */
    fun stepFixed(
        p1Input: DuelInputState = DuelInputState(),
        p2Input: DuelInputState = DuelInputState()
    ) {
        if (status == DuelMatchStatus.FINISHED || status == DuelMatchStatus.WAITING) return
        runFixedStep(p1Input, p2Input)
        publishSnapshot()
    }

    private fun runFixedStep(p1Input: DuelInputState, p2Input: DuelInputState) {
        fixedStepCount++
        val dt = FIXED_DT

        updateParticles(dt)
        advancePilotRotorsAndTimers(player1, dt)
        advancePilotRotorsAndTimers(player2, dt)

        if (status == DuelMatchStatus.COUNTDOWN) {
            countdownRemainingSec = (countdownRemainingSec - dt).coerceAtLeast(0f)
            if (countdownRemainingSec <= FIXED_DT_EPSILON) {
                countdownRemainingSec = 0f
                status = DuelMatchStatus.ACTIVE
            }
            return
        }

        if (status != DuelMatchStatus.ACTIVE) return

        elapsedMatchSec += dt
        matchTimeRemainingSec = (matchTimeRemainingSec - dt).let { rem ->
            if (rem <= FIXED_DT_EPSILON) 0f else rem
        }

        // 1. Movement & Arena Bounds
        updatePilotMovement(player1, p1Input, dt)
        updatePilotMovement(player2, p2Input, dt)
        enforcePilotSeparation()

        // 2. Target Lock & Shield Regeneration
        updateTargetLock(player1, player2, dt)
        updateTargetLock(player2, player1, dt)
        regenerateShield(player1, dt)
        regenerateShield(player2, dt)

        // 3. Weapon Cooldowns, Ammo Recharge & Manual/Auto Inputs
        updateWeaponsAndProcessInputs(player1, player2, p1Input, dt)
        updateWeaponsAndProcessInputs(player2, player1, p2Input, dt)

        // 4. Projectile Flight & Homing Guidance
        updateProjectiles(dt)

        // 5. Flare Interception & Collision Detection
        processActiveFlareInterception(player1)
        processActiveFlareInterception(player2)
        checkProjectileCollisions()

        // 6. Match Outcome Evaluation
        evaluateMatchOutcome()
    }

    private fun advancePilotRotorsAndTimers(pilot: DuelPilotState, dt: Float) {
        pilot.mainRotorAngle = (pilot.mainRotorAngle + dt * 38f) % TWO_PI
        pilot.tailRotorAngle = (pilot.tailRotorAngle + dt * 48f) % TWO_PI
        pilot.hitFlashTimer = (pilot.hitFlashTimer - dt).coerceAtLeast(0f)
        pilot.muzzleFlashTimer = (pilot.muzzleFlashTimer - dt).coerceAtLeast(0f)
        pilot.flareActiveTimer = (pilot.flareActiveTimer - dt).coerceAtLeast(0f)
        pilot.overdriveBeamTimer = (pilot.overdriveBeamTimer - dt).coerceAtLeast(0f)
        pilot.shieldRegenDelayTimer = (pilot.shieldRegenDelayTimer - dt).coerceAtLeast(0f)
    }

    private fun updatePilotMovement(pilot: DuelPilotState, input: DuelInputState, dt: Float) {
        if (!pilot.isAlive) return

        val rawX = if (input.moveX.isFinite()) input.moveX.coerceIn(-1f, 1f) else 0f
        val rawY = if (input.moveY.isFinite()) input.moveY.coerceIn(-1f, 1f) else 0f
        val inputLen = sqrt(rawX * rawX + rawY * rawY)
        val dirX: Float
        val dirY: Float
        if (inputLen > 1f) {
            dirX = rawX / inputLen
            dirY = rawY / inputLen
        } else if (inputLen > 0.001f) {
            dirX = rawX
            dirY = rawY
        } else {
            dirX = 0f
            dirY = 0f
        }

        val safeDt = if (dt.isFinite()) dt.coerceIn(0.0001f, 0.1f) else FIXED_DT
        if (!pilot.velocity.x.isFinite()) pilot.velocity.x = 0f
        if (!pilot.velocity.y.isFinite()) pilot.velocity.y = 0f
        if (!pilot.velocity.z.isFinite()) pilot.velocity.z = 0f

        val tuning = config.movementTuning.forClass(pilot.heloClass)
        val speed = pilot.flightSpeed * tuning.speedMultiplier
        val targetVelX = dirX * speed
        val targetVelY = dirY * speed

        val prevVelX = pilot.velocity.x
        val prevVelY = pilot.velocity.y
        val reversingX = dirX * prevVelX < -0.1f
        val reversingY = dirY * prevVelY < -0.1f

        val decelAlpha = 1f - exp(-tuning.decelRate * safeDt)

        if (dirX != 0f) {
            val accelAlphaX = 1f - exp(-(if (reversingX) tuning.reverseAccelRate else tuning.normalAccelRate) * safeDt)
            pilot.velocity.x += (targetVelX - pilot.velocity.x) * accelAlphaX
        } else {
            pilot.velocity.x *= (1f - decelAlpha)
            if (abs(pilot.velocity.x) < 0.15f) pilot.velocity.x = 0f
        }

        if (dirY != 0f) {
            val accelAlphaY = 1f - exp(-(if (reversingY) tuning.reverseAccelRate else tuning.normalAccelRate) * safeDt)
            pilot.velocity.y += (targetVelY - pilot.velocity.y) * accelAlphaY
        } else {
            pilot.velocity.y *= (1f - decelAlpha)
            if (abs(pilot.velocity.y) < 0.15f) pilot.velocity.y = 0f
        }

        val stepVelX = if (reversingX) pilot.velocity.x else (prevVelX + pilot.velocity.x) * 0.5f
        val stepVelY = if (reversingY) pilot.velocity.y else (prevVelY + pilot.velocity.y) * 0.5f
        pilot.pos.x += stepVelX * safeDt
        pilot.pos.y += stepVelY * safeDt

        // Endless top/bottom/left/right airspace when endlessArena=true; hard clamp only in bounded mode
        if (!config.endlessArena) {
            val clampedX = pilot.pos.x.coerceIn(config.minX, config.maxX)
            if (clampedX != pilot.pos.x) {
                pilot.pos.x = clampedX
                pilot.velocity.x = 0f
            }
            val clampedY = pilot.pos.y.coerceIn(config.minY, config.maxY)
            if (clampedY != pilot.pos.y) {
                pilot.pos.y = clampedY
                pilot.velocity.y = 0f
            }
        }

        // Fixed opposing up/down facing (no 360-degree hull rotation): P1 faces North (+Y), P2 faces South (-Y)
        pilot.headingAngle = if (pilot.facingSign >= 0f) 0f else PI.toFloat()

        val fwd = pilot.forwardVectorXY()
        val right = pilot.rightVectorXY()
        val safeSpeed = speed.coerceAtLeast(1f)
        val fwdSpeedRatio = ((pilot.velocity.x * fwd.x + pilot.velocity.y * fwd.y) / safeSpeed).coerceIn(-1f, 1f)
        val rightSpeedRatio = ((pilot.velocity.x * right.x + pilot.velocity.y * right.y) / safeSpeed).coerceIn(-1f, 1f)

        val fwdInput = dirX * fwd.x + dirY * fwd.y
        val rightInput = dirX * right.x + dirY * right.y
        val steerActive = inputLen > 0.001f

        // Auto-level both aircraft to the exact same combat altitude when engaged inside the warzone
        // so projectiles connect cleanly without height mismatches.
        val opponent = opponentOf(pilot.pilotId)
        val inEngagedWarzone = opponent != null &&
            opponent.isAlive &&
            abs(opponent.pos.y - pilot.pos.y) <= ENGAGE_HEIGHT_LEVEL_RANGE
        val targetZ = if (inEngagedWarzone) {
            DuelPilotState.DEFAULT_FLIGHT_ALTITUDE_Z
        } else {
            val hoverBob = if (!steerActive) sin(elapsedMatchSec * 2.0f) * 0.10f else 0f
            val zDrive = if (steerActive) fwdInput else fwdSpeedRatio
            val lateralLift = if (steerActive) abs(rightInput) * 0.15f else abs(rightSpeedRatio) * 0.15f
            (DuelPilotState.DEFAULT_FLIGHT_ALTITUDE_Z +
                (if (zDrive >= 0f) zDrive * 1.65f else zDrive * 1.4f) +
                lateralLift +
                hoverBob).coerceIn(7.8f, 11.2f)
        }
        val zDiff = targetZ - pilot.pos.z
        val zGain = if (inEngagedWarzone) 9.5f else 3.2f
        val desiredVelZ = (zDiff * zGain).coerceIn(-8.0f, 8.0f)
        val velZSmooth = 1f - exp(-(if (inEngagedWarzone) 10.5f else 7.0f) * dt)
        pilot.velocity.z += (desiredVelZ - pilot.velocity.z) * velZSmooth
        pilot.pos.z = (pilot.pos.z + pilot.velocity.z * dt).coerceIn(7.5f, 11.4f)

        // Input-driven aerodynamic bank & pitch tilt matching Endless Battle Theater feel
        val maxBankRad = Math.toRadians(tuning.maxBankDegrees.toDouble()).toFloat()
        val rollDrive = if (steerActive) rightInput else rightSpeedRatio
        val targetRoll = -rollDrive * maxBankRad
        pilot.rollAngle += (targetRoll - pilot.rollAngle) * (1f - exp(-tuning.bankSmoothRate * dt))

        val maxPitchRad = Math.toRadians(tuning.maxPitchDegrees.toDouble()).toFloat()
        val pitchDrive = if (steerActive) fwdInput else fwdSpeedRatio
        val targetPitch = pitchDrive * maxPitchRad
        pilot.pitchAngle += (targetPitch - pilot.pitchAngle) * (1f - exp(-tuning.pitchSmoothRate * dt))
    }

    private fun enforcePilotSeparation() {
        if (!player1.isAlive || !player2.isAlive) return

        // When AI standoff enforcement is active, smoothly keep the enemy ahead of the player
        // by pushing ONLY player2 so player1 movement remains 100% unrestricted in all directions.
        if (config.enforceAiStandoff) {
            val minStandoff = config.resolveAiMinSeparationDistance()
            val desiredMinP2Y = player1.pos.y + minStandoff
            if (player2.pos.y < desiredMinP2Y) {
                player2.pos.y = desiredMinP2Y
                if (player2.velocity.y < player1.velocity.y) {
                    player2.velocity.y = max(0f, player1.velocity.y)
                }
            }
            val dxS = player2.pos.x - player1.pos.x
            val dyS = player2.pos.y - player1.pos.y
            val distSqS = dxS * dxS + dyS * dyS
            if (distSqS < minStandoff * minStandoff && distSqS > 0.0004f) {
                val distS = sqrt(distSqS)
                val overlap = minStandoff - distS
                player2.pos.x += (dxS / distS) * overlap
                player2.pos.y += (dyS / distS) * overlap
            }
            if (!config.endlessArena) {
                player2.pos.x = player2.pos.x.coerceIn(config.minX, config.maxX)
                player2.pos.y = player2.pos.y.coerceIn(config.minY, config.maxY)
            }
        }

        // Symmetric fixed combat separation for PvP in endless airspace so both pilots stay
        // clearly spaced at the configured distance without unfair one-sided pushing.
        val useSymmetricSpacing = config.enforceSymmetricSpacing && !config.enforceAiStandoff && config.endlessArena
        val effectiveMinSep = if (useSymmetricSpacing) {
            max(MIN_DUEL_SEPARATION, config.resolveAiMinSeparationDistance())
        } else {
            MIN_DUEL_SEPARATION
        }

        val dx = player2.pos.x - player1.pos.x
        val dy = player2.pos.y - player1.pos.y
        if (useSymmetricSpacing && effectiveMinSep > MIN_DUEL_SEPARATION) {
            val yGap = player2.pos.y - player1.pos.y
            if (yGap < effectiveMinSep) {
                val halfPushY = (effectiveMinSep - yGap) * 0.5f
                player1.pos.y -= halfPushY
                player2.pos.y += halfPushY
                val avgVy = (player1.velocity.y + player2.velocity.y) * 0.5f
                if (player1.velocity.y > avgVy) player1.velocity.y = avgVy
                if (player2.velocity.y < avgVy) player2.velocity.y = avgVy
            }
            return
        }

        val distSq = dx * dx + dy * dy
        val minSepSq = effectiveMinSep * effectiveMinSep
        if (distSq >= minSepSq) return

        val pushX: Float
        val pushY: Float
        if (distSq < 0.0004f) {
            pushX = 0f
            pushY = effectiveMinSep * 0.5f
        } else {
            val dist = sqrt(distSq)
            val halfOverlap = (effectiveMinSep - dist) * 0.5f
            pushX = (dx / dist) * halfOverlap
            pushY = (dy / dist) * halfOverlap
        }

        if (config.endlessArena) {
            player1.pos.x -= pushX
            player1.pos.y -= pushY
            player2.pos.x += pushX
            player2.pos.y += pushY
        } else {
            player1.pos.x = (player1.pos.x - pushX).coerceIn(config.minX, config.maxX)
            player1.pos.y = (player1.pos.y - pushY).coerceIn(config.minY, config.maxY)
            player2.pos.x = (player2.pos.x + pushX).coerceIn(config.minX, config.maxX)
            player2.pos.y = (player2.pos.y + pushY).coerceIn(config.minY, config.maxY)
        }
    }

    private fun updateTargetLock(pilot: DuelPilotState, opponent: DuelPilotState, dt: Float) {
        if (!pilot.isAlive || !opponent.isAlive || opponent.flareActiveTimer > 0f) {
            pilot.lockProgress = (pilot.lockProgress - 3.0f * dt).coerceAtLeast(0f)
            if (pilot.lockProgress <= 0f) pilot.lockedTargetId = null
            return
        }

        val dx = opponent.pos.x - pilot.pos.x
        val dy = opponent.pos.y - pilot.pos.y
        val dz = opponent.pos.z - pilot.pos.z
        val dist = sqrt(dx * dx + dy * dy + dz * dz)

        val fwd = pilot.forwardVectorXY()
        val dyForward = dx * fwd.x + dy * fwd.y
        val maxLockRange = max(pilot.radarRange, MIN_DUEL_LOCK_RANGE)
        val inForwardZone = dist <= maxLockRange && dyForward > 4f

        if (inForwardZone) {
            pilot.lockedTargetId = opponent.pilotId
            pilot.lockProgress = (pilot.lockProgress + pilot.lockSpeed * dt).coerceAtMost(1.0f)
        } else {
            pilot.lockProgress = (pilot.lockProgress - 2.5f * dt).coerceAtLeast(0f)
            if (pilot.lockProgress <= 0f) {
                pilot.lockedTargetId = null
            }
        }
    }

    private fun regenerateShield(pilot: DuelPilotState, dt: Float) {
        if (!pilot.isAlive || pilot.shield >= pilot.maxShield || pilot.shieldRegenDelayTimer > 0f) return
        pilot.shield = min(pilot.maxShield, pilot.shield + pilot.shieldRechargeRate * dt)
    }

    private fun updateWeaponsAndProcessInputs(
        pilot: DuelPilotState,
        opponent: DuelPilotState,
        input: DuelInputState,
        dt: Float
    ) {
        if (!pilot.isAlive) return

        pilot.mgCooldown = (pilot.mgCooldown - dt).coerceAtLeast(0f)
        pilot.rocketCooldown = (pilot.rocketCooldown - dt).coerceAtLeast(0f)
        pilot.missileCooldown = (pilot.missileCooldown - dt).coerceAtLeast(0f)
        pilot.flareCooldown = (pilot.flareCooldown - dt).coerceAtLeast(0f)

        // Ammo auto-recharge
        if (pilot.rocketAmmo < pilot.maxRocketAmmo) {
            pilot.rocketRechargeTimer += dt
            if (pilot.rocketRechargeTimer >= pilot.rocketRechargeInterval) {
                pilot.rocketRechargeTimer -= pilot.rocketRechargeInterval
                pilot.rocketAmmo = min(pilot.maxRocketAmmo, pilot.rocketAmmo + 1)
            }
        } else {
            pilot.rocketRechargeTimer = 0f
        }

        if (pilot.missileAmmo < pilot.maxMissileAmmo) {
            pilot.missileRechargeTimer += dt
            if (pilot.missileRechargeTimer >= pilot.missileRechargeInterval) {
                pilot.missileRechargeTimer -= pilot.missileRechargeInterval
                pilot.missileAmmo = min(pilot.maxMissileAmmo, pilot.missileAmmo + 1)
            }
        } else {
            pilot.missileRechargeTimer = 0f
        }

        // Passive Overdrive charge (+3.5%/sec)
        if (pilot.overdriveCharge < 100f) {
            pilot.overdriveCharge = min(100f, pilot.overdriveCharge + OVERDRIVE_PASSIVE_CHARGE_PER_SEC * dt)
        }

        // Process tactical actions cleanly with enforced cooldowns
        if (input.activateFlare && pilot.flareCooldown <= 0f) {
            triggerFlares(pilot)
        }
        if (input.activateOverdrive && pilot.overdriveCharge >= 100f) {
            triggerOverdrive(pilot)
        }
        if ((input.isFiringMg || input.fireMgTap) && pilot.mgCooldown <= 0f) {
            fireAutocannon(pilot, opponent)
        }
        if (input.fireRockets && pilot.rocketCooldown <= 0f && pilot.rocketAmmo > 0) {
            fireRocketSalvo(pilot, opponent)
        }
        if (input.fireMissile && pilot.missileCooldown <= 0f && pilot.missileAmmo >= 1) {
            fireGuidedMissiles(pilot, opponent)
        }
    }

    private fun fireAutocannon(pilot: DuelPilotState, opponent: DuelPilotState) {
        pilot.mgCooldown = pilot.mgFireRate
        pilot.muzzleFlashTimer = 0.06f

        val fwd = pilot.forwardVectorXY()
        val right = pilot.rightVectorXY()
        val muzzleBase = Vector3D(
            pilot.pos.x + fwd.x * 4.0f,
            pilot.pos.y + fwd.y * 4.0f,
            pilot.pos.z - 0.1f
        )
        val leftMuzzle = Vector3D(muzzleBase.x - right.x * 2.2f, muzzleBase.y - right.y * 2.2f, muzzleBase.z)
        val rightMuzzle = Vector3D(muzzleBase.x + right.x * 2.2f, muzzleBase.y + right.y * 2.2f, muzzleBase.z)

        val forwardCarry = max(0f, pilot.velocity.x * fwd.x + pilot.velocity.y * fwd.y)
        val shotSpeed = AUTOCANNON_SPEED + forwardCarry

        val toOppX = opponent.pos.x - pilot.pos.x
        val toOppY = opponent.pos.y - pilot.pos.y
        val dyForward = toOppX * fwd.x + toOppY * fwd.y
        val elevationVz = if (opponent.isAlive && dyForward > 2f) {
            val travelSec = dyForward.coerceAtLeast(8f) / shotSpeed
            ((opponent.pos.z - pilot.pos.z) / travelSec).coerceIn(-16f, 16f)
        } else {
            0f
        }

        val vel = Vector3D(fwd.x * shotSpeed, fwd.y * shotSpeed, elevationVz)
        addProjectile(
            DuelProjectile(
                id = nextProjectileId(),
                ownerId = pilot.pilotId,
                kind = DuelProjectileKind.AUTOCANNON,
                pos = leftMuzzle,
                velocity = vel.copy(),
                damage = pilot.mgDamage,
                life = 10.0f
            )
        )
        addProjectile(
            DuelProjectile(
                id = nextProjectileId(),
                ownerId = pilot.pilotId,
                kind = DuelProjectileKind.AUTOCANNON,
                pos = rightMuzzle,
                velocity = vel.copy(),
                damage = pilot.mgDamage,
                life = 10.0f
            )
        )
    }

    private fun fireRocketSalvo(pilot: DuelPilotState, opponent: DuelPilotState) {
        val countToFire = min(4, pilot.rocketAmmo)
        if (countToFire <= 0) return

        pilot.rocketAmmo -= countToFire
        pilot.rocketCooldown = pilot.rocketCooldownMax

        val fwd = pilot.forwardVectorXY()
        val right = pilot.rightVectorXY()

        val spreads = listOf(-3.0f, -1.0f, 1.0f, 3.0f)
        // Both pilots' rockets actively chase the opposing helicopter unless intercepted by flares
        val targetId = if (opponent.isAlive && opponent.flareActiveTimer <= 0f) {
            opponent.pilotId
        } else {
            null
        }

        val forwardCarry = max(0f, pilot.velocity.x * fwd.x + pilot.velocity.y * fwd.y)
        val rocketLaunchSpeed = 38.0f + forwardCarry
        val rocketMaxSpeed = min(MAX_HOMING_SPEED, 68.0f + forwardCarry)

        for (i in 0 until countToFire) {
            val spread = spreads[i]
            val podOffset = Vector3D(
                pilot.pos.x + fwd.x * 2.8f + right.x * (spread * 0.9f),
                pilot.pos.y + fwd.y * 2.8f + right.y * (spread * 0.9f),
                pilot.pos.z - 0.2f
            )
            addProjectile(
                DuelProjectile(
                    id = nextProjectileId(),
                    ownerId = pilot.pilotId,
                    targetId = targetId,
                    kind = DuelProjectileKind.MRL_ROCKET,
                    pos = podOffset,
                    velocity = Vector3D(
                        fwd.x * rocketLaunchSpeed + right.x * (spread * 1.5f),
                        fwd.y * rocketLaunchSpeed + right.y * (spread * 1.5f),
                        0f
                    ),
                    damage = pilot.rocketDamage,
                    splashRadius = 5.2f,
                    life = 7.0f,
                    homingTurnRate = 7.4f,
                    maxSpeed = rocketMaxSpeed
                )
            )
        }
        spawnDeterministicParticles(
            Vector3D(pilot.pos.x + fwd.x * 2.8f, pilot.pos.y + fwd.y * 2.8f, pilot.pos.z),
            Color(0xFFFFD600),
            count = 4,
            speed = 4f
        )
    }

    private fun fireGuidedMissiles(pilot: DuelPilotState, opponent: DuelPilotState) {
        if (pilot.missileAmmo < 1) return
        pilot.missileAmmo -= 1
        pilot.missileCooldown = pilot.missileCooldownMax

        // Both pilots' guided missiles always lock onto and chase the opposing helicopter
        // unless the target currently has active countermeasure flares.
        val targetId = if (opponent.isAlive && opponent.flareActiveTimer <= 0f) {
            opponent.pilotId
        } else {
            null
        }

        val fwd = pilot.forwardVectorXY()
        val right = pilot.rightVectorXY()
        val isLeftPylon = pilot.nextMissilePodLeft
        val lateralSign = if (isLeftPylon) -1f else 1f
        pilot.nextMissilePodLeft = !isLeftPylon

        val podPos = Vector3D(
            pilot.pos.x + fwd.x * 2.4f + right.x * (lateralSign * 4.2f),
            pilot.pos.y + fwd.y * 2.4f + right.y * (lateralSign * 4.2f),
            pilot.pos.z - 0.3f
        )

        val forwardCarry = max(0f, pilot.velocity.x * fwd.x + pilot.velocity.y * fwd.y)
        val missileLaunchSpeed = 38.0f + forwardCarry
        val missileMaxSpeed = min(MAX_HOMING_SPEED, 78.0f + forwardCarry)

        addProjectile(
            DuelProjectile(
                id = nextProjectileId(),
                ownerId = pilot.pilotId,
                targetId = targetId,
                kind = DuelProjectileKind.GUIDED_MISSILE,
                pos = podPos,
                velocity = Vector3D(
                    fwd.x * missileLaunchSpeed + right.x * (lateralSign * 1.8f),
                    fwd.y * missileLaunchSpeed + right.y * (lateralSign * 1.8f),
                    0f
                ),
                damage = pilot.missileDamage,
                splashRadius = 5.4f,
                life = 16.0f,
                homingTurnRate = 8.4f,
                maxSpeed = missileMaxSpeed
            )
        )
        spawnDeterministicParticles(podPos, Color(0xFFFF6D00), count = 4, speed = 5f)
    }

    private fun triggerFlares(pilot: DuelPilotState) {
        pilot.flareCooldown = pilot.flareCooldownMax
        pilot.flareActiveTimer = FLARE_ACTIVE_DURATION_SEC
        opponentOf(pilot.pilotId)?.let { attacker ->
            if (attacker.lockedTargetId == pilot.pilotId) {
                attacker.lockedTargetId = null
                attacker.lockProgress = 0f
            }
        }
        spawnDeterministicParticles(pilot.pos, Color(0xFF00E5FF), count = 10, speed = 9f)
        interceptIncomingOrdnance(pilot, radius = FLARE_INITIAL_INTERCEPT_RADIUS)
    }

    private fun processActiveFlareInterception(pilot: DuelPilotState) {
        if (!pilot.isAlive || pilot.flareActiveTimer <= 0f) return
        interceptIncomingOrdnance(pilot, radius = FLARE_ACTIVE_AURA_RADIUS)
    }

    private fun interceptIncomingOrdnance(pilot: DuelPilotState, radius: Float) {
        val it = projectiles.iterator()
        while (it.hasNext()) {
            val proj = it.next()
            if (proj.ownerId == pilot.pilotId) continue
            val effectiveRadius = when (proj.kind) {
                DuelProjectileKind.GUIDED_MISSILE -> radius
                DuelProjectileKind.MRL_ROCKET -> min(radius, FLARE_ROCKET_INTERCEPT_RADIUS)
                else -> continue
            }

            val dx = proj.pos.x - pilot.pos.x
            val dy = proj.pos.y - pilot.pos.y
            val dz = proj.pos.z - pilot.pos.z
            if (dx * dx + dy * dy + dz * dz <= effectiveRadius * effectiveRadius) {
                spawnDeterministicParticles(proj.pos, Color(0xFF00E5FF), count = 10, speed = 10f)
                it.remove()
            }
        }
    }

    private fun triggerOverdrive(pilot: DuelPilotState) {
        pilot.overdriveCharge = 0f
        pilot.overdriveBeamTimer = 0.85f
        val fwd = pilot.forwardVectorXY()
        val right = pilot.rightVectorXY()
        val offsets = listOf(-4.2f, -2.1f, 0f, 2.1f, 4.2f)
        val plasmaDmg = pilot.mgDamage * 2.2f
        for (xOff in offsets) {
            val origin = Vector3D(
                pilot.pos.x + fwd.x * 4.2f + right.x * xOff,
                pilot.pos.y + fwd.y * 4.2f + right.y * xOff,
                pilot.pos.z - 0.1f
            )
            addProjectile(
                DuelProjectile(
                    id = nextProjectileId(),
                    ownerId = pilot.pilotId,
                    kind = DuelProjectileKind.PLASMA_OVERDRIVE,
                    pos = origin,
                    velocity = Vector3D(
                        fwd.x * OVERDRIVE_PLASMA_SPEED + right.x * (xOff * 1.4f),
                        fwd.y * OVERDRIVE_PLASMA_SPEED + right.y * (xOff * 1.4f),
                        0f
                    ),
                    damage = plasmaDmg,
                    life = 2.0f
                )
            )
        }
        spawnDeterministicParticles(
            Vector3D(pilot.pos.x + fwd.x * 3f, pilot.pos.y + fwd.y * 3f, pilot.pos.z),
            Color(0xFF00E5FF),
            count = 10,
            speed = 8f
        )
    }

    private fun updateProjectiles(dt: Float) {
        val it = projectiles.iterator()
        while (it.hasNext()) {
            val p = it.next()
            p.life -= dt
            if (p.life <= 0f) {
                it.remove()
                continue
            }

            // Homing steering toward targetId if target is alive and not flaring
            val targetId = p.targetId
            if (targetId != null && p.homingTurnRate > 0f && p.maxSpeed > 0f) {
                val targetPilot = pilotById(targetId)
                if (targetPilot != null && targetPilot.isAlive && targetPilot.flareActiveTimer <= 0f) {
                    val toTarget = (targetPilot.pos - p.pos).normalized()
                    val targetRetreatSpeed = (
                        targetPilot.velocity.x * toTarget.x +
                            targetPilot.velocity.y * toTarget.y
                        ).coerceAtLeast(0f)
                    val effectiveMaxSpeed = min(MAX_HOMING_SPEED, max(p.maxSpeed, targetRetreatSpeed + 42f))
                    val currentSpeed = p.velocity.length().coerceAtLeast(effectiveMaxSpeed * 0.65f)
                    val desiredVel = toTarget * effectiveMaxSpeed
                    val blend = (p.homingTurnRate * dt).coerceIn(0f, 1f)
                    p.velocity.x += (desiredVel.x - p.velocity.x) * blend
                    p.velocity.y += (desiredVel.y - p.velocity.y) * blend
                    p.velocity.z += (desiredVel.z - p.velocity.z) * blend
                    val newSpeed = p.velocity.length()
                    if (newSpeed > 0.001f) {
                        val targetMag = min(effectiveMaxSpeed, max(currentSpeed, newSpeed))
                        p.velocity = p.velocity.normalized() * targetMag
                    }
                } else if (targetPilot != null && targetPilot.flareActiveTimer > 0f) {
                    // Break lock on flaring target
                    p.targetId = null
                }
            }

            p.pos.x += p.velocity.x * dt
            p.pos.y += p.velocity.y * dt
            p.pos.z += p.velocity.z * dt

            // Despawn only when far from both pilots in endless mode, or outside bounded arena otherwise
            if (config.endlessArena) {
                val midX = (player1.pos.x + player2.pos.x) * 0.5f
                val midY = (player1.pos.y + player2.pos.y) * 0.5f
                val dxM = p.pos.x - midX
                val dyM = p.pos.y - midY
                val cullDist = max(ENDLESS_PROJECTILE_CULL_DIST, abs(player2.pos.y - player1.pos.y) * 0.75f + 200f)
                if (dxM * dxM + dyM * dyM > cullDist * cullDist) {
                    it.remove()
                }
            } else if (p.pos.x < config.minX - 24f ||
                p.pos.x > config.maxX + 24f ||
                p.pos.y < config.minY - 24f ||
                p.pos.y > config.maxY + 24f
            ) {
                it.remove()
            }
        }
    }

    private fun checkProjectileCollisions() {
        val it = projectiles.iterator()
        while (it.hasNext()) {
            val proj = it.next()
            val target = opponentOf(proj.ownerId) ?: continue
            if (!target.isAlive) continue

            // Strict ownership rule: a projectile NEVER damages its owner
            if (proj.ownerId == target.pilotId) continue

            val prevPos = Vector3D(
                proj.pos.x - proj.velocity.x * FIXED_DT,
                proj.pos.y - proj.velocity.y * FIXED_DT,
                proj.pos.z - proj.velocity.z * FIXED_DT
            )
            val hitRadius = hitRadiusForKind(proj.kind)
            if (isProjectileHittingPilot(target.pos, prevPos, proj.pos, hitRadius)) {
                target.applySequentialDamage(proj.damage)
                pilotById(proj.ownerId)?.let { attacker ->
                    if (attacker.isAlive) {
                        attacker.overdriveCharge = min(100f, attacker.overdriveCharge + hitOverdriveGain(proj.kind))
                    }
                }
                when (proj.kind) {
                    DuelProjectileKind.GUIDED_MISSILE -> {
                        spawnDeterministicParticles(proj.pos, Color(0xFFFF3D00), count = 16, speed = 14f)
                        spawnDeterministicParticles(proj.pos, Color(0xFFFFF59D), count = 8, speed = 10f)
                    }
                    DuelProjectileKind.MRL_ROCKET -> {
                        spawnDeterministicParticles(proj.pos, Color(0xFFFF6D00), count = 12, speed = 11f)
                    }
                    DuelProjectileKind.PLASMA_OVERDRIVE -> {
                        spawnDeterministicParticles(proj.pos, Color(0xFF00E5FF), count = 10, speed = 10f)
                    }
                    DuelProjectileKind.AUTOCANNON -> {
                        spawnDeterministicParticles(proj.pos, Color(0xFFFFD600), count = 7, speed = 8f)
                    }
                }
                it.remove()
            }
        }
    }

    private fun evaluateMatchOutcome() {
        val p1Alive = player1.isAlive
        val p2Alive = player2.isAlive

        if (!p1Alive && !p2Alive) {
            status = DuelMatchStatus.FINISHED
            outcome = DuelOutcome.Draw(DuelWinReason.TIE_DRAW)
            return
        }
        if (!p2Alive) {
            status = DuelMatchStatus.FINISHED
            outcome = DuelOutcome.Victory(
                winnerId = player1.pilotId,
                loserId = player2.pilotId,
                reason = DuelWinReason.OPPONENT_DESTROYED
            )
            return
        }
        if (!p1Alive) {
            status = DuelMatchStatus.FINISHED
            outcome = DuelOutcome.Victory(
                winnerId = player2.pilotId,
                loserId = player1.pilotId,
                reason = DuelWinReason.OPPONENT_DESTROYED
            )
            return
        }

        if (matchTimeRemainingSec <= FIXED_DT_EPSILON) {
            matchTimeRemainingSec = 0f
            status = DuelMatchStatus.FINISHED
            val ratio1 = player1.effectiveDurabilityRatio()
            val ratio2 = player2.effectiveDurabilityRatio()
            outcome = when {
                abs(ratio1 - ratio2) < 0.0005f -> DuelOutcome.Draw(DuelWinReason.TIE_DRAW)
                ratio1 > ratio2 -> DuelOutcome.Victory(
                    winnerId = player1.pilotId,
                    loserId = player2.pilotId,
                    reason = DuelWinReason.TIME_EXPIRED_HIGHER_HP
                )
                else -> DuelOutcome.Victory(
                    winnerId = player2.pilotId,
                    loserId = player1.pilotId,
                    reason = DuelWinReason.TIME_EXPIRED_HIGHER_HP
                )
            }
        }
    }

    private fun updateParticles(dt: Float) {
        val it = particles.iterator()
        while (it.hasNext()) {
            val pt = it.next()
            pt.life -= dt
            if (pt.life <= 0f) {
                it.remove()
                continue
            }
            pt.pos.x += pt.velocity.x * dt
            pt.pos.y += pt.velocity.y * dt
            pt.pos.z += pt.velocity.z * dt
        }
    }

    private fun spawnDeterministicParticles(origin: Vector3D, color: Color, count: Int, speed: Float) {
        for (i in 0 until count) {
            if (particles.size >= MAX_PARTICLES) {
                particles.removeAt(0)
            }
            val angle = rng.nextFloat() * TWO_PI
            val mag = (0.35f + rng.nextFloat() * 0.65f) * speed
            val vz = (rng.nextFloat() - 0.5f) * speed * 0.5f
            val life = 0.25f + rng.nextFloat() * 0.30f
            particles.add(
                DuelParticle(
                    pos = origin.copy(),
                    velocity = Vector3D(cos(angle) * mag, sin(angle) * mag, vz),
                    color = color,
                    radius = 0.6f + rng.nextFloat() * 0.7f,
                    life = life,
                    maxLife = life
                )
            )
        }
    }

    private fun addProjectile(projectile: DuelProjectile) {
        if (projectiles.size >= MAX_PROJECTILES) {
            projectiles.removeAt(0)
        }
        projectiles.add(projectile)
    }

    private fun nextProjectileId(): String = "proj_${++nextProjectileSequence}"

    private fun pilotById(pilotId: String): DuelPilotState? = when (pilotId) {
        player1.pilotId -> player1
        player2.pilotId -> player2
        else -> null
    }

    private fun opponentOf(pilotId: String): DuelPilotState? = when (pilotId) {
        player1.pilotId -> player2
        player2.pilotId -> player1
        else -> null
    }

    private fun hitRadiusForKind(kind: DuelProjectileKind): Float = when (kind) {
        DuelProjectileKind.AUTOCANNON -> 5.4f
        DuelProjectileKind.PLASMA_OVERDRIVE -> 5.6f
        DuelProjectileKind.MRL_ROCKET -> 5.6f
        DuelProjectileKind.GUIDED_MISSILE -> 5.8f
    }

    private fun hitOverdriveGain(kind: DuelProjectileKind): Float = when (kind) {
        DuelProjectileKind.AUTOCANNON -> 2.0f
        DuelProjectileKind.MRL_ROCKET -> 5.0f
        DuelProjectileKind.GUIDED_MISSILE -> 10.0f
        DuelProjectileKind.PLASMA_OVERDRIVE -> 0f
    }

    private fun impactColorForKind(kind: DuelProjectileKind): Color = when (kind) {
        DuelProjectileKind.AUTOCANNON -> Color(0xFFFFD600)
        DuelProjectileKind.PLASMA_OVERDRIVE -> Color(0xFF00E5FF)
        DuelProjectileKind.MRL_ROCKET -> Color(0xFFFF6D00)
        DuelProjectileKind.GUIDED_MISSILE -> Color(0xFFFF3D00)
    }

    private fun isProjectileHittingPilot(
        point: Vector3D,
        segStart: Vector3D,
        segEnd: Vector3D,
        hitRadiusXY: Float
    ): Boolean {
        val abx = segEnd.x - segStart.x
        val aby = segEnd.y - segStart.y
        val abLenSq = abx * abx + aby * aby
        val t = if (abLenSq <= 0.00001f) {
            0f
        } else {
            (((point.x - segStart.x) * abx) + ((point.y - segStart.y) * aby)) / abLenSq
        }.coerceIn(0f, 1f)
        val closestX = segStart.x + abx * t
        val closestY = segStart.y + aby * t
        val closestZ = segStart.z + (segEnd.z - segStart.z) * t
        val dx = point.x - closestX
        val dy = point.y - closestY
        return (dx * dx + dy * dy) <= hitRadiusXY * hitRadiusXY &&
            abs(point.z - closestZ) <= Z_HIT_TOLERANCE
    }

    private fun buildSnapshot(): DuelStateSnapshot = DuelStateSnapshot(
        status = status,
        countdownRemainingSec = countdownRemainingSec,
        matchTimeRemainingSec = matchTimeRemainingSec,
        elapsedMatchSec = elapsedMatchSec,
        player1 = player1.copySnapshot(),
        player2 = player2.copySnapshot(),
        projectiles = projectiles.map { it.copySnapshot() },
        particles = particles.map { it.copySnapshot() },
        outcome = outcome,
        fixedStepCount = fixedStepCount
    )

    private fun publishSnapshot() {
        _state.value = buildSnapshot()
    }

    companion object {
        const val FIXED_DT = 1f / 60f
        private const val FIXED_DT_EPSILON = 0.00001f
        private const val MAX_FRAME_DELTA_SEC = 0.1f
        private const val MAX_SUBSTEPS_PER_UPDATE = 6
        const val MIN_DUEL_SEPARATION = 14f

        private const val TWO_PI = (kotlin.math.PI * 2.0).toFloat()

        const val AUTOCANNON_SPEED = 110.0f
        const val MAX_HOMING_SPEED = 128.0f
        const val OVERDRIVE_PLASMA_SPEED = 112.0f
        const val Z_HIT_TOLERANCE = 7.0f
        const val ENGAGE_HEIGHT_LEVEL_RANGE = 220.0f
        const val MIN_DUEL_LOCK_RANGE = 180.0f
        const val ENDLESS_PROJECTILE_CULL_DIST = 1200.0f
        const val FLARE_ACTIVE_DURATION_SEC = 1.0f
        const val FLARE_INITIAL_INTERCEPT_RADIUS = 24.0f
        const val FLARE_ACTIVE_AURA_RADIUS = 14.0f
        const val FLARE_ROCKET_INTERCEPT_RADIUS = 12.0f
        const val OVERDRIVE_PASSIVE_CHARGE_PER_SEC = 3.5f
        const val TARGET_LOCK_MIN_FORWARD_DOT = 0.25f

        const val MAX_PROJECTILES = 160
        const val MAX_PARTICLES = 160
    }
}
