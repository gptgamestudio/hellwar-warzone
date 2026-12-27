package com.example

import android.app.Activity
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.game.ads.AdMobManager
import com.example.game.audio.CombatAudioSystem
import com.example.game.audio.MusicPhase
import com.example.game.engine.EnemySpriteAtlas
import com.example.game.model.EmpireType
import com.example.game.network.CampaignProgressionManager
import com.example.game.network.EndlessCheckpoint
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Phase 2A verification suite covering:
 * 1. EnemySpriteAtlas safe density-keyed bitmap caching and cleanup.
 * 2. CampaignProgressionManager deduplication, in-memory cache, and background I/O across 4 empires.
 * 3. CombatAudioSystem lock safety and concurrent lifecycle/release transitions.
 * 4. AdMobManager stuck fullscreen flag recovery on activity resume/recreation/destruction.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase2APerformanceOptimizationTest {

    @After
    fun tearDown() {
        EnemySpriteAtlas.resetStatsForTest()
        AdMobManager.resetForTest()
    }

    @Test
    fun enemySpriteAtlas_cachesAcrossRepeatedCalls_andHandlesCleanupSafely() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        EnemySpriteAtlas.resetStatsForTest()

        val first = EnemySpriteAtlas.fromResources(context.resources)
        assertTrue(EnemySpriteAtlas.isCached())
        assertEquals(1, EnemySpriteAtlas.decodeCount())
        assertEquals(0, EnemySpriteAtlas.cacheHitCount())
        assertTrue(first.hasLiveBitmaps())

        val second = EnemySpriteAtlas.fromResources(context.resources)
        assertSame(first, second)
        assertEquals(1, EnemySpriteAtlas.decodeCount())
        assertEquals(1, EnemySpriteAtlas.cacheHitCount())

        // Safe non-recycling clear keeps previously referenced bitmaps intact
        EnemySpriteAtlas.clearCache(recycleBitmaps = false)
        assertFalse(EnemySpriteAtlas.isCached())
        assertTrue(first.hasLiveBitmaps())

        // Next load decodes a fresh atlas
        val third = EnemySpriteAtlas.fromResources(context.resources)
        assertNotSame(first, third)
        assertEquals(2, EnemySpriteAtlas.decodeCount())
        assertTrue(third.hasLiveBitmaps())

        // Explicit recycle clear recycles evicted bitmaps and next call recovers cleanly
        EnemySpriteAtlas.clearCache(recycleBitmaps = true)
        assertFalse(EnemySpriteAtlas.isCached())
        if (third.loadedEnemyCount() > 0 || third.loadedBossCount() > 0) {
            assertFalse(third.hasLiveBitmaps())
        }

        val fourth = EnemySpriteAtlas.fromResources(context.resources)
        assertTrue(fourth.hasLiveBitmaps())
        assertEquals(3, EnemySpriteAtlas.decodeCount())
    }

    @Test
    fun checkpointPersistence_deduplicatesUnchanged_persistsAsyncAllFourEmpires_andOrdersClears() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefsName = "test_phase2a_cp_${System.nanoTime()}"
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val manager = CampaignProgressionManager(prefs = prefs)
        val uid = "pilot_phase2a"

        // Save distinct checkpoints for all 4 empires via background I/O
        EmpireType.entries.forEachIndexed { idx, emp ->
            val cp = sampleCheckpoint(emp, wave = idx + 2, score = (idx + 1) * 500, kills = (idx + 1) * 10, savedAtMs = 1000L + idx)
            assertTrue(manager.saveEndlessCheckpointAsync(uid, cp))
        }
        assertEquals(4, manager.loadAllEndlessCheckpoints(uid).size)

        // Duplicate gameplay state with a newer savedAtMs on the active last empire (HUMAN) must skip write
        val duplicateHuman = sampleCheckpoint(
            EmpireType.HUMAN,
            wave = 5,
            score = 2000,
            kills = 40,
            savedAtMs = 999_999L
        )
        assertFalse(manager.saveEndlessCheckpointAsync(uid, duplicateHuman))

        // Wait for background executor and verify disk writes happened exactly 4 times (no duplicate)
        manager.flushPendingIoForTest()
        assertEquals(4, manager.getCheckpointWriteCountForTest())

        // Re-open with a fresh manager (cold cache) to verify actual SharedPreferences persistence
        val freshReader = CampaignProgressionManager(prefs = prefs)
        val allLoaded = freshReader.loadAllEndlessCheckpoints(uid)
        assertEquals(4, allLoaded.size)
        EmpireType.entries.forEachIndexed { idx, emp ->
            val loaded = allLoaded[emp]
            assertNotNull(loaded)
            assertEquals(idx + 2, loaded!!.currentWave)
            assertEquals((idx + 1) * 500, loaded.score)
            assertEquals((idx + 1) * 10, loaded.kills)
        }

        // Queue save then immediate clear for ORC — clear must win and leave other 3 intact
        assertTrue(manager.saveEndlessCheckpointAsync(uid, sampleCheckpoint(EmpireType.ORC, wave = 9, score = 9999, kills = 90, savedAtMs = 5000L)))
        manager.clearEndlessCheckpointAsync(uid, EmpireType.ORC)
        assertNull(manager.loadEndlessCheckpoint(uid, EmpireType.ORC))
        manager.flushPendingIoForTest()

        val afterClear = CampaignProgressionManager(prefs = prefs).loadAllEndlessCheckpoints(uid)
        assertEquals(3, afterClear.size)
        assertNull(afterClear[EmpireType.ORC])
        assertNotNull(afterClear[EmpireType.DRAGON])
        assertNotNull(afterClear[EmpireType.ALIEN])
        assertNotNull(afterClear[EmpireType.HUMAN])

        // Async empire record save deduplicates identical state
        val r1 = manager.saveEmpireEndlessRecordAsync(uid, EmpireType.DRAGON, 5, 1200, 4, 42, 42, 0)
        assertEquals(5, r1.progressFor(EmpireType.DRAGON).highestWave)
        manager.flushPendingIoForTest()
        val writesAfterFirst = manager.getRecordWriteCountForTest()
        assertEquals(1, writesAfterFirst)

        val r2 = manager.saveEmpireEndlessRecordAsync(uid, EmpireType.DRAGON, 5, 1200, 4, 42, 42, 0)
        assertEquals(r1, r2)
        manager.flushPendingIoForTest()
        assertEquals(writesAfterFirst, manager.getRecordWriteCountForTest())
    }

    @Test
    fun combatAudioSystem_concurrentTransitionsAndRelease_completeWithoutDeadlockOrErrors() {
        val audio = CombatAudioSystem(context = null)
        val pool = Executors.newFixedThreadPool(4)
        val failure = AtomicReference<Throwable?>(null)
        val done = CountDownLatch(4)

        try {
            repeat(4) { worker ->
                pool.execute {
                    try {
                        for (i in 0 until 60) {
                            val emp = EmpireType.entries[(worker + i) % EmpireType.entries.size]
                            val phase = MusicPhase.entries[(worker + i) % MusicPhase.entries.size]
                            audio.setMusicContext(emp, phase, stageNumber = (i % 4) + 1)
                            if (i % 2 == 0) audio.startMusic() else audio.pauseMusic()
                            if (i % 3 == 0) audio.startAmbience() else audio.pauseAmbience()
                            audio.setAudioEnabled(
                                sfxEnabled = i % 2 == 0,
                                musicEnabled = i % 3 != 0,
                                radioEnabled = i % 4 != 0
                            )
                            audio.setVolumes(sfx = 0.7f, music = 0.5f, radio = 0.6f, ambience = 0.4f)
                        }
                    } catch (t: Throwable) {
                        failure.compareAndSet(null, t)
                    } finally {
                        done.countDown()
                    }
                }
            }
            assertTrue("Concurrent audio operations timed out", done.await(5, TimeUnit.SECONDS))
            assertNull("Unexpected exception during audio concurrency: ${failure.get()}", failure.get())

            audio.release()
            assertTrue(audio.isReleasedForTest())
            assertFalse(audio.isMusicPlayerAttachedForTest())
            assertFalse(audio.isAmbiencePlayerAttachedForTest())

            // Post-release calls must remain safe no-ops
            audio.setMusicContext(EmpireType.HUMAN, MusicPhase.BOSS_BATTLE)
            audio.startMusic()
            audio.release()
            assertTrue(audio.isReleasedForTest())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun adMobManager_clearsStuckFullScreenFlagOnResumeGraceRecreationAndDestroy() {
        val hostA: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val hostB: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()

        // 1. Before grace period on same host: stays true
        AdMobManager.simulateActiveFullScreenAdForTest(hostA, startedElapsedMs = 10_000L)
        assertTrue(AdMobManager.isFullScreenAdShowing.value)
        AdMobManager.onHostActivityResumed(hostA, elapsedRealtimeMs = 10_500L)
        assertTrue(AdMobManager.isFullScreenAdShowing.value)

        // 2. After grace period on same host (dropped dismiss callback): resets to false
        AdMobManager.onHostActivityResumed(
            hostA,
            elapsedRealtimeMs = 10_000L + AdMobManager.STUCK_FULLSCREEN_RESET_GRACE_MS
        )
        assertFalse(AdMobManager.isFullScreenAdShowing.value)

        // 3. Different (recreated) host resumes: immediately resets even before grace period
        AdMobManager.simulateActiveFullScreenAdForTest(hostA, startedElapsedMs = 20_000L)
        AdMobManager.onHostActivityResumed(hostB, elapsedRealtimeMs = 20_100L)
        assertFalse(AdMobManager.isFullScreenAdShowing.value)

        // 4. Hosting activity destroyed: clears stuck flag immediately
        AdMobManager.simulateActiveFullScreenAdForTest(hostA, startedElapsedMs = 30_000L)
        AdMobManager.onHostActivityDestroyed(hostB) // unrelated activity
        assertTrue(AdMobManager.isFullScreenAdShowing.value)
        AdMobManager.onHostActivityDestroyed(hostA) // hosting activity
        assertFalse(AdMobManager.isFullScreenAdShowing.value)
    }

    private fun sampleCheckpoint(
        empire: EmpireType,
        wave: Int,
        score: Int,
        kills: Int,
        savedAtMs: Long
    ) = EndlessCheckpoint(
        currentWave = wave,
        wavesCompleted = (wave - 1).coerceAtLeast(0),
        activeEmpire = empire,
        playerX = 1.5f,
        playerY = 12.0f,
        hearts = 5,
        hitsRemainingInHeart = 10,
        score = score,
        kills = kills,
        confirmedCreditsEarned = 0,
        waveEnemiesDefeated = 3,
        waveTotalEnemies = 5,
        savedAtMs = savedAtMs,
        totalRegularKills = kills,
        cycleKills = kills
    )
}
