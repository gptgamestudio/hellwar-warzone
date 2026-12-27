package com.example.game.duel.model

import androidx.compose.ui.graphics.Color
import com.example.game.engine.Vector3D
import com.example.game.model.EmpireType
import com.example.game.model.HelicopterClass
import com.example.game.model.HelicopterSkin
import com.example.game.model.HelicopterUpgrades
import com.example.game.model.PlayerProfile
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin

enum class PilotSlot {
    PLAYER_1,
    PLAYER_2
}

enum class DuelStatBalanceMode {
    /** Equalized Lv3 tournament budgets preserving class tactical roles (Quick Match default). */
    STANDARDIZED,

    /** Hangar-scaled combat stats paired with deterministic powerRating tier brackets. */
    POWER_BRACKET,

    /** Full Hangar upgrade stats scaled cleanly for bounded 1v1 combat (1v1 VS AI default). */
    HANGAR_SCALED
}

enum class DuelPowerBracket(val label: String, val minRatingInclusive: Int, val maxRatingExclusive: Int) {
    BRACKET_1("TIER 1 (<750)", 0, 750),
    BRACKET_2("TIER 2 (750-999)", 750, 1000),
    BRACKET_3("TIER 3 (1000-1249)", 1000, 1250),
    BRACKET_4("TIER 4 (1250+)", 1250, Int.MAX_VALUE);

    companion object {
        fun fromPowerRating(rating: Int): DuelPowerBracket = when {
            rating < 750 -> BRACKET_1
            rating < 1000 -> BRACKET_2
            rating < 1250 -> BRACKET_3
            else -> BRACKET_4
        }
    }
}

data class DuelPilotLoadout(
    val pilotId: String,
    val callsign: String,
    val heloClass: HelicopterClass = HelicopterClass.SCOUT,
    val skin: HelicopterSkin = HelicopterSkin.TACTICAL_BLACK,
    val upgrades: HelicopterUpgrades = HelicopterUpgrades()
) {
    companion object {
        fun fromPlayerProfile(
            pilotId: String,
            profile: PlayerProfile
        ): DuelPilotLoadout {
            val selectedClass = profile.selectedHelicopterClass
            return DuelPilotLoadout(
                pilotId = pilotId,
                callsign = profile.callsign,
                heloClass = selectedClass,
                skin = profile.selectedSkin,
                upgrades = profile.getUpgrades(selectedClass).copy()
            )
        }
    }
}

data class DuelClassMovementTuning(
    val speedMultiplier: Float = 1.0f,
    val backwardSpeedScale: Float = 0.92f,
    val normalAccelRate: Float = 13.0f,
    val backwardAccelRate: Float = 14.0f,
    val reverseAccelRate: Float = 16.5f,
    val decelRate: Float = 11.5f,
    val turnRateRadPerSec: Float = 6.4f,
    val bankSmoothRate: Float = 11.0f,
    val pitchSmoothRate: Float = 9.5f,
    val maxBankDegrees: Float = 22f,
    val maxPitchDegrees: Float = 10f
)

/**
 * Duel-only per-class flight handling profiles applied in DuelEngine without modifying Endless GameEngine.kt.
 * Keeps class speed hierarchy (SCOUT > ULTIMATE_WAR > STEALTH > HEAVY_GUNSHIP) while giving agile aircraft
 * smooth responsiveness and Heavy Gunship deliberate armored momentum.
 */
data class DuelMovementTuning(
    val scout: DuelClassMovementTuning = DuelClassMovementTuning(
        speedMultiplier = 1.48f,
        backwardSpeedScale = 0.96f,
        normalAccelRate = 22.0f,
        backwardAccelRate = 23.0f,
        reverseAccelRate = 32.0f,
        decelRate = 22.0f,
        turnRateRadPerSec = 7.4f,
        bankSmoothRate = 16.0f,
        pitchSmoothRate = 14.0f,
        maxBankDegrees = 26f,
        maxPitchDegrees = 12f
    ),
    val stealth: DuelClassMovementTuning = DuelClassMovementTuning(
        speedMultiplier = 1.42f,
        backwardSpeedScale = 0.95f,
        normalAccelRate = 20.0f,
        backwardAccelRate = 21.0f,
        reverseAccelRate = 29.5f,
        decelRate = 20.5f,
        turnRateRadPerSec = 6.6f,
        bankSmoothRate = 15.0f,
        pitchSmoothRate = 13.0f,
        maxBankDegrees = 24f,
        maxPitchDegrees = 11f
    ),
    val ultimateWar: DuelClassMovementTuning = DuelClassMovementTuning(
        speedMultiplier = 1.38f,
        backwardSpeedScale = 0.94f,
        normalAccelRate = 18.5f,
        backwardAccelRate = 19.5f,
        reverseAccelRate = 27.5f,
        decelRate = 19.0f,
        turnRateRadPerSec = 5.8f,
        bankSmoothRate = 14.0f,
        pitchSmoothRate = 12.0f,
        maxBankDegrees = 22f,
        maxPitchDegrees = 10.5f
    ),
    val heavyGunship: DuelClassMovementTuning = DuelClassMovementTuning(
        speedMultiplier = 1.30f,
        backwardSpeedScale = 0.92f,
        normalAccelRate = 15.5f,
        backwardAccelRate = 16.5f,
        reverseAccelRate = 24.0f,
        decelRate = 16.5f,
        turnRateRadPerSec = 4.6f,
        bankSmoothRate = 12.0f,
        pitchSmoothRate = 11.0f,
        maxBankDegrees = 19f,
        maxPitchDegrees = 9f
    )
) {
    fun forClass(heloClass: HelicopterClass): DuelClassMovementTuning = when (heloClass) {
        HelicopterClass.SCOUT -> scout
        HelicopterClass.STEALTH -> stealth
        HelicopterClass.ULTIMATE_WAR -> ultimateWar
        HelicopterClass.HEAVY_GUNSHIP -> heavyGunship
    }
}

data class DuelConfig(
    val minX: Float = DEFAULT_MIN_X,
    val maxX: Float = DEFAULT_MAX_X,
    val minY: Float = DEFAULT_MIN_Y,
    val maxY: Float = DEFAULT_MAX_Y,
    val edgeMarginY: Float = DEFAULT_EDGE_MARGIN_Y,
    val minStartingDistance: Float = DEFAULT_MIN_STARTING_DISTANCE,
    val startingDistance: Float = DEFAULT_STARTING_DISTANCE,
    val aiMinSeparationDistance: Float = DEFAULT_AI_MIN_SEPARATION_DISTANCE,
    val endlessArena: Boolean = true,
    val enforceAiStandoff: Boolean = true,
    val enforceSymmetricSpacing: Boolean = false,
    val matchDurationSec: Float = DEFAULT_MATCH_DURATION_SEC,
    val countdownSec: Float = DEFAULT_COUNTDOWN_SEC,
    val statBalanceMode: DuelStatBalanceMode = DuelStatBalanceMode.STANDARDIZED,
    val movementTuning: DuelMovementTuning = DuelMovementTuning(),
    val empire: EmpireType = EmpireType.DRAGON,
    val seed: Long = 1337L
) {
    fun resolveClampedStartingDistance(): Float {
        val arenaYSpan = (maxY - minY).coerceAtLeast(0f)
        val maxSafeDistance = (arenaYSpan - 2f * edgeMarginY.coerceAtLeast(0f)).coerceAtLeast(0f)
        val minSafeDistance = min(minStartingDistance.coerceAtLeast(0f), maxSafeDistance)
        return startingDistance.coerceIn(minSafeDistance, maxSafeDistance)
    }

    /**
     * Resolves the protected minimum AI standoff radius, clamped safely between the physical
     * helicopter collision floor and (when bounded) the arena dimensions.
     */
    fun resolveAiMinSeparationDistance(): Float {
        if (endlessArena) {
            return if (aiMinSeparationDistance.isFinite()) {
                aiMinSeparationDistance.coerceAtLeast(MIN_AI_SEPARATION_FLOOR)
            } else {
                DEFAULT_AI_MIN_SEPARATION_DISTANCE
            }
        }
        val minArenaSpan = min((maxX - minX).coerceAtLeast(0f), (maxY - minY).coerceAtLeast(0f))
        val maxSafeRadius = (minArenaSpan * 0.45f).coerceAtLeast(MIN_AI_SEPARATION_FLOOR)
        return if (aiMinSeparationDistance.isFinite()) {
            aiMinSeparationDistance.coerceIn(MIN_AI_SEPARATION_FLOOR, maxSafeRadius)
        } else {
            DEFAULT_AI_MIN_SEPARATION_DISTANCE.coerceIn(MIN_AI_SEPARATION_FLOOR, maxSafeRadius)
        }
    }

    fun computeSpawnYCoordinates(): Pair<Float, Float> {
        val clampedDistance = resolveClampedStartingDistance()
        val centerY = (minY + maxY) * 0.5f
        val halfDistance = clampedDistance * 0.5f
        return (centerY - halfDistance) to (centerY + halfDistance)
    }

    companion object {
        const val BASELINE_STARTING_DISTANCE = 84f
        const val DEFAULT_MIN_X = -220f
        const val DEFAULT_MAX_X = 220f
        const val DEFAULT_MIN_Y = -560f
        const val DEFAULT_MAX_Y = 560f
        const val DEFAULT_EDGE_MARGIN_Y = 12f
        const val DEFAULT_MIN_STARTING_DISTANCE = 24f
        const val DEFAULT_STARTING_DISTANCE = BASELINE_STARTING_DISTANCE * 10f
        /** Minimum protected standoff floor matching DuelEngine.MIN_DUEL_SEPARATION. */
        const val MIN_AI_SEPARATION_FLOOR = 14f
        /** Default fixed combat standoff distance (+50% from original 72f) keeping helicopters clearly spaced. */
        const val DEFAULT_AI_MIN_SEPARATION_DISTANCE = 108f
        const val DEFAULT_MATCH_DURATION_SEC = 180f
        const val DEFAULT_COUNTDOWN_SEC = 5f
    }
}

data class DuelInputState(
    val moveX: Float = 0f,
    val moveY: Float = 0f,
    val isFiringMg: Boolean = false,
    val fireMgTap: Boolean = false,
    val fireRockets: Boolean = false,
    val fireMissile: Boolean = false,
    val activateFlare: Boolean = false,
    val activateOverdrive: Boolean = false
)

/**
 * Deterministic frame-synchronized latch for manual Duel controls.
 * Preserves quick autocannon taps occurring between render/simulation ticks (including 120Hz frames)
 * while cleanly clearing held and queued actions on release, cancellation, pause, countdown, or finish.
 */
class DuelManualFireInputLatch {
    var joyX: Float = 0f
    var joyY: Float = 0f
    var isHoldingMg: Boolean = false
        private set
    var tapMgQueued: Boolean = false
        private set
    var fireRocketsQueued: Boolean = false
        private set
    var fireMissileQueued: Boolean = false
        private set
    var activateFlareQueued: Boolean = false
        private set

    fun onJoystick(x: Float, y: Float, controlsEnabled: Boolean) {
        if (!controlsEnabled) {
            joyX = 0f
            joyY = 0f
            return
        }
        joyX = if (x.isFinite()) x.coerceIn(-1f, 1f) else 0f
        joyY = if (y.isFinite()) y.coerceIn(-1f, 1f) else 0f
    }

    fun onMgTap(controlsEnabled: Boolean) {
        if (!controlsEnabled) {
            clearAll()
            return
        }
        tapMgQueued = true
    }

    fun onMgHoldChanged(holding: Boolean, controlsEnabled: Boolean) {
        if (!controlsEnabled) {
            isHoldingMg = false
            tapMgQueued = false
            return
        }
        isHoldingMg = holding
    }

    fun onFireRockets(controlsEnabled: Boolean) {
        if (!controlsEnabled) return
        fireRocketsQueued = true
    }

    fun onFireMissile(controlsEnabled: Boolean) {
        if (!controlsEnabled) return
        fireMissileQueued = true
    }

    fun onActivateFlare(controlsEnabled: Boolean) {
        if (!controlsEnabled) return
        activateFlareQueued = true
    }

    fun peekInput(status: DuelMatchStatus, isPaused: Boolean): DuelInputState {
        if (status != DuelMatchStatus.ACTIVE || isPaused) {
            clearAll()
            return DuelInputState()
        }
        return DuelInputState(
            moveX = joyX,
            moveY = joyY,
            isFiringMg = isHoldingMg,
            fireMgTap = tapMgQueued,
            fireRockets = fireRocketsQueued,
            fireMissile = fireMissileQueued,
            activateFlare = activateFlareQueued,
            activateOverdrive = false
        )
    }

    fun markSimulationStepped(stepsExecuted: Boolean) {
        if (stepsExecuted) {
            tapMgQueued = false
            fireRocketsQueued = false
            fireMissileQueued = false
            activateFlareQueued = false
        }
    }

    fun clearAll() {
        joyX = 0f
        joyY = 0f
        isHoldingMg = false
        tapMgQueued = false
        fireRocketsQueued = false
        fireMissileQueued = false
        activateFlareQueued = false
    }
}

enum class DuelProjectileKind {
    AUTOCANNON,
    PLASMA_OVERDRIVE,
    MRL_ROCKET,
    GUIDED_MISSILE
}

data class DuelProjectile(
    val id: String,
    val ownerId: String,
    var targetId: String? = null,
    val kind: DuelProjectileKind,
    var pos: Vector3D,
    var velocity: Vector3D,
    val damage: Float,
    val splashRadius: Float = 0f,
    var life: Float,
    val homingTurnRate: Float = 0f,
    val maxSpeed: Float = 0f
) {
    fun copySnapshot(): DuelProjectile = copy(
        pos = pos.copy(),
        velocity = velocity.copy()
    )
}

data class DuelParticle(
    var pos: Vector3D,
    var velocity: Vector3D,
    val color: Color,
    val radius: Float,
    var life: Float,
    val maxLife: Float
) {
    fun copySnapshot(): DuelParticle = copy(
        pos = pos.copy(),
        velocity = velocity.copy()
    )
}

enum class DuelMatchStatus {
    WAITING,
    COUNTDOWN,
    ACTIVE,
    FINISHED
}

enum class DuelWinReason {
    OPPONENT_DESTROYED,
    TIME_EXPIRED_HIGHER_HP,
    TIE_DRAW,
    FORFEIT
}

sealed class DuelOutcome {
    object None : DuelOutcome()
    data class Victory(
        val winnerId: String,
        val loserId: String,
        val reason: DuelWinReason
    ) : DuelOutcome()

    data class Draw(
        val reason: DuelWinReason = DuelWinReason.TIE_DRAW
    ) : DuelOutcome()
}

data class DamageBreakdown(
    val incomingDamage: Float,
    val shieldAbsorbed: Float,
    val armorAbsorbed: Float,
    val healthDamage: Float,
    val defeated: Boolean
)

data class DuelComputedStats(
    val maxHealth: Float,
    val maxArmor: Float,
    val maxShield: Float,
    val shieldRechargeRate: Float,
    val flightSpeed: Float,
    val mgDamage: Float,
    val mgFireRate: Float,
    val rocketDamage: Float,
    val maxRocketAmmo: Int,
    val rocketCooldownMax: Float,
    val rocketRechargeInterval: Float,
    val missileDamage: Float,
    val maxMissileAmmo: Int,
    val missileCooldownMax: Float,
    val missileRechargeInterval: Float,
    val flareCooldownMax: Float,
    val radarRange: Float,
    val lockSpeed: Float,
    val powerRating: Int
)

object DuelStatCalculator {
    const val STANDARD_BASE_POOL = 600f
    const val STANDARD_SPEED_REF = 30f
    const val STANDARD_TANK_WEIGHT = 0.015f
    const val STANDARD_TWIN_MG_DPS = 100f
    const val STANDARD_ROCKET_BASE_DAMAGE = 16f
    const val STANDARD_MISSILE_BASE_DAMAGE = 18f
    const val STANDARD_SHIELD_RECHARGE_RATE = 12f
    const val STANDARD_RADAR_BASE_RANGE = 65f
    const val STANDARD_RADAR_BASE_LOCK_SPEED = 3.5f

    const val HANGAR_HEALTH_DUEL_SCALE = 2.50f
    const val HANGAR_ARMOR_DUEL_SCALE = 1.60f
    const val HANGAR_SHIELD_DUEL_SCALE = 1.40f
    const val HANGAR_MG_DUEL_SCALE = 0.32f
    const val HANGAR_ROCKET_DUEL_SCALE = 0.28f
    const val HANGAR_MISSILE_DUEL_SCALE = 0.22f

    const val ROCKET_COOLDOWN_SEC = 2.6f
    const val ROCKET_RECHARGE_SEC = 1.5f
    const val MISSILE_COOLDOWN_SEC = 3.6f
    const val MISSILE_RECHARGE_SEC = 3.0f
    const val FLARE_COOLDOWN_SEC = 8.0f

    fun nativeMgFireRate(heloClass: HelicopterClass): Float = when (heloClass) {
        HelicopterClass.SCOUT -> 0.10f
        HelicopterClass.HEAVY_GUNSHIP -> 0.09f
        HelicopterClass.STEALTH -> 0.095f
        HelicopterClass.ULTIMATE_WAR -> 0.08f
    }

    fun nativeBaseRocketDamage(heloClass: HelicopterClass): Float = when (heloClass) {
        HelicopterClass.SCOUT -> 45f
        HelicopterClass.HEAVY_GUNSHIP -> 68f
        HelicopterClass.STEALTH -> 56f
        HelicopterClass.ULTIMATE_WAR -> 75f
    }

    fun classRadarRangeBonus(heloClass: HelicopterClass): Float = when (heloClass) {
        HelicopterClass.STEALTH -> 15f
        HelicopterClass.SCOUT -> 10f
        HelicopterClass.ULTIMATE_WAR -> 5f
        HelicopterClass.HEAVY_GUNSHIP -> 0f
    }

    fun classLockSpeedBonus(heloClass: HelicopterClass): Float = when (heloClass) {
        HelicopterClass.STEALTH -> 1.0f
        HelicopterClass.SCOUT -> 0.5f
        HelicopterClass.ULTIMATE_WAR -> 0.25f
        HelicopterClass.HEAVY_GUNSHIP -> 0f
    }

    fun computeStats(
        heloClass: HelicopterClass,
        upgrades: HelicopterUpgrades,
        balanceMode: DuelStatBalanceMode
    ): DuelComputedStats = when (balanceMode) {
        DuelStatBalanceMode.STANDARDIZED -> computeStandardizedStats(heloClass)
        DuelStatBalanceMode.HANGAR_SCALED,
        DuelStatBalanceMode.POWER_BRACKET -> computeHangarScaledStats(heloClass, upgrades)
    }

    fun computeStandardizedStats(heloClass: HelicopterClass): DuelComputedStats {
        val rawPool = heloClass.baseHealth + heloClass.baseArmor + heloClass.baseShield
        val targetPool = STANDARD_BASE_POOL * (1f + (STANDARD_SPEED_REF - heloClass.baseSpeed) * STANDARD_TANK_WEIGHT)

        val maxHealth = targetPool * (heloClass.baseHealth / rawPool)
        val maxArmor = targetPool * (heloClass.baseArmor / rawPool)
        val maxShield = targetPool * (heloClass.baseShield / rawPool)
        val shieldRechargeRate = STANDARD_SHIELD_RECHARGE_RATE

        val lv3Upgrades = HelicopterUpgrades(
            engineLevel = 3,
            armorLevel = 3,
            weaponLevel = 3,
            defenseLevel = 3,
            radarLevel = 3
        )
        val flightSpeed = lv3Upgrades.calculateEffectiveSpeed(heloClass.baseSpeed)

        val mgFireRate = nativeMgFireRate(heloClass)
        val mgDamage = (STANDARD_TWIN_MG_DPS * mgFireRate) / 2f

        val baseRocketDmg = nativeBaseRocketDamage(heloClass)
        val rocketDamage = STANDARD_ROCKET_BASE_DAMAGE * (0.85f + 0.15f * (baseRocketDmg / 45f))
        val maxRocketAmmo = heloClass.baseRocketCapacity

        val missileDamage = STANDARD_MISSILE_BASE_DAMAGE * (0.85f + 0.15f * (heloClass.baseMissileDamage / 65f))
        val maxMissileAmmo = heloClass.baseMissileCapacity

        val radarRange = STANDARD_RADAR_BASE_RANGE + classRadarRangeBonus(heloClass)
        val lockSpeed = STANDARD_RADAR_BASE_LOCK_SPEED + classLockSpeedBonus(heloClass)

        val rating = computePowerRating(
            maxHealth = maxHealth,
            maxArmor = maxArmor,
            maxShield = maxShield,
            mgDamage = mgDamage,
            mgFireRate = mgFireRate,
            rocketDamage = rocketDamage,
            missileDamage = missileDamage,
            flightSpeed = flightSpeed,
            radarRange = radarRange
        )

        return DuelComputedStats(
            maxHealth = maxHealth,
            maxArmor = maxArmor,
            maxShield = maxShield,
            shieldRechargeRate = shieldRechargeRate,
            flightSpeed = flightSpeed,
            mgDamage = mgDamage,
            mgFireRate = mgFireRate,
            rocketDamage = rocketDamage,
            maxRocketAmmo = maxRocketAmmo,
            rocketCooldownMax = ROCKET_COOLDOWN_SEC,
            rocketRechargeInterval = ROCKET_RECHARGE_SEC,
            missileDamage = missileDamage,
            maxMissileAmmo = maxMissileAmmo,
            missileCooldownMax = MISSILE_COOLDOWN_SEC,
            missileRechargeInterval = MISSILE_RECHARGE_SEC,
            flareCooldownMax = FLARE_COOLDOWN_SEC,
            radarRange = radarRange,
            lockSpeed = lockSpeed,
            powerRating = rating
        )
    }

    fun computeHangarScaledStats(
        heloClass: HelicopterClass,
        upgrades: HelicopterUpgrades
    ): DuelComputedStats {
        val clamped = HelicopterUpgrades(
            engineLevel = upgrades.engineLevel.coerceIn(1, 5),
            armorLevel = upgrades.armorLevel.coerceIn(1, 5),
            weaponLevel = upgrades.weaponLevel.coerceIn(1, 5),
            defenseLevel = upgrades.defenseLevel.coerceIn(1, 5),
            radarLevel = upgrades.radarLevel.coerceIn(1, 5)
        )

        val maxHealth = clamped.calculateEffectiveHealth(heloClass.baseHealth) * HANGAR_HEALTH_DUEL_SCALE
        val maxArmor = clamped.calculateEffectiveArmor(heloClass.baseArmor) * HANGAR_ARMOR_DUEL_SCALE
        val maxShield = clamped.calculateEffectiveShield(heloClass.baseShield) * HANGAR_SHIELD_DUEL_SCALE
        val shieldRechargeRate = 6f + clamped.defenseLevel * 2f
        val flightSpeed = clamped.calculateEffectiveSpeed(heloClass.baseSpeed)

        val mgFireRate = nativeMgFireRate(heloClass)
        val mgDamage = clamped.calculateEffectiveMgDamage(heloClass.baseMgDamage) * HANGAR_MG_DUEL_SCALE

        val baseRocketDmg = nativeBaseRocketDamage(heloClass)
        val rocketDamage = clamped.calculateEffectiveRocketDamage(baseRocketDmg) * HANGAR_ROCKET_DUEL_SCALE
        val maxRocketAmmo = clamped.calculateEffectiveRocketAmmo(heloClass.baseRocketCapacity)

        val missileDamage = clamped.calculateEffectiveMissileDamage(heloClass.baseMissileDamage) * HANGAR_MISSILE_DUEL_SCALE
        val maxMissileAmmo = heloClass.baseMissileCapacity + (clamped.weaponLevel - 1) / 2

        val radarRange = 35f + clamped.radarLevel * 10f + classRadarRangeBonus(heloClass)
        val lockSpeed = 2.0f + clamped.radarLevel * 0.5f + classLockSpeedBonus(heloClass)

        val rating = computePowerRating(
            maxHealth = maxHealth,
            maxArmor = maxArmor,
            maxShield = maxShield,
            mgDamage = mgDamage,
            mgFireRate = mgFireRate,
            rocketDamage = rocketDamage,
            missileDamage = missileDamage,
            flightSpeed = flightSpeed,
            radarRange = radarRange
        )

        return DuelComputedStats(
            maxHealth = maxHealth,
            maxArmor = maxArmor,
            maxShield = maxShield,
            shieldRechargeRate = shieldRechargeRate,
            flightSpeed = flightSpeed,
            mgDamage = mgDamage,
            mgFireRate = mgFireRate,
            rocketDamage = rocketDamage,
            maxRocketAmmo = maxRocketAmmo,
            rocketCooldownMax = ROCKET_COOLDOWN_SEC,
            rocketRechargeInterval = ROCKET_RECHARGE_SEC,
            missileDamage = missileDamage,
            maxMissileAmmo = maxMissileAmmo,
            missileCooldownMax = MISSILE_COOLDOWN_SEC,
            missileRechargeInterval = MISSILE_RECHARGE_SEC,
            flareCooldownMax = FLARE_COOLDOWN_SEC,
            radarRange = radarRange,
            lockSpeed = lockSpeed,
            powerRating = rating
        )
    }

    fun computePowerRating(
        maxHealth: Float,
        maxArmor: Float,
        maxShield: Float,
        mgDamage: Float,
        mgFireRate: Float,
        rocketDamage: Float,
        missileDamage: Float,
        flightSpeed: Float,
        radarRange: Float
    ): Int {
        val effectivePool = maxHealth + maxArmor + maxShield
        val twinMgDps = (2f * mgDamage) / mgFireRate.coerceAtLeast(0.01f)
        val burstScore = (rocketDamage * 4f) + (missileDamage * 2f)
        val mobilitySensorScore = (flightSpeed * 4f) + (radarRange * 1.5f)
        return round(
            effectivePool +
                (twinMgDps * 0.75f) +
                (burstScore * 0.50f) +
                mobilitySensorScore
        ).toInt()
    }
}

data class DuelPilotState(
    val pilotId: String,
    val slot: PilotSlot,
    val callsign: String,
    val heloClass: HelicopterClass,
    val skin: HelicopterSkin,
    val upgrades: HelicopterUpgrades,
    var pos: Vector3D,
    var velocity: Vector3D = Vector3D(0f, 0f, 0f),
    val facingSign: Float,
    var headingAngle: Float = if (facingSign >= 0f) 0f else kotlin.math.PI.toFloat(),
    var rollAngle: Float = 0f,
    var pitchAngle: Float = 0f,
    var mainRotorAngle: Float = 0f,
    var tailRotorAngle: Float = 0f,

    var health: Float,
    val maxHealth: Float,
    var armor: Float,
    val maxArmor: Float,
    var shield: Float,
    val maxShield: Float,
    val shieldRechargeRate: Float,
    var shieldRegenDelayTimer: Float = 0f,
    val flightSpeed: Float,

    val mgDamage: Float,
    val mgFireRate: Float,
    var mgCooldown: Float = 0f,
    var muzzleFlashTimer: Float = 0f,

    val rocketDamage: Float,
    var rocketAmmo: Int,
    val maxRocketAmmo: Int,
    var rocketCooldown: Float = 0f,
    val rocketCooldownMax: Float,
    var rocketRechargeTimer: Float = 0f,
    val rocketRechargeInterval: Float,

    val missileDamage: Float,
    var missileAmmo: Int,
    val maxMissileAmmo: Int,
    var missileCooldown: Float = 0f,
    val missileCooldownMax: Float,
    var missileRechargeTimer: Float = 0f,
    val missileRechargeInterval: Float,
    var nextMissilePodLeft: Boolean = true,

    var flareCooldown: Float = 0f,
    val flareCooldownMax: Float,
    var flareActiveTimer: Float = 0f,

    var overdriveCharge: Float = 0f,
    var overdriveBeamTimer: Float = 0f,

    var lockedTargetId: String? = null,
    var lockProgress: Float = 0f,
    val radarRange: Float,
    val lockSpeed: Float,

    var hitFlashTimer: Float = 0f,
    var isAlive: Boolean = true,
    val powerRating: Int
) {
    fun forwardVectorXY(): Vector3D = Vector3D(sin(headingAngle), cos(headingAngle), 0f)

    fun rightVectorXY(): Vector3D = Vector3D(cos(headingAngle), -sin(headingAngle), 0f)

    fun effectiveDurabilityRatio(): Float {
        val maxPool = maxHealth + maxArmor + maxShield
        if (!maxPool.isFinite() || maxPool <= 0f) return 0f
        val currentPool = health + armor + shield
        if (!currentPool.isFinite()) return 0f
        return (currentPool / maxPool).coerceIn(0f, 1f)
    }

    fun applySequentialDamage(incomingDamage: Float): DamageBreakdown {
        if (!isAlive || !incomingDamage.isFinite() || incomingDamage <= 0f) {
            return DamageBreakdown(
                incomingDamage = if (incomingDamage.isFinite()) incomingDamage.coerceAtLeast(0f) else 0f,
                shieldAbsorbed = 0f,
                armorAbsorbed = 0f,
                healthDamage = 0f,
                defeated = !isAlive
            )
        }
        val clampedIncoming = incomingDamage
        val safeShield = if (shield.isFinite()) shield.coerceAtLeast(0f) else 0f
        val safeArmor = if (armor.isFinite()) armor.coerceAtLeast(0f) else 0f
        val safeHealth = if (health.isFinite()) health.coerceAtLeast(0f) else 0f

        val shieldAbsorbed = min(safeShield, clampedIncoming)
        shield = (safeShield - shieldAbsorbed).coerceAtLeast(0f)
        val afterShield = (clampedIncoming - shieldAbsorbed).coerceAtLeast(0f)

        val armorAbsorbed = min(safeArmor, afterShield)
        armor = (safeArmor - armorAbsorbed).coerceAtLeast(0f)
        val afterArmor = (afterShield - armorAbsorbed).coerceAtLeast(0f)

        val healthDamage = min(safeHealth, afterArmor)
        health = (safeHealth - healthDamage).coerceAtLeast(0f)
        hitFlashTimer = 0.16f
        shieldRegenDelayTimer = SHIELD_REGEN_DELAY_SEC

        if (health <= 0f) {
            health = 0f
            isAlive = false
        }

        return DamageBreakdown(
            incomingDamage = clampedIncoming,
            shieldAbsorbed = shieldAbsorbed,
            armorAbsorbed = armorAbsorbed,
            healthDamage = healthDamage,
            defeated = !isAlive
        )
    }

    fun copySnapshot(): DuelPilotState = copy(
        upgrades = upgrades.copy(),
        pos = pos.copy(),
        velocity = velocity.copy()
    )

    companion object {
        const val DEFAULT_FLIGHT_ALTITUDE_Z = 9.5f
        const val SHIELD_REGEN_DELAY_SEC = 1.5f

        fun create(
            loadout: DuelPilotLoadout,
            slot: PilotSlot,
            spawnY: Float,
            balanceMode: DuelStatBalanceMode
        ): DuelPilotState {
            val stats = DuelStatCalculator.computeStats(
                heloClass = loadout.heloClass,
                upgrades = loadout.upgrades,
                balanceMode = balanceMode
            )
            val facingSign = if (slot == PilotSlot.PLAYER_1) 1f else -1f
            val initialHeading = if (slot == PilotSlot.PLAYER_1) 0f else kotlin.math.PI.toFloat()
            return DuelPilotState(
                pilotId = loadout.pilotId,
                slot = slot,
                callsign = loadout.callsign,
                heloClass = loadout.heloClass,
                skin = loadout.skin,
                upgrades = loadout.upgrades.copy(),
                pos = Vector3D(0f, spawnY, DEFAULT_FLIGHT_ALTITUDE_Z),
                velocity = Vector3D(0f, 0f, 0f),
                facingSign = facingSign,
                headingAngle = initialHeading,
                health = stats.maxHealth,
                maxHealth = stats.maxHealth,
                armor = stats.maxArmor,
                maxArmor = stats.maxArmor,
                shield = stats.maxShield,
                maxShield = stats.maxShield,
                shieldRechargeRate = stats.shieldRechargeRate,
                flightSpeed = stats.flightSpeed,
                mgDamage = stats.mgDamage,
                mgFireRate = stats.mgFireRate,
                rocketDamage = stats.rocketDamage,
                rocketAmmo = stats.maxRocketAmmo,
                maxRocketAmmo = stats.maxRocketAmmo,
                rocketCooldownMax = stats.rocketCooldownMax,
                rocketRechargeInterval = stats.rocketRechargeInterval,
                missileDamage = stats.missileDamage,
                missileAmmo = stats.maxMissileAmmo,
                maxMissileAmmo = stats.maxMissileAmmo,
                missileCooldownMax = stats.missileCooldownMax,
                missileRechargeInterval = stats.missileRechargeInterval,
                flareCooldownMax = stats.flareCooldownMax,
                radarRange = stats.radarRange,
                lockSpeed = stats.lockSpeed,
                powerRating = stats.powerRating
            )
        }
    }
}

data class DuelStateSnapshot(
    val status: DuelMatchStatus,
    val countdownRemainingSec: Float,
    val matchTimeRemainingSec: Float,
    val elapsedMatchSec: Float,
    val player1: DuelPilotState,
    val player2: DuelPilotState,
    val projectiles: List<DuelProjectile>,
    val particles: List<DuelParticle>,
    val outcome: DuelOutcome,
    val fixedStepCount: Long
)
