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
    }

    var zoom: Float = DEFAULT_ZOOM
    var targetZoom: Float = DEFAULT_ZOOM
    var screenShake: Float = 0f
    private var shakeOffsetX: Float = 0f
    private var shakeOffsetY: Float = 0f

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

        // Smooth aerial camera tracking with wider battlefield follow framing & subtle velocity look-ahead
        val leadX = (velX * 0.12f).coerceIn(-4.0f, 4.0f)
        val leadY = (velY * 0.03f).coerceIn(-2.0f, 0.9f)
        val leadZ = (velZ * 0.14f).coerceIn(-0.8f, 0.9f)
        val speedZoomZ = (kotlin.math.abs(velY) * 0.025f).coerceIn(0f, 0.9f)
        val targetCamX = targetX + leadX
        val targetCamY = targetY + DEFAULT_FOLLOW_Y + leadY
        val targetCamZ = (targetZ + FOLLOW_HEIGHT_OFFSET + leadZ + speedZoomZ).coerceIn(36.0f, 51.0f)

        val smoothX = 1f - kotlin.math.exp(-7.5f * safeDelta)
        val smoothY = 1f - kotlin.math.exp(-8.5f * safeDelta)
        val smoothZ = 1f - kotlin.math.exp(-4.8f * safeDelta)
        val smoothZoom = 1f - kotlin.math.exp(-10.0f * safeDelta)

        x += (targetCamX - x) * smoothX
        y += (targetCamY - y) * smoothY
        z = (z + (targetCamZ - z) * smoothZ).coerceIn(32.0f, 52.0f)
        zoom = (zoom + (targetZoom - zoom) * smoothZoom).coerceIn(MIN_ZOOM, MAX_ZOOM)

        if (screenShake > 0.02f) {
            shakeOffsetX = (Math.random().toFloat() - 0.5f) * screenShake
            shakeOffsetY = (Math.random().toFloat() - 0.5f) * screenShake * 0.6f
            screenShake -= screenShake * (1f - kotlin.math.exp(-7.5f * safeDelta))
        } else {
            screenShake = 0f
            shakeOffsetX = 0f
            shakeOffsetY = 0f
        }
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
        // Coherent per-frame camera shake across all projected vertices (zero tearing)
        val relX = world.x - x + shakeOffsetX
        val relY = world.y - y + shakeOffsetY
        val relZ = world.z - z

        // 54-degree camera pitch angle frames player noticeably lower while preserving full upper combat arena
        val pitchRad = Math.toRadians(54.0).toFloat()
        val cosP = cos(pitchRad)
        val sinP = sin(pitchRad)

        // Rotate world Y and Z around camera X axis
        val depth = relY * cosP - relZ * sinP
        val height = relY * sinP + relZ * cosP

        if (!depth.isFinite() || !height.isFinite() || depth <= 1.0f) return null // Behind camera plane

        // Responsive FOV proportional to screen height and camera zoom so all battlefield visuals scale together
        val safeZoom = if (zoom.isFinite()) zoom.coerceIn(MIN_ZOOM, MAX_ZOOM) else DEFAULT_ZOOM
        val baseFov = (screenHeight * 0.313f).coerceIn(120.0f, 560.0f)
        val fov = baseFov * safeZoom
        val scale = fov / depth
        if (!scale.isFinite()) return null

        val projX = (screenWidth / 2f) + (relX * scale)
        // Position player helicopter comfortably lower on screen (~79% down) for wide upper combat visibility without bottom tail clipping
        val projY = (screenHeight * 0.780f) - (height * scale)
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
