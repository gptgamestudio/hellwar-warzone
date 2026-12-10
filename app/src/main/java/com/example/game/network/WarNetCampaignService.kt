package com.example.game.network

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

data class GlobalCampaignState(
    val authenticatedPilotCallsign: String = "VIPER-7",
    val authenticatedUserId: String = "",
    val credits: Long = 18500L,
    val highScore: Long = 0L,
    val isServerConnected: Boolean = false,
    val serverCluster: String = "CLOUD FIRESTORE",
    val syncErrorMessage: String? = null
)

/**
 * Cloud pilot profile & leaderboard sync service backed by Firebase Authentication (Google Sign-In)
 * and Google Cloud Firestore (named database from R.string.firestore_database_id).
 */
class WarNetCampaignService private constructor(
    val repository: FirestoreCampaignRepository,
    private val auth: FirebaseAuth = Firebase.auth,
    private val databaseId: String,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {

    var currentCallsign: String = "VIPER-7"
        private set

    private var profileCredits: Long = 18500L
    private var profileHighScore: Long = 0L
    private var activeObservedUid: String? = null
    private var observerJobs: MutableList<Job> = mutableListOf()

    private val _campaignState = MutableStateFlow(buildState(isConnected = false))
    val campaignState: StateFlow<GlobalCampaignState> = _campaignState.asStateFlow()

    companion object {
        @Volatile
        private var instance: WarNetCampaignService? = null

        fun getInstance(context: Context): WarNetCampaignService {
            return instance ?: synchronized(this) {
                val appContext = context.applicationContext
                val dbId = appContext.getString(R.string.firestore_database_id)
                val firestore = FirebaseFirestore.getInstance(dbId)
                val repo = FirestoreCampaignRepository(firestore, Firebase.auth)
                instance ?: WarNetCampaignService(
                    repository = repo,
                    auth = Firebase.auth,
                    databaseId = dbId
                ).also { instance = it }
            }
        }

        fun createForTest(
            firestore: FirebaseFirestore,
            auth: FirebaseAuth,
            databaseId: String = "test-db"
        ): WarNetCampaignService {
            return WarNetCampaignService(
                repository = FirestoreCampaignRepository(firestore, auth),
                auth = auth,
                databaseId = databaseId
            )
        }
    }

    /**
     * Attaches real-time Firestore profile listener ONLY for an authenticated Google user.
     * Never queries Firestore when auth.currentUser is null.
     */
    fun startObserving(userId: String, callsign: String = currentCallsign) {
        val signedInUid = auth.currentUser?.uid
        if (signedInUid == null || signedInUid != userId) {
            return
        }
        if (activeObservedUid == userId && observerJobs.any { it.isActive }) {
            return
        }

        stopObserving()
        activeObservedUid = userId
        currentCallsign = callsign.ifBlank { "VIPER-7" }.take(32)

        observerJobs += scope.launch {
            repository.ensureUserProfile(currentCallsign)
        }

        observerJobs += scope.launch {
            repository.observeProfile(userId)
                .catch { e ->
                    if (auth.currentUser?.uid == userId) {
                        _campaignState.value = buildState(isConnected = false, error = e.localizedMessage)
                    }
                }
                .collect { profile ->
                    if (profile != null) {
                        currentCallsign = profile.callsign.ifBlank { currentCallsign }
                        profileCredits = profile.credits
                        profileHighScore = profile.highScore
                        _campaignState.value = buildState(isConnected = true)
                    }
                }
        }
    }

    /**
     * Tears down all snapshot listeners and clears user-scoped session state on Sign-Out.
     */
    fun stopObserving() {
        observerJobs.forEach { it.cancel() }
        observerJobs.clear()
        activeObservedUid = null
        profileCredits = 18500L
        profileHighScore = 0L
        currentCallsign = "VIPER-7"
        _campaignState.value = buildState(isConnected = false)
    }

    /**
     * Performs a direct authenticated one-shot synchronization from Cloud Firestore.
     */
    suspend fun syncFromCloud(callsign: String = currentCallsign): Result<GlobalCampaignState> {
        auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Authentication required before syncing profile."))
        currentCallsign = callsign.ifBlank { currentCallsign }.take(32)

        val profileRes = repository.ensureUserProfile(currentCallsign)
        if (profileRes.isFailure) {
            return Result.failure(profileRes.exceptionOrNull()!!)
        }
        profileRes.getOrNull()?.let {
            currentCallsign = it.callsign
            profileCredits = it.credits
            profileHighScore = it.highScore
        }

        val state = buildState(isConnected = true)
        _campaignState.value = state
        return Result.success(state)
    }

    /**
     * Synchronizes the pilot's highest score into Cloud Firestore profile and public leaderboard.
     */
    suspend fun syncHighScoreAndLeaderboard(
        highScore: Long,
        callsign: String = currentCallsign
    ): Result<GlobalCampaignState> {
        auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Authentication required before syncing leaderboard."))
        val resolvedCallsign = callsign.ifBlank { currentCallsign }.take(32)
        currentCallsign = resolvedCallsign

        val syncRes = repository.syncHighScoreAndLeaderboard(
            highScore = highScore,
            callsign = resolvedCallsign
        )
        if (syncRes.isFailure) {
            return Result.failure(syncRes.exceptionOrNull()!!)
        }
        profileHighScore = maxOf(profileHighScore, syncRes.getOrDefault(profileHighScore))
        val state = buildState(isConnected = true)
        _campaignState.value = state
        return Result.success(state)
    }

    private fun buildState(isConnected: Boolean, error: String? = null): GlobalCampaignState {
        val uid = auth.currentUser?.uid.orEmpty()
        return GlobalCampaignState(
            authenticatedPilotCallsign = currentCallsign,
            authenticatedUserId = uid,
            credits = profileCredits,
            highScore = profileHighScore,
            isServerConnected = isConnected && uid.isNotEmpty(),
            serverCluster = "FIRESTORE/$databaseId",
            syncErrorMessage = error
        )
    }
}
