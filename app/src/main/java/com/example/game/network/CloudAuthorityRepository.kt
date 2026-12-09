package com.example.game.network

import android.content.Context
import com.example.R
import com.example.game.model.EmpireType
import com.example.game.model.HelicopterClass
import com.example.game.model.HelicopterSkin
import com.example.game.model.HelicopterUpgrades
import com.example.game.ui.UpgradeType
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import com.google.firebase.functions.functions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.io.IOException
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

data class PreparedRewardSession(
    val nonceId: String,
    val rewardType: String,
    val creditsAmount: Int,
    val adContinueRemaining: Int
)

enum class RewardSettlementStatus {
    VERIFIED_SETTLED,
    PENDING_SSV,
    EXPIRED,
    REJECTED
}

data class RewardedSettlementOutcome(
    val nonceId: String,
    val status: RewardSettlementStatus,
    val rewardType: String,
    val settledCredits: Int,
    val continueGranted: Boolean,
    val availableCredits: Int,
    val adContinueUsedToday: Int,
    val adContinueRemaining: Int
)

data class EmpireEndlessCloudStats(
    val empire: EmpireType,
    val highestWave: Int = 0,
    val bestSurvivalScore: Int = 0,
    val totalWavesCompleted: Int = 0,
    val totalCreditsEarned: Int = 0,
    val totalKills: Int = 0,
    val bossesDefeated: Int = 0,
    val cycleKills: Int = 0
)

data class EndlessCloudStats(
    val highestWave: Int = 0,
    val bestSurvivalScore: Int = 0,
    val totalWavesCompleted: Int = 0,
    val totalEndlessCreditsEarned: Int = 0,
    val totalBossesDefeated: Int = 0,
    val empireStats: Map<EmpireType, EmpireEndlessCloudStats> = emptyMap()
)

data class EndlessWaveSettlementOutcome(
    val alreadyClaimed: Boolean,
    val waveNumber: Int,
    val empire: String,
    val nextEmpire: String,
    val creditsAwarded: Int,
    val scoreAwarded: Int,
    val newTotalCredits: Int,
    val sessionScore: Int,
    val highestWave: Int,
    val bestSurvivalScore: Int,
    val bossesDefeated: Int = 0,
    val cycleKills: Int = 0
)

data class CloudHangarUiState(
    val isLoadedFromCloud: Boolean = false,
    val isLocalFallbackActive: Boolean = false,
    val isSyncing: Boolean = false,
    val hangarState: HangarLocalState = HangarLocalState(),
    val adContinueUsedToday: Int = 0,
    val adContinueRemaining: Int = CampaignProgressionManager.MAX_DAILY_REWARDED_CONTINUES,
    val adContinueWindowStartMs: Long = 0L,
    val quarantineNotice: String? = null,
    val endlessStats: EndlessCloudStats = EndlessCloudStats()
) {
    fun toAdContinueQuota(nowMs: Long = System.currentTimeMillis()): AdContinueQuota {
        val expired = adContinueWindowStartMs > 0L &&
            (nowMs - adContinueWindowStartMs) >= CampaignProgressionManager.RESET_WINDOW_MS
        val effectiveUsed = if (expired) 0 else adContinueUsedToday
        val effectiveRemaining = (CampaignProgressionManager.MAX_DAILY_REWARDED_CONTINUES - effectiveUsed)
            .coerceIn(0, CampaignProgressionManager.MAX_DAILY_REWARDED_CONTINUES)
        val msUntilReset = if (!expired && adContinueWindowStartMs > 0L && effectiveUsed > 0) {
            (CampaignProgressionManager.RESET_WINDOW_MS - (nowMs - adContinueWindowStartMs)).coerceAtLeast(0L)
        } else {
            0L
        }
        return AdContinueQuota(
            usedToday = effectiveUsed,
            maxPer24Hours = CampaignProgressionManager.MAX_DAILY_REWARDED_CONTINUES,
            remaining = effectiveRemaining,
            msUntilReset = msUntilReset
        )
    }
}

/**
 * Cloud bridge for Hangar transactions, Endless wave settlement, and AdMob SSV verification.
 * Uses Firebase Cloud Functions when deployed (Blaze), and transparently falls back to verified
 * local/device persistence when Cloud Functions return NOT_FOUND / UNIMPLEMENTED (Firebase Spark plan).
 */
class CloudAuthorityRepository private constructor(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth,
    private val functions: FirebaseFunctions,
    private val localCache: HangarPersistenceManager,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private val _state = MutableStateFlow(CloudHangarUiState())
    val state: StateFlow<CloudHangarUiState> = _state.asStateFlow()

    private var activeUid: String? = null
    private var hangarListener: ListenerRegistration? = null
    private var quarantineListener: ListenerRegistration? = null
    private var endlessStatsListener: ListenerRegistration? = null
    private val migrationAttemptedForUid = AtomicBoolean(false)

    @Volatile
    private var sparkFallbackActive: Boolean = false

    private val localEndlessSessions = Collections.synchronizedMap(mutableMapOf<String, EmpireType>())
    private val localEndlessSettledWaves = Collections.synchronizedSet(mutableSetOf<String>())
    private val localEndlessSessionScores = Collections.synchronizedMap(mutableMapOf<String, Int>())

    fun startObserving(uid: String) {
        val signedIn = auth.currentUser?.uid
        if (signedIn == null || signedIn != uid) return
        if (activeUid == uid && hangarListener != null) return

        stopObserving()
        activeUid = uid
        migrationAttemptedForUid.set(false)
        val cached = localCache.loadState(uid)
        _state.value = CloudHangarUiState(
            isLoadedFromCloud = false,
            isLocalFallbackActive = sparkFallbackActive,
            isSyncing = !sparkFallbackActive,
            hangarState = cached
        )

        val hangarRef = db.collection("users").document(uid).collection("hangar").document("state")
        val quarantineRef = db.collection("migration_quarantine").document(uid)
        val endlessStatsRef = db.collection("users").document(uid).collection("endless").document("stats")

        hangarListener = hangarRef.addSnapshotListener { snapshot, error ->
            if (error != null) {
                SafeLog.w(
                    TAG,
                    "Cloud hangar snapshot error at ${SafeLog.sanitizeFirestorePath(hangarRef.path)}: ${SafeLog.safeThrowableSummary(error)}"
                )
                _state.value = _state.value.copy(isSyncing = false)
                return@addSnapshotListener
            }

            if (snapshot == null || !snapshot.exists()) {
                if (!sparkFallbackActive && migrationAttemptedForUid.compareAndSet(false, true)) {
                    scope.launch {
                        triggerInitialLegacyMigration(uid, localCache.loadState(uid))
                    }
                } else {
                    _state.value = _state.value.copy(isSyncing = false)
                }
                return@addSnapshotListener
            }

            sparkFallbackActive = false
            applyCloudSnapshot(uid, snapshot)
        }

        quarantineListener = quarantineRef.addSnapshotListener { snapshot, error ->
            if (error != null) {
                SafeLog.w(TAG, "Quarantine listener warning: ${SafeLog.safeThrowableSummary(error)}")
                return@addSnapshotListener
            }
            val notice = if (snapshot != null && snapshot.exists() && snapshot.getString("status") == "PENDING_REVIEW") {
                "Your legacy helicopters & upgrades were safely preserved while cloud balance reconciliation is under review."
            } else {
                null
            }
            _state.value = _state.value.copy(quarantineNotice = notice)
        }

        endlessStatsListener = endlessStatsRef.addSnapshotListener { snapshot, error ->
            if (error != null) {
                SafeLog.w(TAG, "Endless stats listener warning: ${SafeLog.safeThrowableSummary(error)}")
                return@addSnapshotListener
            }
            if (snapshot != null && snapshot.exists()) {
                val rawEmpireStats = snapshot.get("empireStats") as? Map<*, *>
                val parsedEmpires = buildMap<EmpireType, EmpireEndlessCloudStats> {
                    for (emp in EmpireType.entries) {
                        val rawEmp = rawEmpireStats?.get(emp.name) as? Map<*, *> ?: continue
                        put(
                            emp,
                            EmpireEndlessCloudStats(
                                empire = emp,
                                highestWave = ((rawEmp["highestWave"] as? Number)?.toInt() ?: 0).coerceAtLeast(0),
                                bestSurvivalScore = ((rawEmp["bestSurvivalScore"] as? Number)?.toInt() ?: 0).coerceAtLeast(0),
                                totalWavesCompleted = ((rawEmp["totalWavesCompleted"] as? Number)?.toInt() ?: 0).coerceAtLeast(0),
                                totalCreditsEarned = ((rawEmp["totalCreditsEarned"] as? Number)?.toInt() ?: 0).coerceAtLeast(0),
                                totalKills = ((rawEmp["totalKills"] as? Number)?.toInt() ?: 0).coerceAtLeast(0),
                                bossesDefeated = ((rawEmp["bossesDefeated"] as? Number)?.toInt() ?: 0).coerceAtLeast(0),
                                cycleKills = ((rawEmp["cycleKills"] as? Number)?.toInt() ?: 0).coerceIn(0, 100)
                            )
                        )
                    }
                }
                _state.value = _state.value.copy(
                    endlessStats = EndlessCloudStats(
                        highestWave = ((snapshot.get("highestWave") as? Number)?.toInt() ?: 0).coerceAtLeast(0),
                        bestSurvivalScore = ((snapshot.get("bestSurvivalScore") as? Number)?.toInt() ?: 0).coerceAtLeast(0),
                        totalWavesCompleted = ((snapshot.get("totalWavesCompleted") as? Number)?.toInt() ?: 0).coerceAtLeast(0),
                        totalEndlessCreditsEarned = ((snapshot.get("totalEndlessCreditsEarned") as? Number)?.toInt() ?: 0).coerceAtLeast(0),
                        totalBossesDefeated = ((snapshot.get("totalBossesDefeated") as? Number)?.toInt()
                            ?: parsedEmpires.values.sumOf { it.bossesDefeated }).coerceAtLeast(0),
                        empireStats = parsedEmpires
                    )
                )
            }
        }
    }

    fun stopObserving() {
        hangarListener?.remove()
        hangarListener = null
        quarantineListener?.remove()
        quarantineListener = null
        endlessStatsListener?.remove()
        endlessStatsListener = null
        activeUid = null
        migrationAttemptedForUid.set(false)
        localEndlessSessions.clear()
        localEndlessSettledWaves.clear()
        localEndlessSessionScores.clear()
        _state.value = CloudHangarUiState()
    }

    private suspend fun triggerInitialLegacyMigration(uid: String, legacyLocal: HangarLocalState) {
        val payload = hashMapOf(
            "creditsSpent" to legacyLocal.creditsSpent,
            "selectedHelicopterClass" to legacyLocal.selectedHelicopterClass.name,
            "selectedSkin" to legacyLocal.selectedSkin.name,
            "unlockedHelicopters" to legacyLocal.unlockedHelicopters.toList(),
            "upgradesByClass" to legacyLocal.upgradesByClass.mapValues { (_, up) ->
                hashMapOf(
                    "engineLevel" to up.engineLevel,
                    "armorLevel" to up.armorLevel,
                    "weaponLevel" to up.weaponLevel,
                    "defenseLevel" to up.defenseLevel,
                    "radarLevel" to up.radarLevel
                )
            }
        )
        for (attempt in 0..1) {
            try {
                val result = functions.getHttpsCallable("migrateLegacyHangar").call(payload).await()
                val data = result.data as? Map<*, *>
                val hangarMap = data?.get("hangar") as? Map<*, *>
                if (hangarMap != null) {
                    applyCallableHangarMap(uid, hangarMap)
                } else {
                    _state.value = _state.value.copy(isSyncing = false)
                }
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isBackendFunctionMissing(e)) {
                    activateSparkFallback(uid)
                    return
                }
                val isProfileNotReady = e is FirebaseFunctionsException &&
                    e.code == FirebaseFunctionsException.Code.FAILED_PRECONDITION
                if (isProfileNotReady && attempt == 0) {
                    delay(1200L)
                    continue
                }
                if (isProfileNotReady) {
                    migrationAttemptedForUid.set(false)
                }
                SafeLog.w(TAG, "Legacy hangar migration deferred (${SafeLog.safeThrowableSummary(e)})")
                _state.value = _state.value.copy(isSyncing = false)
                return
            }
        }
    }

    suspend fun unlockHelicopter(
        heloClass: HelicopterClass,
        grossCloudCredits: Int = 18_500
    ): Result<String> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Google Sign-In required"))
        if (sparkFallbackActive) {
            return executeLocalUnlock(uid, heloClass, grossCloudCredits)
        }
        return try {
            _state.value = _state.value.copy(isSyncing = true)
            val result = functions.getHttpsCallable("unlockHelicopter")
                .call(hashMapOf("helicopterId" to heloClass.id))
                .await()
            val map = result.data as? Map<*, *>
            if (map != null) {
                applyCallableHangarMap(uid, map)
            }
            Result.success("PURCHASE VALIDATED: ${heloClass.title} UNLOCKED!")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isBackendFunctionMissing(e)) {
                activateSparkFallback(uid)
                return executeLocalUnlock(uid, heloClass, grossCloudCredits)
            }
            _state.value = _state.value.copy(isSyncing = false)
            SafeLog.w(TAG, "unlockHelicopter failed (${SafeLog.safeThrowableSummary(e)})")
            Result.failure(e)
        }
    }

    private fun executeLocalUnlock(
        uid: String,
        heloClass: HelicopterClass,
        grossCloudCredits: Int
    ): Result<String> {
        val localRes = localCache.unlockHelicopterLocal(uid, heloClass, grossCloudCredits)
        return localRes.fold(
            onSuccess = { updated ->
                _state.value = _state.value.copy(
                    isLocalFallbackActive = true,
                    isSyncing = false,
                    hangarState = updated
                )
                Result.success("PURCHASE VALIDATED: ${heloClass.title} UNLOCKED!")
            },
            onFailure = { err ->
                _state.value = _state.value.copy(isSyncing = false)
                Result.failure(err)
            }
        )
    }

    suspend fun upgradeComponent(
        heloClass: HelicopterClass,
        category: UpgradeType,
        grossCloudCredits: Int = 18_500
    ): Result<String> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Google Sign-In required"))
        if (sparkFallbackActive) {
            return executeLocalUpgrade(uid, heloClass, category, grossCloudCredits)
        }
        return try {
            _state.value = _state.value.copy(isSyncing = true)
            val result = functions.getHttpsCallable("upgradeHelicopterComponent")
                .call(
                    hashMapOf(
                        "helicopterId" to heloClass.id,
                        "category" to category.name
                    )
                )
                .await()
            val map = result.data as? Map<*, *>
            if (map != null) {
                applyCallableHangarMap(uid, map)
            }
            Result.success("UPGRADE INSTALLED: ${category.name} SYNCED TO CLOUD")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isBackendFunctionMissing(e)) {
                activateSparkFallback(uid)
                return executeLocalUpgrade(uid, heloClass, category, grossCloudCredits)
            }
            _state.value = _state.value.copy(isSyncing = false)
            SafeLog.w(TAG, "upgradeComponent failed (${SafeLog.safeThrowableSummary(e)})")
            Result.failure(e)
        }
    }

    private fun executeLocalUpgrade(
        uid: String,
        heloClass: HelicopterClass,
        category: UpgradeType,
        grossCloudCredits: Int
    ): Result<String> {
        val localRes = localCache.upgradeComponentLocal(uid, heloClass, category, grossCloudCredits)
        return localRes.fold(
            onSuccess = { (updated, nextLevel) ->
                _state.value = _state.value.copy(
                    isLocalFallbackActive = true,
                    isSyncing = false,
                    hangarState = updated
                )
                Result.success("UPGRADE INSTALLED: ${category.name} LEVEL $nextLevel")
            },
            onFailure = { err ->
                _state.value = _state.value.copy(isSyncing = false)
                Result.failure(err)
            }
        )
    }

    suspend fun equipLoadout(heloClass: HelicopterClass, skin: HelicopterSkin): Result<String> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Google Sign-In required"))
        if (sparkFallbackActive) {
            return executeLocalEquip(uid, heloClass, skin)
        }
        return try {
            _state.value = _state.value.copy(isSyncing = true)
            val result = functions.getHttpsCallable("equipLoadout")
                .call(
                    hashMapOf(
                        "helicopterId" to heloClass.id,
                        "skin" to skin.name
                    )
                )
                .await()
            val map = result.data as? Map<*, *>
            if (map != null) {
                applyCallableHangarMap(uid, map)
            }
            Result.success("LOADOUT CONFIRMED: ${heloClass.title} (${skin.label.uppercase()})")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isBackendFunctionMissing(e)) {
                activateSparkFallback(uid)
                return executeLocalEquip(uid, heloClass, skin)
            }
            _state.value = _state.value.copy(isSyncing = false)
            SafeLog.w(TAG, "equipLoadout failed (${SafeLog.safeThrowableSummary(e)})")
            Result.failure(e)
        }
    }

    private fun executeLocalEquip(
        uid: String,
        heloClass: HelicopterClass,
        skin: HelicopterSkin
    ): Result<String> {
        val localRes = localCache.equipLoadoutLocal(uid, heloClass, skin)
        return localRes.fold(
            onSuccess = { updated ->
                _state.value = _state.value.copy(
                    isLocalFallbackActive = true,
                    isSyncing = false,
                    hangarState = updated
                )
                Result.success("LOADOUT CONFIRMED: ${heloClass.title} (${skin.label.uppercase()})")
            },
            onFailure = { err ->
                _state.value = _state.value.copy(isSyncing = false)
                Result.failure(err)
            }
        )
    }

    suspend fun startEndlessSession(empire: EmpireType = EmpireType.DRAGON): Result<String> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Google Sign-In required"))
        if (sparkFallbackActive) {
            return Result.success(createLocalEndlessSession(empire))
        }
        return try {
            val result = functions.getHttpsCallable("startEndlessSession")
                .call(hashMapOf("empire" to empire.name))
                .await()
            val map = result.data as? Map<*, *>
                ?: return Result.failure(IllegalStateException("Empty endless session response"))
            val sessionId = (map["sessionId"] as? String)?.takeIf { it.isNotBlank() }
                ?: return Result.failure(IllegalStateException("Missing endless sessionId"))
            Result.success(sessionId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isBackendFunctionMissing(e)) {
                activateSparkFallback(uid)
                return Result.success(createLocalEndlessSession(empire))
            }
            SafeLog.w(TAG, "startEndlessSession failed (${SafeLog.safeThrowableSummary(e)})")
            Result.failure(e)
        }
    }

    private fun createLocalEndlessSession(empire: EmpireType): String {
        val sid = "local_${empire.name.lowercase()}_${System.currentTimeMillis()}"
        localEndlessSessions[sid] = empire
        localEndlessSessionScores[sid] = 0
        return sid
    }

    suspend fun claimEndlessWaveCompletion(
        sessionId: String,
        waveNumber: Int,
        waveKills: Int,
        currentTotalCredits: Int = 18_500,
        cycleKills: Int? = null,
        bossesDefeated: Int? = null
    ): Result<EndlessWaveSettlementOutcome> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Google Sign-In required"))
        if (sparkFallbackActive || sessionId.startsWith("local_")) {
            return Result.success(
                settleLocalEndlessWave(
                    uid = uid,
                    sessionId = sessionId,
                    waveNumber = waveNumber,
                    waveKills = waveKills,
                    currentTotalCredits = currentTotalCredits,
                    reportedCycleKills = cycleKills,
                    reportedBossesDefeated = bossesDefeated
                )
            )
        }
        return try {
            val payload = hashMapOf<String, Any>(
                "sessionId" to sessionId,
                "waveNumber" to waveNumber,
                "waveKills" to waveKills
            )
            if (cycleKills != null) payload["cycleKills"] = cycleKills.coerceIn(0, 100)
            if (bossesDefeated != null) payload["bossesDefeated"] = bossesDefeated.coerceAtLeast(0)

            val result = functions.getHttpsCallable("claimEndlessWaveCompletion")
                .call(payload)
                .await()
            val map = result.data as? Map<*, *>
                ?: return Result.failure(IllegalStateException("Empty endless wave response"))
            val outcome = EndlessWaveSettlementOutcome(
                alreadyClaimed = (map["alreadyClaimed"] as? Boolean) ?: false,
                waveNumber = (map["waveNumber"] as? Number)?.toInt() ?: waveNumber,
                empire = (map["empire"] as? String) ?: "DRAGON",
                nextEmpire = (map["nextEmpire"] as? String) ?: "DRAGON",
                creditsAwarded = (map["creditsAwarded"] as? Number)?.toInt() ?: 0,
                scoreAwarded = (map["scoreAwarded"] as? Number)?.toInt() ?: 0,
                newTotalCredits = (map["newTotalCredits"] as? Number)?.toInt() ?: 0,
                sessionScore = (map["sessionScore"] as? Number)?.toInt() ?: 0,
                highestWave = (map["highestWave"] as? Number)?.toInt() ?: waveNumber,
                bestSurvivalScore = (map["bestSurvivalScore"] as? Number)?.toInt() ?: 0,
                bossesDefeated = (map["bossesDefeated"] as? Number)?.toInt() ?: (bossesDefeated ?: 0),
                cycleKills = (map["cycleKills"] as? Number)?.toInt() ?: (cycleKills ?: 0)
            )
            applySettledWaveStatsToState(outcome, waveKills)
            Result.success(outcome)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isBackendFunctionMissing(e)) {
                activateSparkFallback(uid)
                return Result.success(
                    settleLocalEndlessWave(
                        uid = uid,
                        sessionId = sessionId,
                        waveNumber = waveNumber,
                        waveKills = waveKills,
                        currentTotalCredits = currentTotalCredits,
                        reportedCycleKills = cycleKills,
                        reportedBossesDefeated = bossesDefeated
                    )
                )
            }
            SafeLog.w(TAG, "claimEndlessWaveCompletion failed (${SafeLog.safeThrowableSummary(e)})")
            Result.failure(e)
        }
    }

    private fun settleLocalEndlessWave(
        uid: String,
        sessionId: String,
        waveNumber: Int,
        waveKills: Int,
        currentTotalCredits: Int,
        reportedCycleKills: Int? = null,
        reportedBossesDefeated: Int? = null
    ): EndlessWaveSettlementOutcome {
        val empire = localEndlessSessions[sessionId]
            ?: EmpireType.entries.find { sessionId.contains("_${it.name.lowercase()}_") }
            ?: EmpireType.DRAGON
        val dedupeKey = "${uid}_${sessionId}_W$waveNumber"
        val prevSessionScore = localEndlessSessionScores[sessionId] ?: 0
        val prevStats = _state.value.endlessStats
        val prevEmpStats = prevStats.empireStats[empire]

        if (!localEndlessSettledWaves.add(dedupeKey)) {
            return EndlessWaveSettlementOutcome(
                alreadyClaimed = true,
                waveNumber = waveNumber,
                empire = empire.name,
                nextEmpire = empire.name,
                creditsAwarded = 0,
                scoreAwarded = 0,
                newTotalCredits = currentTotalCredits,
                sessionScore = prevSessionScore,
                highestWave = maxOf(prevStats.highestWave, waveNumber),
                bestSurvivalScore = maxOf(prevStats.bestSurvivalScore, prevSessionScore),
                bossesDefeated = maxOf(prevEmpStats?.bossesDefeated ?: 0, reportedBossesDefeated ?: 0),
                cycleKills = reportedCycleKills ?: (prevEmpStats?.cycleKills ?: 0)
            )
        }

        val safeWave = waveNumber.coerceIn(1, 1000)
        val safeKills = waveKills.coerceIn(0, 40)
        val creditsAwarded = 150 + (safeWave - 1).coerceAtMost(25) * 35
        val scoreAwarded = 500 + safeWave * 250 + safeKills * 200
        val nextSessionScore = prevSessionScore + scoreAwarded
        localEndlessSessionScores[sessionId] = nextSessionScore

        val updatedHangar = localCache.addLocalBonusCredits(uid, creditsAwarded)
        val resolvedBosses = maxOf(prevEmpStats?.bossesDefeated ?: 0, reportedBossesDefeated ?: 0)
        val resolvedCycleKills = (reportedCycleKills ?: (((prevEmpStats?.totalKills ?: 0) + safeKills) % 100)).coerceIn(0, 100)
        val outcome = EndlessWaveSettlementOutcome(
            alreadyClaimed = false,
            waveNumber = safeWave,
            empire = empire.name,
            nextEmpire = empire.name,
            creditsAwarded = creditsAwarded,
            scoreAwarded = scoreAwarded,
            newTotalCredits = currentTotalCredits + creditsAwarded,
            sessionScore = nextSessionScore,
            highestWave = maxOf(prevStats.highestWave, safeWave),
            bestSurvivalScore = maxOf(prevStats.bestSurvivalScore, nextSessionScore),
            bossesDefeated = resolvedBosses,
            cycleKills = resolvedCycleKills
        )
        _state.value = _state.value.copy(
            isLocalFallbackActive = true,
            hangarState = updatedHangar
        )
        applySettledWaveStatsToState(outcome, safeKills)
        return outcome
    }

    private fun applySettledWaveStatsToState(
        outcome: EndlessWaveSettlementOutcome,
        waveKills: Int
    ) {
        val prevStats = _state.value.endlessStats
        val settledEmpire = EmpireType.entries.find { it.name == outcome.empire } ?: EmpireType.DRAGON
        val updatedEmpireStats = prevStats.empireStats.toMutableMap()
        val prevEmp = updatedEmpireStats[settledEmpire] ?: EmpireEndlessCloudStats(empire = settledEmpire)
        if (!outcome.alreadyClaimed) {
            updatedEmpireStats[settledEmpire] = prevEmp.copy(
                highestWave = maxOf(prevEmp.highestWave, outcome.waveNumber),
                bestSurvivalScore = maxOf(prevEmp.bestSurvivalScore, outcome.sessionScore),
                totalWavesCompleted = prevEmp.totalWavesCompleted + 1,
                totalCreditsEarned = prevEmp.totalCreditsEarned + outcome.creditsAwarded,
                totalKills = prevEmp.totalKills + waveKills.coerceAtLeast(0),
                bossesDefeated = maxOf(prevEmp.bossesDefeated, outcome.bossesDefeated),
                cycleKills = outcome.cycleKills.coerceIn(0, 100)
            )
        }
        val summedBosses = updatedEmpireStats.values.sumOf { it.bossesDefeated }
        _state.value = _state.value.copy(
            endlessStats = prevStats.copy(
                highestWave = maxOf(prevStats.highestWave, outcome.highestWave),
                bestSurvivalScore = maxOf(prevStats.bestSurvivalScore, outcome.bestSurvivalScore),
                totalWavesCompleted = if (outcome.alreadyClaimed) prevStats.totalWavesCompleted else prevStats.totalWavesCompleted + 1,
                totalEndlessCreditsEarned = prevStats.totalEndlessCreditsEarned + outcome.creditsAwarded,
                totalBossesDefeated = maxOf(prevStats.totalBossesDefeated, summedBosses),
                empireStats = updatedEmpireStats
            )
        )
    }

    fun recordLocalSupplyDropCredits(amount: Int, fallbackUid: String? = null): Int {
        val uid = auth.currentUser?.uid ?: fallbackUid ?: return 0
        val safeAmount = amount.coerceAtLeast(0)
        if (safeAmount == 0) return 0
        val updated = localCache.addLocalBonusCredits(uid, safeAmount)
        sparkFallbackActive = true
        _state.value = _state.value.copy(
            isLocalFallbackActive = true,
            isSyncing = false,
            hangarState = updated
        )
        return safeAmount
    }

    suspend fun prepareRewardedSession(rewardType: String): Result<PreparedRewardSession> {
        auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Google Sign-In required"))
        return try {
            val result = functions.getHttpsCallable("prepareRewardedSession")
                .call(hashMapOf("rewardType" to rewardType))
                .await()
            val map = result.data as? Map<*, *>
                ?: return Result.failure(IllegalStateException("Empty reward session response"))
            val nonceId = map["nonceId"] as? String
                ?: return Result.failure(IllegalStateException("Missing SSV nonce"))
            Result.success(
                PreparedRewardSession(
                    nonceId = nonceId,
                    rewardType = (map["rewardType"] as? String) ?: rewardType,
                    creditsAmount = (map["creditsAmount"] as? Number)?.toInt() ?: 0,
                    adContinueRemaining = (map["adContinueRemaining"] as? Number)?.toInt()
                        ?: CampaignProgressionManager.MAX_DAILY_REWARDED_CONTINUES
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isBackendFunctionMissing(e)) {
                sparkFallbackActive = true
                activeUid?.let { activateSparkFallback(it) }
            }
            SafeLog.w(TAG, "prepareRewardedSession failed (${SafeLog.safeThrowableSummary(e)})")
            Result.failure(e)
        }
    }

    /**
     * Polls backend SSV settlement ledger strictly without authorizing rewards client-side.
     */
    suspend fun awaitRewardedSettlement(
        nonceId: String,
        maxAttempts: Int = 8,
        pollIntervalMs: Long = 750L
    ): Result<RewardedSettlementOutcome> {
        auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Google Sign-In required"))
        var lastOutcome: RewardedSettlementOutcome? = null
        repeat(maxAttempts.coerceAtLeast(1)) { attempt ->
            try {
                val res = functions.getHttpsCallable("claimRewardedOutcome")
                    .call(hashMapOf("nonceId" to nonceId))
                    .await()
                val map = res.data as? Map<*, *>
                if (map != null) {
                    val outcome = parseOutcomeMap(nonceId, map)
                    lastOutcome = outcome
                    if (outcome.status == RewardSettlementStatus.VERIFIED_SETTLED) {
                        _state.value = _state.value.copy(
                            adContinueUsedToday = outcome.adContinueUsedToday,
                            adContinueRemaining = outcome.adContinueRemaining
                        )
                        return Result.success(outcome)
                    }
                    if (outcome.status == RewardSettlementStatus.EXPIRED ||
                        outcome.status == RewardSettlementStatus.REJECTED
                    ) {
                        return Result.success(outcome)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SafeLog.w(TAG, "claimRewardedOutcome poll failed (${SafeLog.safeThrowableSummary(e)})")
                if (attempt == maxAttempts - 1) {
                    return Result.failure(e)
                }
            }
            if (attempt < maxAttempts - 1) {
                delay(pollIntervalMs)
            }
        }
        return lastOutcome?.let { Result.success(it) }
            ?: Result.failure(IllegalStateException("Reward settlement still pending"))
    }

    private fun activateSparkFallback(uid: String) {
        sparkFallbackActive = true
        val cached = localCache.loadState(uid)
        _state.value = _state.value.copy(
            isLocalFallbackActive = true,
            isSyncing = false,
            hangarState = cached
        )
    }

    private fun parseOutcomeMap(nonceId: String, map: Map<*, *>): RewardedSettlementOutcome {
        val rawStatus = (map["status"] as? String).orEmpty()
        val status = runCatching { RewardSettlementStatus.valueOf(rawStatus) }
            .getOrDefault(RewardSettlementStatus.PENDING_SSV)
        return RewardedSettlementOutcome(
            nonceId = nonceId,
            status = status,
            rewardType = (map["rewardType"] as? String).orEmpty(),
            settledCredits = (map["settledCredits"] as? Number)?.toInt() ?: 0,
            continueGranted = (map["continueGranted"] as? Boolean) ?: false,
            availableCredits = (map["availableCredits"] as? Number)?.toInt() ?: 0,
            adContinueUsedToday = (map["adContinueUsedToday"] as? Number)?.toInt() ?: 0,
            adContinueRemaining = (map["adContinueRemaining"] as? Number)?.toInt()
                ?: CampaignProgressionManager.MAX_DAILY_REWARDED_CONTINUES
        )
    }

    private fun applyCloudSnapshot(uid: String, snapshot: DocumentSnapshot) {
        val rawMap = snapshot.data ?: return
        applyCallableHangarMap(uid, rawMap)
    }

    private fun applyCallableHangarMap(uid: String, raw: Map<*, *>) {
        val spent = ((raw["creditsSpentCloud"] as? Number)?.toInt() ?: 0).coerceAtLeast(0)
        val className = raw["selectedHelicopterClass"] as? String
        val selectedClass = HelicopterClass.entries.find { it.name == className } ?: HelicopterClass.SCOUT
        val skinName = raw["selectedSkin"] as? String
        val selectedSkin = HelicopterSkin.entries.find { it.name == skinName } ?: HelicopterSkin.TACTICAL_BLACK

        val unlocked = mutableSetOf(HelicopterClass.SCOUT.id)
        val rawUnlocked = raw["unlockedHelicopters"] as? List<*>
        rawUnlocked?.forEach { item ->
            val id = item as? String
            if (!id.isNullOrBlank()) unlocked.add(id)
        }

        val rawUpgrades = raw["upgradesByClass"] as? Map<*, *>
        val upgradesMap = HelicopterClass.entries.associate { helo ->
            val obj = rawUpgrades?.get(helo.id) as? Map<*, *>
            helo.id to HelicopterUpgrades(
                engineLevel = ((obj?.get("engineLevel") as? Number)?.toInt() ?: 1).coerceIn(1, 5),
                armorLevel = ((obj?.get("armorLevel") as? Number)?.toInt() ?: 1).coerceIn(1, 5),
                weaponLevel = ((obj?.get("weaponLevel") as? Number)?.toInt() ?: 1).coerceIn(1, 5),
                defenseLevel = ((obj?.get("defenseLevel") as? Number)?.toInt() ?: 1).coerceIn(1, 5),
                radarLevel = ((obj?.get("radarLevel") as? Number)?.toInt() ?: 1).coerceIn(1, 5)
            )
        }

        val existingLocalBonus = localCache.loadState(uid).localBonusCredits.coerceAtLeast(0)
        val nextHangar = HangarLocalState(
            creditsSpent = spent,
            localBonusCredits = existingLocalBonus,
            selectedHelicopterClass = selectedClass,
            selectedSkin = selectedSkin,
            unlockedHelicopters = unlocked,
            upgradesByClass = upgradesMap
        )
        localCache.saveState(uid, nextHangar)

        val usedToday = ((raw["adContinueUsedToday"] as? Number)?.toInt() ?: 0)
            .coerceIn(0, CampaignProgressionManager.MAX_DAILY_REWARDED_CONTINUES)
        val windowStart = ((raw["adContinueWindowStartMs"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
        val remaining = ((raw["adContinueRemaining"] as? Number)?.toInt()
            ?: (CampaignProgressionManager.MAX_DAILY_REWARDED_CONTINUES - usedToday))
            .coerceIn(0, CampaignProgressionManager.MAX_DAILY_REWARDED_CONTINUES)
        val qStatus = raw["quarantineStatus"] as? String

        _state.value = _state.value.copy(
            isLoadedFromCloud = true,
            isLocalFallbackActive = false,
            isSyncing = false,
            hangarState = nextHangar,
            adContinueUsedToday = usedToday,
            adContinueRemaining = remaining,
            adContinueWindowStartMs = windowStart,
            quarantineNotice = when (qStatus) {
                "PENDING_REVIEW" -> "Your legacy helicopters & upgrades were safely preserved while cloud balance reconciliation is under review."
                "RESOLVED", "NONE" -> null
                else -> _state.value.quarantineNotice
            }
        )
    }

    companion object {
        private const val TAG = "CloudAuthorityRepo"
        private const val FUNCTIONS_REGION = "us-central1"

        @Volatile
        private var instance: CloudAuthorityRepository? = null

        fun getInstance(context: Context): CloudAuthorityRepository {
            return instance ?: synchronized(this) {
                val appContext = context.applicationContext
                val dbId = appContext.getString(R.string.firestore_database_id)
                instance ?: CloudAuthorityRepository(
                    db = FirebaseFirestore.getInstance(dbId),
                    auth = Firebase.auth,
                    functions = Firebase.functions(FUNCTIONS_REGION),
                    localCache = HangarPersistenceManager.getInstance(appContext)
                ).also { instance = it }
            }
        }

        fun isBackendFunctionMissing(throwable: Throwable?): Boolean {
            if (throwable == null) return false
            if (throwable is FirebaseFunctionsException) {
                return throwable.code == FirebaseFunctionsException.Code.NOT_FOUND ||
                    throwable.code == FirebaseFunctionsException.Code.UNIMPLEMENTED
            }
            val msg = throwable.message.orEmpty()
            return msg.contains("NOT_FOUND", ignoreCase = true) ||
                msg.contains("UNIMPLEMENTED", ignoreCase = true)
        }

        fun classifyCloudFunctionError(throwable: Throwable?): String {
            if (throwable == null) return "CLOUD TRANSACTION ERROR — PLEASE RETRY"
            if (throwable is FirebaseFunctionsException) {
                val cleanMsg = SafeLog.redactText(throwable.message).trim()
                return when (throwable.code) {
                    FirebaseFunctionsException.Code.NOT_FOUND ->
                        "CLOUD FUNCTION NOT DEPLOYED (NOT_FOUND) — BACKEND DEPLOYMENT REQUIRED"
                    FirebaseFunctionsException.Code.UNAUTHENTICATED ->
                        "GOOGLE SIGN-IN REQUIRED — RE-AUTHENTICATE TO CONTINUE"
                    FirebaseFunctionsException.Code.PERMISSION_DENIED ->
                        "CLOUD PERMISSION DENIED — ACCOUNT VERIFICATION FAILED"
                    FirebaseFunctionsException.Code.RESOURCE_EXHAUSTED ->
                        if (cleanMsg.contains("limit", ignoreCase = true)) {
                            "DAILY 10/10 CONTINUE LIMIT REACHED (RESETS IN 24H)"
                        } else {
                            "CLOUD RATE LIMIT REACHED — TRY AGAIN SHORTLY"
                        }
                    FirebaseFunctionsException.Code.FAILED_PRECONDITION ->
                        when {
                            cleanMsg.contains("Insufficient", ignoreCase = true) ||
                                cleanMsg.contains("locked", ignoreCase = true) ||
                                cleanMsg.contains("maximum", ignoreCase = true) ||
                                cleanMsg.contains("initialized", ignoreCase = true) ->
                                cleanMsg.uppercase()
                            else -> "CLOUD PRECONDITION FAILED — SYNC AND RETRY"
                        }
                    FirebaseFunctionsException.Code.INVALID_ARGUMENT ->
                        "INVALID CLOUD REQUEST PARAMETERS"
                    FirebaseFunctionsException.Code.UNAVAILABLE,
                    FirebaseFunctionsException.Code.DEADLINE_EXCEEDED ->
                        "CLOUD SERVER UNREACHABLE — CHECK CONNECTION"
                    else ->
                        "CLOUD TRANSACTION ERROR (${throwable.code.name}) — PLEASE RETRY"
                }
            }
            if (throwable is IOException) {
                return "NETWORK CONNECTION INTERRUPTED — CHECK CONNECTION"
            }
            val summary = SafeLog.safeThrowableSummary(throwable)
            return when {
                summary.contains("Google Sign-In required", ignoreCase = true) ->
                    "GOOGLE SIGN-IN REQUIRED — RE-AUTHENTICATE TO CONTINUE"
                summary.contains("NOT_FOUND", ignoreCase = true) ->
                    "CLOUD FUNCTION NOT DEPLOYED (NOT_FOUND) — BACKEND DEPLOYMENT REQUIRED"
                else -> summary
            }
        }
    }
}
