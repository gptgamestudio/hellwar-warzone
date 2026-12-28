package com.example.game.duel.ai

import com.example.game.duel.engine.DuelEngine
import com.example.game.duel.model.DuelConfig
import com.example.game.duel.model.DuelInputState
import com.example.game.duel.model.DuelMatchStatus
import com.example.game.duel.model.DuelPilotState
import com.example.game.duel.model.DuelProjectileKind
import com.example.game.duel.model.DuelStateSnapshot
import com.example.game.duel.model.PilotSlot
import com.example.game.model.HelicopterClass
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

enum class DuelAiDifficulty(
    val title: String,
    val subtitle: String,
    val decisionIntervalSec: Float,
    val aimToleranceX: Float,
    val leadPredictionFactor: Float,
    val evasionWeight: Float,
    val flareReactionRadius: Float,
    val flareMinEtaSec: Float,
    val rocketWindowX: Float,
    val minMissileLockProgress: Float
) {
    ROOKIE(
        title = "ROOKIE",
        subtitle = "Cautious flight, wide firing tolerance",
        decisionIntervalSec = 0.24f,
        aimToleranceX = 6.2f,
        leadPredictionFactor = 0.35f,
        evasionWeight = 0.32f,
        flareReactionRadius = 18f,
        flareMinEtaSec = 0.25f,
        rocketWindowX = 9.5f,
        minMissileLockProgress = 0.95f
    ),
    TACTICAL(
        title = "TACTICAL",
        subtitle = "Balanced strafe, lock & flare response",
        decisionIntervalSec = 0.14f,
        aimToleranceX = 7.4f,
        leadPredictionFactor = 0.68f,
        evasionWeight = 0.48f,
        flareReactionRadius = 19f,
        flareMinEtaSec = 0.32f,
        rocketWindowX = 11.5f,
        minMissileLockProgress = 0.85f
    ),
    VETERAN(
        title = "VETERAN",
        subtitle = "Predictive aiming, threat dodge & kiting",
        decisionIntervalSec = 0.08f,
        aimToleranceX = 8.4f,
        leadPredictionFactor = 0.90f,
        evasionWeight = 0.65f,
        flareReactionRadius = 20f,
        flareMinEtaSec = 0.38f,
        rocketWindowX = 13.0f,
        minMissileLockProgress = 0.72f
    ),
    ACE(
        title = "ACE",
        subtitle = "Elite lead tracking & rapid counter-maneuvers",
        decisionIntervalSec = 0.03f,
        aimToleranceX = 9.2f,
        leadPredictionFactor = 1.0f,
        evasionWeight = 0.82f,
        flareReactionRadius = 21f,
        flareMinEtaSec = 0.42f,
        rocketWindowX = 14.5f,
        minMissileLockProgress = 0.62f
    )
}

enum class DuelAiPosture {
    PRESSURE,
    SKIRMISH,
    RECOVER_SHIELDS,
    ACQUIRE_LOCK
}

/**
 * Intelligent local tactical AI pilot controller for 1v1 VS AI Duels.
 * Operates purely on public DuelStateSnapshot + DuelConfig using standard DuelInputState controls
 * (movement, autocannon, rockets, guided missiles, countermeasure flares; Overdrive kept disabled).
 */
class DuelAiController(
    val difficulty: DuelAiDifficulty = DuelAiDifficulty.VETERAN,
    val aiSlot: PilotSlot = PilotSlot.PLAYER_2,
    val minSeparationDistanceOverride: Float? = null
) {
    private var decisionTimerSec: Float = 0f
    private var weavePhaseRad: Float = 0.7f
    private var strafeDirection: Float = 1f
    private var strafeFlipTimerSec: Float = 0f
    private var dodgeDirection: Float = 1f
    private var dodgeHoldTimerSec: Float = 0f
    private var lastCachedInput: DuelInputState = DuelInputState()

    var currentPosture: DuelAiPosture = DuelAiPosture.SKIRMISH
        private set

    fun resolveMinSeparationDistance(config: DuelConfig = DuelConfig()): Float {
        val override = minSeparationDistanceOverride
        val raw = if (override != null && override.isFinite()) {
            override
        } else {
            config.resolveAiMinSeparationDistance()
        }
        val minArenaSpan = min((config.maxX - config.minX).coerceAtLeast(0f), (config.maxY - config.minY).coerceAtLeast(0f))
        val maxSafeRadius = (minArenaSpan * 0.45f).coerceAtLeast(DuelEngine.MIN_DUEL_SEPARATION)
        return raw.coerceIn(DuelEngine.MIN_DUEL_SEPARATION, maxSafeRadius)
    }

    fun reset() {
        decisionTimerSec = 0f
        weavePhaseRad = 0.7f
        strafeDirection = 1f
        strafeFlipTimerSec = 0f
        dodgeDirection = 1f
        dodgeHoldTimerSec = 0f
        lastCachedInput = DuelInputState()
        currentPosture = DuelAiPosture.SKIRMISH
    }

    fun computeInput(
        snapshot: DuelStateSnapshot,
        config: DuelConfig = DuelConfig(),
        dt: Float = DuelEngine.FIXED_DT
    ): DuelInputState {
        if (snapshot.status != DuelMatchStatus.ACTIVE) {
            lastCachedInput = DuelInputState()
            return lastCachedInput
        }

        val ai = if (aiSlot == PilotSlot.PLAYER_1) snapshot.player1 else snapshot.player2
        val opponent = if (aiSlot == PilotSlot.PLAYER_1) snapshot.player2 else snapshot.player1
        if (!ai.isAlive || !opponent.isAlive) {
            lastCachedInput = DuelInputState()
            return lastCachedInput
        }

        val safeDt = dt.coerceIn(0.001f, 0.1f)
        weavePhaseRad = (weavePhaseRad + safeDt * (1.85f + difficulty.evasionWeight * 0.55f)) % TWO_PI
        strafeFlipTimerSec = (strafeFlipTimerSec - safeDt).coerceAtLeast(0f)
        dodgeHoldTimerSec = (dodgeHoldTimerSec - safeDt).coerceAtLeast(0f)
        decisionTimerSec -= safeDt

        val minSep = resolveMinSeparationDistance(config)

        // Defensive flare & immediate missile threat checks run every step for crisp timing
        val threatAnalysis = analyzeIncomingThreats(ai, snapshot, config)

        if (decisionTimerSec > 0f) {
            // Enforce protected minimum standoff distance every tick even between cached decision ticks
            val (guardedMoveX, guardedMoveY) = applyMinimumSeparationGuard(
                moveX = lastCachedInput.moveX,
                moveY = lastCachedInput.moveY,
                ai = ai,
                opponent = opponent,
                config = config,
                minSep = minSep
            )
            // Keep responsive flare trigger even between decision cadence ticks
            return if (threatAnalysis.shouldTriggerFlare && ai.flareCooldown <= 0f && ai.flareActiveTimer <= 0f) {
                lastCachedInput.copy(
                    moveX = guardedMoveX,
                    moveY = guardedMoveY,
                    activateFlare = true,
                    activateOverdrive = false
                )
            } else {
                lastCachedInput.copy(
                    moveX = guardedMoveX,
                    moveY = guardedMoveY,
                    activateFlare = false,
                    activateOverdrive = false
                )
            }
        }
        decisionTimerSec = difficulty.decisionIntervalSec

        val dx = opponent.pos.x - ai.pos.x
        val dy = opponent.pos.y - ai.pos.y
        val dz = opponent.pos.z - ai.pos.z
        val dist3D = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.001f)
        val distXY = sqrt(dx * dx + dy * dy).coerceAtLeast(0.001f)
        val aiFwd = ai.forwardVectorXY()
        val aiRight = ai.rightVectorXY()
        val forwardDist = dx * aiFwd.x + dy * aiFwd.y

        // 1. Tactical Posture Selection (Shield / Armor / Health / Lock Awareness)
        currentPosture = selectTacticalPosture(ai, opponent, forwardDist, dist3D)

        // 2. Preferred Stand-Off Range by HelicopterClass + Posture (always outside protected minSep)
        val baseRange = max(preferredRangeForClass(ai.heloClass), minSep + PREFERRED_RANGE_CLEARANCE)
        val desiredCombatRange = when (currentPosture) {
            DuelAiPosture.PRESSURE -> (baseRange - 4f).coerceAtLeast(minSep + 4f)
            DuelAiPosture.SKIRMISH -> baseRange
            DuelAiPosture.RECOVER_SHIELDS -> (baseRange + 16f).coerceIn(
                minSep + 14f,
                max(minSep + 14f, ai.radarRange - 2f)
            )
            DuelAiPosture.ACQUIRE_LOCK -> (ai.radarRange * 0.78f).coerceIn(
                minSep + 4f,
                max(minSep + 4f, ai.radarRange - 4f)
            )
        }

        // 3. Predictive Intercept & Range Control (unbounded in endless airspace)
        val gunFlightSec = (distXY.coerceAtLeast(8f) / DuelEngine.AUTOCANNON_SPEED).coerceIn(0.08f, 2.0f)
        val rawPredX = opponent.pos.x + opponent.velocity.x * gunFlightSec * difficulty.leadPredictionFactor
        val rawPredY = opponent.pos.y + opponent.velocity.y * gunFlightSec * difficulty.leadPredictionFactor
        val predictedOppX = if (config.endlessArena) rawPredX else rawPredX.coerceIn(config.minX + 6f, config.maxX - 6f)
        val predictedOppY = if (config.endlessArena) rawPredY else rawPredY.coerceIn(config.minY + 6f, config.maxY - 6f)
        val predDx = predictedOppX - ai.pos.x
        val predDy = predictedOppY - ai.pos.y
        val predDist = sqrt(predDx * predDx + predDy * predDy).coerceAtLeast(0.001f)
        val toPredX = predDx / predDist
        val toPredY = predDy / predDist

        val toOppX = dx / distXY
        val toOppY = dy / distXY
        val perpX = -toOppY
        val perpY = toOppX
        val forwardDot = (forwardDist / distXY).coerceIn(-1f, 1f)

        // 4. Lateral Strafing & Standoff Weave
        if (strafeFlipTimerSec <= 0f) {
            strafeDirection = if (!config.endlessArena) {
                val edgeProximityX = abs(ai.pos.x) / config.maxX.coerceAtLeast(1f)
                val edgeProximityY = abs(ai.pos.y) / config.maxY.coerceAtLeast(1f)
                if (edgeProximityX > 0.65f || edgeProximityY > 0.75f) {
                    val toCenterDotPerp = (-ai.pos.x) * perpX + (-ai.pos.y) * perpY
                    if (toCenterDotPerp >= 0f) 1f else -1f
                } else {
                    if (sin(weavePhaseRad) >= 0f) 1f else -1f
                }
            } else {
                if (sin(weavePhaseRad) >= 0f) 1f else -1f
            }
            strafeFlipTimerSec = when (ai.heloClass) {
                HelicopterClass.SCOUT -> 1.15f
                HelicopterClass.STEALTH -> 1.45f
                HelicopterClass.ULTIMATE_WAR -> 1.35f
                HelicopterClass.HEAVY_GUNSHIP -> 1.75f
            }
        }

        // Classic opposing up/down left/right movement: maintain standoff ahead of player while strafing X
        val lateralLeadX = (predDx / 28f).coerceIn(-1f, 1f)
        val strafeAmp = when {
            distXY > max(ai.radarRange, DuelEngine.MIN_DUEL_LOCK_RANGE) -> 0.12f
            currentPosture == DuelAiPosture.RECOVER_SHIELDS -> 0.68f
            currentPosture == DuelAiPosture.ACQUIRE_LOCK -> 0.22f
            currentPosture == DuelAiPosture.PRESSURE -> 0.30f
            else -> 0.42f
        }
        val weaveX = strafeDirection * strafeAmp + sin(weavePhaseRad * 1.4f) * (strafeAmp * 0.35f)
        var desiredMoveX = lateralLeadX * 0.85f + weaveX

        val desiredMoveY = when {
            forwardDist < minSep -> -ai.facingSign * 1.0f // Smoothly pull back ahead of player
            forwardDist < minSep + SEPARATION_SOFT_BUFFER_UNITS -> {
                val bufferT = ((forwardDist - minSep) / SEPARATION_SOFT_BUFFER_UNITS.coerceAtLeast(1f)).coerceIn(0f, 1f)
                -ai.facingSign * (1f - bufferT) * 0.85f
            }
            currentPosture == DuelAiPosture.RECOVER_SHIELDS -> {
                val kiteRange = desiredCombatRange + 14f
                when {
                    forwardDist < kiteRange - 6f -> -ai.facingSign * 0.78f
                    forwardDist > kiteRange + 14f -> ai.facingSign * 0.72f
                    else -> -ai.facingSign * 0.18f
                }
            }
            forwardDist > desiredCombatRange + 10f -> ai.facingSign * 0.94f
            forwardDist > desiredCombatRange + 2f -> ai.facingSign * ((forwardDist - desiredCombatRange) / 10f).coerceIn(0.28f, 0.85f)
            else -> 0f
        }

        // Keep horizontal lead tracking strong for difficulty scaling (ACE leads further than ROOKIE)
        if (abs(predDx) > 0.5f && abs(desiredMoveX) < 0.98f) {
            desiredMoveX = (desiredMoveX + toPredX * 0.15f).coerceIn(-1.2f, 1.2f)
        }

        // 5. Evasive Maneuver Override When Threatened by Incoming Fire
        var finalDesiredX = desiredMoveX
        var finalDesiredY = desiredMoveY
        if (threatAnalysis.evadeX != 0f || threatAnalysis.evadeY != 0f) {
            val w = difficulty.evasionWeight
            finalDesiredX = finalDesiredX * 0.30f + threatAnalysis.evadeX * w
            finalDesiredY = finalDesiredY * 0.30f + threatAnalysis.evadeY * w
        }

        // 6. Arena Wall & Corner Repulsion Clamping (skipped in endless airspace)
        if (!config.endlessArena) {
            val wallSteer = computeArenaWallAvoidance(ai, config)
            finalDesiredX += wallSteer.first
            finalDesiredY += wallSteer.second
        }

        // 6b. Protected Minimum Separation / Standoff Guard (runs after evasion & wall steering)
        val (guardedMoveX, guardedMoveY) = applyMinimumSeparationGuard(
            moveX = finalDesiredX,
            moveY = finalDesiredY,
            ai = ai,
            opponent = opponent,
            config = config,
            minSep = minSep
        )

        // Normalize into [-1f, 1f] circular stick envelope
        val mag = sqrt(guardedMoveX * guardedMoveX + guardedMoveY * guardedMoveY)
        val finalMoveX: Float
        val finalMoveY: Float
        if (mag > 1f) {
            finalMoveX = (guardedMoveX / mag).coerceIn(-1f, 1f)
            finalMoveY = (guardedMoveY / mag).coerceIn(-1f, 1f)
        } else {
            finalMoveX = guardedMoveX.coerceIn(-1f, 1f)
            finalMoveY = guardedMoveY.coerceIn(-1f, 1f)
        }

        // 7. Weapon Firing Decisions (Autocannon, Rockets, Homing Missiles; NO Overdrive)
        val oppFlaring = opponent.flareActiveTimer > 0f
        val aimForwardDist = predDx * aiFwd.x + predDy * aiFwd.y
        val aimLateralError = abs(predDx * aiRight.x + predDy * aiRight.y)
        val maxEngagementRange = max(ai.radarRange, DuelEngine.MIN_DUEL_LOCK_RANGE)

        val canEngageGun = aimForwardDist > 3f &&
            aimForwardDist <= 220f &&
            aimLateralError <= difficulty.aimToleranceX + 2.0f

        val rocketAlignLimit = if (ai.rocketAmmo <= 4) difficulty.rocketWindowX * 0.85f else difficulty.rocketWindowX * 1.4f
        val canFireRockets = ai.rocketCooldown <= 0f &&
            ai.rocketAmmo > 0 &&
            !oppFlaring &&
            aimForwardDist in 12f..210f &&
            aimLateralError <= rocketAlignLimit

        val hasSufficientLock = ai.lockedTargetId == opponent.pilotId &&
            ai.lockProgress >= difficulty.minMissileLockProgress
        val canFireMissile = ai.missileCooldown <= 0f &&
            ai.missileAmmo >= 1 &&
            !oppFlaring &&
            hasSufficientLock &&
            aimForwardDist > 14f &&
            dist3D <= maxEngagementRange

        val activateFlare = threatAnalysis.shouldTriggerFlare &&
            ai.flareCooldown <= 0f &&
            ai.flareActiveTimer <= 0f

        lastCachedInput = DuelInputState(
            moveX = finalMoveX,
            moveY = finalMoveY,
            isFiringMg = canEngageGun,
            fireRockets = canFireRockets,
            fireMissile = canFireMissile,
            activateFlare = activateFlare,
            activateOverdrive = false
        )
        return lastCachedInput
    }

    private fun selectTacticalPosture(
        ai: DuelPilotState,
        opponent: DuelPilotState,
        forwardDist: Float,
        dist3D: Float
    ): DuelAiPosture {
        val shieldRatio = if (ai.maxShield > 0f) ai.shield / ai.maxShield else 0f
        val durabilityRatio = ai.effectiveDurabilityRatio()
        val oppDurability = opponent.effectiveDurabilityRatio()

        // Shield recovery kiting when shields depleted and hull is taking pressure
        if (ai.maxShield > 0f &&
            shieldRatio < 0.22f &&
            durabilityRatio < 0.72f &&
            oppDurability > durabilityRatio - 0.12f
        ) {
            return DuelAiPosture.RECOVER_SHIELDS
        }

        // Aggressively press advantage when opponent shields are down or durability is low
        if ((opponent.shield <= 2f && ai.shield > ai.maxShield * 0.35f) ||
            durabilityRatio > oppDurability + 0.18f
        ) {
            return DuelAiPosture.PRESSURE
        }

        // Stealth & missile-ready pilots hold target lock cone when guided missiles are ready
        if (ai.missileCooldown <= 0.3f &&
            ai.missileAmmo >= 1 &&
            opponent.flareActiveTimer <= 0f &&
            (dist3D > ai.radarRange * 0.92f || forwardDist < 20f || ai.lockProgress in 0.2f..0.95f)
        ) {
            return DuelAiPosture.ACQUIRE_LOCK
        }

        return DuelAiPosture.SKIRMISH
    }

    private fun preferredRangeForClass(heloClass: HelicopterClass): Float = when (heloClass) {
        HelicopterClass.SCOUT -> 40f
        HelicopterClass.HEAVY_GUNSHIP -> 32f
        HelicopterClass.STEALTH -> 56f
        HelicopterClass.ULTIMATE_WAR -> 44f
    }

    private fun analyzeIncomingThreats(
        ai: DuelPilotState,
        snapshot: DuelStateSnapshot,
        config: DuelConfig
    ): ThreatAnalysis {
        var evadeX = 0f
        var evadeY = 0f
        var triggerFlare = false
        var highestUrgency = 0f

        for (proj in snapshot.projectiles) {
            if (proj.ownerId == ai.pilotId) continue

            val relX = ai.pos.x - proj.pos.x
            val relY = ai.pos.y - proj.pos.y
            val distSq = relX * relX + relY * relY
            val vx = proj.velocity.x
            val vy = proj.velocity.y
            val speedSq = vx * vx + vy * vy
            if (speedSq < 0.1f) continue

            // Time to closest approach in XY plane
            val tClosest = ((relX * vx + relY * vy) / speedSq)
            val maxLookahead = when (proj.kind) {
                DuelProjectileKind.GUIDED_MISSILE -> 1.15f
                DuelProjectileKind.MRL_ROCKET -> 0.55f
                DuelProjectileKind.AUTOCANNON -> 0.35f
                DuelProjectileKind.PLASMA_OVERDRIVE -> 0.45f
            }
            if (tClosest < -0.05f || tClosest > maxLookahead) continue

            val futureProjX = proj.pos.x + vx * tClosest.coerceAtLeast(0f)
            val futureProjY = proj.pos.y + vy * tClosest.coerceAtLeast(0f)
            val missX = ai.pos.x - futureProjX
            val missY = ai.pos.y - futureProjY
            val missDist = sqrt(missX * missX + missY * missY)

            val threatCorridor = when (proj.kind) {
                DuelProjectileKind.GUIDED_MISSILE -> 10.5f
                DuelProjectileKind.MRL_ROCKET -> 5.0f
                DuelProjectileKind.AUTOCANNON -> 2.2f
                DuelProjectileKind.PLASMA_OVERDRIVE -> 4.0f
            }

            if (missDist <= threatCorridor) {
                val urgency = (1.3f - tClosest.coerceAtLeast(0f)) * when (proj.kind) {
                    DuelProjectileKind.GUIDED_MISSILE -> 1.6f
                    DuelProjectileKind.MRL_ROCKET -> 1.3f
                    else -> 0.9f
                }
                if (urgency > highestUrgency) {
                    highestUrgency = urgency
                    val vLen = sqrt(speedSq)
                    val perpX = -vy / vLen
                    val perpY = vx / vLen
                    val missDotPerp = missX * perpX + missY * perpY
                    val escapeSign = if (abs(missDotPerp) > 0.6f) {
                        sign(missDotPerp)
                    } else {
                        if (dodgeHoldTimerSec <= 0f) {
                            val centerBiasDot = (-ai.pos.x) * perpX + (-ai.pos.y) * perpY
                            dodgeDirection = when {
                                abs(ai.pos.x) > config.maxX - 24f || abs(ai.pos.y) > config.maxY - 24f ->
                                    if (centerBiasDot >= 0f) 1f else -1f
                                else -> if (sin(weavePhaseRad) >= 0f) 1f else -1f
                            }
                            dodgeHoldTimerSec = 0.45f
                        }
                        dodgeDirection
                    }
                    val evadeScale = min(1.25f, urgency)
                    evadeX = perpX * escapeSign * evadeScale
                    evadeY = perpY * escapeSign * evadeScale
                }
            }

            // Countermeasure flare evaluation against guided missiles (or desperate close rocket salvo)
            val dist = sqrt(distSq)
            val isClosing = (relX * vx + relY * vy) > 0f
            val isGuidedThreat = proj.kind == DuelProjectileKind.GUIDED_MISSILE &&
                (proj.targetId == ai.pilotId || dist <= difficulty.flareReactionRadius)
            val isDesperateRocket = proj.kind == DuelProjectileKind.MRL_ROCKET &&
                ai.effectiveDurabilityRatio() < 0.35f &&
                dist <= 16f &&
                missDist <= 6.5f

            if (isClosing && (isGuidedThreat || isDesperateRocket)) {
                if (dist <= difficulty.flareReactionRadius || tClosest <= difficulty.flareMinEtaSec) {
                    triggerFlare = true
                }
            }
        }

        return ThreatAnalysis(
            evadeX = evadeX.coerceIn(-1.2f, 1.2f),
            evadeY = evadeY.coerceIn(-0.8f, 0.8f),
            shouldTriggerFlare = triggerFlare
        )
    }

    private fun computeArenaWallAvoidance(
        ai: DuelPilotState,
        config: DuelConfig
    ): Pair<Float, Float> {
        val marginX = 14f
        val marginY = 12f

        val steerX = when {
            ai.pos.x < config.minX + marginX ->
                ((config.minX + marginX - ai.pos.x) / marginX).coerceIn(0f, 1f) * 1.4f
            ai.pos.x > config.maxX - marginX ->
                -((ai.pos.x - (config.maxX - marginX)) / marginX).coerceIn(0f, 1f) * 1.4f
            else -> 0f
        }

        val steerY = when {
            ai.pos.y < config.minY + marginY ->
                ((config.minY + marginY - ai.pos.y) / marginY).coerceIn(0f, 1f) * 1.4f
            ai.pos.y > config.maxY - marginY ->
                -((ai.pos.y - (config.maxY - marginY)) / marginY).coerceIn(0f, 1f) * 1.4f
            else -> 0f
        }

        return steerX to steerY
    }

    /**
     * Prevents the AI from intentionally entering the configured minimum separation radius.
     * Accounts for closing velocity so high-speed aircraft begin turning away smoothly before
     * crossing the protected rim, and biases retreat tangentially along arena walls when cornered.
     */
    private fun applyMinimumSeparationGuard(
        moveX: Float,
        moveY: Float,
        ai: DuelPilotState,
        opponent: DuelPilotState,
        config: DuelConfig,
        minSep: Float
    ): Pair<Float, Float> {
        val dx = opponent.pos.x - ai.pos.x
        val dy = opponent.pos.y - ai.pos.y
        val distXY = sqrt(dx * dx + dy * dy)

        val toOppX: Float
        val toOppY: Float
        if (distXY < 0.001f) {
            toOppX = 0f
            toOppY = if (ai.slot == PilotSlot.PLAYER_1) 1f else -1f
        } else {
            toOppX = dx / distXY
            toOppY = dy / distXY
        }
        val awayX = -toOppX
        val awayY = -toOppY
        val perpX = -toOppY
        val perpY = toOppX

        // Predictive closing lead lets fast aircraft smoothly curve away before momentum breaches minSep
        val velTowardOpp = ai.velocity.x * toOppX + ai.velocity.y * toOppY
        val brakingLead = (velTowardOpp.coerceAtLeast(0f) * BRAKING_LEAD_SEC).coerceIn(0f, MAX_BRAKING_LEAD_UNITS)
        val effectiveDist = distXY - brakingLead
        val guardOuterRadius = minSep + SEPARATION_SOFT_BUFFER_UNITS

        if (effectiveDist >= guardOuterRadius) {
            return moveX to moveY
        }

        // Choose tangential escape direction that clears nearby walls toward open arena space
        val wallBlockedX = !config.endlessArena && (
            (awayX < -0.2f && (ai.pos.x - config.minX) < WALL_ESCAPE_MARGIN) ||
                (awayX > 0.2f && (config.maxX - ai.pos.x) < WALL_ESCAPE_MARGIN)
            )
        val wallBlockedY = !config.endlessArena && (
            (awayY < -0.2f && (ai.pos.y - config.minY) < WALL_ESCAPE_MARGIN) ||
                (awayY > 0.2f && (config.maxY - ai.pos.y) < WALL_ESCAPE_MARGIN)
            )
        val wallBlocked = wallBlockedX || wallBlockedY

        val centerTangentSign = if (((-ai.pos.x) * perpX + (-ai.pos.y) * perpY) >= 0f) 1f else -1f
        val inputTangentDot = moveX * perpX + moveY * perpY
        val escapeTangentSign = when {
            wallBlocked -> centerTangentSign
            abs(inputTangentDot) > 0.1f -> if (inputTangentDot >= 0f) 1f else -1f
            else -> strafeDirection
        }

        val outX: Float
        val outY: Float

        if (effectiveDist < minSep) {
            // Hard protected zone: never permit any inward component toward the player
            val penRatio = ((minSep - effectiveDist) / max(1f, minSep * 0.35f)).coerceIn(0f, 1f)
            val retreatWeight = if (wallBlocked) 0.42f + penRatio * 0.20f else 0.78f + penRatio * 0.22f
            val tangentWeight = if (wallBlocked) 0.98f else 0.56f * (1f - penRatio * 0.40f)

            var steerX = awayX * retreatWeight + perpX * escapeTangentSign * tangentWeight
            var steerY = awayY * retreatWeight + perpY * escapeTangentSign * tangentWeight

            // Keep slight defensive lateral nudge if proposed move was already outward/tangential
            val existingInward = moveX * toOppX + moveY * toOppY
            if (existingInward <= 0f) {
                steerX = steerX * 0.72f + moveX * 0.28f
                steerY = steerY * 0.72f + moveY * 0.28f
            }

            // Guarantee zero net inward command toward opponent
            val finalInward = steerX * toOppX + steerY * toOppY
            if (finalInward > 0f) {
                steerX -= toOppX * finalInward
                steerY -= toOppY * finalInward
            }

            // Normalize to strong, smooth turn-away stick vector
            val len = sqrt(steerX * steerX + steerY * steerY)
            if (len > 0.001f) {
                outX = (steerX / len).coerceIn(-1f, 1f)
                outY = (steerY / len).coerceIn(-1f, 1f)
            } else {
                outX = awayX.coerceIn(-1f, 1f)
                outY = awayY.coerceIn(-1f, 1f)
            }
        } else {
            // Soft standoff buffer: smoothly attenuate inward velocity and arc tangentially around rim
            val bufferT = ((effectiveDist - minSep) / SEPARATION_SOFT_BUFFER_UNITS.coerceAtLeast(1f)).coerceIn(0f, 1f)
            val blendOut = 1f - bufferT

            var steerX = moveX
            var steerY = moveY
            val inwardDot = steerX * toOppX + steerY * toOppY
            if (inwardDot > 0f) {
                val allowedInward = inwardDot * bufferT * bufferT
                val removeInward = inwardDot - allowedInward
                steerX -= toOppX * removeInward
                steerY -= toOppY * removeInward
            }

            val outwardPush = blendOut * (if (wallBlocked) 0.20f else 0.42f)
            val tangentPush = blendOut * (if (wallBlocked) 0.85f else 0.62f)
            steerX += awayX * outwardPush + perpX * escapeTangentSign * tangentPush
            steerY += awayY * outwardPush + perpY * escapeTangentSign * tangentPush

            val len = sqrt(steerX * steerX + steerY * steerY)
            if (len > 1f) {
                outX = (steerX / len).coerceIn(-1f, 1f)
                outY = (steerY / len).coerceIn(-1f, 1f)
            } else {
                outX = steerX.coerceIn(-1f, 1f)
                outY = steerY.coerceIn(-1f, 1f)
            }
        }

        return outX to outY
    }

    private data class ThreatAnalysis(
        val evadeX: Float,
        val evadeY: Float,
        val shouldTriggerFlare: Boolean
    )

    companion object {
        private const val TWO_PI = (kotlin.math.PI * 2.0).toFloat()
        private const val PREFERRED_RANGE_CLEARANCE = 6f
        private const val SEPARATION_SOFT_BUFFER_UNITS = 6f
        private const val BRAKING_LEAD_SEC = 0.25f
        private const val MAX_BRAKING_LEAD_UNITS = 14f
        private const val WALL_ESCAPE_MARGIN = 22f
    }
}
