package com.example.game.ads

import android.view.View
import android.view.ViewGroup
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CyberCyan
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError
import kotlinx.coroutines.delay

@Composable
fun AdMobBannerBar(
    modifier: Modifier = Modifier,
    adUnitId: String = AdMobManager.BANNER_AD_UNIT_ID
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val canRequestAds by AdConsentManager.canRequestAds.collectAsState()
    val isSdkInitialized by AdMobManager.isSdkInitialized.collectAsState()
    var adViewRef by remember { mutableStateOf<AdView?>(null) }
    var needsReload by remember { mutableStateOf(false) }
    var hasLoadedAd by remember { mutableStateOf(false) }
    var lastRetryAtMs by remember { mutableLongStateOf(0L) }

    val latestCanRequestAds by rememberUpdatedState(canRequestAds)
    val latestNeedsReload by rememberUpdatedState(needsReload)
    val latestHasLoadedAd by rememberUpdatedState(hasLoadedAd)

    LaunchedEffect(needsReload, adViewRef, canRequestAds) {
        val view = adViewRef ?: return@LaunchedEffect
        if (needsReload && canRequestAds) {
            delay(15_000L)
            val now = android.os.SystemClock.elapsedRealtime()
            if (needsReload && canRequestAds && now - lastRetryAtMs >= 14_000L) {
                lastRetryAtMs = now
                needsReload = false
                try {
                    view.loadAd(AdMobManager.buildAdRequest())
                } catch (_: Throwable) {
                    needsReload = true
                }
            }
        }
    }

    LaunchedEffect(isSdkInitialized, adViewRef, canRequestAds) {
        val view = adViewRef ?: return@LaunchedEffect
        if (isSdkInitialized && canRequestAds && (!hasLoadedAd || needsReload)) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastRetryAtMs >= 4_000L) {
                lastRetryAtMs = now
                needsReload = false
                try {
                    view.loadAd(AdMobManager.buildAdRequest())
                } catch (_: Throwable) {
                    needsReload = true
                }
            }
        }
    }

    DisposableEffect(lifecycleOwner, adViewRef) {
        val view = adViewRef
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    view?.resume()
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (view != null &&
                        latestCanRequestAds &&
                        (latestNeedsReload || !latestHasLoadedAd) &&
                        now - lastRetryAtMs >= 10_000L
                    ) {
                        lastRetryAtMs = now
                        needsReload = false
                        try {
                            view.loadAd(AdMobManager.buildAdRequest())
                        } catch (_: Throwable) {
                            needsReload = true
                        }
                    }
                }
                Lifecycle.Event.ON_PAUSE -> view?.pause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .background(Color(0xFF090D14))
            .border(width = 1.dp, color = Color(0xFF1E293B))
            .padding(vertical = 2.dp)
            .testTag("admob_banner_bar"),
        contentAlignment = Alignment.Center
    ) {
        if (canRequestAds) {
            AndroidView(
                modifier = Modifier.wrapContentSize(),
                factory = { ctx ->
                    AdMobManager.initialize(ctx)
                    AdView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        )
                        // Smallest official standard AdMob banner (320x50)
                        setAdSize(AdSize.BANNER)
                        this.adUnitId = adUnitId
                        adListener = object : AdListener() {
                            override fun onAdLoaded() {
                                hasLoadedAd = true
                                needsReload = false
                            }

                            override fun onAdFailedToLoad(error: LoadAdError) {
                                hasLoadedAd = false
                                needsReload = true
                            }
                        }
                        lastRetryAtMs = android.os.SystemClock.elapsedRealtime()
                        try {
                            loadAd(AdMobManager.buildAdRequest())
                        } catch (_: Throwable) {
                            needsReload = true
                        }
                        adViewRef = this
                    }
                },
                onRelease = { view ->
                    view.destroy()
                    if (adViewRef === view) {
                        adViewRef = null
                    }
                }
            )
        }
    }
}

/**
 * Compact, movable up-and-down AdMob Banner dock for active combat gameplay.
 * - Uses the smallest official AdMob banner size (AdSize.BANNER, 320x50).
 * - Anchored cleanly at the very bottom BELOW the weighted Game Zone so it never overlaps controls.
 * - Dragging or tapping moves the banner smoothly down out of the way (pausing & hiding AdView)
 *   or lifts the Game Zone higher for comfortable thumb clearance without destroying AdView.
 */
@Composable
fun MovableBottomBannerDock(
    isBannerVisible: Boolean,
    extraZoneLiftDp: Float,
    onSetBannerVisible: (Boolean) -> Unit,
    onExtraZoneLiftChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    adUnitId: String = AdMobManager.BANNER_AD_UNIT_ID
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current
    val canRequestAds by AdConsentManager.canRequestAds.collectAsState()
    val isSdkInitialized by AdMobManager.isSdkInitialized.collectAsState()
    var adViewRef by remember { mutableStateOf<AdView?>(null) }
    var needsReload by remember { mutableStateOf(false) }
    var hasLoadedAd by remember { mutableStateOf(false) }
    var lastRetryAtMs by remember { mutableLongStateOf(0L) }
    var dragAccumPx by remember { mutableFloatStateOf(0f) }

    val latestBannerVisible by rememberUpdatedState(isBannerVisible)
    val latestCanRequestAds by rememberUpdatedState(canRequestAds)
    val latestNeedsReload by rememberUpdatedState(needsReload)
    val latestHasLoadedAd by rememberUpdatedState(hasLoadedAd)

    val clampedLift = extraZoneLiftDp.coerceIn(0f, 56f)
    val animatedBannerHeight by animateDpAsState(
        targetValue = if (isBannerVisible && canRequestAds) 52.dp else 0.dp,
        animationSpec = tween(durationMillis = 200),
        label = "banner_dock_height"
    )
    val animatedLiftHeight by animateDpAsState(
        targetValue = if (isBannerVisible && canRequestAds) clampedLift.dp else 0.dp,
        animationSpec = tween(durationMillis = 120),
        label = "game_zone_lift"
    )

    // Retry banner load in place when visible & consented if a previous ad request failed
    LaunchedEffect(needsReload, isBannerVisible, adViewRef, canRequestAds) {
        val view = adViewRef ?: return@LaunchedEffect
        if (needsReload && isBannerVisible && canRequestAds) {
            delay(12_000L)
            val now = android.os.SystemClock.elapsedRealtime()
            if (needsReload && isBannerVisible && canRequestAds && now - lastRetryAtMs >= 10_000L) {
                lastRetryAtMs = now
                needsReload = false
                try {
                    view.loadAd(AdMobManager.buildAdRequest())
                } catch (_: Throwable) {
                    needsReload = true
                }
            }
        }
    }

    LaunchedEffect(isSdkInitialized, isBannerVisible, adViewRef, canRequestAds) {
        val view = adViewRef ?: return@LaunchedEffect
        if (isSdkInitialized && isBannerVisible && canRequestAds && (!hasLoadedAd || needsReload)) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastRetryAtMs >= 4_000L) {
                lastRetryAtMs = now
                needsReload = false
                try {
                    view.loadAd(AdMobManager.buildAdRequest())
                } catch (_: Throwable) {
                    needsReload = true
                }
            }
        }
    }

    // Keep AdView visibility and pause/resume strictly synced so hidden mode never records obscured impressions
    LaunchedEffect(isBannerVisible, adViewRef, canRequestAds) {
        val view = adViewRef ?: return@LaunchedEffect
        if (isBannerVisible && canRequestAds) {
            view.visibility = View.VISIBLE
            view.resume()
            val now = android.os.SystemClock.elapsedRealtime()
            if ((needsReload || !hasLoadedAd) && now - lastRetryAtMs >= 5_000L) {
                lastRetryAtMs = now
                needsReload = false
                try {
                    view.loadAd(AdMobManager.buildAdRequest())
                } catch (_: Throwable) {
                    needsReload = true
                }
            }
        } else {
            view.pause()
            view.visibility = View.GONE
        }
    }

    DisposableEffect(lifecycleOwner, adViewRef) {
        val view = adViewRef
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    if (latestBannerVisible && latestCanRequestAds && view != null) {
                        view.visibility = View.VISIBLE
                        view.resume()
                        val now = android.os.SystemClock.elapsedRealtime()
                        if ((latestNeedsReload || !latestHasLoadedAd) && now - lastRetryAtMs >= 10_000L) {
                            lastRetryAtMs = now
                            needsReload = false
                            try {
                                view.loadAd(AdMobManager.buildAdRequest())
                            } catch (_: Throwable) {
                                needsReload = true
                            }
                        }
                    }
                }
                Lifecycle.Event.ON_PAUSE -> view?.pause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xFF090D14))
            .testTag("movable_banner_dock")
    ) {
        // Adjustable Game-Zone Lift Cushion (when dragged upward while banner is docked)
        if (animatedLiftHeight > 0.dp) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(animatedLiftHeight)
                    .background(Color(0xFF0B111A))
            )
        }

        // Interactive Up/Down Drag & Tap Handle Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .background(Color(0xFF0F1722))
                .border(width = 1.dp, color = Color(0xFF233247))
                .pointerInput(isBannerVisible, clampedLift) {
                    val thresholdPx = with(density) { 18.dp.toPx() }
                    detectVerticalDragGestures(
                        onDragStart = { dragAccumPx = 0f },
                        onDragEnd = { dragAccumPx = 0f },
                        onDragCancel = { dragAccumPx = 0f },
                        onVerticalDrag = { _, dragAmount ->
                            dragAccumPx += dragAmount
                            if (dragAmount < 0f) {
                                // Dragging UP: bring banner up or lift Game Zone upward above banner
                                if (!isBannerVisible && dragAccumPx <= -thresholdPx) {
                                    onSetBannerVisible(true)
                                    dragAccumPx = 0f
                                } else if (isBannerVisible) {
                                    val deltaDp = with(density) { (-dragAmount).toDp().value }
                                    onExtraZoneLiftChange((clampedLift + deltaDp).coerceIn(0f, 56f))
                                }
                            } else if (dragAmount > 0f) {
                                // Dragging DOWN: lower Game Zone lift first, then tuck banner ad down out of the way
                                if (clampedLift > 0f) {
                                    val deltaDp = with(density) { dragAmount.toDp().value }
                                    onExtraZoneLiftChange((clampedLift - deltaDp).coerceIn(0f, 56f))
                                    dragAccumPx = 0f
                                } else if (isBannerVisible && dragAccumPx >= thresholdPx) {
                                    onSetBannerVisible(false)
                                    dragAccumPx = 0f
                                }
                            }
                        }
                    )
                }
                .clickable {
                    if (isBannerVisible) {
                        onExtraZoneLiftChange(0f)
                        onSetBannerVisible(false)
                    } else {
                        onSetBannerVisible(true)
                    }
                }
                .padding(horizontal = 12.dp)
                .testTag("banner_dock_handle"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.DragHandle,
                    contentDescription = "Move Game Zone",
                    tint = CyberCyan,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (isBannerVisible) "GAME ZONE ▲▼" else "FULL COMBAT MODE",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = if (isBannerVisible) CyberCyan else Color(0xFF94A3B8)
                )
            }

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFF172334))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (isBannerVisible) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                    contentDescription = if (isBannerVisible) "Drop Banner Ad" else "Show Banner Ad",
                    tint = AmberWarning,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(3.dp))
                Text(
                    text = if (isBannerVisible) "HIDE AD" else "SHOW AD",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    color = AmberWarning
                )
            }
        }

        // Smallest AdMob Banner Slot (AdSize.BANNER = 320x50) anchored at very bottom
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(animatedBannerHeight)
                .clipToBounds()
                .background(Color(0xFF090D14))
                .testTag("gameplay_admob_banner_slot"),
            contentAlignment = Alignment.Center
        ) {
            if (canRequestAds) {
                AndroidView(
                    modifier = Modifier.wrapContentSize(),
                    factory = { ctx ->
                        AdMobManager.initialize(ctx)
                        AdView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            )
                            setAdSize(AdSize.BANNER)
                            this.adUnitId = adUnitId
                            visibility = if (isBannerVisible) View.VISIBLE else View.GONE
                            adListener = object : AdListener() {
                                override fun onAdLoaded() {
                                    hasLoadedAd = true
                                    needsReload = false
                                }

                                override fun onAdFailedToLoad(error: LoadAdError) {
                                    hasLoadedAd = false
                                    needsReload = true
                                }
                            }
                            lastRetryAtMs = android.os.SystemClock.elapsedRealtime()
                            try {
                                loadAd(AdMobManager.buildAdRequest())
                            } catch (_: Throwable) {
                                needsReload = true
                            }
                            adViewRef = this
                        }
                    },
                    onRelease = { view ->
                        view.destroy()
                        if (adViewRef === view) {
                            adViewRef = null
                        }
                    }
                )
            }
        }
    }
}

/**
 * Dedicated Upper Horizontal AdMob Banner Strip for active landscape gameplay.
 * - Uses the smallest official AdMob banner size (AdSize.BANNER, 320x50).
 * - Anchored cleanly ABOVE the weighted Battlefield Box so it never covers hearts, Pause, or combat visuals.
 * - Preserves AdView load, retry, pause/resume, and hide/show lifecycle without destroying AdView on toggle.
 */
@Composable
fun UpperGameplayBannerDock(
    isBannerVisible: Boolean,
    onSetBannerVisible: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    adUnitId: String = AdMobManager.BANNER_AD_UNIT_ID
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val canRequestAds by AdConsentManager.canRequestAds.collectAsState()
    val isSdkInitialized by AdMobManager.isSdkInitialized.collectAsState()
    var adViewRef by remember { mutableStateOf<AdView?>(null) }
    var needsReload by remember { mutableStateOf(false) }
    var hasLoadedAd by remember { mutableStateOf(false) }
    var lastRetryAtMs by remember { mutableLongStateOf(0L) }

    val latestBannerVisible by rememberUpdatedState(isBannerVisible)
    val latestCanRequestAds by rememberUpdatedState(canRequestAds)
    val latestNeedsReload by rememberUpdatedState(needsReload)
    val latestHasLoadedAd by rememberUpdatedState(hasLoadedAd)

    val animatedBannerHeight by animateDpAsState(
        targetValue = if (isBannerVisible && canRequestAds) 52.dp else 0.dp,
        animationSpec = tween(durationMillis = 180),
        label = "upper_banner_dock_height"
    )

    LaunchedEffect(needsReload, isBannerVisible, adViewRef, canRequestAds) {
        val view = adViewRef ?: return@LaunchedEffect
        if (needsReload && isBannerVisible && canRequestAds) {
            delay(12_000L)
            val now = android.os.SystemClock.elapsedRealtime()
            if (needsReload && isBannerVisible && canRequestAds && now - lastRetryAtMs >= 10_000L) {
                lastRetryAtMs = now
                needsReload = false
                try {
                    view.loadAd(AdMobManager.buildAdRequest())
                } catch (_: Throwable) {
                    needsReload = true
                }
            }
        }
    }

    LaunchedEffect(isSdkInitialized, isBannerVisible, adViewRef, canRequestAds) {
        val view = adViewRef ?: return@LaunchedEffect
        if (isSdkInitialized && isBannerVisible && canRequestAds && (!hasLoadedAd || needsReload)) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastRetryAtMs >= 4_000L) {
                lastRetryAtMs = now
                needsReload = false
                try {
                    view.loadAd(AdMobManager.buildAdRequest())
                } catch (_: Throwable) {
                    needsReload = true
                }
            }
        }
    }

    LaunchedEffect(isBannerVisible, adViewRef, canRequestAds) {
        val view = adViewRef ?: return@LaunchedEffect
        if (isBannerVisible && canRequestAds) {
            view.visibility = View.VISIBLE
            view.resume()
            val now = android.os.SystemClock.elapsedRealtime()
            if ((needsReload || !hasLoadedAd) && now - lastRetryAtMs >= 5_000L) {
                lastRetryAtMs = now
                needsReload = false
                try {
                    view.loadAd(AdMobManager.buildAdRequest())
                } catch (_: Throwable) {
                    needsReload = true
                }
            }
        } else {
            view.pause()
            view.visibility = View.GONE
        }
    }

    DisposableEffect(lifecycleOwner, adViewRef) {
        val view = adViewRef
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    if (latestBannerVisible && latestCanRequestAds && view != null) {
                        view.visibility = View.VISIBLE
                        view.resume()
                        val now = android.os.SystemClock.elapsedRealtime()
                        if ((latestNeedsReload || !latestHasLoadedAd) && now - lastRetryAtMs >= 10_000L) {
                            lastRetryAtMs = now
                            needsReload = false
                            try {
                                view.loadAd(AdMobManager.buildAdRequest())
                            } catch (_: Throwable) {
                                needsReload = true
                            }
                        }
                    }
                }
                Lifecycle.Event.ON_PAUSE -> view?.pause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xFF090D14))
            .testTag("movable_banner_dock")
    ) {
        // Dedicated Top AdMob Banner Slot (320x50) separate from battlefield and HUD
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(animatedBannerHeight)
                .clipToBounds()
                .background(Color(0xFF090D14))
                .testTag("gameplay_admob_banner_slot"),
            contentAlignment = Alignment.Center
        ) {
            if (canRequestAds) {
                AndroidView(
                    modifier = Modifier.wrapContentSize(),
                    factory = { ctx ->
                        AdMobManager.initialize(ctx)
                        AdView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            )
                            setAdSize(AdSize.BANNER)
                            this.adUnitId = adUnitId
                            visibility = if (isBannerVisible) View.VISIBLE else View.GONE
                            adListener = object : AdListener() {
                                override fun onAdLoaded() {
                                    hasLoadedAd = true
                                    needsReload = false
                                }

                                override fun onAdFailedToLoad(error: LoadAdError) {
                                    hasLoadedAd = false
                                    needsReload = true
                                }
                            }
                            lastRetryAtMs = android.os.SystemClock.elapsedRealtime()
                            try {
                                loadAd(AdMobManager.buildAdRequest())
                            } catch (_: Throwable) {
                                needsReload = true
                            }
                            adViewRef = this
                        }
                    },
                    onRelease = { view ->
                        view.destroy()
                        if (adViewRef === view) {
                            adViewRef = null
                        }
                    }
                )
            }
        }

        // Upper Strip Divider & Ad Toggle Bar (48.dp accessible target on portrait/tablet; exact 22.dp slim bar on compact landscape < 450dp tall)
        val isCompactLandscapeHeight = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 450
        val handleSizeModifier = if (isCompactLandscapeHeight) {
            Modifier.height(22.dp)
        } else {
            Modifier.heightIn(min = 48.dp)
        }
        val handleVerticalPadding = if (isCompactLandscapeHeight) 0.dp else 6.dp
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(handleSizeModifier)
                .background(Color(0xFF0D1520))
                .border(width = 1.dp, color = Color(0xFF1E2D40))
                .clickable { onSetBannerVisible(!isBannerVisible) }
                .padding(horizontal = 12.dp, vertical = handleVerticalPadding)
                .testTag("banner_dock_handle"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (isBannerVisible) "TACTICAL COMMS BANNER" else "FULL COMBAT MODE",
                fontSize = 8.5.sp,
                lineHeight = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = if (isBannerVisible) CyberCyan else Color(0xFF94A3B8)
            )

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFF172334))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (isBannerVisible) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (isBannerVisible) "Hide Banner Ad" else "Show Banner Ad",
                    tint = AmberWarning,
                    modifier = Modifier.size(13.dp)
                )
                Spacer(modifier = Modifier.width(3.dp))
                Text(
                    text = if (isBannerVisible) "HIDE AD" else "SHOW AD",
                    fontSize = 8.5.sp,
                    lineHeight = 11.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    color = AmberWarning
                )
            }
        }
    }
}

