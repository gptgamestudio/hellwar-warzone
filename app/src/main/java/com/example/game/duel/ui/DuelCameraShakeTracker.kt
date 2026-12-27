package com.example.game.duel.ui

import com.example.game.duel.model.DuelStateSnapshot
import com.example.game.engine.Camera3D

/**
 * Allocation-free, snapshot-driven camera shake trigger shared by AI Duel and Online PvP.
 * Strictly visual: never alters simulation physics, damage, health, or outcomes.
 */
internal class DuelCameraShakeTracker {
    private var hasBaseline = false
    private var lastStepCount = -1L
    private var lastLocalPool = 0f
    private var lastRemotePool = 0f
    private var lastLocalAlive = true
    private var lastRemoteAlive = true

    fun reset() {
        hasBaseline = false
        lastStepCount = -1L
        lastLocalPool = 0f
        lastRemotePool = 0f
        lastLocalAlive = true
        lastRemoteAlive = true
    }

    /**
     * Inspects an authoritative/local duel snapshot and triggers bounded shake on hits or explosions.
     * Duplicate or stale step counts are safely ignored so interpolated frames never double-shake.
     */
    fun onSnapshot(
        localPoolRaw: Float,
        remotePoolRaw: Float,
        localAlive: Boolean,
        remoteAlive: Boolean,
        stepCount: Long,
        camera: Camera3D,
        screenShakeEnabled: Boolean,
        isReconnectJump: Boolean = false
    ): Float {
        val localPool = if (localPoolRaw.isFinite()) localPoolRaw.coerceAtLeast(0f) else 0f
        val remotePool = if (remotePoolRaw.isFinite()) remotePoolRaw.coerceAtLeast(0f) else 0f

        if (!hasBaseline || isReconnectJump) {
            hasBaseline = true
            lastStepCount = stepCount
            lastLocalPool = localPool
            lastRemotePool = remotePool
            lastLocalAlive = localAlive
            lastRemoteAlive = remoteAlive
            return 0f
        }

        if (stepCount >= 0L && stepCount <= lastStepCount) {
            return 0f
        }

        val localDamage = (lastLocalPool - localPool).coerceAtLeast(0f)
        val remoteDamage = (lastRemotePool - remotePool).coerceAtLeast(0f)
        val localDestroyed = lastLocalAlive && !localAlive
        val remoteDestroyed = lastRemoteAlive && !remoteAlive

        lastStepCount = stepCount
        lastLocalPool = localPool
        lastRemotePool = remotePool
        lastLocalAlive = localAlive
        lastRemoteAlive = remoteAlive

        if (!screenShakeEnabled) return 0f

        val shakeAmount = computeShakeImpulse(
            localDamage = localDamage,
            remoteDamage = remoteDamage,
            localDestroyed = localDestroyed,
            remoteDestroyed = remoteDestroyed
        )
        if (shakeAmount > 0f) {
            camera.addShake(shakeAmount)
        }
        return shakeAmount
    }

    fun onDuelSnapshot(
        snapshot: DuelStateSnapshot,
        camera: Camera3D,
        screenShakeEnabled: Boolean
    ): Float {
        val p1 = snapshot.player1
        val p2 = snapshot.player2
        return onSnapshot(
            localPoolRaw = p1.health + p1.armor + p1.shield,
            remotePoolRaw = p2.health + p2.armor + p2.shield,
            localAlive = p1.isAlive,
            remoteAlive = p2.isAlive,
            stepCount = snapshot.fixedStepCount,
            camera = camera,
            screenShakeEnabled = screenShakeEnabled
        )
    }

    companion object {
        const val LIGHT_HIT_SHAKE = 0.28f
        const val HEAVY_HIT_SHAKE = 0.72f
        const val OPPONENT_HIT_SHAKE = 0.22f
        const val OPPONENT_HEAVY_HIT_SHAKE = 0.56f
        const val EXPLOSION_SHAKE = 1.45f
        const val HEAVY_DAMAGE_THRESHOLD = 18f
        const val MIN_DAMAGE_EPSILON = 0.5f

        fun computeShakeImpulse(
            localDamage: Float,
            remoteDamage: Float,
            localDestroyed: Boolean,
            remoteDestroyed: Boolean
        ): Float {
            if (localDestroyed || remoteDestroyed) return EXPLOSION_SHAKE.coerceAtMost(Camera3D.MAX_SCREEN_SHAKE)
            var impulse = 0f
            if (localDamage >= HEAVY_DAMAGE_THRESHOLD) {
                impulse = maxOf(impulse, HEAVY_HIT_SHAKE)
            } else if (localDamage >= MIN_DAMAGE_EPSILON) {
                impulse = maxOf(impulse, LIGHT_HIT_SHAKE)
            }
            if (remoteDamage >= HEAVY_DAMAGE_THRESHOLD) {
                impulse = maxOf(impulse, OPPONENT_HEAVY_HIT_SHAKE)
            } else if (remoteDamage >= MIN_DAMAGE_EPSILON) {
                impulse = maxOf(impulse, OPPONENT_HIT_SHAKE)
            }
            return impulse.coerceIn(0f, Camera3D.MAX_SCREEN_SHAKE)
        }
    }
}
