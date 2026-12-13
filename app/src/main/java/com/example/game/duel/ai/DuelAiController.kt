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
        evasionWeight = 0.55f,
        flareReactionRadius = 18f,
        flareMinEtaSec = 0.42f,
        rocketWindowX = 9.5f,
        minMissileLockProgress = 0.95f
    ),
    TACTICAL(
        title = "TACTICAL",
        subtitle = "Balanced strafe, lock & flare response",
        decisionIntervalSec = 0.14f,
        aimToleranceX = 7.4f,
        leadPredictionFactor = 0.68f,
        evasionWeight = 0.88f,
        flareReactionRadius = 23f,
        flareMinEtaSec = 0.62f,
        rocketWindowX = 11.5f,
        minMissileLockProgress = 0.85f
    ),
    VETERAN(
        title = "VETERAN",
        subtitle = "Predictive aiming, threat dodge & kiting",
        decisionIntervalSec = 0.08f,
        aimToleranceX = 8.4f,
        leadPredictionFactor = 0.90f,
        evasionWeight = 1.15f,
        flareReactionRadius = 26f,
        flareMinEtaSec = 0.78f,
        rocketWindowX = 13.0f,
        minMissileLockProgress = 0.72f
    ),
    ACE(
        title = "ACE",
        subtitle = "Elite lead tracking & rapid counter-maneuvers",
        decisionIntervalSec = 0.03f,
        aimToleranceX = 9.2f,
        leadPredictionFactor = 1.0f,
        evasionWeight = 1.38f,
        flareReactionRadius = 27.5f,
        flareMinEtaSec = 0.92f,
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
    val aiSlot: PilotSlot = PilotSlot.PLAYER_2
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

        // Defensive flare & immediate missile threat checks run every step for crisp timing
        val threatAnalysis = analyzeIncomingThreats(ai, snapshot, config)

        if (decisionTimerSec > 0f) {
            // Keep responsive flare trigger even between decision cadence ticks
            return if (threatAnalysis.shouldTriggerFlare && ai.flareCooldown <= 0f && ai.flareActiveTimer <= 0f) {
                lastCachedInput.copy(activateFlare = true, activateOverdrive = false)
            } else {
                lastCachedInput.copy(activateFlare = false, activateOverdrive = false)
            }
        }
        decisionTimerSec = difficulty.decisionIntervalSec

        val dx = opponent.pos.x - ai.pos.x
        val dy = opponent.pos.y - ai.pos.y
        val dz = opponent.pos.z - ai.pos.z
        val dist3D = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.001f)
        val distXY = sqrt(dx * dx + dy * dy).coerceAtLeast(0.001f)
        val forwardDist = dy * ai.facingSign // Positive when opponent is in front of AI

        // 1. Tactical Posture Selection (Shield / Armor / Health / Lock Awareness)
        currentPosture = selectTacticalPosture(ai, opponent, forwardDist, dist3D)

        // 2. Preferred Stand-Off Range by HelicopterClass + Posture
        val baseRange = preferredRangeForClass(ai.heloClass)
        val desiredForwardDist = when (currentPosture) {
            DuelAiPosture.PRESSURE -> (baseRange - 8f).coerceAtLeast(22f)
            DuelAiPosture.SKIRMISH -> baseRange
            DuelAiPosture.RECOVER_SHIELDS -> (baseRange + 15f).coerceAtMost(ai.radarRange - 4f)
            DuelAiPosture.ACQUIRE_LOCK -> (ai.radarRange * 0.72f).coerceIn(32f, 62f)
        }

        // 3. Forward/Backward Longitudinal Thrust (along world Y via ai.facingSign)
        val rangeError = forwardDist - desiredForwardDist
        var moveForwardSignal = when {
            forwardDist < DuelEngine.MIN_DUEL_SEPARATION + 6f -> -0.90f
            rangeError > 10f -> 0.92f
            rangeError > 3f -> (rangeError / 10f).coerceIn(0.25f, 0.85f)
            rangeError < -10f -> -0.88f
            rangeError < -3f -> (rangeError / 10f).coerceIn(-0.85f, -0.22f)
            else -> 0f
        }

        // 4. Predictive Gun Lead + Lateral Alignment
        val gunFlightSec = (forwardDist.coerceAtLeast(8f) / DuelEngine.AUTOCANNON_SPEED).coerceIn(0.08f, 1.4f)
        val predictedOppX = (opponent.pos.x + opponent.velocity.x * gunFlightSec * difficulty.leadPredictionFactor)
            .coerceIn(config.minX + 6f, config.maxX - 6f)
        val leadErrorX = predictedOppX - ai.pos.x

        if (strafeFlipTimerSec <= 0f) {
            // Periodically switch tactical orbit side, biasing away from nearest arena edge
            val centerBias = -ai.pos.x / ((config.maxX - config.minX) * 0.5f).coerceAtLeast(1f)
            strafeDirection = if (abs(ai.pos.x) > config.maxX * 0.55f) {
                sign(centerBias).let { if (it == 0f) 1f else it }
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

        val weaveAmp = when (currentPosture) {
            DuelAiPosture.RECOVER_SHIELDS -> 0.85f
            DuelAiPosture.ACQUIRE_LOCK -> 0.35f
            DuelAiPosture.PRESSURE -> 0.42f
            DuelAiPosture.SKIRMISH -> 0.62f
        }
        val orbitX = strafeDirection * weaveAmp + sin(weavePhaseRad * 1.4f) * 0.28f
        val alignWeight = when (currentPosture) {
            DuelAiPosture.PRESSURE -> 0.95f
            DuelAiPosture.ACQUIRE_LOCK -> 0.82f
            DuelAiPosture.SKIRMISH -> 0.68f
            DuelAiPosture.RECOVER_SHIELDS -> 0.32f
        }
        val trackX = (leadErrorX / 16f).coerceIn(-1f, 1f) * alignWeight

        var desiredMoveX = if (abs(leadErrorX) > 22f && currentPosture != DuelAiPosture.RECOVER_SHIELDS) {
            trackX
        } else {
            trackX * 0.65f + orbitX * 0.55f
        }

        // 5. Evasive Maneuver Override When Threatened by Incoming Fire
        if (threatAnalysis.evadeX != 0f || threatAnalysis.evadeY != 0f) {
            val w = difficulty.evasionWeight
            desiredMoveX = desiredMoveX * 0.30f + threatAnalysis.evadeX * w
            moveForwardSignal += (threatAnalysis.evadeY * ai.facingSign) * (0.45f * w)
        }

        // Minimum separation lateral slide so helicopters fly tactical passes instead of head-on nose locks
        if (distXY < DuelEngine.MIN_DUEL_SEPARATION + 10f) {
            val escapeSign = if (abs(dx) > 1f) -sign(dx) else strafeDirection
            desiredMoveX += escapeSign * 0.85f
        }

        // Convert AI forward signal into world moveY using facingSign (+Y for P1, -Y for P2)
        var desiredMoveY = moveForwardSignal * ai.facingSign

        // 6. Arena Wall & Corner Repulsion Clamping
        val wallSteer = computeArenaWallAvoidance(ai, config)
        desiredMoveX += wallSteer.first
        desiredMoveY += wallSteer.second

        // Normalize into [-1f, 1f] circular stick envelope
        val mag = sqrt(desiredMoveX * desiredMoveX + desiredMoveY * desiredMoveY)
        val finalMoveX: Float
        val finalMoveY: Float
        if (mag > 1f) {
            finalMoveX = (desiredMoveX / mag).coerceIn(-1f, 1f)
            finalMoveY = (desiredMoveY / mag).coerceIn(-1f, 1f)
        } else {
            finalMoveX = desiredMoveX.coerceIn(-1f, 1f)
            finalMoveY = desiredMoveY.coerceIn(-1f, 1f)
        }

        // 7. Weapon Firing Decisions (Autocannon, Rockets, Guided Missiles; NO Overdrive)
        val oppFlaring = opponent.flareActiveTimer > 0f
        val canEngageGun = forwardDist > 3f &&
            forwardDist <= 96f &&
            abs(leadErrorX) <= difficulty.aimToleranceX

        val rocketAlignLimit = if (ai.rocketAmmo <= 4) difficulty.rocketWindowX * 0.65f else difficulty.rocketWindowX
        val canFireRockets = ai.rocketCooldown <= 0f &&
            ai.rocketAmmo > 0 &&
            !oppFlaring &&
            forwardDist in 12f..76f &&
            abs(leadErrorX) <= rocketAlignLimit

        val hasSufficientLock = ai.lockedTargetId == opponent.pilotId &&
            ai.lockProgress >= difficulty.minMissileLockProgress
        val canFireMissile = ai.missileCooldown <= 0f &&
            ai.missileAmmo >= 1 &&
            !oppFlaring &&
            hasSufficientLock &&
            forwardDist > 14f &&
            dist3D <= ai.radarRange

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
            if (tClosest < -0.05f || tClosest > 1.25f) continue

            val futureProjX = proj.pos.x + vx * tClosest.coerceAtLeast(0f)
            val futureProjY = proj.pos.y + vy * tClosest.coerceAtLeast(0f)
            val missX = ai.pos.x - futureProjX
            val missY = ai.pos.y - futureProjY
            val missDist = sqrt(missX * missX + missY * missY)

            val threatCorridor = when (proj.kind) {
                DuelProjectileKind.GUIDED_MISSILE -> 10.5f
                DuelProjectileKind.MRL_ROCKET -> 9.5f
                DuelProjectileKind.AUTOCANNON -> 7.0f
                DuelProjectileKind.PLASMA_OVERDRIVE -> 9.0f
            }

            if (missDist <= threatCorridor) {
                val urgency = (1.3f - tClosest.coerceAtLeast(0f)) * when (proj.kind) {
                    DuelProjectileKind.GUIDED_MISSILE -> 1.6f
                    DuelProjectileKind.MRL_ROCKET -> 1.3f
                    else -> 0.9f
                }
                if (urgency > highestUrgency) {
                    highestUrgency = urgency
                    // Choose lateral escape perpendicular to projectile heading, avoiding nearest arena X wall
                    val perpX = if (abs(missX) > 0.6f) {
                        sign(missX)
                    } else {
                        if (dodgeHoldTimerSec <= 0f) {
                            dodgeDirection = when {
                                ai.pos.x > config.maxX - 24f -> -1f
                                ai.pos.x < config.minX + 24f -> 1f
                                else -> if (sin(weavePhaseRad) >= 0f) 1f else -1f
                            }
                            dodgeHoldTimerSec = 0.45f
                        }
                        dodgeDirection
                    }
                    evadeX = perpX * min(1.25f, urgency)
                    // Step slightly diagonally back if rocket/missile is close
                    evadeY = if (proj.kind != DuelProjectileKind.AUTOCANNON && tClosest < 0.7f) {
                        -ai.facingSign * 0.45f
                    } else {
                        0f
                    }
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

    private data class ThreatAnalysis(
        val evadeX: Float,
        val evadeY: Float,
        val shouldTriggerFlare: Boolean
    )

    companion object {
        private const val TWO_PI = (kotlin.math.PI * 2.0).toFloat()
    }
}
