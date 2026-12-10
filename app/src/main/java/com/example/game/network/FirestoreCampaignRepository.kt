package com.example.game.network

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class FirestoreCampaignRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        db = FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        ),
        auth = Firebase.auth
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    fun observeProfile(userId: String): Flow<UserCampaignProfile?> = flow {
        val uid = requireUserId()
        require(uid == userId) { "Cannot observe another user's profile" }
        val docRef = db.collection("users").document(uid)
        emitAll(
            docRef.snapshots()
                .map { snapshot ->
                    snapshot.toObject(
                        UserCampaignProfile::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(error, OperationType.GET, docRef.path)
                    }
                    throw error
                }
        )
    }

    suspend fun getProfileOnce(targetUserId: String? = null): Result<UserCampaignProfile?> {
        val uid = try {
            targetUserId ?: requireUserId()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val docRef = db.collection("users").document(uid)
        return try {
            val snap = docRef.get().await()
            Result.success(
                snap.toObject(
                    UserCampaignProfile::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun ensureUserProfile(callsign: String = "VIPER-7"): Result<UserCampaignProfile> {
        val uid = try {
            requireUserId()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val safeCallsign = callsign.trim()
            .ifBlank { "VIPER-7" }
            .take(32)
            .let { if (it.length < 2) it.padEnd(2, '7') else it }
        val docRef = db.collection("users").document(uid)
        return try {
            val snap = docRef.get().await()
            if (snap.exists()) {
                val existing = snap.toObject(
                    UserCampaignProfile::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                ) ?: UserCampaignProfile(userId = uid, callsign = safeCallsign)
                return Result.success(existing)
            }
            val payload = hashMapOf(
                "userId" to uid,
                "callsign" to safeCallsign,
                "credits" to 18500L,
                "highScore" to 0L,
                "humanDestroyedCount" to 0L,
                "orcDestroyedCount" to 0L,
                "dragonDestroyedCount" to 0L,
                "alienDestroyedCount" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(
                UserCampaignProfile(
                    userId = uid,
                    callsign = safeCallsign,
                    credits = 18500L,
                    highScore = 0L
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun syncPublicLeaderboardEntry(targetUserId: String? = null): Result<Unit> {
        val uid = try {
            targetUserId ?: requireUserId()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val userRef = db.collection("users").document(uid)
        val leaderboardRef = db.collection("leaderboard").document(uid)
        return try {
            val profileSnap = userRef.get().await()
            if (!profileSnap.exists()) {
                return Result.failure(IllegalStateException("User campaign profile does not exist for leaderboard sync."))
            }
            val profile = profileSnap.toObject(
                UserCampaignProfile::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ) ?: return Result.failure(IllegalStateException("Unable to deserialize user campaign profile."))

            val hqSnap = userRef.collection("hq_victories").get().await()
            val hqClearedCount = hqSnap.documents
                .mapNotNull {
                    it.getString("empire")?.takeIf { emp -> emp.isNotBlank() }
                        ?: it.id.takeIf { id -> id.isNotBlank() }
                }
                .distinct()
                .size
                .coerceIn(0, 4)
                .toLong()

            val totalBarracks = (
                profile.humanDestroyedCount +
                    profile.orcDestroyedCount +
                    profile.dragonDestroyedCount +
                    profile.alienDestroyedCount
                ).coerceIn(0L, 200L)

            val safeCallsign = if (profile.callsign.length in 2..32) {
                profile.callsign
            } else {
                profile.callsign.trim().ifBlank { "VIPER-7" }.take(32).padEnd(2, '7')
            }
            val payload = mapOf(
                "callsign" to safeCallsign,
                "highScore" to profile.highScore.coerceIn(0L, 100_000_000L),
                "totalBarracksDestroyed" to totalBarracks,
                "hqClearedCount" to hqClearedCount,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            leaderboardRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, leaderboardRef.path)
            Result.failure(e)
        }
    }

    suspend fun syncHighScoreAndLeaderboard(
        highScore: Long,
        callsign: String? = null,
        targetUserId: String? = null
    ): Result<Long> {
        val uid = try {
            targetUserId ?: requireUserId()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val safeCallsign = (callsign ?: "VIPER-7").trim()
            .ifBlank { "VIPER-7" }
            .take(32)
            .let { if (it.length < 2) it.padEnd(2, '7') else it }
        val userRef = db.collection("users").document(uid)
        return try {
            val profile = ensureUserProfile(safeCallsign).getOrThrow()
            val clampedTarget = highScore.coerceIn(0L, 100_000_000L)
            val effectiveHighScore = maxOf(profile.highScore, clampedTarget)
            if (effectiveHighScore > profile.highScore) {
                userRef.update(
                    mapOf(
                        "highScore" to effectiveHighScore,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            syncPublicLeaderboardEntry(uid).getOrThrow()
            Result.success(effectiveHighScore)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, userRef.path)
            Result.failure(e)
        }
    }

    suspend fun getTopLeaderboardEntries(limit: Long = 100L): Result<List<LeaderboardRecord>> {
        val safeLimit = limit.coerceIn(1L, 100L)
        return try {
            val snap = db.collection("leaderboard")
                .orderBy("highScore", Query.Direction.DESCENDING)
                .limit(safeLimit)
                .get()
                .await()
            val records = snap.documents.mapNotNull { doc ->
                doc.toObject(
                    LeaderboardRecord::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }
            Result.success(records)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, "leaderboard")
            Result.failure(e)
        }
    }
}
