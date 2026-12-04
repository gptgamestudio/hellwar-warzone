package com.example

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.example.game.ads.AdConsentManager
import com.example.game.ads.AdMobManager
import com.example.game.engine.BossAttackMode
import com.example.game.engine.BossAttackPhase
import com.example.game.engine.BossEncounterState
import com.example.game.engine.GameEngine
import com.example.game.engine.GameMode
import com.example.game.engine.Renderer3D
import com.example.game.engine.RoadEmpireCompletionEvent
import com.example.game.engine.RoadEmpireSeed
import com.example.game.model.EmpireType
import com.example.game.model.PlayerProfile
import com.example.game.network.CampaignProgressionManager
import com.example.game.network.EndlessCheckpoint
import com.example.game.network.EndlessSurvivalRecord
import com.example.game.ui.MainMenuScreen
import com.example.ui.theme.MyApplicationTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w844dp-h390dp-land")
class RoadToMillionStage1ProgressionTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(CampaignProgressionManager.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
        AdConsentManager.resetForTest()
        AdMobManager.resetForTest()
    }

    @After
    fun tearDown() {
        AdConsentManager.resetForTest()
        AdMobManager.resetForTest()
    }

    private fun advanceRegularKillsTo(engine: GameEngine, targetKills: Int) {
        var guard = 0
        while (engine.endlessTotalRegularKills < targetKills && guard < 4000) {
            engine.player.invulnerableTimer = 1.0f
            if (engine.bossEncounterState == BossEncounterState.NORMAL_WAVE && engine.enemies.isNotEmpty()) {
                val needed = targetKills - engine.endlessTotalRegularKills
                engine.enemies.take(needed).forEach { it.health = 0f }
            }
            engine.update(0.15f)
            guard++
        }
        assertEquals(targetKills, engine.endlessTotalRegularKills)
    }

    private fun stepUntilBossActive(engine: GameEngine) {
        var guard = 0
        while (engine.bossEncounterState != BossEncounterState.BOSS_ACTIVE && guard < 100) {
            engine.player.invulnerableTimer = 1.0f
            engine.update(0.15f)
            guard++
        }
        assertEquals(BossEncounterState.BOSS_ACTIVE, engine.bossEncounterState)
        assertNotNull(engine.activeBoss)
    }

    private fun defeatBossAndResumeWaves(engine: GameEngine) {
        val boss = engine.activeBoss ?: error("Expected active boss")
        engine.applyDamageToBoss(
            damage = boss.maxHealth * 8f,
            hitPos = boss.pos.copy(),
            discreteHits = boss.maxBossHits + 50
        )
        assertEquals(BossEncounterState.BOSS_DEFEATED, engine.bossEncounterState)
        var guard = 0
        while (engine.bossEncounterState != BossEncounterState.NORMAL_WAVE && guard < 220) {
            engine.player.invulnerableTimer = 1.0f
            engine.update(0.15f)
            guard++
        }
        assertEquals(BossEncounterState.NORMAL_WAVE, engine.bossEncounterState)
    }

    private fun renderEngineFrame(engine: GameEngine, renderer: Renderer3D) {
        val bitmap = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap.asImageBitmap())
        CanvasDrawScope().draw(
            density = Density(1f),
            layoutDirection = LayoutDirection.Ltr,
            canvas = canvas,
            size = Size(640f, 360f)
        ) {
            renderer.render(this, engine, 640f, 360f)
        }
    }

    @Test
    fun stage1RoadToMillion_usesSharedExplorationWavesFormation_andContinuesPastMultipleBosses() {
        val engine = GameEngine(
            selectedEmpire = EmpireType.DRAGON,
            gameMode = GameMode.ENDLESS_SURVIVAL,
            isRoadToMillionMode = true
        )

        assertTrue("Play War Stage 1 must not spawn 50 Campaign barracks", engine.allBarracks.isEmpty())
        assertNull("Play War Stage 1 must not spawn Campaign HQ", engine.enemyHeadquarters)
        assertEquals(EmpireType.DRAGON, engine.selectedEmpire)
        assertEquals(BossEncounterState.INITIAL_EXPLORATION, engine.bossEncounterState)

        // Advance through 15s initial exploration
        repeat(150) {
            engine.player.invulnerableTimer = 1.0f
            engine.update(0.10f)
        }
        assertEquals(BossEncounterState.NORMAL_WAVE, engine.bossEncounterState)
        assertEquals("Wave 1 must spawn 5 enemies in 2-2-1 formation", 5, engine.enemies.size)
        val spawnedSlots = engine.enemies.map { it.formationSlot }.toSet()
        assertEquals(setOf(0, 1, 2, 3, 4), spawnedSlots)

        // Cycle 1: 100 kills -> 1 Big Boss -> defeat -> 20s exploration -> return to regular waves (does NOT end)
        advanceRegularKillsTo(engine, 100)
        assertEquals(BossEncounterState.BOSS_INTRO, engine.bossEncounterState)
        stepUntilBossActive(engine)
        defeatBossAndResumeWaves(engine)

        assertEquals(1, engine.endlessBossesDefeated)
        assertEquals(100, engine.endlessTotalRegularKills)
        assertFalse(engine.isVictory)
        assertFalse(engine.isGameOver)

        // Verify Cycle 2 resumes regular waves and triggers Boss #2 at 200 kills
        advanceRegularKillsTo(engine, 200)
        stepUntilBossActive(engine)
        defeatBossAndResumeWaves(engine)

        assertEquals(2, engine.endlessBossesDefeated)
        assertEquals(200, engine.endlessTotalRegularKills)
        assertEquals(EmpireType.DRAGON, engine.selectedEmpire)
        assertFalse(engine.isVictory)
        assertFalse(engine.isGameOver)
    }

    @Test
    fun roadToMillion_unlockRulesAndFourEmpireTransitionsReachOneMillion() {
        val prefs = context.getSharedPreferences(CampaignProgressionManager.PREFS_NAME, Context.MODE_PRIVATE)
        val manager = CampaignProgressionManager(prefs = prefs)

        // Initial state: Stage 1 DRAGON unlocked; ALIEN/ORC/HUMAN locked
        var record = manager.loadEndlessRecord("road_pilot")
        assertTrue(manager.isRoadToMillionEmpireUnlocked(EmpireType.DRAGON, record))
        assertFalse(manager.isRoadToMillionEmpireUnlocked(EmpireType.ALIEN, record))
        assertFalse(manager.isRoadToMillionEmpireUnlocked(EmpireType.ORC, record))
        assertFalse(manager.isRoadToMillionEmpireUnlocked(EmpireType.HUMAN, record))
        assertEquals(EmpireType.DRAGON, manager.getHighestUnlockedRoadToMillionEmpire(record))

        // Boss defeats alone or 249,999 regular kills do NOT unlock ALIEN
        record = manager.saveEmpireEndlessRecord(
            uid = "road_pilot",
            empire = EmpireType.DRAGON,
            highestWaveReached = 140,
            survivalScore = 5_000_000,
            completedWavesCount = 139,
            totalRegularKills = 249_998,
            cycleKills = 98,
            totalBossesDefeated = 2_500
        )
        assertFalse(manager.isRoadToMillionEmpireUnlocked(EmpireType.ALIEN, record))
        assertEquals(EmpireType.DRAGON, manager.getHighestUnlockedRoadToMillionEmpire(record))

        val completedEvents = mutableListOf<RoadEmpireCompletionEvent>()
        val engine = GameEngine(
            selectedEmpire = EmpireType.DRAGON,
            gameMode = GameMode.ENDLESS_SURVIVAL,
            isRoadToMillionMode = true,
            initialEndlessRegularKills = 249_998,
            initialEndlessCycleKills = 98,
            initialEndlessBossesDefeated = 2_499,
            onRoadEmpireCompleted = { event ->
                completedEvents.add(event)
                manager.clearEndlessCheckpoint("road_pilot", event.completedEmpire)
                manager.saveEmpireEndlessRecord(
                    uid = "road_pilot",
                    empire = event.completedEmpire,
                    highestWaveReached = event.highestWave,
                    survivalScore = event.bestScore,
                    completedWavesCount = event.wavesCompleted,
                    totalRegularKills = event.regularKills,
                    cycleKills = event.cycleKills,
                    totalBossesDefeated = event.bossesDefeated
                )
            },
            roadNextEmpireSeedProvider = { candidate ->
                val latest = manager.loadEndlessRecord("road_pilot")
                val prog = latest.progressFor(candidate)
                val other = EmpireType.entries
                    .filter { it != candidate }
                    .sumOf { latest.progressFor(it).cappedChallengeKills }
                RoadEmpireSeed(
                    regularKills = prog.regularKills,
                    cycleKills = prog.cycleKills,
                    bossesDefeated = prog.bossesDefeated,
                    otherEmpiresCappedKills = other
                )
            }
        )
        engine.restoreFromEndlessCheckpoint(
            EndlessCheckpoint(
                currentWave = 140,
                wavesCompleted = 139,
                activeEmpire = EmpireType.DRAGON,
                playerX = 0f,
                playerY = 120f,
                hearts = 5,
                hitsRemainingInHeart = 10,
                score = 5_000_000,
                kills = 249_998,
                confirmedCreditsEarned = 0,
                waveEnemiesDefeated = 0,
                waveTotalEnemies = 5,
                totalRegularKills = 249_998,
                cycleKills = 98,
                bossesDefeated = 2_499,
                bossEncounterState = BossEncounterState.NORMAL_WAVE.name
            )
        )

        // Reach 250,000 in DRAGON -> transitions seamlessly to ALIEN (Stage 2)
        var guard = 0
        while (engine.selectedEmpire == EmpireType.DRAGON && guard < 400) {
            engine.player.invulnerableTimer = 1.0f
            engine.enemies.take(2).forEach { it.health = 0f }
            engine.update(0.15f)
            guard++
        }
        assertEquals(EmpireType.ALIEN, engine.selectedEmpire)
        assertEquals(BossEncounterState.INITIAL_EXPLORATION, engine.bossEncounterState)
        assertEquals(0, engine.endlessTotalRegularKills)
        assertEquals(250_000, engine.hudState.value.endlessAggregateKills)
        assertEquals(2, engine.hudState.value.stageNumber)
        record = manager.loadEndlessRecord("road_pilot")
        assertTrue(manager.isRoadToMillionEmpireUnlocked(EmpireType.ALIEN, record))
        assertFalse(manager.isRoadToMillionEmpireUnlocked(EmpireType.ORC, record))

        // Fast-forward ALIEN to 249,998 and complete remaining 2 kills -> transitions to ORC (Stage 3)
        engine.restoreFromEndlessCheckpoint(
            EndlessCheckpoint(
                currentWave = 10,
                wavesCompleted = 9,
                activeEmpire = EmpireType.ALIEN,
                playerX = 0f,
                playerY = 200f,
                hearts = 5,
                hitsRemainingInHeart = 10,
                score = 6_000_000,
                kills = 249_998,
                confirmedCreditsEarned = 0,
                waveEnemiesDefeated = 0,
                waveTotalEnemies = 5,
                totalRegularKills = 249_998,
                cycleKills = 98,
                bossesDefeated = 2_499,
                bossEncounterState = BossEncounterState.NORMAL_WAVE.name
            )
        )
        guard = 0
        while (engine.selectedEmpire == EmpireType.ALIEN && guard < 400) {
            engine.player.invulnerableTimer = 1.0f
            engine.enemies.take(2).forEach { it.health = 0f }
            engine.update(0.15f)
            guard++
        }
        assertEquals(EmpireType.ORC, engine.selectedEmpire)
        assertEquals(500_000, engine.hudState.value.endlessAggregateKills)
        assertEquals(3, engine.hudState.value.stageNumber)
        record = manager.loadEndlessRecord("road_pilot")
        assertTrue(manager.isRoadToMillionEmpireUnlocked(EmpireType.ORC, record))
        assertFalse(manager.isRoadToMillionEmpireUnlocked(EmpireType.HUMAN, record))

        // Fast-forward ORC to 249,998 and complete remaining 2 kills -> transitions to HUMAN (Stage 4)
        engine.restoreFromEndlessCheckpoint(
            EndlessCheckpoint(
                currentWave = 10,
                wavesCompleted = 9,
                activeEmpire = EmpireType.ORC,
                playerX = 0f,
                playerY = 300f,
                hearts = 5,
                hitsRemainingInHeart = 10,
                score = 7_000_000,
                kills = 249_998,
                confirmedCreditsEarned = 0,
                waveEnemiesDefeated = 0,
                waveTotalEnemies = 5,
                totalRegularKills = 249_998,
                cycleKills = 98,
                bossesDefeated = 2_499,
                bossEncounterState = BossEncounterState.NORMAL_WAVE.name
            )
        )
        guard = 0
        while (engine.selectedEmpire == EmpireType.ORC && guard < 400) {
            engine.player.invulnerableTimer = 1.0f
            engine.enemies.take(2).forEach { it.health = 0f }
            engine.update(0.15f)
            guard++
        }
        assertEquals(EmpireType.HUMAN, engine.selectedEmpire)
        assertEquals(750_000, engine.hudState.value.endlessAggregateKills)
        assertEquals(4, engine.hudState.value.stageNumber)
        record = manager.loadEndlessRecord("road_pilot")
        assertTrue(manager.isRoadToMillionEmpireUnlocked(EmpireType.HUMAN, record))

        // Fast-forward HUMAN to 249,998 and complete remaining 2 kills -> reaches 1,000,000 total
        engine.restoreFromEndlessCheckpoint(
            EndlessCheckpoint(
                currentWave = 10,
                wavesCompleted = 9,
                activeEmpire = EmpireType.HUMAN,
                playerX = 0f,
                playerY = 400f,
                hearts = 5,
                hitsRemainingInHeart = 10,
                score = 8_000_000,
                kills = 249_998,
                confirmedCreditsEarned = 0,
                waveEnemiesDefeated = 0,
                waveTotalEnemies = 5,
                totalRegularKills = 249_998,
                cycleKills = 98,
                bossesDefeated = 2_499,
                bossEncounterState = BossEncounterState.NORMAL_WAVE.name
            )
        )
        advanceRegularKillsTo(engine, 250_000)
        assertEquals(1_000_000, engine.hudState.value.endlessAggregateKills)
        assertEquals(4, completedEvents.size)
        assertNull(completedEvents.last().nextEmpire)
        assertEquals(listOf(EmpireType.DRAGON, EmpireType.ALIEN, EmpireType.ORC, EmpireType.HUMAN), completedEvents.map { it.completedEmpire })

        val finalRecord = manager.loadEndlessRecord("road_pilot")
        assertEquals(1_000_000, finalRecord.cappedFourEmpireKills)
        assertEquals(4, finalRecord.conqueredEmpireCount)

        // Reaching 1,000,000 triggers the True Final Battle without prematurely marking Stage 1 victorious
        assertTrue("1,000,000 kills must trigger Stage 1 Final Battle", engine.isRoadToMillionFinalBattle)
        assertFalse("Stage 1 must not complete before defeating Final Battle Emperor", engine.isRoadToMillionCompleted)
        assertFalse("Stage 1 must not set isVictory before winning Final Battle", engine.isVictory)
        assertEquals(BossEncounterState.BOSS_INTRO, engine.bossEncounterState)

        stepUntilBossActive(engine)
        assertTrue(engine.activeBoss!!.name.contains("FINAL EMPEROR"))
        assertFalse(engine.isVictory)
        assertFalse(engine.hudState.value.isVictory)

        // Defeating the Final Battle Emperor officially completes Stage 1
        val finalBoss = engine.activeBoss!!
        engine.applyDamageToBoss(
            damage = finalBoss.maxHealth * 8f,
            hitPos = finalBoss.pos.copy(),
            discreteHits = finalBoss.maxBossHits + 50
        )
        assertTrue(engine.isRoadToMillionCompleted)
        assertFalse(engine.isRoadToMillionFinalBattle)
        assertTrue(engine.isVictory)
        assertTrue(engine.hudState.value.isVictory)
    }

    @Test
    fun roadToMillion_persistenceAcrossRestart_preservesUnlockedEmpireKillsAndBosses() {
        val prefs = context.getSharedPreferences(CampaignProgressionManager.PREFS_NAME, Context.MODE_PRIVATE)
        val writer = CampaignProgressionManager(prefs = prefs)
        writer.saveEmpireEndlessRecord(
            uid = "restart_pilot",
            empire = EmpireType.DRAGON,
            highestWaveReached = 140,
            survivalScore = 4_000_000,
            completedWavesCount = 139,
            totalRegularKills = 250_000,
            cycleKills = 0,
            totalBossesDefeated = 2_500
        )
        writer.saveEmpireEndlessRecord(
            uid = "restart_pilot",
            empire = EmpireType.ALIEN,
            highestWaveReached = 18,
            survivalScore = 320_000,
            completedWavesCount = 17,
            totalRegularKills = 12_345,
            cycleKills = 45,
            totalBossesDefeated = 123
        )
        writer.saveEndlessCheckpoint(
            "restart_pilot",
            EndlessCheckpoint(
                currentWave = 18,
                wavesCompleted = 17,
                activeEmpire = EmpireType.ALIEN,
                playerX = -6f,
                playerY = 510f,
                hearts = 4,
                hitsRemainingInHeart = 8,
                score = 320_000,
                kills = 12_345,
                confirmedCreditsEarned = 0,
                waveEnemiesDefeated = 2,
                waveTotalEnemies = 10,
                totalRegularKills = 12_345,
                cycleKills = 45,
                bossesDefeated = 123,
                bossEncounterState = BossEncounterState.NORMAL_WAVE.name
            )
        )

        // Simulate cold restart with fresh manager instance
        val reader = CampaignProgressionManager(prefs = prefs)
        val loadedRecord = reader.loadEndlessRecord("restart_pilot")
        val unlockedEmpire = reader.getHighestUnlockedRoadToMillionEmpire(loadedRecord)
        assertEquals(EmpireType.ALIEN, unlockedEmpire)

        val cp = reader.loadEndlessCheckpoint("restart_pilot", unlockedEmpire)
        assertNotNull(cp)

        val otherCapped = EmpireType.entries
            .filter { it != unlockedEmpire }
            .sumOf { loadedRecord.progressFor(it).cappedChallengeKills }
        val engine = GameEngine(
            selectedEmpire = unlockedEmpire,
            gameMode = GameMode.ENDLESS_SURVIVAL,
            isRoadToMillionMode = true,
            otherEmpiresCappedKills = otherCapped
        )
        engine.restoreFromEndlessCheckpoint(cp!!)
        assertEquals(EmpireType.ALIEN, engine.selectedEmpire)
        assertEquals(12_345, engine.endlessTotalRegularKills)
        assertEquals(45, engine.endlessCycleKills)
        assertEquals(123, engine.endlessBossesDefeated)
        assertEquals(262_345, engine.hudState.value.endlessAggregateKills)
    }

    @Test
    fun bigBoss_sweepsHorizontallyEndToEnd_andDoesNotCoverPlayerHelicopter() {
        val engine = GameEngine(
            selectedEmpire = EmpireType.DRAGON,
            gameMode = GameMode.ENDLESS_SURVIVAL,
            isRoadToMillionMode = true
        )
        advanceRegularKillsTo(engine, 100)
        stepUntilBossActive(engine)
        val boss = engine.activeBoss!!

        var minXSeen = Float.MAX_VALUE
        var maxXSeen = -Float.MAX_VALUE
        var sawPositiveDir = false
        var sawNegativeDir = false

        repeat(160) {
            engine.player.invulnerableTimer = 1.0f
            // Hold player steady at center; boss must still sweep wide left-to-right and stay well ahead of player
            engine.player.pos.x = 0f
            engine.update(0.05f)
            assertTrue(
                "Boss (y=${boss.pos.y}) must remain well ahead of player (y=${engine.player.pos.y}) and never cover helicopter",
                boss.pos.y >= engine.player.pos.y + 19.5f
            )
            if (boss.attackPhase == BossAttackPhase.PATROL) {
                minXSeen = minOf(minXSeen, boss.pos.x)
                maxXSeen = maxOf(maxXSeen, boss.pos.x)
                if (boss.patrolDirection > 0f) sawPositiveDir = true
                if (boss.patrolDirection < 0f) sawNegativeDir = true
            }
        }

        assertTrue("Boss should sweep right past +25f (maxX=$maxXSeen)", maxXSeen > 25f)
        assertTrue("Boss should sweep left past -25f (minX=$minXSeen)", minXSeen < -25f)
        assertTrue("Boss must travel both right and left", sawPositiveDir && sawNegativeDir)
    }

    @Test
    fun bigBoss_laserAndBombHaveDistinctPreparationAndReleasePhases_resumePatrol_andRenderCleanly() {
        val engine = GameEngine(
            selectedEmpire = EmpireType.ALIEN,
            gameMode = GameMode.ENDLESS_SURVIVAL,
            isRoadToMillionMode = true
        )
        val renderer = Renderer3D(spriteAtlas = null)

        advanceRegularKillsTo(engine, 100)
        stepUntilBossActive(engine)
        val boss = engine.activeBoss!!

        // Step until LASER_BEAM PREPARATION starts (attackState == 1)
        var guard = 0
        while (boss.currentAttackMode != BossAttackMode.LASER_BEAM && guard < 200) {
            engine.player.invulnerableTimer = 1.0f
            engine.update(0.05f)
            guard++
        }
        assertEquals(BossAttackMode.LASER_BEAM, boss.currentAttackMode)
        assertEquals(BossAttackPhase.PREPARING, boss.attackPhase)
        val lockedX = boss.laserTargetX
        renderEngineFrame(engine, renderer)

        // During preparation phase, player standing in beam lane must NOT take beam damage yet
        engine.player.pos.x = lockedX
        engine.player.shield = 0f
        engine.player.armor = 0f
        engine.player.invulnerableTimer = 0f
        val hitsBeforeRelease = engine.player.hearts * engine.player.hitsPerHeart + engine.player.hitsRemainingInHeart
        repeat(10) { // 0.5s < 0.95s prep
            engine.update(0.05f)
        }
        assertEquals(BossAttackPhase.PREPARING, boss.attackPhase)
        val hitsStillPrep = engine.player.hearts * engine.player.hitsPerHeart + engine.player.hitsRemainingInHeart
        assertEquals("Laser must telegraph during PREPARING without premature damage", hitsBeforeRelease, hitsStillPrep)

        // Advance into RELEASING phase and verify beam renders and damages player inside beam lane
        repeat(12) { // passes 0.95s -> enters RELEASING
            engine.update(0.05f)
        }
        assertEquals(BossAttackMode.LASER_BEAM, boss.currentAttackMode)
        assertEquals(BossAttackPhase.RELEASING, boss.attackPhase)
        renderEngineFrame(engine, renderer)
        val hitsAfterLaserRelease = engine.player.hearts * engine.player.hitsPerHeart + engine.player.hitsRemainingInHeart
        assertTrue("Releasing laser must damage unshielded player inside beam lane", hitsAfterLaserRelease < hitsBeforeRelease)

        // Move player clear and finish laser release -> must resume PATROL movement
        engine.player.invulnerableTimer = 1.0f
        engine.player.pos.x = lockedX + 20f
        var postGuard = 0
        while (boss.attackPhase != BossAttackPhase.PATROL && postGuard < 60) {
            engine.update(0.05f)
            postGuard++
        }
        assertEquals(BossAttackPhase.PATROL, boss.attackPhase)
        val patrolXStart = boss.pos.x
        repeat(5) { engine.update(0.05f) }
        assertTrue("Boss must resume horizontal patrol after laser attack", kotlin.math.abs(boss.pos.x - patrolXStart) > 1.0f)

        // Now step until BOMB_SALVO PREPARATION starts (attackState == 3)
        guard = 0
        while (boss.currentAttackMode != BossAttackMode.BOMB_SALVO && guard < 250) {
            engine.player.invulnerableTimer = 1.0f
            engine.update(0.05f)
            guard++
        }
        assertEquals(BossAttackMode.BOMB_SALVO, boss.currentAttackMode)
        assertEquals(BossAttackPhase.PREPARING, boss.attackPhase)
        assertTrue("No bombs dropped during PREPARING phase", engine.bossBombs.isEmpty())
        renderEngineFrame(engine, renderer)

        // Advance past 0.85s -> enters RELEASING and releases bomb salvo
        repeat(18) {
            engine.player.invulnerableTimer = 1.0f
            engine.update(0.05f)
        }
        assertEquals(BossAttackMode.BOMB_SALVO, boss.currentAttackMode)
        assertEquals(BossAttackPhase.RELEASING, boss.attackPhase)
        assertTrue("Bomb salvo must spawn 3..5 bombs", engine.bossBombs.size in 3..5)
        renderEngineFrame(engine, renderer)

        // Step until bombs detonate cleanly and boss resumes PATROL
        var bombGuard = 0
        while ((engine.bossBombs.isNotEmpty() || boss.attackPhase != BossAttackPhase.PATROL) && bombGuard < 80) {
            engine.player.invulnerableTimer = 1.0f
            engine.update(0.05f)
            bombGuard++
        }
        assertTrue("All boss bombs should detonate cleanly", engine.bossBombs.isEmpty())
        assertEquals("Boss must resume PATROL after bomb salvo", BossAttackPhase.PATROL, boss.attackPhase)
    }

    @Test
    fun mainMenuScreen_playWarDisplaysStage1AndRoadToMillionSubtitle_andTriggersPlayWar() {
        var playWarClicked = false
        composeRule.setContent {
            MyApplicationTheme {
                MainMenuScreen(
                    profile = PlayerProfile(callsign = "VIPER-1"),
                    onPlayWar = { playWarClicked = true },
                    onEmpireCampaign = {},
                    onEndlessBattle = {},
                    onGarage = {},
                    onWeaponsUpgrades = {},
                    onWarCommand = {},
                    onLeaderboard = {},
                    onSettings = {},
                    highestUnlockedEmpire = EmpireType.DRAGON,
                    highestStageNumber = 1,
                    endlessRecord = EndlessSurvivalRecord()
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("PLAY WAR — STAGE 1").assertIsDisplayed()
        composeRule.onNodeWithText("ROAD TO 1,000,000 • DRAGON EMPIRE").assertIsDisplayed()
        composeRule.onNodeWithTag("menu_play_war").performScrollTo().performClick()
        assertTrue(playWarClicked)
    }

    @Test
    fun enemiesAndBigBossesAcrossAllEmpires_launchHomingBombs_thatTrackAndRenderDistinctly() {
        val renderer = Renderer3D(spriteAtlas = null)
        for (empire in EmpireType.entries) {
            val engine = GameEngine(
                selectedEmpire = empire,
                gameMode = GameMode.ENDLESS_SURVIVAL,
                isRoadToMillionMode = true
            )
            engine.player.isAutoFiring = false

            // Advance past 15s initial exploration so Wave 1 regular enemy aircraft spawn
            repeat(155) {
                engine.player.invulnerableTimer = 1.0f
                engine.update(0.10f)
            }
            assertEquals(BossEncounterState.NORMAL_WAVE, engine.bossEncounterState)
            assertTrue(engine.enemies.isNotEmpty())

            // Step combat until regular enemy aircraft launch homing bomb(s)
            var enemyBombGuard = 0
            while (engine.bossBombs.none { !it.isBossBomb } && enemyBombGuard < 160) {
                engine.player.invulnerableTimer = 1.0f
                engine.update(0.05f)
                enemyBombGuard++
            }
            assertTrue("${empire.name} regular enemy aircraft must launch homing bombs", engine.bossBombs.any { !it.isBossBomb })

            val enemyBomb = engine.bossBombs.first { !it.isBossBomb }
            // Displace player to the opposite side of the bomb's initial X heading so it must steer toward player.pos.x
            val targetSign = if (enemyBomb.velocity.x >= 0f) -1f else 1f
            engine.player.pos.x = enemyBomb.pos.x + targetSign * 18f
            val vxBefore = enemyBomb.velocity.x
            repeat(6) {
                engine.player.invulnerableTimer = 1.0f
                engine.update(0.05f)
            }
            if (engine.bossBombs.contains(enemyBomb)) {
                val steeredTowardPlayer = if (targetSign > 0f) {
                    enemyBomb.velocity.x > vxBefore
                } else {
                    enemyBomb.velocity.x < vxBefore
                }
                assertTrue(
                    "Enemy homing bomb must steer toward displaced player (targetSign=$targetSign, before=$vxBefore, after=${enemyBomb.velocity.x})",
                    steeredTowardPlayer
                )
            }
            renderEngineFrame(engine, renderer)

            // Clear active bombs and advance regular kills cleanly to spawn Big Boss
            engine.bossBombs.clear()
            advanceRegularKillsTo(engine, 100)
            stepUntilBossActive(engine)
            val boss = engine.activeBoss!!
            var guard = 0
            while ((boss.currentAttackMode != BossAttackMode.BOMB_SALVO || engine.bossBombs.isEmpty()) && guard < 260) {
                engine.player.invulnerableTimer = 1.0f
                engine.update(0.05f)
                guard++
            }
            assertTrue("${empire.name} Big Boss must launch homing bombs", engine.bossBombs.any { it.isBossBomb })
            renderEngineFrame(engine, renderer)
        }
    }

    @Test
    fun playerProjectilesInterceptHomingBombsIn3D_withoutAutoClearingOffPathBombs() {
        val engine = GameEngine(
            selectedEmpire = EmpireType.ORC,
            gameMode = GameMode.ENDLESS_SURVIVAL,
            isRoadToMillionMode = true
        )
        engine.player.isAutoFiring = false
        // Advance past 15s initial exploration so peacefulPhase is false
        repeat(155) {
            engine.player.invulnerableTimer = 1.0f
            engine.update(0.10f)
        }
        engine.enemies.clear()
        engine.bullets.clear()
        engine.rockets.clear()
        engine.bossBombs.clear()
        engine.particles.clear()

        // 1. Place an on-path Big Boss homing bomb directly in front of a fired player MRL rocket,
        //    plus a second off-path enemy homing bomb far to the right.
        val onPathBossBomb = com.example.game.engine.BossBomb(
            id = "on_path_boss_bomb",
            pos = com.example.game.engine.Vector3D(0f, engine.player.pos.y + 8f, engine.player.pos.z),
            targetPos = engine.player.pos.copy(),
            velocity = com.example.game.engine.Vector3D(0f, -12f, 0f),
            blastRadius = 5.0f,
            damage = 24f,
            fuseTimer = 2.0f,
            maxFuseTimer = 2.0f,
            empire = EmpireType.ORC,
            isBossBomb = true,
            speed = 12f,
            isHomingActive = false
        )
        val offPathEnemyBomb = com.example.game.engine.BossBomb(
            id = "off_path_enemy_bomb",
            pos = com.example.game.engine.Vector3D(28f, engine.player.pos.y + 18f, engine.player.pos.z),
            targetPos = com.example.game.engine.Vector3D(28f, engine.player.pos.y, engine.player.pos.z),
            velocity = com.example.game.engine.Vector3D(0f, -10f, 0f),
            blastRadius = 3.2f,
            damage = 18f,
            fuseTimer = 2.5f,
            maxFuseTimer = 2.5f,
            empire = EmpireType.ORC,
            isBossBomb = false,
            speed = 10f,
            isHomingActive = false
        )
        engine.bossBombs.add(onPathBossBomb)
        engine.bossBombs.add(offPathEnemyBomb)

        engine.rockets.add(
            com.example.game.engine.RocketCluster(
                id = "intercept_rocket",
                pos = com.example.game.engine.Vector3D(0f, engine.player.pos.y + 4.5f, engine.player.pos.z),
                velocity = com.example.game.engine.Vector3D(0f, 40f, 0f),
                damage = 65f,
                isEnemy = false
            )
        )
        engine.update(0.05f)

        assertTrue("On-path bomb must be intercepted and removed", engine.bossBombs.none { it.id == "on_path_boss_bomb" })
        assertTrue("Intersecting rocket must also be destroyed on interception", engine.rockets.none { it.id == "intercept_rocket" })
        assertTrue("Off-path bomb must NOT be auto-cleared", engine.bossBombs.any { it.id == "off_path_enemy_bomb" })
        assertTrue("Interception must spawn explosion particles", engine.particles.isNotEmpty())

        // 2. Player autocannon bullet intercepts the remaining off-path bomb when aligned with it
        engine.particles.clear()
        engine.bullets.add(
            com.example.game.engine.TracerBullet(
                pos = com.example.game.engine.Vector3D(28f, engine.player.pos.y + 14.5f, engine.player.pos.z),
                velocity = com.example.game.engine.Vector3D(0f, 75f, 0f),
                damage = 25f,
                isPlayer = true,
                life = 1.5f
            )
        )
        engine.update(0.05f)
        assertTrue("Aligned player bullet must intercept bomb", engine.bossBombs.none { it.id == "off_path_enemy_bomb" })
        assertEquals(0, engine.bullets.count { it.isPlayer })
        assertTrue(engine.particles.isNotEmpty())
    }
}
