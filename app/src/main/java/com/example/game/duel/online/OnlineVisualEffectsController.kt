package com.example.game.duel.online

import androidx.compose.ui.graphics.Color
import com.example.game.duel.model.DuelParticle
import com.example.game.duel.model.PilotSlot
import com.example.game.duel.ui.DuelCameraShakeTracker
import com.example.game.engine.Camera3D
import com.example.game.engine.Vector3D
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure event-driven local visual effects generator for Global 1v1 Online PvP.
 *
 * Security & authority invariants:
 * - Compact Snapshot v2 carries no particle stream; all effects are derived strictly from
 *   authoritative server snapshot deltas (durability drops, alive transitions, flare activations).
 * - Never invents damage, hits, physics, cooldowns, or outcomes.
 * - Ignores duplicate/stale ticks so 60/90/120 Hz visual interpolation never double-spawns effects.
 * - Re-syncs silently across reconnect tick gaps so missed ticks never fire stale bursts.
 * - Enforces a strict particle cap and finite-value cleanup.
 */
internal class OnlineVisualEffectsController(
    private val maxParticles: Int = MAX_ONLINE_PARTICLES
) {
    private val particles = ArrayList<DuelParticle>(maxParticles.coerceAtLeast(16))
    private val shakeTracker = DuelCameraShakeTracker()

    private var hasBaseline = false
    private var lastMatchId: String? = null
    private var lastTick = -1L
    private var lastP1Pool = 0f
    private var lastP2Pool = 0f
    private var lastP1Alive = true
    private var lastP2Alive = true
    private var lastP1Flare = false
    private var lastP2Flare = false
    private var spawnPhase = 0

    val activeParticles: List<DuelParticle> get() = particles

    fun reset() {
        particles.clear()
        shakeTracker.reset()
        hasBaseline = false
        lastMatchId = null
        lastTick = -1L
        lastP1Pool = 0f
        lastP2Pool = 0f
        lastP1Alive = true
        lastP2Alive = true
        lastP1Flare = false
        lastP2Flare = false
        spawnPhase = 0
    }

    /**
     * Advances local particle lifetimes and removes expired or invalid particles.
     */
    fun step(deltaSec: Float) {
        if (!deltaSec.isFinite() || deltaSec <= 0f) return
        val dt = deltaSec.coerceIn(0.0001f, 0.1f)
        var i = particles.size - 1
        while (i >= 0) {
            val pt = particles[i]
            pt.life -= dt
            if (!pt.life.isFinite() || !pt.maxLife.isFinite() || pt.maxLife <= 0f || pt.life <= 0f) {
                particles.removeAt(i)
            } else {
                pt.pos.x += pt.velocity.x * dt
                pt.pos.y += pt.velocity.y * dt
                pt.pos.z += pt.velocity.z * dt
                if (!pt.pos.x.isFinite() || !pt.pos.y.isFinite() || !pt.pos.z.isFinite()) {
                    particles.removeAt(i)
                }
            }
            i--
        }
    }

    /**
     * Processes an authoritative server snapshot and emits bounded local VFX + camera shake
     * only when the tick strictly advances without a reconnect discontinuity.
     */
    fun onAuthoritativeSnapshot(
        snap: OnlineServerMessage.StateSnapshot,
        localSlot: PilotSlot,
        camera: Camera3D,
        screenShakeEnabled: Boolean,
        isReconnecting: Boolean = false
    ) {
        val p1 = snap.player1
        val p2 = snap.player2
        val p1Pool = safePool(p1)
        val p2Pool = safePool(p2)

        if (snap.matchId != lastMatchId) {
            reset()
            lastMatchId = snap.matchId
        }

        val reconnectJump = !hasBaseline ||
            isReconnecting ||
            (lastTick >= 0L && (snap.tick - lastTick) > RECONNECT_TICK_GAP_THRESHOLD)

        val localPool = if (localSlot == PilotSlot.PLAYER_1) p1Pool else p2Pool
        val remotePool = if (localSlot == PilotSlot.PLAYER_1) p2Pool else p1Pool
        val localAlive = if (localSlot == PilotSlot.PLAYER_1) p1.alive else p2.alive
        val remoteAlive = if (localSlot == PilotSlot.PLAYER_1) p2.alive else p1.alive

        if (reconnectJump) {
            hasBaseline = true
            lastTick = snap.tick
            lastP1Pool = p1Pool
            lastP2Pool = p2Pool
            lastP1Alive = p1.alive
            lastP2Alive = p2.alive
            lastP1Flare = p1.flareActive
            lastP2Flare = p2.flareActive
            shakeTracker.onSnapshot(
                localPoolRaw = localPool,
                remotePoolRaw = remotePool,
                localAlive = localAlive,
                remoteAlive = remoteAlive,
                stepCount = snap.tick,
                camera = camera,
                screenShakeEnabled = screenShakeEnabled,
                isReconnectJump = true
            )
            return
        }

        // Ignore duplicate or out-of-order ticks completely
        if (snap.tick <= lastTick) return

        val p1Damage = (lastP1Pool - p1Pool).coerceAtLeast(0f)
        val p2Damage = (lastP2Pool - p2Pool).coerceAtLeast(0f)
        val p1Destroyed = lastP1Alive && !p1.alive
        val p2Destroyed = lastP2Alive && !p2.alive
        val p1FlareTriggered = !lastP1Flare && p1.flareActive
        val p2FlareTriggered = !lastP2Flare && p2.flareActive

        lastTick = snap.tick
        lastP1Pool = p1Pool
        lastP2Pool = p2Pool
        lastP1Alive = p1.alive
        lastP2Alive = p2.alive
        lastP1Flare = p1.flareActive
        lastP2Flare = p2.flareActive

        if (p1Destroyed) {
            spawnExplosion(p1.x, p1.y, p1.z)
        } else if (p1Damage >= DuelCameraShakeTracker.HEAVY_DAMAGE_THRESHOLD) {
            spawnHitBurst(p1.x, p1.y, p1.z, Color(0xFFFF6D00), count = 12, speed = 13f, baseRadius = 1.0f)
        } else if (p1Damage >= DuelCameraShakeTracker.MIN_DAMAGE_EPSILON) {
            spawnHitBurst(p1.x, p1.y, p1.z, Color(0xFFFFD600), count = 6, speed = 8.5f, baseRadius = 0.7f)
        }

        if (p2Destroyed) {
            spawnExplosion(p2.x, p2.y, p2.z)
        } else if (p2Damage >= DuelCameraShakeTracker.HEAVY_DAMAGE_THRESHOLD) {
            spawnHitBurst(p2.x, p2.y, p2.z, Color(0xFFFF6D00), count = 12, speed = 13f, baseRadius = 1.0f)
        } else if (p2Damage >= DuelCameraShakeTracker.MIN_DAMAGE_EPSILON) {
            spawnHitBurst(p2.x, p2.y, p2.z, Color(0xFFFFD600), count = 6, speed = 8.5f, baseRadius = 0.7f)
        }

        if (p1FlareTriggered) {
            spawnHitBurst(p1.x, p1.y, p1.z, Color(0xFF00E5FF), count = 8, speed = 9.0f, baseRadius = 0.75f)
        }
        if (p2FlareTriggered) {
            spawnHitBurst(p2.x, p2.y, p2.z, Color(0xFF00E5FF), count = 8, speed = 9.0f, baseRadius = 0.75f)
        }

        shakeTracker.onSnapshot(
            localPoolRaw = localPool,
            remotePoolRaw = remotePool,
            localAlive = localAlive,
            remoteAlive = remoteAlive,
            stepCount = snap.tick,
            camera = camera,
            screenShakeEnabled = screenShakeEnabled
        )
    }

    private fun spawnExplosion(x: Float, y: Float, z: Float) {
        spawnHitBurst(x, y, z, Color(0xFFFF3D00), count = 18, speed = 18f, baseRadius = 1.4f, lifeSec = 0.55f)
        spawnHitBurst(x, y, z, Color(0xFFFFF59D), count = 10, speed = 11f, baseRadius = 1.1f, lifeSec = 0.40f)
    }

    private fun spawnHitBurst(
        x: Float,
        y: Float,
        z: Float,
        color: Color,
        count: Int,
        speed: Float,
        baseRadius: Float,
        lifeSec: Float = 0.34f
    ) {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return
        val safeCount = count.coerceIn(1, maxParticles)
        val safeLife = lifeSec.coerceIn(0.1f, 1.0f)
        val twoPi = (PI * 2.0).toFloat()
        for (i in 0 until safeCount) {
            if (particles.size >= maxParticles) {
                particles.removeAt(0)
            }
            val angle = ((spawnPhase * 2.399963f) + (i.toFloat() / safeCount) * twoPi) % twoPi
            val speedScale = 0.45f + ((spawnPhase + i) % 5) * 0.14f
            val mag = speed * speedScale
            val vz = (((spawnPhase + i) % 3) - 1) * speed * 0.25f
            val ptLife = safeLife * (0.75f + ((spawnPhase + i) % 3) * 0.14f)
            particles.add(
                DuelParticle(
                    pos = Vector3D(x, y, z),
                    velocity = Vector3D(cos(angle) * mag, sin(angle) * mag, vz),
                    color = color,
                    radius = baseRadius * (0.75f + ((spawnPhase + i) % 3) * 0.22f),
                    life = ptLife,
                    maxLife = ptLife
                )
            )
            spawnPhase = (spawnPhase + 1) and 0x3FFF
        }
    }

    private fun safePool(p: OnlinePilotSnapshot): Float {
        val hp = if (p.hp.isFinite()) p.hp.coerceAtLeast(0f) else 0f
        val armor = if (p.armor.isFinite()) p.armor.coerceAtLeast(0f) else 0f
        val shield = if (p.shield.isFinite()) p.shield.coerceAtLeast(0f) else 0f
        return hp + armor + shield
    }

    companion object {
        const val MAX_ONLINE_PARTICLES = 140
        /** Tick gap (> ~2s at 60 Hz) treated as a reconnect discontinuity to prevent stale bursts. */
        const val RECONNECT_TICK_GAP_THRESHOLD = 120L
    }
}
