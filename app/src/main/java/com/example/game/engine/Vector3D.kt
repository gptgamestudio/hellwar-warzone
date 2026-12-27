package com.example.game.engine

import androidx.compose.ui.geometry.Offset
import kotlin.math.cos
import kotlin.math.sin

data class Vector3D(
    var x: Float = 0f,
    var y: Float = 0f,
    var z: Float = 0f
) {
    operator fun plus(other: Vector3D) = Vector3D(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: Vector3D) = Vector3D(x - other.x, y - other.y, z - other.z)
    operator fun times(scalar: Float) = Vector3D(x * scalar, y * scalar, z * scalar)

    fun length(): Float = kotlin.math.sqrt(x * x + y * y + z * z)

    fun normalized(): Vector3D {
        val len = length()
        return if (len.isFinite() && len > 0.0001f) Vector3D(x / len, y / len, z / len) else Vector3D(0f, 0f, 0f)
    }
}

class Camera3D(
    var x: Float = 0f,
    var y: Float = DEFAULT_FOLLOW_Y,
    var z: Float = DEFAULT_FOLLOW_Z,
    var targetLeadY: Float = 8f
) {
    companion object {
        const val DEFAULT_FOLLOW_Y = -24.5f
        const val DEFAULT_FOLLOW_Z = 45.0f
        const val FOLLOW_HEIGHT_OFFSET = 35.5f
        const val DEFAULT_ZOOM = 1.0f
        const val MIN_ZOOM = 0.55f
        const val MAX_ZOOM = 1.65f
        const val ZOOM_STEP = 0.15f

        internal const val PLAYER_SCREEN_Y_ANCHOR = 0.780f
        internal const val MAX_WORLD_COORD = 1_000_000f
        internal const val MAX_REL_COORD = 50_000f
        internal const val MAX_SAFE_VELOCITY = 500f
        internal const val VELOCITY_DEADZONE = 0.75f
        internal const val MAX_SCREEN_SHAKE = 1.6f
        internal const val MAX_SHAKE_OFFSET_X = 0.85f
        internal const val MAX_SHAKE_OFFSET_Y = 0.50f
        private const val LEAD_SMOOTH_RATE_X = 6.5f
        private const val LEAD_SMOOTH_RATE_Y = 5.5f
        private const val LEAD_SMOOTH_RATE_Z = 5.0f
        private const val SHAKE_DECAY_RATE = 9.5f
        private const val PITCH_DEGREES = 54.0
        private val PITCH_RAD: Float = Math.toRadians(PITCH_DEGREES).toFloat()
        private val PITCH_COS: Float = cos(PITCH_RAD)
        private val PITCH_SIN: Float = sin(PITCH_RAD)
    }

    var zoom: Float = DEFAULT_ZOOM
    var targetZoom: Float = DEFAULT_ZOOM
    var screenShake: Float = 0f
    private var shakeOffsetX: Float = 0f
    private var shakeOffsetY: Float = 0f
    private var shakePhase: Float = 0f

    internal var smoothedLeadX: Float = 0f
    internal var smoothedLeadY: Float = 0f
    internal var smoothedLeadZ: Float = 0f
    internal var smoothedSouthBlend: Float = 0f

    fun resetFollowState() {
        screenShake = 0f
        shakeOffsetX = 0f
        shakeOffsetY = 0f
        shakePhase = 0f
        smoothedLeadX = 0f
        smoothedLeadY = 0f
        smoothedLeadZ = 0f
        smoothedSouthBlend = 0f
    }

    fun setZoomImmediate(value: Float) {
        val clamped = if (value.isFinite()) value.coerceIn(MIN_ZOOM, MAX_ZOOM) else DEFAULT_ZOOM
        zoom = clamped
        targetZoom = clamped
    }

    fun zoomIn(step: Float = ZOOM_STEP): Float {
        val safeStep = if (step.isFinite() && step > 0f) step else ZOOM_STEP
        val next = (targetZoom + safeStep).coerceIn(MIN_ZOOM, MAX_ZOOM)
        targetZoom = next
        zoom = next
        return zoom
    }

    fun zoomOut(step: Float = ZOOM_STEP): Float {
        val safeStep = if (step.isFinite() && step > 0f) step else ZOOM_STEP
        val next = (targetZoom - safeStep).coerceIn(MIN_ZOOM, MAX_ZOOM)
        targetZoom = next
        zoom = next
        return zoom
    }

    fun resetZoom() {
        zoom = DEFAULT_ZOOM
        targetZoom = DEFAULT_ZOOM
    }

    fun addShake(amount: Float) {
        if (!amount.isFinite() || amount <= 0f) return
        val current = if (screenShake.isFinite()) screenShake.coerceIn(0f, MAX_SCREEN_SHAKE) else 0f
        screenShake = maxOf(current, amount.coerceIn(0f, MAX_SCREEN_SHAKE))
    }

    /**
     * Advances capped, damped harmonic camera shake independently so Duel and Online cameras
     * share identical frame-rate-independent shake behavior with Endless mode.
     */
    fun updateShake(delta: Float) {
        val safeDelta = if (delta.isFinite()) delta.coerceIn(0.0001f, 0.16f) else 0.016f
        if (!screenShake.isFinite()) screenShake = 0f
        if (!shakePhase.isFinite()) shakePhase = 0f

        if (screenShake > 0.02f) {
            val cappedShake = screenShake.coerceIn(0f, MAX_SCREEN_SHAKE)
            shakePhase = (shakePhase + safeDelta * 46.0f) % (kotlin.math.PI.toFloat() * 200f)
            val normAmp = cappedShake * 0.5f
            shakeOffsetX = (sin(shakePhase * 1.13f) * normAmp).coerceIn(-MAX_SHAKE_OFFSET_X, MAX_SHAKE_OFFSET_X)
            shakeOffsetY = (cos(shakePhase * 1.47f) * normAmp * 0.6f).coerceIn(-MAX_SHAKE_OFFSET_Y, MAX_SHAKE_OFFSET_Y)
            screenShake = cappedShake * kotlin.math.exp(-SHAKE_DECAY_RATE * safeDelta)
            if (!screenShake.isFinite() || screenShake <= 0.02f) {
                screenShake = 0f
                shakeOffsetX = 0f
                shakeOffsetY = 0f
                shakePhase = 0f
            }
        } else {
            screenShake = 0f
            shakeOffsetX = 0f
            shakeOffsetY = 0f
            shakePhase = 0f
        }
    }

    internal fun currentShakeOffsetForTest(): Pair<Float, Float> = shakeOffsetX to shakeOffsetY

    fun updateFollow(
        targetX: Float,
        targetY: Float,
        delta: Float,
        velX: Float = 0f,
        velY: Float = 0f,
        targetZ: Float = 9.5f,
        velZ: Float = 0f
    ) {
        val safeDelta = if (delta.isFinite()) delta.coerceIn(0.0001f, 0.16f) else 0.016f

        if (!x.isFinite()) x = 0f
        if (!y.isFinite()) y = DEFAULT_FOLLOW_Y
        if (!z.isFinite()) z = DEFAULT_FOLLOW_Z
        if (!zoom.isFinite()) zoom = DEFAULT_ZOOM
        if (!targetZoom.isFinite()) targetZoom = DEFAULT_ZOOM
        if (!screenShake.isFinite()) screenShake = 0f
        if (!smoothedLeadX.isFinite()) smoothedLeadX = 0f
        if (!smoothedLeadY.isFinite()) smoothedLeadY = 0f
        if (!smoothedLeadZ.isFinite()) smoothedLeadZ = 0f
        if (!shakePhase.isFinite()) shakePhase = 0f

        val safeTargetX = if (targetX.isFinite()) {
            targetX.coerceIn(-MAX_WORLD_COORD, MAX_WORLD_COORD)
        } else {
            x.coerceIn(-MAX_WORLD_COORD, MAX_WORLD_COORD)
        }
        val safeTargetY = if (targetY.isFinite()) {
            targetY.coerceIn(-MAX_WORLD_COORD, MAX_WORLD_COORD)
        } else {
            (y - DEFAULT_FOLLOW_Y).coerceIn(-MAX_WORLD_COORD, MAX_WORLD_COORD)
        }
        val safeTargetZ = if (targetZ.isFinite()) targetZ.coerceIn(0f, 100f) else 9.5f

        val rawVelX = if (velX.isFinite()) velX.coerceIn(-MAX_SAFE_VELOCITY, MAX_SAFE_VELOCITY) else 0f
        val rawVelY = if (velY.isFinite()) velY.coerceIn(-MAX_SAFE_VELOCITY, MAX_SAFE_VELOCITY) else 0f
        val rawVelZ = if (velZ.isFinite()) velZ.coerceIn(-MAX_SAFE_VELOCITY, MAX_SAFE_VELOCITY) else 0f
        val safeVelX = if (kotlin.math.abs(rawVelX) < VELOCITY_DEADZONE) 0f else rawVelX
        val safeVelY = if (kotlin.math.abs(rawVelY) < VELOCITY_DEADZONE) 0f else rawVelY
        val safeVelZ = if (kotlin.math.abs(rawVelZ) < VELOCITY_DEADZONE) 0f else rawVelZ

        // Smooth velocity look-ahead prevents abrupt target flips and jitter during rapid reversals or stops
        val desiredLeadX = (safeVelX * 0.12f).coerceIn(-4.0f, 4.0f)
        val desiredLeadY = (safeVelY * 0.03f).coerceIn(-2.0f, 0.9f)
        val desiredLeadZ = (safeVelZ * 0.14f).coerceIn(-0.8f, 0.9f)
        val leadAlphaX = 1f - kotlin.math.exp(-LEAD_SMOOTH_RATE_X * safeDelta)
        val leadAlphaY = 1f - kotlin.math.exp(-LEAD_SMOOTH_RATE_Y * safeDelta)
        val leadAlphaZ = 1f - kotlin.math.exp(-LEAD_SMOOTH_RATE_Z * safeDelta)
        smoothedLeadX += (desiredLeadX - smoothedLeadX) * leadAlphaX
        smoothedLeadY += (desiredLeadY - smoothedLeadY) * leadAlphaY
        smoothedLeadZ += (desiredLeadZ - smoothedLeadZ) * leadAlphaZ

        val speedZoomZ = (kotlin.math.abs(safeVelY) * 0.025f).coerceIn(0f, 0.9f)
        val targetCamX = (safeTargetX + smoothedLeadX).coerceIn(-MAX_WORLD_COORD, MAX_WORLD_COORD)
        val targetCamY = (safeTargetY + DEFAULT_FOLLOW_Y + smoothedLeadY).coerceIn(-MAX_WORLD_COORD, MAX_WORLD_COORD)
        val targetCamZ = (safeTargetZ + FOLLOW_HEIGHT_OFFSET + smoothedLeadZ + speedZoomZ).coerceIn(36.0f, 51.0f)

        val smoothX = 1f - kotlin.math.exp(-7.5f * safeDelta)
        val smoothY = 1f - kotlin.math.exp(-8.5f * safeDelta)
        val smoothZ = 1f - kotlin.math.exp(-4.8f * safeDelta)
        val smoothZoom = 1f - kotlin.math.exp(-10.0f * safeDelta)

        val nextX = x + (targetCamX - x) * smoothX
        val nextY = y + (targetCamY - y) * smoothY
        val nextZ = (z + (targetCamZ - z) * smoothZ).coerceIn(32.0f, 52.0f)
        val nextZoom = (zoom + (targetZoom - zoom) * smoothZoom).coerceIn(MIN_ZOOM, MAX_ZOOM)

        x = if (nextX.isFinite()) nextX.coerceIn(-MAX_WORLD_COORD, MAX_WORLD_COORD) else targetCamX
        y = if (nextY.isFinite()) nextY.coerceIn(-MAX_WORLD_COORD, MAX_WORLD_COORD) else targetCamY
        z = if (nextZ.isFinite()) nextZ else DEFAULT_FOLLOW_Z
        zoom = if (nextZoom.isFinite()) nextZoom else DEFAULT_ZOOM

        // Capped, damped harmonic camera shake avoids harsh white-noise jitter and preserves framing near edges
        updateShake(safeDelta)
    }

    /**
     * Projects a 3D world coordinate (x, y, z) to 2D screen coordinate.
     * World space:
     *   X: -240 to +240 (horizontal open world)
     *   Y: Forward flight direction (+Y is toward top of screen)
     *   Z: Altitude (0 is ground, 9.5 is helicopter flight altitude)
     */
    fun project(
        world: Vector3D,
        screenWidth: Float,
        screenHeight: Float
    ): ProjectedPoint? {
        if (!screenWidth.isFinite() || !screenHeight.isFinite() || screenWidth <= 0f || screenHeight <= 0f) {
            return null
        }
        if (!world.x.isFinite() || !world.y.isFinite() || !world.z.isFinite()) return null
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return null

        val safeShakeX = if (shakeOffsetX.isFinite()) shakeOffsetX.coerceIn(-MAX_SHAKE_OFFSET_X, MAX_SHAKE_OFFSET_X) else 0f
        val safeShakeY = if (shakeOffsetY.isFinite()) shakeOffsetY.coerceIn(-MAX_SHAKE_OFFSET_Y, MAX_SHAKE_OFFSET_Y) else 0f

        // Coherent per-frame camera shake across all projected vertices (zero tearing)
        val relX = (world.x - x).coerceIn(-MAX_REL_COORD, MAX_REL_COORD) + safeShakeX
        val relY = (world.y - y).coerceIn(-MAX_REL_COORD, MAX_REL_COORD) + safeShakeY
        val relZ = (world.z - z).coerceIn(-MAX_REL_COORD, MAX_REL_COORD)

        // Precomputed 54-degree camera pitch angle frames player noticeably lower while preserving full upper combat arena
        val depth = relY * PITCH_COS - relZ * PITCH_SIN
        val height = relY * PITCH_SIN + relZ * PITCH_COS

        if (!depth.isFinite() || !height.isFinite() || depth <= 1.0f) return null // Behind camera plane

        // Responsive FOV preserves exact landscape framing and adapts narrow portrait widths cleanly
        val safeZoom = if (zoom.isFinite()) zoom.coerceIn(MIN_ZOOM, MAX_ZOOM) else DEFAULT_ZOOM
        val rawBaseFov = (screenHeight * 0.313f).coerceIn(120.0f, 560.0f)
        val baseFov = if (screenWidth < screenHeight) {
            minOf(rawBaseFov, (screenWidth * 0.313f).coerceIn(120.0f, 560.0f))
        } else {
            rawBaseFov
        }
        val fov = baseFov * safeZoom
        val scale = fov / depth
        if (!scale.isFinite()) return null

        val projX = (screenWidth * 0.5f) + (relX * scale)
        // Position player helicopter comfortably lower on screen (~79% down) for wide upper combat visibility without bottom tail clipping
        val projY = (screenHeight * PLAYER_SCREEN_Y_ANCHOR) - (height * scale)
        if (!projX.isFinite() || !projY.isFinite()) return null

        return ProjectedPoint(
            screenPos = Offset(projX, projY),
            scale = scale,
            depth = depth
        )
    }
}

data class ProjectedPoint(
    val screenPos: Offset,
    val scale: Float,
    val depth: Float
)
