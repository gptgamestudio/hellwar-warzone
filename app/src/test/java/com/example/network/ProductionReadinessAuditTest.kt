package com.example.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import com.example.base.FirestoreEmulatorTestBase
import com.example.game.engine.BossEncounterState
import com.example.game.engine.GameEngine
import com.example.game.model.EmpireType
import com.example.game.network.CampaignProgressionManager
import com.example.game.network.EndlessCheckpoint
import com.example.game.network.NetworkMonitor
import com.example.game.network.OnlineStatus
import com.example.game.network.WarNetCampaignService
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowNetworkCapabilities

class ProductionReadinessAuditTest : FirestoreEmulatorTestBase() {

    private suspend fun awaitStatus(
        monitor: NetworkMonitor,
        predicate: (OnlineStatus) -> Boolean
    ): OnlineStatus = withTimeout(5000L) {
        while (!predicate(monitor.status.value)) {
            delay(20L)
        }
        monitor.status.value
    }

    @Test
    fun networkMonitor_rejectsOfflineAndUnvalidated_andHandlesDisconnectReconnect() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val shadowCm = Shadows.shadowOf(cm)

        var probeLatency: Long? = 28L
        val monitor = NetworkMonitor(context, pingProbe = { probeLatency })
        try {
            // 1. Offline hardware (no active network) -> strictly OfflineError
            shadowCm.setDefaultNetworkActive(false)
            shadowCm.setActiveNetworkInfo(null)
            val activeNet = cm.activeNetwork
            if (activeNet != null) {
                val emptyCaps = ShadowNetworkCapabilities.newInstance()
                shadowCm.setNetworkCapabilities(activeNet, emptyCaps)
            }
            monitor.triggerConnectionVerification()
            val offline = awaitStatus(monitor) { it is OnlineStatus.OfflineError } as OnlineStatus.OfflineError
            assertEquals("ERR_OFFLINE_FORBIDDEN", offline.errorCode)
            assertTrue(offline.isHardwareDisconnected)

            // 2. Unvalidated network (INTERNET present, VALIDATED missing) -> stays OfflineError
            val net = cm.activeNetwork
            if (net != null) {
                val unvalidated = ShadowNetworkCapabilities.newInstance()
                Shadows.shadowOf(unvalidated).apply {
                    addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                }
                shadowCm.setNetworkCapabilities(net, unvalidated)
                monitor.confirmOnlineFromAuth()
                val unvalErr = awaitStatus(monitor) { it is OnlineStatus.OfflineError } as OnlineStatus.OfflineError
                assertEquals("ERR_AUTH_TIMEOUT", unvalErr.errorCode)

                // 3. Validated network + working server probe -> transitions to Connected
                val validated = ShadowNetworkCapabilities.newInstance()
                Shadows.shadowOf(validated).apply {
                    addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                }
                shadowCm.setNetworkCapabilities(net, validated)
                monitor.triggerConnectionVerification()
                val connected = awaitStatus(monitor) { it is OnlineStatus.Connected } as OnlineStatus.Connected
                assertEquals(28L, connected.latencyMs)

                // 4. Disconnection mid-gameplay via NetworkCallback.onLost -> immediately OfflineError
                shadowCm.networkCallbacks.forEach { it.onLost(net) }
                val dropped = awaitStatus(monitor) { it is OnlineStatus.OfflineError } as OnlineStatus.OfflineError
                assertEquals("ERR_NET_LOST", dropped.errorCode)
                assertTrue(dropped.isHardwareDisconnected)

                // 5. Reconnection during gameplay -> transitions cleanly back to Connected
                shadowCm.networkCallbacks.forEach { it.onAvailable(net) }
                val reconnected = awaitStatus(monitor) { it is OnlineStatus.Connected } as OnlineStatus.Connected
                assertEquals(28L, reconnected.latencyMs)
            }
        } finally {
            monitor.cleanup()
        }
    }

    @Test
    fun networkMonitor_pingTimeoutEmitsAuthTimeoutOfflineError() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val shadowCm = Shadows.shadowOf(cm)
        val net = cm.activeNetwork
        if (net != null) {
            val validated = ShadowNetworkCapabilities.newInstance()
            Shadows.shadowOf(validated).apply {
                addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            }
            shadowCm.setNetworkCapabilities(net, validated)
        }

        val monitor = NetworkMonitor(context, pingProbe = { null })
        try {
            monitor.triggerConnectionVerification()
            val err = awaitStatus(monitor) { it is OnlineStatus.OfflineError } as OnlineStatus.OfflineError
            assertEquals("ERR_AUTH_TIMEOUT", err.errorCode)
            assertFalse(err.isHardwareDisconnected)
        } finally {
            monitor.cleanup()
        }
    }

    @Test
    fun networkMonitor_preventsDuplicateAndStaleVerificationOverwrites_andTransitionsOfflineToAuthenticatingToOnline() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val shadowCm = Shadows.shadowOf(cm)
        val net = cm.activeNetwork
        if (net != null) {
            val validated = ShadowNetworkCapabilities.newInstance()
            Shadows.shadowOf(validated).apply {
                addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            }
            shadowCm.setNetworkCapabilities(net, validated)
        }

        val firstSlowStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
        val allowFirstSlowFinish = kotlinx.coroutines.CompletableDeferred<Unit>()
        val secondStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
        val allowSecondFinish = kotlinx.coroutines.CompletableDeferred<Unit>()
        val thirdStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
        val allowThirdFinish = kotlinx.coroutines.CompletableDeferred<Unit>()
        val probeCalls = java.util.concurrent.atomic.AtomicInteger(0)

        val monitor = NetworkMonitor(
            context = context,
            pingProbe = {
                when (probeCalls.incrementAndGet()) {
                    1 -> {
                        firstSlowStarted.complete(Unit)
                        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                            allowFirstSlowFinish.await()
                        }
                        null // Slow stale probe fails; must never overwrite newer generation
                    }
                    2 -> {
                        secondStarted.complete(Unit)
                        allowSecondFinish.await()
                        19L
                    }
                    3 -> {
                        thirdStarted.complete(Unit)
                        allowThirdFinish.await()
                        19L
                    }
                    else -> 19L
                }
            }
        )
        try {
            // Wait until the slow initial verification is in-flight
            withTimeout(2000L) { firstSlowStarted.await() }
            assertEquals(OnlineStatus.Authenticating, monitor.status.value)

            // Trigger a superseding verification while the first is still blocked
            monitor.triggerConnectionVerification()
            withTimeout(2000L) { secondStarted.await() }
            assertEquals(OnlineStatus.Authenticating, monitor.status.value)
            allowSecondFinish.complete(Unit)

            // Let the stale first probe finish with null after the second succeeds with 19ms
            val connected = awaitStatus(monitor) { it is OnlineStatus.Connected } as OnlineStatus.Connected
            assertEquals(19L, connected.latencyMs)

            allowFirstSlowFinish.complete(Unit)
            delay(60L)
            assertTrue("Stale generation must not overwrite Connected", monitor.status.value is OnlineStatus.Connected)
            assertEquals(19L, (monitor.status.value as OnlineStatus.Connected).latencyMs)

            // Simulate offline -> confirmOnlineFromAuth() cancels in-flight verification -> Authenticating -> Connected
            if (net != null) {
                shadowCm.setNetworkCapabilities(net, ShadowNetworkCapabilities.newInstance())
                monitor.confirmOnlineFromAuth()
                val offline = monitor.status.value as OnlineStatus.OfflineError
                assertEquals("ERR_OFFLINE_FORBIDDEN", offline.errorCode)

                val validated = ShadowNetworkCapabilities.newInstance()
                Shadows.shadowOf(validated).apply {
                    addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                }
                shadowCm.setNetworkCapabilities(net, validated)
                monitor.triggerConnectionVerification()
                withTimeout(2000L) { thirdStarted.await() }
                assertEquals(OnlineStatus.Authenticating, monitor.status.value)
                allowThirdFinish.complete(Unit)
                val reconnected = awaitStatus(monitor) { it is OnlineStatus.Connected } as OnlineStatus.Connected
                assertEquals(19L, reconnected.latencyMs)
            }
        } finally {
            allowFirstSlowFinish.complete(Unit)
            allowSecondFinish.complete(Unit)
            allowThirdFinish.complete(Unit)
            monitor.cleanup()
        }
    }

    @Test
    fun endlessProgression_savesIndependentEmpireCheckpoints_perAuthenticatedPilot() {
        val mgr = CampaignProgressionManager(prefs = null)
        val uid = "pilot_endless_sync"

        val dragonCheckpoint = EndlessCheckpoint(
            currentWave = 8,
            wavesCompleted = 7,
            activeEmpire = EmpireType.DRAGON,
            playerX = 12f,
            playerY = 420f,
            hearts = 4,
            hitsRemainingInHeart = 8,
            score = 48_000,
            kills = 124,
            confirmedCreditsEarned = 0,
            waveEnemiesDefeated = 4,
            waveTotalEnemies = 20,
            totalRegularKills = 124,
            cycleKills = 24,
            bossesDefeated = 1,
            bossEncounterState = BossEncounterState.NORMAL_WAVE.name
        )
        val humanCheckpoint = EndlessCheckpoint(
            currentWave = 3,
            wavesCompleted = 2,
            activeEmpire = EmpireType.HUMAN,
            playerX = -6f,
            playerY = 140f,
            hearts = 5,
            hitsRemainingInHeart = 10,
            score = 12_000,
            kills = 31,
            confirmedCreditsEarned = 0,
            waveEnemiesDefeated = 2,
            waveTotalEnemies = 12,
            totalRegularKills = 31,
            cycleKills = 31,
            bossesDefeated = 0,
            bossEncounterState = BossEncounterState.NORMAL_WAVE.name
        )

        mgr.saveEndlessCheckpoint(uid, dragonCheckpoint)
        mgr.saveEndlessCheckpoint(uid, humanCheckpoint)

        val restoredDragon = mgr.loadEndlessCheckpoint(uid, EmpireType.DRAGON)
        val restoredHuman = mgr.loadEndlessCheckpoint(uid, EmpireType.HUMAN)
        assertEquals(8, restoredDragon?.currentWave)
        assertEquals(124, restoredDragon?.totalRegularKills)
        assertEquals(1, restoredDragon?.bossesDefeated)
        assertEquals(3, restoredHuman?.currentWave)
        assertEquals(31, restoredHuman?.totalRegularKills)
        assertEquals(0, restoredHuman?.bossesDefeated)
    }

    @Test
    fun endlessCheckpointRestore_preservesAuthoritativeStatsAcrossEmpiresAndDoesNotMintLocalVictory() {
        val engine = GameEngine(selectedEmpire = EmpireType.ORC)
        val checkpoint = EndlessCheckpoint(
            currentWave = 14,
            wavesCompleted = 13,
            activeEmpire = EmpireType.ORC,
            playerX = 18f,
            playerY = 510f,
            hearts = 3,
            hitsRemainingInHeart = 7,
            score = 190_000,
            kills = 315,
            confirmedCreditsEarned = 0,
            waveEnemiesDefeated = 6,
            waveTotalEnemies = 20,
            totalRegularKills = 315,
            cycleKills = 15,
            bossesDefeated = 3,
            bossEncounterState = BossEncounterState.NORMAL_WAVE.name
        )

        engine.restoreFromEndlessCheckpoint(checkpoint)

        assertEquals(EmpireType.ORC, engine.selectedEmpire)
        assertEquals(14, engine.currentWave)
        assertEquals(315, engine.endlessTotalRegularKills)
        assertEquals(15, engine.endlessCycleKills)
        assertEquals(3, engine.endlessBossesDefeated)
        assertEquals(0, engine.creditsEarned)
        assertFalse(engine.isGameOver)
    }

    @Test
    fun warNetService_rejectsUnauthenticatedSync_andSyncsAuthenticatedProfileCleanly() = runBlocking {
        // Unauthenticated cloud sync is rejected immediately
        auth.signOut()
        val unauthService = WarNetCampaignService.createForTest(firestore, auth, databaseId)
        val unauthSync = withTimeout(5000L) {
            unauthService.syncFromCloud("VIPER-7")
        }
        assertTrue(unauthSync.isFailure)
        assertFalse(unauthService.campaignState.value.isServerConnected)

        // Signed-in user initializes profile and syncs cleanly with server cluster
        val uid = signInTestUser("audit_sync@test.com")
        val authedService = WarNetCampaignService.createForTest(firestore, auth, databaseId)
        val synced = withTimeout(5000L) {
            authedService.syncFromCloud("VIPER-7").getOrThrow()
        }
        assertTrue(synced.isServerConnected)
        assertEquals(uid, synced.authenticatedUserId)
        assertEquals("VIPER-7", synced.authenticatedPilotCallsign)
        assertEquals(18500L, synced.credits)
    }
}
