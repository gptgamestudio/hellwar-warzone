package com.example.game.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sin

enum class RadioAnnouncementType(
    val line: String,
    val priority: Int,
    val cooldownMs: Long
) {
    MISSION_START("Eagle One, mission is active!", priority = 2, cooldownMs = 6_000L),
    ENEMY_DETECTION("Hostile aircraft detected!", priority = 1, cooldownMs = 12_000L),
    INCOMING_ATTACK("Warning! Incoming enemy fire!", priority = 1, cooldownMs = 14_000L),
    WAVE_TRANSITION("Command confirms new enemy wave!", priority = 2, cooldownMs = 4_000L),
    WAVE_CLEARED("Area clear! Good work, pilot!", priority = 2, cooldownMs = 4_000L),
    BIG_BOSS_ARRIVAL("Warning! Heavy hostile target detected!", priority = 3, cooldownMs = 6_000L),
    BIG_BOSS_DEFEATED("Target eliminated! Airspace secured!", priority = 3, cooldownMs = 4_000L),
    NEXT_CYCLE("Eagle One, prepare for the next mission!", priority = 2, cooldownMs = 5_000L)
}

/**
 * Procedural Audio Synthesizer + Military Radio Command Voice System for Helicopter War.
 * Features:
 * - Synthesized combat SFX (autocannon, rockets, missiles, explosions, alarms, radio static, mission complete)
 * - Looping tactical soundtrack & helicopter rotor / aircraft turbine ambience
 * - English military radio voice announcements with radio squelch static, non-overlapping queue,
 *   anti-spam cooldowns, volume controls, and global mute sync.
 */
class CombatAudioSystem(
    context: Context? = null,
    private val clockMsProvider: () -> Long = { System.currentTimeMillis() }
) {
    private val scope = CoroutineScope(Dispatchers.IO + Job())
    private val sampleRate = 22050
    private val isReady = AtomicBoolean(false)
    private val isReleased = AtomicBoolean(false)
    private val isMusicPrepared = AtomicBoolean(false)
    private val isAmbiencePrepared = AtomicBoolean(false)
    private val isTtsReady = AtomicBoolean(false)

    @Volatile
    var isMuted = false
        set(value) {
            field = value
            syncMusicPlayback()
            syncAmbiencePlayback()
            if (value) {
                stopRadioSpeech()
            }
        }

    @Volatile
    var isMusicMuted = false
        set(value) {
            field = value
            syncMusicPlayback()
        }

    @Volatile
    var isRadioMuted = false
        set(value) {
            field = value
            if (value) {
                stopRadioSpeech()
            }
        }

    @Volatile
    var masterVolume: Float = 1.0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            syncMusicPlayback()
            syncAmbiencePlayback()
        }

    @Volatile
    var sfxVolume: Float = 1.0f
        set(value) {
            field = value.coerceIn(0f, 1f)
        }

    @Volatile
    var musicVolume: Float = 1.0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            syncMusicPlayback()
        }

    @Volatile
    var radioVolume: Float = 1.0f
        set(value) {
            field = value.coerceIn(0f, 1f)
        }

    @Volatile
    var ambienceVolume: Float = 1.0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            syncAmbiencePlayback()
        }

    @Volatile
    private var musicRequested = false

    @Volatile
    private var ambienceRequested = false

    private var soundPool: SoundPool? = null
    private var musicPlayer: MediaPlayer? = null
    private var ambiencePlayer: MediaPlayer? = null
    private var tts: TextToSpeech? = null
    private val soundIds = IntArray(SFX_COUNT)
    private val lastPlayedMs = Array(SFX_COUNT) { AtomicLong(-10_000L) }

    private val radioLock = Any()
    private val radioQueue = ArrayDeque<RadioAnnouncementType>()
    private val lastRadioTypeMs = mutableMapOf<RadioAnnouncementType, Long>()
    @Volatile
    private var isRadioSpeaking = false
    @Volatile
    private var radioBusyUntilMs = 0L
    private var radioReleaseJob: Job? = null

    private val _radioHistory = CopyOnWriteArrayList<String>()
    val radioHistory: List<String> get() = _radioHistory.toList()

    private val _sfxEventHistory = CopyOnWriteArrayList<String>()
    val sfxEventHistory: List<String> get() = _sfxEventHistory.toList()

    val isRadioBusy: Boolean
        get() = isRadioSpeaking || clockMsProvider() < radioBusyUntilMs

    val isAmbienceActive: Boolean
        get() = ambienceRequested && !isMuted && !isReleased.get() && (masterVolume * ambienceVolume > 0.001f)

    init {
        if (context != null) {
            val appCtx = context.applicationContext
            initializeSoundPool(appCtx)
            initializeRadioTts(appCtx)
        }
    }

    fun setAudioEnabled(sfxEnabled: Boolean, musicEnabled: Boolean) {
        isMuted = !sfxEnabled
        isMusicMuted = !musicEnabled
        isRadioMuted = !sfxEnabled
    }

    fun setVolumes(
        master: Float = masterVolume,
        sfx: Float = sfxVolume,
        music: Float = musicVolume,
        radio: Float = radioVolume,
        ambience: Float = ambienceVolume
    ) {
        masterVolume = master.coerceIn(0f, 1f)
        sfxVolume = sfx.coerceIn(0f, 1f)
        musicVolume = music.coerceIn(0f, 1f)
        radioVolume = radio.coerceIn(0f, 1f)
        ambienceVolume = ambience.coerceIn(0f, 1f)
    }

    fun startMusic() {
        musicRequested = true
        syncMusicPlayback()
    }

    fun pauseMusic() {
        musicRequested = false
        syncMusicPlayback()
    }

    fun startAmbience() {
        ambienceRequested = true
        syncAmbiencePlayback()
    }

    fun pauseAmbience() {
        ambienceRequested = false
        syncAmbiencePlayback()
    }

    fun resetRadioState() {
        synchronized(radioLock) {
            radioQueue.clear()
            lastRadioTypeMs.clear()
            isRadioSpeaking = false
            radioBusyUntilMs = 0L
        }
        radioReleaseJob?.cancel()
        radioReleaseJob = null
        stopRadioSpeech()
    }

    private fun stopRadioSpeech() {
        try {
            tts?.stop()
        } catch (_: Exception) {}
        synchronized(radioLock) {
            isRadioSpeaking = false
            radioBusyUntilMs = 0L
            radioQueue.clear()
        }
    }

    private fun syncMusicPlayback() {
        val player = musicPlayer ?: return
        if (isReleased.get() || !isMusicPrepared.get()) return
        try {
            val vol = (0.32f * masterVolume * musicVolume).coerceIn(0f, 1f)
            if (!isMusicMuted && musicRequested && vol > 0.001f) {
                player.setVolume(vol, vol)
                if (!player.isPlaying) {
                    player.start()
                }
            } else {
                if (player.isPlaying) {
                    player.pause()
                }
            }
        } catch (_: Exception) {
            // Keep gameplay stable if audio hardware is unavailable
        }
    }

    private fun syncAmbiencePlayback() {
        val player = ambiencePlayer ?: return
        if (isReleased.get() || !isAmbiencePrepared.get()) return
        try {
            val vol = (0.24f * masterVolume * ambienceVolume).coerceIn(0f, 1f)
            if (!isMuted && ambienceRequested && vol > 0.001f) {
                player.setVolume(vol, vol)
                if (!player.isPlaying) {
                    player.start()
                }
            } else {
                if (player.isPlaying) {
                    player.pause()
                }
            }
        } catch (_: Exception) {
            // Keep gameplay stable if audio hardware is unavailable
        }
    }

    private fun initializeRadioTts(appContext: Context) {
        try {
            var createdTts: TextToSpeech? = null
            createdTts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS && !isReleased.get()) {
                    try {
                        val engine = createdTts
                        if (engine != null) {
                            engine.language = Locale.US
                            engine.setPitch(0.90f)
                            engine.setSpeechRate(1.04f)
                            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                                override fun onStart(utteranceId: String?) = Unit
                                override fun onDone(utteranceId: String?) {
                                    playRadioStaticSquelch()
                                    onRadioUtteranceCompleted()
                                }
                                @Deprecated("Deprecated in Java")
                                override fun onError(utteranceId: String?) {
                                    onRadioUtteranceCompleted()
                                }
                                override fun onError(utteranceId: String?, errorCode: Int) {
                                    onRadioUtteranceCompleted()
                                }
                            })
                            isTtsReady.set(true)
                        }
                    } catch (_: Exception) {
                        isTtsReady.set(false)
                    }
                }
            }
            tts = createdTts
        } catch (_: Exception) {
            // Safe fallback in headless JVM / devices without TTS engine
        }
    }

    private fun initializeSoundPool(appContext: Context) {
        val pool = try {
            SoundPool.Builder()
                .setMaxStreams(10)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .build()
        } catch (_: Exception) {
            null
        } ?: return

        soundPool = pool

        scope.launch {
            if (isReleased.get()) return@launch
            try {
                val sfxDir = File(appContext.cacheDir, "war_sfx").apply { mkdirs() }
                val specs = arrayOf(
                    SFX_MG to { generateMachineGun() },
                    SFX_ROCKET to { generateRocketLaunch() },
                    SFX_MISSILE to { generateMissileLaunch() },
                    SFX_EXPLOSION to { generateExplosion() },
                    SFX_LOCK to { generateTargetLockBeep() },
                    SFX_BOSS_WARN to { generateBossWarning() },
                    SFX_DRAGON to { generateDragonRoar() },
                    SFX_PLASMA to { generatePlasmaCharge() },
                    SFX_CANNON to { generateHeavyCannon() },
                    SFX_RADIO_STATIC to { generateRadioStatic() },
                    SFX_MILITARY_BEEP to { generateMilitaryAlertBeep() },
                    SFX_MISSION_COMPLETE to { generateMissionCompleteFanfare() }
                )
                for ((idx, generator) in specs) {
                    if (isReleased.get()) return@launch
                    val wavFile = File(sfxDir, "sfx_$idx.wav")
                    if (!wavFile.exists() || wavFile.length() < 44L) {
                        writeWavFile(wavFile, generator())
                    }
                    soundIds[idx] = pool.load(wavFile.absolutePath, 1)
                }
                isReady.set(true)

                val bgmFile = File(sfxDir, "bgm_tactical.wav")
                if (!bgmFile.exists() || bgmFile.length() < 44L) {
                    writeWavFile(bgmFile, generateTacticalBackgroundMusic())
                }
                prepareBackgroundMusicPlayer(bgmFile)

                val ambFile = File(sfxDir, "ambience_rotor_v1.wav")
                if (!ambFile.exists() || ambFile.length() < 44L) {
                    writeWavFile(ambFile, generateRotorAndEngineAmbience())
                }
                prepareAmbiencePlayer(ambFile)
            } catch (_: Exception) {
                // Keep gameplay silent rather than crashing if storage/audio fails
            }
        }
    }

    private fun prepareBackgroundMusicPlayer(bgmFile: File) {
        if (isReleased.get()) return
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(bgmFile.absolutePath)
                isLooping = true
                prepare()
            }
            if (isReleased.get()) {
                mp.release()
                return
            }
            musicPlayer = mp
            isMusicPrepared.set(true)
            syncMusicPlayback()
        } catch (_: Exception) {
            // Safe fallback on headless environments without MediaPlayer codec support
        }
    }

    private fun prepareAmbiencePlayer(ambFile: File) {
        if (isReleased.get()) return
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setDataSource(ambFile.absolutePath)
                isLooping = true
                prepare()
            }
            if (isReleased.get()) {
                mp.release()
                return
            }
            ambiencePlayer = mp
            isAmbiencePrepared.set(true)
            syncAmbiencePlayback()
        } catch (_: Exception) {
            // Safe fallback on headless environments
        }
    }

    // Combat & Military Radio Sound Triggers
    fun playMachineGun() = playSound(SFX_MG, volume = 0.55f, minIntervalMs = 85L, eventTag = "MG")
    fun playRocketLaunch() = playSound(SFX_ROCKET, volume = 0.80f, minIntervalMs = 120L, eventTag = "ROCKET")
    fun playMissileLaunch() = playSound(SFX_MISSILE, volume = 0.85f, minIntervalMs = 180L, eventTag = "MISSILE")
    fun playExplosion() = playSound(SFX_EXPLOSION, volume = 0.85f, minIntervalMs = 75L, eventTag = "EXPLOSION")
    fun playTargetLockBeep() = playSound(SFX_LOCK, volume = 0.50f, minIntervalMs = 200L, eventTag = "LOCK")
    fun playBossWarning() {
        playSound(SFX_BOSS_WARN, volume = 0.90f, minIntervalMs = 500L, eventTag = "BOSS_ALARM")
    }
    fun playDragonRoar() = playSound(SFX_DRAGON, volume = 0.85f, minIntervalMs = 400L, eventTag = "DRAGON_ROAR")
    fun playPlasmaCharge() = playSound(SFX_PLASMA, volume = 0.75f, minIntervalMs = 240L, eventTag = "PLASMA")
    fun playHeavyCannon() = playSound(SFX_CANNON, volume = 0.85f, minIntervalMs = 220L, eventTag = "CANNON")
    fun playRadioStaticSquelch() = playSound(SFX_RADIO_STATIC, volume = 0.42f, minIntervalMs = 140L, eventTag = "RADIO_STATIC")
    fun playMilitaryAlertBeep() = playSound(SFX_MILITARY_BEEP, volume = 0.65f, minIntervalMs = 180L, eventTag = "MILITARY_BEEP")
    fun playMissionComplete() = playSound(SFX_MISSION_COMPLETE, volume = 0.88f, minIntervalMs = 600L, eventTag = "MISSION_COMPLETE")

    // Exact 8 Required English Military Radio Voice Announcements
    fun playRadioMissionStart(): Boolean = enqueueRadioAnnouncement(RadioAnnouncementType.MISSION_START)
    fun playRadioEnemyDetection(): Boolean = enqueueRadioAnnouncement(RadioAnnouncementType.ENEMY_DETECTION)
    fun playRadioIncomingAttack(): Boolean = enqueueRadioAnnouncement(RadioAnnouncementType.INCOMING_ATTACK)
    fun playRadioWaveTransition(): Boolean = enqueueRadioAnnouncement(RadioAnnouncementType.WAVE_TRANSITION)
    fun playRadioWaveCleared(): Boolean = enqueueRadioAnnouncement(RadioAnnouncementType.WAVE_CLEARED)
    fun playRadioBigBossArrival(): Boolean = enqueueRadioAnnouncement(RadioAnnouncementType.BIG_BOSS_ARRIVAL)
    fun playRadioBigBossDefeated(): Boolean = enqueueRadioAnnouncement(RadioAnnouncementType.BIG_BOSS_DEFEATED)
    fun playRadioNextCycle(): Boolean = enqueueRadioAnnouncement(RadioAnnouncementType.NEXT_CYCLE)

    fun enqueueRadioAnnouncement(type: RadioAnnouncementType): Boolean {
        if (isMuted || isRadioMuted || isReleased.get()) return false
        val effRadioVol = (masterVolume * radioVolume).coerceIn(0f, 1f)
        if (effRadioVol <= 0.001f) return false

        val now = clockMsProvider()
        val shouldPlayNow: Boolean
        synchronized(radioLock) {
            val prevMs = lastRadioTypeMs[type]
            if (prevMs != null && (now - prevMs) < type.cooldownMs) {
                return false
            }
            if (isRadioSpeaking || now < radioBusyUntilMs) {
                if (!radioQueue.contains(type) && radioQueue.size < MAX_RADIO_QUEUE) {
                    if (type.priority >= 3) {
                        radioQueue.addFirst(type)
                    } else {
                        radioQueue.addLast(type)
                    }
                    return true
                }
                return false
            }
            shouldPlayNow = true
            isRadioSpeaking = true
            radioBusyUntilMs = now + RADIO_UTTERANCE_MIN_DURATION_MS
            lastRadioTypeMs[type] = now
        }
        if (shouldPlayNow) {
            dispatchRadioAnnouncement(type)
        }
        return true
    }

    private fun dispatchRadioAnnouncement(type: RadioAnnouncementType) {
        if (isMuted || isRadioMuted || isReleased.get()) {
            onRadioUtteranceCompleted()
            return
        }
        _radioHistory.add(type.line)
        playRadioStaticSquelch()
        if (type == RadioAnnouncementType.BIG_BOSS_ARRIVAL) {
            playBossWarning()
        } else if (type == RadioAnnouncementType.INCOMING_ATTACK || type == RadioAnnouncementType.ENEMY_DETECTION) {
            playMilitaryAlertBeep()
        } else if (type == RadioAnnouncementType.BIG_BOSS_DEFEATED || type == RadioAnnouncementType.WAVE_CLEARED) {
            playMissionComplete()
        } else {
            playMilitaryAlertBeep()
        }

        val effVol = (masterVolume * radioVolume).coerceIn(0f, 1f)
        val ttsEngine = tts
        val spokeViaTts = if (ttsEngine != null && isTtsReady.get()) {
            try {
                val params = Bundle().apply {
                    putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, effVol)
                }
                val utteranceId = "radio_${type.name}_${clockMsProvider()}"
                ttsEngine.speak(type.line, TextToSpeech.QUEUE_FLUSH, params, utteranceId) == TextToSpeech.SUCCESS
            } catch (_: Exception) {
                false
            }
        } else {
            false
        }

        radioReleaseJob?.cancel()
        radioReleaseJob = scope.launch {
            delay(if (spokeViaTts) 2_600L else RADIO_UTTERANCE_MIN_DURATION_MS)
            onRadioUtteranceCompleted()
        }
    }

    private fun onRadioUtteranceCompleted() {
        val nextType: RadioAnnouncementType?
        synchronized(radioLock) {
            isRadioSpeaking = false
            radioBusyUntilMs = 0L
            nextType = if (!isMuted && !isRadioMuted && !isReleased.get()) {
                val candidate = radioQueue.removeFirstOrNull()
                if (candidate != null) {
                    val now = clockMsProvider()
                    val prevMs = lastRadioTypeMs[candidate]
                    if (prevMs == null || (now - prevMs) >= candidate.cooldownMs) {
                        isRadioSpeaking = true
                        radioBusyUntilMs = now + RADIO_UTTERANCE_MIN_DURATION_MS
                        lastRadioTypeMs[candidate] = now
                        candidate
                    } else {
                        null
                    }
                } else {
                    null
                }
            } else {
                radioQueue.clear()
                null
            }
        }
        if (nextType != null) {
            dispatchRadioAnnouncement(nextType)
        }
    }

    private fun playSound(index: Int, volume: Float, minIntervalMs: Long, eventTag: String? = null) {
        if (isMuted || isReleased.get()) return
        val effVol = (volume * masterVolume * sfxVolume).coerceIn(0f, 1f)
        if (effVol <= 0.001f) return

        val now = clockMsProvider()
        val prev = lastPlayedMs[index].get()
        if (now - prev < minIntervalMs) return
        if (!lastPlayedMs[index].compareAndSet(prev, now)) return

        eventTag?.let {
            if (_sfxEventHistory.size < 256) {
                _sfxEventHistory.add(it)
            }
        }

        if (!isReady.get()) return
        val pool = soundPool ?: return
        val sid = soundIds[index]
        if (sid == 0) return

        try {
            pool.play(sid, effVol, effVol, 1, 0, 1.0f)
        } catch (_: Exception) {}
    }

    fun release() {
        if (isReleased.compareAndSet(false, true)) {
            isReady.set(false)
            isMusicPrepared.set(false)
            isAmbiencePrepared.set(false)
            isTtsReady.set(false)
            musicRequested = false
            ambienceRequested = false
            radioReleaseJob?.cancel()
            try {
                tts?.stop()
                tts?.shutdown()
            } catch (_: Exception) {}
            tts = null
            try {
                soundPool?.release()
            } catch (_: Exception) {}
            soundPool = null
            try {
                musicPlayer?.stop()
            } catch (_: Exception) {}
            try {
                musicPlayer?.release()
            } catch (_: Exception) {}
            musicPlayer = null
            try {
                ambiencePlayer?.stop()
            } catch (_: Exception) {}
            try {
                ambiencePlayer?.release()
            } catch (_: Exception) {}
            ambiencePlayer = null
        }
    }

    private fun generateTacticalBackgroundMusic(): ShortArray {
        val durationSec = 4
        val numSamples = sampleRate * durationSec
        val barSamples = numSamples / 4
        val bassFreqs = doubleArrayOf(55.0, 55.0, 65.41, 73.42)
        val arpFreqs = doubleArrayOf(220.0, 261.63, 329.63, 293.66)
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val barIdx = (i / barSamples).coerceIn(0, 3)
            val beatProgress = ((i % (barSamples / 2)).toDouble() / (barSamples / 2))
            val pulseEnv = kotlin.math.exp(-beatProgress * 3.5)
            val bass = sin(2.0 * Math.PI * bassFreqs[barIdx] * t) * 0.45 * (0.4 + 0.6 * pulseEnv)
            val arp = sin(2.0 * Math.PI * arpFreqs[barIdx] * t) * 0.22 * pulseEnv
            val pad = sin(2.0 * Math.PI * (bassFreqs[barIdx] * 2.0) * t) * 0.14
            ((bass + arp + pad) * 14000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun generateRotorAndEngineAmbience(): ShortArray {
        val durationSec = 2
        val numSamples = sampleRate * durationSec
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            // Helicopter rotor blade chop (~13 Hz) + turbine engine hum (~110 Hz + 220 Hz)
            val rotorLfo = 0.5 + 0.5 * sin(2.0 * Math.PI * 13.0 * t)
            val rotorThump = sin(2.0 * Math.PI * 52.0 * t) * rotorLfo * 0.55
            val turbine = sin(2.0 * Math.PI * 118.0 * t) * 0.18 + sin(2.0 * Math.PI * 236.0 * t) * 0.08
            val airRush = (Math.random() * 2.0 - 1.0) * 0.12 * (0.4 + 0.6 * rotorLfo)
            ((rotorThump + turbine + airRush) * 11000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun generateMachineGun(): ShortArray {
        val numSamples = (sampleRate * 60) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val freq = 140.0 - (t * 400.0)
            val noise = (Math.random() * 2.0 - 1.0) * 0.4
            val tone = if (sin(2.0 * Math.PI * freq * t) > 0) 0.6 else -0.6
            val envelope = 1.0 - (i.toDouble() / numSamples)
            ((tone + noise) * envelope * 24000.0).toInt().toShort()
        }
    }

    private fun generateRocketLaunch(): ShortArray {
        val numSamples = (sampleRate * 180) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val noise = (Math.random() * 2.0 - 1.0) * 0.7
            val whoosh = sin(2.0 * Math.PI * (220.0 + t * 600.0) * t) * 0.4
            val envelope = sin(Math.PI * (i.toDouble() / numSamples))
            ((noise + whoosh) * envelope * 28000.0).toInt().toShort()
        }
    }

    private fun generateMissileLaunch(): ShortArray {
        val numSamples = (sampleRate * 260) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val noise = (Math.random() * 2.0 - 1.0) * 0.8
            val sub = sin(2.0 * Math.PI * 90.0 * t) * 0.6
            val envelope = (1.0 - (i.toDouble() / numSamples)) * (if (i < 400) (i.toDouble() / 400) else 1.0)
            ((noise + sub) * envelope * 30000.0).toInt().toShort()
        }
    }

    private fun generateExplosion(): ShortArray {
        val numSamples = (sampleRate * 320) / 1000
        return ShortArray(numSamples) { i ->
            val noise = (Math.random() * 2.0 - 1.0)
            val decay = Math.exp(-i.toDouble() / (sampleRate * 0.08))
            (noise * decay * 31000.0).toInt().toShort()
        }
    }

    private fun generateTargetLockBeep(): ShortArray {
        val numSamples = (sampleRate * 80) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val tone = sin(2.0 * Math.PI * 1800.0 * t)
            (tone * 20000.0).toInt().toShort()
        }
    }

    private fun generateBossWarning(): ShortArray {
        val numSamples = (sampleRate * 600) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val freq = if ((t * 4).toInt() % 2 == 0) 440.0 else 660.0
            val tone = sin(2.0 * Math.PI * freq * t)
            val envelope = (1.0 - (i.toDouble() / numSamples)).coerceIn(0.0, 1.0)
            (tone * envelope * 26000.0).toInt().toShort()
        }
    }

    private fun generateDragonRoar(): ShortArray {
        val numSamples = (sampleRate * 500) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val freq = 110.0 - (t * 60.0)
            val noise = (Math.random() * 2.0 - 1.0) * 0.7
            val tone = sin(2.0 * Math.PI * freq * t) * 0.6
            val envelope = sin(Math.PI * (i.toDouble() / numSamples))
            ((tone + noise) * envelope * 29000.0).toInt().toShort()
        }
    }

    private fun generatePlasmaCharge(): ShortArray {
        val numSamples = (sampleRate * 280) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val freq = 300.0 + (t * 1200.0)
            val tone = sin(2.0 * Math.PI * freq * t)
            val envelope = (i.toDouble() / numSamples).coerceIn(0.0, 1.0)
            (tone * envelope * 25000.0).toInt().toShort()
        }
    }

    private fun generateHeavyCannon(): ShortArray {
        val numSamples = (sampleRate * 400) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val bass = sin(2.0 * Math.PI * 65.0 * t) * 0.7
            val noise = (Math.random() * 2.0 - 1.0) * 0.5
            val decay = Math.exp(-i.toDouble() / (sampleRate * 0.09))
            ((bass + noise) * decay * 32000.0).toInt().toShort()
        }
    }

    private fun generateRadioStatic(): ShortArray {
        val numSamples = (sampleRate * 110) / 1000
        return ShortArray(numSamples) { i ->
            val env = sin(Math.PI * (i.toDouble() / numSamples))
            val hiss = (Math.random() * 2.0 - 1.0) * 0.45
            val squelchTone = sin(2.0 * Math.PI * 1350.0 * (i.toDouble() / sampleRate)) * 0.15
            ((hiss + squelchTone) * env * 18000.0).toInt().toShort()
        }
    }

    private fun generateMilitaryAlertBeep(): ShortArray {
        val numSamples = (sampleRate * 160) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val freq = if (i < numSamples / 2) 1046.5 else 1318.5
            val env = sin(Math.PI * ((i % (numSamples / 2)).toDouble() / (numSamples / 2)))
            (sin(2.0 * Math.PI * freq * t) * env * 20000.0).toInt().toShort()
        }
    }

    private fun generateMissionCompleteFanfare(): ShortArray {
        val numSamples = (sampleRate * 480) / 1000
        val notes = doubleArrayOf(523.25, 659.25, 783.99, 1046.5)
        val noteLen = numSamples / 4
        return ShortArray(numSamples) { i ->
            val nIdx = (i / noteLen).coerceIn(0, 3)
            val localProg = (i % noteLen).toDouble() / noteLen
            val env = (1.0 - localProg * 0.45) * sin(Math.PI * localProg.coerceIn(0.05, 0.95))
            val t = i.toDouble() / sampleRate
            (sin(2.0 * Math.PI * notes[nIdx] * t) * env * 22000.0).toInt().toShort()
        }
    }

    private fun writeWavFile(file: File, samples: ShortArray) {
        val dataSize = samples.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()

        val pcmBytes = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) {
            pcmBytes.putShort(s)
        }

        FileOutputStream(file).use { out ->
            out.write(header)
            out.write(pcmBytes.array())
        }
    }

    companion object {
        private const val SFX_MG = 0
        private const val SFX_ROCKET = 1
        private const val SFX_MISSILE = 2
        private const val SFX_EXPLOSION = 3
        private const val SFX_LOCK = 4
        private const val SFX_BOSS_WARN = 5
        private const val SFX_DRAGON = 6
        private const val SFX_PLASMA = 7
        private const val SFX_CANNON = 8
        private const val SFX_RADIO_STATIC = 9
        private const val SFX_MILITARY_BEEP = 10
        private const val SFX_MISSION_COMPLETE = 11
        private const val SFX_COUNT = 12

        private const val MAX_RADIO_QUEUE = 4
        private const val RADIO_UTTERANCE_MIN_DURATION_MS = 1_450L
    }
}
