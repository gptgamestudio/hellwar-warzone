package com.example.ads

import android.app.Activity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.game.ads.AdConsentManager
import com.example.game.ads.AdMobBannerBar
import com.example.game.ads.AdMobManager
import com.example.game.ads.UpperGameplayBannerDock
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.rewarded.ServerSideVerificationOptions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Phase 2F-A regression tests for AdMobManager lifecycle recovery and AdMobBannerBar transitions.
 * These tests validate code-level state transitions deterministically on the JVM/Robolectric and
 * do not represent live Google AdMob ad serving on a physical device.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AdMobLifecycleRegressionTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private var fakeClockMs = 10_000L

    private class FakeInterstitialAd(
        private val throwOnShow: Throwable? = null
    ) : AdMobManager.InterstitialAdHandle {
        var callback: FullScreenContentCallback? = null
        var showCalls: Int = 0

        override fun setFullScreenContentCallback(callback: FullScreenContentCallback?) {
            this.callback = callback
        }

        override fun show(activity: Activity) {
            showCalls++
            throwOnShow?.let { throw it }
        }
    }

    private class FakeRewardedAd(
        private val throwOnShow: Throwable? = null
    ) : AdMobManager.RewardedAdHandle {
        var callback: FullScreenContentCallback? = null
        var ssvOptions: ServerSideVerificationOptions? = null
        var showCalls: Int = 0
        private var rewardCallback: ((Int) -> Unit)? = null

        override fun setServerSideVerificationOptions(options: ServerSideVerificationOptions) {
            ssvOptions = options
        }

        override fun setFullScreenContentCallback(callback: FullScreenContentCallback?) {
            this.callback = callback
        }

        override fun show(activity: Activity, onUserEarnedReward: (Int) -> Unit) {
            showCalls++
            rewardCallback = onUserEarnedReward
            throwOnShow?.let { throw it }
        }

        fun earnReward(amount: Int = 10) {
            rewardCallback?.invoke(amount)
        }
    }

    private class TestLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    @Before
    fun setUp() {
        fakeClockMs = 10_000L
        AdConsentManager.resetForTest()
        AdConsentManager.setConsentStateForTest(canRequestAds = true)
        AdMobManager.resetForTest()
        AdMobManager.setClockForTest { fakeClockMs }
    }

    @After
    fun tearDown() {
        AdMobManager.resetForTest()
        AdConsentManager.resetForTest()
    }

    @Test
    fun interstitial_resumeAfterGracePeriod_clearsStuckFlagAndConsumedRef_andReloads() {
        val host = Robolectric.buildActivity(Activity::class.java).setup().get()
        val requestedUnits = mutableListOf<String>()
        AdMobManager.setTestHooksForTest(adRequestLoader = { requestedUnits.add(it) })

        val ad1 = FakeInterstitialAd()
        AdMobManager.setInterstitialAdForTest(ad1)
        AdMobManager.showInterstitialIfReady(host) {}
        ad1.callback?.onAdShowedFullScreenContent()

        assertTrue(AdMobManager.isFullScreenAdShowing.value)
        assertTrue(AdMobManager.hasInFlightInterstitialForTest())
        assertTrue(AdMobManager.hasLoadedInterstitialForTest())

        // Before 1,500 ms grace period: stays showing and retains active ad reference
        AdMobManager.onHostActivityResumed(host, elapsedRealtimeMs = fakeClockMs + AdMobManager.STUCK_FULLSCREEN_RESET_GRACE_MS - 1L)
        assertTrue(AdMobManager.isFullScreenAdShowing.value)
        assertTrue(AdMobManager.hasLoadedInterstitialForTest())
        assertTrue(requestedUnits.isEmpty())

        // At/after 1,500 ms grace period: clears flag, clears stale consumed ref, triggers reload
        AdMobManager.onHostActivityResumed(host, elapsedRealtimeMs = fakeClockMs + AdMobManager.STUCK_FULLSCREEN_RESET_GRACE_MS)
        assertFalse(AdMobManager.isFullScreenAdShowing.value)
        assertFalse(AdMobManager.isInterstitialReady.value)
        assertFalse(AdMobManager.hasLoadedInterstitialForTest())
        assertFalse(AdMobManager.hasInFlightInterstitialForTest())
        assertEquals(listOf(AdMobManager.INTERSTITIAL_AD_UNIT_ID), requestedUnits)
    }

    @Test
    fun rewarded_resumeAfterGracePeriod_clearsStuckFlagAndConsumedRef_andReloads() {
        val host = Robolectric.buildActivity(Activity::class.java).setup().get()
        val requestedUnits = mutableListOf<String>()
        AdMobManager.setTestHooksForTest(adRequestLoader = { requestedUnits.add(it) })

        val reward1 = FakeRewardedAd()
        AdMobManager.setRewardedAdForTest(reward1)
        AdMobManager.showRewardedAd(host, ssvUserId = "pilot_1", ssvCustomData = "revive", onRewardEarned = {})
        assertNotNull(reward1.ssvOptions)
        reward1.callback?.onAdShowedFullScreenContent()

        assertTrue(AdMobManager.isFullScreenAdShowing.value)
        assertTrue(AdMobManager.hasInFlightRewardedForTest())

        AdMobManager.onHostActivityResumed(host, elapsedRealtimeMs = fakeClockMs + AdMobManager.STUCK_FULLSCREEN_RESET_GRACE_MS)
        assertFalse(AdMobManager.isFullScreenAdShowing.value)
        assertFalse(AdMobManager.isRewardedReady.value)
        assertFalse(AdMobManager.hasLoadedRewardedForTest())
        assertFalse(AdMobManager.hasInFlightRewardedForTest())
        assertEquals(listOf(AdMobManager.REWARDED_AD_UNIT_ID), requestedUnits)
    }

    @Test
    fun lateInterstitialDismissal_doesNotInterfereWithNewerLoadedOrShowingAd() {
        val host = Robolectric.buildActivity(Activity::class.java).setup().get()
        val requestedUnits = mutableListOf<String>()
        AdMobManager.setTestHooksForTest(adRequestLoader = { requestedUnits.add(it) })

        var ad1Continues = 0
        val ad1 = FakeInterstitialAd()
        AdMobManager.setInterstitialAdForTest(ad1)
        AdMobManager.showInterstitialIfReady(host) { ad1Continues++ }
        ad1.callback?.onAdShowedFullScreenContent()

        // Recover after grace period and advance past interstitial cooldown
        fakeClockMs += AdMobManager.STUCK_FULLSCREEN_RESET_GRACE_MS
        AdMobManager.onHostActivityResumed(host, elapsedRealtimeMs = fakeClockMs)
        assertFalse(AdMobManager.hasLoadedInterstitialForTest())

        // Load and show a fresh ad2
        fakeClockMs += 60_000L
        val ad2 = FakeInterstitialAd()
        var ad2Continues = 0
        AdMobManager.setInterstitialAdForTest(ad2)
        AdMobManager.showInterstitialIfReady(host) { ad2Continues++ }
        ad2.callback?.onAdShowedFullScreenContent()

        assertEquals(1, ad2.showCalls)
        assertTrue(AdMobManager.isFullScreenAdShowing.value)
        assertTrue(AdMobManager.isSameInterstitialLoadedForTest(ad2))

        // Late callbacks from old ad1 arrive while ad2 is actively showing
        ad1.callback?.onAdShowedFullScreenContent()
        ad1.callback?.onAdDismissedFullScreenContent()

        // ad2 remains completely undisturbed
        assertTrue(AdMobManager.isFullScreenAdShowing.value)
        assertTrue(AdMobManager.isInterstitialReady.value)
        assertTrue(AdMobManager.isSameInterstitialLoadedForTest(ad2))
        assertTrue(AdMobManager.hasInFlightInterstitialForTest())
        assertEquals(1, ad1Continues)
        assertEquals(0, ad2Continues)

        // Normal dismissal of ad2 cleans up cleanly
        ad2.callback?.onAdDismissedFullScreenContent()
        assertFalse(AdMobManager.isFullScreenAdShowing.value)
        assertFalse(AdMobManager.isInterstitialReady.value)
        assertFalse(AdMobManager.hasLoadedInterstitialForTest())
        assertEquals(1, ad2Continues)
    }

    @Test
    fun lateRewardedDismissal_doesNotInterfereWithNewerLoadedOrShowingAd() {
        val host = Robolectric.buildActivity(Activity::class.java).setup().get()
        AdMobManager.setTestHooksForTest(adRequestLoader = {})

        var reward1Dismissed = 0
        val reward1 = FakeRewardedAd()
        AdMobManager.setRewardedAdForTest(reward1)
        AdMobManager.showRewardedAd(
            activity = host,
            onRewardEarned = {},
            onDismissedWithoutReward = { reward1Dismissed++ }
        )

        // Recover after grace period
        fakeClockMs += AdMobManager.STUCK_FULLSCREEN_RESET_GRACE_MS
        AdMobManager.onHostActivityResumed(host, elapsedRealtimeMs = fakeClockMs)
        assertFalse(AdMobManager.hasLoadedRewardedForTest())

        // Load a fresh reward2 and keep it ready (also verify late dismissal doesn't clear a ready ad)
        val reward2 = FakeRewardedAd()
        AdMobManager.setRewardedAdForTest(reward2)
        reward1.callback?.onAdShowedFullScreenContent()
        assertFalse(AdMobManager.isFullScreenAdShowing.value) // late onAdShowed must NOT re-stick flag
        reward1.callback?.onAdDismissedFullScreenContent()

        assertTrue(AdMobManager.isRewardedReady.value)
        assertTrue(AdMobManager.isSameRewardedLoadedForTest(reward2))
        assertEquals(1, reward1Dismissed)

        // Now show reward2 and ensure it works cleanly
        var reward2Earned = 0
        AdMobManager.showRewardedAd(
            activity = host,
            onRewardEarned = { reward2Earned += it }
        )
        assertEquals(1, reward2.showCalls)
        assertTrue(AdMobManager.isFullScreenAdShowing.value)

        // Late duplicate dismiss from reward1 must NOT affect reward2
        reward1.callback?.onAdDismissedFullScreenContent()
        assertTrue(AdMobManager.isFullScreenAdShowing.value)
        assertTrue(AdMobManager.isSameRewardedLoadedForTest(reward2))
        assertEquals(1, reward1Dismissed)

        reward2.earnReward()
        reward2.callback?.onAdDismissedFullScreenContent()
        assertEquals(AdMobManager.REWARDED_CREDITS_BONUS, reward2Earned)
        assertFalse(AdMobManager.isFullScreenAdShowing.value)
        assertFalse(AdMobManager.hasLoadedRewardedForTest())
    }

    @Test
    fun duplicateCallbacks_andDuplicateRewardGrants_fireOnlyOnce() {
        val host = Robolectric.buildActivity(Activity::class.java).setup().get()
        val requestedUnits = mutableListOf<String>()
        AdMobManager.setTestHooksForTest(adRequestLoader = { requestedUnits.add(it) })

        var continueCount = 0
        val inter = FakeInterstitialAd()
        AdMobManager.setInterstitialAdForTest(inter)
        AdMobManager.showInterstitialIfReady(host) { continueCount++ }
        inter.callback?.onAdDismissedFullScreenContent()
        inter.callback?.onAdDismissedFullScreenContent()
        inter.callback?.onAdFailedToShowFullScreenContent(AdError(1, "dup", "test"))

        assertEquals(1, continueCount)
        assertEquals(1, requestedUnits.count { it == AdMobManager.INTERSTITIAL_AD_UNIT_ID })

        var rewardTotal = 0
        var dismissedWithoutReward = 0
        var unavailableCount = 0
        val reward = FakeRewardedAd()
        AdMobManager.setRewardedAdForTest(reward)
        AdMobManager.showRewardedAd(
            activity = host,
            onRewardEarned = { rewardTotal += it },
            onDismissedWithoutReward = { dismissedWithoutReward++ },
            onUnavailable = { unavailableCount++ }
        )
        reward.earnReward()
        reward.earnReward() // duplicate reward callback
        reward.callback?.onAdDismissedFullScreenContent()
        reward.callback?.onAdDismissedFullScreenContent()
        reward.callback?.onAdFailedToShowFullScreenContent(AdError(2, "dup", "test"))

        assertEquals(AdMobManager.REWARDED_CREDITS_BONUS, rewardTotal)
        assertEquals(0, dismissedWithoutReward)
        assertEquals(0, unavailableCount)
        assertEquals(1, requestedUnits.count { it == AdMobManager.REWARDED_AD_UNIT_ID })
    }

    @Test
    fun synchronousShowException_clearsStateAndReloadsForInterstitialAndRewarded() {
        val host = Robolectric.buildActivity(Activity::class.java).setup().get()
        val requestedUnits = mutableListOf<String>()
        AdMobManager.setTestHooksForTest(adRequestLoader = { requestedUnits.add(it) })

        var interContinued = 0
        val throwingInter = FakeInterstitialAd(throwOnShow = IllegalStateException("boom"))
        AdMobManager.setInterstitialAdForTest(throwingInter)
        AdMobManager.showInterstitialIfReady(host) { interContinued++ }

        assertEquals(1, interContinued)
        assertFalse(AdMobManager.isFullScreenAdShowing.value)
        assertFalse(AdMobManager.isInterstitialReady.value)
        assertFalse(AdMobManager.hasLoadedInterstitialForTest())
        assertFalse(AdMobManager.hasInFlightInterstitialForTest())

        var rewardUnavailable = 0
        val throwingReward = FakeRewardedAd(throwOnShow = IllegalStateException("boom"))
        AdMobManager.setRewardedAdForTest(throwingReward)
        AdMobManager.showRewardedAd(
            activity = host,
            onRewardEarned = {},
            onUnavailable = { rewardUnavailable++ }
        )

        assertEquals(1, rewardUnavailable)
        assertFalse(AdMobManager.isFullScreenAdShowing.value)
        assertFalse(AdMobManager.isRewardedReady.value)
        assertFalse(AdMobManager.hasLoadedRewardedForTest())
        assertFalse(AdMobManager.hasInFlightRewardedForTest())
        assertEquals(
            listOf(AdMobManager.INTERSTITIAL_AD_UNIT_ID, AdMobManager.REWARDED_AD_UNIT_ID),
            requestedUnits
        )
    }

    @Test
    fun activityRecreationAndDestruction_clearStaleAdReferencesAndIgnoreUnrelatedHostDestroy() {
        val hostA = Robolectric.buildActivity(Activity::class.java).setup().get()
        val hostB = Robolectric.buildActivity(Activity::class.java).setup().get()
        val requestedUnits = mutableListOf<String>()
        AdMobManager.setTestHooksForTest(adRequestLoader = { requestedUnits.add(it) })

        // Recreation: hostB resumes immediately before grace period
        val inter = FakeInterstitialAd()
        AdMobManager.setInterstitialAdForTest(inter)
        AdMobManager.showInterstitialIfReady(hostA) {}
        AdMobManager.onHostActivityResumed(hostB, elapsedRealtimeMs = fakeClockMs + 50L)

        assertFalse(AdMobManager.isFullScreenAdShowing.value)
        assertFalse(AdMobManager.hasLoadedInterstitialForTest())
        assertFalse(AdMobManager.hasInFlightInterstitialForTest())
        assertEquals(1, requestedUnits.count { it == AdMobManager.INTERSTITIAL_AD_UNIT_ID })

        // Destruction: unrelated hostB destroyed leaves hostA active; hostA destroyed cleans up
        val reward = FakeRewardedAd()
        AdMobManager.setRewardedAdForTest(reward)
        AdMobManager.showRewardedAd(hostA, onRewardEarned = {})
        AdMobManager.onHostActivityDestroyed(hostB)
        assertTrue(AdMobManager.isFullScreenAdShowing.value)
        assertTrue(AdMobManager.hasLoadedRewardedForTest())

        AdMobManager.onHostActivityDestroyed(hostA)
        assertFalse(AdMobManager.isFullScreenAdShowing.value)
        assertFalse(AdMobManager.hasLoadedRewardedForTest())
        assertFalse(AdMobManager.hasInFlightRewardedForTest())
        assertEquals(1, requestedUnits.count { it == AdMobManager.REWARDED_AD_UNIT_ID })
    }

    @Test
    fun subsequentInterstitialRespectsCooldownOnlyWhenAdActuallyShowed() {
        val host = Robolectric.buildActivity(Activity::class.java).setup().get()
        AdMobManager.setTestHooksForTest(adRequestLoader = {})

        // Failed show does NOT burn cooldown
        val failedAd = FakeInterstitialAd()
        AdMobManager.setInterstitialAdForTest(failedAd)
        AdMobManager.showInterstitialIfReady(host) {}
        failedAd.callback?.onAdFailedToShowFullScreenContent(AdError(3, "no fill", "test"))

        val ad1 = FakeInterstitialAd()
        AdMobManager.setInterstitialAdForTest(ad1)
        AdMobManager.showInterstitialIfReady(host) {}
        assertEquals(1, ad1.showCalls)
        ad1.callback?.onAdShowedFullScreenContent()
        ad1.callback?.onAdDismissedFullScreenContent()

        // Inside 60s cooldown: ad2 must NOT be shown
        val ad2 = FakeInterstitialAd()
        var skippedContinue = 0
        AdMobManager.setInterstitialAdForTest(ad2)
        fakeClockMs += 30_000L
        AdMobManager.showInterstitialIfReady(host) { skippedContinue++ }
        assertEquals(0, ad2.showCalls)
        assertEquals(1, skippedContinue)

        // At 60s cooldown boundary: ad2 shows normally
        fakeClockMs += 30_000L
        AdMobManager.showInterstitialIfReady(host) {}
        assertEquals(1, ad2.showCalls)
    }

    @Test
    fun bannerLifecycleAndScreenTransitions_maintainSingleBannerAndRespondToPauseResumeAndToggle() {
        val owner = TestLifecycleOwner()
        owner.registry.currentState = Lifecycle.State.CREATED
        var inGameplay by mutableStateOf(false)
        var bannerVisible by mutableStateOf(true)

        composeTestRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                if (!inGameplay) {
                    AdMobBannerBar()
                } else {
                    UpperGameplayBannerDock(
                        isBannerVisible = bannerVisible,
                        onSetBannerVisible = { bannerVisible = it }
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        // Menu banner renders exactly once
        composeTestRule.onAllNodesWithTag("admob_banner_bar").assertCountEquals(1)
        composeTestRule.onNodeWithTag("admob_banner_bar").assertIsDisplayed()

        // Dispatch resume/pause lifecycle transitions cleanly on menu banner
        composeTestRule.runOnIdle {
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithTag("admob_banner_bar").assertCountEquals(1)

        // Transition to active gameplay upper banner dock: menu banner disposed, single gameplay dock active
        composeTestRule.runOnIdle { inGameplay = true }
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithTag("admob_banner_bar").assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("movable_banner_dock").assertCountEquals(1)
        composeTestRule.onAllNodesWithTag("gameplay_admob_banner_slot").assertCountEquals(1)
        composeTestRule.onNodeWithText("HIDE AD").assertIsDisplayed()

        // Toggle hide -> show cleanly without duplicating banner dock
        composeTestRule.onNodeWithTag("banner_dock_handle").performClick()
        composeTestRule.waitForIdle()
        assertFalse(bannerVisible)
        composeTestRule.onNodeWithText("SHOW AD").assertIsDisplayed()

        composeTestRule.runOnIdle {
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("banner_dock_handle").performClick()
        composeTestRule.waitForIdle()
        assertTrue(bannerVisible)
        composeTestRule.onNodeWithText("HIDE AD").assertIsDisplayed()
        composeTestRule.onAllNodesWithTag("movable_banner_dock").assertCountEquals(1)

        // Return to menu screen cleanly
        composeTestRule.runOnIdle { inGameplay = false }
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithTag("movable_banner_dock").assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("admob_banner_bar").assertCountEquals(1)
    }
}
