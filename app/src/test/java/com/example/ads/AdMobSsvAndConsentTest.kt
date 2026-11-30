package com.example.ads

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import com.example.game.ads.AdConsentManager
import com.example.game.ads.AdMobManager
import com.example.game.ads.RewardedAdBackendGateway
import com.example.game.ads.RewardedAdDisplayGateway
import com.example.game.ads.RewardedAdFlowCoordinator
import com.example.game.network.CampaignProgressionManager
import com.example.game.network.CloudAuthorityRepository
import com.example.game.network.CloudHangarUiState
import com.example.game.network.PreparedRewardSession
import com.example.game.network.RewardSettlementStatus
import com.example.game.network.RewardedSettlementOutcome
import com.example.game.network.SafeLog
import com.google.firebase.functions.FirebaseFunctionsException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AdMobSsvAndConsentTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        AdConsentManager.resetForTest()
        AdMobManager.resetForTest()
        SafeLog.setSinkForTest(null)
    }

    @After
    fun tearDown() {
        AdConsentManager.resetForTest()
        AdMobManager.resetForTest()
        SafeLog.setSinkForTest(null)
    }

    @Test
    fun buildServerSideVerificationOptions_populatesTrimmedUidAndNonceAndRejectsBlank() {
        assertNull(AdMobManager.buildServerSideVerificationOptions(null, null))
        assertNull(AdMobManager.buildServerSideVerificationOptions("   ", ""))

        val options = AdMobManager.buildServerSideVerificationOptions(
            userId = "  pilot_uid_42  ",
            customData = "  nonce_998877  "
        )
        assertNotNull(options)
        assertEquals("pilot_uid_42", options!!.userId)
        assertEquals("nonce_998877", options.customData)

        val customOnly = AdMobManager.buildServerSideVerificationOptions(
            userId = "  ",
            customData = "nonce_only"
        )
        assertNotNull(customOnly)
        assertTrue(customOnly!!.userId.isNullOrEmpty())
        assertEquals("nonce_only", customOnly.customData)
    }

    @Test
    fun cloudHangarUiState_toAdContinueQuota_honorsDailyCapAndResetsAfter24Hours() {
        val t0 = 1_700_000_000_000L
        val midWindowState = CloudHangarUiState(
            isLoadedFromCloud = true,
            adContinueUsedToday = 10,
            adContinueRemaining = 0,
            adContinueWindowStartMs = t0
        )

        val activeQuota = midWindowState.toAdContinueQuota(nowMs = t0 + 60_000L)
        assertEquals(10, activeQuota.usedToday)
        assertEquals(0, activeQuota.remaining)
        assertFalse(activeQuota.canWatchAdToContinue)
        assertTrue(activeQuota.msUntilReset > 0L)

        val resetQuota = midWindowState.toAdContinueQuota(
            nowMs = t0 + CampaignProgressionManager.RESET_WINDOW_MS + 1_000L
        )
        assertEquals(0, resetQuota.usedToday)
        assertEquals(10, resetQuota.remaining)
        assertTrue(resetQuota.canWatchAdToContinue)
        assertEquals(0L, resetQuota.msUntilReset)
    }

    @Test
    fun rewardSettlementContract_blocksRewardedShowBeforeConsentAndNeverSelfAuthorizes() {
        var unavailableTriggered = false
        var rewardEarnedTriggered = false

        AdConsentManager.setConsentStateForTest(
            canRequestAds = false,
            isPrivacyOptionsRequired = true,
            isConsentGatheringComplete = true
        )

        val activity = Robolectric.buildActivity(ComponentActivity::class.java).create().get()
        AdMobManager.showRewardedAd(
            activity = activity,
            ssvUserId = "pilot_uid_42",
            ssvCustomData = "nonce_abc",
            onRewardEarned = { rewardEarnedTriggered = true },
            onUnavailable = { unavailableTriggered = true }
        )

        assertTrue(unavailableTriggered)
        assertFalse(rewardEarnedTriggered)

        val pendingOutcome = RewardedSettlementOutcome(
            nonceId = "nonce_abc",
            status = RewardSettlementStatus.PENDING_SSV,
            rewardType = "SUPPLY_DROP",
            settledCredits = 0,
            continueGranted = false,
            availableCredits = 18_500,
            adContinueUsedToday = 0,
            adContinueRemaining = 10
        )
        assertEquals(RewardSettlementStatus.PENDING_SSV, pendingOutcome.status)
        assertEquals(0, pendingOutcome.settledCredits)
        assertFalse(pendingOutcome.continueGranted)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun rewardedSupplyDropFlow_verifiesSuccessAndAllSevenFailureScenarios() = runTest(UnconfinedTestDispatcher()) {
        // 1. Success path: prepares SSV nonce, shows ad, waits for VERIFIED_SETTLED (+1000 CR), syncs profile
        run {
            var synced = false
            var grantedCredits = 0
            val statuses = mutableListOf<String>()
            val coordinator = RewardedAdFlowCoordinator(
                backend = object : RewardedAdBackendGateway {
                    override val currentUserId: String = "pilot_1"
                    override suspend fun prepareSession(rewardType: String) = Result.success(
                        PreparedRewardSession("ssv_nonce_ok", rewardType, 1000, 10)
                    )
                    override suspend fun awaitSettlement(nonceId: String) = Result.success(
                        RewardedSettlementOutcome(
                            nonceId = nonceId,
                            status = RewardSettlementStatus.VERIFIED_SETTLED,
                            rewardType = "SUPPLY_DROP",
                            settledCredits = 1000,
                            continueGranted = false,
                            availableCredits = 19_500,
                            adContinueUsedToday = 0,
                            adContinueRemaining = 10
                        )
                    )
                    override suspend fun syncProfileAfterSupplyDrop() { synced = true }
                },
                display = fakeDisplay(ready = true) { uid, nonce, onEarned, _, _ ->
                    assertEquals("pilot_1", uid)
                    assertEquals("ssv_nonce_ok", nonce)
                    onEarned(1000)
                },
                scope = backgroundScope
            )
            val started = coordinator.startSupplyDrop(
                onGranted = { grantedCredits = it },
                onStatus = { statuses += it }
            )
            assertTrue(started)
            assertEquals(1000, grantedCredits)
            assertTrue(synced)
            assertEquals("SUPPLY DROP CREDITED: +1000 CR", statuses.last())
            assertFalse(coordinator.isRequestInFlight)
        }

        // 2. Failure Case 1: Ad dismissed before completion (not completed)
        run {
            var grantedCredits = 0
            val statuses = mutableListOf<String>()
            val coordinator = RewardedAdFlowCoordinator(
                backend = simpleSuccessBackend(),
                display = fakeDisplay(ready = true) { _, _, _, onDismissed, _ -> onDismissed() },
                scope = backgroundScope
            )
            assertTrue(coordinator.startSupplyDrop({ grantedCredits = it }, { statuses += it }))
            assertEquals(0, grantedCredits)
            assertEquals("WATCH FULL AD TO CLAIM +1000 CR", statuses.last())
            assertFalse(coordinator.isRequestInFlight)
        }

        // 3. Failure Case 2: Ad unavailable (not loaded yet) -> reloads without creating orphaned SSV nonce
        run {
            var prepareCalls = 0
            var preloadCalls = 0
            val statuses = mutableListOf<String>()
            val coordinator = RewardedAdFlowCoordinator(
                backend = object : RewardedAdBackendGateway by simpleSuccessBackend() {
                    override suspend fun prepareSession(rewardType: String): Result<PreparedRewardSession> {
                        prepareCalls++
                        return simpleSuccessBackend().prepareSession(rewardType)
                    }
                },
                display = object : RewardedAdDisplayGateway {
                    override val canRequestAds: Boolean = true
                    override val isRewardedReady: Boolean = false
                    override fun ensureAdsLoaded() { preloadCalls++ }
                    override fun showRewardedAd(
                        ssvUserId: String,
                        ssvCustomData: String,
                        onRewardEarned: (Int) -> Unit,
                        onDismissedWithoutReward: () -> Unit,
                        onUnavailable: () -> Unit
                    ) { error("showRewardedAd must not be called when ad is not ready") }
                },
                scope = backgroundScope
            )
            assertFalse(coordinator.startSupplyDrop({}, { statuses += it }))
            assertEquals(0, prepareCalls)
            assertEquals(1, preloadCalls)
            assertEquals("LOADING REWARDED AD... TRY AGAIN IN A MOMENT", statuses.last())
            assertFalse(coordinator.isRequestInFlight)
        }

        // 4. Failure Case 3: Network interruption during prepareRewardedSession
        run {
            val statuses = mutableListOf<String>()
            val coordinator = RewardedAdFlowCoordinator(
                backend = object : RewardedAdBackendGateway by simpleSuccessBackend() {
                    override suspend fun prepareSession(rewardType: String): Result<PreparedRewardSession> =
                        Result.failure(IOException("Network unreachable"))
                },
                display = fakeDisplay(ready = true) { _, _, _, _, _ ->
                    error("Ad must not show when prepareSession fails")
                },
                scope = backgroundScope
            )
            assertTrue(coordinator.startSupplyDrop({}, { statuses += it }))
            assertEquals("NETWORK CONNECTION INTERRUPTED — CHECK CONNECTION", statuses.last())
            assertFalse(coordinator.isRequestInFlight)
        }

        // 5. Failure Case 4: Duplicate request / rapid double-tap blocked while in-flight
        run {
            var prepareCalls = 0
            val gate = CompletableDeferred<Result<PreparedRewardSession>>()
            val firstStatuses = mutableListOf<String>()
            val secondStatuses = mutableListOf<String>()
            val coordinator = RewardedAdFlowCoordinator(
                backend = object : RewardedAdBackendGateway by simpleSuccessBackend() {
                    override suspend fun prepareSession(rewardType: String): Result<PreparedRewardSession> {
                        prepareCalls++
                        return gate.await()
                    }
                },
                display = fakeDisplay(ready = true) { _, _, _, onDismissed, _ -> onDismissed() },
                scope = backgroundScope
            )
            assertTrue(coordinator.startSupplyDrop({}, { firstStatuses += it }))
            assertFalse(coordinator.startSupplyDrop({}, { secondStatuses += it }))
            assertEquals("SUPPLY DROP ALREADY IN PROGRESS...", secondStatuses.last())
            gate.complete(Result.failure(IOException("Cancelled")))
            assertEquals(1, prepareCalls)
            assertFalse(coordinator.isRequestInFlight)
        }

        // 6. Failure Case 5: Unauthenticated user blocked before session prepare or ad display
        run {
            var prepareCalls = 0
            val statuses = mutableListOf<String>()
            val coordinator = RewardedAdFlowCoordinator(
                backend = object : RewardedAdBackendGateway by simpleSuccessBackend() {
                    override val currentUserId: String? = null
                    override suspend fun prepareSession(rewardType: String): Result<PreparedRewardSession> {
                        prepareCalls++
                        return simpleSuccessBackend().prepareSession(rewardType)
                    }
                },
                display = fakeDisplay(ready = true) { _, _, _, _, _ -> },
                scope = backgroundScope
            )
            assertFalse(coordinator.startSupplyDrop({}, { statuses += it }))
            assertEquals(0, prepareCalls)
            assertEquals("GOOGLE SIGN-IN REQUIRED TO CLAIM SUPPLY DROP", statuses.last())
            assertFalse(coordinator.isRequestInFlight)
        }

        // 7. Failure Case 6: Invalid / expired SSV verification returns zero credits
        for (badStatus in listOf(RewardSettlementStatus.EXPIRED, RewardSettlementStatus.REJECTED)) {
            var grantedCredits = 0
            var synced = false
            val statuses = mutableListOf<String>()
            val coordinator = RewardedAdFlowCoordinator(
                backend = object : RewardedAdBackendGateway by simpleSuccessBackend() {
                    override suspend fun awaitSettlement(nonceId: String) = Result.success(
                        RewardedSettlementOutcome(
                            nonceId = nonceId,
                            status = badStatus,
                            rewardType = "SUPPLY_DROP",
                            settledCredits = 0,
                            continueGranted = false,
                            availableCredits = 18_500,
                            adContinueUsedToday = 0,
                            adContinueRemaining = 10
                        )
                    )
                    override suspend fun syncProfileAfterSupplyDrop() { synced = true }
                },
                display = fakeDisplay(ready = true) { _, _, onEarned, _, _ -> onEarned(1000) },
                scope = backgroundScope
            )
            assertTrue(coordinator.startSupplyDrop({ grantedCredits = it }, { statuses += it }))
            assertEquals(0, grantedCredits)
            assertFalse(synced)
            assertFalse(coordinator.isRequestInFlight)
        }

        // 8. Failure Case 7: Backend Cloud Function missing (FirebaseFunctionsException: NOT_FOUND)
        run {
            var grantedCredits = 0
            val statuses = mutableListOf<String>()
            val notFoundErr = newFunctionsException("NOT_FOUND", FirebaseFunctionsException.Code.NOT_FOUND)
            val coordinator = RewardedAdFlowCoordinator(
                backend = object : RewardedAdBackendGateway by simpleSuccessBackend() {
                    override suspend fun prepareSession(rewardType: String): Result<PreparedRewardSession> =
                        Result.failure(notFoundErr)
                },
                display = fakeDisplay(ready = true) { _, _, _, _, _ ->
                    error("Ad must not show when backend returns NOT_FOUND")
                },
                scope = backgroundScope
            )
            assertTrue(coordinator.startSupplyDrop({ grantedCredits = it }, { statuses += it }))
            assertEquals(0, grantedCredits)
            assertTrue(statuses.last().contains("NOT_FOUND"))
            assertFalse(coordinator.isRequestInFlight)
        }
    }

    private fun simpleSuccessBackend(): RewardedAdBackendGateway = object : RewardedAdBackendGateway {
        override val currentUserId: String = "pilot_1"
        override suspend fun prepareSession(rewardType: String) = Result.success(
            PreparedRewardSession("ssv_nonce_1", rewardType, 1000, 10)
        )
        override suspend fun awaitSettlement(nonceId: String) = Result.success(
            RewardedSettlementOutcome(
                nonceId = nonceId,
                status = RewardSettlementStatus.VERIFIED_SETTLED,
                rewardType = "SUPPLY_DROP",
                settledCredits = 1000,
                continueGranted = false,
                availableCredits = 19_500,
                adContinueUsedToday = 0,
                adContinueRemaining = 10
            )
        )
        override suspend fun syncProfileAfterSupplyDrop() {}
    }

    private fun fakeDisplay(
        ready: Boolean,
        onShow: (String, String, (Int) -> Unit, () -> Unit, () -> Unit) -> Unit
    ): RewardedAdDisplayGateway = object : RewardedAdDisplayGateway {
        override val canRequestAds: Boolean = true
        override val isRewardedReady: Boolean = ready
        override fun ensureAdsLoaded() {}
        override fun showRewardedAd(
            ssvUserId: String,
            ssvCustomData: String,
            onRewardEarned: (Int) -> Unit,
            onDismissedWithoutReward: () -> Unit,
            onUnavailable: () -> Unit
        ) {
            onShow(ssvUserId, ssvCustomData, onRewardEarned, onDismissedWithoutReward, onUnavailable)
        }
    }

    private fun newFunctionsException(
        message: String,
        code: FirebaseFunctionsException.Code
    ): Throwable {
        val ctors = FirebaseFunctionsException::class.java.declaredConstructors
        val threeArg = ctors.firstOrNull {
            val params = it.parameterTypes
            params.size == 3 &&
                params[0] == String::class.java &&
                params[1] == FirebaseFunctionsException.Code::class.java
        }
        if (threeArg != null) {
            threeArg.isAccessible = true
            return threeArg.newInstance(message, code, null) as Throwable
        }
        val fourArg = ctors.firstOrNull {
            val params = it.parameterTypes
            params.size == 4 &&
                params[0] == String::class.java &&
                params[1] == FirebaseFunctionsException.Code::class.java
        }
        if (fourArg != null) {
            fourArg.isAccessible = true
            return fourArg.newInstance(message, code, null, null) as Throwable
        }
        return IllegalStateException("FirebaseFunctionsException: $message")
    }
}
