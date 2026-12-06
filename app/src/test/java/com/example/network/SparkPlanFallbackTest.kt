package com.example.game.network

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.game.ads.RewardedAdBackendGateway
import com.example.game.ads.RewardedAdDisplayGateway
import com.example.game.ads.RewardedAdFlowCoordinator
import com.example.game.model.HelicopterClass
import com.example.game.model.HelicopterSkin
import com.example.game.ui.UpgradeType
import com.google.firebase.functions.FirebaseFunctionsException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SparkPlanFallbackTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun hangarPersistenceManager_supportsLocalUnlockUpgradeEquipAndBonusCreditsAcrossReloads() {
        val prefs = context.getSharedPreferences("spark_hangar_test_${System.nanoTime()}", Context.MODE_PRIVATE)
        val manager = HangarPersistenceManager(prefs)
        val uid = "spark_pilot_1"

        // Insufficient credits blocks unlock of HEAVY_GUNSHIP (cost 8000)
        val lowCreditUnlock = manager.unlockHelicopterLocal(uid, HelicopterClass.HEAVY_GUNSHIP, grossCloudCredits = 3000)
        assertTrue(lowCreditUnlock.isFailure)

        // Adding bonus credits from Supply Drop / Endless makes unlock succeed and persists across reloads
        val bonusState = manager.addLocalBonusCredits(uid, 6000)
        assertEquals(6000, bonusState.localBonusCredits)

        val unlockedRes = manager.unlockHelicopterLocal(uid, HelicopterClass.HEAVY_GUNSHIP, grossCloudCredits = 3000)
        assertTrue(unlockedRes.isSuccess)
        val unlockedState = unlockedRes.getOrThrow()
        assertEquals(8000, unlockedState.creditsSpent)
        assertEquals(HelicopterClass.HEAVY_GUNSHIP, unlockedState.selectedHelicopterClass)
        assertTrue(unlockedState.unlockedHelicopters.contains(HelicopterClass.HEAVY_GUNSHIP.id))

        // Locked airframe cannot be equipped or upgraded
        assertTrue(manager.equipLoadoutLocal(uid, HelicopterClass.STEALTH, HelicopterSkin.PLASMA_NEON).isFailure)
        assertTrue(
            manager.upgradeComponentLocal(uid, HelicopterClass.STEALTH, UpgradeType.WEAPON, grossCloudCredits = 20_000).isFailure
        )

        // Upgrade weapon on unlocked HEAVY_GUNSHIP up to max level 5 (4 upgrades)
        repeat(4) { expectedStep ->
            val upRes = manager.upgradeComponentLocal(
                uid = uid,
                heloClass = HelicopterClass.HEAVY_GUNSHIP,
                category = UpgradeType.WEAPON,
                grossCloudCredits = 50_000
            )
            assertTrue(upRes.isSuccess)
            assertEquals(expectedStep + 2, upRes.getOrThrow().second)
        }
        // Level 5 cap enforced
        val overMax = manager.upgradeComponentLocal(
            uid = uid,
            heloClass = HelicopterClass.HEAVY_GUNSHIP,
            category = UpgradeType.WEAPON,
            grossCloudCredits = 50_000
        )
        assertTrue(overMax.isFailure)

        // Equip skin on unlocked airframe
        val equipped = manager.equipLoadoutLocal(uid, HelicopterClass.HEAVY_GUNSHIP, HelicopterSkin.BLOOD_DRAGON)
        assertTrue(equipped.isSuccess)

        // Reload from SharedPreferences to verify persistence
        val reloaded = HangarPersistenceManager(prefs).loadState(uid)
        assertEquals(6000, reloaded.localBonusCredits)
        assertEquals(HelicopterClass.HEAVY_GUNSHIP, reloaded.selectedHelicopterClass)
        assertEquals(HelicopterSkin.BLOOD_DRAGON, reloaded.selectedSkin)
        assertEquals(5, reloaded.upgradesByClass.getValue(HelicopterClass.HEAVY_GUNSHIP.id).weaponLevel)
    }

    @Test
    fun isBackendFunctionMissing_recognizesNotFoundAndUnimplementedOnly() {
        val notFound = newFunctionsException("NOT_FOUND", FirebaseFunctionsException.Code.NOT_FOUND)
        val unimplemented = newFunctionsException("UNIMPLEMENTED", FirebaseFunctionsException.Code.UNIMPLEMENTED)
        val unauth = newFunctionsException("UNAUTHENTICATED", FirebaseFunctionsException.Code.UNAUTHENTICATED)

        assertTrue(CloudAuthorityRepository.isBackendFunctionMissing(notFound))
        assertTrue(CloudAuthorityRepository.isBackendFunctionMissing(unimplemented))
        assertFalse(CloudAuthorityRepository.isBackendFunctionMissing(unauth))
        assertFalse(CloudAuthorityRepository.isBackendFunctionMissing(IOException("timeout")))
        assertFalse(CloudAuthorityRepository.isBackendFunctionMissing(null))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun rewardedAdCoordinator_sparkFallback_showsRealAdAndCreditsOnlyAfterCompletion() =
        runTest(UnconfinedTestDispatcher()) {
            val prefs = context.getSharedPreferences("spark_ad_test_${System.nanoTime()}", Context.MODE_PRIVATE)
            val hangarManager = HangarPersistenceManager(prefs)
            val progressionManager = CampaignProgressionManager(prefs)
            val uid = "spark_pilot_ads"
            val notFoundErr = newFunctionsException("NOT_FOUND", FirebaseFunctionsException.Code.NOT_FOUND)

            val backend = object : RewardedAdBackendGateway {
                override val currentUserId: String = uid
                override suspend fun prepareSession(rewardType: String): Result<PreparedRewardSession> =
                    Result.failure(notFoundErr)

                override suspend fun awaitSettlement(nonceId: String): Result<RewardedSettlementOutcome> =
                    Result.failure(notFoundErr)

                override suspend fun syncProfileAfterSupplyDrop() {}

                override suspend fun grantLocalFallbackSupplyDrop(amount: Int): Result<Int> {
                    hangarManager.addLocalBonusCredits(uid, amount)
                    return Result.success(amount)
                }

                override suspend fun consumeLocalFallbackAdContinue(): Result<AdContinueQuota> {
                    val updated = progressionManager.consumeAdContinueWatch(uid)
                    return if (updated != null) Result.success(updated)
                    else Result.failure(IllegalStateException("Quota exhausted"))
                }
            }

            // 1. Supply Drop: dismissed early grants 0 CR
            run {
                var granted = 0
                var adShown = false
                val statuses = mutableListOf<String>()
                val coordinator = RewardedAdFlowCoordinator(
                    backend = backend,
                    display = fakeDisplay(canRequestAds = true, ready = true) { _, _, _, onDismissed, _ ->
                        adShown = true
                        onDismissed()
                    },
                    scope = backgroundScope,
                    allowLocalFallbackOnMissingBackend = true
                )
                assertTrue(coordinator.startSupplyDrop({ granted = it }, { statuses += it }))
                assertTrue(adShown)
                assertEquals(0, granted)
                assertEquals(0, hangarManager.loadState(uid).localBonusCredits)
                assertEquals("WATCH FULL AD TO CLAIM +1000 CR", statuses.last())
                assertFalse(coordinator.isRequestInFlight)
            }

            // 2. Supply Drop: full watch credits +1000 CR
            run {
                var granted = 0
                var adShown = false
                val statuses = mutableListOf<String>()
                val coordinator = RewardedAdFlowCoordinator(
                    backend = backend,
                    display = fakeDisplay(canRequestAds = true, ready = true) { _, customData, onEarned, _, _ ->
                        adShown = true
                        assertTrue(customData.startsWith("local_supply_drop_"))
                        onEarned(1000)
                    },
                    scope = backgroundScope,
                    allowLocalFallbackOnMissingBackend = true
                )
                assertTrue(coordinator.startSupplyDrop({ granted = it }, { statuses += it }))
                assertTrue(adShown)
                assertEquals(1000, granted)
                assertEquals(1000, hangarManager.loadState(uid).localBonusCredits)
                assertEquals("SUPPLY DROP CREDITED: +1000 CR", statuses.last())
                assertFalse(coordinator.isRequestInFlight)
            }

            // 3. Ad Continue: blocked if consent is missing, succeeds on full watch and decrements 24h quota
            run {
                var continued = false
                val statuses = mutableListOf<String>()
                val noConsentCoordinator = RewardedAdFlowCoordinator(
                    backend = backend,
                    display = fakeDisplay(canRequestAds = false, ready = true) { _, _, _, _, _ ->
                        error("Ad must not show without UMP consent")
                    },
                    scope = backgroundScope,
                    allowLocalFallbackOnMissingBackend = true
                )
                assertFalse(noConsentCoordinator.startAdContinue(true, { continued = true }, { statuses += it }))
                assertFalse(continued)
                assertEquals("AD CONSENT REQUIRED — CHECK PRIVACY SETTINGS", statuses.last())

                val coordinator = RewardedAdFlowCoordinator(
                    backend = backend,
                    display = fakeDisplay(canRequestAds = true, ready = true) { _, customData, onEarned, _, _ ->
                        assertTrue(customData.startsWith("local_ad_continue_"))
                        onEarned(5)
                    },
                    scope = backgroundScope,
                    allowLocalFallbackOnMissingBackend = true
                )
                assertTrue(coordinator.startAdContinue(true, { continued = true }, { statuses += it }))
                assertTrue(continued)
                assertEquals(9, progressionManager.getAdContinueQuota(uid).remaining)
                assertEquals("+5 MAIN HEARTS RESTORED! (9/10 LEFT TODAY)", statuses.last())
                assertFalse(coordinator.isRequestInFlight)
            }
        }

    private fun fakeDisplay(
        canRequestAds: Boolean,
        ready: Boolean,
        onShow: (String, String, (Int) -> Unit, () -> Unit, () -> Unit) -> Unit
    ): RewardedAdDisplayGateway = object : RewardedAdDisplayGateway {
        override val canRequestAds: Boolean = canRequestAds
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
