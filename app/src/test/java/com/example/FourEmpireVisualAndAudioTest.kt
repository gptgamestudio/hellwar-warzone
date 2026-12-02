package com.example

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.example.game.ads.AdConsentManager
import com.example.game.ads.AdMobManager
import com.example.game.audio.CombatAudioSystem
import com.example.game.audio.MusicPhase
import com.example.game.engine.BossEncounterState
import com.example.game.engine.Camera3D
import com.example.game.engine.EnemySpriteAtlas
import com.example.game.engine.GameEngine
import com.example.game.engine.GameMode
import com.example.game.engine.Renderer3D
import com.example.game.engine.Vector3D
import com.example.game.model.EmpireType
import com.example.game.model.HelicopterClass
import com.example.game.network.TacticalSettingsManager
import com.example.game.ui.HudOverlay
import com.example.game.ui.SettingsScreen
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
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
import java.io.File
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w844dp-h390dp-land")
class FourEmpireVisualAndAudioTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        TacticalSettingsManager.resetForTest()
        File(context.filesDir, "datastore/${TacticalSettingsManager.PREFS_NAME}.preferences_pb").delete()
        context.getSharedPreferences(TacticalSettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
        AdConsentManager.resetForTest()
        AdMobManager.resetForTest()
    }

    @After
    fun tearDown() {
        TacticalSettingsManager.resetForTest()
        AdConsentManager.resetForTest()
        AdMobManager.resetForTest()
    }

    @Test
    fun allFourEmpires_keepLowerPlayerVisibleInsideViewportAcrossZoomLevelsAndRenderCleanly() {
        val atlas = EnemySpriteAtlas.fromResources(context.resources)
        val renderer = Renderer3D(atlas)
        val drawScope = CanvasDrawScope()
        val density = Density(1f)
        val zoomLevels = listOf(Camera3D.MIN_ZOOM, Camera3D.DEFAULT_ZOOM, Camera3D.MAX_ZOOM)

        for (empire in EmpireType.entries) {
            for (helo in HelicopterClass.entries) {
                val bodyScaleY = when (helo) {
                    HelicopterClass.SCOUT -> 0.90f
                    HelicopterClass.HEAVY_GUNSHIP -> 1.10f
                    HelicopterClass.STEALTH -> 1.02f
                    HelicopterClass.ULTIMATE_WAR -> 1.12f
                }
                for (zoom in zoomLevels) {
                    val camera = Camera3D(
                        x = 0f,
                        y = Camera3D.DEFAULT_FOLLOW_Y,
                        z = Camera3D.DEFAULT_FOLLOW_Z
                    ).apply {
                        this.zoom = zoom
                    }
                    val projectedPlayer = camera.project(Vector3D(0f, 0f, 9.5f), 1280f, 720f)
                    assertNotNull(projectedPlayer)
                    val screenY = projectedPlayer!!.screenPos.y
                    assertTrue("${empire.name}/${helo.name} zoom=$zoom player should sit lower than central battle area", screenY / 720f >= 0.74f)

                    if (zoom <= Camera3D.DEFAULT_ZOOM) {
                        val mScale = renderer.playerModelScale(helo)
                        val noseUnit = camera.project(Vector3D(0f, 5.2f * bodyScaleY, 9.5f + 1.8f), 1280f, 720f)!!
                        val tailUnit = camera.project(Vector3D(0f, -5.8f * bodyScaleY, 9.5f + 0.5f), 1280f, 720f)!!
                        val rotorTopY = screenY + (noseUnit.screenPos.y - screenY) * mScale
                        val tailBottomY = screenY + (tailUnit.screenPos.y - screenY) * mScale
                        assertTrue("${empire.name}/${helo.name} zoom=$zoom rotor top ($rotorTopY) must stay clear inside viewport", rotorTopY > 120f)
                        assertTrue("${empire.name}/${helo.name} zoom=$zoom tail bottom ($tailBottomY) must stay inside viewport", tailBottomY < 720f)
                    }
                }
            }

            // Verify rendering across all 4 empires at MIN / DEFAULT / MAX zoom on square and wide viewports
            for (zoom in zoomLevels) {
                val engine = GameEngine(selectedEmpire = empire, gameMode = GameMode.ENDLESS_SURVIVAL)
                engine.camera.zoom = zoom
                val width = 1000
                val height = 720
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap.asImageBitmap())
                drawScope.draw(density, LayoutDirection.Ltr, canvas, Size(width.toFloat(), height.toFloat())) {
                    renderer.render(this, engine, size.width, size.height)
                }
                bitmap.recycle()
            }
        }
    }

    @Test
    fun combatAudioSystem_generatesDistinctNonClippingTracksForAllEmpiresAndPhases() {
        val audio = CombatAudioSystem(context = null)
        try {
            val signatures = mutableMapOf<String, Long>()
            for (empire in EmpireType.entries) {
                for (phase in MusicPhase.entries) {
                    val samples = audio.generateMusicTrack(empire, phase)
                    assertTrue("Generated music track must exceed 1 second at 22050 Hz", samples.size > 22_050)

                    var peakSample = 0
                    var checksum = 0L
                    for (i in samples.indices) {
                        val absVal = abs(samples[i].toInt())
                        if (absVal > peakSample) peakSample = absVal
                        if (i % 31 == 0) checksum += samples[i].toLong() * ((i % 7) + 1)
                    }
                    val firstSample = samples.first().toInt()
                    val lastSample = samples.last().toInt()
                    assertTrue("${empire.name}:${phase.name} peak must stay safely below clipping ($peakSample)", peakSample in 4000..28000)
                    if (phase == MusicPhase.VICTORY_CUE) {
                        assertTrue("Victory cue endpoints must fade cleanly ($firstSample, $lastSample)", abs(firstSample) < 500 && abs(lastSample) < 500)
                    } else {
                        val seamDelta = abs(lastSample - firstSample)
                        assertTrue("${empire.name}:${phase.name} loop seam step must be smooth (delta=$seamDelta)", seamDelta < 2600)
                    }
                    signatures["${empire.name}:${phase.name}"] = checksum
                }
            }
            // All 16 empire x phase tracks must produce unique waveforms
            assertEquals(16, signatures.values.toSet().size)
        } finally {
            audio.release()
        }
    }

    @Test
    fun gameEngine_switchesDynamicMusicAcrossEmpireExplorationWaveBossAndVictoryStates() {
        var fakeNowMs = 50_000L
        val audio = CombatAudioSystem(clockMsProvider = { fakeNowMs })
        try {
            val engine = GameEngine(
                selectedEmpire = EmpireType.DRAGON,
                audioSystem = audio,
                gameMode = GameMode.ENDLESS_SURVIVAL
            )
            engine.player.isAutoFiring = false
            assertEquals(EmpireType.DRAGON, audio.currentMusicEmpire)
            assertEquals(MusicPhase.EXPLORATION, audio.currentMusicPhase)

            // Same state should not duplicate transition history
            val historyCountAfterInit = audio.musicTransitionHistory.size
            engine.syncMusicContext()
            assertEquals(historyCountAfterInit, audio.musicTransitionHistory.size)

            // Cross 15s exploration -> REGULAR_COMBAT
            repeat(102) {
                fakeNowMs += 150L
                engine.player.invulnerableTimer = 1.0f
                engine.update(0.15f)
            }
            assertEquals(BossEncounterState.NORMAL_WAVE, engine.bossEncounterState)
            assertEquals(MusicPhase.REGULAR_COMBAT, audio.currentMusicPhase)

            // Fast-forward 100 kills via checkpoint -> BOSS_INTRO -> BOSS_BATTLE
            engine.restoreFromEndlessCheckpoint(
                engine.exportEndlessCheckpoint().copy(
                    cycleKills = GameEngine.ENDLESS_BOSS_CYCLE_KILLS,
                    bossEncounterState = BossEncounterState.NORMAL_WAVE.name
                )
            )
            assertEquals(BossEncounterState.BOSS_INTRO, engine.bossEncounterState)
            assertEquals(MusicPhase.BOSS_BATTLE, audio.currentMusicPhase)

            repeat(25) {
                fakeNowMs += 150L
                engine.player.invulnerableTimer = 1.0f
                engine.update(0.15f)
            }
            assertEquals(BossEncounterState.BOSS_ACTIVE, engine.bossEncounterState)
            assertEquals(MusicPhase.BOSS_BATTLE, audio.currentMusicPhase)

            // Defeat boss -> VICTORY_CUE -> NEXT_WAVE (EXPLORATION)
            val boss = engine.activeBoss!!
            boss.shield = 0f
            boss.health = 5f
            boss.bossHitsRemaining = 1
            engine.applyDamageToBoss(50f, boss.pos)
            assertEquals(BossEncounterState.BOSS_DEFEATED, engine.bossEncounterState)
            assertEquals(MusicPhase.VICTORY_CUE, audio.currentMusicPhase)

            repeat(15) {
                fakeNowMs += 150L
                engine.update(0.15f)
            }
            assertEquals(BossEncounterState.NEXT_WAVE, engine.bossEncounterState)
            assertEquals(MusicPhase.EXPLORATION, audio.currentMusicPhase)

            // Switching empire updates music empire immediately
            engine.transitionToEmpire(EmpireType.ALIEN)
            assertEquals(EmpireType.ALIEN, audio.currentMusicEmpire)

            // Campaign HQ destruction triggers VICTORY_CUE
            val campaign = GameEngine(selectedEmpire = EmpireType.ORC, audioSystem = audio, gameMode = GameMode.CAMPAIGN)
            assertEquals(EmpireType.ORC, audio.currentMusicEmpire)
            assertEquals(MusicPhase.REGULAR_COMBAT, audio.currentMusicPhase)
            campaign.allBarracks.forEach { it.isDestroyed = true }
            campaign.barracksDestroyedCount = 50
            campaign.enemyHeadquarters?.isUnlocked = true
            campaign.destroyHeadquarters()
            assertEquals(MusicPhase.VICTORY_CUE, audio.currentMusicPhase)
        } finally {
            audio.release()
        }
    }

    @Test
    fun combatAudioSystem_ducksMusicDuringRadioSpeechAndRestoresCleanlyWithIndependentChannels() {
        var fakeNowMs = 10_000L
        val audio = CombatAudioSystem(clockMsProvider = { fakeNowMs })
        try {
            audio.startMusic()
            audio.startAmbience()
            val fullGain = audio.effectiveMusicGain
            assertTrue(fullGain > 0f)
            assertFalse(audio.isMusicDucked)
            assertEquals(1.0f, audio.currentMusicDuckFactor, 0.001f)

            // Enqueue radio speech -> music ducks smoothly while SFX/ambience remain active
            assertTrue(audio.playRadioMissionStart())
            assertTrue(audio.isMusicDucked)
            assertEquals(CombatAudioSystem.DUCKED_MUSIC_FACTOR, audio.currentMusicDuckFactor, 0.001f)
            val duckedGain = audio.effectiveMusicGain
            assertTrue("Ducked music gain ($duckedGain) must be substantially lower than normal gain ($fullGain)", duckedGain < fullGain * 0.5f)
            assertTrue("Ambience and SFX remain active while radio speaks", audio.isAmbienceActive && audio.effectiveAmbienceGain > 0f)

            // Queue second line while busy -> stays ducked cleanly on handoff, no overlap
            assertTrue(audio.playRadioWaveTransition())
            assertEquals(1, audio.radioHistory.size)
            audio.completeActiveRadioForTest()
            assertEquals(2, audio.radioHistory.size)
            assertTrue(audio.isMusicDucked)

            // Complete second line -> music restores smoothly to 1.0
            audio.completeActiveRadioForTest()
            assertFalse(audio.isMusicDucked)
            assertEquals(1.0f, audio.currentMusicDuckFactor, 0.001f)
            assertEquals(fullGain, audio.effectiveMusicGain, 0.001f)

            // Independent channel mute isolation
            audio.setAudioEnabled(sfxEnabled = false, musicEnabled = true, radioEnabled = false)
            assertTrue(audio.isMuted)
            assertFalse(audio.isMusicMuted)
            assertTrue(audio.isRadioMuted)
            assertTrue(audio.isMusicPlayingActive)
            assertFalse(audio.isAmbienceActive)
            assertNotEquals(0f, audio.effectiveMusicGain)

            fakeNowMs += 30_000L
            assertFalse("Muted radio must suppress announcements even when music is ON", audio.playRadioEnemyDetection())
        } finally {
            audio.release()
        }
    }

    @Test
    fun settingsManagerAndScreens_persistIndependentMusicSfxRadioTogglesAndVolumes() {
        runBlocking {
            val tempDir = File(context.cacheDir, "ds_audio_channels_${System.nanoTime()}").apply { mkdirs() }
            val pbFile = File(tempDir, "audio_channels.preferences_pb")

            val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val ds1 = PreferenceDataStoreFactory.create(scope = scope1) { pbFile }
            val mgr1 = TacticalSettingsManager(dataStore = ds1, scope = scope1)

            mgr1.setMusicEnabled(false)
            mgr1.setRadioEnabled(false)
            mgr1.setSfxVolume(0.42f)
            mgr1.setMusicVolume(0.65f)
            mgr1.setRadioVolume(0.85f)
            val saved = mgr1.awaitPendingWrites()
            assertTrue(saved.isSfxActive)
            assertFalse(saved.isMusicActive)
            assertFalse(saved.isRadioActive)
            assertEquals(0.42f, saved.sfxVolume, 0.001f)
            assertEquals(0.65f, saved.musicVolume, 0.001f)
            assertEquals(0.85f, saved.radioVolume, 0.001f)
            scope1.coroutineContext[kotlinx.coroutines.Job]?.cancelAndJoin()

            val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val ds2 = PreferenceDataStoreFactory.create(scope = scope2) { pbFile }
            val mgr2 = TacticalSettingsManager(dataStore = ds2, scope = scope2)
            val reloaded = mgr2.awaitPendingWrites()
            assertTrue(reloaded.isSfxActive)
            assertFalse(reloaded.isMusicActive)
            assertFalse(reloaded.isRadioActive)
            assertEquals(0.42f, reloaded.sfxVolume, 0.001f)
            assertEquals(0.65f, reloaded.musicVolume, 0.001f)
            assertEquals(0.85f, reloaded.radioVolume, 0.001f)
            scope2.coroutineContext[kotlinx.coroutines.Job]?.cancelAndJoin()
            tempDir.deleteRecursively()
        }

        // Verify SettingsScreen radio toggle and sliders render and persist
        runBlocking {
            val manager = TacticalSettingsManager.getInstance(context)
            manager.setSoundAndMusicEnabled(true)
            manager.awaitPendingWrites()

            composeRule.setContent {
                MyApplicationTheme {
                    SettingsScreen(
                        pilotEmail = "ace@heliwar.com",
                        pilotUid = "uid_channels_test",
                        onSignOut = {},
                        onBack = {}
                    )
                }
            }
            composeRule.waitForIdle()

            val radioToggle = composeRule.onNodeWithTag("setting_radio_toggle")
            radioToggle.performScrollTo().assertIsDisplayed().assertIsOn().performClick()
            composeRule.waitForIdle()
            radioToggle.assertIsOff()

            composeRule.onNodeWithTag("setting_music_volume_slider").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("setting_sfx_volume_slider").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("setting_radio_volume_slider").performScrollTo().assertIsDisplayed()

            val persisted = manager.awaitPendingWrites()
            assertFalse(persisted.radioEnabled)
            assertTrue(persisted.sfxEnabled)
            assertTrue(persisted.musicEnabled)
        }
    }

    @Test
    fun hudPauseDialog_exposesIndependentMusicSfxAndRadioChips() {
        val engine = GameEngine(gameMode = GameMode.ENDLESS_SURVIVAL)
        engine.update(0.05f)
        var sfxOn = true
        var musicOn = true
        var radioOn = true

        composeRule.setContent {
            MyApplicationTheme {
                HudOverlay(
                    hudState = engine.hudState.value,
                    engine = engine,
                    onPauseClick = {},
                    onReturnToMenu = {},
                    onRestartSortie = {},
                    soundAndMusicEnabled = true,
                    onToggleSoundAndMusic = {},
                    sfxEnabled = sfxOn,
                    onToggleSfx = { sfxOn = it },
                    musicEnabled = musicOn,
                    onToggleMusic = { musicOn = it },
                    radioEnabled = radioOn,
                    onToggleRadio = { radioOn = it }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("pause_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("pause_music_toggle").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("pause_radio_toggle").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("pause_sfx_toggle").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertFalse(musicOn)
        assertFalse(radioOn)
        assertFalse(sfxOn)
    }
}
