package com.example.duel

import com.example.game.duel.engine.DuelEngine
import com.example.game.duel.model.DuelConfig
import com.example.game.duel.model.DuelInputState
import com.example.game.duel.model.DuelManualFireInputLatch
import com.example.game.duel.model.DuelMatchStatus
import com.example.game.duel.model.DuelOutcome
import com.example.game.duel.model.DuelPilotLoadout
import com.example.game.duel.model.DuelPowerBracket
import com.example.game.duel.model.DuelProjectileKind
import com.example.game.duel.model.DuelStatBalanceMode
import com.example.game.duel.model.DuelStatCalculator
import com.example.game.duel.model.DuelWinReason
import com.example.game.duel.model.PilotSlot
import com.example.game.engine.Vector3D
import com.example.game.model.EmpireType
import com.example.game.model.HelicopterClass
import com.example.game.model.HelicopterSkin
import com.example.game.model.HelicopterUpgrades
import com.example.game.model.PlayerProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class DuelEngineTest {

    @Test
    fun `verify starting distance clamping and symmetric opposing spawns`() {
        assertEquals(DuelConfig.DEFAULT_AI_MIN_SEPARATION_DISTANCE, DuelConfig.DEFAULT_STARTING_DISTANCE, 0.001f)
        assertEquals(108f, DuelConfig.DEFAULT_STARTING_DISTANCE, 0.001f)

        val defaultCfg = DuelConfig()
        val (defP1Y, defP2Y) = defaultCfg.computeSpawnYCoordinates()
        assertEquals(108f, defaultCfg.resolveClampedStartingDistance(), 0.001f)
        assertEquals(-54f, defP1Y, 0.001f)
        assertEquals(54f, defP2Y, 0.001f)
        assertTrue(defP1Y in defaultCfg.minY..defaultCfg.maxY)
        assertTrue(defP2Y in defaultCfg.minY..defaultCfg.maxY)

        val tooCloseCfg = DuelConfig(startingDistance = 5f)
        val (minP1Y, minP2Y) = tooCloseCfg.computeSpawnYCoordinates()
        assertEquals(24f, tooCloseCfg.resolveClampedStartingDistance(), 0.001f)
        assertEquals(-12f, minP1Y, 0.001f)
        assertEquals(12f, minP2Y, 0.001f)

        val tooFarCfg = DuelConfig(startingDistance = 1500f)
        val (maxP1Y, maxP2Y) = tooFarCfg.computeSpawnYCoordinates()
        val expectedMaxSafe = (defaultCfg.maxY - defaultCfg.minY) - 2f * defaultCfg.edgeMarginY
        assertEquals(expectedMaxSafe, tooFarCfg.resolveClampedStartingDistance(), 0.001f)
        assertEquals(-expectedMaxSafe * 0.5f, maxP1Y, 0.001f)
        assertEquals(expectedMaxSafe * 0.5f, maxP2Y, 0.001f)

        val engine = DuelEngine(config = DuelConfig(countdownSec = 0f))
        assertEquals(PilotSlot.PLAYER_1, engine.player1.slot)
        assertEquals(PilotSlot.PLAYER_2, engine.player2.slot)
        assertEquals(-54f, engine.player1.pos.y, 0.001f)
        assertEquals(54f, engine.player2.pos.y, 0.001f)
        assertEquals(1f, engine.player1.facingSign, 0.001f)
        assertEquals(-1f, engine.player2.facingSign, 0.001f)
    }

    @Test
    fun `verify bounded arena movement has zero endless auto scroll and enforces pilot separation`() {
        val engine = DuelEngine(
            config = DuelConfig(
                countdownSec = 0f,
                startingDistance = 84f,
                endlessArena = false,
                enforceAiStandoff = false
            )
        )
        val p1StartY = engine.player1.pos.y
        val p2StartY = engine.player2.pos.y

        // Idle hover must NOT auto-scroll +Y
        repeat(120) {
            engine.stepFixed(DuelInputState(), DuelInputState())
        }
        assertEquals("PLAYER_1 must not drift +Y without input", p1StartY, engine.player1.pos.y, 0.01f)
        assertEquals("PLAYER_2 must not drift without input", p2StartY, engine.player2.pos.y, 0.01f)

        // Drive P1 beyond minX/maxY and P2 beyond maxX/minY -> hard boundary clamping
        repeat(400) {
            engine.stepFixed(
                p1Input = DuelInputState(moveX = -1f, moveY = 1f),
                p2Input = DuelInputState(moveX = 1f, moveY = -1f)
            )
        }
        assertTrue(engine.player1.pos.x >= engine.config.minX)
        assertTrue(engine.player1.pos.y <= engine.config.maxY)
        assertTrue(engine.player2.pos.x <= engine.config.maxX)
        assertTrue(engine.player2.pos.y >= engine.config.minY)

        // Move both directly to center -> minimum aircraft separation enforced
        engine.resetMatch()
        engine.player1.pos = Vector3D(0f, -1f, 9.5f)
        engine.player2.pos = Vector3D(0f, 1f, 9.5f)
        engine.stepFixed(DuelInputState(), DuelInputState())
        val distXY = kotlin.math.hypot(
            engine.player2.pos.x - engine.player1.pos.x,
            engine.player2.pos.y - engine.player1.pos.y
        )
        assertTrue("Pilots must maintain minimum duel separation", distXY >= DuelEngine.MIN_DUEL_SEPARATION - 0.05f)
    }

    @Test
    fun `verify all four existing helicopter classes and profile bridge across balance modes`() {
        val profile = PlayerProfile(
            callsign = "APEX-1",
            selectedHelicopterClass = HelicopterClass.ULTIMATE_WAR,
            selectedSkin = HelicopterSkin.PLASMA_NEON
        ).apply {
            unlockedHelicopters.add(HelicopterClass.ULTIMATE_WAR.id)
            getUpgrades(HelicopterClass.ULTIMATE_WAR).apply {
                engineLevel = 4
                armorLevel = 3
                weaponLevel = 5
                defenseLevel = 4
                radarLevel = 2
            }
        }

        val bridged = DuelPilotLoadout.fromPlayerProfile("uid_apex", profile)
        assertEquals("uid_apex", bridged.pilotId)
        assertEquals("APEX-1", bridged.callsign)
        assertEquals(HelicopterClass.ULTIMATE_WAR, bridged.heloClass)
        assertEquals(HelicopterSkin.PLASMA_NEON, bridged.skin)
        assertEquals(5, bridged.upgrades.weaponLevel)

        // Verify all 4 classes compute valid distinct roles in STANDARDIZED mode
        val scout = DuelStatCalculator.computeStandardizedStats(HelicopterClass.SCOUT)
        val heavy = DuelStatCalculator.computeStandardizedStats(HelicopterClass.HEAVY_GUNSHIP)
        val stealth = DuelStatCalculator.computeStandardizedStats(HelicopterClass.STEALTH)
        val ultimate = DuelStatCalculator.computeStandardizedStats(HelicopterClass.ULTIMATE_WAR)

        assertTrue("Scout is fastest", scout.flightSpeed > ultimate.flightSpeed && ultimate.flightSpeed > stealth.flightSpeed && stealth.flightSpeed > heavy.flightSpeed)
        for (stats in listOf(scout, heavy, stealth, ultimate)) {
            assertEquals(300f, stats.maxHealth, 0.01f)
            assertEquals(150f, stats.maxArmor, 0.01f)
            assertEquals(150f, stats.maxShield, 0.01f)
        }
        assertTrue("Stealth has highest radar range & lock speed", stealth.radarRange > scout.radarRange && stealth.lockSpeed > scout.lockSpeed)

        // Equalized 100 Twin MG DPS in STANDARDIZED mode (reduced from 240 for longer tactical fights)
        for (stats in listOf(scout, heavy, stealth, ultimate)) {
            val twinDps = (2f * stats.mgDamage) / stats.mgFireRate
            assertEquals("Twin MG DPS must equalize to 100", 100f, twinDps, 0.05f)
        }

        // Exact equalized STANDARDIZED durability pool (300 HULL / 150 ARM / 150 SHD = 600)
        assertEquals(300.00f, scout.maxHealth, 0.05f)
        assertEquals(150.00f, scout.maxArmor, 0.05f)
        assertEquals(150.00f, scout.maxShield, 0.05f)
        assertEquals(40.60f, scout.flightSpeed, 0.05f)
        assertEquals(5.00f, scout.mgDamage, 0.05f)
        assertEquals(16.00f, scout.rocketDamage, 0.05f)
        assertEquals(18.00f, scout.missileDamage, 0.05f)

        assertEquals(300.00f, heavy.maxHealth, 0.05f)
        assertEquals(150.00f, heavy.maxArmor, 0.05f)
        assertEquals(150.00f, heavy.maxShield, 0.05f)
        assertEquals(26.68f, heavy.flightSpeed, 0.05f)
        assertEquals(4.50f, heavy.mgDamage, 0.05f)
        assertEquals(24, heavy.maxRocketAmmo)
        assertEquals(12, heavy.maxMissileAmmo)

        // Verify DuelEngine equalizes SHD/ARM/HULL between mismatched classes in HANGAR_SCALED mode too
        val mixedEngine = DuelEngine(
            config = DuelConfig(statBalanceMode = DuelStatBalanceMode.HANGAR_SCALED),
            player1Loadout = DuelPilotLoadout("P1", "YOU", HelicopterClass.SCOUT),
            player2Loadout = DuelPilotLoadout("P2", "AI", HelicopterClass.ULTIMATE_WAR)
        )
        assertEquals(mixedEngine.player1.maxHealth, mixedEngine.player2.maxHealth, 0.001f)
        assertEquals(mixedEngine.player1.maxArmor, mixedEngine.player2.maxArmor, 0.001f)
        assertEquals(mixedEngine.player1.maxShield, mixedEngine.player2.maxShield, 0.001f)
        assertEquals(325f, mixedEngine.player1.maxHealth, 0.01f)
        assertEquals(136f, mixedEngine.player1.maxArmor, 0.01f)
        assertEquals(168f, mixedEngine.player1.maxShield, 0.01f)

        // Verify HANGAR_SCALED applies symmetric duel survivability increase & weapon damage reduction
        val hangarStats = DuelStatCalculator.computeStats(
            heloClass = HelicopterClass.ULTIMATE_WAR,
            upgrades = bridged.upgrades,
            balanceMode = DuelStatBalanceMode.HANGAR_SCALED
        )
        assertEquals(
            bridged.upgrades.calculateEffectiveHealth(HelicopterClass.ULTIMATE_WAR.baseHealth) * DuelStatCalculator.HANGAR_HEALTH_DUEL_SCALE,
            hangarStats.maxHealth,
            0.01f
        )
        assertEquals(
            bridged.upgrades.calculateEffectiveArmor(HelicopterClass.ULTIMATE_WAR.baseArmor) * DuelStatCalculator.HANGAR_ARMOR_DUEL_SCALE,
            hangarStats.maxArmor,
            0.01f
        )
        assertEquals(
            bridged.upgrades.calculateEffectiveShield(HelicopterClass.ULTIMATE_WAR.baseShield) * DuelStatCalculator.HANGAR_SHIELD_DUEL_SCALE,
            hangarStats.maxShield,
            0.01f
        )
        assertEquals(6f + bridged.upgrades.defenseLevel * 2f, hangarStats.shieldRechargeRate, 0.01f)
        assertEquals(bridged.upgrades.calculateEffectiveSpeed(HelicopterClass.ULTIMATE_WAR.baseSpeed), hangarStats.flightSpeed, 0.01f)
        assertEquals(
            bridged.upgrades.calculateEffectiveMgDamage(HelicopterClass.ULTIMATE_WAR.baseMgDamage) * DuelStatCalculator.HANGAR_MG_DUEL_SCALE,
            hangarStats.mgDamage,
            0.01f
        )
        assertEquals(
            bridged.upgrades.calculateEffectiveMissileDamage(HelicopterClass.ULTIMATE_WAR.baseMissileDamage) * DuelStatCalculator.HANGAR_MISSILE_DUEL_SCALE,
            hangarStats.missileDamage,
            0.01f
        )
        assertEquals(bridged.upgrades.calculateEffectiveRocketAmmo(HelicopterClass.ULTIMATE_WAR.baseRocketCapacity), hangarStats.maxRocketAmmo)
        assertEquals(HelicopterClass.ULTIMATE_WAR.baseMissileCapacity + (bridged.upgrades.weaponLevel - 1) / 2, hangarStats.maxMissileAmmo)
    }

    @Test
    fun `verify exact POWER_BRACKET reference ratings across all classes Lv1 and Lv5`() {
        val lv1 = HelicopterUpgrades(1, 1, 1, 1, 1)
        val lv5 = HelicopterUpgrades(5, 5, 5, 5, 5)

        val scoutLv1 = DuelStatCalculator.computeStats(HelicopterClass.SCOUT, lv1, DuelStatBalanceMode.POWER_BRACKET)
        val scoutLv5 = DuelStatCalculator.computeStats(HelicopterClass.SCOUT, lv5, DuelStatBalanceMode.POWER_BRACKET)
        val stealthLv1 = DuelStatCalculator.computeStats(HelicopterClass.STEALTH, lv1, DuelStatBalanceMode.POWER_BRACKET)
        val stealthLv5 = DuelStatCalculator.computeStats(HelicopterClass.STEALTH, lv5, DuelStatBalanceMode.POWER_BRACKET)
        val heavyLv1 = DuelStatCalculator.computeStats(HelicopterClass.HEAVY_GUNSHIP, lv1, DuelStatBalanceMode.POWER_BRACKET)
        val heavyLv5 = DuelStatCalculator.computeStats(HelicopterClass.HEAVY_GUNSHIP, lv5, DuelStatBalanceMode.POWER_BRACKET)
        val ultimateLv1 = DuelStatCalculator.computeStats(HelicopterClass.ULTIMATE_WAR, lv1, DuelStatBalanceMode.POWER_BRACKET)
        val ultimateLv5 = DuelStatCalculator.computeStats(HelicopterClass.ULTIMATE_WAR, lv5, DuelStatBalanceMode.POWER_BRACKET)

        assertEquals(610, scoutLv1.powerRating)
        assertEquals(902, scoutLv5.powerRating)
        assertEquals(722, stealthLv1.powerRating)
        assertEquals(1069, stealthLv5.powerRating)
        assertEquals(965, heavyLv1.powerRating)
        assertEquals(1445, heavyLv5.powerRating)
        assertEquals(1039, ultimateLv1.powerRating)
        assertEquals(1547, ultimateLv5.powerRating)

        // Bracket classifications
        assertEquals(DuelPowerBracket.BRACKET_1, DuelPowerBracket.fromPowerRating(scoutLv1.powerRating))
        assertEquals(DuelPowerBracket.BRACKET_1, DuelPowerBracket.fromPowerRating(stealthLv1.powerRating))
        assertEquals(DuelPowerBracket.BRACKET_2, DuelPowerBracket.fromPowerRating(scoutLv5.powerRating))
        assertEquals(DuelPowerBracket.BRACKET_2, DuelPowerBracket.fromPowerRating(heavyLv1.powerRating))
        assertEquals(DuelPowerBracket.BRACKET_3, DuelPowerBracket.fromPowerRating(stealthLv5.powerRating))
        assertEquals(DuelPowerBracket.BRACKET_3, DuelPowerBracket.fromPowerRating(ultimateLv1.powerRating))
        assertEquals(DuelPowerBracket.BRACKET_4, DuelPowerBracket.fromPowerRating(heavyLv5.powerRating))
        assertEquals(DuelPowerBracket.BRACKET_4, DuelPowerBracket.fromPowerRating(ultimateLv5.powerRating))
    }

    @Test
    fun `verify opposing firing directions and strict projectile owner immunity`() {
        val engine = DuelEngine(
            config = DuelConfig(countdownSec = 0f),
            player1Loadout = DuelPilotLoadout("uid_alpha", "ALPHA", HelicopterClass.SCOUT),
            player2Loadout = DuelPilotLoadout("uid_bravo", "BRAVO", HelicopterClass.STEALTH)
        )

        engine.stepFixed(
            p1Input = DuelInputState(isFiringMg = true),
            p2Input = DuelInputState(isFiringMg = true)
        )

        val p1Bullets = engine.projectiles.filter { it.ownerId == "uid_alpha" }
        val p2Bullets = engine.projectiles.filter { it.ownerId == "uid_bravo" }
        assertEquals(2, p1Bullets.size)
        assertEquals(2, p2Bullets.size)
        assertTrue("PLAYER_1 projectiles travel +Y", p1Bullets.all { it.velocity.y > 0f })
        assertTrue("PLAYER_2 projectiles travel -Y", p2Bullets.all { it.velocity.y < 0f })

        // Verify a pilot is never hit by their own projectile even at exact position overlap
        val p1PreShield = engine.player1.shield
        val p1PreArmor = engine.player1.armor
        val p1PreHealth = engine.player1.health
        engine.projectiles.clear()
        engine.projectiles.add(
            com.example.game.duel.model.DuelProjectile(
                id = "self_bullet",
                ownerId = "uid_alpha",
                kind = DuelProjectileKind.AUTOCANNON,
                pos = engine.player1.pos.copy(),
                velocity = Vector3D(0f, 75f, 0f),
                damage = 50f,
                life = 1.0f
            )
        )
        engine.stepFixed(DuelInputState(), DuelInputState())
        assertEquals(p1PreShield, engine.player1.shield, 0.001f)
        assertEquals(p1PreArmor, engine.player1.armor, 0.001f)
        assertEquals(p1PreHealth, engine.player1.health, 0.001f)
    }

    @Test
    fun `verify sequential shield armor health damage with zero bleed through`() {
        val engine = DuelEngine(
            config = DuelConfig(
                countdownSec = 0f,
                statBalanceMode = DuelStatBalanceMode.HANGAR_SCALED
            ),
            player1Loadout = DuelPilotLoadout("P1", "P1", HelicopterClass.SCOUT),
            player2Loadout = DuelPilotLoadout("P2", "P2", HelicopterClass.SCOUT)
        )

        // Scout Lv1 in HANGAR_SCALED: Health=187.5 (75*2.5), Armor=56 (35*1.6), Shield=56 (40*1.4)
        val target = engine.player2
        assertEquals(56f, target.shield, 0.001f)
        assertEquals(56f, target.armor, 0.001f)
        assertEquals(187.5f, target.health, 0.001f)
        assertEquals(1.0f, target.effectiveDurabilityRatio(), 0.0001f)

        // Hit 1: 30 damage -> purely shield (no armor/health bleed-through)
        val b1 = target.applySequentialDamage(30f)
        assertEquals(30f, b1.shieldAbsorbed, 0.001f)
        assertEquals(0f, b1.armorAbsorbed, 0.001f)
        assertEquals(0f, b1.healthDamage, 0.001f)
        assertEquals(26f, target.shield, 0.001f)
        assertEquals(56f, target.armor, 0.001f)
        assertEquals(187.5f, target.health, 0.001f)

        // Hit 2: 50 damage -> remaining 26 shield + 24 armor, 0 health
        val b2 = target.applySequentialDamage(50f)
        assertEquals(26f, b2.shieldAbsorbed, 0.001f)
        assertEquals(24f, b2.armorAbsorbed, 0.001f)
        assertEquals(0f, b2.healthDamage, 0.001f)
        assertEquals(0f, target.shield, 0.001f)
        assertEquals(32f, target.armor, 0.001f)
        assertEquals(187.5f, target.health, 0.001f)

        // Hit 3: 62 damage -> remaining 32 armor + 30 health
        val b3 = target.applySequentialDamage(62f)
        assertEquals(0f, b3.shieldAbsorbed, 0.001f)
        assertEquals(32f, b3.armorAbsorbed, 0.001f)
        assertEquals(30f, b3.healthDamage, 0.001f)
        assertEquals(0f, target.armor, 0.001f)
        assertEquals(157.5f, target.health, 0.001f)
        assertTrue(target.isAlive)
        assertEquals(157.5f / 299.5f, target.effectiveDurabilityRatio(), 0.0001f)

        // Overkill clamped >= 0 and sets isAlive = false
        val b4 = target.applySequentialDamage(300f)
        assertEquals(157.5f, b4.healthDamage, 0.001f)
        assertEquals(0f, target.health, 0.001f)
        assertFalse(target.isAlive)
        assertEquals(0f, target.effectiveDurabilityRatio(), 0.0001f)
    }

    @Test
    fun `verify weapon cooldowns ammo depletion and recharge`() {
        val engine = DuelEngine(
            config = DuelConfig(countdownSec = 0f, statBalanceMode = DuelStatBalanceMode.STANDARDIZED)
        )
        val initialRockets = engine.player1.rocketAmmo // 12
        val initialMissiles = engine.player1.missileAmmo // 6

        // Fire 4-rocket salvo -> consumes 4, enters 2.6s cooldown
        engine.stepFixed(p1Input = DuelInputState(fireRockets = true))
        assertEquals(initialRockets - 4, engine.player1.rocketAmmo)
        assertEquals(4, engine.projectiles.count { it.kind == DuelProjectileKind.MRL_ROCKET })
        assertTrue(engine.player1.rocketCooldown > 2.5f)

        // Immediate second press blocked by cooldown
        engine.stepFixed(p1Input = DuelInputState(fireRockets = true))
        assertEquals(initialRockets - 4, engine.player1.rocketAmmo)

        // Fire single guided missile -> consumes 1, enters 3.6s cooldown
        engine.stepFixed(p1Input = DuelInputState(fireMissile = true))
        assertEquals(initialMissiles - 1, engine.player1.missileAmmo)
        assertEquals(1, engine.projectiles.count { it.kind == DuelProjectileKind.GUIDED_MISSILE })
        assertTrue(engine.player1.missileCooldown > 3.5f)

        // Immediate second missile press blocked by cooldown
        engine.stepFixed(p1Input = DuelInputState(fireMissile = true))
        assertEquals(initialMissiles - 1, engine.player1.missileAmmo)

        // Advance 3.6 seconds -> cooldown clears and rocket/missile ammo recharges
        repeat(216) {
            engine.stepFixed(DuelInputState(), DuelInputState())
        }
        assertEquals(0f, engine.player1.rocketCooldown, 0.001f)
        assertEquals(0f, engine.player1.missileCooldown, 0.001f)
        assertTrue("Rockets recharge over time", engine.player1.rocketAmmo > initialRockets - 4)
        assertTrue("Missiles recharge over time", engine.player1.missileAmmo > initialMissiles - 1)
    }

    @Test
    fun `verify target lock homing missile tracking and flare interception`() {
        // Place Stealth (radarRange = 80f, lockSpeed = 4.5f/s) facing Scout at 60u separation
        val engine = DuelEngine(
            config = DuelConfig(countdownSec = 0f, startingDistance = 60f, statBalanceMode = DuelStatBalanceMode.STANDARDIZED),
            player1Loadout = DuelPilotLoadout("P1", "P1", HelicopterClass.STEALTH),
            player2Loadout = DuelPilotLoadout("P2", "P2", HelicopterClass.SCOUT)
        )
        // Offset P2 laterally so forward cone still hits (dot ~ 60/62 > 0.25) and homing lateral curve is measurable
        engine.player2.pos.x = 14f

        // Advance 0.3s -> Stealth achieves full target lock
        repeat(18) {
            engine.stepFixed(DuelInputState(), DuelInputState())
        }
        assertEquals("P2", engine.player1.lockedTargetId)
        assertEquals(1.0f, engine.player1.lockProgress, 0.01f)

        // Launch single guided missile and verify homing bends velocity toward +X (P2 is at x = 14)
        engine.stepFixed(p1Input = DuelInputState(fireMissile = true))
        val missiles = engine.projectiles.filter { it.kind == DuelProjectileKind.GUIDED_MISSILE }
        assertEquals(1, missiles.size)
        assertTrue(missiles.all { it.targetId == "P2" })

        repeat(20) {
            engine.stepFixed(DuelInputState(), DuelInputState())
        }
        val activeMissiles = engine.projectiles.filter { it.kind == DuelProjectileKind.GUIDED_MISSILE }
        assertEquals(1, activeMissiles.size)
        assertTrue("Homing missile curves right toward x=+14", activeMissiles.all { it.velocity.x > 3f })

        // Move missiles into flare radius and trigger P2 countermeasure flares -> intercepted + cooldown active
        activeMissiles.forEach { m ->
            m.pos = engine.player2.pos.copy(y = engine.player2.pos.y - 12f)
        }
        engine.stepFixed(p2Input = DuelInputState(activateFlare = true))
        assertTrue("P2 flare active", engine.player2.flareActiveTimer > 0f)
        assertTrue("P2 flare goes on 8s cooldown", engine.player2.flareCooldown > 7.9f)
        assertEquals(
            "All incoming missiles inside flare radius must be intercepted",
            0,
            engine.projectiles.count { it.kind == DuelProjectileKind.GUIDED_MISSILE && it.ownerId == "P1" }
        )
        assertNull("Flare breaks opponent target lock", engine.player1.lockedTargetId)
    }

    @Test
    fun `verify shield regeneration rates in standardized and hangar scaled modes`() {
        val stdEngine = DuelEngine(
            config = DuelConfig(countdownSec = 0f, statBalanceMode = DuelStatBalanceMode.STANDARDIZED)
        )
        stdEngine.player1.shield = 0f
        repeat(60) { stdEngine.stepFixed() }
        // STANDARDIZED regen = 12/s for 1.0s = 12f
        assertEquals(12.0f, stdEngine.player1.shield, 0.15f)

        val hangarEngine = DuelEngine(
            config = DuelConfig(countdownSec = 0f, statBalanceMode = DuelStatBalanceMode.HANGAR_SCALED),
            player1Loadout = DuelPilotLoadout(
                pilotId = "P1",
                callsign = "P1",
                heloClass = HelicopterClass.SCOUT,
                upgrades = HelicopterUpgrades(defenseLevel = 5)
            )
        )
        hangarEngine.player1.shield = 0f
        repeat(60) { hangarEngine.stepFixed() }
        // HANGAR_SCALED regen = 6 + 5*2 = 16/s for 1.0s = 16f
        assertEquals(16.0f, hangarEngine.player1.shield, 0.15f)
    }

    @Test
    fun `verify knockout victory simultaneous draw and timeout tiebreakers`() {
        // 1. P2 destroyed -> P1 Victory
        val koEngine = DuelEngine(config = DuelConfig(countdownSec = 0f))
        koEngine.player2.shield = 0f
        koEngine.player2.armor = 0f
        koEngine.player2.health = 5f
        koEngine.projectiles.add(
            com.example.game.duel.model.DuelProjectile(
                id = "lethal_p1",
                ownerId = koEngine.player1.pilotId,
                kind = DuelProjectileKind.AUTOCANNON,
                pos = koEngine.player2.pos.copy(),
                velocity = Vector3D(0f, 75f, 0f),
                damage = 12f,
                life = 1f
            )
        )
        koEngine.stepFixed()
        assertEquals(DuelMatchStatus.FINISHED, koEngine.status)
        assertEquals(
            DuelOutcome.Victory(koEngine.player1.pilotId, koEngine.player2.pilotId, DuelWinReason.OPPONENT_DESTROYED),
            koEngine.outcome
        )

        // 2. Simultaneous KO in the same fixed tick -> DRAW
        val simKoEngine = DuelEngine(config = DuelConfig(countdownSec = 0f))
        simKoEngine.player1.shield = 0f
        simKoEngine.player1.armor = 0f
        simKoEngine.player1.health = 5f
        simKoEngine.player2.shield = 0f
        simKoEngine.player2.armor = 0f
        simKoEngine.player2.health = 5f
        simKoEngine.projectiles.add(
            com.example.game.duel.model.DuelProjectile(
                id = "kill_p2",
                ownerId = simKoEngine.player1.pilotId,
                kind = DuelProjectileKind.AUTOCANNON,
                pos = simKoEngine.player2.pos.copy(),
                velocity = Vector3D(0f, 75f, 0f),
                damage = 20f,
                life = 1f
            )
        )
        simKoEngine.projectiles.add(
            com.example.game.duel.model.DuelProjectile(
                id = "kill_p1",
                ownerId = simKoEngine.player2.pilotId,
                kind = DuelProjectileKind.AUTOCANNON,
                pos = simKoEngine.player1.pos.copy(),
                velocity = Vector3D(0f, -75f, 0f),
                damage = 20f,
                life = 1f
            )
        )
        simKoEngine.stepFixed()
        assertEquals(DuelMatchStatus.FINISHED, simKoEngine.status)
        assertEquals(DuelOutcome.Draw(DuelWinReason.TIE_DRAW), simKoEngine.outcome)

        // 3. Timer expiration -> Higher effective durability ratio wins
        val timerWinEngine = DuelEngine(
            config = DuelConfig(countdownSec = 0f, matchDurationSec = 1f)
        )
        timerWinEngine.player1.applySequentialDamage(80f) // lower HP ratio than P2
        repeat(60) { timerWinEngine.stepFixed() }
        assertEquals(DuelMatchStatus.FINISHED, timerWinEngine.status)
        assertEquals(
            DuelOutcome.Victory(
                timerWinEngine.player2.pilotId,
                timerWinEngine.player1.pilotId,
                DuelWinReason.TIME_EXPIRED_HIGHER_HP
            ),
            timerWinEngine.outcome
        )

        // 4. Timer expiration with equal durability -> DRAW
        val timerDrawEngine = DuelEngine(
            config = DuelConfig(countdownSec = 0f, matchDurationSec = 1f)
        )
        repeat(60) { timerDrawEngine.stepFixed() }
        assertEquals(DuelMatchStatus.FINISHED, timerDrawEngine.status)
        assertEquals(DuelOutcome.Draw(DuelWinReason.TIE_DRAW), timerDrawEngine.outcome)
    }

    @Test
    fun `verify deterministic simulation and reset match cleanliness`() {
        val cfg = DuelConfig(
            countdownSec = 1f,
            matchDurationSec = 60f,
            empire = EmpireType.ALIEN,
            seed = 98765L
        )
        val p1Loadout = DuelPilotLoadout("P1", "VIPER", HelicopterClass.SCOUT, HelicopterSkin.ARCTIC_WHITE)
        val p2Loadout = DuelPilotLoadout("P2", "REAPER", HelicopterClass.HEAVY_GUNSHIP, HelicopterSkin.BLOOD_DRAGON)

        val engineA = DuelEngine(cfg, p1Loadout, p2Loadout)
        val engineB = DuelEngine(cfg, p1Loadout, p2Loadout)

        val p1Moves = listOf(
            DuelInputState(moveX = 0.6f, moveY = 0.8f, isFiringMg = true),
            DuelInputState(moveX = -0.4f, moveY = 0.5f, isFiringMg = true, fireRockets = true),
            DuelInputState(moveX = 0.2f, moveY = -0.3f, fireMissile = true)
        )
        val p2Moves = listOf(
            DuelInputState(moveX = -0.5f, moveY = -0.7f, isFiringMg = true),
            DuelInputState(moveX = 0.7f, moveY = -0.4f, isFiringMg = true, fireRockets = true),
            DuelInputState(moveX = -0.3f, moveY = 0.2f, activateFlare = true)
        )

        repeat(240) { step ->
            val i1 = p1Moves[step % p1Moves.size]
            val i2 = p2Moves[step % p2Moves.size]
            engineA.update(1f / 60f, i1, i2)
            engineB.update(1f / 60f, i1, i2)
        }

        val snapA = engineA.state.value
        val snapB = engineB.state.value
        assertEquals(snapA.fixedStepCount, snapB.fixedStepCount)
        assertEquals(snapA.player1.pos.x, snapB.player1.pos.x, 0.0001f)
        assertEquals(snapA.player1.pos.y, snapB.player1.pos.y, 0.0001f)
        assertEquals(snapA.player2.health, snapB.player2.health, 0.0001f)
        assertEquals(snapA.player1.shield, snapB.player1.shield, 0.0001f)
        assertEquals(snapA.projectiles.size, snapB.projectiles.size)

        // Reset restores initial clean state cleanly
        engineA.resetMatch()
        val resetSnap = engineA.state.value
        assertEquals(DuelMatchStatus.COUNTDOWN, resetSnap.status)
        assertEquals(1f, resetSnap.countdownRemainingSec, 0.001f)
        assertEquals(60f, resetSnap.matchTimeRemainingSec, 0.001f)
        assertEquals(0, resetSnap.projectiles.size)
        assertEquals(0L, resetSnap.fixedStepCount)
        assertEquals(DuelOutcome.None, resetSnap.outcome)
        assertEquals(-54f, resetSnap.player1.pos.y, 0.001f)
        assertEquals(54f, resetSnap.player2.pos.y, 0.001f)
        assertTrue(abs(resetSnap.player1.health - resetSnap.player1.maxHealth) < 0.001f)
        assertNotNull(resetSnap.player2)
    }

    @Test
    fun `verify single missile alternates wing pylons works with 1 ammo and never auto fires second missile`() {
        val engine = DuelEngine(
            config = DuelConfig(countdownSec = 0f, statBalanceMode = DuelStatBalanceMode.STANDARDIZED)
        )
        val initialP1Ammo = engine.player1.missileAmmo
        val initialP2Ammo = engine.player2.missileAmmo

        // Launch 1: P1 left pylon (-X), P2 left pylon (+X since facing -Y)
        engine.stepFixed(
            p1Input = DuelInputState(fireMissile = true),
            p2Input = DuelInputState(fireMissile = true)
        )
        assertEquals(initialP1Ammo - 1, engine.player1.missileAmmo)
        assertEquals(initialP2Ammo - 1, engine.player2.missileAmmo)

        val firstP1Missile = engine.projectiles.single { it.ownerId == engine.player1.pilotId && it.kind == DuelProjectileKind.GUIDED_MISSILE }
        val firstP2Missile = engine.projectiles.single { it.ownerId == engine.player2.pilotId && it.kind == DuelProjectileKind.GUIDED_MISSILE }
        assertTrue("P1 first missile launches from left wing", firstP1Missile.pos.x < engine.player1.pos.x - 2f)
        assertTrue("P2 first missile launches from its left wing", firstP2Missile.pos.x > engine.player2.pos.x + 2f)

        // Idle frames must never auto-launch a second missile
        repeat(216) {
            engine.stepFixed(DuelInputState(), DuelInputState())
        }
        assertEquals(
            "No automatic second missile may spawn without another press",
            0,
            engine.projectiles.count { it.kind == DuelProjectileKind.GUIDED_MISSILE && it.id !in setOf(firstP1Missile.id, firstP2Missile.id) }
        )

        // Launch 2: alternates to opposite wing pylons
        engine.projectiles.clear()
        engine.stepFixed(
            p1Input = DuelInputState(fireMissile = true),
            p2Input = DuelInputState(fireMissile = true)
        )
        val secondP1Missile = engine.projectiles.single { it.ownerId == engine.player1.pilotId && it.kind == DuelProjectileKind.GUIDED_MISSILE }
        val secondP2Missile = engine.projectiles.single { it.ownerId == engine.player2.pilotId && it.kind == DuelProjectileKind.GUIDED_MISSILE }
        assertTrue("P1 second missile alternates to right wing", secondP1Missile.pos.x > engine.player1.pos.x + 2f)
        assertTrue("P2 second missile alternates to its right wing", secondP2Missile.pos.x < engine.player2.pos.x - 2f)

        // Verify launching works cleanly with exactly 1 missile remaining and blocks when 0
        repeat(220) { engine.stepFixed() }
        engine.projectiles.clear()
        engine.player1.missileAmmo = 1
        engine.stepFixed(p1Input = DuelInputState(fireMissile = true))
        assertEquals(0, engine.player1.missileAmmo)
        assertEquals(1, engine.projectiles.count { it.ownerId == engine.player1.pilotId && it.kind == DuelProjectileKind.GUIDED_MISSILE })

        repeat(220) { engine.stepFixed() }
        engine.projectiles.clear()
        engine.player1.missileAmmo = 0
        engine.stepFixed(p1Input = DuelInputState(fireMissile = true))
        assertEquals(0, engine.projectiles.count { it.ownerId == engine.player1.pilotId && it.kind == DuelProjectileKind.GUIDED_MISSILE })
    }

    @Test
    fun `verify autocannon manual tap latch hold continuity release stop and clear guarantees`() {
        val engine = DuelEngine(config = DuelConfig(countdownSec = 0f))

        // Idle produces zero autocannon shots
        repeat(30) { engine.stepFixed(DuelInputState(), DuelInputState()) }
        assertTrue("Idle helicopter must never fire autocannon", engine.projectiles.isEmpty())

        // Single tap queued on 1 frame fires 1 twin burst and stops immediately afterward
        engine.stepFixed(p1Input = DuelInputState(fireMgTap = true))
        assertEquals(2, engine.projectiles.count { it.kind == DuelProjectileKind.AUTOCANNON })
        engine.projectiles.clear()
        repeat(20) { engine.stepFixed(DuelInputState(), DuelInputState()) }
        assertEquals("Releasing tap must stop firing immediately", 0, engine.projectiles.size)

        // Holding FIRE continuously fires per mgFireRate and stops immediately when released
        repeat(15) {
            engine.stepFixed(p1Input = DuelInputState(isFiringMg = true))
        }
        val burstCount = engine.projectiles.count { it.kind == DuelProjectileKind.AUTOCANNON }
        assertTrue("Held fire should emit multiple autocannon bursts (found $burstCount)", burstCount >= 4)

        engine.projectiles.clear()
        repeat(20) {
            engine.stepFixed(p1Input = DuelInputState(isFiringMg = false))
        }
        assertEquals("Releasing hold must stop immediately", 0, engine.projectiles.size)

        // Substep safety: laggy 3-substep update with only fireMgTap fires once (not 3x)
        engine.resetMatch()
        engine.player1.mgCooldown = 0f
        engine.update(0.05f, p1Input = DuelInputState(fireMgTap = true))
        assertEquals(2, engine.projectiles.count { it.kind == DuelProjectileKind.AUTOCANNON })

        // Test DuelManualFireInputLatch for fast tap between 120Hz frames + clear on pause/countdown/end
        val latch = DuelManualFireInputLatch()
        latch.onMgTap(controlsEnabled = true)
        latch.onMgHoldChanged(true, controlsEnabled = true)
        latch.onMgHoldChanged(false, controlsEnabled = true) // Finger lifted before frame tick!

        val frameInput120HzNoStep = latch.peekInput(DuelMatchStatus.ACTIVE, isPaused = false)
        assertTrue("Tap latch must survive quick release before next frame", frameInput120HzNoStep.fireMgTap)
        assertFalse(frameInput120HzNoStep.isFiringMg)
        latch.markSimulationStepped(stepsExecuted = false) // 120Hz intermediate frame with 0 substeps

        val nextTickInput = latch.peekInput(DuelMatchStatus.ACTIVE, isPaused = false)
        assertTrue("Tap latch stays intact until simulation steps", nextTickInput.fireMgTap)
        latch.markSimulationStepped(stepsExecuted = true)

        val postStepInput = latch.peekInput(DuelMatchStatus.ACTIVE, isPaused = false)
        assertFalse("Tap latch clears once consumed by simulation step", postStepInput.fireMgTap)
        assertFalse(postStepInput.isFiringMg)

        // Pause / Countdown / Finished clear both hold and queued tap immediately
        latch.onMgHoldChanged(true, controlsEnabled = true)
        latch.onMgTap(controlsEnabled = true)
        val pausedInput = latch.peekInput(DuelMatchStatus.ACTIVE, isPaused = true)
        assertFalse(pausedInput.isFiringMg)
        assertFalse(pausedInput.fireMgTap)
        assertFalse(latch.isHoldingMg)
        assertFalse(latch.tapMgQueued)

        latch.onMgHoldChanged(true, controlsEnabled = true)
        latch.onMgTap(controlsEnabled = true)
        val countdownInput = latch.peekInput(DuelMatchStatus.COUNTDOWN, isPaused = false)
        assertFalse(countdownInput.isFiringMg)
        assertFalse(countdownInput.fireMgTap)

        latch.onMgHoldChanged(true, controlsEnabled = true)
        latch.onMgTap(controlsEnabled = true)
        val finishedInput = latch.peekInput(DuelMatchStatus.FINISHED, isPaused = false)
        assertFalse(finishedInput.isFiringMg)
        assertFalse(finishedInput.fireMgTap)
    }

    @Test
    fun `verify class specific duel movement tuning preserves speed hierarchy responsiveness and symmetry`() {
        val config = DuelConfig(countdownSec = 0f, statBalanceMode = DuelStatBalanceMode.STANDARDIZED)

        fun simulateClassTravel(heloClass: HelicopterClass, steps: Int): Pair<Float, Float> {
            val engine = DuelEngine(
                config = config,
                player1Loadout = DuelPilotLoadout("P1", "P1", heloClass),
                player2Loadout = DuelPilotLoadout("P2", "P2", heloClass)
            )
            val startX = engine.player1.pos.x
            repeat(steps) {
                engine.stepFixed(
                    p1Input = DuelInputState(moveX = 1f, moveY = 0f),
                    p2Input = DuelInputState(moveX = -1f, moveY = 0f)
                )
            }
            // Verify P1 and P2 of the same class move symmetrically
            assertEquals(
                "Human and AI pilots of $heloClass must have identical lateral acceleration symmetry",
                abs(engine.player1.pos.x - startX),
                abs(engine.player2.pos.x - startX),
                0.001f
            )
            return engine.player1.pos.x to abs(engine.player1.velocity.x)
        }

        val (scoutDisp, scoutVel) = simulateClassTravel(HelicopterClass.SCOUT, 90)
        val (ultimateDisp, ultimateVel) = simulateClassTravel(HelicopterClass.ULTIMATE_WAR, 90)
        val (stealthDisp, stealthVel) = simulateClassTravel(HelicopterClass.STEALTH, 90)
        val (heavyDisp, heavyVel) = simulateClassTravel(HelicopterClass.HEAVY_GUNSHIP, 90)

        assertTrue(
            "Cruise speed hierarchy must preserve SCOUT > ULTIMATE_WAR > STEALTH > HEAVY_GUNSHIP ($scoutVel, $ultimateVel, $stealthVel, $heavyVel)",
            scoutVel > ultimateVel && ultimateVel > stealthVel && stealthVel > heavyVel
        )
        assertTrue(
            "Scout covers more distance than Heavy Gunship ($scoutDisp vs $heavyDisp)",
            scoutDisp > heavyDisp + 15f
        )

        // Verify responsive reversal is smooth (Scout reverses faster than Heavy Gunship without overshoot jumps)
        val revEngine = DuelEngine(
            config = config,
            player1Loadout = DuelPilotLoadout("P1", "SCOUT", HelicopterClass.SCOUT),
            player2Loadout = DuelPilotLoadout("P2", "HEAVY", HelicopterClass.HEAVY_GUNSHIP)
        )
        repeat(45) {
            revEngine.stepFixed(
                p1Input = DuelInputState(moveX = 1f),
                p2Input = DuelInputState(moveX = 1f)
            )
        }
        val scoutPreVel = revEngine.player1.velocity.x
        val heavyPreVel = revEngine.player2.velocity.x
        assertTrue(scoutPreVel > heavyPreVel)

        repeat(15) {
            revEngine.stepFixed(
                p1Input = DuelInputState(moveX = -1f),
                p2Input = DuelInputState(moveX = -1f)
            )
        }
        assertTrue(
            "Scout reverses direction faster than Heavy Gunship (scoutVx=${revEngine.player1.velocity.x}, heavyVx=${revEngine.player2.velocity.x})",
            revEngine.player1.velocity.x < revEngine.player2.velocity.x
        )

        // Smooth deceleration without abrupt stop on single idle frame
        revEngine.stepFixed(DuelInputState(), DuelInputState())
        assertTrue(revEngine.player1.velocity.length() > 0f)
        repeat(90) { revEngine.stepFixed(DuelInputState(), DuelInputState()) }
        assertEquals(0f, revEngine.player1.velocity.x, 0.01f)
        assertEquals(0f, revEngine.player2.velocity.x, 0.01f)
    }

    @Test
    fun `verify default 5 second countdown lock and strict one life no respawn`() {
        val engine = DuelEngine() // Uses default DuelConfig() -> must be 5.0s countdown
        assertEquals(5.0f, engine.config.countdownSec, 0.001f)
        assertEquals(DuelMatchStatus.COUNTDOWN, engine.status)
        assertEquals(5.0f, engine.countdownRemainingSec, 0.001f)

        val p1Start = engine.player1.pos.copy()
        val p2Start = engine.player2.pos.copy()

        repeat(299) {
            engine.stepFixed(
                p1Input = DuelInputState(moveX = 1f, moveY = 1f, isFiringMg = true, fireRockets = true, fireMissile = true),
                p2Input = DuelInputState(moveX = -1f, moveY = -1f, isFiringMg = true)
            )
            assertEquals(DuelMatchStatus.COUNTDOWN, engine.status)
            assertEquals(DuelConfig.DEFAULT_MATCH_DURATION_SEC, engine.matchTimeRemainingSec, 0.001f)
            assertTrue(engine.projectiles.isEmpty())
            assertEquals(p1Start.x, engine.player1.pos.x, 0.001f)
            assertEquals(p2Start.x, engine.player2.pos.x, 0.001f)
        }

        // 300th fixed tick completes 5.0s -> transitions to ACTIVE
        engine.stepFixed()
        assertEquals(DuelMatchStatus.ACTIVE, engine.status)
        assertEquals(0f, engine.countdownRemainingSec, 0.001f)

        // Defeat P2 cleanly -> FINISHED, isAlive == false, and no respawn occurs on subsequent ticks
        engine.player2.shield = 0f
        engine.player2.armor = 0f
        engine.player2.health = 10f
        engine.player2.applySequentialDamage(25f)
        engine.stepFixed()
        assertFalse(engine.player2.isAlive)
        assertEquals(DuelMatchStatus.FINISHED, engine.status)
        assertEquals(
            DuelOutcome.Victory(engine.player1.pilotId, engine.player2.pilotId, DuelWinReason.OPPONENT_DESTROYED),
            engine.outcome
        )
        val finishedStepCount = engine.fixedStepCount
        repeat(60) {
            engine.update(1f / 60f, DuelInputState(isFiringMg = true), DuelInputState(isFiringMg = true))
        }
        assertFalse("Eliminated pilot must never respawn", engine.player2.isAlive)
        assertEquals(DuelMatchStatus.FINISHED, engine.status)
        assertEquals("Simulation stays halted after KO", finishedStepCount, engine.fixedStepCount)
    }

    @Test
    fun `verify symmetrical duel survivability produces longer yet winnable combat`() {
        for (mode in listOf(DuelStatBalanceMode.STANDARDIZED, DuelStatBalanceMode.HANGAR_SCALED)) {
            val engine = DuelEngine(
                config = DuelConfig(countdownSec = 0f, startingDistance = 40f, statBalanceMode = mode),
                player1Loadout = DuelPilotLoadout("P1", "PLAYER", HelicopterClass.SCOUT),
                player2Loadout = DuelPilotLoadout("P2", "AI", HelicopterClass.SCOUT)
            )
            // Symmetric stats on both sides
            assertEquals(engine.player1.maxHealth, engine.player2.maxHealth, 0.001f)
            assertEquals(engine.player1.mgDamage, engine.player2.mgDamage, 0.001f)
            assertEquals(engine.player1.missileDamage, engine.player2.missileDamage, 0.001f)

            // Hold autocannon fire directly at stationary opponent -> survives at least 3.0s (not instant melt) yet KO finishes reliably
            var koTimeSec = -1f
            for (step in 1..900) {
                engine.stepFixed(p1Input = DuelInputState(isFiringMg = true), p2Input = DuelInputState())
                if (engine.status == DuelMatchStatus.FINISHED) {
                    koTimeSec = engine.elapsedMatchSec
                    break
                }
            }
            assertTrue("Mode $mode must end in decisive KO (not invincible), koTimeSec=$koTimeSec", koTimeSec > 0f)
            assertTrue("Mode $mode must sustain longer engagement >= 3.0s before KO (actual=${koTimeSec}s)", koTimeSec >= 3.0f)
        }
    }

    @Test
    fun `verify up down left right movement without 360 rotation and endless airspace`() {
        val engine = DuelEngine(
            config = DuelConfig(countdownSec = 0f, startingDistance = 840f),
            player1Loadout = DuelPilotLoadout("P1", "SCOUT", HelicopterClass.SCOUT),
            player2Loadout = DuelPilotLoadout("P2", "STEALTH", HelicopterClass.STEALTH)
        )
        assertTrue("Default duel must use endless airspace", engine.config.endlessArena)

        // Initial headings: P1 faces North (0 rad -> +Y), P2 faces South (PI rad -> -Y)
        assertEquals(0f, engine.player1.headingAngle, 0.001f)
        assertEquals(kotlin.math.PI.toFloat(), engine.player2.headingAngle, 0.001f)

        // 1. Move East (+X) past old maxX -> heading stays fixed at 0 rad while rolling right
        engine.player1.pos = Vector3D(engine.config.maxX - 5f, -100f, 9.5f)
        repeat(60) {
            engine.stepFixed(p1Input = DuelInputState(moveX = 1f, moveY = 0f))
        }
        assertTrue("Endless airspace lets P1 fly past old maxX", engine.player1.pos.x > engine.config.maxX + 10f)
        assertEquals("No 360 rotation when strafing East", 0f, engine.player1.headingAngle, 0.001f)
        assertTrue("Aerodynamic roll tilts right while strafing East", engine.player1.rollAngle < -0.05f)

        // Autocannon still fires forward (+Y) while strafing East
        engine.projectiles.clear()
        engine.stepFixed(p1Input = DuelInputState(moveX = 1f, moveY = 0f, isFiringMg = true))
        val bullets = engine.projectiles.filter { it.ownerId == "P1" && it.kind == DuelProjectileKind.AUTOCANNON }
        assertEquals(2, bullets.size)
        assertTrue("Autocannon always fires forward (+Y)", bullets.all { it.velocity.y > 70f })

        // 2. Move West (-X) past old minX -> heading stays fixed at 0 rad
        engine.player1.pos = Vector3D(engine.config.minX + 5f, -100f, 9.5f)
        repeat(60) {
            engine.stepFixed(p1Input = DuelInputState(moveX = -1f, moveY = 0f))
        }
        assertTrue("Endless airspace lets P1 fly past old minX", engine.player1.pos.x < engine.config.minX - 10f)
        assertEquals("No 360 rotation when strafing West", 0f, engine.player1.headingAngle, 0.001f)

        // 3. Move South (-Y) past old minY -> heading stays fixed at 0 rad
        engine.player1.pos = Vector3D(0f, engine.config.minY + 5f, 9.5f)
        repeat(60) {
            engine.stepFixed(p1Input = DuelInputState(moveX = 0f, moveY = -1f))
        }
        assertTrue("Endless airspace lets P1 fly past old minY", engine.player1.pos.y < engine.config.minY - 10f)
        assertEquals("No 360 rotation when retreating South", 0f, engine.player1.headingAngle, 0.001f)

        // 4. Move North (+Y) past old maxY (with P2 even further North) -> heading stays fixed at 0 rad
        engine.player1.pos = Vector3D(0f, engine.config.maxY - 5f, 9.5f)
        engine.player2.pos = Vector3D(0f, engine.config.maxY + 200f, 9.5f)
        repeat(60) {
            engine.stepFixed(p1Input = DuelInputState(moveX = 0f, moveY = 1f))
        }
        assertTrue("Endless airspace lets P1 fly past old maxY", engine.player1.pos.y > engine.config.maxY + 10f)
        assertEquals("No 360 rotation when flying North", 0f, engine.player1.headingAngle, 0.001f)
        assertEquals("AI facing stays fixed South (PI rad)", kotlin.math.PI.toFloat(), engine.player2.headingAngle, 0.001f)
    }

    @Test
    fun `verify both sides missiles and rockets home onto opponent and reduce enemy hp`() {
        val engine = DuelEngine(
            config = DuelConfig(countdownSec = 0f, startingDistance = 120f, statBalanceMode = DuelStatBalanceMode.STANDARDIZED),
            player1Loadout = DuelPilotLoadout("P1", "SCOUT", HelicopterClass.SCOUT),
            player2Loadout = DuelPilotLoadout("P2", "SCOUT", HelicopterClass.SCOUT)
        )
        // Offset laterally so homing curve is clearly measurable and fire immediately with zero lock progress
        engine.player1.pos = Vector3D(-18f, -60f, 9.5f)
        engine.player2.pos = Vector3D(18f, 60f, 9.5f)
        assertEquals(0f, engine.player1.lockProgress, 0.001f)
        assertEquals(0f, engine.player2.lockProgress, 0.001f)

        val p1StartDurability = engine.player1.shield + engine.player1.armor + engine.player1.health
        val p2StartDurability = engine.player2.shield + engine.player2.armor + engine.player2.health

        // Both fire single guided missile AND rocket salvo immediately
        engine.stepFixed(
            p1Input = DuelInputState(fireMissile = true, fireRockets = true),
            p2Input = DuelInputState(fireMissile = true, fireRockets = true)
        )

        val p1Missile = engine.projectiles.single { it.ownerId == "P1" && it.kind == DuelProjectileKind.GUIDED_MISSILE }
        val p2Missile = engine.projectiles.single { it.ownerId == "P2" && it.kind == DuelProjectileKind.GUIDED_MISSILE }
        assertEquals("P1 missile must always target P2", "P2", p1Missile.targetId)
        assertEquals("P2 missile must always target P1", "P1", p2Missile.targetId)

        val p1Rockets = engine.projectiles.filter { it.ownerId == "P1" && it.kind == DuelProjectileKind.MRL_ROCKET }
        val p2Rockets = engine.projectiles.filter { it.ownerId == "P2" && it.kind == DuelProjectileKind.MRL_ROCKET }
        assertTrue("All P1 rockets must home onto P2", p1Rockets.isNotEmpty() && p1Rockets.all { it.targetId == "P2" })
        assertTrue("All P2 rockets must home onto P1", p2Rockets.isNotEmpty() && p2Rockets.all { it.targetId == "P1" })

        // Verify both missiles curve laterally toward their target
        repeat(20) {
            engine.stepFixed(DuelInputState(), DuelInputState())
        }
        assertTrue("P1 missile must curve +X toward P2", p1Missile.velocity.x > 3f)
        assertTrue("P2 missile must curve -X toward P1", p2Missile.velocity.x < -3f)

        // Advance until all homing munitions strike and verify both pilots take damage
        repeat(240) {
            engine.stepFixed(DuelInputState(), DuelInputState())
        }
        val p1EndDurability = engine.player1.shield + engine.player1.armor + engine.player1.health
        val p2EndDurability = engine.player2.shield + engine.player2.armor + engine.player2.health
        assertTrue("P1 homing munitions must reduce enemy HP (before=$p2StartDurability, after=$p2EndDurability)", p2EndDurability < p2StartDurability)
        assertTrue("P2 homing munitions must reduce P1 HP (before=$p1StartDurability, after=$p1EndDurability)", p1EndDurability < p1StartDurability)
    }

    @Test
    fun `verify enemy standoff distance prevents faster scout player from closing on slower ai`() {
        val config = DuelConfig(countdownSec = 0f, startingDistance = 120f)
        val minSep = config.resolveAiMinSeparationDistance()
        val engine = DuelEngine(
            config = config,
            player1Loadout = DuelPilotLoadout("P1", "FAST_SCOUT", HelicopterClass.SCOUT),
            player2Loadout = DuelPilotLoadout("P2", "SLOW_HEAVY", HelicopterClass.HEAVY_GUNSHIP)
        )
        val p1StartY = engine.player1.pos.y

        repeat(240) {
            engine.stepFixed(p1Input = DuelInputState(moveY = 1f), p2Input = DuelInputState())
            assertTrue(
                "AI must stay at least minSep=$minSep ahead of player (p1Y=${engine.player1.pos.y}, p2Y=${engine.player2.pos.y})",
                engine.player2.pos.y >= engine.player1.pos.y + minSep - 0.5f
            )
        }
        assertTrue("Player Scout movement must remain completely unrestricted", engine.player1.pos.y > p1StartY + 90f)
    }

    @Test
    fun `verify player fire hits retreating ai while chasing at standoff distance and shield waits after hit`() {
        val config = DuelConfig(countdownSec = 0f, startingDistance = 80f, statBalanceMode = DuelStatBalanceMode.STANDARDIZED)
        val engine = DuelEngine(
            config = config,
            player1Loadout = DuelPilotLoadout("P1", "PLAYER", HelicopterClass.SCOUT),
            player2Loadout = DuelPilotLoadout("AI_2", "AI", HelicopterClass.HEAVY_GUNSHIP)
        )
        val p2StartDurability = engine.player2.shield + engine.player2.armor + engine.player2.health

        // Player rushes full UP (+Y) at same speed AI is pushed UP, firing autocannon & homing weapons
        repeat(90) { step ->
            engine.stepFixed(
                p1Input = DuelInputState(
                    moveY = 1f,
                    isFiringMg = true,
                    fireRockets = step == 0,
                    fireMissile = step == 0
                ),
                p2Input = DuelInputState(moveY = -1f)
            )
        }

        val p2EndDurability = engine.player2.shield + engine.player2.armor + engine.player2.health
        assertTrue(
            "Chasing player fire must clearly damage retreating AI (before=$p2StartDurability, after=$p2EndDurability)",
            p2EndDurability < p2StartDurability - 40f
        )
        assertTrue(
            "Damaged AI shield must pause regeneration immediately after hit (timer=${engine.player2.shieldRegenDelayTimer})",
            engine.player2.shieldRegenDelayTimer > 0f
        )

        // Verify XY hit check works even when P1 and P2 hover at opposite ends of altitude bob
        val zEngine = DuelEngine(config = DuelConfig(countdownSec = 0f, startingDistance = 75f))
        zEngine.player1.pos = Vector3D(0f, -35f, 11.2f)
        zEngine.player2.pos = Vector3D(0f, 40f, 8.2f)
        val preHit = zEngine.player2.shield + zEngine.player2.armor + zEngine.player2.health
        repeat(80) {
            zEngine.stepFixed(p1Input = DuelInputState(isFiringMg = true))
        }
        val postHit = zEngine.player2.shield + zEngine.player2.armor + zEngine.player2.health
        assertTrue("Autocannon must register hit despite hover altitude bob difference (before=$preHit, after=$postHit)", postHit < preHit)
    }
}
