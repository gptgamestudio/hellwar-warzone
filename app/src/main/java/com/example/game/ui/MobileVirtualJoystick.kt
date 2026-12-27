package com.example.game.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.CyberCyan
import kotlin.math.sqrt

/**
 * Pure analog math and responsive sizing rules shared across Endless, AI Duel, and Online Duel
 * joysticks so every mode delivers consistent large-format 360-degree mobile control.
 */
object MobileJoystickMath {
    const val SMALL_COMPACT_HEIGHT_DP = 305f
    const val MEDIUM_COMPACT_HEIGHT_DP = 335f
    const val TALL_PHONE_HEIGHT_DP = 370f
    const val MAX_WIDTH_FRACTION = 0.28f

    const val MIN_JOYSTICK_DP = 84f
    const val SMALL_COMPACT_JOYSTICK_DP = 84f
    const val MEDIUM_COMPACT_JOYSTICK_DP = 114f
    const val TALL_PHONE_JOYSTICK_DP = 132f
    const val DEFAULT_LARGE_JOYSTICK_DP = 144f

    const val TRAVEL_RADIUS_FRACTION = 0.36f
    const val MAX_ANCHOR_DRIFT_FRACTION = 0.42f
    const val DEADZONE_FRACTION = 0.08f

    data class JoystickOutput(
        val inputX: Float,
        val inputY: Float,
        val knobOffset: Offset
    )

    /**
     * Computes a comfortable circular joystick diameter in dp adapted to available viewport space.
     * - Short landscape phones w/ banner (< 305dp avail height): 116.dp
     * - Standard landscape phones w/ banner (305..334dp): 128.dp
     * - Tall landscape phones w/ banner (335..369dp): 136.dp
     * - Full-height phones / tablets (>= 370dp): 144.dp
     * Capped at 28% of available width (minimum 96.dp) to preserve the open center corridor.
     */
    fun computeSizeDp(maxWidthDp: Float, maxHeightDp: Float): Float {
        val safeW = if (maxWidthDp.isFinite() && maxWidthDp > 0f) maxWidthDp else 844f
        val safeH = if (maxHeightDp.isFinite() && maxHeightDp > 0f) maxHeightDp else 390f
        val byHeight = when {
            safeH < SMALL_COMPACT_HEIGHT_DP -> SMALL_COMPACT_JOYSTICK_DP
            safeH < MEDIUM_COMPACT_HEIGHT_DP -> MEDIUM_COMPACT_JOYSTICK_DP
            safeH < TALL_PHONE_HEIGHT_DP -> TALL_PHONE_JOYSTICK_DP
            else -> DEFAULT_LARGE_JOYSTICK_DP
        }
        val widthCap = (safeW * MAX_WIDTH_FRACTION).coerceAtLeast(MIN_JOYSTICK_DP)
        return minOf(byHeight, widthCap)
    }

    fun computeSize(maxWidth: Dp, maxHeight: Dp): Dp =
        computeSizeDp(maxWidth.value, maxHeight.value).dp

    /**
     * Computes the clamped floating anchor offset relative to the pad center on touch-down so
     * slightly off-center thumb taps begin smoothly at (0, 0) instead of jumping immediately.
     */
    fun computeAnchorOffset(
        touchPosition: Offset,
        widthPx: Float,
        heightPx: Float
    ): Offset {
        if (!touchPosition.x.isFinite() || !touchPosition.y.isFinite() ||
            !widthPx.isFinite() || !heightPx.isFinite() || widthPx <= 0f || heightPx <= 0f
        ) {
            return Offset.Zero
        }
        val centerX = widthPx * 0.5f
        val centerY = heightPx * 0.5f
        val maxRadius = (minOf(widthPx, heightPx) * TRAVEL_RADIUS_FRACTION).coerceAtLeast(1f)
        val maxAnchor = maxRadius * MAX_ANCHOR_DRIFT_FRACTION

        val dx = touchPosition.x - centerX
        val dy = touchPosition.y - centerY
        val dist = sqrt(dx * dx + dy * dy)
        if (!dist.isFinite() || dist <= 0.001f) return Offset.Zero
        val scale = if (dist > maxAnchor) maxAnchor / dist else 1f
        return Offset(dx * scale, dy * scale)
    }

    /**
     * Maps a pointer position relative to the gesture anchor into a radially normalized 360-degree
     * analog vector where sqrt(x^2 + y^2) <= 1.0 (diagonal movement is never faster) and applies
     * a smooth radial deadzone to eliminate jitter around rest.
     */
    fun computeOutput(
        pointerPosition: Offset,
        widthPx: Float,
        heightPx: Float,
        anchorOffset: Offset = Offset.Zero
    ): JoystickOutput {
        if (!pointerPosition.x.isFinite() || !pointerPosition.y.isFinite() ||
            !widthPx.isFinite() || !heightPx.isFinite() || widthPx <= 0f || heightPx <= 0f ||
            !anchorOffset.x.isFinite() || !anchorOffset.y.isFinite()
        ) {
            return JoystickOutput(0f, 0f, Offset.Zero)
        }

        val maxRadius = (minOf(widthPx, heightPx) * TRAVEL_RADIUS_FRACTION).coerceAtLeast(1f)
        val originX = (widthPx * 0.5f) + anchorOffset.x
        val originY = (heightPx * 0.5f) + anchorOffset.y

        val dx = pointerPosition.x - originX
        val dy = pointerPosition.y - originY
        val dist = sqrt(dx * dx + dy * dy)
        if (!dist.isFinite() || dist <= 0.001f) {
            return JoystickOutput(0f, 0f, anchorOffset)
        }

        val clampedDist = dist.coerceAtMost(maxRadius)
        val dirX = dx / dist
        val dirY = dy / dist

        // Clamp visual knob travel inside the circular outer rim so re-entry never jumps
        val visualOffsetX = anchorOffset.x + dirX * clampedDist
        val visualOffsetY = anchorOffset.y + dirY * clampedDist
        val maxVisualDist = (minOf(widthPx, heightPx) * 0.42f).coerceAtLeast(maxRadius)
        val visualDist = sqrt(visualOffsetX * visualOffsetX + visualOffsetY * visualOffsetY)
        val visualScale = if (visualDist > maxVisualDist && visualDist > 0.001f) maxVisualDist / visualDist else 1f
        val knobOffset = Offset(visualOffsetX * visualScale, visualOffsetY * visualScale)

        val rawMag = (clampedDist / maxRadius).coerceIn(0f, 1f)
        if (rawMag <= DEADZONE_FRACTION) {
            return JoystickOutput(0f, 0f, knobOffset)
        }

        // Smoothly rescale magnitude outside deadzone from 0.0 to 1.0 (true circular normalization)
        val normalizedMag = ((rawMag - DEADZONE_FRACTION) / (1f - DEADZONE_FRACTION)).coerceIn(0f, 1f)
        val inputX = (dirX * normalizedMag).coerceIn(-1f, 1f)
        // Screen Y increases downward; game +Y flight points upward
        val inputY = (-dirY * normalizedMag).coerceIn(-1f, 1f)
        return JoystickOutput(inputX, inputY, knobOffset)
    }
}

/**
 * Large, responsive 360-degree circular mobile joystick shared by Endless, AI Duel, and Online Duel.
 * Tracks only its locked pointerId so multi-touch weapon actions remain uninterrupted.
 */
@Composable
internal fun MobileVirtualJoystick(
    sizeDp: Dp,
    isEnabled: Boolean,
    contentDescriptionText: String,
    onVectorChange: (Float, Float) -> Unit,
    onResetInput: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var targetKnobOffset by remember { mutableStateOf(Offset.Zero) }
    var isDragging by remember { mutableStateOf(false) }

    // Instant tracking while dragging; crisp non-bouncy spring return on release
    val releasedKnobOffset by animateOffsetAsState(
        targetValue = targetKnobOffset,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessHigh
        ),
        label = "joystick_knob_return"
    )
    val displayedKnobOffset = if (isDragging) targetKnobOffset else releasedKnobOffset

    val currentEnabled by rememberUpdatedState(isEnabled)
    val currentOnVectorChange by rememberUpdatedState(onVectorChange)
    val currentOnResetInput by rememberUpdatedState(onResetInput)

    DisposableEffect(Unit) {
        onDispose {
            targetKnobOffset = Offset.Zero
            isDragging = false
            val reset = currentOnResetInput
            if (reset != null) reset() else currentOnVectorChange(0f, 0f)
        }
    }

    LaunchedEffect(isEnabled) {
        if (!isEnabled) {
            targetKnobOffset = Offset.Zero
            isDragging = false
            currentOnVectorChange(0f, 0f)
        }
    }

    Box(
        modifier = modifier
            .size(sizeDp)
            .semantics { contentDescription = contentDescriptionText }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val activePointerId = down.id
                    if (!currentEnabled) {
                        targetKnobOffset = Offset.Zero
                        isDragging = false
                        currentOnVectorChange(0f, 0f)
                        return@awaitEachGesture
                    }

                    val widthPx = size.width.toFloat().coerceAtLeast(1f)
                    val heightPx = size.height.toFloat().coerceAtLeast(1f)
                    val anchorOffset = MobileJoystickMath.computeAnchorOffset(
                        touchPosition = down.position,
                        widthPx = widthPx,
                        heightPx = heightPx
                    )
                    isDragging = true
                    targetKnobOffset = anchorOffset
                    // Start cleanly at zero vector on touch-down to eliminate accidental jumps
                    currentOnVectorChange(0f, 0f)
                    down.consume()

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == activePointerId }
                            if (change == null || !change.pressed) break

                            if (!currentEnabled) {
                                currentOnVectorChange(0f, 0f)
                                targetKnobOffset = Offset.Zero
                                break
                            }

                            val output = MobileJoystickMath.computeOutput(
                                pointerPosition = change.position,
                                widthPx = size.width.toFloat().coerceAtLeast(1f),
                                heightPx = size.height.toFloat().coerceAtLeast(1f),
                                anchorOffset = anchorOffset
                            )
                            targetKnobOffset = output.knobOffset
                            currentOnVectorChange(output.inputX, output.inputY)
                            change.consume()
                        }
                    } finally {
                        targetKnobOffset = Offset.Zero
                        isDragging = false
                        currentOnVectorChange(0f, 0f)
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width * 0.5f, size.height * 0.5f)
            val outerRadius = (minOf(size.width, size.height) * 0.5f - 3f).coerceAtLeast(1f)
            val innerRingRadius = outerRadius * 0.66f
            val knobRadius = outerRadius * 0.36f
            val knobCenter = Offset(
                x = center.x + displayedKnobOffset.x,
                y = center.y + displayedKnobOffset.y
            )

            // Outer translucent radar pad
            drawCircle(
                brush = Brush.radialGradient(
                    colors = if (isEnabled) {
                        listOf(Color(0x88102438), Color(0x6608121D))
                    } else {
                        listOf(Color(0x440D1B2A), Color(0x33070E16))
                    },
                    center = center,
                    radius = outerRadius
                ),
                radius = outerRadius,
                center = center
            )

            // Outer boundary ring
            drawCircle(
                color = when {
                    !isEnabled -> CyberCyan.copy(alpha = 0.25f)
                    isDragging -> CyberCyan
                    else -> CyberCyan.copy(alpha = 0.68f)
                },
                radius = outerRadius,
                center = center,
                style = Stroke(width = if (isDragging) 3.5f else 2.4f)
            )

            // Inner reference guide ring
            drawCircle(
                color = CyberCyan.copy(alpha = if (isEnabled) 0.26f else 0.10f),
                radius = innerRingRadius,
                center = center,
                style = Stroke(width = 1.4f)
            )

            // 8-point compass ticks (4 crisp cardinals + 4 subtle diagonals)
            val cardTick = outerRadius * 0.81f
            val diagTick = cardTick * 0.70710677f
            val cardAlpha = if (isEnabled) 0.58f else 0.18f
            val diagAlpha = if (isEnabled) 0.28f else 0.08f
            drawCircle(CyberCyan.copy(alpha = cardAlpha), 3.0f, Offset(center.x, center.y - cardTick))
            drawCircle(CyberCyan.copy(alpha = cardAlpha), 3.0f, Offset(center.x, center.y + cardTick))
            drawCircle(CyberCyan.copy(alpha = cardAlpha), 3.0f, Offset(center.x - cardTick, center.y))
            drawCircle(CyberCyan.copy(alpha = cardAlpha), 3.0f, Offset(center.x + cardTick, center.y))
            drawCircle(CyberCyan.copy(alpha = diagAlpha), 2.0f, Offset(center.x + diagTick, center.y - diagTick))
            drawCircle(CyberCyan.copy(alpha = diagAlpha), 2.0f, Offset(center.x - diagTick, center.y - diagTick))
            drawCircle(CyberCyan.copy(alpha = diagAlpha), 2.0f, Offset(center.x + diagTick, center.y + diagTick))
            drawCircle(CyberCyan.copy(alpha = diagAlpha), 2.0f, Offset(center.x - diagTick, center.y + diagTick))

            // Subtle directional tether line while dragging for tactile heading feedback
            if (isDragging && isEnabled) {
                drawLine(
                    color = CyberCyan.copy(alpha = 0.45f),
                    start = center,
                    end = knobCenter,
                    strokeWidth = 3.5f,
                    cap = StrokeCap.Round
                )
            }

            // Soft glow halo behind active thumb knob
            if (isDragging && isEnabled) {
                drawCircle(
                    color = CyberCyan.copy(alpha = 0.22f),
                    radius = knobRadius * 1.24f,
                    center = knobCenter
                )
            }

            // Large high-contrast thumb knob
            drawCircle(
                brush = Brush.radialGradient(
                    colors = if (isEnabled) {
                        listOf(
                            Color(0xFFA5F3FC),
                            if (isDragging) Color(0xFF00BCD4) else Color(0xFF0284C7),
                            Color(0xE0082F49)
                        )
                    } else {
                        listOf(
                            Color(0x66475569),
                            Color(0x66334155),
                            Color(0x660F172A)
                        )
                    },
                    center = knobCenter,
                    radius = knobRadius
                ),
                radius = knobRadius,
                center = knobCenter
            )
            drawCircle(
                color = Color.White.copy(
                    alpha = when {
                        !isEnabled -> 0.25f
                        isDragging -> 0.95f
                        else -> 0.72f
                    }
                ),
                radius = knobRadius,
                center = knobCenter,
                style = Stroke(width = if (isDragging) 2.6f else 2.0f)
            )
            // Inner thumb grip highlight ring
            drawCircle(
                color = Color.White.copy(alpha = if (isDragging) 0.45f else 0.25f),
                radius = knobRadius * 0.48f,
                center = knobCenter,
                style = Stroke(width = 1.2f)
            )
        }
    }
}
