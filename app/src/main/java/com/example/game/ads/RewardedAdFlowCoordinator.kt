package com.example.game.ads

import com.example.game.network.AdContinueQuota
import com.example.game.network.CloudAuthorityRepository
import com.example.game.network.PreparedRewardSession
import com.example.game.network.RewardSettlementStatus
import com.example.game.network.RewardedSettlementOutcome
import com.google.firebase.functions.FirebaseFunctionsException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

interface RewardedAdBackendGateway {
    val currentUserId: String?
    suspend fun prepareSession(rewardType: String): Result<PreparedRewardSession>
    suspend fun awaitSettlement(nonceId: String): Result<RewardedSettlementOutcome>
    suspend fun syncProfileAfterSupplyDrop()
    suspend fun grantLocalFallbackSupplyDrop(amount: Int): Result<Int> =
        Result.failure(UnsupportedOperationException("Spark local fallback disabled"))
    suspend fun consumeLocalFallbackAdContinue(): Result<AdContinueQuota> =
        Result.failure(UnsupportedOperationException("Spark local fallback disabled"))
}

interface RewardedAdDisplayGateway {
    val canRequestAds: Boolean
    val isRewardedReady: Boolean
    fun ensureAdsLoaded()
    fun showRewardedAd(
        ssvUserId: String,
        ssvCustomData: String,
        onRewardEarned: (Int) -> Unit,
        onDismissedWithoutReward: () -> Unit,
        onUnavailable: () -> Unit
    )
}

/**
 * Coordinates SSV-backed rewarded ad sessions for Supply Airdrop (+1000 CR) and Continue (+5 Hearts):
 * - Enforces authentication, UMP consent, and loaded-ad preflight checks before creating an SSV nonce.
 * - Prevents duplicate/concurrent double-tap sessions via [inFlight].
 * - When [allowLocalFallbackOnMissingBackend] is enabled (Firebase Spark plan without Cloud Functions),
 *   still shows the real AdMob rewarded ad after consent and settles the reward locally upon completion.
 */
class RewardedAdFlowCoordinator(
    private val backend: RewardedAdBackendGateway,
    private val display: RewardedAdDisplayGateway,
    private val scope: CoroutineScope,
    private val allowLocalFallbackOnMissingBackend: Boolean = false
) {
    private val inFlight = AtomicBoolean(false)

    val isRequestInFlight: Boolean
        get() = inFlight.get()

    fun startSupplyDrop(
        onGranted: (Int) -> Unit,
        onStatus: (String) -> Unit
    ): Boolean {
        if (!inFlight.compareAndSet(false, true)) {
            onStatus("SUPPLY DROP ALREADY IN PROGRESS...")
            return false
        }

        val uid = backend.currentUserId
        if (uid.isNullOrBlank()) {
            inFlight.set(false)
            onStatus("GOOGLE SIGN-IN REQUIRED TO CLAIM SUPPLY DROP")
            return false
        }

        if (!display.canRequestAds) {
            inFlight.set(false)
            onStatus("AD CONSENT REQUIRED — CHECK PRIVACY SETTINGS")
            return false
        }

        if (!display.isRewardedReady) {
            display.ensureAdsLoaded()
            inFlight.set(false)
            onStatus("LOADING REWARDED AD... TRY AGAIN IN A MOMENT")
            return false
        }

        scope.launch {
            try {
                onStatus("PREPARING SUPPLY DROP AD...")
                val prep = backend.prepareSession("SUPPLY_DROP")
                val useLocalFallback: Boolean
                val ssvCustomData: String
                if (prep.isFailure) {
                    val err = prep.exceptionOrNull()
                    if (allowLocalFallbackOnMissingBackend && CloudAuthorityRepository.isBackendFunctionMissing(err)) {
                        useLocalFallback = true
                        ssvCustomData = "local_supply_drop_${System.currentTimeMillis()}"
                    } else {
                        inFlight.set(false)
                        onStatus(CloudAuthorityRepository.classifyCloudFunctionError(err))
                        return@launch
                    }
                } else {
                    useLocalFallback = false
                    ssvCustomData = prep.getOrThrow().nonceId
                }

                display.showRewardedAd(
                    ssvUserId = uid,
                    ssvCustomData = ssvCustomData,
                    onRewardEarned = {
                        onStatus(
                            if (useLocalFallback) {
                                "CONFIRMING SUPPLY DROP REWARD..."
                            } else {
                                "CONFIRMING SUPPLY DROP WITH CLOUD SERVER..."
                            }
                        )
                        scope.launch {
                            try {
                                if (useLocalFallback) {
                                    val localRes = backend.grantLocalFallbackSupplyDrop(AdMobManager.REWARDED_CREDITS_BONUS)
                                    val credited = localRes.getOrNull()
                                    if (credited != null && credited > 0) {
                                        onGranted(credited)
                                        onStatus("SUPPLY DROP CREDITED: +$credited CR")
                                    } else {
                                        onStatus("SUPPLY DROP ERROR — PLEASE RETRY")
                                    }
                                    return@launch
                                }

                                val settlementRes = backend.awaitSettlement(ssvCustomData)
                                val outcome = settlementRes.getOrNull()
                                when {
                                    outcome != null &&
                                        outcome.status == RewardSettlementStatus.VERIFIED_SETTLED &&
                                        outcome.settledCredits > 0 -> {
                                        backend.syncProfileAfterSupplyDrop()
                                        onGranted(outcome.settledCredits)
                                        onStatus("SUPPLY DROP CREDITED: +${outcome.settledCredits} CR")
                                    }
                                    settlementRes.isFailure -> {
                                        val err = settlementRes.exceptionOrNull()
                                        if (err is FirebaseFunctionsException &&
                                            (err.code == FirebaseFunctionsException.Code.NOT_FOUND ||
                                                err.code == FirebaseFunctionsException.Code.UNAUTHENTICATED)
                                        ) {
                                            onStatus(CloudAuthorityRepository.classifyCloudFunctionError(err))
                                        } else {
                                            onStatus("AD VERIFIED — SERVER SSV SETTLEMENT PENDING")
                                        }
                                    }
                                    outcome?.status == RewardSettlementStatus.PENDING_SSV -> {
                                        onStatus("AD VERIFIED — SERVER SSV SETTLEMENT PENDING")
                                    }
                                    outcome?.status == RewardSettlementStatus.EXPIRED -> {
                                        onStatus("SUPPLY DROP SESSION EXPIRED — TRY AGAIN")
                                    }
                                    else -> {
                                        onStatus("SUPPLY DROP REWARD NOT AUTHORIZED BY SERVER")
                                    }
                                }
                            } finally {
                                inFlight.set(false)
                            }
                        }
                    },
                    onDismissedWithoutReward = {
                        inFlight.set(false)
                        onStatus("WATCH FULL AD TO CLAIM +${AdMobManager.REWARDED_CREDITS_BONUS} CR")
                    },
                    onUnavailable = {
                        inFlight.set(false)
                        onStatus("LOADING REWARDED AD... TRY AGAIN IN A MOMENT")
                    }
                )
            } catch (c: CancellationException) {
                inFlight.set(false)
                throw c
            } catch (t: Throwable) {
                inFlight.set(false)
                onStatus(CloudAuthorityRepository.classifyCloudFunctionError(t))
            }
        }
        return true
    }

    fun startAdContinue(
        canWatchAdToContinue: Boolean,
        onContinued: () -> Unit,
        onStatus: (String) -> Unit
    ): Boolean {
        if (!canWatchAdToContinue) {
            onStatus("DAILY 10/10 CONTINUE LIMIT REACHED (RESETS IN 24H)")
            return false
        }

        if (!inFlight.compareAndSet(false, true)) {
            onStatus("CONTINUE AD ALREADY IN PROGRESS...")
            return false
        }

        val uid = backend.currentUserId
        if (uid.isNullOrBlank()) {
            inFlight.set(false)
            onStatus("GOOGLE SIGN-IN REQUIRED TO CONTINUE")
            return false
        }

        if (!display.canRequestAds) {
            inFlight.set(false)
            onStatus("AD CONSENT REQUIRED — CHECK PRIVACY SETTINGS")
            return false
        }

        if (!display.isRewardedReady) {
            display.ensureAdsLoaded()
            inFlight.set(false)
            onStatus("LOADING CONTINUE AD... TRY AGAIN IN A MOMENT")
            return false
        }

        scope.launch {
            try {
                onStatus("PREPARING CONTINUE AD...")
                val prep = backend.prepareSession("AD_CONTINUE")
                val useLocalFallback: Boolean
                val ssvCustomData: String
                if (prep.isFailure) {
                    val err = prep.exceptionOrNull()
                    if (allowLocalFallbackOnMissingBackend && CloudAuthorityRepository.isBackendFunctionMissing(err)) {
                        useLocalFallback = true
                        ssvCustomData = "local_ad_continue_${System.currentTimeMillis()}"
                    } else {
                        inFlight.set(false)
                        onStatus(CloudAuthorityRepository.classifyCloudFunctionError(err))
                        return@launch
                    }
                } else {
                    useLocalFallback = false
                    ssvCustomData = prep.getOrThrow().nonceId
                }

                display.showRewardedAd(
                    ssvUserId = uid,
                    ssvCustomData = ssvCustomData,
                    onRewardEarned = {
                        onStatus(
                            if (useLocalFallback) {
                                "RESTORING +5 MAIN HEARTS..."
                            } else {
                                "VERIFYING AD REWARD WITH CLOUD SERVER..."
                            }
                        )
                        scope.launch {
                            try {
                                if (useLocalFallback) {
                                    val quotaRes = backend.consumeLocalFallbackAdContinue()
                                    val quota = quotaRes.getOrNull()
                                    if (quota != null) {
                                        onContinued()
                                        onStatus("+5 MAIN HEARTS RESTORED! (${quota.remaining}/10 LEFT TODAY)")
                                    } else {
                                        onStatus("DAILY 10/10 CONTINUE LIMIT REACHED (RESETS IN 24H)")
                                    }
                                    return@launch
                                }

                                val settlementRes = backend.awaitSettlement(ssvCustomData)
                                val outcome = settlementRes.getOrNull()
                                when {
                                    outcome != null &&
                                        outcome.status == RewardSettlementStatus.VERIFIED_SETTLED &&
                                        outcome.continueGranted -> {
                                        onContinued()
                                        onStatus("+5 MAIN HEARTS RESTORED! (${outcome.adContinueRemaining}/10 LEFT TODAY)")
                                    }
                                    settlementRes.isFailure -> {
                                        val err = settlementRes.exceptionOrNull()
                                        if (err is FirebaseFunctionsException &&
                                            (err.code == FirebaseFunctionsException.Code.NOT_FOUND ||
                                                err.code == FirebaseFunctionsException.Code.UNAUTHENTICATED)
                                        ) {
                                            onStatus(CloudAuthorityRepository.classifyCloudFunctionError(err))
                                        } else {
                                            onStatus("AD WATCH RECORDED — WAITING FOR SERVER SSV CONFIRMATION")
                                        }
                                    }
                                    outcome?.status == RewardSettlementStatus.PENDING_SSV -> {
                                        onStatus("AD WATCH RECORDED — WAITING FOR SERVER SSV CONFIRMATION")
                                    }
                                    else -> {
                                        onStatus("CONTINUE REWARD NOT AUTHORIZED (${outcome?.status ?: "REJECTED"})")
                                    }
                                }
                            } finally {
                                inFlight.set(false)
                            }
                        }
                    },
                    onDismissedWithoutReward = {
                        inFlight.set(false)
                        onStatus("WATCH FULL AD TO CONTINUE WITH +5 HEARTS")
                    },
                    onUnavailable = {
                        inFlight.set(false)
                        onStatus("LOADING CONTINUE AD... TRY AGAIN IN A MOMENT")
                    }
                )
            } catch (c: CancellationException) {
                inFlight.set(false)
                throw c
            } catch (t: Throwable) {
                inFlight.set(false)
                onStatus(CloudAuthorityRepository.classifyCloudFunctionError(t))
            }
        }
        return true
    }
}
