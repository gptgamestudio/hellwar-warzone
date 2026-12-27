package com.example

import android.content.SharedPreferences
import com.example.game.duel.engine.DuelEngine
import com.example.game.duel.model.DuelConfig
import com.example.game.duel.model.DuelMatchStatus
import com.example.game.duel.model.DuelPilotLoadout
import com.example.game.duel.model.PilotSlot
import com.example.game.duel.online.OnlinePilotSnapshot
import com.example.game.duel.online.OnlineServerMessage
import com.example.game.duel.online.OnlineVisualEffectsController
import com.example.game.duel.ui.DuelCameraFraming
import com.example.game.duel.ui.DuelCameraShakeTracker
import com.example.game.engine.Camera3D
import com.example.game.engine.FramePerfMonitor
import com.example.game.engine.Renderer3D
import com.example.game.engine.Vector3D
import com.example.game.model.EmpireType
import com.example.game.model.HelicopterClass
import com.example.game.model.HelicopterSkin
import com.example.game.model.HelicopterUpgrades
import com.example.game.network.CampaignProgressionManager
import com.example.game.network.EndlessCheckpoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase2FBHardeningAndEffectsTest {

    // -------------------------------------------------------------------------
    // 1. CampaignProgressionManager hardening
    // -------------------------------------------------------------------------

    @Test
    fun checkpointPersistence_sanitizesNonFiniteFloatsAcrossAllFourEmpires() {
        val prefs = InMemorySharedPreferences()
        val manager = CampaignProgressionManager(prefs = prefs)
        val uid = "pilot_finite"

        EmpireType.entries.forEachIndexed { idx, empire ->
            val badCp = EndlessCheckpoint(
                currentWave = idx + 1,
                wavesCompleted = idx,
                activeEmpire = empire,
                playerX = Float.NaN,
                playerY = Float.POSITIVE_INFINITY,
                hearts = 5,
                hitsRemainingInHeart = 10,
                score = 100 * (idx + 1),
                kills = 12 * (idx + 1),
                confirmedCreditsEarned = 50,
                waveEnemiesDefeated = 2,
                waveTotalEnemies = 5,
                overdriveCharge = Float.NEGATIVE_INFINITY,
                activeBossHealth = Float.NaN,
                activeBossMaxHealth = Float.POSITIVE_INFINITY,
                waveCooldownRemainingSec = Float.NEGATIVE_INFINITY
            )
            assertTrue(manager.saveEndlessCheckpointAsync(uid, badCp))
            // Second identical NaN/Infinity payload must deduplicate against sanitized cached state
            assertFalse(manager.saveEndlessCheckpointAsync(uid, badCp))
        }
        manager.flushPendingIoForTest()

        // Reload through a fresh manager reading raw JSON from SharedPreferences
        val reloaded = CampaignProgressionManager(prefs = prefs)
        val all = reloaded.loadAllEndlessCheckpoints(uid)
        assertEquals(EmpireType.entries.size, all.size)
        EmpireType.entries.forEach { empire ->
            val cp = all[empire]
            assertNotNull("Expected checkpoint for $empire", cp)
            cp!!
            assertTrue(cp.playerX.isFinite() && cp.playerX == 0f)
            assertTrue(cp.playerY.isFinite() && cp.playerY == 0f)
            assertTrue(cp.overdriveCharge.isFinite() && cp.overdriveCharge == 0f)
            assertTrue(cp.activeBossHealth.isFinite() && cp.activeBossHealth == 0f)
            assertTrue(cp.activeBossMaxHealth.isFinite() && cp.activeBossMaxHealth == 0f)
            assertTrue(cp.waveCooldownRemainingSec.isFinite() && cp.waveCooldownRemainingSec == 0f)
        }
    }

    @Test
    fun checkpointPersistence_syncSaveAlsoSanitizesNonFiniteValues() {
        val prefs = InMemorySharedPreferences()
        val manager = CampaignProgressionManager(prefs = prefs)
        val bad = EndlessCheckpoint(
            currentWave = 3,
            wavesCompleted = 2,
            activeEmpire = EmpireType.ORC,
            playerX = Float.POSITIVE_INFINITY,
            playerY = Float.NaN,
            hearts = 4,
            hitsRemainingInHeart = 8,
            score = 900,
            kills = 44,
            confirmedCreditsEarned = 120,
            waveEnemiesDefeated = 1,
            waveTotalEnemies = 6,
            overdriveCharge = Float.NaN,
            activeBossHealth = Float.NEGATIVE_INFINITY,
            activeBossMaxHealth = Float.NaN,
            waveCooldownRemainingSec = Float.POSITIVE_INFINITY
        )
        manager.saveEndlessCheckpoint(uid = "sync_u", checkpoint = bad)
        val loaded = CampaignProgressionManager(prefs = prefs).loadEndlessCheckpoint("sync_u", EmpireType.ORC)
        assertNotNull(loaded)
        loaded!!
        assertEquals(0f, loaded.playerX, 0f)
        assertEquals(0f, loaded.playerY, 0f)
        assertEquals(0f, loaded.overdriveCharge, 0f)
        assertEquals(0f, loaded.activeBossHealth, 0f)
        assertEquals(0f, loaded.activeBossMaxHealth, 0f)
        assertEquals(0f, loaded.waveCooldownRemainingSec, 0f)
    }

    @Test
    fun checkpointPersistence_corruptJsonForOneEmpirePreservesOtherEmpires() {
        val prefs = InMemorySharedPreferences()
        val manager = CampaignProgressionManager(prefs = prefs)
        val uid = "mixed_u"

        EmpireType.entries.forEach { empire ->
            manager.saveEndlessCheckpoint(
                uid,
                EndlessCheckpoint(
                    currentWave = 2,
                    wavesCompleted = 1,
                    activeEmpire = empire,
                    playerX = 12f,
                    playerY = -8f,
                    hearts = 5,
                    hitsRemainingInHeart = 10,
                    score = 500,
                    kills = 15,
                    confirmedCreditsEarned = 40,
                    waveEnemiesDefeated = 3,
                    waveTotalEnemies = 5
                )
            )
        }
        // Corrupt Dragon entry directly in SharedPreferences
        prefs.edit().putString("endless_checkpoint_emp_DRAGON_$uid", "{not-valid-json").apply()

        val reloaded = CampaignProgressionManager(prefs = prefs)
        assertNull(reloaded.loadEndlessCheckpoint(uid, EmpireType.DRAGON))
        assertNotNull(reloaded.loadEndlessCheckpoint(uid, EmpireType.ALIEN))
        assertNotNull(reloaded.loadEndlessCheckpoint(uid, EmpireType.ORC))
        assertNotNull(reloaded.loadEndlessCheckpoint(uid, EmpireType.HUMAN))
    }

    @Test
    fun checkpointPersistence_coalescingAndClearAfterSaveRespectOrdering() {
        val prefs = InMemorySharedPreferences()
        val queued = ArrayDeque<Runnable>()
        val manualExecutor = object : AbstractExecutorService() {
            private var shutdown = false
            override fun shutdown() { shutdown = true }
            override fun shutdownNow(): MutableList<Runnable> = mutableListOf<Runnable>().also { shutdown = true }
            override fun isShutdown(): Boolean = shutdown
            override fun isTerminated(): Boolean = shutdown && queued.isEmpty()
            override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = true
            override fun execute(command: Runnable) { queued.addLast(command) }
        }
        val manager = CampaignProgressionManager(prefs = prefs, ioExecutorOverride = manualExecutor)
        val uid = "order_u"

        val cp1 = EndlessCheckpoint(1, 0, EmpireType.DRAGON, 1f, 2f, 5, 10, 100, 1, 0, 1, 4)
        val cp2 = cp1.copy(currentWave = 2, score = 250, kills = 5)
        assertTrue(manager.saveEndlessCheckpointAsync(uid, cp1))
        assertTrue(manager.saveEndlessCheckpointAsync(uid, cp2))
        // Drain both queued writes — older cp1 must be coalesced out
        while (queued.isNotEmpty()) queued.removeFirst().run()
        assertEquals(1, manager.getCheckpointWriteCountForTest())
        assertEquals(2, CampaignProgressionManager(prefs = prefs).loadEndlessCheckpoint(uid, EmpireType.DRAGON)?.currentWave)

        // Queue a new save then immediately clear — save must not resurrect cleared checkpoint
        val cp3 = cp2.copy(currentWave = 3, score = 400)
        assertTrue(manager.saveEndlessCheckpointAsync(uid, cp3))
        manager.clearEndlessCheckpointAsync(uid, EmpireType.DRAGON)
        while (queued.isNotEmpty()) queued.removeFirst().run()
        assertNull(CampaignProgressionManager(prefs = prefs).loadEndlessCheckpoint(uid, EmpireType.DRAGON))
    }

    @Test
    fun checkpointPersistence_asyncFailuresAreCaughtGracefullyWithoutCrashing() {
        val failingPrefs = FailingSharedPreferences()
        val manager = CampaignProgressionManager(prefs = failingPrefs)
        val uid = "fail_u"

        val cp = EndlessCheckpoint(2, 1, EmpireType.HUMAN, 4f, 5f, 5, 10, 300, 7, 10, 2, 5)
        // None of these should throw on the caller thread or kill the executor thread
        manager.saveEmpireEndlessRecordAsync(uid, EmpireType.HUMAN, 2, 300, 1, 7, 7, 0)
        manager.saveEndlessCheckpointAsync(uid, cp)
        manager.clearEndlessCheckpointAsync(uid, EmpireType.HUMAN)
        manager.flushPendingIoForTest()

        // Executor must remain alive and accept follow-up work
        manager.saveEndlessCheckpointAsync(uid, cp.copy(score = 350))
        manager.flushPendingIoForTest()
    }

    // -------------------------------------------------------------------------
    // 2. AI Duel Camera Shake & Frame-Rate Independence
    // -------------------------------------------------------------------------

    @Test
    fun duelCameraShakeTracker_handlesAllImpulseTiersDuplicatesAndSettingsToggle() {
        val tracker = DuelCameraShakeTracker()
        val camera = Camera3D()

        // Baseline never shakes
        assertEquals(0f, tracker.onSnapshot(500f, 500f, true, true, 1L, camera, true), 0f)
        assertEquals(0f, camera.screenShake, 0f)

        // Light local hit
        val light = tracker.onSnapshot(490f, 500f, true, true, 2L, camera, true)
        assertEquals(DuelCameraShakeTracker.LIGHT_HIT_SHAKE, light, 0.001f)
        assertEquals(light, camera.screenShake, 0.001f)

        // Duplicate stepCount ignored
        camera.resetFollowState()
        assertEquals(0f, tracker.onSnapshot(400f, 500f, true, true, 2L, camera, true), 0f)
        assertEquals(0f, camera.screenShake, 0f)

        // Heavy local hit
        val heavy = tracker.onSnapshot(460f, 500f, true, true, 3L, camera, true)
        assertEquals(DuelCameraShakeTracker.HEAVY_HIT_SHAKE, heavy, 0.001f)

        // Opponent hit (smaller)
        camera.resetFollowState()
        val oppLight = tracker.onSnapshot(460f, 492f, true, true, 4L, camera, true)
        assertEquals(DuelCameraShakeTracker.OPPONENT_HIT_SHAKE, oppLight, 0.001f)

        // Opponent heavy hit
        camera.resetFollowState()
        val oppHeavy = tracker.onSnapshot(460f, 460f, true, true, 5L, camera, true)
        assertEquals(DuelCameraShakeTracker.OPPONENT_HEAVY_HIT_SHAKE, oppHeavy, 0.001f)

        // Respects screenShakeEnabled = false
        camera.resetFollowState()
        assertEquals(0f, tracker.onSnapshot(420f, 460f, true, true, 6L, camera, false), 0f)
        assertEquals(0f, camera.screenShake, 0f)

        // Destruction triggers explosion shake
        val boom = tracker.onSnapshot(420f, 0f, true, false, 7L, camera, true)
        assertEquals(DuelCameraShakeTracker.EXPLOSION_SHAKE, boom, 0.001f)

        // Non-finite durability inputs never poison shake
        camera.resetFollowState()
        val safe = tracker.onSnapshot(Float.NaN, Float.POSITIVE_INFINITY, true, true, 8L, camera, true)
        assertTrue(safe.isFinite() && camera.screenShake.isFinite())
    }

    @Test
    fun duelCameraFraming_updatesBoundedShakeConsistentlyAcrossRefreshRates() {
        val cam60 = Camera3D()
        val cam90 = Camera3D()
        val cam120 = Camera3D()
        cam60.addShake(10f) // Intentionally over MAX_SCREEN_SHAKE to verify clamp
        cam90.addShake(10f)
        cam120.addShake(10f)

        assertEquals(Camera3D.MAX_SCREEN_SHAKE, cam60.screenShake, 0.0001f)

        val p1 = Vector3D(0f, 0f, 9.5f)
        val p2 = Vector3D(0f, 40f, 9.5f)
        repeat(6) {
            DuelCameraFraming.updateCamera(cam60, p1, p2, 1f / 60f)
            val (ox, oy) = cam60.currentShakeOffsetForTest()
            assertTrue(abs(ox) <= Camera3D.MAX_SHAKE_OFFSET_X + 0.0001f)
            assertTrue(abs(oy) <= Camera3D.MAX_SHAKE_OFFSET_Y + 0.0001f)
        }
        repeat(9) { DuelCameraFraming.updateCamera(cam90, p1, p2, 1f / 90f) }
        repeat(12) { DuelCameraFraming.updateCamera(cam120, p1, p2, 1f / 120f) }

        // After 0.1s simulated across 60 / 90 / 120 Hz, shake decay matches tightly
        assertEquals(cam60.screenShake, cam90.screenShake, 0.01f)
        assertEquals(cam60.screenShake, cam120.screenShake, 0.01f)
    }

    @Test
    fun duelCameraShakeTracker_worksWithRealDuelEngineSnapshots() {
        val loadout = DuelPilotLoadout(
            pilotId = "P1",
            callsign = "TEST",
            heloClass = HelicopterClass.SCOUT,
            skin = HelicopterSkin.MILITARY_CAMO,
            upgrades = HelicopterUpgrades()
        )
        val engine = DuelEngine(DuelConfig(countdownSec = 0f), loadout, loadout.copy(pilotId = "AI_2"))
        val tracker = DuelCameraShakeTracker()
        val camera = Camera3D()
        tracker.onDuelSnapshot(engine.state.value, camera, screenShakeEnabled = true)
        assertEquals(DuelMatchStatus.ACTIVE, engine.status)
        assertEquals(0f, camera.screenShake, 0f)
    }

    // -------------------------------------------------------------------------
    // 3. Online PvP visual effects & FramePerfMonitor
    // -------------------------------------------------------------------------

    @Test
    fun onlineEffectsController_emitsBoundedEventDrivenVfxAndHandlesDuplicatesAndReconnects() {
        val controller = OnlineVisualEffectsController()
        val camera = Camera3D()

        val base = onlineSnap(tick = 10L, p1Hp = 200f, p2Hp = 200f)
        controller.onAuthoritativeSnapshot(base, PilotSlot.PLAYER_1, camera, screenShakeEnabled = true)
        assertTrue(controller.activeParticles.isEmpty())
        assertEquals(0f, camera.screenShake, 0f)

        // Heavy hit on P2 + flare on P1
        val hit = onlineSnap(tick = 11L, p1Hp = 200f, p2Hp = 170f, p1Flare = true)
        controller.onAuthoritativeSnapshot(hit, PilotSlot.PLAYER_1, camera, screenShakeEnabled = true)
        val countAfterHit = controller.activeParticles.size
        assertEquals(20, countAfterHit) // 12 heavy burst + 8 flare burst
        assertTrue(camera.screenShake > 0f)

        // Duplicate tick must NOT double-spawn or re-shake
        camera.resetFollowState()
        controller.onAuthoritativeSnapshot(hit, PilotSlot.PLAYER_1, camera, screenShakeEnabled = true)
        assertEquals(countAfterHit, controller.activeParticles.size)
        assertEquals(0f, camera.screenShake, 0f)

        // Out-of-order older tick ignored
        controller.onAuthoritativeSnapshot(base, PilotSlot.PLAYER_1, camera, screenShakeEnabled = true)
        assertEquals(countAfterHit, controller.activeParticles.size)

        // Reconnect flag suppresses stale burst on durability jump
        val afterReconnectFlag = onlineSnap(tick = 15L, p1Hp = 120f, p2Hp = 90f)
        controller.onAuthoritativeSnapshot(afterReconnectFlag, PilotSlot.PLAYER_1, camera, screenShakeEnabled = true, isReconnecting = true)
        assertEquals(countAfterHit, controller.activeParticles.size)
        assertEquals(0f, camera.screenShake, 0f)

        // Tick gap > RECONNECT_TICK_GAP_THRESHOLD resyncs silently
        val afterGap = onlineSnap(tick = 15L + OnlineVisualEffectsController.RECONNECT_TICK_GAP_THRESHOLD + 5L, p1Hp = 40f, p2Hp = 10f)
        controller.onAuthoritativeSnapshot(afterGap, PilotSlot.PLAYER_1, camera, screenShakeEnabled = true)
        assertEquals(countAfterHit, controller.activeParticles.size)
        assertEquals(0f, camera.screenShake, 0f)

        // Cap enforcement under repeated explosions
        var tick = afterGap.tick
        repeat(10) { i ->
            tick += 1L
            val boom = onlineSnap(
                tick = tick,
                p1Hp = if (i % 2 == 0) 0f else 100f,
                p1Alive = i % 2 != 0,
                p2Hp = if (i % 2 == 0) 0f else 100f,
                p2Alive = i % 2 != 0
            )
            controller.onAuthoritativeSnapshot(boom, PilotSlot.PLAYER_1, camera, screenShakeEnabled = true)
            assertTrue(controller.activeParticles.size <= OnlineVisualEffectsController.MAX_ONLINE_PARTICLES)
        }

        // Stepping expires particles and ignores invalid deltaSec
        controller.step(Float.NaN)
        controller.step(-1f)
        repeat(20) { controller.step(0.1f) }
        assertTrue(controller.activeParticles.isEmpty())

        // Reset clears everything cleanly
        controller.onAuthoritativeSnapshot(onlineSnap(tick = tick + 1, p1Hp = 100f, p2Hp = 100f), PilotSlot.PLAYER_1, camera, true)
        controller.onAuthoritativeSnapshot(onlineSnap(tick = tick + 2, p1Hp = 50f, p2Hp = 100f), PilotSlot.PLAYER_1, camera, true)
        assertTrue(controller.activeParticles.isNotEmpty())
        controller.reset()
        assertTrue(controller.activeParticles.isEmpty())
    }

    @Test
    fun framePerfMonitor_recordsOnlinePvpUpdateAndRenderStreams() {
        val monitor = FramePerfMonitor("ONLINE_PVP_DRAGON")
        monitor.recordUpdateNanos(2_000_000L, isDebug = false)
        monitor.recordRenderNanos(4_500_000L)
        assertEquals(1, monitor.updateSnapshot().sampleCount)
        assertEquals(1, monitor.renderSnapshot().sampleCount)
        assertEquals(2.0, monitor.updateSnapshot().p50Ms, 0.01)
        assertEquals(4.5, monitor.renderSnapshot().p50Ms, 0.01)
    }

    // -------------------------------------------------------------------------
    // 4. Renderer3D Particle Safety
    // -------------------------------------------------------------------------

    @Test
    fun particleRenderMath_guardsInvalidBoundariesAndPreservesNormalParticles() {
        val invalidCases = listOf(
            floatArrayOf(0.5f, 0f, 1f, 20f),
            floatArrayOf(0.5f, -1f, 1f, 20f),
            floatArrayOf(0.5f, Float.NaN, 1f, 20f),
            floatArrayOf(0.5f, Float.POSITIVE_INFINITY, 1f, 20f),
            floatArrayOf(0.5f, Float.NEGATIVE_INFINITY, 1f, 20f),
            floatArrayOf(0f, 1f, 1f, 20f),
            floatArrayOf(-0.2f, 1f, 1f, 20f),
            floatArrayOf(Float.NaN, 1f, 1f, 20f),
            floatArrayOf(Float.POSITIVE_INFINITY, 1f, 1f, 20f),
            floatArrayOf(0.5f, 1f, 0f, 20f),
            floatArrayOf(0.5f, 1f, Float.NaN, 20f),
            floatArrayOf(0.5f, 1f, 1f, 0f),
            floatArrayOf(0.5f, 1f, 1f, Float.NaN)
        )
        invalidCases.forEach { (life, maxLife, radius, scale) ->
            assertNull(
                "Expected null for life=$life maxLife=$maxLife radius=$radius scale=$scale",
                Renderer3D.ParticleRenderMath.computeDrawParams(life, maxLife, radius, scale)
            )
        }

        // Valid normal particle preserves exact visual formula
        val normal = Renderer3D.ParticleRenderMath.computeDrawParams(
            life = 0.25f,
            maxLife = 0.50f,
            baseRadius = 2.0f,
            projectedScale = 40f
        )
        assertNotNull(normal)
        assertEquals(0.5f, normal!!.alpha, 0.0001f)
        // baseRadius * (scale / 20) * (0.4 + 0.5 * 0.6) = 2 * 2 * 0.7 = 2.8
        assertEquals(2.8f, normal.radius, 0.0001f)

        // Over-full life clamps alpha to 1f
        val clamped = Renderer3D.ParticleRenderMath.computeDrawParams(
            life = 2.0f,
            maxLife = 0.5f,
            baseRadius = 0.2f,
            projectedScale = 20f
        )
        assertNotNull(clamped)
        assertEquals(1.0f, clamped!!.alpha, 0.0001f)
        assertEquals(1.0f, clamped.radius, 0.0001f) // coerceAtLeast(1f)
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun onlineSnap(
        tick: Long,
        matchId: String = "match_1",
        p1Hp: Float,
        p2Hp: Float,
        p1Alive: Boolean = true,
        p2Alive: Boolean = true,
        p1Flare: Boolean = false
    ) = OnlineServerMessage.StateSnapshot(
        matchId = matchId,
        tick = tick,
        status = DuelMatchStatus.ACTIVE,
        remainingTimeSec = 120f,
        simulationAuthoritative = true,
        player1 = OnlinePilotSnapshot(
            slot = PilotSlot.PLAYER_1,
            x = 0f, y = -20f, z = 9.5f, vx = 0f, vy = 0f,
            headingAngle = 0f, rollAngle = 0f, pitchAngle = 0f,
            hp = p1Hp, maxHp = 200f, armor = 0f, maxArmor = 0f, shield = 0f, maxShield = 0f,
            alive = p1Alive, isAi = false,
            rocketAmmo = 20, missileAmmo = 4, rocketCd = 0f, missileCd = 0f,
            flareCd = 0f, flareActive = p1Flare, flareTimer = if (p1Flare) 2f else 0f,
            nextMissileLeft = true, lockProgress = 0f, lockedTargetSlot = null, lastAckSequence = tick
        ),
        player2 = OnlinePilotSnapshot(
            slot = PilotSlot.PLAYER_2,
            x = 0f, y = 20f, z = 9.5f, vx = 0f, vy = 0f,
            headingAngle = 3.14f, rollAngle = 0f, pitchAngle = 0f,
            hp = p2Hp, maxHp = 200f, armor = 0f, maxArmor = 0f, shield = 0f, maxShield = 0f,
            alive = p2Alive, isAi = false,
            rocketAmmo = 20, missileAmmo = 4, rocketCd = 0f, missileCd = 0f,
            flareCd = 0f, flareActive = false, flareTimer = 0f,
            nextMissileLeft = true, lockProgress = 0f, lockedTargetSlot = null, lastAckSequence = tick
        ),
        projectiles = emptyList(),
        outcome = null,
        serverTimeMs = 1_000_000L + tick * 16L
    )

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = linkedMapOf<String, Any?>()
        override fun getAll(): MutableMap<String, *> = HashMap(data)
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private var clearAll = false
            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values?.toSet() }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                synchronized(data) {
                    if (clearAll) data.clear()
                    pending.forEach { (k, v) -> if (v == null) data.remove(k) else data[k] = v }
                }
            }
        }
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    private class FailingSharedPreferences : SharedPreferences {
        override fun getAll(): MutableMap<String, *> = mutableMapOf<String, Any>()
        override fun getString(key: String?, defValue: String?): String? = defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = defValue
        override fun getLong(key: String?, defValue: Long): Long = defValue
        override fun getFloat(key: String?, defValue: Float): Float = defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            if (key?.startsWith("endless_v2_migrated_") == true) true else defValue
        override fun contains(key: String?): Boolean = false
        override fun edit(): SharedPreferences.Editor = throw IllegalStateException("Simulated SharedPreferences failure")
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }
}
