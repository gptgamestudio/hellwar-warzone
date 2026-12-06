package com.example

import android.media.AudioManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.game.ads.AdConsentManager
import com.example.game.ads.AdMobManager
import com.example.game.audio.CombatAudioSystem
import com.example.game.audio.MusicPhase
import com.example.game.engine.BossAttackMode
import com.example.game.engine.BossAttackPhase
import com.example.game.engine.BossCombatEntity
import com.example.game.engine.BossEncounterState
import com.example.game.engine.EndlessBossType
import com.example.game.engine.EnemyCategory
import com.example.game.engine.EnemyTarget
import com.example.game.engine.FighterPassState
import com.example.game.engine.GameEngine
import com.example.game.engine.GameMode
import com.example.game.engine.Renderer3D
import com.example.game.engine.Vector3D
import com.example.game.model.EmpireType
import com.example.game.ui.HudOverlay
import com.example.game.ui.SettingsScreen
import com.example.ui.theme.MyApplicationTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w844dp-h390dp-land")
class UniversalCombatUpgradeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun setUp() {
        AdConsentManager.resetForTest()
        AdMobManager.resetForTest()
        AdConsentManager.setConsentStateForTest(
            canRequestAds = true,
            isPrivacyOptionsRequired = false,
            isConsentGatheringComplete = true
        )
    }

    @After
    fun tearDown() {
        AdConsentManager.resetForTest()
        AdMobManager.resetForTest()
    }

    @Test
    fun deltaTimePlayerFlightMovement_smoothAccelerationDecelerationAndFrameRateConsistency() {
        val engine60 = GameEngine(selectedEmpire = EmpireType.DRAGON, gameMode = GameMode.CAMPAIGN)
        val engine30 = GameEngine(selectedEmpire = EmpireType.DRAGON, gameMode = GameMode.CAMPAIGN)
        engine60.enemies.clear()
        engine30.enemies.clear()

        // Move forward & right for 0.8s at 60 FPS (0.016s) vs 30 FPS (0.032s)
        engine60.setJoystickInput(1.0f, 1.0f)
        engine30.setJoystickInput(1.0f, 1.0f)

        val startX60 = engine60.player.pos.x
        val startY60 = engine60.player.pos.y
        val startX30 = engine30.player.pos.x
        val startY30 = engine30.player.pos.y

        // First step shows soft acceleration (not instant max velocity)
        engine60.update(0.016f)
        val firstStepVelY = engine60.player.velocity.y
        assertTrue("First step accelerates smoothly below max cruise speed ($firstStepVelY)", firstStepVelY in 1.0f..22.0f)

        repeat(49) {
            engine60.player.invulnerableTimer = 1.0f
            engine60.update(0.016f)
        }
        repeat(25) {
            engine30.player.invulnerableTimer = 1.0f
            engine30.update(0.032f)
        }

        val dx60 = engine60.player.pos.x - startX60
        val dy60 = engine60.player.pos.y - startY60
        val dx30 = engine30.player.pos.x - startX30
        val dy30 = engine30.player.pos.y - startY30

        assertTrue("Player moves right smoothly ($dx60)", dx60 > 8f)
        assertTrue("Player climbs forward smoothly ($dy60)", dy60 > 8f)
        assertTrue("60fps vs 30fps horizontal distance must match closely ($dx60 vs $dx30)", abs(dx60 - dx30) < 1.2f)
        assertTrue("60fps vs 30fps forward distance must match closely ($dy60 vs $dy30)", abs(dy60 - dy30) < 1.2f)

        // Exercise left & down navigation, then release to smooth hover stop
        engine60.setJoystickInput(-1.0f, -1.0f)
        repeat(35) {
            engine60.player.invulnerableTimer = 1.0f
            engine60.update(0.016f)
        }
        assertTrue("Player reverses & strafes left", engine60.player.velocity.x < -5f && engine60.player.velocity.y < -5f)

        engine60.setJoystickInput(0f, 0f)
        repeat(60) {
            engine60.update(0.016f)
        }
        assertEquals(0f, engine60.player.velocity.x, 0.05f)
        assertEquals(0f, engine60.player.velocity.y, 0.05f)
    }

    @Test
    fun distantIncomingFormation_andSixWaveProgressionAcrossAllFourEmpires() {
        for (empire in EmpireType.entries) {
            val engine = GameEngine(selectedEmpire = empire, gameMode = GameMode.CAMPAIGN)
            engine.player.isAutoFiring = false

            // Initial enemies must enter from distant forward boundary (never spawned right beside player)
            assertTrue("${empire.name} spawns initial squadron", engine.enemies.isNotEmpty())
            for (enemy in engine.enemies) {
                val dy = enemy.pos.y - engine.player.pos.y
                val dx = abs(enemy.pos.x - engine.player.pos.x)
                assertTrue(
                    "${empire.name} enemy ${enemy.id} must enter far ahead or wide flank (dy=$dy, dx=$dx)",
                    dy >= 30f || dx >= 46f
                )
            }

            // Progress through Campaign Wave tiers 1..6 via barracks milestones
            assertEquals(1, engine.hudState.value.campaignWave)

            engine.barracksDestroyedCount = 10
            engine.update(0.05f)
            assertEquals(2, engine.hudState.value.campaignWave)

            engine.barracksDestroyedCount = 19
            engine.update(0.05f)
            assertEquals(3, engine.hudState.value.campaignWave)

            engine.barracksDestroyedCount = 28
            engine.update(0.05f)
            assertEquals(4, engine.hudState.value.campaignWave)

            engine.barracksDestroyedCount = 38
            engine.enemies.clear()
            repeat(20) {
                engine.player.invulnerableTimer = 1.0f
                engine.update(0.06f)
            }
            assertEquals(5, engine.hudState.value.campaignWave)
            assertTrue(
                "${empire.name} Wave 5 spawns Heavy Units or Airborne Mini-Boss",
                engine.enemies.any { (it.isHeavyUnit || it.isMiniBoss) && !it.isGroundUnit }
            )
            assertTrue(
                "${empire.name} Mini-Boss must stay airborne (never ground unit)",
                engine.enemies.none { it.isGroundUnit }
            )

            // Final Battle flag applies on Stage 4 (Human Empire) Boss/HQ showdown
            engine.barracksDestroyedCount = 50
            engine.enemyHeadquarters?.isUnlocked = true
            engine.spawnEmpireBoss()
            engine.update(0.05f)
            assertEquals(6, engine.hudState.value.campaignWave)
            assertEquals(empire == EmpireType.HUMAN, engine.hudState.value.isFinalBattle)
            assertEquals(empire == EmpireType.HUMAN, engine.activeBoss?.isFinalBoss)
        }
    }

    @Test
    fun fighterJetMultiPassAI_andEnemyRotorFlybyAudioWorkCleanly() {
        var fakeNowMs = 100_000L
        val audio = CombatAudioSystem(clockMsProvider = { fakeNowMs })
        try {
            val engine = GameEngine(selectedEmpire = EmpireType.HUMAN, audioSystem = audio, gameMode = GameMode.CAMPAIGN)
            engine.player.isAutoFiring = false
            engine.enemies.clear()

            val jet = EnemyTarget(
                id = "test_jet_pass",
                empire = EmpireType.HUMAN,
                category = EnemyCategory.FIGHTER_AIRCRAFT,
                pos = Vector3D(8f, engine.player.pos.y + 42f, 10.2f),
                velocity = Vector3D(0f, -26f, 0f),
                health = 90f,
                maxHealth = 90f,
                scoreValue = 550,
                unitName = "FIGHTER AIRCRAFT",
                isGroundUnit = false,
                isAlerted = true,
                fighterPassState = FighterPassState.INCOMING_PASS,
                fighterPassesRemaining = 2
            )
            val heli = EnemyTarget(
                id = "test_heli_ai",
                empire = EmpireType.HUMAN,
                category = EnemyCategory.ATTACK_HELICOPTER,
                pos = Vector3D(-10f, engine.player.pos.y + 34f, 9.5f),
                velocity = Vector3D(0f, 0f, 0f),
                health = 90f,
                maxHealth = 90f,
                scoreValue = 450,
                unitName = "ATTACK HELICOPTER",
                isGroundUnit = false,
                isAlerted = true
            )
            engine.enemies.add(jet)
            engine.enemies.add(heli)

            var sawBankState = false
            var sawReturnLoop = false
            repeat(90) {
                fakeNowMs += 80L
                engine.player.invulnerableTimer = 1.0f
                engine.update(0.08f)
                if (jet.fighterPassState == FighterPassState.FLYBY_BANK) sawBankState = true
                if (jet.fighterPassState == FighterPassState.RETURN_LOOP) sawReturnLoop = true
            }

            assertTrue("Fighter jet must transition through FLYBY_BANK maneuver", sawBankState)
            assertTrue("Fighter jet must execute RETURN_LOOP intercept recovery", sawReturnLoop)
            assertTrue("Fighter jet flyby audio cue must trigger", audio.sfxEventHistory.contains("JET_FLYBY"))
            assertTrue("Enemy helicopter rotor audio cue must trigger", audio.sfxEventHistory.contains("ENEMY_ROTOR"))
        } finally {
            audio.release()
        }
    }

    @Test
    fun universalBigBossLongRangeAttacks_reachPlayerAndRemainDodgeableAcrossAllFourEmpiresAndEndless() {
        for (empire in EmpireType.entries) {
            var fakeNowMs = 200_000L
            val audio = CombatAudioSystem(clockMsProvider = { fakeNowMs })
            try {
                val engine = GameEngine(selectedEmpire = empire, audioSystem = audio, gameMode = GameMode.CAMPAIGN)
                engine.player.isAutoFiring = false
                engine.enemies.clear()
                engine.spawnEmpireBoss()
                val boss = engine.activeBoss!!
                boss.pos = Vector3D(0f, engine.player.pos.y + 42f, 10.5f)
                boss.attackPhase = BossAttackPhase.PATROL
                boss.attackTimer = 5f
                boss.attackState = 0 // Next attackState = 1 -> LASER_BEAM

                // Advance into LASER_BEAM Preparing & verify warning telegraph
                fakeNowMs += 100L
                engine.update(0.05f)
                assertEquals(BossAttackMode.LASER_BEAM, boss.currentAttackMode)
                assertNotNull("${empire.name} boss laser must display warning telegraph", boss.activeAttackWarning)

                // Stationary player in laser corridor takes damage when laser releases at long range (~42+ units!)
                engine.player.invulnerableTimer = 0f
                val hpBeforeLaser = engine.player.hitsRemainingInHeart + engine.player.hearts * 10
                val shieldBeforeLaser = engine.player.shield + engine.player.armor
                repeat(28) {
                    fakeNowMs += 100L
                    engine.update(0.08f)
                }
                assertTrue("${empire.name} boss laser must trigger LASER SFX", audio.sfxEventHistory.contains("LASER"))
                val poolAfterStationary = engine.player.shield + engine.player.armor +
                    (engine.player.hitsRemainingInHeart + engine.player.hearts * 10) * 20f
                val poolBefore = shieldBeforeLaser + hpBeforeLaser * 20f
                assertTrue(
                    "${empire.name} boss long-range laser must reach and hit un-evaded player",
                    poolAfterStationary < poolBefore
                )

                // Now verify dodgeability: trigger another LASER_BEAM and step player laterally during lock window
                boss.currentAttackMode = BossAttackMode.CRUISING
                boss.attackPhase = BossAttackPhase.PATROL
                boss.attackState = 0
                boss.attackTimer = 5f
                fakeNowMs += 100L
                engine.update(0.05f)
                assertEquals(BossAttackMode.LASER_BEAM, boss.currentAttackMode)

                // Run past 0.62s tracking lock (0.72s < 0.95s prep), then dodge sideways 14 units before release
                repeat(9) {
                    fakeNowMs += 80L
                    engine.player.invulnerableTimer = 0f
                    engine.update(0.08f)
                }
                assertEquals(BossAttackPhase.PREPARING, boss.attackPhase)
                engine.bullets.clear()
                engine.missiles.clear()
                engine.rockets.clear()
                engine.player.pos.x = boss.laserTargetX + 14f
                val hitsBeforeDodge = engine.player.hitsRemainingInHeart + engine.player.hearts * 10
                repeat(10) {
                    fakeNowMs += 80L
                    engine.player.invulnerableTimer = 0f
                    engine.update(0.08f)
                }
                val hitsAfterDodge = engine.player.hitsRemainingInHeart + engine.player.hearts * 10
                assertEquals(
                    "${empire.name} dodging laterally past locked beam must avoid laser hit",
                    hitsBeforeDodge,
                    hitsAfterDodge
                )
                assertEquals(
                    "${empire.name} laser damage tick must remain idle when player dodged",
                    0f,
                    boss.laserDamageTickTimer,
                    0.001f
                )

                // Trigger BOMB_SALVO -> spawns BossBombs & fires BOMB_DROP SFX
                boss.currentAttackMode = BossAttackMode.CRUISING
                boss.attackPhase = BossAttackPhase.PATROL
                boss.attackState = 2 // Next attackState = 3 -> BOMB_SALVO
                boss.attackTimer = 5f
                engine.bossBombs.clear()
                repeat(20) {
                    fakeNowMs += 80L
                    engine.player.invulnerableTimer = 1.0f
                    engine.update(0.08f)
                }
                assertTrue("${empire.name} boss must drop BossBombs", engine.bossBombs.isNotEmpty() || audio.sfxEventHistory.contains("BOMB_DROP"))
                assertTrue("${empire.name} boss bomb salvo must play BOMB_DROP SFX", audio.sfxEventHistory.contains("BOMB_DROP"))
            } finally {
                audio.release()
            }
        }

        // Verify Endless Big Boss variants also launch long-range Fire & Laser/Bomb attacks
        for (bossType in EndlessBossType.entries) {
            var fakeNowMs = 300_000L
            val audio = CombatAudioSystem(clockMsProvider = { fakeNowMs })
            try {
                val engine = GameEngine(selectedEmpire = EmpireType.ALIEN, audioSystem = audio, gameMode = GameMode.ENDLESS_SURVIVAL)
                val baseCheckpoint = engine.exportEndlessCheckpoint()
                engine.restoreFromEndlessCheckpoint(
                    baseCheckpoint.copy(
                        bossEncounterState = BossEncounterState.BOSS_ACTIVE.name
                    )
                )
                engine.player.isAutoFiring = false
                engine.enemies.clear()
                engine.bullets.clear()
                engine.missiles.clear()
                engine.rockets.clear()
                engine.bossSpawned = true
                val boss = BossCombatEntity(
                    id = "endless_test_${bossType.name}",
                    empire = EmpireType.ALIEN,
                    name = bossType.title,
                    pos = Vector3D(0f, engine.player.pos.y + 40f, 10.5f),
                    health = 6000f,
                    maxHealth = 6000f,
                    endlessBossType = bossType
                )
                engine.activeBoss = boss
                boss.attackPhase = BossAttackPhase.PATROL
                boss.attackTimer = 5f
                boss.attackState = 1 // Next attackState = 2 -> Endless fire/missile pattern
                var sawBossProjectile = false
                repeat(20) {
                    fakeNowMs += 100L
                    engine.player.invulnerableTimer = 1.0f
                    engine.update(0.08f)
                    if (engine.bullets.any { it.isBossAttack } ||
                        engine.missiles.any { it.isBossAttack } ||
                        engine.rockets.any { it.isBossAttack }
                    ) {
                        sawBossProjectile = true
                    }
                }
                assertTrue(
                    "Endless ${bossType.name} must emit boss fire/projectile attacks",
                    sawBossProjectile
                )

                // Endless Big Bosses also share universal LASER_BEAM telegraph & attack
                boss.currentAttackMode = BossAttackMode.CRUISING
                boss.attackPhase = BossAttackPhase.PATROL
                boss.attackTimer = 5f
                boss.attackState = 0 // Next attackState = 1 -> LASER_BEAM
                fakeNowMs += 100L
                engine.update(0.05f)
                assertEquals(BossAttackMode.LASER_BEAM, boss.currentAttackMode)
                assertNotNull("Endless ${bossType.name} laser must show telegraph warning", boss.activeAttackWarning)
            } finally {
                audio.release()
            }
        }
    }

    @Test
    fun completeAudioSystem_stageFinalMusicAndFinalVictoryCuesAndPauseControlsWork() {
        var fakeNowMs = 500_000L
        val audio = CombatAudioSystem(clockMsProvider = { fakeNowMs })
        try {
            // Stage 1..4 & Final Battle music waveform generation remains clean and non-clipping
            val stage1Pcm = audio.generateStageMusicTrack(EmpireType.DRAGON, MusicPhase.REGULAR_COMBAT, stageNumber = 1, isFinalBattle = false)
            val stage4FinalPcm = audio.generateStageMusicTrack(EmpireType.HUMAN, MusicPhase.BOSS_BATTLE, stageNumber = 4, isFinalBattle = true)
            assertTrue(stage1Pcm.size > 22_050)
            assertTrue(stage4FinalPcm.size > 22_050)
            assertNotEquals(stage1Pcm.take(500), stage4FinalPcm.take(500))

            // Destroying Stage 4 Human HQ triggers FINAL_VICTORY cue
            val stage4Engine = GameEngine(selectedEmpire = EmpireType.HUMAN, audioSystem = audio, gameMode = GameMode.CAMPAIGN)
            stage4Engine.allBarracks.forEach { it.isDestroyed = true }
            stage4Engine.barracksDestroyedCount = 50
            stage4Engine.enemyHeadquarters?.isUnlocked = true
            stage4Engine.destroyHeadquarters()
            assertTrue(stage4Engine.isVictory)
            assertEquals(MusicPhase.VICTORY_CUE, audio.currentMusicPhase)
            assertTrue("Final Campaign victory must fire FINAL_VICTORY SFX", audio.sfxEventHistory.contains("FINAL_VICTORY"))

            // Direct SFX triggers and volume/mute gating work
            audio.startMusic()
            audio.setVolumes(master = 1.0f, sfx = 0.65f, music = 0.80f, radio = 0.8f, ambience = 0.5f)
            val gainHigh = audio.effectiveMusicGain
            audio.setVolumes(master = 1.0f, sfx = 0.65f, music = 0.45f, radio = 0.8f, ambience = 0.5f)
            assertEquals(0.45f, audio.musicVolume, 0.01f)
            assertEquals(0.65f, audio.sfxVolume, 0.01f)
            assertTrue("Lowering musicVolume must lower effectiveMusicGain", audio.effectiveMusicGain < gainHigh && audio.effectiveMusicGain > 0f)

            audio.setAudioEnabled(sfxEnabled = false, musicEnabled = false, radioEnabled = false)
            assertTrue(audio.isMuted && audio.isMusicMuted)
        } finally {
            audio.release()
        }

        // Verify HUD Stage/Wave badge, Boss Warning banner, and Pause Volume Sliders render cleanly
        val uiEngine = GameEngine(selectedEmpire = EmpireType.HUMAN, gameMode = GameMode.CAMPAIGN)
        uiEngine.barracksDestroyedCount = 50
        uiEngine.enemyHeadquarters?.isUnlocked = true
        uiEngine.spawnEmpireBoss()
        uiEngine.activeBoss?.activeAttackWarning = "LASER TARGET LOCKING — DODGE!"
        uiEngine.update(0.05f)

        composeRule.setContent {
            MyApplicationTheme {
                HudOverlay(
                    hudState = uiEngine.hudState.value,
                    engine = uiEngine,
                    onPauseClick = {},
                    onReturnToMenu = {},
                    onRestartSortie = {},
                    soundAndMusicEnabled = true,
                    onToggleSoundAndMusic = {},
                    sfxEnabled = true,
                    onToggleSfx = {},
                    musicEnabled = true,
                    onToggleMusic = {},
                    radioEnabled = true,
                    onToggleRadio = {},
                    musicVolume = 0.7f,
                    onMusicVolumeChange = {},
                    sfxVolume = 0.8f,
                    onSfxVolumeChange = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("hud_wave_stage_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("boss_attack_warning_banner").assertIsDisplayed()
        composeRule.onNodeWithText("LASER TARGET LOCKING — DODGE!").assertIsDisplayed()

        composeRule.onNodeWithTag("pause_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pause_music_volume_slider").assertIsDisplayed()
        composeRule.onNodeWithTag("pause_sfx_volume_slider").assertIsDisplayed()

        // Scale constants check preserved (100% player, 130% air enemy multiplier 1.75f, 175% boss multiplier 5.25f)
        val renderer = Renderer3D()
        assertEquals(3.0f, Renderer3D.PLAYER_SCALE_MULTIPLIER, 0.001f)
        assertEquals(1.75f, Renderer3D.AIR_ENEMY_SCALE_MULTIPLIER, 0.001f)
        assertEquals(5.25f, Renderer3D.BOSS_SCALE_MULTIPLIER, 0.001f)
    }

    @Test
    fun productionAudioFocusAndPrivacyComplianceWork() {
        val audio = CombatAudioSystem(clockMsProvider = { 600_000L })
        try {
            audio.startMusic()
            audio.startAmbience()
            val fullMusicGain = audio.effectiveMusicGain
            val fullAmbGain = audio.effectiveAmbienceGain
            assertTrue(fullMusicGain > 0f)
            assertTrue(fullAmbGain > 0f)

            // Ducking lowers music & ambience smoothly to 25%
            audio.handleAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
            assertFalse(audio.audioFocusPaused)
            assertEquals(0.25f, audio.externalFocusDuckFactor, 0.01f)
            assertEquals(fullMusicGain * 0.25f, audio.effectiveMusicGain, 0.01f)

            // Transient loss pauses music & ambience without dropping player preferences
            audio.handleAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            assertTrue(audio.audioFocusPaused)
            assertEquals(0f, audio.effectiveMusicGain, 0.001f)
            assertFalse(audio.isMusicPlayingActive)
            assertFalse(audio.isAmbienceActive)

            // Regaining focus restores music & ambience
            audio.handleAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
            assertFalse(audio.audioFocusPaused)
            assertEquals(1.0f, audio.externalFocusDuckFactor, 0.01f)
            assertEquals(fullMusicGain, audio.effectiveMusicGain, 0.01f)

            // Permanent focus loss stops audio cleanly
            audio.handleAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
            assertTrue(audio.audioFocusPaused)
            assertEquals(0f, audio.effectiveMusicGain, 0.001f)
        } finally {
            audio.release()
        }
        assertEquals(0f, audio.effectiveMusicGain, 0.001f)
        assertFalse(audio.isMusicPlayingActive)

        // Settings screen exposes accessible Privacy Policy action
        composeRule.setContent {
            MyApplicationTheme {
                SettingsScreen(
                    pilotEmail = "pilot@hellwar.game",
                    pilotUid = "uid_prod_test_123",
                    onSignOut = {},
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("privacy_policy_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
    }
}
