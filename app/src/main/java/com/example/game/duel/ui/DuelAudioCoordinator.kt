package com.example.game.duel.ui

import com.example.game.audio.CombatAudioSystem
import com.example.game.duel.model.DuelMatchStatus
import com.example.game.duel.model.DuelOutcome
import com.example.game.duel.model.DuelStateSnapshot
import kotlin.math.ceil

/**
 * Coordinates duel combat SFX, rotor/engine ambience cues, and English Military Radio Voice
 * announcements from state transitions with strict edge-detection to prevent duplicate playback.
 * Works identically across all 4 helicopter classes and all 4 War Zones.
 */
internal class DuelAudioCoordinator(
    private val localPilotId: String = "P1",
    private val clockMsProvider: () -> Long = { System.currentTimeMillis() }
) {
    private var previousStatus: DuelMatchStatus? = null
    private var previousCountdownInt: Int = -1
    private var previousP1Muzzle: Float = 0f
    private var previousP2Muzzle: Float = 0f
    private var previousP1RocketAmmo: Int = Int.MAX_VALUE
    private var previousP2RocketAmmo: Int = Int.MAX_VALUE
    private var previousP1MissileAmmo: Int = Int.MAX_VALUE
    private var previousP2MissileAmmo: Int = Int.MAX_VALUE
    private var previousP1HitFlash: Float = 0f
    private var previousP2HitFlash: Float = 0f
    private var previousP1FlareActive: Float = 0f
    private var previousP2FlareActive: Float = 0f
    private var previousP1Locked: Boolean = false
    private var previousP2LockWarning: Boolean = false
    private var lastAiMgSoundMs: Long = 0L
    private var lastImpactSoundMs: Long = 0L

    fun reset(audioSystem: CombatAudioSystem? = null) {
        previousStatus = null
        previousCountdownInt = -1
        previousP1Muzzle = 0f
        previousP2Muzzle = 0f
        previousP1RocketAmmo = Int.MAX_VALUE
        previousP2RocketAmmo = Int.MAX_VALUE
        previousP1MissileAmmo = Int.MAX_VALUE
        previousP2MissileAmmo = Int.MAX_VALUE
        previousP1HitFlash = 0f
        previousP2HitFlash = 0f
        previousP1FlareActive = 0f
        previousP2FlareActive = 0f
        previousP1Locked = false
        previousP2LockWarning = false
        lastAiMgSoundMs = 0L
        lastImpactSoundMs = 0L
        audioSystem?.resetRadioState()
    }

    fun onSnapshot(snapshot: DuelStateSnapshot, audioSystem: CombatAudioSystem) {
        val nowMs = clockMsProvider()
        val prevStatus = previousStatus
        val p1 = snapshot.player1
        val p2 = snapshot.player2

        // Initial snapshot baseline to avoid spurious audio on screen mount
        if (prevStatus == null) {
            seedBaseline(snapshot)
            if (snapshot.status == DuelMatchStatus.COUNTDOWN) {
                previousCountdownInt = ceil(snapshot.countdownRemainingSec.coerceAtLeast(0.01f)).toInt().coerceIn(1, 5)
            }
            return
        }

        // Countdown ticks & MATCH START transition (with Military Radio Voice announcements)
        if (snapshot.status == DuelMatchStatus.COUNTDOWN) {
            val secInt = ceil(snapshot.countdownRemainingSec.coerceAtLeast(0.01f)).toInt().coerceIn(1, 5)
            if (secInt != previousCountdownInt) {
                previousCountdownInt = secInt
                audioSystem.playTargetLockBeep()
            }
        } else if (prevStatus == DuelMatchStatus.COUNTDOWN && snapshot.status == DuelMatchStatus.ACTIVE) {
            audioSystem.playMilitaryAlertBeep()
            audioSystem.playRadioMissionStart()
            audioSystem.playRadioEnemyDetection()
        }

        // Active combat weapon, impact, lock, flare & incoming-fire cues
        if (snapshot.status == DuelMatchStatus.ACTIVE) {
            // Player 1 weapon fire SFX
            if (p1.muzzleFlashTimer > previousP1Muzzle + 0.01f) {
                audioSystem.playMachineGun()
            }
            if (p1.rocketAmmo < previousP1RocketAmmo) {
                audioSystem.playRocketLaunch()
            }
            if (p1.missileAmmo < previousP1MissileAmmo) {
                audioSystem.playMissileLaunch()
            }

            // AI Opponent weapon fire SFX & incoming missile radio warning
            if (p2.muzzleFlashTimer > previousP2Muzzle + 0.01f && (nowMs - lastAiMgSoundMs) >= AI_MG_MIN_INTERVAL_MS) {
                lastAiMgSoundMs = nowMs
                audioSystem.playMachineGun()
            }
            if (p2.rocketAmmo < previousP2RocketAmmo) {
                audioSystem.playRocketLaunch()
            }
            if (p2.missileAmmo < previousP2MissileAmmo) {
                audioSystem.playMissileLaunch()
                audioSystem.playRadioIncomingAttack()
            }

            // Countermeasure flares
            if (p1.flareActiveTimer > previousP1FlareActive + 0.05f ||
                p2.flareActiveTimer > previousP2FlareActive + 0.05f
            ) {
                audioSystem.playMilitaryAlertBeep()
            }

            // Impact / hit explosions on either helicopter
            val p1HitEdge = p1.hitFlashTimer > previousP1HitFlash + 0.02f
            val p2HitEdge = p2.hitFlashTimer > previousP2HitFlash + 0.02f
            if ((p1HitEdge || p2HitEdge) && (nowMs - lastImpactSoundMs) >= IMPACT_MIN_INTERVAL_MS) {
                lastImpactSoundMs = nowMs
                audioSystem.playExplosion()
            }

            // Target lock acquired / incoming lock warning
            val p1Locked = p1.lockedTargetId == p2.pilotId && p1.lockProgress >= 0.90f
            if (p1Locked && !previousP1Locked) {
                audioSystem.playTargetLockBeep()
            }
            previousP1Locked = p1Locked

            val p2LockWarning = p2.lockedTargetId == p1.pilotId && p2.lockProgress >= 0.70f
            if (p2LockWarning && !previousP2LockWarning) {
                audioSystem.playMilitaryAlertBeep()
                audioSystem.playRadioIncomingAttack()
            }
            previousP2LockWarning = p2LockWarning
        } else if (prevStatus != DuelMatchStatus.FINISHED && snapshot.status == DuelMatchStatus.FINISHED) {
            audioSystem.playExplosion()
            val outcome = snapshot.outcome
            if (outcome is DuelOutcome.Victory && outcome.winnerId == localPilotId) {
                audioSystem.playFinalVictory()
                audioSystem.playRadioBigBossDefeated()
            }
        }

        seedBaseline(snapshot)
    }

    private fun seedBaseline(snapshot: DuelStateSnapshot) {
        previousStatus = snapshot.status
        previousP1Muzzle = snapshot.player1.muzzleFlashTimer
        previousP2Muzzle = snapshot.player2.muzzleFlashTimer
        previousP1RocketAmmo = snapshot.player1.rocketAmmo
        previousP2RocketAmmo = snapshot.player2.rocketAmmo
        previousP1MissileAmmo = snapshot.player1.missileAmmo
        previousP2MissileAmmo = snapshot.player2.missileAmmo
        previousP1HitFlash = snapshot.player1.hitFlashTimer
        previousP2HitFlash = snapshot.player2.hitFlashTimer
        previousP1FlareActive = snapshot.player1.flareActiveTimer
        previousP2FlareActive = snapshot.player2.flareActiveTimer
    }

    companion object {
        private const val AI_MG_MIN_INTERVAL_MS = 220L
        private const val IMPACT_MIN_INTERVAL_MS = 180L
    }
}
