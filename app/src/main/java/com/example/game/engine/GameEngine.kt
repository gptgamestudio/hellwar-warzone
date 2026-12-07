package com.example.game.engine

import androidx.compose.ui.graphics.Color
import com.example.game.audio.CombatAudioSystem
import com.example.game.audio.MusicPhase
import com.example.game.model.EmpireType
import com.example.game.network.BarracksDestructionResult
import com.example.game.network.WarNetCampaignService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

enum class GameMode {
    CAMPAIGN,
    ENDLESS_SURVIVAL
}

enum class EndlessSyncStatus {
    IDLE,
    SYNCED,
    PENDING_OFFLINE
}

data class EndlessWaveCompletionEvent(
    val waveNumber: Int,
    val waveKills: Int,
    val empire: EmpireType,
    val nextEmpire: EmpireType,
    val survivalScore: Int
)

data class EndlessBossDefeatedEvent(
    val bossNumber: Int,
    val empire: EmpireType = EmpireType.DRAGON,
    val bossType: EndlessBossType? = null,
    val bossName: String,
    val totalRegularKills: Int,
    val scoreAwarded: Int,
    val survivalScore: Int
)

data class RoadEmpireCompletionEvent(
    val completedEmpire: EmpireType,
    val nextEmpire: EmpireType?,
    val regularKills: Int,
    val cycleKills: Int,
    val bossesDefeated: Int,
    val highestWave: Int,
    val bestScore: Int,
    val wavesCompleted: Int
)

data class RoadEmpireSeed(
    val regularKills: Int = 0,
    val cycleKills: Int = 0,
    val bossesDefeated: Int = 0,
    val otherEmpiresCappedKills: Int = 0
)

data class GameHudState(
    val health: Float = 100f,
    val maxHealth: Float = 100f,
    val armor: Float = 60f,
    val maxArmor: Float = 60f,
    val shield: Float = 40f,
    val maxShield: Float = 40f,
    val hearts: Int = 5,
    val maxHearts: Int = 5,
    val hitsRemainingInHeart: Int = 10,
    val hitsPerHeart: Int = 10,
    val score: Int = 0,
    val kills: Int = 0,
    val missionProgressPercent: Float = 0f,

    // Weapons (All auto-recharge)
    val rocketAmmo: Int = 16,
    val maxRocketAmmo: Int = 16,
    val rocketCooldownPercent: Float = 1.0f,
    val isRocketReady: Boolean = true,

    val missileAmmo: Int = 8,
    val maxMissileAmmo: Int = 8,
    val missileReadyPercent: Float = 1.0f,
    val isMissileReady: Boolean = true,
    val lockedTargetName: String? = null,

    val flareCooldownPercent: Float = 1.0f,
    val isFlareReady: Boolean = true,
    val overdriveChargePercent: Float = 0.4f,
    val isOverdriveReady: Boolean = false,

    val isAutoFiring: Boolean = false,
    val activeThreat: ThreatAlert? = null,
    val isGameOver: Boolean = false,
    val isVictory: Boolean = false,
    val activeEmpire: EmpireType = EmpireType.DRAGON,
    val stageNumber: Int = 1,

    // Fleet Info
    val helicopterClass: com.example.game.model.HelicopterClass = com.example.game.model.HelicopterClass.SCOUT,

    // Boss State
    val bossEntity: BossCombatEntity? = null,
    val creditsEarned: Int = 0,

    // Open-World 50 Barracks & Headquarters Mission Progression
    val barracksDestroyedCount: Int = 0,
    val totalBarracks: Int = 50,
    val isHeadquartersUnlocked: Boolean = false,
    val isHqBossDefeated: Boolean = false,
    val isDangerZoneTriggered: Boolean = false,
    val hqHitsRemaining: Int = 1000,
    val hqMaxHits: Int = 1000,
    val headquartersPos: Vector3D? = null,

    // Endless Survival Mode State
    val gameMode: GameMode = GameMode.CAMPAIGN,
    val currentWave: Int = 1,
    val wavesCompleted: Int = 0,
    val waveEnemiesRemaining: Int = 0,
    val waveEnemiesTotal: Int = 0,
    val endlessBestWave: Int = 0,
    val endlessBestScore: Int = 0,
    val endlessSyncStatus: EndlessSyncStatus = EndlessSyncStatus.IDLE,

    // Endless 4-Empire x 250,000 Enemy Challenge & 100-Kill Big Boss Cycle State
    val endlessTotalRegularKills: Int = 0,
    val endlessChallengeTarget: Int = GameEngine.EMPIRE_ENDLESS_CHALLENGE_TARGET,
    val endlessAggregateKills: Int = 0,
    val endlessAggregateTarget: Int = GameEngine.ENDLESS_CHALLENGE_TARGET,
    val endlessCycleKills: Int = 0,
    val endlessCycleRemaining: Int = GameEngine.ENDLESS_BOSS_CYCLE_KILLS,
    val endlessCycleTarget: Int = GameEngine.ENDLESS_BOSS_CYCLE_KILLS,
    val endlessBossesDefeated: Int = 0,
    val endlessBossRotationIndex: Int = 0,
    val bossEncounterState: BossEncounterState = BossEncounterState.NORMAL_WAVE,
    val activeEndlessBossType: EndlessBossType? = null,
    val bossAnnouncementTitle: String? = null,
    val bossAnnouncementSubtitle: String? = null,
    val cameraZoom: Float = Camera3D.DEFAULT_ZOOM,
    val campaignWave: Int = 1,
    val stageWaveLabel: String = "WAVE 1: DISTANT RECON",
    val isFinalBattle: Boolean = false,
    val nextWaveCountdownSec: Int? = null,
    val isWaveCooldownActive: Boolean = false
)

class GameEngine(
    var selectedEmpire: EmpireType = EmpireType.DRAGON,
    val audioSystem: CombatAudioSystem? = null,
    val initialHeloClass: com.example.game.model.HelicopterClass = com.example.game.model.HelicopterClass.SCOUT,
    val initialSkin: com.example.game.model.HelicopterSkin = com.example.game.model.HelicopterSkin.TACTICAL_BLACK,
    val initialUpgrades: com.example.game.model.HelicopterUpgrades = com.example.game.model.HelicopterUpgrades(),
    val campaignService: WarNetCampaignService? = null,
    initialScreenShakeEnabled: Boolean = true,
    private val initialAutoFire: Boolean = false,
    val gameMode: GameMode = GameMode.CAMPAIGN,
    private val onEndlessWaveCompleted: ((EndlessWaveCompletionEvent) -> Unit)? = null,
    private val onEndlessBossDefeated: ((EndlessBossDefeatedEvent) -> Unit)? = null,
    initialEndlessMaxActiveEnemies: Int = 10,
    initialEndlessSpawnIntervalSec: Float = 0.65f,
    private val initialEndlessRegularKills: Int = 0,
    private val initialEndlessCycleKills: Int = 0,
    private val initialEndlessBossesDefeated: Int = 0,
    private val otherEmpiresCappedKills: Int = 0,
    val isRoadToMillionMode: Boolean = false,
    private val onRoadEmpireCompleted: ((RoadEmpireCompletionEvent) -> Unit)? = null,
    private val roadNextEmpireSeedProvider: ((EmpireType) -> RoadEmpireSeed)? = null
) {
    val player = PlayerHelo()
    val camera = Camera3D()
    var isScreenShakeEnabled: Boolean = initialScreenShakeEnabled

    // 4 Independent directional input states (held = true) & 360-degree analog virtual joystick vector
    var isUpPressed: Boolean = false
    var isDownPressed: Boolean = false
    var isLeftPressed: Boolean = false
    var isRightPressed: Boolean = false
    var joystickInputX: Float = 0f
    var joystickInputY: Float = 0f

    fun setJoystickInput(x: Float, y: Float) {
        val rawX = if (x.isFinite()) x else 0f
        val rawY = if (y.isFinite()) y else 0f
        val mag = kotlin.math.sqrt(rawX * rawX + rawY * rawY)
        if (mag > 1f) {
            joystickInputX = rawX / mag
            joystickInputY = rawY / mag
        } else {
            joystickInputX = rawX
            joystickInputY = rawY
        }
    }

    fun clearMovementInputs() {
        isUpPressed = false
        isDownPressed = false
        isLeftPressed = false
        isRightPressed = false
        joystickInputX = 0f
        joystickInputY = 0f
    }

    // Entities in active combat
    val bullets = mutableListOf<TracerBullet>()
    val rockets = mutableListOf<RocketCluster>()
    val missiles = mutableListOf<GuidedMissile>()
    val bossBombs = mutableListOf<BossBomb>()
    val enemies = mutableListOf<EnemyTarget>()
    val particles = mutableListOf<VisualParticle>()
    val hazards = mutableListOf<EnvironmentHazard>()
    val structures = mutableListOf<TerrainStructure>()
    var activeBoss: BossCombatEntity? = null
    var furthestGeneratedY: Float = 0f

    // 50 Enemy Barracks Objectives & Headquarters (Open-World Mission Architecture)
    val allBarracks = mutableListOf<EnemyBarracks>()
    var enemyHeadquarters: EnemyHeadquarters? = null
    var barracksDestroyedCount: Int = 0

    // Game stats
    var score: Int = 0
    var kills: Int = 0
    var creditsEarned: Int = 0
    var missionProgress: Float = 0f
    var isGameOver: Boolean = false
    var isVictory: Boolean = false
    var isPaused: Boolean = false
    var threatAlert: ThreatAlert? = null

    // Open-world expansive boundaries (Free-flight exploration)
    val minX: Float = -240.0f
    val maxX: Float = 240.0f
    val minY: Float = -20.0f
    val maxY: Float = 1080.0f

    // Flight physics constants
    private val acceleration: Float = 72.0f
    private val deceleration: Float = 58.0f
    private val maxBankAngleRad: Float = Math.toRadians(22.0).toFloat()
    private val maxPitchAngleRad: Float = Math.toRadians(10.0).toFloat()

    // Wave and spawner timers
    private var enemySpawnTimer: Float = 1.0f
    private var gameTime: Float = 0f
    private var squadronPhaseClock: Float = 0f
    private var hudSyncTimer: Float = 0f
    private var bossFireBreathCooldown: Float = 0f
    var bossSpawned: Boolean = false
    private var waveNumber: Int = 1
    private var lastAnnouncedCombatWave: Int = 1
    private var campaignMiniBossSpawned: Boolean = false
    private var endlessMiniBossWaveTrigger: Int = 0
    private var hqGuardSpawnTimer: Float = 0f
    private var rocketRechargeTimer: Float = 0f
    private var missileRechargeTimer: Float = 0f
    private var mgCooldownTimer: Float = 0f
    private var muzzleFlashTimer: Float = 0f

    // Campaign Discrete Wave Tracking (synchronized with 4.0s Wave Cooldown)
    var campaignWaveNumber: Int = 1
        private set
    var campaignWaveTotalEnemies: Int = 5
        private set
    var campaignWaveEnemiesSpawned: Int = 0
        private set
    var campaignWaveEnemiesDefeated: Int = 0
        private set

    fun zoomIn() {
        camera.zoomIn()
        updateHud()
    }

    fun zoomOut() {
        camera.zoomOut()
        updateHud()
    }

    // Endless Survival Wave State
    var currentWave: Int = 1
        private set
    var wavesCompleted: Int = 0
        private set
    var waveTotalEnemies: Int = 4
        private set
    var waveEnemiesSpawned: Int = 0
        private set
    var waveEnemiesDefeated: Int = 0
        private set
    private var waveTransitionTimer: Float = 0f
    private val completedWaveNumbers = mutableSetOf<Int>()
    private val creditedWaveNumbers = mutableSetOf<Int>()
    var endlessBestWave: Int = 0
        private set
    var endlessBestScore: Int = 0
        private set
    var endlessSyncStatus: EndlessSyncStatus = EndlessSyncStatus.IDLE
        private set

    // Endless 1,000,000 Enemy Challenge & 100-Kill Rotating Big Boss State
    var endlessTotalRegularKills: Int = 0
        private set
    var endlessCycleKills: Int = 0
        private set
    var endlessCycleSpawned: Int = 0
        private set
    val endlessCycleRemaining: Int
        get() = (ENDLESS_BOSS_CYCLE_KILLS - endlessCycleKills).coerceAtLeast(0)
    var endlessCycleWaveIndex: Int = 1
        private set
    var endlessBossesDefeated: Int = 0
        private set
    var endlessBossRotationIndex: Int = 0
        private set
    var bossEncounterState: BossEncounterState = BossEncounterState.NORMAL_WAVE
        private set
    var activeEndlessBossType: EndlessBossType? = null
        private set
    var endlessMaxActiveEnemies: Int = initialEndlessMaxActiveEnemies.coerceIn(1, MAX_ACTIVE_ENEMIES)
        set(value) {
            field = value.coerceIn(1, MAX_ACTIVE_ENEMIES)
        }
    var endlessSpawnIntervalSec: Float = initialEndlessSpawnIntervalSec.coerceIn(0.2f, 5.0f)
        set(value) {
            field = value.coerceIn(0.2f, 5.0f)
        }
    private var bossStateTimer: Float = 0f
    val currentPhaseTimerRemainingSec: Float
        get() = bossStateTimer.coerceAtLeast(0f)
    private var endlessBossRewardClaimed: Boolean = false
    private var empireMilestone250kAnnounced: Boolean = false
    private var millionMilestoneAnnounced: Boolean = false
    private var roadOtherEmpiresCappedKills: Int = otherEmpiresCappedKills.coerceAtLeast(0)
    private var roadCompletionNotifiedEmpires = mutableSetOf<EmpireType>()
    var isRoadToMillionFinalBattle: Boolean = false
        private set
    var isRoadToMillionCompleted: Boolean = false
        private set
    private var lastStepDelta: Float = 0.016f
    private var bossAnnouncementTitle: String? = null
    private var bossAnnouncementSubtitle: String? = null

    // Object Pools for long-running Endless sessions (prevents GC spikes & unbounded allocations)
    private val enemyPool = ArrayDeque<EnemyTarget>(32)
    private val bulletPool = ArrayDeque<TracerBullet>(MAX_BULLETS)
    private val particlePool = ArrayDeque<VisualParticle>(MAX_PARTICLES)
    private val endlessCategoryDeck = ArrayDeque<EnemyCategory>(EnemyCategory.entries.size)

    val enemyPoolSize: Int get() = enemyPool.size
    val bulletPoolSize: Int get() = bulletPool.size
    val particlePoolSize: Int get() = particlePool.size

    /** Difficulty escalates continuously across barracks (Campaign) or waves/boss cycles (Endless). */
    val difficultyFactor: Float
        get() = if (gameMode == GameMode.ENDLESS_SURVIVAL) {
            (((currentWave - 1) + endlessBossesDefeated * 2) / 18f).coerceIn(0f, 1f)
        } else {
            (barracksDestroyedCount / 50f).coerceIn(0f, 1f)
        }

    val currentWaveHpMultiplier: Float
        get() = if (gameMode == GameMode.ENDLESS_SURVIVAL) {
            endlessHpMultiplierForWave(currentWave)
        } else {
            1.0f + (difficultyFactor * 0.65f)
        }

    val currentWaveDamageMultiplier: Float
        get() = if (gameMode == GameMode.ENDLESS_SURVIVAL) {
            endlessDamageMultiplierForWave(currentWave)
        } else {
            1.0f
        }

    private val _hudState = MutableStateFlow(GameHudState())
    val hudState: StateFlow<GameHudState> = _hudState.asStateFlow()

    companion object {
        const val MAX_BULLETS = 96
        const val MAX_ROCKETS = 24
        const val MAX_MISSILES = 20
        const val MAX_BOMBS = 24
        const val MAX_PARTICLES = 180
        const val MAX_ACTIVE_ENEMIES = 18
        const val MAX_ENEMY_POOL = 32
        const val MAX_HAZARDS = 16
        const val MAX_STRUCTURES = 140
        const val HQ_DANGER_ZONE_RADIUS = 110f
        private const val HUD_SYNC_INTERVAL = 0.04f

        const val EMPIRE_ENDLESS_CHALLENGE_TARGET = 250_000
        const val ENDLESS_CHALLENGE_TARGET = 1_000_000
        const val ENDLESS_BOSS_CYCLE_KILLS = 100
        const val INITIAL_EXPLORATION_DURATION_SEC = 15.0f
        const val ENDLESS_WAVES_PER_CYCLE = 14
        const val WAVE_COOLDOWN_DURATION_SEC = 4.0f
        const val AUTO_SCROLL_SPEED = 6.8f
        const val WAVE_1_ENEMY_COUNT = 5
        const val WAVE_1_COOLDOWN_SEC = WAVE_COOLDOWN_DURATION_SEC
        const val WAVE_2_ENEMY_COUNT = 10
        const val WAVE_2_COOLDOWN_SEC = WAVE_COOLDOWN_DURATION_SEC
        const val WAVE_3_ENEMY_COUNT = 5
        val ENDLESS_WAVE_SEQUENCE = intArrayOf(5, 10, 5, 10, 5, 10, 5, 10, 5, 10, 5, 10, 5, 5)
        const val ENDLESS_EXPLORATION_DURATION_SEC = 20.0f
        private const val BOSS_INTRO_DURATION_SEC = 1.5f
        private const val BOSS_DEFEATED_BANNER_SEC = 2.0f
        private const val NEXT_WAVE_EXPLORATION_SEC = ENDLESS_EXPLORATION_DURATION_SEC - BOSS_DEFEATED_BANNER_SEC
        private const val BOSS_LASER_PREP_SEC = 0.95f
        private const val BOSS_LASER_RELEASE_SEC = 1.15f
        private const val BOSS_BOMB_PREP_SEC = 0.85f
        private const val BOSS_BOMB_RELEASE_SEC = 0.70f
        private const val PHASE_TIMER_EPSILON = 0.001f
        const val MIN_AIRCRAFT_SEPARATION = 13.5f
        const val MIN_BOSS_AIRCRAFT_SEPARATION = 17.5f
        const val MIN_PLAYER_AIRCRAFT_STANDOFF = 18.0f
        const val DISTANT_SPAWN_MIN_AHEAD_Y = 48.0f
        const val DISTANT_SPAWN_FLANK_X = 54.0f
        const val FORMATION_SLOT_COUNT = 5
        // 5-unit baseline formation offsets across wide battlefield width: 0,1 = Far-Left Wing, 2,3 = Far-Right Wing, 4 = Center Lead
        val FORMATION_SLOT_OFFSETS_X = floatArrayOf(-44.0f, -24.0f, 44.0f, 24.0f, 0.0f)
        val FORMATION_SLOT_OFFSETS_Y = floatArrayOf(4.0f, 18.0f, 4.0f, 18.0f, 0.0f)

        val AIR_ONLY_ENEMY_CATEGORIES: List<EnemyCategory> = listOf(
            EnemyCategory.ATTACK_HELICOPTER,
            EnemyCategory.FIGHTER_AIRCRAFT
        )

        val ENDLESS_BOSS_ROTATION: List<EndlessBossType> = listOf(
            EndlessBossType.HEAVY_TANK_BOSS,
            EndlessBossType.WAR_HELICOPTER_BOSS,
            EndlessBossType.ELITE_MECH_SOLDIER_BOSS,
            EndlessBossType.HEAVY_AIRCRAFT_BOSS
        )

        fun endlessThemedBossName(empire: EmpireType): String = when (empire) {
            EmpireType.DRAGON -> "Ignis Rex — The World Burner"
            EmpireType.ALIEN -> "Overseer Prime — Mothership Dreadnought"
            EmpireType.ORC -> "Warlord Gashrak's Sky Fortress"
            EmpireType.HUMAN -> "Project Titan — Strategic Fortress Carrier"
        }

        fun endlessBossTypeForRotation(rotationIndex: Int): EndlessBossType {
            val safeIdx = ((rotationIndex % ENDLESS_BOSS_ROTATION.size) + ENDLESS_BOSS_ROTATION.size) % ENDLESS_BOSS_ROTATION.size
            return ENDLESS_BOSS_ROTATION[safeIdx]
        }

        fun endlessBossScoreReward(bossesDefeatedBeforeThis: Int): Int {
            return 25_000 + bossesDefeatedBeforeThis.coerceAtLeast(0) * 5_000
        }

        fun endlessWaveInCycle(wave: Int): Int {
            val safeWave = wave.coerceAtLeast(1)
            return ((safeWave - 1) % ENDLESS_WAVES_PER_CYCLE) + 1
        }

        fun endlessEnemyCountForWave(wave: Int): Int {
            val idx = endlessWaveInCycle(wave) - 1
            return ENDLESS_WAVE_SEQUENCE[idx]
        }

        fun endlessCooldownAfterWaveSec(@Suppress("UNUSED_PARAMETER") waveInCycle: Int): Float = WAVE_COOLDOWN_DURATION_SEC

        fun endlessHpMultiplierForWave(wave: Int): Float {
            val safeWave = wave.coerceAtLeast(1)
            return 1.0f + (safeWave - 1) * 0.18f
        }

        fun endlessDamageMultiplierForWave(wave: Int): Float {
            val safeWave = wave.coerceAtLeast(1)
            return 1.0f + (safeWave - 1) * 0.12f
        }

        fun endlessWaveRewardCredits(wave: Int): Int {
            val safeWave = wave.coerceAtLeast(1)
            return 150 + ((safeWave - 1).coerceIn(0, 25) * 35)
        }

        fun endlessWaveRewardScore(wave: Int, waveKills: Int): Int {
            val safeWave = wave.coerceAtLeast(1)
            val safeKills = waveKills.coerceIn(0, 40)
            return 500 + safeWave * 250 + safeKills * 200
        }
    }

    private fun obtainBullet(
        pos: Vector3D,
        velocity: Vector3D,
        damage: Float,
        isPlayer: Boolean,
        life: Float = 1.6f,
        isTankShell: Boolean = false,
        isFlakBurst: Boolean = false,
        isPlayerPlasma: Boolean = false,
        isBossAttack: Boolean = false
    ): TracerBullet {
        val recycled = bulletPool.removeFirstOrNull()
        return if (recycled != null) {
            recycled.reset(
                px = pos.x,
                py = pos.y,
                pz = pos.z,
                vx = velocity.x,
                vy = velocity.y,
                vz = velocity.z,
                damage = damage,
                isPlayer = isPlayer,
                life = life,
                isTankShell = isTankShell,
                isFlakBurst = isFlakBurst,
                isPlayerPlasma = isPlayerPlasma,
                isBossAttack = isBossAttack
            )
            recycled
        } else {
            TracerBullet(
                pos = pos,
                velocity = velocity,
                damage = damage,
                isPlayer = isPlayer,
                life = life,
                isTankShell = isTankShell,
                isFlakBurst = isFlakBurst,
                isPlayerPlasma = isPlayerPlasma,
                isBossAttack = isBossAttack
            )
        }
    }

    private fun recycleBullet(bullet: TracerBullet) {
        if (bulletPool.size < MAX_BULLETS) {
            bulletPool.addLast(bullet)
        }
    }

    private fun recycleParticle(particle: VisualParticle) {
        if (particlePool.size < MAX_PARTICLES) {
            particlePool.addLast(particle)
        }
    }

    private fun recycleEnemy(enemy: EnemyTarget) {
        if (enemyPool.size < MAX_ENEMY_POOL) {
            enemyPool.addLast(enemy)
        }
    }

    private fun addBullet(bullet: TracerBullet) {
        if (bullets.size >= MAX_BULLETS) {
            recycleBullet(bullets.removeAt(0))
        }
        bullets.add(bullet)
    }

    private fun addRocket(rocket: RocketCluster) {
        if (rockets.size >= MAX_ROCKETS) {
            rockets.removeAt(0)
        }
        rockets.add(rocket)
    }

    private fun addMissile(missile: GuidedMissile) {
        if (missiles.size >= MAX_MISSILES) {
            missiles.removeAt(0)
        }
        missiles.add(missile)
    }

    private fun addBomb(bomb: BossBomb) {
        if (bossBombs.size >= MAX_BOMBS) {
            bossBombs.removeAt(0)
        }
        bossBombs.add(bomb)
    }

    init {
        player.applyConfiguration(initialHeloClass, initialSkin, initialUpgrades)
        resetBattle()
    }

    fun resetBattle(preserveEndlessCumulative: Boolean = false) {
        player.applyConfiguration(player.heloClass, player.skin, player.upgrades)
        player.pos = Vector3D(0f, 0f, 9.5f)
        player.velocity = Vector3D(0f, 0f, 0f)
        player.restoreAllHearts()
        player.invulnerableTimer = 1.5f
        player.rocketAmmo = player.maxRocketAmmo
        player.missileAmmo = player.maxMissileAmmo
        player.rocketCooldownTimer = 0f
        player.missileTimer = 0f
        player.flareCooldownTimer = 0f
        player.flareActiveTimer = 0f
        player.overdriveCharge = 40f
        player.overdriveBeamTimer = 0f
        player.rollAngle = 0f
        player.pitchAngle = 0f
        player.lockedTargetId = null
        player.isAutoFiring = initialAutoFire
        player.mgTimer = 0f
        player.activeMuzzleFlash = false
        mgCooldownTimer = 0f
        muzzleFlashTimer = 0f
        isPaused = false

        clearMovementInputs()

        for (b in bullets) recycleBullet(b)
        bullets.clear()
        rockets.clear()
        missiles.clear()
        bossBombs.clear()
        for (e in enemies) recycleEnemy(e)
        enemies.clear()
        for (p in particles) recycleParticle(p)
        particles.clear()
        hazards.clear()
        structures.clear()
        activeBoss = null
        furthestGeneratedY = 0f

        camera.x = 0f
        camera.y = Camera3D.DEFAULT_FOLLOW_Y
        camera.z = Camera3D.DEFAULT_FOLLOW_Z
        camera.resetZoom()
        camera.screenShake = 0f
        audioSystem?.resetRadioState()

        score = 0
        kills = 0
        creditsEarned = 0
        missionProgress = 0f
        gameTime = 0f
        squadronPhaseClock = 0f
        hudSyncTimer = 0f
        bossFireBreathCooldown = 0f
        hqGuardSpawnTimer = 0f
        rocketRechargeTimer = 0f
        missileRechargeTimer = 0f
        waveNumber = 1
        lastAnnouncedCombatWave = 1
        campaignMiniBossSpawned = false
        endlessMiniBossWaveTrigger = 0
        bossSpawned = false
        isGameOver = false
        isVictory = false
        isRoadToMillionFinalBattle = false
        isRoadToMillionCompleted = false
        lastStepDelta = 0.016f

        if (gameMode == GameMode.ENDLESS_SURVIVAL) {
            currentWave = 1
            endlessCycleWaveIndex = 1
            wavesCompleted = 0
            waveEnemiesSpawned = 0
            waveEnemiesDefeated = 0
            waveTransitionTimer = 0f
            enemySpawnTimer = 0.4f
            completedWaveNumbers.clear()
            creditedWaveNumbers.clear()
            endlessCategoryDeck.clear()
            endlessTotalRegularKills = if (preserveEndlessCumulative) {
                maxOf(initialEndlessRegularKills, endlessTotalRegularKills).coerceAtLeast(0)
            } else {
                initialEndlessRegularKills.coerceAtLeast(0)
            }
            kills = endlessTotalRegularKills
            endlessCycleKills = if (preserveEndlessCumulative) {
                endlessCycleKills.coerceIn(0, ENDLESS_BOSS_CYCLE_KILLS)
            } else {
                initialEndlessCycleKills.coerceIn(0, ENDLESS_BOSS_CYCLE_KILLS)
            }
            endlessCycleSpawned = endlessCycleKills
            waveTotalEnemies = if (endlessCycleKills < ENDLESS_BOSS_CYCLE_KILLS) {
                minOf(WAVE_1_ENEMY_COUNT, (ENDLESS_BOSS_CYCLE_KILLS - endlessCycleKills).coerceAtLeast(1))
            } else {
                WAVE_1_ENEMY_COUNT
            }
            endlessBossesDefeated = if (preserveEndlessCumulative) {
                maxOf(initialEndlessBossesDefeated, endlessBossesDefeated).coerceAtLeast(0)
            } else {
                initialEndlessBossesDefeated.coerceAtLeast(0)
            }
            endlessBossRotationIndex = selectedEmpire.ordinal
            activeEndlessBossType = null
            endlessBossRewardClaimed = false
            empireMilestone250kAnnounced = endlessTotalRegularKills >= EMPIRE_ENDLESS_CHALLENGE_TARGET
            millionMilestoneAnnounced = currentAggregateChallengeKills() >= ENDLESS_CHALLENGE_TARGET
            if (!preserveEndlessCumulative) {
                roadOtherEmpiresCappedKills = otherEmpiresCappedKills.coerceAtLeast(0)
                roadCompletionNotifiedEmpires.clear()
            }
            allBarracks.clear()
            enemyHeadquarters = null
            barracksDestroyedCount = 0

            if (endlessCycleKills >= ENDLESS_BOSS_CYCLE_KILLS) {
                bossEncounterState = BossEncounterState.NORMAL_WAVE
                bossStateTimer = 0f
                bossAnnouncementTitle = null
                bossAnnouncementSubtitle = null
                threatAlert = ThreatAlert(
                    "ENDLESS WAR — ${selectedEmpire.title} (250,000 KILL CHALLENGE)",
                    selectedEmpire.primaryColor,
                    4.0f
                )
            } else {
                bossEncounterState = BossEncounterState.INITIAL_EXPLORATION
                bossStateTimer = INITIAL_EXPLORATION_DURATION_SEC
                bossAnnouncementTitle = "INITIAL EXPLORATION"
                bossAnnouncementSubtitle = "AIRSPACE CLEAR • WAVE 1 IN 15s (${WAVE_1_ENEMY_COUNT} HOSTILES)"
                threatAlert = ThreatAlert(
                    "ENDLESS WAR — ${selectedEmpire.title} • 15s INITIAL EXPLORATION",
                    selectedEmpire.primaryColor,
                    4.0f
                )
            }
        } else {
            campaignWaveNumber = 1
            campaignWaveTotalEnemies = 5
            campaignWaveEnemiesSpawned = 0
            campaignWaveEnemiesDefeated = 0
            bossEncounterState = BossEncounterState.NORMAL_WAVE
            bossStateTimer = 0f
            activeEndlessBossType = null
            bossAnnouncementTitle = null
            bossAnnouncementSubtitle = null
            threatAlert = ThreatAlert(
                "STAGE ${getStageNumber(selectedEmpire)}: DESTROY 50 BARRACKS TO UNLOCK HQ",
                selectedEmpire.primaryColor,
                4.0f
            )
        }

        // Generate seamless initial environment
        generateInitialEnvironment()

        // Spawn initial combat squadron
        spawnInitialSquadron()
        syncMusicContext()
        audioSystem?.playRadioMissionStart()
        updateHud()
    }

    private fun getStageNumber(empire: EmpireType): Int {
        return com.example.game.network.CampaignProgressionManager.STAGE_ORDER.indexOf(empire)
            .let { if (it >= 0) it + 1 else 1 }
    }

    /**
     * Alternates enemy helicopters/jets and Big Bosses across all 4 Empires for every finished stage/boss cycle.
     */
    fun currentEndlessCharacterEmpire(): EmpireType {
        if (gameMode != GameMode.ENDLESS_SURVIVAL) return selectedEmpire
        val order = com.example.game.network.CampaignProgressionManager.STAGE_ORDER
        val startIdx = order.indexOf(selectedEmpire).coerceAtLeast(0)
        return order[(startIdx + endlessBossesDefeated.coerceAtLeast(0)) % order.size]
    }

    fun exportCheckpoint(): com.example.game.network.SortieCheckpoint {
        val hq = enemyHeadquarters
        return com.example.game.network.SortieCheckpoint(
            empire = selectedEmpire,
            stageNumber = getStageNumber(selectedEmpire),
            playerX = player.pos.x,
            playerY = player.pos.y,
            hearts = player.hearts.coerceIn(1, player.maxHearts),
            hitsRemainingInHeart = player.hitsRemainingInHeart.coerceIn(1, player.hitsPerHeart),
            score = score,
            kills = kills,
            creditsEarned = creditsEarned,
            destroyedBarracksIds = allBarracks.filter { it.isDestroyed }.map { it.id }.toSet(),
            bossSpawned = bossSpawned,
            bossDefeated = hq?.isBossDefeated == true,
            bossHitsRemaining = activeBoss?.bossHitsRemaining ?: if (hq?.isBossDefeated == true) 0 else baseBossHitsForEmpire(selectedEmpire),
            hqUnlocked = hq?.isUnlocked == true,
            hqHitsRemaining = hq?.hitsRemaining ?: 1000,
            overdriveCharge = player.overdriveCharge,
            campaignWave = campaignWaveNumber.coerceAtLeast(1),
            campaignWaveEnemiesSpawned = campaignWaveEnemiesSpawned.coerceAtLeast(0),
            campaignWaveEnemiesDefeated = campaignWaveEnemiesDefeated.coerceAtLeast(0),
            campaignWaveTotalEnemies = campaignWaveTotalEnemies.coerceAtLeast(1),
            waveCooldownRemainingSec = if (bossEncounterState == BossEncounterState.WAVE_COOLDOWN) {
                bossStateTimer.coerceIn(0f, WAVE_COOLDOWN_DURATION_SEC)
            } else {
                0f
            }
        )
    }

    fun restoreFromCheckpoint(checkpoint: com.example.game.network.SortieCheckpoint) {
        if (checkpoint.empire != selectedEmpire) {
            selectedEmpire = checkpoint.empire
            resetBattle()
        }
        player.pos = Vector3D(
            checkpoint.playerX.coerceIn(minX, maxX),
            checkpoint.playerY.coerceIn(minY, maxY),
            9.5f
        )
        player.velocity = Vector3D(0f, 0f, 0f)
        player.hearts = checkpoint.hearts.coerceIn(1, player.maxHearts)
        player.hitsRemainingInHeart = checkpoint.hitsRemainingInHeart.coerceIn(1, player.hitsPerHeart)
        player.health = player.maxHealth * (player.hitsRemainingInHeart.toFloat() / player.hitsPerHeart.toFloat())
        player.overdriveCharge = checkpoint.overdriveCharge.coerceIn(0f, 100f)
        player.invulnerableTimer = 2.0f

        score = checkpoint.score
        kills = checkpoint.kills
        creditsEarned = checkpoint.creditsEarned
        isGameOver = false
        isVictory = false

        campaignWaveNumber = checkpoint.campaignWave.coerceAtLeast(1)
        campaignWaveTotalEnemies = checkpoint.campaignWaveTotalEnemies.coerceAtLeast(5)
        campaignWaveEnemiesDefeated = checkpoint.campaignWaveEnemiesDefeated.coerceIn(0, campaignWaveTotalEnemies)
        campaignWaveEnemiesSpawned = maxOf(checkpoint.campaignWaveEnemiesSpawned, campaignWaveEnemiesDefeated)

        for (b in allBarracks) {
            val allowedByServer = campaignService == null || campaignService.isBarracksDestroyed(b.id)
            if (checkpoint.destroyedBarracksIds.contains(b.id) && allowedByServer) {
                b.isDestroyed = true
                b.health = 0f
                b.hitsRemaining = 0
                b.isDiscovered = true
            }
        }
        barracksDestroyedCount = allBarracks.count { it.isDestroyed }

        enemyHeadquarters?.let { hq ->
            hq.isUnlocked = if (campaignService != null) {
                barracksDestroyedCount >= 50 && campaignService.isHeadquartersUnlocked(selectedEmpire)
            } else {
                checkpoint.hqUnlocked || barracksDestroyedCount >= 50
            }
            hq.isBossDefeated = checkpoint.bossDefeated && hq.isUnlocked
            hq.hitsRemaining = checkpoint.hqHitsRemaining.coerceIn(1, hq.maxHits)
            hq.health = hq.hitsRemaining.toFloat()
        }

        if (checkpoint.bossSpawned && !(enemyHeadquarters?.isBossDefeated ?: false) && (enemyHeadquarters?.isUnlocked == true)) {
            spawnEmpireBoss()
            val maxHits = activeBoss?.maxBossHits ?: baseBossHitsForEmpire(selectedEmpire)
            activeBoss?.bossHitsRemaining = checkpoint.bossHitsRemaining.coerceIn(1, maxHits)
            bossEncounterState = BossEncounterState.NORMAL_WAVE
            bossStateTimer = 0f
            bossAnnouncementTitle = null
            bossAnnouncementSubtitle = null
        } else if (checkpoint.waveCooldownRemainingSec > 0.05f) {
            for (e in enemies) recycleEnemy(e)
            enemies.clear()
            bossEncounterState = BossEncounterState.WAVE_COOLDOWN
            bossStateTimer = checkpoint.waveCooldownRemainingSec.coerceIn(0.1f, WAVE_COOLDOWN_DURATION_SEC)
            val secsLeft = kotlin.math.ceil(bossStateTimer.toDouble()).toInt().coerceIn(1, 4)
            bossAnnouncementTitle = "WAVE CLEAR"
            bossAnnouncementSubtitle = "NEXT WAVE IN: $secsLeft"
        } else {
            bossSpawned = checkpoint.bossSpawned && (enemyHeadquarters?.isUnlocked == true)
            bossEncounterState = BossEncounterState.NORMAL_WAVE
            bossStateTimer = 0f
            bossAnnouncementTitle = null
            bossAnnouncementSubtitle = null
        }

        camera.x = player.pos.x
        camera.y = player.pos.y + Camera3D.DEFAULT_FOLLOW_Y
        camera.z = Camera3D.DEFAULT_FOLLOW_Z
        threatAlert = ThreatAlert(
            "RESUMED STAGE ${checkpoint.stageNumber}: ${barracksDestroyedCount}/50 BARRACKS DESTROYED",
            Color(0xFF00E676),
            3.5f
        )
        syncMusicContext()
        updateHud()
    }

    fun exportEndlessCheckpoint(
        sessionId: String? = null,
        settledWaves: Set<Int> = emptySet(),
        pendingClaimWaves: Map<Int, Int> = emptyMap(),
        isRoadToMillion: Boolean = this.isRoadToMillionMode
    ): com.example.game.network.EndlessCheckpoint {
        return com.example.game.network.EndlessCheckpoint(
            currentWave = currentWave.coerceAtLeast(1),
            wavesCompleted = wavesCompleted.coerceAtLeast(0),
            activeEmpire = selectedEmpire,
            playerX = player.pos.x,
            playerY = player.pos.y,
            hearts = player.hearts.coerceIn(1, player.maxHearts),
            hitsRemainingInHeart = player.hitsRemainingInHeart.coerceIn(1, player.hitsPerHeart),
            score = score,
            kills = kills,
            confirmedCreditsEarned = creditsEarned,
            waveEnemiesDefeated = waveEnemiesDefeated.coerceIn(0, waveTotalEnemies),
            waveTotalEnemies = waveTotalEnemies.coerceAtLeast(1),
            overdriveCharge = player.overdriveCharge,
            endlessSessionId = sessionId,
            settledWaves = settledWaves,
            pendingClaimWaves = pendingClaimWaves,
            totalRegularKills = endlessTotalRegularKills,
            cycleKills = endlessCycleKills,
            bossesDefeated = endlessBossesDefeated,
            bossRotationIndex = endlessBossRotationIndex,
            bossEncounterState = bossEncounterState.name,
            activeBossHealth = activeBoss?.health ?: 0f,
            activeBossMaxHealth = activeBoss?.maxHealth ?: 0f,
            activeBossHitsRemaining = activeBoss?.bossHitsRemaining ?: 0,
            bossRewardClaimed = endlessBossRewardClaimed,
            isRoadToMillion = isRoadToMillion,
            waveCooldownRemainingSec = if (bossEncounterState == BossEncounterState.WAVE_COOLDOWN) {
                bossStateTimer.coerceIn(0f, WAVE_COOLDOWN_DURATION_SEC)
            } else {
                0f
            }
        )
    }

    fun restoreFromEndlessCheckpoint(checkpoint: com.example.game.network.EndlessCheckpoint) {
        if (gameMode != GameMode.ENDLESS_SURVIVAL) return
        currentWave = checkpoint.currentWave.coerceAtLeast(1)
        endlessCycleWaveIndex = endlessWaveInCycle(currentWave)
        wavesCompleted = checkpoint.wavesCompleted.coerceAtLeast(0)
        selectedEmpire = checkpoint.activeEmpire
        waveTotalEnemies = if (checkpoint.waveTotalEnemies > 0) {
            checkpoint.waveTotalEnemies.coerceAtLeast(1)
        } else {
            endlessEnemyCountForWave(currentWave)
        }
        waveEnemiesDefeated = checkpoint.waveEnemiesDefeated.coerceIn(0, waveTotalEnemies)
        waveEnemiesSpawned = waveEnemiesDefeated
        waveTransitionTimer = 0f
        enemySpawnTimer = 0.4f
        completedWaveNumbers.clear()
        for (w in 1 until currentWave) {
            completedWaveNumbers.add(w)
        }
        creditedWaveNumbers.clear()
        creditedWaveNumbers.addAll(checkpoint.settledWaves)

        player.pos = Vector3D(
            checkpoint.playerX.coerceIn(minX, maxX),
            checkpoint.playerY.coerceAtLeast(minY),
            9.5f
        )
        player.velocity = Vector3D(0f, 0f, 0f)
        player.hearts = checkpoint.hearts.coerceIn(1, player.maxHearts)
        player.hitsRemainingInHeart = checkpoint.hitsRemainingInHeart.coerceIn(1, player.hitsPerHeart)
        player.health = player.maxHealth * (player.hitsRemainingInHeart.toFloat() / player.hitsPerHeart.toFloat())
        player.overdriveCharge = checkpoint.overdriveCharge.coerceIn(0f, 100f)
        player.invulnerableTimer = 2.0f

        score = checkpoint.score.coerceAtLeast(0)
        endlessTotalRegularKills = maxOf(
            initialEndlessRegularKills,
            checkpoint.totalRegularKills,
            checkpoint.kills
        ).coerceAtLeast(0)
        kills = endlessTotalRegularKills
        endlessCycleKills = checkpoint.cycleKills.coerceIn(0, ENDLESS_BOSS_CYCLE_KILLS)
        endlessCycleSpawned = endlessCycleKills
        endlessBossesDefeated = maxOf(initialEndlessBossesDefeated, checkpoint.bossesDefeated).coerceAtLeast(0)
        endlessBossRotationIndex = selectedEmpire.ordinal
        endlessBossRewardClaimed = checkpoint.bossRewardClaimed
        empireMilestone250kAnnounced = endlessTotalRegularKills >= EMPIRE_ENDLESS_CHALLENGE_TARGET
        millionMilestoneAnnounced = currentAggregateChallengeKills() >= ENDLESS_CHALLENGE_TARGET
        creditsEarned = checkpoint.confirmedCreditsEarned.coerceAtLeast(0)
        isGameOver = false
        isVictory = false
        isRoadToMillionFinalBattle = false
        isRoadToMillionCompleted = false

        for (e in enemies) recycleEnemy(e)
        enemies.clear()
        for (b in bullets) recycleBullet(b)
        bullets.clear()
        rockets.clear()
        missiles.clear()
        bossBombs.clear()
        hazards.clear()
        structures.clear()
        allBarracks.clear()
        enemyHeadquarters = null
        activeBoss = null
        bossSpawned = false

        furthestGeneratedY = (player.pos.y - 30f).coerceAtLeast(-20f)
        while (furthestGeneratedY < player.pos.y + 120f) {
            generateEnvironmentChunk(furthestGeneratedY)
            furthestGeneratedY += 30f
        }

        val parsedBossState = runCatching {
            BossEncounterState.valueOf(checkpoint.bossEncounterState)
        }.getOrDefault(BossEncounterState.NORMAL_WAVE)

        when (parsedBossState) {
            BossEncounterState.INITIAL_EXPLORATION -> {
                bossEncounterState = BossEncounterState.INITIAL_EXPLORATION
                bossStateTimer = INITIAL_EXPLORATION_DURATION_SEC
                activeEndlessBossType = null
                bossAnnouncementTitle = "INITIAL EXPLORATION"
                bossAnnouncementSubtitle = "AIRSPACE CLEAR • WAVE $currentWave IN 15s (${waveTotalEnemies} HOSTILES)"
            }
            BossEncounterState.WAVE_COOLDOWN -> {
                if (endlessCycleKills >= ENDLESS_BOSS_CYCLE_KILLS) {
                    bossEncounterState = BossEncounterState.NORMAL_WAVE
                    triggerEndlessBossIntro()
                } else {
                    bossEncounterState = BossEncounterState.WAVE_COOLDOWN
                    bossStateTimer = if (checkpoint.waveCooldownRemainingSec > 0.05f) {
                        checkpoint.waveCooldownRemainingSec.coerceIn(0.1f, WAVE_COOLDOWN_DURATION_SEC)
                    } else {
                        WAVE_COOLDOWN_DURATION_SEC
                    }
                    activeEndlessBossType = null
                    val secsLeft = kotlin.math.ceil(bossStateTimer.toDouble()).toInt().coerceIn(1, 4)
                    bossAnnouncementTitle = "WAVE CLEAR"
                    bossAnnouncementSubtitle = "NEXT WAVE IN: $secsLeft"
                }
            }
            BossEncounterState.BOSS_ACTIVE -> {
                spawnEndlessBigBoss()
                activeBoss?.let { boss ->
                    if (checkpoint.activeBossHealth > 0f) {
                        boss.health = checkpoint.activeBossHealth.coerceIn(1f, boss.maxHealth)
                    }
                    if (checkpoint.activeBossHitsRemaining > 0) {
                        boss.bossHitsRemaining = checkpoint.activeBossHitsRemaining.coerceIn(1, boss.maxBossHits)
                    }
                }
                bossEncounterState = BossEncounterState.BOSS_ACTIVE
                bossAnnouncementTitle = null
                bossAnnouncementSubtitle = null
            }
            BossEncounterState.BOSS_INTRO -> {
                bossEncounterState = BossEncounterState.BOSS_INTRO
                bossStateTimer = 1.0f
                activeEndlessBossType = null
                bossAnnouncementTitle = "BIG BOSS APPROACHING"
                bossAnnouncementSubtitle = endlessThemedBossName(selectedEmpire)
            }
            BossEncounterState.BOSS_DEFEATED, BossEncounterState.NEXT_WAVE -> {
                endlessCycleKills = 0
                endlessCycleSpawned = 0
                bossEncounterState = BossEncounterState.NEXT_WAVE
                bossStateTimer = NEXT_WAVE_EXPLORATION_SEC
                activeEndlessBossType = null
                bossAnnouncementTitle = "FREE EXPLORATION"
                val secsLeft = kotlin.math.ceil(bossStateTimer.toDouble()).toInt().coerceAtLeast(1)
                bossAnnouncementSubtitle = "NEXT CYCLE #${endlessBossesDefeated + 1} IN ${secsLeft}s • 100 HOSTILES"
            }
            BossEncounterState.NORMAL_WAVE -> {
                if (endlessCycleKills >= ENDLESS_BOSS_CYCLE_KILLS) {
                    bossEncounterState = BossEncounterState.NORMAL_WAVE
                    triggerEndlessBossIntro()
                } else {
                    bossEncounterState = BossEncounterState.NORMAL_WAVE
                    activeEndlessBossType = null
                    bossAnnouncementTitle = null
                    bossAnnouncementSubtitle = null
                    spawnEndlessWaveGroup(maxGroupSize = FORMATION_SLOT_COUNT)
                }
            }
        }

        camera.x = player.pos.x
        camera.y = player.pos.y + Camera3D.DEFAULT_FOLLOW_Y
        camera.z = Camera3D.DEFAULT_FOLLOW_Z
        camera.resetZoom()
        threatAlert = ThreatAlert(
            "RESUMED ${selectedEmpire.name} WAVE $currentWave // $endlessTotalRegularKills / $EMPIRE_ENDLESS_CHALLENGE_TARGET",
            Color(0xFF00E676),
            3.5f
        )
        syncMusicContext()
        updateHud()
    }

    fun applyEndlessWaveCredits(waveNumber: Int, awardedCredits: Int) {
        if (awardedCredits > 0 && creditedWaveNumbers.add(waveNumber)) {
            creditsEarned += awardedCredits
            updateHud()
        }
    }

    fun updateEndlessMetadata(bestWave: Int, bestScore: Int, syncStatus: EndlessSyncStatus) {
        endlessBestWave = maxOf(endlessBestWave, bestWave)
        endlessBestScore = maxOf(endlessBestScore, bestScore)
        endlessSyncStatus = syncStatus
        updateHud()
    }

    /**
     * Restores all 5 Main Hearts (50 hits) after watching a Rewarded Ad so player continues seamlessly.
     */
    fun continueAfterAdReward() {
        player.restoreAllHearts()
        bullets.removeAll { !it.isPlayer && (it.pos - player.pos).length() < 32f }
        missiles.removeAll { it.isEnemy && (it.pos - player.pos).length() < 32f }
        isGameOver = false
        threatAlert = ThreatAlert("AD CONTINUE: +5 HEARTS RESTORED! PRESS ATTACK!", Color(0xFF00E676), 3.8f)
        updateHud()
    }

    private fun currentCombatWaveTier(): Int {
        if (activeBoss != null || bossEncounterState == BossEncounterState.BOSS_INTRO || bossEncounterState == BossEncounterState.BOSS_ACTIVE) {
            return 6
        }
        if (gameMode == GameMode.ENDLESS_SURVIVAL) {
            return when (endlessCycleWaveIndex) {
                1, 2 -> 1
                3, 4 -> 2
                5, 6 -> 3
                7, 8, 9 -> 4
                else -> 5
            }
        }
        return when {
            barracksDestroyedCount >= 50 || enemyHeadquarters?.isUnlocked == true -> 6
            barracksDestroyedCount >= 36 -> 5
            barracksDestroyedCount >= 27 -> 4
            barracksDestroyedCount >= 18 -> 3
            barracksDestroyedCount >= 9 -> 2
            else -> 1
        }
    }

    private fun stageWaveLabelFor(waveTier: Int): String = when (waveTier) {
        1 -> "WAVE 1: DISTANT RECON"
        2 -> "WAVE 2: STAGGERED HELOS"
        3 -> "WAVE 3: FIGHTER INTERCEPT"
        4 -> "WAVE 4: COMBINED ASSAULT"
        5 -> "WAVE 5: HEAVY & MINI-BOSS"
        else -> if (isFinalBattleActive()) "WAVE 6: FINAL BOSS BATTLE" else "WAVE 6: BIG BOSS BATTLE"
    }

    private fun isFinalBattleActive(): Boolean {
        return (activeBoss?.isFinalBoss == true) ||
            isRoadToMillionFinalBattle ||
            (gameMode == GameMode.CAMPAIGN && selectedEmpire == EmpireType.HUMAN && (enemyHeadquarters?.isUnlocked == true || bossSpawned))
    }

    private fun enforceDistantSpawnPosition(
        rawX: Float,
        rawY: Float,
        minAheadY: Float = DISTANT_SPAWN_MIN_AHEAD_Y
    ): Pair<Float, Float> {
        var safeX = rawX.coerceIn(minX + 5f, maxX - 5f)
        var safeY = rawY
        val dy = safeY - player.pos.y
        val dx = safeX - player.pos.x
        if (dy < minAheadY && kotlin.math.abs(dx) < DISTANT_SPAWN_FLANK_X) {
            val targetAheadY = player.pos.y + minAheadY + (Math.random().toFloat() * 8f)
            if (gameMode == GameMode.CAMPAIGN && targetAheadY > maxY - 6f) {
                val side = if (dx >= 0f) 1f else -1f
                safeX = (player.pos.x + side * DISTANT_SPAWN_FLANK_X).coerceIn(minX + 5f, maxX - 5f)
                safeY = (player.pos.y + 34f).coerceAtMost(maxY - 4f)
            } else {
                safeY = targetAheadY
            }
        }
        return safeX to if (gameMode == GameMode.ENDLESS_SURVIVAL) safeY.coerceAtLeast(minY) else safeY.coerceIn(minY, maxY - 4f)
    }

    private fun spawnInitialSquadron() {
        if (gameMode == GameMode.ENDLESS_SURVIVAL) {
            if (endlessCycleKills >= ENDLESS_BOSS_CYCLE_KILLS) {
                triggerEndlessBossIntro()
                return
            }
            if (bossEncounterState == BossEncounterState.NORMAL_WAVE) {
                spawnEndlessWaveGroup(maxGroupSize = FORMATION_SLOT_COUNT)
            }
        } else {
            // Distant staggered incoming Wave 1 squadron entering from forward boundary across full width
            val anchorY = player.pos.y + DISTANT_SPAWN_MIN_AHEAD_Y
            spawnSeparatedAirEnemy(EnemyCategory.ATTACK_HELICOPTER, FORMATION_SLOT_OFFSETS_X[0], anchorY + 2f, alerted = true, formationSlot = 0, formationPattern = "${selectedEmpire.name}_VANGUARD", incomingEntrySec = 0.55f, formationRow = 0, laneAnchorX = FORMATION_SLOT_OFFSETS_X[0])
            spawnSeparatedAirEnemy(EnemyCategory.ATTACK_HELICOPTER, FORMATION_SLOT_OFFSETS_X[1], anchorY + 18f, alerted = true, formationSlot = 1, formationPattern = "${selectedEmpire.name}_VANGUARD", incomingEntrySec = 0.85f, formationRow = 1, laneAnchorX = FORMATION_SLOT_OFFSETS_X[1])
            spawnSeparatedAirEnemy(EnemyCategory.ATTACK_HELICOPTER, FORMATION_SLOT_OFFSETS_X[2], anchorY + 2f, alerted = true, formationSlot = 2, formationPattern = "${selectedEmpire.name}_VANGUARD", incomingEntrySec = 0.65f, formationRow = 0, laneAnchorX = FORMATION_SLOT_OFFSETS_X[2])
            spawnSeparatedAirEnemy(EnemyCategory.ATTACK_HELICOPTER, FORMATION_SLOT_OFFSETS_X[3], anchorY + 18f, alerted = true, formationSlot = 3, formationPattern = "${selectedEmpire.name}_VANGUARD", incomingEntrySec = 0.95f, formationRow = 1, laneAnchorX = FORMATION_SLOT_OFFSETS_X[3])
            spawnSeparatedAirEnemy(EnemyCategory.FIGHTER_AIRCRAFT, FORMATION_SLOT_OFFSETS_X[4], anchorY + 14f, alerted = true, formationSlot = 4, formationPattern = "${selectedEmpire.name}_INTERCEPT", incomingEntrySec = 0.72f, formationRow = 0, laneAnchorX = FORMATION_SLOT_OFFSETS_X[4])
            campaignWaveEnemiesSpawned = maxOf(campaignWaveEnemiesSpawned + 5, enemies.size)
            campaignWaveTotalEnemies = maxOf(campaignWaveTotalEnemies, campaignWaveEnemiesSpawned)
            audioSystem?.playRadioEnemyDetection()
        }
    }

    fun update(delta: Float) {
        if (isPaused || isGameOver || isVictory) return
        val safeDelta = if (delta.isFinite()) delta.coerceIn(0.0001f, 0.16f) else 0.016f
        updateStep(safeDelta)
    }

    private fun updateStep(safeDelta: Float) {
        lastStepDelta = safeDelta
        gameTime += safeDelta
        squadronPhaseClock += safeDelta
        missionProgress = if (gameMode == GameMode.ENDLESS_SURVIVAL) {
            (waveEnemiesDefeated.toFloat() / waveTotalEnemies.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
        } else {
            (barracksDestroyedCount / 50f).coerceIn(0f, 1f)
        }

        // Cooldown / flash timers
        if (player.invulnerableTimer > 0f) player.invulnerableTimer = (player.invulnerableTimer - safeDelta).coerceAtLeast(0f)
        if (player.hitFlashTimer > 0f) player.hitFlashTimer = (player.hitFlashTimer - safeDelta).coerceAtLeast(0f)
        if (player.flareActiveTimer > 0f) player.flareActiveTimer = (player.flareActiveTimer - safeDelta).coerceAtLeast(0f)
        if (player.overdriveBeamTimer > 0f) player.overdriveBeamTimer = (player.overdriveBeamTimer - safeDelta).coerceAtLeast(0f)

        allBarracks.forEach { b ->
            if (b.hitFlashTimer > 0f) b.hitFlashTimer = (b.hitFlashTimer - safeDelta).coerceAtLeast(0f)
        }
        enemyHeadquarters?.let { hq ->
            if (hq.hitFlashTimer > 0f) hq.hitFlashTimer = (hq.hitFlashTimer - safeDelta).coerceAtLeast(0f)
        }

        // Big Boss remains inside Main Headquarters until all 50 barracks are destroyed
        // AND the player triggers the HQ Warning Danger Zone!
        enemyHeadquarters?.let { hq ->
            if (!hq.isDestroyed) {
                val distToHq = kotlin.math.hypot(player.pos.x - hq.pos.x, player.pos.y - hq.pos.y)
                val inDangerZone = distToHq <= HQ_DANGER_ZONE_RADIUS || player.pos.y >= hq.pos.y - HQ_DANGER_ZONE_RADIUS
                if (inDangerZone) {
                    if (!hq.isDangerZoneTriggered) {
                        hq.isDangerZoneTriggered = true
                        if (!hq.isUnlocked) {
                            threatAlert = ThreatAlert(
                                "WARNING: HQ DANGER ZONE! CLEAR ALL 50 BARRACKS (${barracksDestroyedCount}/50)",
                                Color(0xFFFF9100),
                                4.0f
                            )
                        }
                        spawnHqPerimeterDefense(hq)
                    }
                    // Heavy HQ garrison patrols while HQ stands (paused during wave cooldowns)
                    hqGuardSpawnTimer -= safeDelta
                    if (hqGuardSpawnTimer <= 0f && enemies.size < MAX_ACTIVE_ENEMIES && bossEncounterState == BossEncounterState.NORMAL_WAVE) {
                        hqGuardSpawnTimer = 4.2f
                        spawnHqPerimeterDefense(hq)
                    }
                    // Deploy Boss from Main HQ once all 50 barracks are cleared!
                    if (hq.isUnlocked && !hq.isBossDefeated && !bossSpawned && activeBoss == null) {
                        spawnEmpireBoss()
                    }
                }
            }
        }

        // 1. Update 4-Directional Player Movement + Automatic Forward Scroll
        updatePlayerMovement(safeDelta)

        // 2. Camera tracking with velocity look-ahead (respecting tactical camera shake toggle)
        if (!isScreenShakeEnabled) {
            camera.screenShake = 0f
        }
        camera.updateFollow(
            player.pos.x,
            player.pos.y,
            safeDelta,
            player.velocity.x,
            player.velocity.y,
            player.pos.z,
            player.velocity.z
        )

        // 3. Rotor spin animations
        player.mainRotorAngle = (player.mainRotorAngle + 38.0f * safeDelta) % (kotlin.math.PI.toFloat() * 2f)
        player.tailRotorAngle = (player.tailRotorAngle + 48.0f * safeDelta) % (kotlin.math.PI.toFloat() * 2f)

        // 4. Weapons processing (Machine guns, Rockets, Missiles, Flares, Overdrive)
        updateWeapons(safeDelta)

        // 5. Update Target-Lock system
        updateTargetLock(safeDelta)

        // 6. Progressive Endless Environment & Hazards
        updateEnvironment(safeDelta)

        // 6b. Unified Wave Cooldown & Endless Boss Encounter State Machine
        if (gameMode == GameMode.ENDLESS_SURVIVAL) {
            updateEndlessBossStateMachine(safeDelta)
        } else if (bossEncounterState == BossEncounterState.WAVE_COOLDOWN) {
            updateCampaignWaveCooldown(safeDelta)
        }

        // 7. Enemy AI & Spawner
        updateEnemies(safeDelta)

        // 8. Boss AI
        updateBoss(safeDelta)

        // 9. Projectile Physics
        updateProjectiles(safeDelta)

        // 10. Collision Detection
        checkCollisions()

        // 11. Particle lifecycles
        updateParticles(safeDelta)

        // 12. Threat alerts
        threatAlert?.let {
            it.timer -= safeDelta
            if (it.timer <= 0f) {
                threatAlert = null
            }
        }

        hudSyncTimer += safeDelta
        if (hudSyncTimer >= HUD_SYNC_INTERVAL || isGameOver || isVictory) {
            hudSyncTimer = 0f
            updateHud()
        }
    }

    private fun spawnHqPerimeterDefense(hq: EnemyHeadquarters) {
        if (enemies.size >= MAX_ACTIVE_ENEMIES) return
        val baseY = maxOf(hq.pos.y - 14f, player.pos.y + DISTANT_SPAWN_MIN_AHEAD_Y)
        spawnSeparatedAirEnemy(EnemyCategory.ATTACK_HELICOPTER, hq.pos.x - 24f, baseY, alerted = true)
        spawnSeparatedAirEnemy(EnemyCategory.ATTACK_HELICOPTER, hq.pos.x + 24f, baseY, alerted = true)
        spawnSeparatedAirEnemy(EnemyCategory.FIGHTER_AIRCRAFT, hq.pos.x - 12f, baseY + 10f, alerted = true)
        spawnSeparatedAirEnemy(EnemyCategory.FIGHTER_AIRCRAFT, hq.pos.x + 12f, baseY + 12f, alerted = true)
    }

    /**
     * Universal Smooth Delta-Time Flight Navigation:
     * - Left and Right NEVER rotate the helicopter heading (nose strictly +Y).
     * - Slightly softened acceleration with fast directional response and smooth deceleration.
     * - Frame-rate independent delta-time trapezoidal integration across mobile refresh rates.
     */
    private fun updatePlayerMovement(delta: Float) {
        var inputX = joystickInputX.coerceIn(-1f, 1f)
        var inputY = joystickInputY.coerceIn(-1f, 1f)

        if (isLeftPressed) inputX -= 1f
        if (isRightPressed) inputX += 1f
        if (isUpPressed) inputY += 1f
        if (isDownPressed) inputY -= 1f

        val inputLen = kotlin.math.sqrt(inputX * inputX + inputY * inputY)
        val dirX: Float
        val dirY: Float
        if (inputLen > 1f) {
            dirX = inputX / inputLen
            dirY = inputY / inputLen
        } else if (inputLen > 0.001f) {
            dirX = inputX
            dirY = inputY
        } else {
            dirX = 0f
            dirY = 0f
        }

        val effectiveMaxSpeed = player.flightSpeed
        val targetVelX = dirX * effectiveMaxSpeed
        val targetVelY = if (dirY > 0f) {
            dirY * effectiveMaxSpeed
        } else if (dirY < 0f) {
            dirY * (effectiveMaxSpeed * 0.92f)
        } else {
            0f
        }

        val prevVelX = player.velocity.x
        val prevVelY = player.velocity.y

        val reversingX = dirX * prevVelX < -0.1f
        val reversingY = dirY * prevVelY < -0.1f
        val accelRateX = if (reversingX) 22.0f else 13.0f
        val accelAlphaX = 1f - kotlin.math.exp(-accelRateX * delta)
        val decelAlpha = 1f - kotlin.math.exp(-15.5f * delta)

        if (dirX != 0f) {
            player.velocity.x += (targetVelX - player.velocity.x) * accelAlphaX
        } else {
            player.velocity.x *= (1f - decelAlpha)
            if (kotlin.math.abs(player.velocity.x) < 0.12f) {
                player.velocity.x = 0f
            }
        }

        if (dirY != 0f) {
            val accelRateY = when {
                reversingY -> 22.0f
                dirY < 0f -> 14.5f
                else -> 13.0f
            }
            val accelAlphaY = 1f - kotlin.math.exp(-accelRateY * delta)
            player.velocity.y += (targetVelY - player.velocity.y) * accelAlphaY
        } else {
            player.velocity.y *= (1f - decelAlpha)
            if (kotlin.math.abs(player.velocity.y) < 0.12f) {
                player.velocity.y = 0f
            }
        }

        // Frame-rate consistent integration + continuous delta-time automatic forward scrolling
        val stepVelX = if (reversingX) player.velocity.x else (prevVelX + player.velocity.x) * 0.5f
        val stepVelY = if (reversingY) player.velocity.y else (prevVelY + player.velocity.y) * 0.5f
        player.pos.x += stepVelX * delta
        player.pos.y += stepVelY * delta

        val autoScrollStep = AUTO_SCROLL_SPEED * delta
        if (gameMode == GameMode.ENDLESS_SURVIVAL) {
            player.pos.y += autoScrollStep
        } else {
            val scrollCeilingY = (enemyHeadquarters?.pos?.y?.minus(42f) ?: (maxY - 24f)).coerceAtMost(maxY - 24f)
            if (player.pos.y < scrollCeilingY) {
                player.pos.y = minOf(scrollCeilingY, player.pos.y + autoScrollStep)
            }
        }

        // Open-world boundary clamping (unbounded +Y in Endless Survival)
        player.pos.x = player.pos.x.coerceIn(minX, maxX)
        player.pos.y = if (gameMode == GameMode.ENDLESS_SURVIVAL) {
            player.pos.y.coerceAtLeast(minY)
        } else {
            player.pos.y.coerceIn(minY, maxY)
        }

        // Bounded dynamic flight altitude kept aligned with or slightly below enemy aircraft and Big Boss
        val hoverBob = if (inputLen <= 0.001f) sin(gameTime * 2.0f) * 0.10f else 0f
        val targetZ = (9.5f + (if (dirY >= 0f) dirY * 1.65f else dirY * 1.4f) + kotlin.math.abs(dirX) * 0.15f + hoverBob)
            .coerceIn(7.8f, 11.2f)
        val zDiff = targetZ - player.pos.z
        val desiredVelZ = (zDiff * 3.2f).coerceIn(-5.5f, 5.5f)
        val velZSmooth = 1f - kotlin.math.exp(-7.0f * delta)
        player.velocity.z += (desiredVelZ - player.velocity.z) * velZSmooth
        player.pos.z = (player.pos.z + player.velocity.z * delta).coerceIn(7.5f, 11.4f)

        // Banking roll on strafe (left input banks left wing down -> positive rollAngle)
        val targetRoll = -dirX * maxBankAngleRad
        player.rollAngle += (targetRoll - player.rollAngle) * (1f - kotlin.math.exp(-12.0f * delta))

        // Pitch tilt on forward/backward flight
        val targetPitch = dirY * maxPitchAngleRad
        player.pitchAngle += (targetPitch - player.pitchAngle) * (1f - kotlin.math.exp(-10.0f * delta))
    }

    private fun updateWeapons(delta: Float) {
        mgCooldownTimer = (mgCooldownTimer - delta).coerceAtLeast(0f)
        muzzleFlashTimer = (muzzleFlashTimer - delta).coerceAtLeast(0f)
        player.activeMuzzleFlash = muzzleFlashTimer > 0f

        // 1. Automatic Machine Gun (disabled by default; only runs if explicitly enabled in Settings/test)
        if (player.isAutoFiring && !isPaused) {
            player.mgTimer += delta
            if (mgCooldownTimer <= 0f || player.mgTimer >= player.mgFireRate) {
                fireManualBullets(respectFireRate = false)
            }
        }

        // 2. Shield Regeneration: Recharges slowly when not under immediate fire
        if (player.shield < player.maxShield && player.health > 0f) {
            val rechargeRate = 6.0f + (player.upgrades.defenseLevel * 2.0f)
            player.shield = kotlin.math.min(player.maxShield, player.shield + delta * rechargeRate)
        }

        // 3. Unlimited Manual Rocket System (no cooldown blocking, no ammo depletion, never auto-fires)
        player.rocketCooldownTimer = 0f
        player.rocketAmmo = player.maxRocketAmmo
        rocketRechargeTimer = 0f

        // 4. Guided Missile Cooldown & Reliable Deterministic Auto-Recharge
        if (player.missileTimer > 0f) {
            player.missileTimer = (player.missileTimer - delta).coerceAtLeast(0f)
        }
        if (player.missileAmmo < player.maxMissileAmmo) {
            missileRechargeTimer += delta
            if (missileRechargeTimer >= 2.2f) {
                missileRechargeTimer = 0f
                player.missileAmmo = (player.missileAmmo + 1).coerceAtMost(player.maxMissileAmmo)
            }
        } else {
            missileRechargeTimer = 0f
        }

        // 5. Countermeasure Flares Cooldown (Auto-Recharges every 7.5s)
        if (player.flareCooldownTimer > 0f) {
            player.flareCooldownTimer = (player.flareCooldownTimer - delta).coerceAtLeast(0f)
        }

        // 6. Overdrive Plasma Cannon Auto-Charge (+3.5%/sec + combat hits)
        if (player.overdriveCharge < 100f) {
            player.overdriveCharge = (player.overdriveCharge + delta * 3.5f).coerceAtMost(100f)
        }
    }

    /**
     * Tactical Weapon 1: Chaff / EMP Countermeasure Flares — intercepts incoming enemy bullets & missiles.
     */
    fun activateFlareCountermeasure() {
        if (player.flareCooldownTimer > 0f || isPaused || isGameOver || isVictory) return
        player.flareCooldownTimer = player.flareCooldownMax
        player.flareActiveTimer = 1.4f
        player.invulnerableTimer = kotlin.math.max(player.invulnerableTimer, 1.2f)

        bullets.removeAll { !it.isPlayer && (it.pos - player.pos).length() < 28f }
        rockets.removeAll {
            val intercepted = it.isEnemy && (it.pos - player.pos).length() < 32f
            if (intercepted) {
                createExplosion(it.pos, Color(0xFF00E5FF), count = 8, speed = 7f)
            }
            intercepted
        }
        missiles.removeAll {
            val intercepted = it.isEnemy && (it.pos - player.pos).length() < 32f
            if (intercepted) {
                createExplosion(it.pos, Color(0xFF00E5FF), count = 8, speed = 7f)
            }
            intercepted
        }

        // Disrupt nearby aerial threats & deflect incoming homing bombs
        for (bomb in bossBombs) {
            if ((bomb.pos - player.pos).length() < 30f) {
                bomb.isHomingActive = false
            }
        }
        for (enemy in enemies) {
            if ((enemy.pos - player.pos).length() < 26f) {
                enemy.attackTimer = -1.5f
                enemy.rocketAttackTimer = (enemy.rocketAttackTimer - 1.5f).coerceAtLeast(0f)
                enemy.bombAttackTimer = (enemy.bombAttackTimer - 1.5f).coerceAtLeast(0f)
                enemy.hitFlashTimer = 0.2f
            }
        }

        createExplosion(player.pos, Color(0xFFFFD600), count = 24, speed = 12f)
        createExplosion(player.pos, Color(0xFF00E5FF), count = 16, speed = 10f)
        audioSystem?.playPlasmaCharge()
        threatAlert = ThreatAlert("FLARE COUNTERMEASURES DEPLOYED — MISSILES DEFLECTED!", Color(0xFF00E5FF), 2.2f)
        updateHud()
    }

    /**
     * Tactical Weapon 2: Overdrive Plasma Cannon — unleashes high-impact piercing bolts.
     */
    fun activateOverdriveBeam() {
        if (player.overdriveCharge < 100f || isPaused || isGameOver || isVictory) return
        player.overdriveCharge = 0f
        player.overdriveBeamTimer = 0.85f
        camera.screenShake = 3.5f
        audioSystem?.playPlasmaCharge()

        val offsets = listOf(-4.2f, -2.1f, 0f, 2.1f, 4.2f)
        for (xOff in offsets) {
            val origin = Vector3D(player.pos.x + xOff, player.pos.y + 4.2f, player.pos.z - 0.1f)
            addBullet(
                obtainBullet(
                    pos = origin,
                    velocity = Vector3D(xOff * 1.4f, 88.0f, 0f),
                    damage = player.mgDamage * 3.8f,
                    isPlayer = true,
                    life = 2.0f,
                    isPlayerPlasma = true
                )
            )
        }
        createExplosion(Vector3D(player.pos.x, player.pos.y + 3f, player.pos.z), Color(0xFF00E5FF), count = 18, speed = 8f)
        threatAlert = ThreatAlert("OVERDRIVE PLASMA CANNON FIRED!", Color(0xFF00E5FF), 2.0f)
        updateHud()
    }

    /**
     * Target-Lock Guided Missile Acquisition System
     */
    private fun updateTargetLock(delta: Float) {
        // Find best target in forward cone (boss or closest high-priority enemy) within radar range without allocating temporary lists
        val boss = activeBoss
        val candidateId: String? = if (boss != null) {
            boss.id
        } else {
            val maxDistSq = player.radarRange * player.radarRange
            var bestId: String? = null
            var bestDistSq = Float.MAX_VALUE
            for (enemy in enemies) {
                if (enemy.pos.y > player.pos.y) {
                    val dx = enemy.pos.x - player.pos.x
                    val dy = enemy.pos.y - player.pos.y
                    val dz = enemy.pos.z - player.pos.z
                    val dSq = dx * dx + dy * dy + dz * dz
                    if (dSq <= maxDistSq && dSq < bestDistSq) {
                        bestDistSq = dSq
                        bestId = enemy.id
                    }
                }
            }
            bestId
        }

        if (candidateId != null) {
            if (player.lockedTargetId == candidateId) {
                val lockSpeed = 2.0f + (player.upgrades.radarLevel * 0.5f)
                player.lockProgress = (player.lockProgress + delta * lockSpeed).coerceAtMost(1.0f)
                if (player.lockProgress >= 1.0f && Math.random() < 0.05) {
                    audioSystem?.playTargetLockBeep()
                }
            } else {
                player.lockedTargetId = candidateId
                player.lockProgress = 0.2f
            }
        } else {
            player.lockedTargetId = null
            player.lockProgress = 0f
        }
    }

    /**
     * Manual Normal Bullet Fire: Twin electric-cyan autocannon salvo fired cleanly on demand.
     */
    fun fireManualBullets(respectFireRate: Boolean = false) {
        if (isPaused || isGameOver || isVictory) return
        if (respectFireRate && mgCooldownTimer > 0f) return

        player.mgTimer = 0f
        mgCooldownTimer = player.mgFireRate
        muzzleFlashTimer = 0.06f
        player.activeMuzzleFlash = true

        val leftMuzzle = Vector3D(player.pos.x - 2.2f, player.pos.y + 4.0f, player.pos.z - 0.1f)
        val rightMuzzle = Vector3D(player.pos.x + 2.2f, player.pos.y + 4.0f, player.pos.z - 0.1f)
        val bulletSpeed = 75.0f
        val dmg = player.mgDamage
        val laneVz = computePlayerBulletElevationVz(bulletSpeed)

        addBullet(obtainBullet(leftMuzzle, Vector3D(0f, bulletSpeed, laneVz), damage = dmg, isPlayer = true))
        addBullet(obtainBullet(rightMuzzle, Vector3D(0f, bulletSpeed, laneVz), damage = dmg, isPlayer = true))
        audioSystem?.playMachineGun()
    }

    private fun computePlayerBulletElevationVz(bulletSpeed: Float): Float {
        val boss = activeBoss
        if (boss != null && boss.pos.y > player.pos.y && kotlin.math.abs(boss.pos.x - player.pos.x) <= 16.0f) {
            val dy = (boss.pos.y - player.pos.y).coerceAtLeast(8f)
            val travelSec = dy / bulletSpeed
            return ((boss.pos.z - player.pos.z) / travelSec).coerceIn(-12f, 16f)
        }
        var bestEnemy: EnemyTarget? = null
        var bestDistY = Float.MAX_VALUE
        for (enemy in enemies) {
            val dy = enemy.pos.y - player.pos.y
            if (dy > 2f && dy < bestDistY && kotlin.math.abs(enemy.pos.x - player.pos.x) <= 11.0f) {
                bestDistY = dy
                bestEnemy = enemy
            }
        }
        val target = bestEnemy ?: return 0f
        val travelSec = bestDistY.coerceAtLeast(8f) / bulletSpeed
        return ((target.pos.z - player.pos.z) / travelSec).coerceIn(-10f, 14f)
    }

    private fun aimEnemyProjectileVelocity(
        origin: Vector3D,
        target: Vector3D,
        speed: Float,
        spreadX: Float = 0f
    ): Vector3D {
        val baseDir = (target - origin).normalized()
        val spreadDir = if (spreadX != 0f) {
            Vector3D(baseDir.x + spreadX, baseDir.y, baseDir.z).normalized()
        } else {
            baseDir
        }
        return spreadDir * speed
    }

    /**
     * Manual Unlimited Multiple Rocket Launcher (MRL): Fires strictly on manual press with zero
     * cooldown blocking and zero ammunition depletion. Launches 4 homing rockets distributed across live threats.
     */
    fun launchRocketBarrage() {
        if (isPaused || isGameOver || isVictory) return

        player.rocketCooldownTimer = 0f
        player.rocketAmmo = player.maxRocketAmmo
        camera.screenShake = 2.0f
        audioSystem?.playRocketLaunch()

        // Acquire priority homing targets (active boss, locked target, and nearest forward aerial threats)
        val homingTargets = mutableListOf<String>()
        activeBoss?.let { homingTargets.add(it.id) }
        player.lockedTargetId?.let { lockedId ->
            if (!homingTargets.contains(lockedId) && enemies.any { it.id == lockedId }) {
                homingTargets.add(lockedId)
            }
        }
        val nearestForwardEnemies = enemies
            .filter { it.pos.y >= player.pos.y - 6f }
            .sortedBy { (it.pos - player.pos).length() }
        for (enemy in nearestForwardEnemies) {
            if (!homingTargets.contains(enemy.id)) {
                homingTargets.add(enemy.id)
            }
        }

        val spreads = listOf(-3.0f, -1.0f, 1.0f, 3.0f)
        for ((idx, spread) in spreads.withIndex()) {
            val podOffset = Vector3D(player.pos.x + (spread * 0.9f), player.pos.y + 2.8f, player.pos.z - 0.2f)
            val assignedTargetId = if (homingTargets.isNotEmpty()) {
                homingTargets[idx % homingTargets.size]
            } else {
                null
            }
            val rocket = RocketCluster(
                id = UUID.randomUUID().toString(),
                pos = podOffset,
                velocity = Vector3D(spread * 1.5f, 26.0f, 0f),
                damage = player.rocketDamage,
                splashRadius = 4.5f,
                life = 3.0f,
                targetId = assignedTargetId,
                isEnemy = false,
                homingTurnRate = 5.6f,
                maxSpeed = 46f
            )
            addRocket(rocket)
            createExplosion(podOffset, Color(0xFFFFD600), count = 4, speed = 3f)
        }
        updateHud()
    }

    /**
     * Target-Lock Guided Missiles: Launches dual homing Hellfire missiles
     */
    fun launchMissiles() {
        if (player.missileTimer > 0f || player.missileAmmo < 2 || isPaused || isGameOver || isVictory) return

        player.missileAmmo -= 2
        player.missileTimer = player.missileCooldown
        camera.screenShake = 3.0f
        audioSystem?.playMissileLaunch()

        val targetId = player.lockedTargetId

        val leftPod = Vector3D(player.pos.x - 4.2f, player.pos.y + 2.4f, player.pos.z - 0.3f)
        val rightPod = Vector3D(player.pos.x + 4.2f, player.pos.y + 2.4f, player.pos.z - 0.3f)

        val dmg = player.missileDamage
        addMissile(GuidedMissile(UUID.randomUUID().toString(), leftPod, Vector3D(-2.5f, 22.0f, 0f), targetId, damage = dmg))
        addMissile(GuidedMissile(UUID.randomUUID().toString(), rightPod, Vector3D(2.5f, 22.0f, 0f), targetId, damage = dmg))

        createExplosion(leftPod, Color(0xFFFF6D00), count = 8, speed = 5f)
        createExplosion(rightPod, Color(0xFFFF6D00), count = 8, speed = 5f)
        updateHud()
    }

    /**
     * AI implementation for the 8 Enemy Types with Medium -> Hard progression scaling
     * and Territory Proximity Alertness.
     */
    private fun updateEnemies(delta: Float) {
        val diff = difficultyFactor // 0.0 -> 1.0
        val fireRateScale = 1.0f - (diff * 0.40f)
        val speedScale = 1.0f + (diff * 0.35f)
        val dmgMult = currentWaveDamageMultiplier

        val combatWaveTier = currentCombatWaveTier()
        if (combatWaveTier > lastAnnouncedCombatWave && gameMode == GameMode.CAMPAIGN && activeBoss == null) {
            lastAnnouncedCombatWave = combatWaveTier
            audioSystem?.playRadioWaveTransition()
            threatAlert = ThreatAlert("${selectedEmpire.name} ${stageWaveLabelFor(combatWaveTier)}", selectedEmpire.primaryColor, 3.0f)
        }

        if (gameMode == GameMode.ENDLESS_SURVIVAL) {
            val activeLimit = endlessMaxActiveEnemies.coerceIn(1, MAX_ACTIVE_ENEMIES)
            val canSpawnCycleEnemy = bossEncounterState == BossEncounterState.NORMAL_WAVE &&
                activeBoss == null &&
                !bossSpawned &&
                waveEnemiesSpawned < waveTotalEnemies &&
                (waveEnemiesDefeated + enemies.size) < waveTotalEnemies &&
                endlessCycleSpawned < ENDLESS_BOSS_CYCLE_KILLS &&
                (endlessCycleKills + enemies.size) < ENDLESS_BOSS_CYCLE_KILLS
            if (canSpawnCycleEnemy && enemies.size < activeLimit) {
                enemySpawnTimer -= delta
                if (enemySpawnTimer <= 0f) {
                    enemySpawnTimer = (endlessSpawnIntervalSec * (1f - diff * 0.35f)).coerceAtLeast(0.30f)
                    spawnEndlessWaveGroup(maxGroupSize = FORMATION_SLOT_COUNT)
                }
            }
        } else {
            // Campaign progressive multi-wave spawner (paused during 4.0s WAVE_COOLDOWN)
            val canSpawnCampaignEnemy = bossEncounterState == BossEncounterState.NORMAL_WAVE &&
                enemies.size < 8 &&
                activeBoss == null &&
                (campaignWaveEnemiesDefeated + enemies.size) < campaignWaveTotalEnemies
            if (canSpawnCampaignEnemy) {
                enemySpawnTimer -= delta
                if (enemySpawnTimer <= 0f) {
                    enemySpawnTimer = (2.1f - (diff * 0.95f)).coerceAtLeast(0.85f)
                    spawnProgressiveEnemy()
                }
            }
        }

        if (enemies.any { it.category == EnemyCategory.ATTACK_HELICOPTER && (it.pos - player.pos).length() < 68f }) {
            audioSystem?.playEnemyRotor()
        }

        val it = enemies.iterator()
        val peacefulPhase = isEndlessPeacefulPhase()
        while (it.hasNext()) {
            val enemy = it.next()
            enemy.strafePhase += delta
            if (enemy.incomingEntryTimer > 0f) enemy.incomingEntryTimer = (enemy.incomingEntryTimer - delta).coerceAtLeast(0f)
            if (enemy.hitFlashTimer > 0f) enemy.hitFlashTimer = (enemy.hitFlashTimer - delta).coerceAtLeast(0f)
            if (enemy.dodgeTimer > 0f) enemy.dodgeTimer = (enemy.dodgeTimer - delta).coerceAtLeast(0f)
            if (enemy.evadeCooldownTimer > 0f) enemy.evadeCooldownTimer = (enemy.evadeCooldownTimer - delta).coerceAtLeast(0f)

            val dx = player.pos.x - enemy.pos.x
            val dy = player.pos.y - enemy.pos.y
            val distToPlayer = kotlin.math.sqrt(dx * dx + dy * dy)

            // Trigger alertness as soon as player approaches territory
            if (!enemy.isAlerted && distToPlayer < 64f) {
                enemy.isAlerted = true
            }

            // Airborne Evasive Movement: jink perpendicularly away from approaching player rockets or missiles
            if (!enemy.isGroundUnit) {
                var incomingThreatX: Float? = null
                for (r in rockets) {
                    if (!r.isEnemy && r.pos.y < enemy.pos.y + 4f && (r.pos - enemy.pos).length() < 19f) {
                        incomingThreatX = r.pos.x
                        break
                    }
                }
                if (incomingThreatX == null) {
                    for (m in missiles) {
                        if (!m.isEnemy && m.pos.y < enemy.pos.y + 4f && (m.pos - enemy.pos).length() < 21f) {
                            incomingThreatX = m.pos.x
                            break
                        }
                    }
                }
                if (incomingThreatX != null && enemy.dodgeTimer <= 0f && enemy.evadeCooldownTimer <= 0f) {
                    enemy.dodgeTimer = 0.55f
                    enemy.evadeCooldownTimer = 2.6f
                    enemy.evadeDir = if (incomingThreatX >= enemy.pos.x) -1f else 1f
                    createExplosion(enemy.pos, Color(0xFF00E5FF), count = 4, speed = 4f)
                }
            }

            // Predictive lead aim scales with difficulty
            val leadSec = 0.25f * diff
            val predictedTarget = Vector3D(
                player.pos.x + player.velocity.x * leadSec,
                player.pos.y + player.velocity.y * leadSec,
                player.pos.z
            )
            val aimToPlayer = (predictedTarget - enemy.pos).normalized()
            val alertBoost = if (enemy.isAlerted) speedScale else 1.0f

            // Coordinated squadron repositioning: cycle flanking pinch & depth rotation
            val slot = if (enemy.formationSlot in 0 until FORMATION_SLOT_COUNT) {
                enemy.formationSlot
            } else {
                aircraftSlotIndex(enemy) % FORMATION_SLOT_COUNT
            }
            enemy.repositionTimer += delta
            val repositionPeriod = 2.4f + (slot % 3) * 0.45f
            if (enemy.repositionTimer >= repositionPeriod) {
                enemy.repositionTimer = 0f
                val phaseStep = ((squadronPhaseClock * 0.8f).toInt() + slot) % 3
                enemy.repositionOffsetX = when (slot) {
                    0 -> if (phaseStep == 0) 4.0f else if (phaseStep == 1) -4.0f else 0f
                    1 -> if (phaseStep == 0) 3.0f else if (phaseStep == 1) -3.0f else 0f
                    2 -> if (phaseStep == 0) -4.0f else if (phaseStep == 1) 4.0f else 0f
                    3 -> if (phaseStep == 0) -3.0f else if (phaseStep == 1) 3.0f else 0f
                    else -> if (phaseStep == 0) -5.0f else if (phaseStep == 1) 5.0f else 0f
                }
                enemy.repositionOffsetY = when (slot) {
                    0, 2 -> if (phaseStep == 1) 3.0f else if (phaseStep == 2) -2.0f else 0f
                    1, 3 -> if (phaseStep == 0) -1.0f else 4.0f
                    else -> if (phaseStep == 2) -3.0f else 5.0f
                }
            }
            val squadronAttackBoost = if (sin(squadronPhaseClock * 2.1f + slot * 0.75f) > -0.2f) 1.0f else 0.65f
            val canOpenFire = !peacefulPhase && enemy.incomingEntryTimer <= 0f

            val theaterCenterX = (player.pos.x * 0.35f).coerceIn(minX + 54f, maxX - 54f)

            when (enemy.category) {
                EnemyCategory.ATTACK_HELICOPTER -> {
                    enemy.rotorAngle = (enemy.rotorAngle + 35.0f * delta) % (kotlin.math.PI.toFloat() * 2f)
                    enemy.turretAngle = atan2(dx, dy)
                    var sameSlotTier = 0
                    for (other in enemies) {
                        if (other === enemy) break
                        if (!other.isGroundUnit &&
                            (other.formationSlot == slot || kotlin.math.abs(other.laneAnchorX - enemy.laneAnchorX) < 12.0f)
                        ) {
                            sameSlotTier++
                        }
                    }
                    val baseLaneOffsetX = if (kotlin.math.abs(enemy.laneAnchorX) > 0.1f || slot == 4) {
                        enemy.laneAnchorX.coerceIn(-46.0f, 46.0f)
                    } else {
                        when (slot) {
                            0 -> -42.0f
                            1 -> -22.0f
                            2 -> 42.0f
                            3 -> 22.0f
                            else -> 0.0f
                        }
                    }
                    // Heavy & Mini-Boss gunships hold slightly further forward standoff lane
                    val standoffBaseY = when {
                        enemy.isMiniBoss -> 42.0f
                        enemy.isHeavyUnit -> 38.0f
                        else -> 32.0f
                    }
                    val baseRowOffsetY = (enemy.formationRow.coerceIn(0, 2) * 14.0f) +
                        when (slot) {
                            0, 2 -> 0f
                            1, 3 -> 10f
                            else -> 4f
                        } + (sameSlotTier * 13.0f)
                    computeAircraftSeparation(enemy)

                    // Empire-differentiated tactical flight behavior with non-repetitive phase offsets
                    val empireSwayFreq = when (enemy.empire) {
                        EmpireType.DRAGON -> 1.65f
                        EmpireType.ALIEN -> 2.15f
                        EmpireType.ORC -> 0.95f
                        EmpireType.HUMAN -> 1.35f
                    }
                    val empireSwayAmp = when (enemy.empire) {
                        EmpireType.DRAGON -> 4.2f
                        EmpireType.ALIEN -> 4.8f
                        EmpireType.ORC -> 2.4f
                        EmpireType.HUMAN -> 3.2f
                    }
                    val pinchWave = sin(squadronPhaseClock * empireSwayFreq + slot * 0.85f) * empireSwayAmp
                    val depthBreath = cos(squadronPhaseClock * 0.9f + enemy.formationRow * 1.1f + slot * 0.5f) * 2.5f
                    val desiredY = player.pos.y + standoffBaseY + baseRowOffsetY + enemy.repositionOffsetY + depthBreath
                    val yDiff = desiredY - enemy.pos.y
                    val maxApproachVy = if (enemy.isMiniBoss) 11.5f else 10.8f
                    val targetVy = ((yDiff * 1.45f) + (sepOutY * 1.45f)).coerceIn(-maxApproachVy * alertBoost, maxApproachVy * alertBoost)
                    val turnWave = sin(enemy.strafePhase * empireSwayFreq + enemy.formationRow) * 2.6f
                    val evadeBurstX = if (enemy.dodgeTimer > 0f) enemy.evadeDir * 17.0f else 0f
                    val desiredX = (theaterCenterX + baseLaneOffsetX + enemy.repositionOffsetX + pinchWave + turnWave)
                        .coerceIn(minX + 6f, maxX - 6f)
                    val targetVx = (((desiredX - enemy.pos.x) * 1.55f) + evadeBurstX + (sepOutX * 1.45f))
                        .coerceIn(-15.0f * alertBoost, 15.0f * alertBoost)
                    val steer = 1f - kotlin.math.exp(-6.5f * delta)
                    enemy.velocity.x += (targetVx - enemy.velocity.x) * steer
                    enemy.velocity.y += (targetVy - enemy.velocity.y) * steer

                    val desiredZ = (maxOf(if (enemy.isMiniBoss) 11.8f else 11.4f, player.pos.z + 1.25f) +
                        (if (enemy.dodgeTimer > 0f) enemy.evadeDir * 1.1f else sin(enemy.strafePhase * 1.5f + slot) * 0.35f))
                        .coerceIn(10.6f, 14.0f)
                    enemy.pos.z += (desiredZ - enemy.pos.z) * (1f - kotlin.math.exp(-5.0f * delta))
                    enemy.pos.y += enemy.velocity.y * delta
                    enemy.pos.x = (enemy.pos.x + enemy.velocity.x * delta).coerceIn(minX + 4f, maxX - 4f)

                    enemy.attackTimer += delta * squadronAttackBoost
                    enemy.rocketAttackTimer += delta
                    enemy.bombAttackTimer += delta
                    val heloFirePeriod = if (enemy.isMiniBoss) 0.95f * fireRateScale else if (enemy.isHeavyUnit) 1.15f * fireRateScale else 1.35f * fireRateScale
                    if (canOpenFire && enemy.attackTimer >= heloFirePeriod && distToPlayer < 72f && enemy.pos.y > player.pos.y - 6f) {
                        enemy.attackTimer = 0f
                        val centerMuzzle = enemy.pos.copy(z = enemy.pos.z - 0.2f)
                        val projSpeed = if (enemy.isHeavyUnit || enemy.isMiniBoss) 35.0f * speedScale else 32.0f * speedScale
                        val projLife = if (enemy.isHeavyUnit || enemy.isMiniBoss) 3.1f else 2.8f
                        addBullet(
                            obtainBullet(
                                centerMuzzle,
                                aimEnemyProjectileVelocity(centerMuzzle, predictedTarget, projSpeed),
                                damage = (if (enemy.isMiniBoss) 19f else if (enemy.isHeavyUnit) 17f else 14f) * dmgMult,
                                isPlayer = false,
                                life = projLife,
                                isTankShell = enemy.isHeavyUnit,
                                isBossAttack = enemy.isMiniBoss
                            )
                        )
                        if (enemy.isMiniBoss || enemy.isHeavyUnit || diff > 0.35f || slot == 4 || Math.random() < 0.45) {
                            val leftMuzzle = Vector3D(enemy.pos.x - 1.1f, enemy.pos.y, enemy.pos.z)
                            val rightMuzzle = Vector3D(enemy.pos.x + 1.1f, enemy.pos.y, enemy.pos.z)
                            addBullet(obtainBullet(leftMuzzle, aimEnemyProjectileVelocity(leftMuzzle, predictedTarget, projSpeed * 0.96f, spreadX = if (enemy.isMiniBoss) -0.09f else 0f), damage = 14f * dmgMult, isPlayer = false, life = projLife, isBossAttack = enemy.isMiniBoss))
                            addBullet(obtainBullet(rightMuzzle, aimEnemyProjectileVelocity(rightMuzzle, predictedTarget, projSpeed * 0.96f, spreadX = if (enemy.isMiniBoss) 0.09f else 0f), damage = 14f * dmgMult, isPlayer = false, life = projLife, isBossAttack = enemy.isMiniBoss))
                        }
                        if (enemy.empire == EmpireType.DRAGON && (enemy.isHeavyUnit || enemy.isMiniBoss)) {
                            audioSystem?.playFireAttack()
                        }
                        audioSystem?.playRadioIncomingAttack()
                    }
                    // Coordinated Enemy Homing Rocket launch (Mini-Boss fires twin rockets)
                    val rocketPeriod = if (enemy.isMiniBoss) 2.5f * fireRateScale else 3.6f * fireRateScale
                    if (canOpenFire && enemy.rocketAttackTimer >= rocketPeriod && distToPlayer in 12f..68f && enemy.pos.y > player.pos.y + 5f) {
                        enemy.rocketAttackTimer = 0f
                        val flankSign = if (enemy.pos.x <= player.pos.x) -1f else 1f
                        val offsets = if (enemy.isMiniBoss) listOf(-2.4f, 2.4f) else listOf(0f)
                        for (xOff in offsets) {
                            addRocket(
                                RocketCluster(
                                    id = UUID.randomUUID().toString(),
                                    pos = enemy.pos.copy(x = enemy.pos.x + xOff, z = enemy.pos.z - 0.3f),
                                    velocity = Vector3D(flankSign * 4.5f + xOff * 0.8f, -20.0f, 0f),
                                    damage = (if (enemy.isMiniBoss) 24f else 20f) * dmgMult,
                                    splashRadius = 3.2f,
                                    life = 3.5f,
                                    targetId = "PLAYER",
                                    isEnemy = true,
                                    isBossAttack = enemy.isMiniBoss,
                                    homingTurnRate = 4.2f,
                                    maxSpeed = 35f * speedScale
                                )
                            )
                        }
                        createExplosion(enemy.pos.copy(z = enemy.pos.z - 0.3f), Color(0xFFFF1744), count = 4, speed = 4f)
                        audioSystem?.playRadioIncomingAttack()
                    }
                    // Enemy Helicopter / Mini-Boss Homing Bomb drop
                    val bombPeriod = if (enemy.isMiniBoss) 3.1f * fireRateScale else 4.4f * fireRateScale
                    if (canOpenFire &&
                        enemy.bombAttackTimer >= bombPeriod &&
                        distToPlayer in 15f..70f &&
                        enemy.pos.y > player.pos.y + 8f &&
                        bossBombs.count { !it.isBossBomb } < 10
                    ) {
                        enemy.bombAttackTimer = 0f
                        val startPos = enemy.pos.copy(z = enemy.pos.z - 0.35f)
                        val flankSign = if (enemy.pos.x <= player.pos.x) -1f else 1f
                        val bombSpeed = 22.5f * speedScale.coerceAtMost(1.25f)
                        val fuse = 2.5f
                        val launchDir = Vector3D(
                            (player.pos.x - startPos.x) * 0.04f + flankSign * 0.25f,
                            -0.92f,
                            (player.pos.z - startPos.z) * 0.03f
                        ).normalized()
                        addBomb(
                            BossBomb(
                                id = UUID.randomUUID().toString(),
                                pos = startPos,
                                targetPos = player.pos.copy(),
                                velocity = launchDir * bombSpeed,
                                blastRadius = if (enemy.isMiniBoss) 3.8f else 3.2f,
                                damage = (if (enemy.isMiniBoss) 22f else 18f) * dmgMult,
                                fuseTimer = fuse,
                                maxFuseTimer = fuse,
                                empire = enemy.empire,
                                isBossBomb = false,
                                speed = bombSpeed,
                                homingTurnRate = 2.15f,
                                isHomingActive = true
                            )
                        )
                        audioSystem?.playBombDrop()
                        createExplosion(startPos, Color(0xFFFF5252), count = 5, speed = 4f)
                        audioSystem?.playRadioIncomingAttack()
                    }
                }

                EnemyCategory.FIGHTER_AIRCRAFT -> {
                    val fighterIdx = aircraftSlotIndex(enemy)
                    val laneOffsetX = if (kotlin.math.abs(enemy.laneAnchorX) > 0.1f || slot == 4) {
                        enemy.laneAnchorX.coerceIn(-46.0f, 46.0f)
                    } else {
                        when (slot) {
                            0 -> -38.0f
                            1 -> -20.0f
                            2 -> 38.0f
                            3 -> 20.0f
                            else -> 0.0f
                        }
                    }
                    computeAircraftSeparation(enemy)

                    val evadeBurstX = if (enemy.dodgeTimer > 0f) enemy.evadeDir * 15.5f else 0f
                    val sweepArcX = cos(enemy.strafePhase * 2.1f + slot * 0.9f) * 6.0f
                    val laneTargetX = (theaterCenterX + laneOffsetX + enemy.repositionOffsetX * 0.7f + sweepArcX)
                        .coerceIn(minX + 5f, maxX - 5f)
                    val steer = 1f - kotlin.math.exp(-6.0f * delta)

                    // Fighter Jet Multi-Pass AI: Incoming Dive -> Flyby Bank -> Return Attack Loop
                    when (enemy.fighterPassState) {
                        FighterPassState.INCOMING_PASS -> {
                            val targetVx = if (enemy.pos.y > player.pos.y + 8f) {
                                (((laneTargetX - enemy.pos.x) * 1.45f) + evadeBurstX + sepOutX).coerceIn(-16f, 16f)
                            } else {
                                (cos(enemy.strafePhase * 2.4f + fighterIdx * 0.8f) * 5.2f + evadeBurstX + sepOutX).coerceIn(-16f, 16f)
                            }
                            enemy.velocity.x += (targetVx - enemy.velocity.x) * steer
                            val targetDiveVy = if (enemy.isHeavyUnit) -22.5f else -26.5f
                            enemy.velocity.y += (targetDiveVy - enemy.velocity.y) * (1f - kotlin.math.exp(-4.0f * delta))

                            if (enemy.pos.y in (player.pos.y + 8f)..(player.pos.y + 20f) && kotlin.math.abs(dx) < 38f) {
                                audioSystem?.playJetFlyby()
                            }
                            if (enemy.pos.y < player.pos.y - 6f && enemy.fighterPassesRemaining > 0) {
                                enemy.fighterPassState = FighterPassState.FLYBY_BANK
                                enemy.jetBankSide = if (enemy.pos.x >= theaterCenterX) 1f else -1f
                                audioSystem?.playJetFlyby()
                            }
                        }
                        FighterPassState.FLYBY_BANK -> {
                            val bankTargetVx = enemy.jetBankSide * 27.0f + sepOutX
                            val bankTargetVy = 14.5f + sepOutY * 0.5f
                            enemy.velocity.x += (bankTargetVx - enemy.velocity.x) * steer
                            enemy.velocity.y += (bankTargetVy - enemy.velocity.y) * steer
                            if (enemy.pos.y >= player.pos.y + 6f || kotlin.math.abs(enemy.pos.x - theaterCenterX) >= 38f) {
                                enemy.fighterPassState = FighterPassState.RETURN_LOOP
                            }
                        }
                        FighterPassState.RETURN_LOOP -> {
                            val climbTargetX = (theaterCenterX + enemy.jetBankSide * 24.0f + laneOffsetX * 0.45f)
                                .coerceIn(minX + 6f, maxX - 6f)
                            val returnVx = ((climbTargetX - enemy.pos.x) * 1.65f + sepOutX * 0.6f).coerceIn(-23f, 23f)
                            val returnVy = 36.0f
                            enemy.velocity.x += (returnVx - enemy.velocity.x) * steer
                            enemy.velocity.y += (returnVy - enemy.velocity.y) * steer
                            val loopApexY = player.pos.y + 50f + (slot * 3.0f)
                            if (enemy.pos.y >= loopApexY) {
                                enemy.fighterPassesRemaining = (enemy.fighterPassesRemaining - 1).coerceAtLeast(0)
                                enemy.jetBankSide = -enemy.jetBankSide
                                enemy.fighterPassState = FighterPassState.INCOMING_PASS
                                enemy.velocity.y = -24.0f
                            }
                        }
                    }

                    val desiredZ = (maxOf(11.6f, player.pos.z + 1.45f) + (if (enemy.dodgeTimer > 0f) enemy.evadeDir * 1.2f else sin(enemy.strafePhase * 2.2f + slot) * 0.40f))
                        .coerceIn(10.8f, 14.0f)
                    enemy.pos.z += (desiredZ - enemy.pos.z) * (1f - kotlin.math.exp(-5.0f * delta))
                    val effectiveVy = if (enemy.fighterPassState == FighterPassState.INCOMING_PASS) {
                        enemy.velocity.y * speedScale + sepOutY.coerceIn(-4.5f, 4.5f)
                    } else {
                        enemy.velocity.y
                    }
                    enemy.pos.y += effectiveVy * delta
                    enemy.pos.x = (enemy.pos.x + enemy.velocity.x * delta).coerceIn(minX + 3f, maxX - 3f)
                    enemy.turretAngle = atan2(dx, dy)

                    enemy.attackTimer += delta * squadronAttackBoost
                    enemy.rocketAttackTimer += delta
                    enemy.bombAttackTimer += delta
                    if (canOpenFire &&
                        enemy.fighterPassState == FighterPassState.INCOMING_PASS &&
                        enemy.attackTimer >= 0.30f * fireRateScale &&
                        distToPlayer < 72f &&
                        enemy.pos.y > player.pos.y
                    ) {
                        enemy.attackTimer = 0f
                        val jetMuzzle = enemy.pos.copy()
                        addBullet(
                            obtainBullet(
                                jetMuzzle,
                                aimEnemyProjectileVelocity(jetMuzzle, predictedTarget, 42.0f * speedScale),
                                damage = (if (enemy.isHeavyUnit) 18f else 15f) * dmgMult,
                                isPlayer = false,
                                life = 2.8f
                            )
                        )
                        audioSystem?.playRadioIncomingAttack()
                    }
                    if (canOpenFire &&
                        enemy.fighterPassState == FighterPassState.INCOMING_PASS &&
                        enemy.rocketAttackTimer >= 2.8f * fireRateScale &&
                        distToPlayer in 14f..68f &&
                        enemy.pos.y > player.pos.y + 8f
                    ) {
                        enemy.rocketAttackTimer = 0f
                        addRocket(
                            RocketCluster(
                                id = UUID.randomUUID().toString(),
                                pos = enemy.pos.copy(z = enemy.pos.z - 0.25f),
                                velocity = Vector3D(aimToPlayer.x * 8f, -24.0f, 0f),
                                damage = 22f * dmgMult,
                                splashRadius = 3.2f,
                                life = 3.2f,
                                targetId = "PLAYER",
                                isEnemy = true,
                                homingTurnRate = 4.2f,
                                maxSpeed = 36f * speedScale
                            )
                        )
                    }
                    // Enemy Fighter Jet Homing Bomb drop
                    if (canOpenFire &&
                        enemy.fighterPassState == FighterPassState.INCOMING_PASS &&
                        enemy.bombAttackTimer >= 3.8f * fireRateScale &&
                        distToPlayer in 15f..70f &&
                        enemy.pos.y > player.pos.y + 10f &&
                        bossBombs.count { !it.isBossBomb } < 10
                    ) {
                        enemy.bombAttackTimer = 0f
                        val startPos = enemy.pos.copy(z = enemy.pos.z - 0.35f)
                        val bombSpeed = 23.5f * speedScale.coerceAtMost(1.25f)
                        val fuse = 2.4f
                        val launchDir = Vector3D(
                            aimToPlayer.x * 0.85f,
                            -0.92f,
                            aimToPlayer.z * 0.6f
                        ).normalized()
                        addBomb(
                            BossBomb(
                                id = UUID.randomUUID().toString(),
                                pos = startPos,
                                targetPos = player.pos.copy(),
                                velocity = launchDir * bombSpeed,
                                blastRadius = 3.2f,
                                damage = 20f * dmgMult,
                                fuseTimer = fuse,
                                maxFuseTimer = fuse,
                                empire = enemy.empire,
                                isBossBomb = false,
                                speed = bombSpeed,
                                homingTurnRate = 2.25f,
                                isHomingActive = true
                            )
                        )
                        audioSystem?.playBombDrop()
                        createExplosion(startPos, Color(0xFFFF5252), count = 5, speed = 4f)
                    }
                }

                EnemyCategory.GROUND_TANK -> {
                    val patrolSpeedY = if (dy < -22f) -3.4f * alertBoost else if (dy > -12f) 1.6f else 0f
                    enemy.pos.y = clampEnemyY(enemy.pos.y + patrolSpeedY * delta)
                    val trackX = if (enemy.isAlerted) (player.pos.x - enemy.pos.x).coerceIn(-3f, 3f) * 0.45f else 0f
                    enemy.pos.x = (enemy.pos.x + (sin(enemy.strafePhase * 0.95f) * 2.5f + trackX) * delta).coerceIn(minX + 2f, maxX - 2f)
                    enemy.turretAngle = atan2(dx, dy)

                    enemy.attackTimer += delta
                    if (canOpenFire && enemy.attackTimer >= 2.1f * fireRateScale && distToPlayer < 48f && enemy.pos.y > player.pos.y - 8f) {
                        enemy.attackTimer = 0f
                        addBullet(TracerBullet(enemy.pos.copy(z = 0.8f), aimToPlayer * (33.0f * speedScale), damage = 24f * dmgMult, isPlayer = false, isTankShell = true))
                        createExplosion(enemy.pos.copy(z = 0.8f), Color(0xFFFF9100), count = 6, speed = 4f)
                    }
                }

                EnemyCategory.AA_TURRET -> {
                    enemy.turretAngle = atan2(dx, dy)
                    enemy.attackTimer += delta
                    if (canOpenFire && enemy.attackTimer >= 1.9f * fireRateScale && distToPlayer < 48f && enemy.pos.y > player.pos.y - 6f) {
                        enemy.attackTimer = 0f
                        addBullet(TracerBullet(enemy.pos.copy(z = 1.0f), aimToPlayer * 31.0f, damage = 20f * dmgMult, isPlayer = false, isFlakBurst = true))
                    }
                }

                EnemyCategory.MISSILE_LAUNCHER -> {
                    val samMoveY = if (dy < -28f) -2.5f * alertBoost else 0f
                    enemy.pos.y = clampEnemyY(enemy.pos.y + samMoveY * delta)
                    enemy.pos.x = (enemy.pos.x + cos(enemy.strafePhase * 0.7f) * 1.8f * delta).coerceIn(minX + 2f, maxX - 2f)
                    enemy.turretAngle = atan2(dx, dy)

                    enemy.attackTimer += delta
                    if (canOpenFire && enemy.attackTimer >= 3.1f * fireRateScale && distToPlayer < 55f && enemy.pos.y > player.pos.y - 10f) {
                        enemy.attackTimer = 0f
                        val missile = GuidedMissile(
                            id = UUID.randomUUID().toString(),
                            pos = enemy.pos.copy(z = 1.2f),
                            velocity = Vector3D(aimToPlayer.x * 6f, -15.0f, 4.0f),
                            targetId = "PLAYER",
                            damage = 34f * dmgMult,
                            isEnemy = true
                        )
                        addMissile(missile)
                        createExplosion(enemy.pos.copy(z = 1.2f), Color(0xFFFF3D00), count = 8, speed = 5f)
                    }
                }

                EnemyCategory.INFANTRY_SOLDIER -> {
                    val flankMove = if (enemy.isAlerted) (player.pos.x - enemy.pos.x).coerceIn(-4f, 4f) * 0.4f else 0f
                    enemy.pos.x = (enemy.pos.x + (cos(enemy.strafePhase * 1.9f) * 2.5f + flankMove) * delta).coerceIn(minX + 1f, maxX - 1f)
                    enemy.pos.y = clampEnemyY(enemy.pos.y + sin(enemy.strafePhase * 1.2f) * 1.2f * delta)
                    enemy.turretAngle = atan2(dx, dy)

                    enemy.attackTimer += delta
                    if (canOpenFire && enemy.attackTimer >= 1.55f * fireRateScale && distToPlayer < 42f && enemy.pos.y > player.pos.y - 10f) {
                        enemy.attackTimer = 0f
                        addBullet(TracerBullet(enemy.pos.copy(z = 0.5f), aimToPlayer * 25.0f, damage = 8f * dmgMult, isPlayer = false))
                    }
                }

                EnemyCategory.ROCKET_SOLDIER -> {
                    enemy.pos.x = (enemy.pos.x + sin(enemy.strafePhase * 1.6f) * 2.2f * delta).coerceIn(minX + 1f, maxX - 1f)
                    enemy.pos.y = clampEnemyY(enemy.pos.y + cos(enemy.strafePhase * 1.0f) * 1.0f * delta)
                    enemy.turretAngle = atan2(dx, dy)

                    enemy.attackTimer += delta
                    if (canOpenFire && enemy.attackTimer >= 2.65f * fireRateScale && distToPlayer < 45f && enemy.pos.y > player.pos.y - 12f) {
                        enemy.attackTimer = 0f
                        addBullet(TracerBullet(enemy.pos.copy(z = 0.8f), aimToPlayer * 22.0f, damage = 22f * dmgMult, isPlayer = false, isFlakBurst = true))
                    }
                }

                EnemyCategory.WATCHTOWER_SNIPER -> {
                    enemy.turretAngle = atan2(dx, dy)
                    enemy.attackTimer += delta
                    if (canOpenFire && enemy.attackTimer >= 2.1f * fireRateScale && distToPlayer < 48f && enemy.pos.y > player.pos.y - 8f) {
                        enemy.attackTimer = 0f
                        addBullet(TracerBullet(enemy.pos.copy(z = 4.0f), aimToPlayer * 34.0f, damage = 16f * dmgMult, isPlayer = false))
                    }
                }
            }

            if (enemy.pos.y < camera.y - 16.0f &&
                enemy.category == EnemyCategory.FIGHTER_AIRCRAFT &&
                enemy.fighterPassesRemaining <= 0
            ) {
                recycleEnemy(enemy)
                it.remove()
                if (gameMode == GameMode.ENDLESS_SURVIVAL) {
                    waveEnemiesSpawned = (waveEnemiesSpawned - 1).coerceAtLeast(waveEnemiesDefeated)
                    endlessCycleSpawned = (endlessCycleSpawned - 1).coerceAtLeast(endlessCycleKills)
                } else {
                    campaignWaveEnemiesSpawned = (campaignWaveEnemiesSpawned - 1).coerceAtLeast(campaignWaveEnemiesDefeated)
                }
            } else if (enemy.pos.y < camera.y - 24.0f && enemy.category != EnemyCategory.FIGHTER_AIRCRAFT) {
                recycleEnemy(enemy)
                it.remove()
                if (gameMode == GameMode.ENDLESS_SURVIVAL) {
                    waveEnemiesSpawned = (waveEnemiesSpawned - 1).coerceAtLeast(waveEnemiesDefeated)
                    endlessCycleSpawned = (endlessCycleSpawned - 1).coerceAtLeast(endlessCycleKills)
                } else {
                    campaignWaveEnemiesSpawned = (campaignWaveEnemiesSpawned - 1).coerceAtLeast(campaignWaveEnemiesDefeated)
                }
            }
        }
        enforceLiveAircraftSeparation()
    }

    private fun enforceLiveAircraftSeparation() {
        val minLiveSep = MIN_AIRCRAFT_SEPARATION * 0.80f // ~10.8 units guaranteed in live maneuvers
        val minLiveSepSq = minLiveSep * minLiveSep
        val airCount = enemies.size
        if (airCount < 2) return
        for (i in 0 until airCount) {
            val a = enemies[i]
            if (a.isGroundUnit) continue
            for (j in i + 1 until airCount) {
                val b = enemies[j]
                if (b.isGroundUnit) continue
                val dx = a.pos.x - b.pos.x
                val dy = a.pos.y - b.pos.y
                val distSq = dx * dx + dy * dy
                if (distSq < minLiveSepSq) {
                    val pushX: Float
                    val pushY: Float
                    if (distSq < 0.0004f) {
                        val dir = if (a.id < b.id) 1f else -1f
                        pushX = dir * (minLiveSep * 0.5f)
                        pushY = 0f
                    } else {
                        val dist = kotlin.math.sqrt(distSq)
                        val overlap = (minLiveSep - dist) * 0.52f
                        pushX = (dx / dist) * overlap
                        pushY = (dy / dist) * overlap
                    }
                    a.pos.x = (a.pos.x + pushX).coerceIn(minX + 4f, maxX - 4f)
                    a.pos.y = clampEnemyY(a.pos.y + pushY)
                    b.pos.x = (b.pos.x - pushX).coerceIn(minX + 4f, maxX - 4f)
                    b.pos.y = clampEnemyY(b.pos.y - pushY)
                }
            }
        }
    }

    private fun clampEnemyY(y: Float): Float {
        return if (gameMode == GameMode.ENDLESS_SURVIVAL) {
            y.coerceAtLeast(minY)
        } else {
            y.coerceIn(minY, maxY)
        }
    }

    private var sepOutX = 0f
    private var sepOutY = 0f

    private fun aircraftSlotIndex(enemy: EnemyTarget): Int {
        var idx = 0
        for (other in enemies) {
            if (other === enemy) return idx
            if (other.category == enemy.category) idx++
        }
        return idx
    }

    private fun computeAircraftSeparation(enemy: EnemyTarget) {
        var sx = 0f
        var sy = 0f
        val desiredDist = MIN_AIRCRAFT_SEPARATION
        val desiredDistSq = desiredDist * desiredDist
        for (other in enemies) {
            if (other === enemy || other.isGroundUnit) continue
            val dx = enemy.pos.x - other.pos.x
            val dy = enemy.pos.y - other.pos.y
            val distSq = dx * dx + dy * dy
            if (distSq < desiredDistSq) {
                if (distSq < 0.0004f) {
                    val pushDir = if (enemy.id < other.id) -1f else 1f
                    sx += pushDir * 7.5f
                    sy += 3.0f
                } else {
                    val dist = kotlin.math.sqrt(distSq)
                    val overlapRatio = ((desiredDist - dist) / desiredDist).coerceIn(0f, 1f)
                    val strength = 26.0f * overlapRatio
                    sx += (dx / dist) * strength
                    sy += (dy / dist) * strength
                }
            }
        }
        activeBoss?.let { boss ->
            val bossPos = boss.pos + boss.chargeOffset
            val dx = enemy.pos.x - bossPos.x
            val dy = enemy.pos.y - bossPos.y
            val distSq = dx * dx + dy * dy
            val bossClearSq = MIN_BOSS_AIRCRAFT_SEPARATION * MIN_BOSS_AIRCRAFT_SEPARATION
            if (distSq < bossClearSq) {
                if (distSq < 0.0004f) {
                    val pushDir = if (enemy.pos.x >= bossPos.x) 1f else -1f
                    sx += pushDir * 10.0f
                    sy += 4.5f
                } else {
                    val dist = kotlin.math.sqrt(distSq)
                    val overlapRatio = ((MIN_BOSS_AIRCRAFT_SEPARATION - dist) / MIN_BOSS_AIRCRAFT_SEPARATION).coerceIn(0f, 1f)
                    val strength = 15.0f * overlapRatio
                    sx += (dx / dist) * strength
                    sy += (dy / dist) * strength
                }
            }
        }
        val pdx = enemy.pos.x - player.pos.x
        val pdy = enemy.pos.y - player.pos.y
        val playerDistSq = pdx * pdx + pdy * pdy
        val playerClearSq = MIN_PLAYER_AIRCRAFT_STANDOFF * MIN_PLAYER_AIRCRAFT_STANDOFF
        val needsPlayerStandoff = (enemy.category == EnemyCategory.ATTACK_HELICOPTER ||
            (enemy.category == EnemyCategory.FIGHTER_AIRCRAFT && enemy.fighterPassState == FighterPassState.INCOMING_PASS && enemy.pos.y > player.pos.y - 4f))
        if (needsPlayerStandoff && playerDistSq < playerClearSq) {
            if (playerDistSq < 0.0004f) {
                sx += if (enemy.id < "M") -8f else 8f
                sy += 8f
            } else {
                val pDist = kotlin.math.sqrt(playerDistSq)
                val overlapRatio = ((MIN_PLAYER_AIRCRAFT_STANDOFF - pDist) / MIN_PLAYER_AIRCRAFT_STANDOFF).coerceIn(0f, 1f)
                val push = 12.0f * overlapRatio
                sx += (pdx / pDist) * push
                sy += ((pdy / pDist) * push).coerceAtLeast(4.5f * overlapRatio)
            }
        }
        sepOutX = sx.coerceIn(-16.0f, 16.0f)
        sepOutY = sy.coerceIn(-14.0f, 15.0f)
    }

    private fun nextBalancedFormationSlot(): Int {
        var bestSlot = 0
        var bestCount = Int.MAX_VALUE
        for (slot in 0 until FORMATION_SLOT_COUNT) {
            val count = enemies.count { enemy ->
                val effectiveSlot = if (enemy.formationSlot in 0 until FORMATION_SLOT_COUNT) {
                    enemy.formationSlot
                } else {
                    aircraftSlotIndex(enemy) % FORMATION_SLOT_COUNT
                }
                effectiveSlot == slot
            }
            if (count < bestCount) {
                bestCount = count
                bestSlot = slot
            }
        }
        return bestSlot
    }

    private enum class FormationPatternType {
        VANGUARD_221,
        WIDE_PHALANX,
        STAGGERED_TWO_ROW,
        ECHELON_SWEEP,
        PINCER_FLANK
    }

    private data class FormationCoordinate(
        val slot: Int,
        val row: Int,
        val laneOffsetX: Float,
        val depthOffsetY: Float,
        val entryDelaySec: Float
    )

    private fun selectFormationPattern(waveNumber: Int, waveTier: Int): FormationPatternType {
        if (waveNumber == 1) return FormationPatternType.VANGUARD_221
        val selector = (waveNumber + waveTier + selectedEmpire.ordinal) % 5
        return when (selector) {
            0 -> FormationPatternType.VANGUARD_221
            1 -> FormationPatternType.WIDE_PHALANX
            2 -> FormationPatternType.STAGGERED_TWO_ROW
            3 -> FormationPatternType.ECHELON_SWEEP
            else -> FormationPatternType.PINCER_FLANK
        }
    }

    private fun buildFormationCoordinates(count: Int, pattern: FormationPatternType): List<FormationCoordinate> {
        val safeCount = count.coerceIn(1, 10)
        return List(safeCount) { i ->
            val slot = i % FORMATION_SLOT_COUNT
            val row = i / FORMATION_SLOT_COUNT
            when (pattern) {
                FormationPatternType.VANGUARD_221 -> {
                    val x = FORMATION_SLOT_OFFSETS_X[slot]
                    val y = FORMATION_SLOT_OFFSETS_Y[slot] + (row * 18.0f)
                    FormationCoordinate(slot, row + (if (slot == 1 || slot == 3) 1 else 0), x, y, 0.55f + (i * 0.16f))
                }
                FormationPatternType.WIDE_PHALANX -> {
                    val x = when (slot) {
                        0 -> -44.0f
                        1 -> -22.0f
                        2 -> 44.0f
                        3 -> 22.0f
                        else -> 0.0f
                    }
                    val y = (row * 19.0f) + if (slot % 2 == 1) 14.0f else 0f
                    FormationCoordinate(slot, row + (slot % 2), x, y, 0.55f + (row * 0.40f) + (slot * 0.14f))
                }
                FormationPatternType.STAGGERED_TWO_ROW -> {
                    val x = when (slot) {
                        0 -> -40.0f
                        1 -> -16.0f
                        2 -> 40.0f
                        3 -> 16.0f
                        else -> 0.0f
                    }
                    val actualRow = if (i % 2 == 0) 0 else 1
                    val y = actualRow * 18.0f + (i / 4) * 14.0f
                    FormationCoordinate(slot, actualRow, x, y, 0.50f + (actualRow * 0.45f) + (i * 0.12f))
                }
                FormationPatternType.ECHELON_SWEEP -> {
                    val x = when (slot) {
                        0 -> -44.0f
                        1 -> -20.0f
                        2 -> 42.0f
                        3 -> 20.0f
                        else -> 0.0f
                    }
                    val y = (i * 7.5f)
                    FormationCoordinate(slot, (i / 2).coerceIn(0, 2), x, y, 0.50f + (i * 0.18f))
                }
                FormationPatternType.PINCER_FLANK -> {
                    val x = when (slot) {
                        0 -> -46.0f
                        1 -> -26.0f
                        2 -> 46.0f
                        3 -> 26.0f
                        else -> 0.0f
                    }
                    val y = if (slot == 4) 16.0f + (row * 16.0f) else (row * 16.0f) + (if (slot == 1 || slot == 3) 14.0f else 2f)
                    FormationCoordinate(slot, if (slot == 4) 1 else (slot % 2), x, y, 0.55f + (i * 0.15f))
                }
            }
        }
    }

    private fun spawnSeparatedAirEnemy(
        category: EnemyCategory,
        rawX: Float,
        rawY: Float,
        alerted: Boolean,
        formationSlot: Int = -1,
        isHeavyUnit: Boolean = false,
        isMiniBoss: Boolean = false,
        formationPattern: String = "STANDARD",
        incomingEntrySec: Float = 0.80f,
        formationRow: Int = 0,
        laneAnchorX: Float = rawX
    ): Boolean {
        val candidateOffsets = floatArrayOf(0f, 0f, 0f, -16f, 16f, -30f, 30f, -44f, 44f)
        val candidateYOffsets = floatArrayOf(0f, 16f, 32f, 8f, 8f, 14f, 14f, 20f, 20f)
        val (clampedRawX, clampedRawY) = enforceDistantSpawnPosition(rawX, rawY)
        var bestX = clampedRawX
        var bestY = clampedRawY
        var bestClearRatio = -1f
        val minClearSq = MIN_AIRCRAFT_SEPARATION * MIN_AIRCRAFT_SEPARATION
        val bossClearSq = MIN_BOSS_AIRCRAFT_SEPARATION * MIN_BOSS_AIRCRAFT_SEPARATION
        val bossPos = activeBoss?.let { it.pos + it.chargeOffset }

        for (i in candidateOffsets.indices) {
            val (cx, cy) = enforceDistantSpawnPosition(clampedRawX + candidateOffsets[i], clampedRawY + candidateYOffsets[i])
            var minDistSq = Float.MAX_VALUE
            for (other in enemies) {
                if (other.isGroundUnit) continue
                val dx = cx - other.pos.x
                val dy = cy - other.pos.y
                val dSq = dx * dx + dy * dy
                if (dSq < minDistSq) minDistSq = dSq
            }
            val bossDistSq = if (bossPos != null) {
                val bdx = cx - bossPos.x
                val bdy = cy - bossPos.y
                bdx * bdx + bdy * bdy
            } else {
                Float.MAX_VALUE
            }
            if (minDistSq >= minClearSq && bossDistSq >= bossClearSq) {
                bestX = cx
                bestY = cy
                break
            }
            val effectiveRatio = minOf(minDistSq / minClearSq, bossDistSq / bossClearSq)
            if (effectiveRatio > bestClearRatio) {
                bestClearRatio = effectiveRatio
                bestX = cx
                bestY = cy
            }
        }
        val assignedSlot = if (formationSlot in 0 until FORMATION_SLOT_COUNT) formationSlot else nextBalancedFormationSlot()
        return spawnEnemy(
            category = category,
            x = bestX,
            y = bestY,
            alerted = alerted,
            formationSlot = assignedSlot,
            isHeavyUnit = isHeavyUnit,
            isMiniBoss = isMiniBoss,
            formationPattern = formationPattern,
            incomingEntrySec = incomingEntrySec,
            formationRow = formationRow,
            laneAnchorX = laneAnchorX
        )
    }

    private fun nextMixedEndlessCategory(): EnemyCategory {
        if (endlessCategoryDeck.isEmpty()) {
            val shuffled = AIR_ONLY_ENEMY_CATEGORIES.toMutableList().apply { shuffle() }
            for (cat in shuffled) {
                endlessCategoryDeck.addLast(cat)
            }
        }
        return endlessCategoryDeck.removeFirst()
    }

    private fun categoryForWaveTier(waveTier: Int, slotIndex: Int): EnemyCategory = when (waveTier) {
        1 -> EnemyCategory.ATTACK_HELICOPTER
        2 -> EnemyCategory.ATTACK_HELICOPTER
        3 -> EnemyCategory.FIGHTER_AIRCRAFT
        4 -> if (slotIndex % 2 == 0) EnemyCategory.ATTACK_HELICOPTER else EnemyCategory.FIGHTER_AIRCRAFT
        else -> if (slotIndex == 4 || slotIndex % 3 == 0) EnemyCategory.ATTACK_HELICOPTER else nextMixedEndlessCategory()
    }

    private fun spawnEndlessWaveGroup(maxGroupSize: Int = FORMATION_SLOT_COUNT): Int {
        if (gameMode != GameMode.ENDLESS_SURVIVAL ||
            bossEncounterState != BossEncounterState.NORMAL_WAVE ||
            activeBoss != null ||
            bossSpawned
        ) return 0
        val activeLimit = endlessMaxActiveEnemies.coerceIn(1, MAX_ACTIVE_ENEMIES)
        val remainingCycleToSpawn = minOf(
            ENDLESS_BOSS_CYCLE_KILLS - endlessCycleSpawned,
            ENDLESS_BOSS_CYCLE_KILLS - (endlessCycleKills + enemies.size)
        ).coerceAtLeast(0)
        val remainingWaveToSpawn = minOf(
            waveTotalEnemies - waveEnemiesSpawned,
            waveTotalEnemies - (waveEnemiesDefeated + enemies.size)
        ).coerceAtLeast(0)
        val availableSlots = (activeLimit - enemies.size).coerceAtLeast(0)
        val targetCount = minOf(
            maxGroupSize.coerceAtLeast(1),
            availableSlots,
            remainingWaveToSpawn,
            remainingCycleToSpawn
        )
        if (targetCount <= 0) return 0

        val waveTier = currentCombatWaveTier()
        val pattern = selectFormationPattern(currentWave, waveTier)
        val coords = buildFormationCoordinates(targetCount, pattern)
        val baseAnchorX = (player.pos.x * 0.35f).coerceIn(minX + 52f, maxX - 52f)
        val baseAnchorY = player.pos.y + DISTANT_SPAWN_MIN_AHEAD_Y + 4f

        var spawned = 0
        for ((i, coord) in coords.withIndex()) {
            val sx = (baseAnchorX + coord.laneOffsetX).coerceIn(minX + 6f, maxX - 6f)
            val sy = baseAnchorY + coord.depthOffsetY
            val category = categoryForWaveTier(waveTier, coord.slot)
            val shouldBeMiniBoss = waveTier == 5 &&
                i == 0 &&
                endlessMiniBossWaveTrigger != currentWave &&
                enemies.none { it.isMiniBoss }
            val isHeavy = shouldBeMiniBoss || (waveTier >= 5 && i % 2 == 0)
            if (spawnSeparatedAirEnemy(
                    category = if (shouldBeMiniBoss) EnemyCategory.ATTACK_HELICOPTER else category,
                    rawX = sx,
                    rawY = sy,
                    alerted = true,
                    formationSlot = coord.slot,
                    isHeavyUnit = isHeavy,
                    isMiniBoss = shouldBeMiniBoss,
                    formationPattern = "${pattern.name}_${stageWaveLabelFor(waveTier)}",
                    incomingEntrySec = coord.entryDelaySec,
                    formationRow = coord.row,
                    laneAnchorX = coord.laneOffsetX
                )
            ) {
                if (shouldBeMiniBoss) {
                    endlessMiniBossWaveTrigger = currentWave
                    audioSystem?.playBossWarning()
                    threatAlert = ThreatAlert("MINI-BOSS INCOMING: ${selectedEmpire.name} HEAVY GUNSHIP!", selectedEmpire.primaryColor, 3.2f)
                }
                waveEnemiesSpawned++
                endlessCycleSpawned++
                spawned++
            }
        }
        if (spawned > 0 && waveEnemiesSpawned <= targetCount) {
            audioSystem?.playRadioEnemyDetection()
        }
        return spawned
    }

    private fun spawnCampaignWaveGroup(): Int {
        if (gameMode != GameMode.CAMPAIGN ||
            bossEncounterState != BossEncounterState.NORMAL_WAVE ||
            activeBoss != null
        ) return 0
        val remainingToSpawn = (campaignWaveTotalEnemies - (campaignWaveEnemiesDefeated + enemies.size)).coerceAtLeast(0)
        val targetCount = minOf(FORMATION_SLOT_COUNT, remainingToSpawn, (8 - enemies.size).coerceAtLeast(0))
        if (targetCount <= 0) return 0

        val waveTier = currentCombatWaveTier()
        val pattern = selectFormationPattern(campaignWaveNumber, waveTier)
        val coords = buildFormationCoordinates(targetCount, pattern)
        val baseAnchorX = (player.pos.x * 0.35f).coerceIn(minX + 52f, maxX - 52f)
        val baseAnchorY = player.pos.y + DISTANT_SPAWN_MIN_AHEAD_Y + 4f

        var spawned = 0
        for ((i, coord) in coords.withIndex()) {
            val sx = (baseAnchorX + coord.laneOffsetX).coerceIn(minX + 6f, maxX - 6f)
            val sy = baseAnchorY + coord.depthOffsetY
            val shouldBeMiniBoss = waveTier == 5 && !campaignMiniBossSpawned && i == 0 && enemies.none { it.isMiniBoss }
            val category = if (shouldBeMiniBoss) EnemyCategory.ATTACK_HELICOPTER else categoryForWaveTier(waveTier, coord.slot)
            val isHeavy = shouldBeMiniBoss || (waveTier >= 5 && coord.slot % 2 == 0)
            if (spawnSeparatedAirEnemy(
                    category = category,
                    rawX = sx,
                    rawY = sy,
                    alerted = true,
                    formationSlot = coord.slot,
                    isHeavyUnit = isHeavy,
                    isMiniBoss = shouldBeMiniBoss,
                    formationPattern = "${pattern.name}_${stageWaveLabelFor(waveTier)}",
                    incomingEntrySec = coord.entryDelaySec,
                    formationRow = coord.row,
                    laneAnchorX = coord.laneOffsetX
                )
            ) {
                campaignWaveEnemiesSpawned++
                spawned++
                if (shouldBeMiniBoss) {
                    campaignMiniBossSpawned = true
                    audioSystem?.playBossWarning()
                    threatAlert = ThreatAlert("WAVE 5 MINI-BOSS: ${selectedEmpire.name} ELITE COMMANDER!", selectedEmpire.primaryColor, 3.5f)
                }
            }
        }
        if (spawned > 0) {
            audioSystem?.playRadioEnemyDetection()
        }
        return spawned
    }

    private fun spawnEndlessWaveEnemy() {
        spawnEndlessWaveGroup(maxGroupSize = 1)
    }

    private fun spawnProgressiveEnemy() {
        if (bossEncounterState != BossEncounterState.NORMAL_WAVE) return
        val waveTier = currentCombatWaveTier()
        val slot = nextBalancedFormationSlot()
        val laneOffset = FORMATION_SLOT_OFFSETS_X[slot]
        val row = if (slot == 1 || slot == 3) 1 else 0
        val baseAnchorX = (player.pos.x * 0.35f).coerceIn(minX + 52f, maxX - 52f)
        val spawnX = (baseAnchorX + laneOffset).coerceIn(minX + 5f, maxX - 5f)
        val spawnY = player.pos.y + DISTANT_SPAWN_MIN_AHEAD_Y + FORMATION_SLOT_OFFSETS_Y[slot]

        val shouldBeMiniBoss = waveTier == 5 && !campaignMiniBossSpawned && enemies.none { it.isMiniBoss }
        val category = if (shouldBeMiniBoss) EnemyCategory.ATTACK_HELICOPTER else categoryForWaveTier(waveTier, slot)
        val isHeavy = shouldBeMiniBoss || (waveTier >= 5 && slot % 2 == 0)
        if (spawnSeparatedAirEnemy(
                category = category,
                rawX = spawnX,
                rawY = spawnY,
                alerted = true,
                formationSlot = slot,
                isHeavyUnit = isHeavy,
                isMiniBoss = shouldBeMiniBoss,
                formationPattern = stageWaveLabelFor(waveTier),
                incomingEntrySec = 0.70f + (row * 0.25f),
                formationRow = row,
                laneAnchorX = laneOffset
            )
        ) {
            campaignWaveEnemiesSpawned++
            if (shouldBeMiniBoss) {
                campaignMiniBossSpawned = true
                audioSystem?.playBossWarning()
                threatAlert = ThreatAlert("WAVE 5 MINI-BOSS: ${selectedEmpire.name} ELITE COMMANDER!", selectedEmpire.primaryColor, 3.5f)
            }
        }
    }

    private fun spawnEnemy(
        category: EnemyCategory,
        x: Float,
        y: Float,
        alerted: Boolean = false,
        formationSlot: Int = -1,
        isHeavyUnit: Boolean = false,
        isMiniBoss: Boolean = false,
        formationPattern: String = "STANDARD",
        incomingEntrySec: Float = 0.80f,
        formationRow: Int = 0,
        laneAnchorX: Float = x
    ): Boolean {
        if (category != EnemyCategory.ATTACK_HELICOPTER && category != EnemyCategory.FIGHTER_AIRCRAFT) {
            return false
        }
        if (gameMode == GameMode.ENDLESS_SURVIVAL &&
            (bossEncounterState != BossEncounterState.NORMAL_WAVE ||
                activeBoss != null ||
                bossSpawned ||
                waveEnemiesSpawned >= waveTotalEnemies ||
                (waveEnemiesDefeated + enemies.size) >= waveTotalEnemies ||
                endlessCycleSpawned >= ENDLESS_BOSS_CYCLE_KILLS ||
                (endlessCycleKills + enemies.size) >= ENDLESS_BOSS_CYCLE_KILLS)
        ) {
            return false
        }
        if (enemies.size >= MAX_ACTIVE_ENEMIES) return false
        val (safeX, safeY) = enforceDistantSpawnPosition(x, y)
        val hpMultiplier = currentWaveHpMultiplier * when {
            isMiniBoss -> 4.2f
            isHeavyUnit -> 1.85f
            else -> 1.0f
        }
        val isGround = false
        val z = when (category) {
            EnemyCategory.ATTACK_HELICOPTER -> maxOf(if (isMiniBoss) 11.8f else 11.4f, player.pos.z + 1.25f)
            EnemyCategory.FIGHTER_AIRCRAFT -> maxOf(11.6f, player.pos.z + 1.45f)
            else -> 0.1f
        }
        val velY = when (category) {
            EnemyCategory.FIGHTER_AIRCRAFT -> -26.0f
            EnemyCategory.ATTACK_HELICOPTER -> -5.5f
            EnemyCategory.GROUND_TANK -> -1.5f
            EnemyCategory.AA_TURRET -> 0f
            EnemyCategory.MISSILE_LAUNCHER -> -1.2f
            EnemyCategory.INFANTRY_SOLDIER -> 0f
            EnemyCategory.ROCKET_SOLDIER -> 0f
            EnemyCategory.WATCHTOWER_SNIPER -> 0f
        }

        val id = UUID.randomUUID().toString()
        val maxHp = category.baseHp * hpMultiplier
        val unitName = when {
            isMiniBoss -> "${selectedEmpire.name} MINI-BOSS COMMANDER"
            isHeavyUnit -> "${selectedEmpire.name} HEAVY ${category.label}"
            else -> "${selectedEmpire.name} ${category.label}"
        }
        val resolvedScore = when {
            isMiniBoss -> category.scoreVal * 5
            isHeavyUnit -> (category.scoreVal * 1.8f).toInt()
            else -> category.scoreVal
        }
        val resolvedSlot = if (formationSlot in 0 until FORMATION_SLOT_COUNT) formationSlot else nextBalancedFormationSlot()
        val resolvedLaneAnchor = laneAnchorX.coerceIn(-46.0f, 46.0f)
        val resolvedRow = formationRow.coerceIn(0, 2)
        val visualCharacterEmpire = currentEndlessCharacterEmpire()
        val pooled = enemyPool.removeFirstOrNull()
        val enemy = if (pooled != null) {
            pooled.reset(
                id = id,
                empire = selectedEmpire,
                category = category,
                px = safeX,
                py = safeY,
                pz = z,
                vx = 0f,
                vy = velY,
                vz = 0f,
                maxHealth = maxHp,
                scoreValue = resolvedScore,
                unitName = unitName,
                isGroundUnit = isGround,
                isAlerted = alerted,
                formationSlot = resolvedSlot,
                visualEmpire = visualCharacterEmpire,
                formationRow = resolvedRow,
                laneAnchorX = resolvedLaneAnchor
            )
            pooled.isHeavyUnit = isHeavyUnit
            pooled.isMiniBoss = isMiniBoss
            pooled.formationPattern = formationPattern
            pooled.incomingEntryTimer = incomingEntrySec.coerceAtLeast(0f)
            pooled
        } else {
            EnemyTarget(
                id = id,
                empire = selectedEmpire,
                category = category,
                pos = Vector3D(safeX, safeY, z),
                velocity = Vector3D(0f, velY, 0f),
                health = maxHp,
                maxHealth = maxHp,
                scoreValue = resolvedScore,
                unitName = unitName,
                isGroundUnit = isGround,
                isAlerted = alerted,
                formationSlot = resolvedSlot,
                isHeavyUnit = isHeavyUnit,
                isMiniBoss = isMiniBoss,
                fighterPassesRemaining = if (category == EnemyCategory.FIGHTER_AIRCRAFT) 2 else 1,
                jetBankSide = if (resolvedSlot % 2 == 0) 1f else -1f,
                formationPattern = formationPattern,
                incomingEntryTimer = incomingEntrySec.coerceAtLeast(0f),
                visualEmpire = visualCharacterEmpire,
                formationRow = resolvedRow,
                laneAnchorX = resolvedLaneAnchor
            )
        }
        enemies.add(enemy)
        return true
    }

    private data class EmpireFlagshipBossSpec(
        val campaignName: String,
        val endlessName: String,
        val hp: Float,
        val shield: Float,
        val weakPoint: BossWeakPoint?,
        val subsystems: MutableList<BossSubsystem>
    )

    private fun baseBossHitsForEmpire(empire: EmpireType): Int = when (empire) {
        EmpireType.DRAGON -> 950
        EmpireType.ALIEN -> 1050
        EmpireType.ORC -> 1150
        EmpireType.HUMAN -> 1250
    }

    private fun buildEmpireFlagshipBossSpec(
        empire: EmpireType,
        scale: Float = 1.0f
    ): EmpireFlagshipBossSpec {
        val campaignName = when (empire) {
            EmpireType.DRAGON -> "Ignis Rex: Dragon Emperor"
            EmpireType.ALIEN -> "Overseer Prime: Alien Mothership"
            EmpireType.ORC -> "Warlord Gashrak: Ironclad Sky Fortress"
            EmpireType.HUMAN -> "Project Titan: Supreme Gunship"
        }
        // Calibrated against manual autocannon (200-770 DPS) + MRL rocket burst so Big Bosses
        // sustain 25-45s multi-phase aerial battles across Scout through Ultimate War gunships.
        val baseHp = when (empire) {
            EmpireType.DRAGON -> 14000f
            EmpireType.ALIEN -> 16500f
            EmpireType.ORC -> 18500f
            EmpireType.HUMAN -> 20000f
        } * scale
        val baseShield = when (empire) {
            EmpireType.DRAGON -> 200f
            EmpireType.ALIEN -> 650f
            EmpireType.ORC -> 0f
            EmpireType.HUMAN -> 500f
        } * scale
        val weakPoint = when (empire) {
            EmpireType.DRAGON -> BossWeakPoint("Dragon Heart Core", Vector3D(0f, -0.6f, 0.2f), radius = 2.4f, damageMultiplier = 2.2f)
            EmpireType.ORC -> BossWeakPoint("Boiler Exhaust Vent", Vector3D(0f, 2.8f, 0.5f), radius = 2.2f, damageMultiplier = 2.5f)
            else -> null
        }
        val subsystems = mutableListOf<BossSubsystem>()
        when (empire) {
            EmpireType.ALIEN -> {
                subsystems.add(BossSubsystem("A_L_TURRET", "PORT PLASMA CANNON", 220f * scale, 220f * scale, offset = Vector3D(-4.2f, 0f, 0f)))
                subsystems.add(BossSubsystem("A_R_TURRET", "STARBOARD PLASMA CANNON", 220f * scale, 220f * scale, offset = Vector3D(4.2f, 0f, 0f)))
            }
            EmpireType.HUMAN -> {
                subsystems.add(BossSubsystem("H_GATLING", "30MM ROTARY VULCAN", 240f * scale, 240f * scale, offset = Vector3D(0f, -3.2f, -0.5f)))
                subsystems.add(BossSubsystem("H_L_MISSILE", "PORT STINGER POD", 200f * scale, 200f * scale, offset = Vector3D(-3.8f, 1.0f, 0f)))
                subsystems.add(BossSubsystem("H_R_MISSILE", "STARBOARD STINGER POD", 200f * scale, 200f * scale, offset = Vector3D(3.8f, 1.0f, 0f)))
            }
            else -> {}
        }
        return EmpireFlagshipBossSpec(
            campaignName = campaignName,
            endlessName = endlessThemedBossName(empire),
            hp = baseHp,
            shield = baseShield,
            weakPoint = weakPoint,
            subsystems = subsystems
        )
    }

    /**
     * Boss System: Stays inside Main Headquarters until all 50 Barracks are destroyed
     * AND Player triggers the HQ Danger Zone. Multi-phase aerial boss endurance & evasion AI.
     */
    fun spawnEmpireBoss() {
        if (activeBoss != null) return
        bossSpawned = true
        val spec = buildEmpireFlagshipBossSpec(selectedEmpire, scale = 1.0f)
        val bossHits = baseBossHitsForEmpire(selectedEmpire)

        val spawnZ = maxOf(12.2f, player.pos.z + 2.0f)
        val spawnPos = enemyHeadquarters?.let { hq ->
            if (kotlin.math.abs(player.pos.y - hq.pos.y) <= HQ_DANGER_ZONE_RADIUS + 40f) {
                Vector3D(hq.pos.x, hq.pos.y - 10f, spawnZ)
            } else {
                Vector3D(player.pos.x, player.pos.y + 39.0f, spawnZ)
            }
        } ?: Vector3D(0f, player.pos.y + 39.0f, spawnZ)

        activeBoss = BossCombatEntity(
            id = UUID.randomUUID().toString(),
            empire = selectedEmpire,
            name = spec.campaignName,
            pos = spawnPos,
            health = spec.hp,
            maxHealth = spec.hp,
            shield = spec.shield,
            maxShield = spec.shield,
            phase = 1,
            weakPoint = spec.weakPoint,
            subsystems = spec.subsystems,
            bossHitsRemaining = bossHits,
            maxBossHits = bossHits,
            patrolCenterX = spawnPos.x.coerceIn(minX + 42f, maxX - 42f),
            patrolDirection = 1f,
            attackPhase = BossAttackPhase.PATROL,
            isFinalBoss = (selectedEmpire == EmpireType.HUMAN),
            visualEmpire = selectedEmpire
        )
        audioSystem?.playBossWarning()
        audioSystem?.playRadioBigBossArrival()
        syncMusicContext()
        threatAlert = ThreatAlert(
            if (selectedEmpire == EmpireType.HUMAN) "FINAL BATTLE: ${spec.campaignName} EMERGED!" else "HQ DANGER ZONE: ${spec.campaignName} EMERGED!",
            Color(0xFFFF1744),
            6.0f
        )
        camera.screenShake = 5.0f
        createExplosion(spawnPos, selectedEmpire.primaryColor, count = 24, speed = 10f)
    }

    private fun updateEndlessBossStateMachine(delta: Float) {
        if (gameMode != GameMode.ENDLESS_SURVIVAL) return
        when (bossEncounterState) {
            BossEncounterState.INITIAL_EXPLORATION -> {
                bossStateTimer -= delta
                if (bossStateTimer <= PHASE_TIMER_EPSILON) {
                    bossStateTimer = 0f
                    bossEncounterState = BossEncounterState.NORMAL_WAVE
                    bossAnnouncementTitle = null
                    bossAnnouncementSubtitle = null
                    if (endlessCycleKills >= ENDLESS_BOSS_CYCLE_KILLS) {
                        triggerEndlessBossIntro()
                    } else {
                        enemySpawnTimer = (endlessSpawnIntervalSec * (1f - difficultyFactor * 0.35f)).coerceAtLeast(0.30f)
                        syncMusicContext()
                        audioSystem?.playRadioWaveTransition()
                        spawnEndlessWaveGroup(maxGroupSize = FORMATION_SLOT_COUNT)
                    }
                } else {
                    val secsLeft = kotlin.math.ceil(bossStateTimer.toDouble()).toInt().coerceAtLeast(1)
                    bossAnnouncementTitle = "INITIAL EXPLORATION"
                    bossAnnouncementSubtitle = "AIRSPACE CLEAR • WAVE $currentWave IN ${secsLeft}s (${waveTotalEnemies} HOSTILES)"
                }
            }
            BossEncounterState.NORMAL_WAVE -> Unit
            BossEncounterState.WAVE_COOLDOWN -> {
                bossStateTimer -= delta
                if (bossStateTimer <= PHASE_TIMER_EPSILON) {
                    bossStateTimer = 0f
                    bossEncounterState = BossEncounterState.NORMAL_WAVE
                    bossAnnouncementTitle = null
                    bossAnnouncementSubtitle = null
                    enemySpawnTimer = (endlessSpawnIntervalSec * (1f - difficultyFactor * 0.35f)).coerceAtLeast(0.30f)
                    syncMusicContext()
                    audioSystem?.playRadioWaveTransition()
                    if (endlessCycleKills >= ENDLESS_BOSS_CYCLE_KILLS && enemies.isEmpty()) {
                        triggerEndlessBossIntro()
                    } else {
                        spawnEndlessWaveGroup(maxGroupSize = FORMATION_SLOT_COUNT)
                    }
                } else {
                    val secsLeft = kotlin.math.ceil(bossStateTimer.toDouble()).toInt().coerceIn(1, 4)
                    bossAnnouncementTitle = "WAVE CLEAR"
                    bossAnnouncementSubtitle = "NEXT WAVE IN: $secsLeft"
                }
            }
            BossEncounterState.BOSS_INTRO -> {
                bossStateTimer -= delta
                if (bossStateTimer <= PHASE_TIMER_EPSILON) {
                    bossStateTimer = 0f
                    if (activeBoss == null && !bossSpawned && enemies.isEmpty()) {
                        spawnEndlessBigBoss()
                    }
                    bossEncounterState = BossEncounterState.BOSS_ACTIVE
                    bossAnnouncementTitle = null
                    bossAnnouncementSubtitle = null
                    syncMusicContext()
                }
            }
            BossEncounterState.BOSS_ACTIVE -> {
                if (activeBoss == null) {
                    bossEncounterState = BossEncounterState.BOSS_DEFEATED
                    bossStateTimer = BOSS_DEFEATED_BANNER_SEC
                    syncMusicContext()
                }
            }
            BossEncounterState.BOSS_DEFEATED -> {
                bossStateTimer -= delta
                if (bossStateTimer <= PHASE_TIMER_EPSILON) {
                    val spillover = (-bossStateTimer).coerceAtLeast(0f)
                    endlessCycleKills = 0
                    endlessCycleSpawned = 0
                    bossEncounterState = BossEncounterState.NEXT_WAVE
                    bossStateTimer = (NEXT_WAVE_EXPLORATION_SEC - spillover).coerceAtLeast(0f)
                    bossAnnouncementTitle = "FREE EXPLORATION"
                    val secsLeft = kotlin.math.ceil(bossStateTimer.toDouble()).toInt().coerceAtLeast(1)
                    bossAnnouncementSubtitle = "NEXT CYCLE #${endlessBossesDefeated + 1} IN ${secsLeft}s • 100 HOSTILES"
                    syncMusicContext()
                    audioSystem?.playRadioNextCycle()
                }
            }
            BossEncounterState.NEXT_WAVE -> {
                bossStateTimer -= delta
                if (bossStateTimer <= PHASE_TIMER_EPSILON) {
                    bossStateTimer = 0f
                    bossEncounterState = BossEncounterState.NORMAL_WAVE
                    activeEndlessBossType = null
                    bossAnnouncementTitle = null
                    bossAnnouncementSubtitle = null
                    waveTransitionTimer = 0f
                    enemySpawnTimer = (endlessSpawnIntervalSec * (1f - difficultyFactor * 0.35f)).coerceAtLeast(0.30f)
                    if (waveEnemiesDefeated >= waveTotalEnemies && enemies.isEmpty()) {
                        endlessCycleWaveIndex = ENDLESS_WAVES_PER_CYCLE
                        completeCurrentEndlessWave()
                    } else {
                        endlessCycleWaveIndex = 1
                        waveTotalEnemies = WAVE_1_ENEMY_COUNT
                        waveEnemiesSpawned = 0
                        waveEnemiesDefeated = 0
                    }
                    bossEncounterState = BossEncounterState.NORMAL_WAVE
                    bossAnnouncementTitle = null
                    bossAnnouncementSubtitle = null
                    syncMusicContext()
                    spawnEndlessWaveGroup(maxGroupSize = FORMATION_SLOT_COUNT)
                } else {
                    val secsLeft = kotlin.math.ceil(bossStateTimer.toDouble()).toInt().coerceAtLeast(1)
                    bossAnnouncementTitle = "FREE EXPLORATION"
                    bossAnnouncementSubtitle = "NEXT CYCLE #${endlessBossesDefeated + 1} IN ${secsLeft}s • 100 HOSTILES"
                }
            }
        }
    }

    private fun triggerEndlessBossIntro() {
        if (gameMode != GameMode.ENDLESS_SURVIVAL ||
            bossEncounterState != BossEncounterState.NORMAL_WAVE ||
            activeBoss != null ||
            bossSpawned ||
            enemies.isNotEmpty()
        ) {
            return
        }
        val themedBossName = endlessThemedBossName(selectedEmpire)
        bossEncounterState = BossEncounterState.BOSS_INTRO
        bossStateTimer = BOSS_INTRO_DURATION_SEC
        activeEndlessBossType = null
        endlessBossRewardClaimed = false
        bossAnnouncementTitle = "BIG BOSS APPROACHING"
        bossAnnouncementSubtitle = themedBossName

        syncMusicContext()
        audioSystem?.playBossWarning()
        audioSystem?.playRadioBigBossArrival()
        threatAlert = ThreatAlert(
            "WARNING: ${selectedEmpire.name} BOSS #${endlessBossesDefeated + 1} — $themedBossName",
            selectedEmpire.primaryColor,
            3.5f
        )
        updateHud()
    }

    fun spawnEndlessBigBoss() {
        if (gameMode != GameMode.ENDLESS_SURVIVAL || activeBoss != null || bossSpawned || enemies.isNotEmpty()) return
        val tier = endlessBossesDefeated + 1
        val diffScale = (1.0f + endlessBossesDefeated * 0.25f) * (if (isRoadToMillionFinalBattle) 1.15f else 1.0f)
        val spec = buildEmpireFlagshipBossSpec(selectedEmpire, scale = diffScale)
        val bossTitle = when {
            isRoadToMillionFinalBattle -> "${spec.endlessName} — FINAL EMPEROR"
            tier > 1 -> "${spec.endlessName} [T$tier]"
            else -> spec.endlessName
        }
        val bossHits = baseBossHitsForEmpire(selectedEmpire) + (endlessBossesDefeated * 150) + (if (isRoadToMillionFinalBattle) 350 else 0)

        val spawnPos = Vector3D(
            player.pos.x.coerceIn(minX + 20f, maxX - 20f),
            player.pos.y + 39.0f,
            maxOf(12.2f, player.pos.z + 2.0f)
        )
        bossSpawned = true
        activeEndlessBossType = null
        val visualBossEmpire = currentEndlessCharacterEmpire()
        activeBoss = BossCombatEntity(
            id = if (isRoadToMillionFinalBattle) "ROAD_FINAL_BOSS_${selectedEmpire.name}" else "ENDLESS_BOSS_${tier}_${selectedEmpire.name}",
            empire = selectedEmpire,
            name = bossTitle,
            pos = spawnPos,
            health = spec.hp,
            maxHealth = spec.hp,
            shield = spec.shield,
            maxShield = spec.shield,
            phase = 1,
            enrageFactor = (1.0f + endlessBossesDefeated * 0.08f).coerceAtMost(1.85f),
            weakPoint = spec.weakPoint,
            subsystems = spec.subsystems,
            bossHitsRemaining = bossHits,
            maxBossHits = bossHits,
            endlessBossType = null,
            bossTier = tier,
            patrolCenterX = spawnPos.x.coerceIn(minX + 42f, maxX - 42f),
            patrolDirection = 1f,
            attackPhase = BossAttackPhase.PATROL,
            isFinalBoss = isRoadToMillionFinalBattle,
            visualEmpire = visualBossEmpire
        )
        syncMusicContext()
        audioSystem?.playBossWarning()
        audioSystem?.playRadioBigBossArrival()
        camera.screenShake = 4.5f
        createExplosion(spawnPos, selectedEmpire.primaryColor, count = 26, speed = 11f)
        threatAlert = ThreatAlert(
            "${selectedEmpire.name} BIG BOSS #$tier DEPLOYED: $bossTitle!",
            selectedEmpire.primaryColor,
            4.5f
        )
    }

    private fun updateBoss(delta: Float) {
        val boss = activeBoss ?: return
        boss.animationPhase += delta * 2.2f * boss.enrageFactor
        if (boss.hitFlashTimer > 0f) boss.hitFlashTimer = (boss.hitFlashTimer - delta).coerceAtLeast(0f)
        if (boss.evadeCooldownTimer > 0f) boss.evadeCooldownTimer = (boss.evadeCooldownTimer - delta).coerceAtLeast(0f)

        // Check phase transitions by HP OR remaining hit threshold (66% / 33%)
        val hitPct = boss.bossHitsRemaining.toFloat() / boss.maxBossHits.toFloat()
        val hpPct = kotlin.math.min(boss.health / boss.maxHealth, hitPct)
        if (hpPct <= 0.33f && boss.phase < 3) {
            boss.phase = 3
            boss.enrageFactor = kotlin.math.max(boss.enrageFactor, 1.5f)
            boss.shield = kotlin.math.max(boss.shield, boss.maxShield)
            boss.weakPoint?.isExposed = true
            boss.attackTimer = -0.6f
            audioSystem?.playBossWarning()
            createExplosion(boss.pos, Color(0xFFFF1744), count = 18, speed = 9f)
            threatAlert = ThreatAlert("BOSS WARNING: ${boss.name} ENTERED PHASE 3 ENRAGED!", Color(0xFFFF1744), 5.0f)
        } else if (hpPct <= 0.66f && boss.phase < 2) {
            boss.phase = 2
            boss.enrageFactor = kotlin.math.max(boss.enrageFactor, 1.25f)
            boss.shield = kotlin.math.max(boss.shield, boss.maxShield * 0.7f)
            boss.attackTimer = -0.5f
            audioSystem?.playBossWarning()
            createExplosion(boss.pos, Color(0xFFFF9100), count = 14, speed = 8f)
            threatAlert = ThreatAlert("BOSS WARNING: ${boss.name} ENTERED PHASE 2 AGGRESSIVE!", Color(0xFFFF9100), 4.0f)
        }

        // Intelligent Evasive AI: Boss dodges incoming player rockets & guided missiles laterally during patrol
        val incomingThreat = missiles.any { !it.isEnemy && (it.pos - boss.pos).length() < 24f } ||
            rockets.any { (it.pos - boss.pos).length() < 20f }
        if (incomingThreat && boss.attackPhase == BossAttackPhase.PATROL && !boss.isEvading && boss.evadeCooldownTimer <= 0f) {
            boss.isEvading = true
            boss.evadeTimer = 0.65f
            boss.evadeCooldownTimer = if (boss.phase >= 2) 2.4f else 3.4f
            boss.evadeDirection = if (boss.pos.x >= player.pos.x) -1f else 1f
            createExplosion(boss.pos, Color(0xFF00E5FF), count = 6, speed = 5f)
        }

        // Smooth end-to-end horizontal wave patrol with safe standoff ahead of player (never covers player)
        val patrolHalfSpan = 38.0f
        if (kotlin.math.abs(player.pos.x - boss.patrolCenterX) > 34.0f) {
            val driftStep = 4.5f * delta
            boss.patrolCenterX += (player.pos.x - boss.patrolCenterX).coerceIn(-driftStep, driftStep)
        }
        val leftPatrolBound = (boss.patrolCenterX - patrolHalfSpan).coerceIn(minX + 14f, maxX - 14f)
        val rightPatrolBound = (boss.patrolCenterX + patrolHalfSpan).coerceIn(minX + 14f, maxX - 14f)

        val hoverWaveY = sin(boss.animationPhase * 1.1f) * 2.2f
        val baseStandoffY = (player.pos.y + 39.0f + hoverWaveY).coerceAtLeast(player.pos.y + 32.0f)
        val targetY = if (gameMode == GameMode.ENDLESS_SURVIVAL) {
            baseStandoffY.coerceAtLeast(minY + 12f)
        } else {
            baseStandoffY.coerceIn(minY + 12f, maxY - 12f)
        }
        boss.pos.y += (targetY - boss.pos.y) * 2.4f * delta
        if (boss.pos.y < player.pos.y + 30.0f && (gameMode == GameMode.ENDLESS_SURVIVAL || player.pos.y + 30.0f <= maxY - 8f)) {
            boss.pos.y = player.pos.y + 30.0f
        }

        if (boss.attackPhase == BossAttackPhase.PATROL) {
            if (boss.isEvading) {
                boss.evadeTimer -= delta
                boss.pos.x = (boss.pos.x + boss.evadeDirection * 24f * delta).coerceIn(leftPatrolBound, rightPatrolBound)
                if (boss.evadeTimer <= 0f) {
                    boss.isEvading = false
                }
            } else {
                val patrolSpeed = (19.5f + (boss.phase - 1) * 3.0f) * boss.enrageFactor
                boss.pos.x += boss.patrolDirection * patrolSpeed * delta
                if (boss.pos.x >= rightPatrolBound) {
                    boss.pos.x = rightPatrolBound
                    boss.patrolDirection = -1f
                } else if (boss.pos.x <= leftPatrolBound) {
                    boss.pos.x = leftPatrolBound
                    boss.patrolDirection = 1f
                }
            }
        }
        // Keep all Big Boss variants strictly airborne slightly above player helicopter altitude
        val targetBossZ = (maxOf(12.2f, player.pos.z + 2.0f) + sin(boss.animationPhase * 0.7f) * 0.45f)
            .coerceIn(11.4f, 14.6f)
        boss.pos.z += (targetBossZ - boss.pos.z) * 3.0f * delta
        if (boss.pos.z < 9.0f) boss.pos.z = 9.0f

        when (boss.currentAttackMode) {
            BossAttackMode.LASER_BEAM -> {
                boss.modeTimer += delta
                boss.laserDamageTickTimer = (boss.laserDamageTickTimer - delta).coerceAtLeast(0f)
                when (boss.attackPhase) {
                    BossAttackPhase.PREPARING -> {
                        // Track player X during early charge window (0.62s), then lock final 0.33s so player can dodge!
                        if (boss.modeTimer < BOSS_LASER_PREP_SEC * 0.65f) {
                            val trackRate = 1f - kotlin.math.exp(-7.5f * delta)
                            boss.laserTargetX += (player.pos.x - boss.laserTargetX) * trackRate
                        }
                        if (boss.modeTimer >= BOSS_LASER_PREP_SEC) {
                            boss.attackPhase = BossAttackPhase.RELEASING
                            boss.modeTimer = 0f
                            boss.laserDamageTickTimer = 0f
                            boss.activeAttackWarning = "LASER BEAM FIRING!"
                            audioSystem?.playLaserFire()
                            audioSystem?.playPlasmaCharge()
                            createExplosion(Vector3D(boss.laserTargetX, boss.pos.y - 3f, boss.pos.z), Color(0xFFFF1744), count = 10, speed = 7f)
                        }
                    }
                    BossAttackPhase.RELEASING -> {
                        val tierMult = 1f + (boss.bossTier - 1) * 0.15f
                        val beamMinY = boss.pos.y - 95.0f
                        if (kotlin.math.abs(player.pos.x - boss.laserTargetX) <= 3.8f &&
                            player.pos.y <= boss.pos.y &&
                            player.pos.y >= beamMinY &&
                            boss.laserDamageTickTimer <= 0f
                        ) {
                            boss.laserDamageTickTimer = 0.35f
                            applyPlayerIncomingDamage(rawDamage = 24f * tierMult, hitWeight = 1)
                            camera.screenShake = 2.8f
                            createExplosion(player.pos, boss.empire.primaryColor, count = 8, speed = 6f)
                        }
                        if (boss.modeTimer >= BOSS_LASER_RELEASE_SEC) {
                            boss.currentAttackMode = BossAttackMode.CRUISING
                            boss.attackPhase = BossAttackPhase.PATROL
                            boss.activeAttackWarning = null
                            boss.modeTimer = 0f
                            boss.attackTimer = 0f
                        }
                    }
                    BossAttackPhase.PATROL -> {
                        boss.attackPhase = BossAttackPhase.PREPARING
                        boss.modeTimer = 0f
                    }
                }
            }
            BossAttackMode.BOMB_SALVO -> {
                boss.modeTimer += delta
                when (boss.attackPhase) {
                    BossAttackPhase.PREPARING -> {
                        if (boss.modeTimer >= BOSS_BOMB_PREP_SEC) {
                            boss.attackPhase = BossAttackPhase.RELEASING
                            boss.modeTimer = 0f
                            boss.activeAttackWarning = "BOMB SALVO INCOMING!"
                            releaseBossBombSalvo(boss)
                        }
                    }
                    BossAttackPhase.RELEASING -> {
                        if (boss.modeTimer >= BOSS_BOMB_RELEASE_SEC) {
                            boss.currentAttackMode = BossAttackMode.CRUISING
                            boss.attackPhase = BossAttackPhase.PATROL
                            boss.activeAttackWarning = null
                            boss.modeTimer = 0f
                            boss.attackTimer = 0f
                        }
                    }
                    BossAttackPhase.PATROL -> {
                        boss.attackPhase = BossAttackPhase.PREPARING
                        boss.modeTimer = 0f
                    }
                }
            }
            BossAttackMode.AERIAL_CHARGE -> {
                boss.modeTimer += delta
                // 0.55s pullback telegraph before 1.1s forward dive lunge so player can strafe cleanly
                if (boss.modeTimer < 0.55f) {
                    val windupT = (boss.modeTimer / 0.55f).coerceIn(0f, 1f)
                    boss.chargeOffset = Vector3D(0f, windupT * 3.5f, windupT * 1.2f)
                    if (Math.random() < 0.35) {
                        createExplosion(boss.pos + boss.chargeOffset, Color(0xFFFF9100), count = 2, speed = 4f)
                    }
                } else {
                    val diveT = ((boss.modeTimer - 0.55f) / 1.10f).coerceIn(0f, 1f)
                    val diveY = sin(diveT * kotlin.math.PI.toFloat()) * 16.0f
                    boss.chargeOffset = Vector3D(0f, -diveY, -diveY * 0.25f)
                    val currentPos = boss.pos + boss.chargeOffset
                    if (kotlin.math.hypot(currentPos.x - player.pos.x, currentPos.y - player.pos.y) < 4.5f &&
                        kotlin.math.abs(currentPos.z - player.pos.z) < 4.5f
                    ) {
                        applyPlayerIncomingDamage(rawDamage = 32f, hitWeight = 1)
                        camera.screenShake = 3.5f
                        createExplosion(player.pos, Color(0xFFFF3D00), count = 4, speed = 5f)
                    }
                }
                if (boss.modeTimer >= 1.65f) {
                    boss.currentAttackMode = BossAttackMode.CRUISING
                    boss.attackPhase = BossAttackPhase.PATROL
                    boss.activeAttackWarning = null
                    boss.chargeOffset = Vector3D(0f, 0f, 0f)
                }
            }
            BossAttackMode.RAMMING_SURGE -> {
                boss.modeTimer += delta
                // 0.55s pullback telegraph before ramming surge
                if (boss.modeTimer < 0.55f) {
                    val windupT = (boss.modeTimer / 0.55f).coerceIn(0f, 1f)
                    boss.chargeOffset = Vector3D(0f, windupT * 3.2f, 0f)
                } else {
                    val surgeT = ((boss.modeTimer - 0.55f) / 1.15f).coerceIn(0f, 1f)
                    val surgeY = sin(surgeT * kotlin.math.PI.toFloat()) * 14.0f
                    boss.chargeOffset = Vector3D(0f, -surgeY, 0f)
                    val currentPos = boss.pos + boss.chargeOffset
                    if (kotlin.math.hypot(currentPos.x - player.pos.x, currentPos.y - player.pos.y) < 4.8f &&
                        kotlin.math.abs(currentPos.z - player.pos.z) < 4.5f
                    ) {
                        applyPlayerIncomingDamage(rawDamage = 36f, hitWeight = 1)
                        camera.screenShake = 4.0f
                    }
                }
                if (boss.modeTimer >= 1.70f) {
                    boss.currentAttackMode = BossAttackMode.CRUISING
                    boss.attackPhase = BossAttackPhase.PATROL
                    boss.activeAttackWarning = null
                    boss.chargeOffset = Vector3D(0f, 0f, 0f)
                }
            }
            BossAttackMode.FIRE_BREATH -> {
                boss.modeTimer += delta
                bossFireBreathCooldown -= delta
                if (bossFireBreathCooldown <= 0f) {
                    bossFireBreathCooldown = 0.14f
                    val muzzle = boss.pos.copy(y = boss.pos.y - 1.5f)
                    val breathVel = aimEnemyProjectileVelocity(muzzle, player.pos, 36f)
                    addBullet(obtainBullet(muzzle, breathVel, damage = 14f, isPlayer = false, life = 3.2f, isFlakBurst = true, isBossAttack = true))
                    audioSystem?.playFireAttack()
                    createExplosion(muzzle, Color(0xFFFF6D00), count = 3, speed = 6f)
                }
                if (boss.modeTimer >= 1.5f) {
                    boss.currentAttackMode = BossAttackMode.CRUISING
                    boss.attackPhase = BossAttackPhase.PATROL
                    boss.activeAttackWarning = null
                    bossFireBreathCooldown = 0f
                }
            }
            else -> {}
        }

        if (boss.attackPhase == BossAttackPhase.PATROL) {
            boss.attackTimer += delta * boss.enrageFactor
        }

        // Boss Attack Dispatcher (strictly gated on PATROL phase so laser/bomb phases never interrupt mid-cycle)
        if (boss.attackPhase == BossAttackPhase.PATROL && boss.attackTimer >= (2.0f / boss.enrageFactor)) {
            boss.attackTimer = 0f
            boss.attackState = (boss.attackState + 1) % 4
            audioSystem?.playRadioIncomingAttack()
            val bossMuzzle = boss.pos.copy(y = boss.pos.y - 2.0f)
            val aim = (player.pos - bossMuzzle).normalized()
            val roll = Math.random()
            val endlessType = boss.endlessBossType
            if (boss.attackState == 1) {
                startBossLaserAttack(boss)
            } else if (boss.attackState == 3) {
                startBossBombAttack(boss)
            } else if (endlessType != null) {
                dispatchEndlessBossAttack(boss, endlessType, aim, roll)
            } else {
                when (boss.empire) {
                    EmpireType.DRAGON -> {
                        when {
                            boss.phase == 1 -> {
                                if (roll < 0.6) {
                                    boss.currentAttackMode = BossAttackMode.FIREBALL_SALVO
                                    audioSystem?.playFireAttack()
                                    for (spread in listOf(-0.14f, 0f, 0.14f)) {
                                        val fireVel = aimEnemyProjectileVelocity(bossMuzzle, player.pos, 35.0f, spreadX = spread)
                                        addBullet(obtainBullet(bossMuzzle.copy(), fireVel, damage = 18f, isPlayer = false, life = 3.2f, isFlakBurst = true, isBossAttack = true))
                                    }
                                } else {
                                    boss.currentAttackMode = BossAttackMode.WING_SHOCKWAVE
                                    audioSystem?.playFireAttack()
                                    for (spread in listOf(-0.22f, 0f, 0.22f)) {
                                        val waveVel = aimEnemyProjectileVelocity(bossMuzzle, player.pos, 35.0f, spreadX = spread)
                                        addBullet(obtainBullet(bossMuzzle.copy(), waveVel, damage = 16f, isPlayer = false, life = 3.2f, isFlakBurst = true, isBossAttack = true))
                                    }
                                    camera.screenShake = 2.0f
                                }
                            }
                            boss.phase == 2 -> {
                                when {
                                    roll < 0.50 -> {
                                        boss.currentAttackMode = BossAttackMode.FIRE_BREATH
                                        boss.modeTimer = 0f
                                        bossFireBreathCooldown = 0f
                                        boss.activeAttackWarning = "INFERNO BREATH SWEEP!"
                                        audioSystem?.playDragonRoar()
                                        audioSystem?.playFireAttack()
                                    }
                                    else -> {
                                        boss.currentAttackMode = BossAttackMode.FIREBALL_SALVO
                                        audioSystem?.playFireAttack()
                                        for (i in -2..2) {
                                            val fireVel = aimEnemyProjectileVelocity(bossMuzzle, player.pos, 36.0f, spreadX = i * 0.12f)
                                            addBullet(obtainBullet(bossMuzzle.copy(), fireVel, damage = 20f, isPlayer = false, life = 3.2f, isFlakBurst = true, isBossAttack = true))
                                        }
                                    }
                                }
                            }
                            else -> {
                                boss.currentAttackMode = BossAttackMode.FIRE_BREATH
                                boss.modeTimer = 0f
                                bossFireBreathCooldown = 0f
                                boss.activeAttackWarning = "DRAGON EMPEROR INFERNO!"
                                audioSystem?.playDragonRoar()
                                audioSystem?.playFireAttack()
                                for (i in -2..2) {
                                    val fireVel = aimEnemyProjectileVelocity(bossMuzzle, player.pos, 36.0f, spreadX = i * 0.13f)
                                    addBullet(obtainBullet(bossMuzzle.copy(), fireVel, damage = 22f, isPlayer = false, life = 3.2f, isFlakBurst = true, isBossAttack = true))
                                }
                            }
                        }
                    }

                    EmpireType.ALIEN -> {
                        val leftAlive = boss.subsystems.find { it.id == "A_L_TURRET" }?.isDestroyed == false
                        val rightAlive = boss.subsystems.find { it.id == "A_R_TURRET" }?.isDestroyed == false

                        when {
                            boss.phase == 1 -> {
                                boss.currentAttackMode = BossAttackMode.PLASMA_CANNONS
                                audioSystem?.playPlasmaCharge()
                                val leftTurret = boss.pos.copy(x = boss.pos.x - 4.2f, y = boss.pos.y - 1.5f)
                                val rightTurret = boss.pos.copy(x = boss.pos.x + 4.2f, y = boss.pos.y - 1.5f)
                                if (leftAlive) {
                                    addBullet(obtainBullet(leftTurret, aimEnemyProjectileVelocity(leftTurret, player.pos, 35f), damage = 18f, isPlayer = false, life = 3.2f, isBossAttack = true))
                                }
                                if (rightAlive) {
                                    addBullet(obtainBullet(rightTurret, aimEnemyProjectileVelocity(rightTurret, player.pos, 35f), damage = 18f, isPlayer = false, life = 3.2f, isBossAttack = true))
                                }
                                if (!leftAlive && !rightAlive) {
                                    addBullet(obtainBullet(bossMuzzle, aimEnemyProjectileVelocity(bossMuzzle, player.pos, 36f), damage = 18f, isPlayer = false, life = 3.2f, isBossAttack = true))
                                }
                            }
                            boss.phase == 2 -> {
                                if (roll < 0.5 && gameMode != GameMode.ENDLESS_SURVIVAL) {
                                    boss.currentAttackMode = BossAttackMode.SUMMON_UFOS
                                    val summonY = player.pos.y + DISTANT_SPAWN_MIN_AHEAD_Y
                                    spawnSeparatedAirEnemy(EnemyCategory.FIGHTER_AIRCRAFT, boss.pos.x - 24f, summonY, alerted = true)
                                    spawnSeparatedAirEnemy(EnemyCategory.FIGHTER_AIRCRAFT, boss.pos.x + 24f, summonY + 4f, alerted = true)
                                    threatAlert = ThreatAlert("WARNING: ESCORT UFO FIGHTERS DEPLOYED", Color(0xFFD500F9), 2.0f)
                                } else {
                                    boss.currentAttackMode = BossAttackMode.HOMING_PLASMA
                                    audioSystem?.playMissileLaunch()
                                    val m1 = GuidedMissile(UUID.randomUUID().toString(), boss.pos.copy(x = boss.pos.x - 3f), Vector3D(-2f, -18f, 0f), "PLAYER", 32f, isEnemy = true, isBossAttack = true)
                                    val m2 = GuidedMissile(UUID.randomUUID().toString(), boss.pos.copy(x = boss.pos.x + 3f), Vector3D(2f, -18f, 0f), "PLAYER", 32f, isEnemy = true, isBossAttack = true)
                                    addMissile(m1)
                                    addMissile(m2)
                                }
                            }
                            else -> {
                                boss.currentAttackMode = BossAttackMode.ANTIMATTER_SWEEP
                                audioSystem?.playPlasmaCharge()
                                audioSystem?.playFireAttack()
                                for (i in -4..4) {
                                    val sweepVel = aimEnemyProjectileVelocity(bossMuzzle, player.pos, 36f, spreadX = i * 0.10f)
                                    addBullet(obtainBullet(bossMuzzle.copy(), sweepVel, damage = 22f, isPlayer = false, life = 3.2f, isBossAttack = true))
                                }
                                if (leftAlive || rightAlive) {
                                    val m = GuidedMissile(UUID.randomUUID().toString(), boss.pos.copy(), Vector3D(0f, -18f, 0f), "PLAYER", 35f, isEnemy = true, isBossAttack = true)
                                    addMissile(m)
                                }
                            }
                        }
                    }

                    EmpireType.ORC -> {
                        when {
                            boss.phase == 1 -> {
                                boss.currentAttackMode = BossAttackMode.SIEGE_CANNONS
                                audioSystem?.playHeavyCannon()
                                audioSystem?.playFireAttack()
                                val leftCannon = boss.pos.copy(x = boss.pos.x - 2.5f, y = boss.pos.y - 1.5f)
                                val rightCannon = boss.pos.copy(x = boss.pos.x + 2.5f, y = boss.pos.y - 1.5f)
                                addBullet(obtainBullet(leftCannon, aimEnemyProjectileVelocity(leftCannon, player.pos, 34f), damage = 35f, isPlayer = false, life = 3.2f, isTankShell = true, isBossAttack = true))
                                addBullet(obtainBullet(rightCannon, aimEnemyProjectileVelocity(rightCannon, player.pos, 34f), damage = 35f, isPlayer = false, life = 3.2f, isTankShell = true, isBossAttack = true))
                            }
                            boss.phase == 2 -> {
                                if (roll < 0.5 || gameMode == GameMode.ENDLESS_SURVIVAL) {
                                    boss.currentAttackMode = BossAttackMode.FLAK_MINEFIELD
                                    audioSystem?.playHeavyCannon()
                                    for (i in -2..2) {
                                        val flakVel = aimEnemyProjectileVelocity(bossMuzzle, player.pos, 32f, spreadX = i * 0.14f)
                                        addBullet(obtainBullet(bossMuzzle.copy(), flakVel, damage = 20f, isPlayer = false, life = 3.2f, isFlakBurst = true, isBossAttack = true))
                                    }
                                    addRocket(
                                        RocketCluster(
                                            id = UUID.randomUUID().toString(),
                                            pos = boss.pos.copy(z = boss.pos.z - 0.5f),
                                            velocity = Vector3D(0f, -18f, 0f),
                                            damage = 28f,
                                            splashRadius = 3.5f,
                                            life = 3.5f,
                                            targetId = "PLAYER",
                                            isEnemy = true,
                                            isBossAttack = true,
                                            homingTurnRate = 4.2f,
                                            maxSpeed = 36f
                                        )
                                    )
                                } else {
                                    boss.currentAttackMode = BossAttackMode.SUMMON_REINFORCEMENTS
                                    val summonY = player.pos.y + DISTANT_SPAWN_MIN_AHEAD_Y
                                    spawnSeparatedAirEnemy(EnemyCategory.ATTACK_HELICOPTER, boss.pos.x - 24f, summonY, alerted = true, isHeavyUnit = true)
                                    spawnSeparatedAirEnemy(EnemyCategory.ATTACK_HELICOPTER, boss.pos.x + 24f, summonY + 4f, alerted = true, isHeavyUnit = true)
                                    threatAlert = ThreatAlert("WARNING: ORC REINFORCEMENTS AIRBORNE", Color(0xFFC2410C), 2.0f)
                                }
                            }
                            else -> {
                                boss.currentAttackMode = BossAttackMode.SIEGE_CANNONS
                                audioSystem?.playHeavyCannon()
                                audioSystem?.playFireAttack()
                                for (i in -2..2) {
                                    val cannonOrigin = boss.pos.copy(x = boss.pos.x + i * 1.5f, y = boss.pos.y - 1.5f)
                                    addBullet(obtainBullet(cannonOrigin, aimEnemyProjectileVelocity(cannonOrigin, player.pos, 35f, spreadX = i * 0.05f), damage = 30f, isPlayer = false, life = 3.2f, isTankShell = true, isBossAttack = true))
                                }
                            }
                        }
                    }

                    EmpireType.HUMAN -> {
                        val gatlingAlive = boss.subsystems.find { it.id == "H_GATLING" }?.isDestroyed == false
                        val leftMissileAlive = boss.subsystems.find { it.id == "H_L_MISSILE" }?.isDestroyed == false
                        val rightMissileAlive = boss.subsystems.find { it.id == "H_R_MISSILE" }?.isDestroyed == false

                        when {
                            boss.phase == 1 -> {
                                boss.currentAttackMode = BossAttackMode.GATLING_BARRAGE
                                audioSystem?.playMachineGun()
                                if (gatlingAlive) {
                                    val leftGat = boss.pos.copy(x = boss.pos.x - 1f, y = boss.pos.y - 2.5f)
                                    val rightGat = boss.pos.copy(x = boss.pos.x + 1f, y = boss.pos.y - 2.5f)
                                    addBullet(obtainBullet(leftGat, aimEnemyProjectileVelocity(leftGat, player.pos, 38f), damage = 16f, isPlayer = false, life = 3.1f, isBossAttack = true))
                                    addBullet(obtainBullet(rightGat, aimEnemyProjectileVelocity(rightGat, player.pos, 38f), damage = 16f, isPlayer = false, life = 3.1f, isBossAttack = true))
                                } else {
                                    addBullet(obtainBullet(bossMuzzle, aimEnemyProjectileVelocity(bossMuzzle, player.pos, 38f), damage = 16f, isPlayer = false, life = 3.1f, isBossAttack = true))
                                }
                            }
                            boss.phase == 2 -> {
                                if (roll < 0.5 || gameMode == GameMode.ENDLESS_SURVIVAL) {
                                    boss.currentAttackMode = BossAttackMode.MISSILE_SALVO
                                    audioSystem?.playMissileLaunch()
                                    if (leftMissileAlive) {
                                        addRocket(RocketCluster(UUID.randomUUID().toString(), boss.pos.copy(x = boss.pos.x - 3.8f), Vector3D(-3f, -18f, 0f), damage = 28f, splashRadius = 3.5f, life = 3.5f, targetId = "PLAYER", isEnemy = true, isBossAttack = true, homingTurnRate = 4.5f, maxSpeed = 36f))
                                    }
                                    if (rightMissileAlive) {
                                        addRocket(RocketCluster(UUID.randomUUID().toString(), boss.pos.copy(x = boss.pos.x + 3.8f), Vector3D(3f, -18f, 0f), damage = 28f, splashRadius = 3.5f, life = 3.5f, targetId = "PLAYER", isEnemy = true, isBossAttack = true, homingTurnRate = 4.5f, maxSpeed = 36f))
                                    }
                                    if ((gameMode == GameMode.ENDLESS_SURVIVAL || (!leftMissileAlive && !rightMissileAlive)) && gatlingAlive) {
                                        val centerGat = boss.pos.copy(y = boss.pos.y - 2.5f)
                                        addBullet(obtainBullet(centerGat, aimEnemyProjectileVelocity(centerGat, player.pos, 38f), damage = 16f, isPlayer = false, life = 3.1f, isBossAttack = true))
                                    }
                                } else {
                                    boss.currentAttackMode = BossAttackMode.JET_AIRSTRIKE_SUPPORT
                                    val summonY = player.pos.y + DISTANT_SPAWN_MIN_AHEAD_Y
                                    spawnSeparatedAirEnemy(EnemyCategory.FIGHTER_AIRCRAFT, boss.pos.x - 24f, summonY, alerted = true)
                                    spawnSeparatedAirEnemy(EnemyCategory.FIGHTER_AIRCRAFT, boss.pos.x + 24f, summonY + 4f, alerted = true)
                                    threatAlert = ThreatAlert("WARNING: STEALTH FIGHTER AIRSTRIKE INCOMING", Color(0xFF0284C7), 2.0f)
                                }
                            }
                            else -> {
                                boss.currentAttackMode = BossAttackMode.TITAN_OVERDRIVE
                                audioSystem?.playHeavyCannon()
                                audioSystem?.playMissileLaunch()
                                if (gatlingAlive || (!leftMissileAlive && !rightMissileAlive)) {
                                    val leftGat = boss.pos.copy(x = boss.pos.x - 1f, y = boss.pos.y - 2.5f)
                                    val rightGat = boss.pos.copy(x = boss.pos.x + 1f, y = boss.pos.y - 2.5f)
                                    addBullet(obtainBullet(leftGat, aimEnemyProjectileVelocity(leftGat, player.pos, 40f), damage = 18f, isPlayer = false, life = 3.1f, isBossAttack = true))
                                    addBullet(obtainBullet(rightGat, aimEnemyProjectileVelocity(rightGat, player.pos, 40f), damage = 18f, isPlayer = false, life = 3.1f, isBossAttack = true))
                                }
                                if (leftMissileAlive) {
                                    addMissile(GuidedMissile(UUID.randomUUID().toString(), boss.pos.copy(x = boss.pos.x - 3.8f), Vector3D(-2.5f, -18f, 0f), "PLAYER", 36f, isEnemy = true, isBossAttack = true))
                                }
                                if (rightMissileAlive) {
                                    addMissile(GuidedMissile(UUID.randomUUID().toString(), boss.pos.copy(x = boss.pos.x + 3.8f), Vector3D(2.5f, -18f, 0f), "PLAYER", 36f, isEnemy = true, isBossAttack = true))
                                }
                            }
                        }
                    }
                }
            }
        }

        // Check Boss Defeat
        if (boss.bossHitsRemaining <= 0 || boss.health <= 0f) {
            onBossDefeated(boss)
        }
    }

    private fun startBossLaserAttack(boss: BossCombatEntity) {
        boss.currentAttackMode = BossAttackMode.LASER_BEAM
        boss.attackPhase = BossAttackPhase.PREPARING
        boss.modeTimer = 0f
        boss.laserDamageTickTimer = 0f
        boss.laserTargetX = player.pos.x
        boss.isEvading = false
        boss.activeAttackWarning = "LASER TARGET LOCKING — DODGE!"
        audioSystem?.playPlasmaCharge()
        threatAlert = ThreatAlert("${boss.name}: LASER BEAM CHARGING!", boss.empire.primaryColor, 1.4f)
    }

    private fun startBossBombAttack(boss: BossCombatEntity) {
        boss.currentAttackMode = BossAttackMode.BOMB_SALVO
        boss.attackPhase = BossAttackPhase.PREPARING
        boss.modeTimer = 0f
        boss.bombSalvoCount = when (boss.phase) {
            1 -> 3
            2 -> 4
            else -> 5
        }
        boss.isEvading = false
        boss.activeAttackWarning = "BOMB BAY OPENING — EVADE!"
        audioSystem?.playHeavyCannon()
        threatAlert = ThreatAlert("${boss.name}: BOMB SALVO PREPARING!", Color(0xFFFF9100), 1.4f)
    }

    private fun releaseBossBombSalvo(boss: BossCombatEntity) {
        val count = boss.bombSalvoCount.coerceIn(3, 5)
        val tierMult = 1f + (boss.bossTier - 1) * 0.15f
        val bombSpeed = 26.0f + (boss.bossTier - 1).coerceAtMost(3) * 1.2f
        val spreadX = when (count) {
            3 -> listOf(-14f, 0f, 14f)
            4 -> listOf(-18f, -6f, 6f, 18f)
            else -> listOf(-22f, -11f, 0f, 11f, 22f)
        }
        audioSystem?.playBombDrop()
        audioSystem?.playHeavyCannon()
        for ((idx, offX) in spreadX.withIndex()) {
            val startPos = Vector3D(boss.pos.x + (offX * 0.18f), boss.pos.y - 2.0f, boss.pos.z)
            val aimPoint = Vector3D(
                (player.pos.x + offX * 0.35f).coerceIn(minX + 8f, maxX - 8f),
                player.pos.y,
                player.pos.z
            )
            val fuse = 2.15f + idx * 0.14f
            val launchDir = (aimPoint - startPos).normalized()
            addBomb(
                BossBomb(
                    id = UUID.randomUUID().toString(),
                    pos = startPos,
                    targetPos = player.pos.copy(),
                    velocity = launchDir * bombSpeed,
                    blastRadius = 5.0f,
                    damage = 24f * tierMult,
                    fuseTimer = fuse,
                    maxFuseTimer = fuse,
                    empire = boss.empire,
                    isBossBomb = true,
                    speed = bombSpeed,
                    homingTurnRate = 2.45f,
                    isHomingActive = true
                )
            )
            createExplosion(startPos, Color(0xFFD500F9), count = 5, speed = 5f)
        }
    }

    private fun dispatchEndlessBossAttack(
        boss: BossCombatEntity,
        bossType: EndlessBossType,
        aim: Vector3D,
        roll: Double
    ) {
        val tierMult = 1f + (boss.bossTier - 1) * 0.15f
        val fireZ = (boss.pos.z - 0.5f).coerceAtLeast(8.0f)
        when (bossType) {
            EndlessBossType.HEAVY_TANK_BOSS -> {
                if (roll < 0.65) {
                    boss.currentAttackMode = BossAttackMode.SIEGE_CANNONS
                    audioSystem?.playHeavyCannon()
                    val count = if (boss.phase >= 3) 2 else 1
                    for (i in -count..count) {
                        val muzzle = boss.pos.copy(x = boss.pos.x + i * 1.4f, z = fireZ)
                        val vel = aimEnemyProjectileVelocity(muzzle, player.pos, 32f * tierMult, spreadX = i * 0.12f)
                        addBullet(obtainBullet(muzzle, vel, damage = 26f * tierMult, isPlayer = false, life = 2.6f, isTankShell = true, isBossAttack = true))
                    }
                } else {
                    boss.currentAttackMode = BossAttackMode.FLAK_MINEFIELD
                    for (i in -2..2) {
                        val muzzle = boss.pos.copy(z = fireZ)
                        val vel = aimEnemyProjectileVelocity(muzzle, player.pos, 28f * tierMult, spreadX = i * 0.14f)
                        addBullet(obtainBullet(muzzle, vel, damage = 18f * tierMult, isPlayer = false, life = 2.6f, isFlakBurst = true, isBossAttack = true))
                    }
                }
            }

            EndlessBossType.WAR_HELICOPTER_BOSS -> {
                if (boss.phase >= 2 && roll < 0.45) {
                    boss.currentAttackMode = BossAttackMode.MISSILE_SALVO
                    addMissile(GuidedMissile(UUID.randomUUID().toString(), boss.pos.copy(x = boss.pos.x - 3.6f), Vector3D(-2f, -17f, 0f), "PLAYER", 30f * tierMult, isEnemy = true, isBossAttack = true))
                    addMissile(GuidedMissile(UUID.randomUUID().toString(), boss.pos.copy(x = boss.pos.x + 3.6f), Vector3D(2f, -17f, 0f), "PLAYER", 30f * tierMult, isEnemy = true, isBossAttack = true))
                } else {
                    boss.currentAttackMode = BossAttackMode.GATLING_BARRAGE
                    val spread = if (boss.phase >= 3) 2 else 1
                    for (i in -spread..spread) {
                        val muzzle = boss.pos.copy(x = boss.pos.x + i * 1.1f)
                        val vel = aimEnemyProjectileVelocity(muzzle, player.pos, 36f, spreadX = i * 0.08f)
                        addBullet(obtainBullet(muzzle, vel, damage = 16f * tierMult, isPlayer = false, life = 2.6f, isBossAttack = true))
                    }
                }
            }

            EndlessBossType.ELITE_MECH_SOLDIER_BOSS -> {
                if (boss.phase >= 2 && roll < 0.45) {
                    boss.currentAttackMode = BossAttackMode.HOMING_PLASMA
                    addMissile(GuidedMissile(UUID.randomUUID().toString(), boss.pos.copy(x = boss.pos.x - 3.2f, z = fireZ), Vector3D(-1.8f, -16f, -0.5f), "PLAYER", 32f * tierMult, isEnemy = true, isBossAttack = true))
                    addMissile(GuidedMissile(UUID.randomUUID().toString(), boss.pos.copy(x = boss.pos.x + 3.2f, z = fireZ), Vector3D(1.8f, -16f, -0.5f), "PLAYER", 32f * tierMult, isEnemy = true, isBossAttack = true))
                } else {
                    boss.currentAttackMode = BossAttackMode.PLASMA_CANNONS
                    audioSystem?.playPlasmaCharge()
                    val half = if (boss.phase >= 3) 2 else 1
                    for (i in -half..half) {
                        val muzzle = boss.pos.copy(x = boss.pos.x + i * 1.6f, z = fireZ)
                        val vel = aimEnemyProjectileVelocity(muzzle, player.pos, 34f, spreadX = i * 0.10f)
                        addBullet(obtainBullet(muzzle, vel, damage = 20f * tierMult, isPlayer = false, life = 2.6f, isFlakBurst = (i == 0), isBossAttack = true))
                    }
                }
            }

            EndlessBossType.HEAVY_AIRCRAFT_BOSS -> {
                if (roll < 0.55) {
                    boss.currentAttackMode = BossAttackMode.ANTIMATTER_SWEEP
                    audioSystem?.playPlasmaCharge()
                    for (i in -3..3) {
                        val muzzle = boss.pos.copy()
                        val vel = aimEnemyProjectileVelocity(muzzle, player.pos, 38f, spreadX = i * 0.09f)
                        addBullet(obtainBullet(muzzle, vel, damage = 20f * tierMult, isPlayer = false, life = 2.6f, isBossAttack = true))
                    }
                } else {
                    boss.currentAttackMode = BossAttackMode.WING_SHOCKWAVE
                    addMissile(GuidedMissile(UUID.randomUUID().toString(), boss.pos.copy(x = boss.pos.x - 4.4f), Vector3D(-2.5f, -18f, 0f), "PLAYER", 34f * tierMult, isEnemy = true, isBossAttack = true))
                    addMissile(GuidedMissile(UUID.randomUUID().toString(), boss.pos.copy(x = boss.pos.x + 4.4f), Vector3D(2.5f, -18f, 0f), "PLAYER", 34f * tierMult, isEnemy = true, isBossAttack = true))
                }
            }
        }
    }

    private fun isEndlessPeacefulPhase(): Boolean =
        bossEncounterState == BossEncounterState.WAVE_COOLDOWN || (
            gameMode == GameMode.ENDLESS_SURVIVAL && (
                bossEncounterState == BossEncounterState.INITIAL_EXPLORATION ||
                    bossEncounterState == BossEncounterState.BOSS_DEFEATED ||
                    bossEncounterState == BossEncounterState.NEXT_WAVE
                )
            )

    private fun clearEnemyProjectiles() {
        val ebIt = bullets.iterator()
        while (ebIt.hasNext()) {
            val b = ebIt.next()
            if (!b.isPlayer) {
                recycleBullet(b)
                ebIt.remove()
            }
        }
        rockets.removeAll { it.isEnemy }
        missiles.removeAll { it.isEnemy }
        bossBombs.clear()
    }

    private fun onBossDefeated(boss: BossCombatEntity) {
        if (gameMode == GameMode.ENDLESS_SURVIVAL) {
            if (endlessBossRewardClaimed || bossEncounterState != BossEncounterState.BOSS_ACTIVE) return
            endlessBossRewardClaimed = true

            if (isRoadToMillionMode && isRoadToMillionFinalBattle) {
                isRoadToMillionFinalBattle = false
                isRoadToMillionCompleted = true
                isVictory = true

                val scoreAwarded = endlessBossScoreReward(endlessBossesDefeated) + 100_000
                triggerBossDestruction(boss, scoreAwarded = scoreAwarded, grantCampaignRewards = false)
                activeBoss = null
                bossSpawned = false

                for (e in enemies) recycleEnemy(e)
                enemies.clear()
                clearEnemyProjectiles()
                endlessCycleKills = 0
                endlessCycleSpawned = 0

                endlessBossesDefeated++
                endlessBossRotationIndex = selectedEmpire.ordinal
                endlessBestScore = maxOf(endlessBestScore, score)

                bossEncounterState = BossEncounterState.BOSS_DEFEATED
                bossStateTimer = 0f
                bossAnnouncementTitle = "STAGE 1 COMPLETE — 1,000,000 CONQUERED"
                bossAnnouncementSubtitle = "FINAL BATTLE WON • ALL 4 EMPIRES VICTORIOUS"

                onEndlessBossDefeated?.invoke(
                    EndlessBossDefeatedEvent(
                        bossNumber = endlessBossesDefeated,
                        empire = selectedEmpire,
                        bossType = boss.endlessBossType,
                        bossName = boss.name,
                        totalRegularKills = endlessTotalRegularKills,
                        scoreAwarded = scoreAwarded,
                        survivalScore = score
                    )
                )

                syncMusicContext()
                audioSystem?.playFinalVictory()
                audioSystem?.playRadioBigBossDefeated()
                threatAlert = ThreatAlert(
                    "STAGE 1 OFFICIALLY COMPLETED! 1,000,000 ENEMIES & FINAL EMPEROR DEFEATED!",
                    Color(0xFF00E676),
                    10.0f
                )
                updateHud()
                return
            }

            val scoreAwarded = endlessBossScoreReward(endlessBossesDefeated)
            triggerBossDestruction(boss, scoreAwarded = scoreAwarded, grantCampaignRewards = false)
            activeBoss = null
            bossSpawned = false

            // Clear the completed combat cycle before starting 20s free exploration
            for (e in enemies) recycleEnemy(e)
            enemies.clear()
            clearEnemyProjectiles()
            endlessCycleKills = 0
            endlessCycleSpawned = 0

            endlessBossesDefeated++
            endlessBossRotationIndex = selectedEmpire.ordinal
            endlessBestScore = maxOf(endlessBestScore, score)

            bossEncounterState = BossEncounterState.BOSS_DEFEATED
            bossStateTimer = BOSS_DEFEATED_BANNER_SEC
            bossAnnouncementTitle = "BIG BOSS DEFEATED!"
            bossAnnouncementSubtitle = "${boss.name} DESTROYED (+$scoreAwarded PTS) • 20s EXPLORATION"

            onEndlessBossDefeated?.invoke(
                EndlessBossDefeatedEvent(
                    bossNumber = endlessBossesDefeated,
                    empire = selectedEmpire,
                    bossType = boss.endlessBossType,
                    bossName = boss.name,
                    totalRegularKills = endlessTotalRegularKills,
                    scoreAwarded = scoreAwarded,
                    survivalScore = score
                )
            )

            syncMusicContext()
            audioSystem?.playRadioBigBossDefeated()
            threatAlert = ThreatAlert(
                "${selectedEmpire.name} BOSS #$endlessBossesDefeated DEFEATED! 20s FREE EXPLORATION BEFORE NEXT 100-ENEMY CYCLE",
                Color(0xFF00E676),
                4.5f
            )
            updateHud()
            return
        }

        triggerBossDestruction(boss, scoreAwarded = 25000, grantCampaignRewards = true)
        activeBoss = null
        enemyHeadquarters?.isBossDefeated = true
        syncMusicContext()
        audioSystem?.playRadioBigBossDefeated()
        threatAlert = ThreatAlert(
            "BOSS DEFEATED! DESTROY MAIN HEADQUARTERS CITADEL (1,000 HITS)!",
            Color(0xFF00E676),
            8.0f
        )
    }

    private fun triggerBossDestruction(
        boss: BossCombatEntity,
        scoreAwarded: Int = 25000,
        grantCampaignRewards: Boolean = true
    ) {
        if (grantCampaignRewards) {
            kills++
            creditsEarned += 5000
        }
        score += scoreAwarded
        camera.screenShake = 6.0f
        audioSystem?.playExplosion()

        // Massive explosion sequence
        for (i in 0 until 12) {
            val offset = Vector3D(
                (Math.random().toFloat() - 0.5f) * 14.0f,
                (Math.random().toFloat() - 0.5f) * 14.0f,
                (Math.random().toFloat() - 0.5f) * 4.0f
            )
            createExplosion(boss.pos + offset, boss.empire.primaryColor, count = 35, speed = 14f)
        }
    }

    fun applyDamageToBoss(damage: Float, hitPos: Vector3D, discreteHits: Int = 1): Boolean {
        val boss = activeBoss ?: return false
        val currentBossPos = boss.pos + boss.chargeOffset
        val isGroundOrTallBoss = boss.endlessBossType == EndlessBossType.HEAVY_TANK_BOSS ||
            boss.endlessBossType == EndlessBossType.ELITE_MECH_SOLDIER_BOSS

        fun withinHitRange(targetPos: Vector3D, radius: Float): Boolean {
            return if (isGroundOrTallBoss) {
                kotlin.math.hypot(hitPos.x - targetPos.x, hitPos.y - targetPos.y) < radius &&
                    kotlin.math.abs(hitPos.z - targetPos.z) < 12.5f
            } else {
                kotlin.math.hypot(hitPos.x - targetPos.x, hitPos.y - targetPos.y) < radius &&
                    kotlin.math.abs(hitPos.z - targetPos.z) < 5.0f
            }
        }

        // 1. Check Destructible Subsystems (preserve exact offset match + 5x visual wing pod hit zone)
        for (subsystem in boss.subsystems) {
            if (!subsystem.isDestroyed) {
                val subPos = currentBossPos + subsystem.offset
                val visualSubPos = currentBossPos + (subsystem.offset * 2.6f)
                if (withinHitRange(subPos, 3.2f) || withinHitRange(visualSubPos, 4.5f)) {
                    val wasDestroyed = subsystem.takeDamage(damage)
                    boss.registerHit(discreteHits, isWeakPointHit = false)
                    createExplosion(subPos, Color(0xFFFF9100), count = 6, speed = 5f)
                    if (wasDestroyed) {
                        val hullShock = if (boss.empire == EmpireType.ALIEN) 900f else 850f
                        boss.takeDamage(hullShock, isWeakPointHit = false)
                        createExplosion(subPos, Color(0xFFFF3D00), count = 30, speed = 12f)
                        score += 3500
                        camera.screenShake = 3.0f
                        audioSystem?.playExplosion()
                        threatAlert = ThreatAlert("SUBSYSTEM DESTROYED: ${subsystem.name}", Color(0xFF00E676), 3.5f)
                    }
                    if (boss.bossHitsRemaining <= 0 || boss.health <= 0f) {
                        onBossDefeated(boss)
                    }
                    return true
                }
            }
        }

        // 2. Check Weak Point
        boss.weakPoint?.let { wp ->
            if (wp.isExposed) {
                val wpPos = currentBossPos + wp.offset
                val visualWpPos = currentBossPos + (wp.offset * 2.6f)
                if (withinHitRange(wpPos, wp.radius) || withinHitRange(visualWpPos, wp.radius * 1.15f)) {
                    boss.takeDamage(damage, isWeakPointHit = true)
                    boss.registerHit(discreteHits, isWeakPointHit = true)
                    createExplosion(wpPos, Color(0xFFFFD600), count = 16, speed = 8f)
                    camera.screenShake = 2.4f
                    if (boss.bossHitsRemaining <= 0 || boss.health <= 0f) {
                        onBossDefeated(boss)
                    }
                    return true
                }
            }
        }

        // 3. Main Hull Hit (calibrated to aerial boss silhouette)
        if (withinHitRange(currentBossPos, if (isGroundOrTallBoss) 13.0f else 12.5f)) {
            boss.takeDamage(damage, isWeakPointHit = false)
            boss.registerHit(discreteHits, isWeakPointHit = false)
            createExplosion(hitPos, boss.empire.primaryColor, count = 8, speed = 6f)
            if (boss.bossHitsRemaining <= 0 || boss.health <= 0f) {
                onBossDefeated(boss)
            }
            return true
        }

        return false
    }

    private fun updateProjectiles(delta: Float) {
        val minProjY = camera.y - 30f
        val maxProjY = player.pos.y + 85f

        // Bullets
        val bIt = bullets.iterator()
        while (bIt.hasNext()) {
            val b = bIt.next()
            b.pos.x += b.velocity.x * delta
            b.pos.y += b.velocity.y * delta
            b.pos.z += b.velocity.z * delta
            b.life -= delta
            val outOfCorridor = b.pos.y < minProjY || b.pos.y > maxProjY || kotlin.math.abs(b.pos.x - player.pos.x) > 85f
            if (b.life <= 0f || outOfCorridor) {
                if (b.life <= 0f && b.isFlakBurst) {
                    createExplosion(b.pos, Color(0xFFFF9100), count = 10, speed = 6f)
                }
                recycleBullet(b)
                bIt.remove()
            }
        }

        // Homing Rockets (Player MRL & Enemy Homing Rockets) with turn-limited guidance and realistic overshoot miss behavior
        val rIt = rockets.iterator()
        while (rIt.hasNext()) {
            val r = rIt.next()
            r.life -= delta
            r.smokeTrail.add(r.pos.copy())
            if (r.smokeTrail.size > 6) r.smokeTrail.removeAt(0)

            val targetPos: Vector3D? = if (r.isEnemy) {
                if (player.flareActiveTimer > 0f) {
                    r.targetId = null
                    null
                } else {
                    player.pos
                }
            } else {
                val bossTarget = activeBoss?.let { if (r.targetId == null || r.targetId == it.id) it.pos + it.chargeOffset else null }
                val lockedEnemy = r.targetId?.let { tid -> enemies.find { it.id == tid }?.pos }
                if (bossTarget != null) {
                    bossTarget
                } else if (lockedEnemy != null) {
                    lockedEnemy
                } else {
                    val nearest = enemies
                        .filter { it.pos.y >= r.pos.y - 6f }
                        .minByOrNull { (it.pos - r.pos).length() }
                    r.targetId = nearest?.id
                    nearest?.pos
                }
            }

            if (targetPos != null) {
                val deltaVec = targetPos - r.pos
                val dist = deltaVec.length()
                val toTarget = if (dist > 0.001f) deltaVec * (1f / dist) else Vector3D(0f, if (r.isEnemy) -1f else 1f, 0f)
                val currentDir = r.velocity.normalized()
                val forwardDot = currentDir.x * toTarget.x + currentDir.y * toTarget.y + currentDir.z * toTarget.z
                // Overshoot check: if rocket has flown past an evading target and is receding, release homing lock so evasion works fairly
                if (forwardDot < -0.15f && dist > 4.2f) {
                    r.targetId = null
                    val speed = (r.velocity.length() + 28.0f * delta).coerceAtMost(r.maxSpeed)
                    r.velocity = currentDir * speed
                } else {
                    val turnAmount = (r.homingTurnRate * delta).coerceAtMost(0.85f)
                    val newDir = Vector3D(
                        currentDir.x + (toTarget.x - currentDir.x) * turnAmount,
                        currentDir.y + (toTarget.y - currentDir.y) * turnAmount,
                        currentDir.z + (toTarget.z - currentDir.z) * turnAmount
                    ).normalized()
                    val speed = (r.velocity.length() + 34.0f * delta).coerceAtMost(r.maxSpeed)
                    r.velocity = newDir * speed
                }
            } else {
                val dir = r.velocity.normalized()
                val fallbackDir = if (dir.length() > 0.01f) dir else Vector3D(0f, if (r.isEnemy) -1f else 1f, 0f)
                val speed = (r.velocity.length() + 30.0f * delta).coerceAtMost(r.maxSpeed)
                r.velocity = fallbackDir * speed
            }

            r.pos.x += r.velocity.x * delta
            r.pos.y += r.velocity.y * delta
            r.pos.z += r.velocity.z * delta

            val outOfCorridor = r.pos.y < minProjY - 15f ||
                r.pos.y > maxProjY + 20f ||
                kotlin.math.abs(r.pos.x - player.pos.x) > 95f
            if (r.life <= 0f || outOfCorridor) {
                if (r.life <= 0f) {
                    val expColor = when {
                        r.isBossAttack -> Color(0xFFD500F9)
                        r.isEnemy -> Color(0xFFFF1744)
                        else -> Color(0xFFFF6D00)
                    }
                    createExplosion(r.pos, expColor, count = 12, speed = 8f)
                }
                rIt.remove()
            }
        }

        // Missiles with target tracking, flare defeat, and overshoot miss physics
        val mIt = missiles.iterator()
        while (mIt.hasNext()) {
            val m = mIt.next()
            m.life -= delta
            m.smokeTrail.add(m.pos.copy())
            if (m.smokeTrail.size > 8) m.smokeTrail.removeAt(0)

            val targetPos = if (m.isEnemy) {
                if (player.flareActiveTimer > 0f) {
                    m.targetId = null
                    null
                } else {
                    player.pos
                }
            } else {
                activeBoss?.let { it.pos + it.chargeOffset } ?: enemies.find { it.id == m.targetId }?.pos
            }

            if (targetPos != null) {
                val deltaVec = targetPos - m.pos
                val dist = deltaVec.length()
                val toTarget = if (dist > 0.001f) deltaVec * (1f / dist) else Vector3D(0f, if (m.isEnemy) -1f else 1f, 0f)
                val currentDir = m.velocity.normalized()
                val forwardDot = currentDir.x * toTarget.x + currentDir.y * toTarget.y + currentDir.z * toTarget.z
                if (forwardDot < -0.20f && dist > 5.0f) {
                    m.targetId = null
                    val speed = (m.velocity.length() + 26f * delta).coerceAtMost(58f)
                    m.velocity = currentDir * speed
                } else {
                    val turnRate = (6.0f * delta).coerceAtMost(1.0f)
                    val newDir = Vector3D(
                        currentDir.x + (toTarget.x - currentDir.x) * turnRate,
                        currentDir.y + (toTarget.y - currentDir.y) * turnRate,
                        currentDir.z + (toTarget.z - currentDir.z) * turnRate
                    ).normalized()
                    val speed = (m.velocity.length() + 38f * delta).coerceAtMost(62f)
                    m.velocity = newDir * speed
                }
            } else {
                val dir = m.velocity.normalized()
                val fallbackDir = if (dir.length() > 0.01f) dir else Vector3D(0f, if (m.isEnemy) -1f else 1f, 0f)
                val speed = (m.velocity.length() + 25f * delta).coerceAtMost(55f)
                m.velocity = fallbackDir * speed
            }

            m.pos.x += m.velocity.x * delta
            m.pos.y += m.velocity.y * delta
            m.pos.z += m.velocity.z * delta

            if (m.life <= 0f || m.pos.y < minProjY - 15f || m.pos.y > maxProjY + 25f) {
                if (m.life <= 0f) {
                    val expColor = if (m.isBossAttack) Color(0xFFD500F9) else Color(0xFFFF3D00)
                    createExplosion(m.pos, expColor, count = 16, speed = 9f)
                }
                mIt.remove()
            }
        }

        // Homing Bombs (Regular Enemy Aircraft & Big Boss Salvos): track smoothly in 3D without teleporting
        val bombIt = bossBombs.iterator()
        while (bombIt.hasNext()) {
            val bomb = bombIt.next()
            if (isEndlessPeacefulPhase() || bomb.pos.y < minProjY - 15f || bomb.pos.y > maxProjY + 25f) {
                bombIt.remove()
                continue
            }
            bomb.smokeTrail.add(bomb.pos.copy())
            val maxTrail = if (bomb.isBossBomb) 10 else 7
            if (bomb.smokeTrail.size > maxTrail) bomb.smokeTrail.removeAt(0)

            if (bomb.isHomingActive && player.flareActiveTimer <= 0f) {
                val deltaVec = player.pos - bomb.pos
                val dist = deltaVec.length()
                val toTarget = if (dist > 0.001f) deltaVec * (1f / dist) else Vector3D(0f, -1f, 0f)
                val currentDir = bomb.velocity.normalized()
                val fallbackDir = if (currentDir.length() > 0.01f) currentDir else Vector3D(0f, -1f, 0f)
                val forwardDot = fallbackDir.x * toTarget.x + fallbackDir.y * toTarget.y + fallbackDir.z * toTarget.z
                if (forwardDot < -0.10f && dist > 4.5f) {
                    bomb.isHomingActive = false
                } else {
                    val turnAmount = (bomb.homingTurnRate * delta).coerceAtMost(0.75f)
                    val newDir = Vector3D(
                        fallbackDir.x + (toTarget.x - fallbackDir.x) * turnAmount,
                        fallbackDir.y + (toTarget.y - fallbackDir.y) * turnAmount,
                        fallbackDir.z + (toTarget.z - fallbackDir.z) * turnAmount
                    ).normalized()
                    bomb.velocity = newDir * bomb.speed
                    val trackLerp = (5.0f * delta).coerceAtMost(1f)
                    bomb.targetPos.x += (player.pos.x - bomb.targetPos.x) * trackLerp
                    bomb.targetPos.y += (player.pos.y - bomb.targetPos.y) * trackLerp
                    bomb.targetPos.z += (player.pos.z - bomb.targetPos.z) * trackLerp
                }
            } else if (player.flareActiveTimer > 0f) {
                bomb.isHomingActive = false
            }

            bomb.pos.x += bomb.velocity.x * delta
            bomb.pos.y += bomb.velocity.y * delta
            bomb.pos.z += bomb.velocity.z * delta
            bomb.fuseTimer -= delta

            val directHitDist = if (bomb.isBossBomb) 3.3f else 2.7f
            val hitPlayerDirectly = kotlin.math.hypot(bomb.pos.x - player.pos.x, bomb.pos.y - player.pos.y) <= directHitDist &&
                kotlin.math.abs(bomb.pos.z - player.pos.z) <= 3.8f

            if (hitPlayerDirectly || bomb.fuseTimer <= 0f) {
                val detPos = bomb.pos.copy()
                val expColor = if (bomb.isBossBomb) Color(0xFFE040FB) else Color(0xFFFF5252)
                createExplosion(detPos, expColor, count = if (bomb.isBossBomb) 20 else 14, speed = 11f)
                audioSystem?.playExplosion()
                camera.screenShake = maxOf(camera.screenShake, if (bomb.isBossBomb) 2.4f else 1.8f)
                if (kotlin.math.hypot(player.pos.x - detPos.x, player.pos.y - detPos.y) <= bomb.blastRadius &&
                    kotlin.math.abs(player.pos.z - detPos.z) <= 4.5f
                ) {
                    applyPlayerIncomingDamage(rawDamage = bomb.damage, hitWeight = 1)
                }
                bombIt.remove()
            }
        }
    }

    internal fun enemyHitRadius(category: EnemyCategory): Float = when (category) {
        EnemyCategory.INFANTRY_SOLDIER -> 4.2f
        EnemyCategory.ROCKET_SOLDIER -> 4.5f
        EnemyCategory.WATCHTOWER_SNIPER -> 5.0f
        EnemyCategory.AA_TURRET -> 5.8f
        EnemyCategory.MISSILE_LAUNCHER -> 5.8f
        EnemyCategory.GROUND_TANK -> 6.4f
        EnemyCategory.ATTACK_HELICOPTER -> 5.8f
        EnemyCategory.FIGHTER_AIRCRAFT -> 5.8f
    }

    private fun segmentToPointDistSq(
        ax: Float,
        ay: Float,
        az: Float,
        bx: Float,
        by: Float,
        bz: Float,
        px: Float,
        py: Float,
        pz: Float
    ): Float {
        val abx = bx - ax
        val aby = by - ay
        val abz = bz - az
        val lenSq = abx * abx + aby * aby + abz * abz
        if (lenSq <= 0.000001f) {
            val dx = px - bx
            val dy = py - by
            val dz = pz - bz
            return dx * dx + dy * dy + dz * dz
        }
        val t = (((px - ax) * abx + (py - ay) * aby + (pz - az) * abz) / lenSq).coerceIn(0f, 1f)
        val cx = ax + abx * t
        val cy = ay + aby * t
        val cz = az + abz * t
        val dx = px - cx
        val dy = py - cy
        val dz = pz - cz
        return dx * dx + dy * dy + dz * dz
    }

    private fun interceptBombIfHit(projPos: Vector3D, projPrevPos: Vector3D, hitRadius: Float): BossBomb? {
        if (bossBombs.isEmpty()) return null
        val hitRadiusSq = hitRadius * hitRadius
        val it = bossBombs.iterator()
        while (it.hasNext()) {
            val bomb = it.next()
            val distSq = segmentToPointDistSq(
                projPrevPos.x, projPrevPos.y, projPrevPos.z,
                projPos.x, projPos.y, projPos.z,
                bomb.pos.x, bomb.pos.y, bomb.pos.z
            )
            if (distSq <= hitRadiusSq) {
                val interceptPos = bomb.pos.copy()
                it.remove()
                createExplosion(interceptPos, Color(0xFF00E5FF), count = 12, speed = 8f)
                createExplosion(interceptPos, Color(0xFFFFD600), count = 10, speed = 7f)
                audioSystem?.playExplosion()
                camera.screenShake = maxOf(camera.screenShake, 1.5f)
                return bomb
            }
        }
        return null
    }

    private fun checkCollisions() {
        val sweepDelta = lastStepDelta.coerceIn(0.001f, 0.16f)

        // 1. Player Bullets vs Incoming Homing Bombs, Boss, Barracks, HQ & Enemies
        val bIt = bullets.iterator()
        while (bIt.hasNext()) {
            val b = bIt.next()
            if (!b.isPlayer) continue
            val bulletPrevPos = Vector3D(
                b.pos.x - b.velocity.x * sweepDelta,
                b.pos.y - b.velocity.y * sweepDelta,
                b.pos.z - b.velocity.z * sweepDelta
            )
            if (interceptBombIfHit(b.pos, bulletPrevPos, hitRadius = 2.4f) != null) {
                player.overdriveCharge = (player.overdriveCharge + 1.5f).coerceAtMost(100f)
                recycleBullet(b)
                bIt.remove()
                continue
            }

            val bulletHits = if (b.isPlayerPlasma) 2 else 1
            val barracksBulletDmg = if (b.isPlayerPlasma) 6f else 1f
            val hqBulletHits = if (b.isPlayerPlasma) 15 else 2

            // Boss check
            if (applyDamageToBoss(b.damage, b.pos, discreteHits = bulletHits)) {
                player.overdriveCharge = (player.overdriveCharge + 1.2f).coerceAtMost(100f)
                recycleBullet(b)
                bIt.remove()
                continue
            }

            // Barracks check (100 hits per barracks)
            var hitBarracks = false
            for (barracks in allBarracks) {
                if (!barracks.isDestroyed && (b.pos - barracks.pos).length() < 5.0f) {
                    hitBarracks = true
                    damageBarracks(barracks, barracksBulletDmg)
                    player.overdriveCharge = (player.overdriveCharge + 1.0f).coerceAtMost(100f)
                    createExplosion(b.pos, if (b.isPlayerPlasma) Color(0xFF00E5FF) else Color(0xFFFFD600), count = 5, speed = 6f)
                    recycleBullet(b)
                    bIt.remove()
                    break
                }
            }
            if (hitBarracks) continue

            // Headquarters check (1,000 hits after 50/50 barracks & Boss defeat)
            enemyHeadquarters?.let { hq ->
                if (!hq.isDestroyed && (b.pos - hq.pos).length() < 10.5f) {
                    if (hq.isUnlocked && hq.isBossDefeated) {
                        val explodedHq = hq.takeHitDamage(hqBulletHits)
                        player.overdriveCharge = (player.overdriveCharge + 1.5f).coerceAtMost(100f)
                        createExplosion(b.pos, Color(0xFFFF9100), count = 6, speed = 7f)
                        if (explodedHq) {
                            destroyHeadquarters()
                        }
                    } else if ((b.pos - hq.pos).length() < 10.5f) {
                        createExplosion(b.pos, Color(0xFF00E5FF), count = 3, speed = 4f)
                    }
                    recycleBullet(b)
                    bIt.remove()
                    hitBarracks = true
                }
            }
            if (hitBarracks) continue

            for (enemy in enemies) {
                val hitDist = enemyHitRadius(enemy.category)
                if ((b.pos - enemy.pos).length() < hitDist) {
                    enemy.health -= b.damage
                    enemy.isAlerted = true
                    enemy.hitFlashTimer = 0.14f
                    player.overdriveCharge = (player.overdriveCharge + 1.8f).coerceAtMost(100f)
                    createExplosion(b.pos, if (b.isPlayerPlasma) Color(0xFF00E5FF) else Color(0xFFFFD600), count = 4, speed = 5f)
                    if (!b.isPlayerPlasma) {
                        recycleBullet(b)
                        bIt.remove()
                    }
                    break
                }
            }
        }

        // 2. Homing Rockets (Player MRL vs Incoming Bombs/Enemies/Boss & Enemy/Boss Rockets vs Player)
        val rIt = rockets.iterator()
        while (rIt.hasNext()) {
            val r = rIt.next()
            var exploded = false

            if (!r.isEnemy) {
                val rocketPrevPos = Vector3D(
                    r.pos.x - r.velocity.x * sweepDelta,
                    r.pos.y - r.velocity.y * sweepDelta,
                    r.pos.z - r.velocity.z * sweepDelta
                )
                if (interceptBombIfHit(r.pos, rocketPrevPos, hitRadius = 3.4f) != null) {
                    player.overdriveCharge = (player.overdriveCharge + 2.5f).coerceAtMost(100f)
                    rIt.remove()
                    continue
                }

                // Player rocket vs Boss check (2 hits per rocket, explosive armor mitigation prevents instant boss melts)
                if (applyDamageToBoss(r.damage * 0.72f, r.pos, discreteHits = 2)) {
                    exploded = true
                }

                if (!exploded) {
                    // Barracks splash check (8 hits per rocket)
                    for (barracks in allBarracks) {
                        if (!barracks.isDestroyed && (r.pos - barracks.pos).length() < r.splashRadius + 2.0f) {
                            damageBarracks(barracks, 8f)
                            exploded = true
                            break
                        }
                    }
                }

                if (!exploded) {
                    // HQ splash check (12 hits per rocket)
                    enemyHeadquarters?.let { hq ->
                        if (hq.isUnlocked && hq.isBossDefeated && !hq.isDestroyed && (r.pos - hq.pos).length() < r.splashRadius + 5.0f) {
                            if (hq.takeHitDamage(12)) destroyHeadquarters()
                            exploded = true
                        }
                    }
                }

                if (!exploded) {
                    for (enemy in enemies) {
                        val directDist = maxOf(r.splashRadius, enemyHitRadius(enemy.category) + 1.5f)
                        if ((r.pos - enemy.pos).length() < directDist) {
                            enemy.health -= r.damage
                            enemy.isAlerted = true
                            enemy.hitFlashTimer = 0.18f
                            exploded = true
                            for (other in enemies) {
                                if (other.id != enemy.id && (other.pos - r.pos).length() < r.splashRadius + 3.5f) {
                                    other.health -= r.damage * 0.6f
                                    other.isAlerted = true
                                }
                            }
                            break
                        }
                    }
                }

                if (exploded) {
                    createExplosion(r.pos, Color(0xFFFF6D00), count = 16, speed = 10f)
                    audioSystem?.playExplosion()
                    camera.screenShake = 2.2f
                    rIt.remove()
                }
            } else {
                if (isEndlessPeacefulPhase()) {
                    createExplosion(r.pos, Color(0xFF00E5FF), count = 6, speed = 5f)
                    rIt.remove()
                } else if (
                    kotlin.math.hypot(r.pos.x - player.pos.x, r.pos.y - player.pos.y) < 3.6f &&
                    kotlin.math.abs(r.pos.z - player.pos.z) < 4.0f
                ) {
                    applyPlayerIncomingDamage(rawDamage = r.damage, hitWeight = 1)
                    val expColor = if (r.isBossAttack) Color(0xFFD500F9) else Color(0xFFFF1744)
                    createExplosion(r.pos, expColor, count = 18, speed = 10f)
                    audioSystem?.playExplosion()
                    camera.screenShake = 2.8f
                    rIt.remove()
                }
            }
        }

        // 3. Guided Missiles vs Incoming Bombs, Enemies, Boss, Barracks & HQ
        val mIt = missiles.iterator()
        while (mIt.hasNext()) {
            val m = mIt.next()
            var impacted = false

            if (!m.isEnemy) {
                val missilePrevPos = Vector3D(
                    m.pos.x - m.velocity.x * sweepDelta,
                    m.pos.y - m.velocity.y * sweepDelta,
                    m.pos.z - m.velocity.z * sweepDelta
                )
                if (interceptBombIfHit(m.pos, missilePrevPos, hitRadius = 3.4f) != null) {
                    mIt.remove()
                    continue
                }

                // Player missile vs Boss (12 hits per missile)
                if (applyDamageToBoss(m.damage, m.pos, discreteHits = 12)) {
                    impacted = true
                }

                // Player missile vs Barracks (15 hits per missile)
                if (!impacted) {
                    for (barracks in allBarracks) {
                        if (!barracks.isDestroyed && (m.pos - barracks.pos).length() < 5.5f) {
                            damageBarracks(barracks, 15f)
                            impacted = true
                            break
                        }
                    }
                }

                // Player missile vs HQ (25 hits per missile)
                if (!impacted) {
                    enemyHeadquarters?.let { hq ->
                        if (hq.isUnlocked && hq.isBossDefeated && !hq.isDestroyed && (m.pos - hq.pos).length() < 10.5f) {
                            if (hq.takeHitDamage(25)) destroyHeadquarters()
                            impacted = true
                        }
                    }
                }

                // Player missile vs Enemies
                if (!impacted) {
                    for (enemy in enemies) {
                        val hitDist = maxOf(3.2f, enemyHitRadius(enemy.category) + 1.0f)
                        if ((m.pos - enemy.pos).length() < hitDist) {
                            enemy.health -= m.damage
                            enemy.isAlerted = true
                            enemy.hitFlashTimer = 0.2f
                            impacted = true
                            for (other in enemies) {
                                if (other.id != enemy.id && (other.pos - m.pos).length() < 8.5f) {
                                    other.health -= m.damage * 0.5f
                                    other.isAlerted = true
                                }
                            }
                            break
                        }
                    }
                }
            } else if (!isEndlessPeacefulPhase()) {
                // Enemy missile vs Player
                if (kotlin.math.hypot(m.pos.x - player.pos.x, m.pos.y - player.pos.y) < 3.8f &&
                    kotlin.math.abs(m.pos.z - player.pos.z) < 4.2f
                ) {
                    applyPlayerIncomingDamage(rawDamage = m.damage, hitWeight = 1)
                    impacted = true
                    camera.screenShake = 3.5f
                }
            }

            if (impacted) {
                createExplosion(m.pos, Color(0xFFFF3D00), count = 28, speed = 13f)
                audioSystem?.playExplosion()
                mIt.remove()
            }
        }

        val peacefulPhase = isEndlessPeacefulPhase()

        // 4. Enemy Bullets vs Player (blocked during peaceful exploration/cooldowns)
        val ebIt = bullets.iterator()
        while (ebIt.hasNext()) {
            val b = ebIt.next()
            if (b.isPlayer) continue
            if (peacefulPhase) {
                recycleBullet(b)
                ebIt.remove()
                continue
            }

            val hitDistXY = when {
                b.isFlakBurst -> 4.2f
                b.isBossAttack -> 3.8f
                else -> 3.4f
            }
            if (kotlin.math.hypot(b.pos.x - player.pos.x, b.pos.y - player.pos.y) < hitDistXY &&
                kotlin.math.abs(b.pos.z - player.pos.z) < 4.0f
            ) {
                applyPlayerIncomingDamage(rawDamage = b.damage, hitWeight = 1)
                camera.screenShake = 2.0f
                createExplosion(b.pos, Color(0xFF00E5FF), count = 6, speed = 5f)
                recycleBullet(b)
                ebIt.remove()
            }
        }

        // 5. Check Destroyed Enemies
        var pendingRoadAdvance = false
        val eIt = enemies.iterator()
        while (eIt.hasNext()) {
            val enemy = eIt.next()
            if (!enemy.defeatProcessed && enemy.health <= 0f) {
                enemy.defeatProcessed = true
                kills++
                score += enemy.scoreValue
                if (gameMode == GameMode.ENDLESS_SURVIVAL) {
                    if (bossEncounterState == BossEncounterState.NORMAL_WAVE &&
                        waveEnemiesDefeated < waveTotalEnemies
                    ) {
                        waveEnemiesDefeated++
                    }
                    endlessTotalRegularKills++
                    if (bossEncounterState == BossEncounterState.NORMAL_WAVE &&
                        endlessCycleKills < ENDLESS_BOSS_CYCLE_KILLS
                    ) {
                        endlessCycleKills++
                    }
                    if (endlessTotalRegularKills >= EMPIRE_ENDLESS_CHALLENGE_TARGET && !empireMilestone250kAnnounced) {
                        empireMilestone250kAnnounced = true
                        if (isRoadToMillionMode) {
                            pendingRoadAdvance = true
                        } else {
                            threatAlert = ThreatAlert(
                                "${selectedEmpire.title} 250,000 KILLS REACHED — EMPIRE CONQUERED! WAR CONTINUES!",
                                Color(0xFF00E676),
                                6.0f
                            )
                        }
                    }
                    if (currentAggregateChallengeKills() >= ENDLESS_CHALLENGE_TARGET && !millionMilestoneAnnounced) {
                        millionMilestoneAnnounced = true
                        threatAlert = ThreatAlert(
                            "1,000,000 FOUR-EMPIRE CHALLENGE COMPLETE — LEGENDARY COMMANDER! ENDLESS WAR CONTINUES!",
                            Color(0xFFFFD600),
                            6.0f
                        )
                    }
                    endlessBestScore = maxOf(endlessBestScore, score)
                } else {
                    if (bossEncounterState == BossEncounterState.NORMAL_WAVE &&
                        campaignWaveEnemiesDefeated < campaignWaveTotalEnemies
                    ) {
                        campaignWaveEnemiesDefeated++
                    }
                }
                player.overdriveCharge = (player.overdriveCharge + 8f).coerceAtMost(100f)
                createExplosion(enemy.pos, enemy.empire.primaryColor, count = 22, speed = 10f)
                audioSystem?.playExplosion()
                camera.screenShake = 1.6f
                recycleEnemy(enemy)
                eIt.remove()
                if (pendingRoadAdvance && nextRoadEmpireCandidate() != null) {
                    break
                }
            }
        }

        if (pendingRoadAdvance && gameMode == GameMode.ENDLESS_SURVIVAL && isRoadToMillionMode) {
            completeCurrentRoadEmpireAndAdvance()
            return
        }

        if (gameMode == GameMode.ENDLESS_SURVIVAL &&
            bossEncounterState == BossEncounterState.NORMAL_WAVE &&
            endlessCycleKills >= ENDLESS_BOSS_CYCLE_KILLS &&
            enemies.isEmpty() &&
            activeBoss == null &&
            !bossSpawned
        ) {
            triggerEndlessBossIntro()
        }

        if (gameMode == GameMode.ENDLESS_SURVIVAL &&
            bossEncounterState == BossEncounterState.NORMAL_WAVE &&
            activeBoss == null &&
            waveEnemiesDefeated >= waveTotalEnemies &&
            enemies.isEmpty()
        ) {
            completeCurrentEndlessWave()
        }

        if (gameMode == GameMode.CAMPAIGN &&
            bossEncounterState == BossEncounterState.NORMAL_WAVE &&
            activeBoss == null &&
            enemyHeadquarters?.isUnlocked != true &&
            campaignWaveEnemiesDefeated >= campaignWaveTotalEnemies &&
            enemies.isEmpty()
        ) {
            completeCurrentCampaignWave()
        }
    }

    private fun nextRoadEmpireCandidate(): EmpireType? {
        val order = com.example.game.network.CampaignProgressionManager.STAGE_ORDER
        val currentIdx = order.indexOf(selectedEmpire)
        if (currentIdx < 0) return null
        for (idx in (currentIdx + 1) until order.size) {
            val candidate = order[idx]
            val seed = roadNextEmpireSeedProvider?.invoke(candidate)
            if (seed == null || seed.regularKills < EMPIRE_ENDLESS_CHALLENGE_TARGET) {
                return candidate
            }
        }
        return null
    }

    private fun completeCurrentRoadEmpireAndAdvance() {
        val completed = selectedEmpire
        val nextEmpire = nextRoadEmpireCandidate()
        if (roadCompletionNotifiedEmpires.add(completed)) {
            onRoadEmpireCompleted?.invoke(
                RoadEmpireCompletionEvent(
                    completedEmpire = completed,
                    nextEmpire = nextEmpire,
                    regularKills = endlessTotalRegularKills,
                    cycleKills = endlessCycleKills,
                    bossesDefeated = endlessBossesDefeated,
                    highestWave = maxOf(endlessBestWave, currentWave),
                    bestScore = maxOf(endlessBestScore, score),
                    wavesCompleted = wavesCompleted
                )
            )
        }

        if (nextEmpire == null) {
            if (currentAggregateChallengeKills() >= ENDLESS_CHALLENGE_TARGET &&
                !isRoadToMillionFinalBattle &&
                !isRoadToMillionCompleted
            ) {
                startRoadToMillionFinalBattle()
            } else {
                millionMilestoneAnnounced = true
                threatAlert = ThreatAlert(
                    "1,000,000 FOUR-EMPIRE ROAD COMPLETE — LEGENDARY COMMANDER! ENDLESS WAR CONTINUES!",
                    Color(0xFFFFD600),
                    6.0f
                )
                updateHud()
            }
            return
        }

        val seed = roadNextEmpireSeedProvider?.invoke(nextEmpire) ?: RoadEmpireSeed(
            regularKills = 0,
            cycleKills = 0,
            bossesDefeated = 0,
            otherEmpiresCappedKills = (roadOtherEmpiresCappedKills + EMPIRE_ENDLESS_CHALLENGE_TARGET)
                .coerceAtMost(ENDLESS_CHALLENGE_TARGET)
        )

        for (e in enemies) recycleEnemy(e)
        enemies.clear()
        clearEnemyProjectiles()
        activeBoss = null
        bossSpawned = false
        activeEndlessBossType = null
        endlessBossRewardClaimed = false
        player.lockedTargetId = null
        player.lockProgress = 0f

        selectedEmpire = nextEmpire
        roadOtherEmpiresCappedKills = seed.otherEmpiresCappedKills.coerceAtLeast(0)
        endlessTotalRegularKills = seed.regularKills.coerceAtLeast(0)
        endlessCycleKills = seed.cycleKills.coerceIn(0, ENDLESS_BOSS_CYCLE_KILLS)
        endlessCycleSpawned = endlessCycleKills
        endlessBossesDefeated = seed.bossesDefeated.coerceAtLeast(0)
        endlessBossRotationIndex = nextEmpire.ordinal
        kills = endlessTotalRegularKills
        currentWave = 1
        endlessCycleWaveIndex = 1
        wavesCompleted = 0
        waveEnemiesSpawned = 0
        waveEnemiesDefeated = 0
        waveTotalEnemies = minOf(WAVE_1_ENEMY_COUNT, (ENDLESS_BOSS_CYCLE_KILLS - endlessCycleKills).coerceAtLeast(1))
        waveTransitionTimer = 0f
        enemySpawnTimer = 0.4f
        completedWaveNumbers.clear()
        creditedWaveNumbers.clear()
        endlessCategoryDeck.clear()
        empireMilestone250kAnnounced = endlessTotalRegularKills >= EMPIRE_ENDLESS_CHALLENGE_TARGET
        millionMilestoneAnnounced = currentAggregateChallengeKills() >= ENDLESS_CHALLENGE_TARGET

        hazards.clear()
        structures.clear()
        allBarracks.clear()
        enemyHeadquarters = null
        furthestGeneratedY = (player.pos.y - 20f).coerceAtLeast(-20f)
        while (furthestGeneratedY < player.pos.y + 120f) {
            generateEnvironmentChunk(furthestGeneratedY)
            furthestGeneratedY += 30f
        }

        bossEncounterState = BossEncounterState.INITIAL_EXPLORATION
        bossStateTimer = INITIAL_EXPLORATION_DURATION_SEC
        val nextStageNum = getStageNumber(nextEmpire)
        bossAnnouncementTitle = "STAGE $nextStageNum UNLOCKED"
        bossAnnouncementSubtitle = "${nextEmpire.title} • INITIAL EXPLORATION 15s"
        threatAlert = ThreatAlert(
            "${completed.title} 250,000 CLEARED! STAGE $nextStageNum ${nextEmpire.title} UNLOCKED!",
            nextEmpire.primaryColor,
            5.5f
        )
        syncMusicContext()
        audioSystem?.playMissionComplete()
        audioSystem?.playRadioMissionStart()
        updateHud()
    }

    private fun startRoadToMillionFinalBattle() {
        if (gameMode != GameMode.ENDLESS_SURVIVAL ||
            !isRoadToMillionMode ||
            isRoadToMillionFinalBattle ||
            isRoadToMillionCompleted
        ) {
            return
        }
        millionMilestoneAnnounced = true
        isRoadToMillionFinalBattle = true
        for (e in enemies) recycleEnemy(e)
        enemies.clear()
        clearEnemyProjectiles()
        activeBoss = null
        bossSpawned = false
        activeEndlessBossType = null
        endlessBossRewardClaimed = false
        player.lockedTargetId = null
        player.lockProgress = 0f

        bossEncounterState = BossEncounterState.BOSS_INTRO
        bossStateTimer = BOSS_INTRO_DURATION_SEC
        bossAnnouncementTitle = "FINAL BATTLE — 1,000,000 ACHIEVED"
        bossAnnouncementSubtitle = "SUPREME ${selectedEmpire.name} EMPEROR APPROACHING"
        syncMusicContext()
        audioSystem?.playBossWarning()
        audioSystem?.playRadioBigBossArrival()
        threatAlert = ThreatAlert(
            "1,000,000 ENEMIES DEFEATED! FINAL BATTLE: DEFEAT THE SUPREME EMPEROR TO COMPLETE STAGE 1!",
            Color(0xFFFFD600),
            6.0f
        )
        updateHud()
    }

    private fun completeCurrentCampaignWave() {
        if (gameMode != GameMode.CAMPAIGN ||
            isGameOver ||
            isVictory ||
            bossEncounterState != BossEncounterState.NORMAL_WAVE ||
            activeBoss != null ||
            enemies.isNotEmpty()
        ) {
            return
        }
        val clearedWave = campaignWaveNumber
        campaignWaveNumber = clearedWave + 1
        campaignWaveTotalEnemies = 5 + ((campaignWaveNumber - 1) % 4)
        campaignWaveEnemiesSpawned = 0
        campaignWaveEnemiesDefeated = 0
        enemySpawnTimer = 0.35f
        clearEnemyProjectiles()

        bossEncounterState = BossEncounterState.WAVE_COOLDOWN
        bossStateTimer = WAVE_COOLDOWN_DURATION_SEC
        bossAnnouncementTitle = "WAVE $clearedWave CLEARED"
        bossAnnouncementSubtitle = "NEXT WAVE IN: 4"
        threatAlert = ThreatAlert(
            "${selectedEmpire.name} WAVE $clearedWave CLEARED! NEXT WAVE IN 4s",
            Color(0xFF00E676),
            3.5f
        )
        audioSystem?.playRadioWaveCleared()
        syncMusicContext()
        updateHud()
    }

    private fun updateCampaignWaveCooldown(delta: Float) {
        if (gameMode != GameMode.CAMPAIGN || bossEncounterState != BossEncounterState.WAVE_COOLDOWN) return
        bossStateTimer -= delta
        if (bossStateTimer <= PHASE_TIMER_EPSILON) {
            bossStateTimer = 0f
            bossEncounterState = BossEncounterState.NORMAL_WAVE
            bossAnnouncementTitle = null
            bossAnnouncementSubtitle = null
            enemySpawnTimer = 0.45f
            syncMusicContext()
            audioSystem?.playRadioWaveTransition()
            spawnCampaignWaveGroup()
        } else {
            val secsLeft = kotlin.math.ceil(bossStateTimer.toDouble()).toInt().coerceIn(1, 4)
            bossAnnouncementTitle = "WAVE CLEAR"
            bossAnnouncementSubtitle = "NEXT WAVE IN: $secsLeft"
        }
    }

    private fun completeCurrentEndlessWave() {
        if (gameMode != GameMode.ENDLESS_SURVIVAL ||
            isGameOver ||
            bossEncounterState != BossEncounterState.NORMAL_WAVE ||
            activeBoss != null ||
            enemies.isNotEmpty()
        ) {
            return
        }
        val completedWave = currentWave
        if (!completedWaveNumbers.add(completedWave)) return

        val waveKills = waveTotalEnemies
        val currentEmp = selectedEmpire
        val nextWave = completedWave + 1
        // Endless sorties stay in the player-selected Empire's theater until the player exits.
        val nextEmp = currentEmp

        wavesCompleted++
        score += endlessWaveRewardScore(completedWave, waveKills)
        endlessBestWave = maxOf(endlessBestWave, nextWave)
        endlessBestScore = maxOf(endlessBestScore, score)

        onEndlessWaveCompleted?.invoke(
            EndlessWaveCompletionEvent(
                waveNumber = completedWave,
                waveKills = waveKills,
                empire = currentEmp,
                nextEmpire = nextEmp,
                survivalScore = score
            )
        )

        val completedCycleWave = endlessCycleWaveIndex.coerceIn(1, ENDLESS_WAVES_PER_CYCLE)
        val nextCycleWave = if (completedCycleWave >= ENDLESS_WAVES_PER_CYCLE) 1 else completedCycleWave + 1
        val remainingCycleQuota = (ENDLESS_BOSS_CYCLE_KILLS - endlessCycleKills).coerceAtLeast(0)
        val baseNextWaveCount = endlessEnemyCountForWave(nextCycleWave)

        endlessCycleWaveIndex = nextCycleWave
        currentWave = nextWave
        waveTotalEnemies = if (remainingCycleQuota > 0) {
            minOf(baseNextWaveCount, remainingCycleQuota)
        } else {
            baseNextWaveCount
        }
        waveEnemiesSpawned = 0
        waveEnemiesDefeated = 0
        waveTransitionTimer = 0f
        enemySpawnTimer = 0.4f
        clearEnemyProjectiles()

        bossEncounterState = BossEncounterState.WAVE_COOLDOWN
        bossStateTimer = WAVE_COOLDOWN_DURATION_SEC
        bossAnnouncementTitle = "WAVE $completedWave CLEARED"
        bossAnnouncementSubtitle = "NEXT WAVE IN: 4"
        threatAlert = ThreatAlert(
            "${currentEmp.name} WAVE $completedWave CLEARED! NEXT WAVE IN 4s",
            Color(0xFF00E676),
            3.5f
        )
        audioSystem?.playRadioWaveCleared()
        syncMusicContext()
        updateHud()
    }

    private fun transitionEndlessEmpire(newEmpire: EmpireType, waveNumberForBanner: Int) {
        selectedEmpire = newEmpire
        hazards.clear()
        structures.clear()
        allBarracks.clear()
        enemyHeadquarters = null
        activeBoss = null
        bossSpawned = false
        furthestGeneratedY = (player.pos.y - 20f).coerceAtLeast(-20f)
        while (furthestGeneratedY < player.pos.y + 120f) {
            generateEnvironmentChunk(furthestGeneratedY)
            furthestGeneratedY += 30f
        }
        threatAlert = ThreatAlert(
            "WAVE $waveNumberForBanner // ENTERING ${newEmpire.title} THEATER!",
            newEmpire.primaryColor,
            4.5f
        )
        syncMusicContext()
        updateHud()
    }

    /**
     * Routes incoming combat damage through Energy Shield absorption and Titanium Armor
     * mitigation before penetrating into the 5-Heart x 10-Hit survival system.
     */
    fun applyPlayerIncomingDamage(rawDamage: Float, hitWeight: Int = 1) {
        if (isGameOver || isVictory || player.invulnerableTimer > 0f) return
        var remaining = rawDamage.coerceAtLeast(1f)

        if (player.shield > 0f) {
            val absorbed = kotlin.math.min(player.shield, remaining)
            player.shield = (player.shield - absorbed).coerceAtLeast(0f)
            remaining -= absorbed
            if (remaining <= 0.01f) {
                player.invulnerableTimer = 0.08f
                createExplosion(player.pos, Color(0xFF00E5FF), count = 5, speed = 4f)
                return
            }
        }

        if (remaining > 0f && player.armor > 0f) {
            val armorMitigated = kotlin.math.min(player.armor, remaining * 0.65f)
            player.armor = (player.armor - armorMitigated).coerceAtLeast(0f)
            remaining -= armorMitigated
            if (armorMitigated > 0f && remaining <= 2.0f) {
                player.hitFlashTimer = 0.12f
                player.invulnerableTimer = 0.08f
                createExplosion(player.pos, Color(0xFFFFB300), count = 4, speed = 4f)
                return
            }
        }

        applyPlayerHit(hitWeight)
    }

    /**
     * Central 5-Heart x 10-Hit player survival processor.
     */
    fun applyPlayerHit(hits: Int = 1) {
        if (isGameOver || isVictory || player.invulnerableTimer > 0f) return
        val heartLost = player.applyCombatHit(hits)
        if (player.hearts <= 0) {
            isGameOver = true
            threatAlert = ThreatAlert(
                "0/5 HEARTS REMAINING — WATCH AD TO CONTINUE?",
                Color(0xFFFF1744),
                10f
            )
            createExplosion(player.pos, Color(0xFFFF3D00), count = 45, speed = 16f)
            audioSystem?.playExplosion()
        } else if (heartLost) {
            threatAlert = ThreatAlert(
                "HEART LOST! ${player.hearts}/${player.maxHearts} HEARTS REMAINING (10 HITS/HEART)",
                Color(0xFFFF9100),
                2.5f
            )
            createExplosion(player.pos, Color(0xFFFF9100), count = 18, speed = 9f)
            audioSystem?.playExplosion()
        }
        updateHud()
    }

    fun damageBarracks(barracks: EnemyBarracks, damage: Float): Boolean {
        if (gameMode == GameMode.ENDLESS_SURVIVAL || barracks.isDestroyed) return false
        val wasDestroyed = barracks.takeDamage(damage)
        createExplosion(barracks.pos, Color(0xFFFF9100), count = 5, speed = 6f)
        if (wasDestroyed) {
            player.overdriveCharge = (player.overdriveCharge + 14f).coerceAtMost(100f)

            // Enforce persistent online record & anti-duplicate reward checks
            val destructionResult = campaignService?.recordBarracksDestruction(barracks)
                ?: BarracksDestructionResult.FirstTimeDestroyed(barracks.rewardCredits, barracks.scoreReward, barracksDestroyedCount + 1)

            when (destructionResult) {
                is BarracksDestructionResult.FirstTimeDestroyed -> {
                    barracksDestroyedCount = allBarracks.count { it.isDestroyed }
                    score += destructionResult.scoreAwarded
                    creditsEarned += destructionResult.creditsAwarded
                }
                is BarracksDestructionResult.AlreadyDestroyed -> {
                    barracksDestroyedCount = allBarracks.count { it.isDestroyed }
                }
            }

            audioSystem?.playExplosion()
            createExplosion(barracks.pos, Color(0xFFFF3D00), count = 26, speed = 12f)
            camera.screenShake = 2.5f

            val isHqUnlocked = barracksDestroyedCount >= 50 || (campaignService?.isHeadquartersUnlocked(selectedEmpire) == true)
            if (isHqUnlocked) {
                enemyHeadquarters?.let { hq ->
                    hq.isUnlocked = true
                    val distToHq = kotlin.math.hypot(player.pos.x - hq.pos.x, player.pos.y - hq.pos.y)
                    val inDangerZone = distToHq <= HQ_DANGER_ZONE_RADIUS || player.pos.y >= hq.pos.y - HQ_DANGER_ZONE_RADIUS
                    if (inDangerZone && !hq.isBossDefeated && !bossSpawned && activeBoss == null) {
                        spawnEmpireBoss()
                    } else {
                        threatAlert = ThreatAlert(
                            "ALL 50 ${selectedEmpire.name} BARRACKS DESTROYED! ADVANCE TO HQ DANGER ZONE FOR BOSS BATTLE!",
                            Color(0xFFFF1744),
                            8.0f
                        )
                    }
                }
                audioSystem?.playBossWarning()
            } else {
                threatAlert = ThreatAlert(
                    "${selectedEmpire.name} BARRACKS #${barracks.index} DESTROYED! [$barracksDestroyedCount / 50]",
                    Color(0xFFFFD600),
                    2.2f
                )
            }
            return true
        }
        return false
    }

    fun destroyHeadquarters() {
        if (gameMode == GameMode.ENDLESS_SURVIVAL) return
        val hq = enemyHeadquarters ?: return
        if (hq.isDestroyed || (!hq.isUnlocked && !hq.isBossDefeated)) return
        if (campaignService != null &&
            barracksDestroyedCount < 50 &&
            !campaignService.isHeadquartersUnlocked(selectedEmpire)
        ) {
            return
        }
        hq.health = 0f
        hq.hitsRemaining = 0
        hq.isDestroyed = true
        campaignService?.recordHeadquartersDestruction(selectedEmpire)
        score += 15000
        creditsEarned += 2500
        isVictory = true
        threatAlert = ThreatAlert("SUPREME VICTORY: ${selectedEmpire.title} HEADQUARTERS ANNIHILATED!", Color(0xFF00E676), 10.0f)
        createExplosion(hq.pos, Color(0xFFFF1744), count = 60, speed = 18f)
        createExplosion(hq.pos + Vector3D(4f, 4f, 2f), Color(0xFFFF9100), count = 40, speed = 15f)
        createExplosion(hq.pos + Vector3D(-4f, -4f, 2f), Color(0xFFFFD600), count = 40, speed = 15f)
        syncMusicContext()
        audioSystem?.playExplosion()
        if (selectedEmpire == EmpireType.HUMAN) {
            audioSystem?.playFinalVictory()
        } else {
            audioSystem?.playMissionComplete()
        }
        camera.screenShake = 5.0f
        updateHud()
    }


    private fun updateParticles(delta: Float) {
        val it = particles.iterator()
        while (it.hasNext()) {
            val p = it.next()
            p.pos.x += p.velocity.x * delta
            p.pos.y += p.velocity.y * delta
            p.pos.z += p.velocity.z * delta
            p.life -= delta
            if (p.life <= 0f) {
                recycleParticle(p)
                it.remove()
            }
        }
    }

    fun createExplosion(center: Vector3D, color: Color, count: Int, speed: Float) {
        val availableHeadroom = (MAX_PARTICLES - particles.size).coerceAtLeast(0)
        val spawnCount = if (particles.size >= MAX_PARTICLES) {
            minOf(count, 4)
        } else {
            minOf(count, maxOf(4, availableHeadroom))
        }
        for (i in 0 until spawnCount) {
            if (particles.size >= MAX_PARTICLES) {
                recycleParticle(particles.removeAt(0))
            }
            val theta = Math.random().toFloat() * kotlin.math.PI.toFloat() * 2f
            val phi = (Math.random().toFloat() - 0.5f) * kotlin.math.PI.toFloat()
            val spd = (Math.random().toFloat() * 0.8f + 0.2f) * speed
            val vx = cos(phi) * cos(theta) * spd
            val vy = cos(phi) * sin(theta) * spd
            val vz = sin(phi) * spd
            val life = Math.random().toFloat() * 0.45f + 0.25f
            val radius = (Math.random().toFloat() * 4.5f + 3f)
            val pooled = particlePool.removeFirstOrNull()
            val particle = if (pooled != null) {
                pooled.reset(
                    px = center.x,
                    py = center.y,
                    pz = center.z,
                    vx = vx,
                    vy = vy,
                    vz = vz,
                    color = color,
                    radius = radius,
                    life = life
                )
                pooled
            } else {
                VisualParticle(
                    pos = center.copy(),
                    velocity = Vector3D(vx, vy, vz),
                    color = color,
                    radius = radius,
                    life = life,
                    maxLife = life
                )
            }
            particles.add(particle)
        }
    }

    private fun currentAggregateChallengeKills(): Int {
        val currentCapped = endlessTotalRegularKills.coerceIn(0, EMPIRE_ENDLESS_CHALLENGE_TARGET)
        return (roadOtherEmpiresCappedKills.coerceAtLeast(0) + currentCapped)
            .coerceIn(0, ENDLESS_CHALLENGE_TARGET)
    }

    private fun updateHud() {
        val rocketCdPct = 1.0f
        val missileCdPct = (1.0f - (player.missileTimer / player.missileCooldown)).coerceIn(0f, 1f)
        val flareCdPct = (1.0f - (player.flareCooldownTimer / player.flareCooldownMax)).coerceIn(0f, 1f)
        val overdrivePct = (player.overdriveCharge / 100f).coerceIn(0f, 1f)

        val lockedName = activeBoss?.name ?: enemies.find { it.id == player.lockedTargetId }?.unitName
        val hq = enemyHeadquarters

        _hudState.value = GameHudState(
            health = player.health,
            maxHealth = player.maxHealth,
            armor = player.armor,
            maxArmor = player.maxArmor,
            shield = player.shield,
            maxShield = player.maxShield,
            hearts = player.hearts,
            maxHearts = player.maxHearts,
            hitsRemainingInHeart = player.hitsRemainingInHeart,
            hitsPerHeart = player.hitsPerHeart,
            score = score,
            kills = kills,
            missionProgressPercent = missionProgress,
            rocketAmmo = player.maxRocketAmmo,
            maxRocketAmmo = player.maxRocketAmmo,
            rocketCooldownPercent = rocketCdPct,
            isRocketReady = !isGameOver && !isVictory,
            missileAmmo = player.missileAmmo,
            maxMissileAmmo = player.maxMissileAmmo,
            missileReadyPercent = missileCdPct,
            isMissileReady = player.missileTimer <= 0f && player.missileAmmo >= 2,
            lockedTargetName = if (player.lockProgress >= 0.9f) lockedName else null,
            flareCooldownPercent = flareCdPct,
            isFlareReady = player.flareCooldownTimer <= 0f,
            overdriveChargePercent = overdrivePct,
            isOverdriveReady = player.overdriveCharge >= 100f,
            isAutoFiring = player.isAutoFiring,
            activeThreat = threatAlert,
            isGameOver = isGameOver,
            isVictory = if (gameMode == GameMode.ENDLESS_SURVIVAL && !(isRoadToMillionMode && isRoadToMillionCompleted)) false else isVictory,
            activeEmpire = selectedEmpire,
            stageNumber = getStageNumber(selectedEmpire),
            helicopterClass = player.heloClass,
            bossEntity = activeBoss,
            creditsEarned = creditsEarned,
            barracksDestroyedCount = barracksDestroyedCount,
            totalBarracks = if (gameMode == GameMode.ENDLESS_SURVIVAL) 0 else 50,
            isHeadquartersUnlocked = hq?.isUnlocked ?: false,
            isHqBossDefeated = hq?.isBossDefeated ?: false,
            isDangerZoneTriggered = hq?.isDangerZoneTriggered ?: false,
            hqHitsRemaining = hq?.hitsRemaining ?: 1000,
            hqMaxHits = hq?.maxHits ?: 1000,
            headquartersPos = hq?.pos,
            gameMode = gameMode,
            currentWave = currentWave,
            wavesCompleted = wavesCompleted,
            waveEnemiesRemaining = (waveTotalEnemies - waveEnemiesDefeated).coerceAtLeast(0),
            waveEnemiesTotal = waveTotalEnemies,
            endlessBestWave = maxOf(endlessBestWave, currentWave),
            endlessBestScore = maxOf(endlessBestScore, score),
            endlessSyncStatus = endlessSyncStatus,
            endlessTotalRegularKills = endlessTotalRegularKills,
            endlessChallengeTarget = EMPIRE_ENDLESS_CHALLENGE_TARGET,
            endlessAggregateKills = currentAggregateChallengeKills(),
            endlessAggregateTarget = ENDLESS_CHALLENGE_TARGET,
            endlessCycleKills = endlessCycleKills,
            endlessCycleRemaining = endlessCycleRemaining,
            endlessCycleTarget = ENDLESS_BOSS_CYCLE_KILLS,
            endlessBossesDefeated = endlessBossesDefeated,
            endlessBossRotationIndex = endlessBossRotationIndex,
            bossEncounterState = bossEncounterState,
            activeEndlessBossType = activeEndlessBossType,
            bossAnnouncementTitle = bossAnnouncementTitle,
            bossAnnouncementSubtitle = bossAnnouncementSubtitle,
            cameraZoom = camera.zoom,
            campaignWave = currentCombatWaveTier(),
            stageWaveLabel = stageWaveLabelFor(currentCombatWaveTier()),
            isFinalBattle = isFinalBattleActive(),
            nextWaveCountdownSec = if (bossEncounterState == BossEncounterState.WAVE_COOLDOWN) {
                kotlin.math.ceil(bossStateTimer.toDouble()).toInt().coerceIn(1, 4)
            } else {
                null
            },
            isWaveCooldownActive = (bossEncounterState == BossEncounterState.WAVE_COOLDOWN)
        )
    }

    fun currentMusicPhase(): MusicPhase {
        return when {
            isVictory || bossEncounterState == BossEncounterState.BOSS_DEFEATED -> MusicPhase.VICTORY_CUE
            activeBoss != null ||
                bossEncounterState == BossEncounterState.BOSS_INTRO ||
                bossEncounterState == BossEncounterState.BOSS_ACTIVE -> MusicPhase.BOSS_BATTLE
            gameMode == GameMode.ENDLESS_SURVIVAL && (
                bossEncounterState == BossEncounterState.INITIAL_EXPLORATION ||
                    bossEncounterState == BossEncounterState.WAVE_COOLDOWN ||
                    bossEncounterState == BossEncounterState.NEXT_WAVE
                ) -> MusicPhase.EXPLORATION
            else -> MusicPhase.REGULAR_COMBAT
        }
    }

    fun syncMusicContext() {
        audioSystem?.setMusicContext(
            empire = selectedEmpire,
            phase = currentMusicPhase(),
            stageNumber = getStageNumber(selectedEmpire),
            isFinalBattle = isFinalBattleActive(),
            isMiniBoss = enemies.any { it.isMiniBoss }
        )
    }

    fun transitionToEmpire(newEmpire: EmpireType) {
        selectedEmpire = newEmpire
        if (gameMode == GameMode.ENDLESS_SURVIVAL) {
            transitionEndlessEmpire(newEmpire, currentWave)
            return
        }
        threatAlert = ThreatAlert("WAR THEATER: ${newEmpire.title} OPEN-WORLD SORTIE", newEmpire.primaryColor, 5.0f)
        hazards.clear()
        structures.clear()
        allBarracks.clear()
        barracksDestroyedCount = 0
        enemyHeadquarters = null
        activeBoss = null
        bossSpawned = false
        furthestGeneratedY = player.pos.y
        initOpenWorldObjectives()
        generateEnvironmentChunk(furthestGeneratedY)
        syncMusicContext()
        updateHud()
    }

    private fun initOpenWorldObjectives() {
        allBarracks.clear()
        // Procedurally distribute 50 distinct barracks across the expansive open-world theater
        val random = java.util.Random(selectedEmpire.ordinal * 1000L + 42L)
        val empireDefenders = when (selectedEmpire) {
            EmpireType.HUMAN -> listOf(EnemyCategory.ATTACK_HELICOPTER, EnemyCategory.FIGHTER_AIRCRAFT, EnemyCategory.ATTACK_HELICOPTER)
            EmpireType.ORC -> listOf(EnemyCategory.ATTACK_HELICOPTER, EnemyCategory.ATTACK_HELICOPTER, EnemyCategory.FIGHTER_AIRCRAFT)
            EmpireType.DRAGON -> listOf(EnemyCategory.ATTACK_HELICOPTER, EnemyCategory.FIGHTER_AIRCRAFT, EnemyCategory.ATTACK_HELICOPTER)
            EmpireType.ALIEN -> listOf(EnemyCategory.FIGHTER_AIRCRAFT, EnemyCategory.ATTACK_HELICOPTER, EnemyCategory.FIGHTER_AIRCRAFT)
        }

        for (i in 1..50) {
            val posX = (random.nextFloat() * 340f - 170f)
            val posY = 35f + (i * 18.0f) + (random.nextFloat() * 8f - 4f)
            val barracksId = "BARRACKS_${selectedEmpire.name}_$i"
            val barracksName = "${selectedEmpire.name} BARRACKS OUTPOST #$i"

            val isAlreadyDestroyed = campaignService?.isBarracksDestroyed(barracksId) == true

            val barracks = EnemyBarracks(
                id = barracksId,
                index = i,
                empire = selectedEmpire,
                name = barracksName,
                pos = Vector3D(posX, posY, 0.1f),
                health = if (isAlreadyDestroyed) 0f else 100f,
                maxHealth = 100f,
                hitsRemaining = if (isAlreadyDestroyed) 0 else 100,
                maxHits = 100,
                isDestroyed = isAlreadyDestroyed,
                isDiscovered = isAlreadyDestroyed,
                defenderTypes = empireDefenders
            )
            allBarracks.add(barracks)

            // Register Barracks Physical 3D Structure in world
            structures.add(
                TerrainStructure(
                    id = "STRUCT_BARRACKS_$i",
                    type = StructureType.BARRACKS_FORT,
                    empire = selectedEmpire,
                    pos = Vector3D(posX, posY, 0.1f),
                    width = 8.0f,
                    length = 8.0f,
                    height = 5.0f
                )
            )

            // Spawn localized defenders initially only for frontline barracks (Y <= 95)
            if (!isAlreadyDestroyed && posY <= 95f) {
                spawnBarracksDefenders(barracks)
            }
        }

        barracksDestroyedCount = allBarracks.count { it.isDestroyed }

        // Fortified Enemy Headquarters located at the apex of the territory (Y = 1020f), 1,000 Hits
        val hqName = "${selectedEmpire.name} SUPREME CITADEL & HEADQUARTERS"
        val isHqUnlocked = barracksDestroyedCount >= 50 || (campaignService?.isHeadquartersUnlocked(selectedEmpire) == true)
        val isHqDestroyed = campaignService?.isHeadquartersDestroyed(selectedEmpire) == true

        val hq = EnemyHeadquarters(
            id = "HQ_${selectedEmpire.name}",
            empire = selectedEmpire,
            name = hqName,
            pos = Vector3D(0f, 1020f, 0.1f),
            isUnlocked = isHqUnlocked,
            isDestroyed = isHqDestroyed,
            health = if (isHqDestroyed) 0f else 1000f,
            maxHealth = 1000f,
            hitsRemaining = if (isHqDestroyed) 0 else 1000,
            maxHits = 1000
        )
        enemyHeadquarters = hq
        structures.add(
            TerrainStructure(
                id = "STRUCT_HQ",
                type = StructureType.HEADQUARTERS_FORT,
                empire = selectedEmpire,
                pos = hq.pos,
                width = 16.0f,
                length = 16.0f,
                height = 10.0f
            )
        )
    }

    private fun spawnBarracksDefenders(barracks: EnemyBarracks) {
        if (barracks.isDestroyed || barracks.defendersSpawned || bossEncounterState == BossEncounterState.WAVE_COOLDOWN) return
        barracks.defendersSpawned = true
        val defenders = barracks.defenderTypes
        val waveTier = currentCombatWaveTier()
        val spawnBaseY = maxOf(barracks.pos.y + 8.0f, player.pos.y + DISTANT_SPAWN_MIN_AHEAD_Y)
        if (defenders.size >= 2) {
            spawnSeparatedAirEnemy(defenders[0], barracks.pos.x - 24.0f, spawnBaseY, alerted = barracks.isAlertTriggered, isHeavyUnit = waveTier >= 5, formationRow = 0, laneAnchorX = -24.0f)
            spawnSeparatedAirEnemy(defenders[1], barracks.pos.x + 24.0f, spawnBaseY + 14.0f, alerted = barracks.isAlertTriggered, isHeavyUnit = waveTier >= 5, formationRow = 1, laneAnchorX = 24.0f)
        }
        if (defenders.size >= 3 && barracks.index % 2 == 0) {
            spawnSeparatedAirEnemy(defenders[2], barracks.pos.x, spawnBaseY + 24.0f, alerted = barracks.isAlertTriggered, isHeavyUnit = waveTier >= 5, formationRow = 1, laneAnchorX = 0.0f)
        }
    }

    private fun generateInitialEnvironment() {
        if (gameMode == GameMode.CAMPAIGN) {
            initOpenWorldObjectives()
        } else {
            allBarracks.clear()
            enemyHeadquarters = null
            barracksDestroyedCount = 0
        }
        furthestGeneratedY = -20f
        while (furthestGeneratedY < 120f) {
            generateEnvironmentChunk(furthestGeneratedY)
            furthestGeneratedY += 30f
        }
    }

    private fun updateEnvironment(delta: Float) {
        // Stream open-world terrain chunks as player explores
        while (furthestGeneratedY < player.pos.y + 110f) {
            generateEnvironmentChunk(furthestGeneratedY)
            furthestGeneratedY += 30f
        }

        // Territory proximity trigger: entering a barracks zone alerts the garrison & spawns tank/troop patrol from distant boundary
        for (b in allBarracks) {
            val distToBarracks = (b.pos - player.pos).length()
            if (!b.isDiscovered && distToBarracks < player.radarRange + 25f) {
                b.isDiscovered = true
            }
            if (!b.isDestroyed && !b.isAlertTriggered && distToBarracks < 52f) {
                b.isAlertTriggered = true
                if (threatAlert == null) {
                    threatAlert = ThreatAlert(
                        "TERRITORY ALERT: BARRACKS #${b.index} GARRISON MOBILIZED!",
                        selectedEmpire.primaryColor,
                        2.0f
                    )
                }
                if (enemies.size < MAX_ACTIVE_ENEMIES && bossEncounterState == BossEncounterState.NORMAL_WAVE) {
                    val distantY = maxOf(b.pos.y + 12f, player.pos.y + DISTANT_SPAWN_MIN_AHEAD_Y)
                    spawnSeparatedAirEnemy(EnemyCategory.ATTACK_HELICOPTER, b.pos.x, distantY, alerted = true)
                }
            }
            if (!b.isDestroyed && !b.defendersSpawned &&
                b.pos.y >= player.pos.y - 20f && b.pos.y <= player.pos.y + 75f &&
                enemies.size < MAX_ACTIVE_ENEMIES
            ) {
                spawnBarracksDefenders(b)
            }
        }

        val hIt = hazards.iterator()
        while (hIt.hasNext()) {
            val h = hIt.next()
            h.cycleTimer += delta
            if (h.cycleTimer >= 4.2f) {
                h.cycleTimer = 0f
                h.state = HazardState.WARNING
                if (threatAlert == null && (h.pos - player.pos).length() < 30f) {
                    threatAlert = ThreatAlert("WARNING: ${h.type.warningText}", selectedEmpire.primaryColor, 1.8f)
                }
            } else if (h.cycleTimer >= 1.2f && h.state == HazardState.WARNING) {
                h.state = HazardState.ACTIVE
                if ((h.pos - player.pos).length() < 24f) {
                    audioSystem?.playExplosion()
                }
            } else if (h.cycleTimer >= 2.6f && h.state == HazardState.ACTIVE) {
                h.state = HazardState.DORMANT
            }

            val isPeacefulCooldownPhase = bossEncounterState == BossEncounterState.WAVE_COOLDOWN || (
                gameMode == GameMode.ENDLESS_SURVIVAL && (
                    bossEncounterState == BossEncounterState.INITIAL_EXPLORATION ||
                        bossEncounterState == BossEncounterState.BOSS_DEFEATED ||
                        bossEncounterState == BossEncounterState.NEXT_WAVE
                    )
                )
            if (h.state == HazardState.ACTIVE && !isPeacefulCooldownPhase) {
                val dist = (Vector3D(h.pos.x, h.pos.y, player.pos.z) - player.pos).length()
                if (dist < h.radius) {
                    applyPlayerIncomingDamage(rawDamage = h.damage, hitWeight = 1)
                    camera.screenShake = 1.8f
                    createExplosion(player.pos, selectedEmpire.primaryColor, count = 3, speed = 4f)
                }
            }

            // Safe open-world cleanup of distant hazards
            if (h.pos.y < camera.y - 80.0f) {
                hIt.remove()
            }
        }
        while (hazards.size > MAX_HAZARDS) {
            hazards.removeAt(0)
        }

        // Clean up distant decorative structures to maintain Android performance (keeping Barracks and HQ intact)
        structures.removeAll {
            it.type != StructureType.BARRACKS_FORT && it.type != StructureType.HEADQUARTERS_FORT && it.pos.y < camera.y - 80.0f
        }
        while (structures.size > MAX_STRUCTURES) {
            val idx = structures.indexOfFirst {
                it.type != StructureType.BARRACKS_FORT && it.type != StructureType.HEADQUARTERS_FORT
            }
            if (idx >= 0) structures.removeAt(idx) else break
        }
    }

    private fun generateEnvironmentChunk(startY: Float) {
        val rand = java.util.Random(startY.toLong())
        // Natural forests, distant hills, and sparse empire landmarks framed cleanly away from center aerial lanes
        val fx = if (rand.nextBoolean()) (rand.nextFloat() * 75f + 42f) else -(rand.nextFloat() * 75f + 42f)
        val fy = startY + rand.nextFloat() * 24f
        structures.add(TerrainStructure(UUID.randomUUID().toString(), StructureType.DENSE_FOREST, selectedEmpire, Vector3D(fx, fy, 0.1f), 6.5f, 6.5f, 3.8f))

        val mx = if (rand.nextBoolean()) (rand.nextFloat() * 80f + 56f) else -(rand.nextFloat() * 80f + 56f)
        structures.add(TerrainStructure(UUID.randomUUID().toString(), StructureType.MOUNTAIN_HILL, selectedEmpire, Vector3D(mx, startY + 14f, 0.1f), 11f, 11f, 8.5f))

        val alternateChunk = ((startY / 30f).toInt() and 1) == 0
        when (selectedEmpire) {
            EmpireType.DRAGON -> {
                if (alternateChunk) {
                    structures.add(TerrainStructure(UUID.randomUUID().toString(), StructureType.VOLCANIC_SPIRE, selectedEmpire, Vector3D(-28f, startY + 6f, 0.1f), 5.5f, 5.5f, 10f))
                } else {
                    structures.add(TerrainStructure(UUID.randomUUID().toString(), StructureType.DRAGON_CASTLE, selectedEmpire, Vector3D(32f, startY + 16f, 0.1f), 7.5f, 9f, 11f))
                }
                hazards.add(EnvironmentHazard(UUID.randomUUID().toString(), HazardType.LAVA_GEYSER, Vector3D(-6f, startY + 12f, 0.1f), radius = 4.5f, damage = 28f))
            }
            EmpireType.ALIEN -> {
                if (alternateChunk) {
                    structures.add(TerrainStructure(UUID.randomUUID().toString(), StructureType.ALIEN_PYLON, selectedEmpire, Vector3D(-26f, startY + 8f, 0.1f), 5f, 5f, 11f))
                } else {
                    structures.add(TerrainStructure(UUID.randomUUID().toString(), StructureType.MOTHERSHIP_PORTAL, selectedEmpire, Vector3D(28f, startY + 18f, 0.1f), 7.5f, 7.5f, 8.5f))
                }
                hazards.add(EnvironmentHazard(UUID.randomUUID().toString(), HazardType.PLASMA_LIGHTNING, Vector3D(12f, startY + 14f, 0.1f), radius = 4.2f, damage = 25f))
            }
            EmpireType.ORC -> {
                if (alternateChunk) {
                    structures.add(TerrainStructure(UUID.randomUUID().toString(), StructureType.ORC_WATCHTOWER, selectedEmpire, Vector3D(-26f, startY + 10f, 0.1f), 5f, 6f, 8.5f))
                } else {
                    structures.add(TerrainStructure(UUID.randomUUID().toString(), StructureType.SIEGE_FORTRESS, selectedEmpire, Vector3D(30f, startY + 15f, 0.1f), 8.5f, 10f, 9.5f))
                }
                hazards.add(EnvironmentHazard(UUID.randomUUID().toString(), HazardType.SMOG_FIREPIT, Vector3D(-10f, startY + 8f, 0.1f), radius = 4.0f, damage = 22f))
            }
            EmpireType.HUMAN -> {
                if (alternateChunk) {
                    structures.add(TerrainStructure(UUID.randomUUID().toString(), StructureType.MILITARY_HANGAR, selectedEmpire, Vector3D(-30f, startY + 6f, 0.1f), 7.5f, 11f, 5.5f))
                } else {
                    structures.add(TerrainStructure(UUID.randomUUID().toString(), StructureType.RADAR_DOME, selectedEmpire, Vector3D(28f, startY + 14f, 0.1f), 5.5f, 5.5f, 7.5f))
                }
                hazards.add(EnvironmentHazard(UUID.randomUUID().toString(), HazardType.EMP_GRID, Vector3D(16f, startY + 11f, 0.1f), radius = 4.2f, damage = 30f))
            }
        }
    }
}
