package com.example.network

import com.example.base.FirestoreEmulatorTestBase
import com.example.game.network.FirestoreCampaignRepository
import com.example.game.network.LeaderboardRecord
import com.example.game.network.WarNetCampaignService
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class WarNetCampaignRuleTest : FirestoreEmulatorTestBase() {

    @Test
    fun unauthenticatedCaller_rejectedWithPermissionDenied() = runBlocking {
        auth.signOut()
        val repository = FirestoreCampaignRepository(firestore, auth)

        // Repository write/sync must fail fast before any unauthenticated write
        val createRes = repository.ensureUserProfile("UNAUTH-1")
        assertTrue(createRes.isFailure)

        val leaderboardSyncRes = repository.syncPublicLeaderboardEntry()
        assertTrue(leaderboardSyncRes.isFailure)

        // Direct Firestore server read without auth MUST fail with PERMISSION_DENIED
        var readException: FirebaseFirestoreException? = null
        try {
            withTimeout(DEFAULT_TIMEOUT_MS) {
                firestore.collection("users").document("unauth_target").get().await()
            }
        } catch (e: Exception) {
            readException = e.unwrapFirestoreException()
        }
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, readException?.code)
    }

    @Test
    fun crossUserIsolation_aliceCannotReadOrWriteBobsProfile() = runBlocking {
        val aliceEmail = "alice_${UUID.randomUUID()}@test.com"
        val bobEmail = "bob_${UUID.randomUUID()}@test.com"

        val aliceUid = signInTestUser(aliceEmail)
        val repo = FirestoreCampaignRepository(firestore, auth)
        withTimeout(DEFAULT_TIMEOUT_MS) {
            repo.ensureUserProfile("ALICE-1").getOrThrow()
        }

        // Switch active auth session to Bob
        signInTestUser(bobEmail)
        val bobProfile = withTimeout(DEFAULT_TIMEOUT_MS) {
            repo.ensureUserProfile("BOB-2").getOrThrow()
        }
        assertFalse(bobProfile.userId == aliceUid)

        // Bob attempting to read or tamper with Alice's /users/{aliceUid} document MUST fail with PERMISSION_DENIED
        val aliceReadRes = withTimeout(DEFAULT_TIMEOUT_MS) { repo.getProfileOnce(aliceUid) }
        assertTrue(aliceReadRes.isFailure)
        assertEquals(
            FirebaseFirestoreException.Code.PERMISSION_DENIED,
            aliceReadRes.exceptionOrNull()?.unwrapFirestoreException()?.code
        )

        var tamperException: FirebaseFirestoreException? = null
        try {
            withTimeout(DEFAULT_TIMEOUT_MS) {
                firestore.collection("users").document(aliceUid)
                    .update("callsign", "HACKED").await()
            }
        } catch (e: Exception) {
            tamperException = e.unwrapFirestoreException()
        }
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, tamperException?.code)
    }

    @Test
    fun twoDeviceSynchronization_andAntiTamperProfileGuards_verifiedAgainstFirestore() = runBlocking {
        val sharedAccountEmail = "pilot_${UUID.randomUUID()}@test.com"
        val uid = signInTestUser(sharedAccountEmail)

        // Device A logs in and provisions profile
        val deviceAService = WarNetCampaignService.createForTest(firestore, auth, databaseId)
        val deviceAState = withTimeout(DEFAULT_TIMEOUT_MS) {
            deviceAService.syncFromCloud("VIPER-7").getOrThrow()
        }
        assertEquals(uid, deviceAState.authenticatedUserId)
        assertEquals("VIPER-7", deviceAState.authenticatedPilotCallsign)
        assertEquals(18500L, deviceAState.credits)

        // Direct client credit inflation on /users/{uid} MUST fail at Firestore rules layer
        var tamperError: FirebaseFirestoreException? = null
        try {
            withTimeout(DEFAULT_TIMEOUT_MS) {
                firestore.collection("users").document(uid)
                    .update("credits", 99999999L, "updatedAt", FieldValue.serverTimestamp())
                    .await()
            }
        } catch (e: Exception) {
            tamperError = e.unwrapFirestoreException()
        }
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, tamperError?.code)

        // Device B logs in using the same authenticated user account (fresh in-memory service)
        val deviceBService = WarNetCampaignService.createForTest(firestore, auth, databaseId)
        val deviceBState = withTimeout(DEFAULT_TIMEOUT_MS) {
            deviceBService.syncFromCloud("VIPER-7").getOrThrow()
        }
        assertEquals("Device B must restore callsign from Cloud Firestore", "VIPER-7", deviceBState.authenticatedPilotCallsign)
        assertEquals("Device B must restore credits from Cloud Firestore", 18500L, deviceBState.credits)
    }

    @Test
    fun publicLeaderboard_syncsFromAuthoritativeProfile_readableUnauthenticatedTop5_blocksInflation() = runBlocking {
        val email = "ace_${UUID.randomUUID()}@test.com"
        val uid = signInTestUser(email)

        val service = WarNetCampaignService.createForTest(firestore, auth, databaseId)
        withTimeout(DEFAULT_TIMEOUT_MS) { service.syncFromCloud("HAWK-9").getOrThrow() }

        withTimeout(DEFAULT_TIMEOUT_MS) {
            service.repository.syncPublicLeaderboardEntry().getOrThrow()
        }

        // Spoofed score in /leaderboard MUST fail security rules
        var spoofError: FirebaseFirestoreException? = null
        try {
            withTimeout(DEFAULT_TIMEOUT_MS) {
                firestore.collection("leaderboard").document(uid).set(
                    mapOf(
                        "callsign" to "HAWK-9",
                        "highScore" to 99999999L,
                        "totalBarracksDestroyed" to 0L,
                        "hqClearedCount" to 0L,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
        } catch (e: Exception) {
            spoofError = e.unwrapFirestoreException()
        }
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, spoofError?.code)

        // Unauthenticated visitor CAN query Top 100 leaderboard sorted descending
        auth.signOut()
        val topSnap = withTimeout(DEFAULT_TIMEOUT_MS) {
            firestore.collection("leaderboard")
                .orderBy("highScore", Query.Direction.DESCENDING)
                .limit(100)
                .get()
                .await()
        }
        val records = topSnap.toObjects(LeaderboardRecord::class.java)
        val syncedEntry = records.firstOrNull { it.id == uid }
        assertTrue("Synced pilot must appear in public Top 100 query", syncedEntry != null)
        assertEquals("HAWK-9", syncedEntry!!.callsign)
        assertEquals(0L, syncedEntry.highScore)
        assertEquals(0L, syncedEntry.totalBarracksDestroyed)
        assertEquals(0L, syncedEntry.hqClearedCount)

        // Authenticated Endless score sync updates both users/{uid}.highScore and leaderboard/{uid}.highScore
        signInTestUser(email)
        val updatedScore = withTimeout(DEFAULT_TIMEOUT_MS) {
            service.syncHighScoreAndLeaderboard(199_630L, "HAWK-9").getOrThrow()
        }
        assertEquals(199_630L, updatedScore.highScore)

        val topAfterSync = withTimeout(DEFAULT_TIMEOUT_MS) {
            service.repository.getTopLeaderboardEntries(100L).getOrThrow()
        }
        val ranked = topAfterSync.firstOrNull { it.id == uid }
        assertTrue("Updated Endless score must be published to leaderboard", ranked != null)
        assertEquals(199_630L, ranked!!.highScore)
    }

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 10000L
    }
}
