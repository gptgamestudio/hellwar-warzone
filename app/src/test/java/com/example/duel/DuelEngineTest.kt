package com.example.duel

import com.example.game.duel.engine.DuelEngine
import com.example.game.duel.model.DuelConfig
import com.example.game.duel.model.DuelInputState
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
        val defaultCfg = DuelConfig(startingDistance = 84f)
        val (defP1Y, defP2Y) = defaultCfg.computeSpawnYCoordinates()
        assertEquals(84f, defaultCfg.resolveClampedStartingDistance(), 0.001f)
        assertEquals(-42f, defP1Y, 0.001f)
        assertEquals(42f, defP2Y, 0.001f)

        val tooCloseCfg = DuelConfig(startingDistance = 5f)
        val (minP1Y, minP2Y) = tooCloseCfg.computeSpawnYCoordinates()
        assertEquals(24f, tooCloseCfg.resolveClampedStartingDistance(), 0.001f)
        assertEquals(-12f, minP1Y, 0.001f)
        assertEquals(12f, minP2Y, 0.001f)

        val tooFarCfg = DuelConfig(startingDistance = 200f)
        val (maxP1Y, maxP2Y) = tooFarCfg.computeSpawnYCoordinates()
        assertEquals(116f, tooFarCfg.resolveClampedStartingDistance(), 0.001f)
        assertEquals(-58f, maxP1Y, 0.001f)
        assertEquals(58f, maxP2Y, 0.001f)

        val engine = DuelEngine(config = DuelConfig(countdownSec = 0f))
        assertEquals(PilotSlot.PLAYER_1, engine.player1.slot)
        assertEquals(PilotSlot.PLAYER_2, engine.player2.slot)
        assertEquals(-42f, engine.player1.pos.y, 0.001f)
        assertEquals(42f, engine.player2.pos.y, 0.001f)
        assertEquals(1f, engine.player1.facingSign, 0.001f)
        assertEquals(-1f, engine.player2.facingSign, 0.001f)
    }

    @Test
    fun `verify bounded arena movement has zero endless auto scroll and enforces pilot separation`() {
        val engine = DuelEngine(
            config = DuelConfig(countdownSec = 0f, startingDistance = 84f)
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
        assertTrue("Heavy Gunship has highest total pool", (heavy.maxHealth + heavy.maxArmor + heavy.maxShield) > (stealth.maxHealth + stealth.maxArmor + stealth.maxShield))
        assertTrue("Ultimate has highest standardized shield", ultimate.maxShield > stealth.maxShield && stealth.maxShield > heavy.maxShield)
        assertTrue("Stealth has highest radar range & lock speed", stealth.radarRange > scout.radarRange && stealth.lockSpeed > scout.lockSpeed)

        // Equalized 240 Twin MG DPS in STANDARDIZED mode
        for (stats in listOf(scout, heavy, stealth, ultimate)) {
            val twinDps = (2f * stats.mgDamage) / stats.mgFireRate
            assertEquals("Twin MG DPS must equalize to 240", 240f, twinDps, 0.05f)
        }

        // Exact STANDARDIZED numbers check
        assertEquals(138.75f, scout.maxHealth, 0.05f)
        assertEquals(64.75f, scout.maxArmor, 0.05f)
        assertEquals(74.00f, scout.maxShield, 0.05f)
        assertEquals(40.60f, scout.flightSpeed, 0.05f)
        assertEquals(12.00f, scout.mgDamage, 0.05f)
        assertEquals(16.00f, scout.rocketDamage, 0.05f)
        assertEquals(28.00f, scout.missileDamage, 0.05f)

        assertEquals(150.68f, heavy.maxHealth, 0.05f)
        assertEquals(100.45f, heavy.maxArmor, 0.05f)
        assertEquals(80.36f, heavy.maxShield, 0.05f)
        assertEquals(26.68f, heavy.flightSpeed, 0.05f)
        assertEquals(10.80f, heavy.mgDamage, 0.05f)
        assertEquals(24, heavy.maxRocketAmmo)
        assertEquals(12, heavy.maxMissileAmmo)

        // Verify HANGAR_SCALED directly invokes HelicopterUpgrades helpers
        val hangarStats = DuelStatCalculator.computeStats(
            heloClass = HelicopterClass.ULTIMATE_WAR,
            upgrades = bridged.upgrades,
            balanceMode = DuelStatBalanceMode.HANGAR_SCALED
        )
        assertEquals(bridged.upgrades.calculateEffectiveHealth(HelicopterClass.ULTIMATE_WAR.baseHealth), hangarStats.maxHealth, 0.01f)
        assertEquals(bridged.upgrades.calculateEffectiveArmor(HelicopterClass.ULTIMATE_WAR.baseArmor), hangarStats.maxArmor, 0.01f)
        assertEquals(bridged.upgrades.calculateEffectiveShield(HelicopterClass.ULTIMATE_WAR.baseShield), hangarStats.maxShield, 0.01f)
        assertEquals(6f + bridged.upgrades.defenseLevel * 2f, hangarStats.shieldRechargeRate, 0.01f)
        assertEquals(bridged.upgrades.calculateEffectiveSpeed(HelicopterClass.ULTIMATE_WAR.baseSpeed), hangarStats.flightSpeed, 0.01f)
        assertEquals(bridged.upgrades.calculateEffectiveMgDamage(HelicopterClass.ULTIMATE_WAR.baseMgDamage), hangarStats.mgDamage, 0.01f)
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

        assertEquals(570, scoutLv1.powerRating)
        assertEquals(833, scoutLv5.powerRating)
        assertEquals(696, stealthLv1.powerRating)
        assertEquals(1014, stealthLv5.powerRating)
        assertEquals(866, heavyLv1.powerRating)
        assertEquals(1277, heavyLv5.powerRating)
        assertEquals(1042, ultimateLv1.powerRating)
        assertEquals(1523, ultimateLv5.powerRating)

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

        // Scout Lv1: Health=75, Armor=35, Shield=40
        val target = engine.player2
        assertEquals(40f, target.shield, 0.001f)
        assertEquals(35f, target.armor, 0.001f)
        assertEquals(75f, target.health, 0.001f)
        assertEquals(1.0f, target.effectiveDurabilityRatio(), 0.0001f)

        // Hit 1: 25 damage -> purely shield (no armor/health bleed-through)
        val b1 = target.applySequentialDamage(25f)
        assertEquals(25f, b1.shieldAbsorbed, 0.001f)
        assertEquals(0f, b1.armorAbsorbed, 0.001f)
        assertEquals(0f, b1.healthDamage, 0.001f)
        assertEquals(15f, target.shield, 0.001f)
        assertEquals(35f, target.armor, 0.001f)
        assertEquals(75f, target.health, 0.001f)

        // Hit 2: 30 damage -> remaining 15 shield + 15 armor, 0 health
        val b2 = target.applySequentialDamage(30f)
        assertEquals(15f, b2.shieldAbsorbed, 0.001f)
        assertEquals(15f, b2.armorAbsorbed, 0.001f)
        assertEquals(0f, b2.healthDamage, 0.001f)
        assertEquals(0f, target.shield, 0.001f)
        assertEquals(20f, target.armor, 0.001f)
        assertEquals(75f, target.health, 0.001f)

        // Hit 3: 45 damage -> remaining 20 armor + 25 health
        val b3 = target.applySequentialDamage(45f)
        assertEquals(0f, b3.shieldAbsorbed, 0.001f)
        assertEquals(20f, b3.armorAbsorbed, 0.001f)
        assertEquals(25f, b3.healthDamage, 0.001f)
        assertEquals(0f, target.armor, 0.001f)
        assertEquals(50f, target.health, 0.001f)
        assertTrue(target.isAlive)
        assertEquals(50f / 150f, target.effectiveDurabilityRatio(), 0.0001f)

        // Overkill clamped >= 0 and sets isAlive = false
        val b4 = target.applySequentialDamage(200f)
        assertEquals(50f, b4.healthDamage, 0.001f)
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

        // Fire twin missiles -> consumes 2, enters 3.6s cooldown
        engine.stepFixed(p1Input = DuelInputState(fireMissile = true))
        assertEquals(initialMissiles - 2, engine.player1.missileAmmo)
        assertEquals(2, engine.projectiles.count { it.kind == DuelProjectileKind.GUIDED_MISSILE })
        assertTrue(engine.player1.missileCooldown > 3.5f)

        // Immediate second missile press blocked by cooldown
        engine.stepFixed(p1Input = DuelInputState(fireMissile = true))
        assertEquals(initialMissiles - 2, engine.player1.missileAmmo)

        // Advance 3.6 seconds -> cooldown clears and rocket/missile ammo recharges
        repeat(216) {
            engine.stepFixed(DuelInputState(), DuelInputState())
        }
        assertEquals(0f, engine.player1.rocketCooldown, 0.001f)
        assertEquals(0f, engine.player1.missileCooldown, 0.001f)
        assertTrue("Rockets recharge over time", engine.player1.rocketAmmo > initialRockets - 4)
        assertTrue("Missiles recharge over time", engine.player1.missileAmmo > initialMissiles - 2)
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

        // Launch twin guided missiles and verify homing bends velocity toward +X (P2 is at x = 14)
        engine.stepFixed(p1Input = DuelInputState(fireMissile = true))
        val missiles = engine.projectiles.filter { it.kind == DuelProjectileKind.GUIDED_MISSILE }
        assertEquals(2, missiles.size)
        assertTrue(missiles.all { it.targetId == "P2" })

        repeat(20) {
            engine.stepFixed(DuelInputState(), DuelInputState())
        }
        val activeMissiles = engine.projectiles.filter { it.kind == DuelProjectileKind.GUIDED_MISSILE }
        assertTrue("Homing missiles curve right toward x=+14", activeMissiles.all { it.velocity.x > 3f })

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
        assertEquals(-42f, resetSnap.player1.pos.y, 0.001f)
        assertEquals(42f, resetSnap.player2.pos.y, 0.001f)
        assertTrue(abs(resetSnap.player1.health - resetSnap.player1.maxHealth) < 0.001f)
        assertNotNull(resetSnap.player2)
    }
}
