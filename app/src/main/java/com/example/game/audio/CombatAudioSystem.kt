package com.example.game.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.example.game.model.EmpireType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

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
    NEXT_CYCLE("Eagle One, prepare for the next mission!", priority = 2, cooldownMs = 5_000L),
    ONLINE_SEARCHING("Command is scanning for an enemy pilot.", priority = 1, cooldownMs = 15_000L),
    ONLINE_CHALLENGER_FOUND("Challenger locked! Prepare for launch!", priority = 3, cooldownMs = 5_000L),
    ONLINE_CONNECTION_LOST("Warning! Tactical link interrupted. Reconnecting.", priority = 3, cooldownMs = 8_000L),
    ONLINE_RECONNECTED("Tactical link restored! Back on radar.", priority = 2, cooldownMs = 6_000L)
}

enum class MusicPhase {
    EXPLORATION,
    REGULAR_COMBAT,
    BOSS_BATTLE,
    VICTORY_CUE
}

/**
 * Procedural Audio Synthesizer, Dynamic Empire Music Engine & Military Radio Command System.
 * Features:
 * - Original synthesized orchestral + electronic looping music per Empire (DRAGON, ALIEN, ORC, HUMAN)
 *   and per combat phase (EXPLORATION, REGULAR_COMBAT, BOSS_BATTLE, VICTORY_CUE) with smooth transitions
 * - Helicopter rotor & turbine ambience loop + crisp, de-duplicated combat SFX
 * - English military radio voice announcements with static squelch, alert chimes, non-overlapping queue,
 *   anti-spam cooldowns, and smooth background music ducking while speech plays
 * - Independent Music, Sound Effects, and Radio Voice mute toggles & volume controls with anti-clipping
 */
class CombatAudioSystem(
    context: Context? = null,
    private val clockMsProvider: () -> Long = { System.currentTimeMillis() }
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sampleRate = 22050
    private val isReady = AtomicBoolean(false)
    private val isReleased = AtomicBoolean(false)
    private val isMusicPrepared = AtomicBoolean(false)
    private val isAmbiencePrepared = AtomicBoolean(false)
    private val isTtsReady = AtomicBoolean(false)

    @Volatile
    private var appCacheDir: File? = null

    @Volatile
    var isMuted = false
        set(value) {
            field = value
            syncAmbiencePlayback()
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
    var currentMusicEmpire: EmpireType = EmpireType.DRAGON
        private set

    @Volatile
    var currentMusicPhase: MusicPhase = MusicPhase.EXPLORATION
        private set

    @Volatile
    var currentStageNumber: Int = 1
        private set

    @Volatile
    var isFinalBattleMusic: Boolean = false
        private set

    @Volatile
    var isMiniBossMusic: Boolean = false
        private set

    @Volatile
    var isMusicDucked: Boolean = false
        private set

    @Volatile
    var currentMusicDuckFactor: Float = 1.0f
        private set

    @Volatile
    private var musicTransitionRampFactor: Float = 1.0f

    @Volatile
    private var musicRequested = false

    @Volatile
    private var ambienceRequested = false

    @Volatile
    var audioFocusPaused: Boolean = false
        private set

    @Volatile
    var externalFocusDuckFactor: Float = 1.0f
        private set

    @Volatile
    private var audioManager: AudioManager? = null

    @Volatile
    private var audioFocusRequest: AudioFocusRequest? = null

    @Volatile
    private var hasAudioFocus = false

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        handleAudioFocusChange(focusChange)
    }

    @Volatile
    private var soundPool: SoundPool? = null
    private var musicPlayer: MediaPlayer? = null
    private var ambiencePlayer: MediaPlayer? = null
    @Volatile
    private var tts: TextToSpeech? = null
    private val soundIds = IntArray(SFX_COUNT)
    private val loadedSampleIds = ConcurrentHashMap.newKeySet<Int>()
    private val lastPlayedMs = Array(SFX_COUNT) { AtomicLong(-10_000L) }

    // Dedicated non-nested locks: never acquire musicLock and ambienceLock together,
    // and never hold either lock across MediaPlayer.prepare(), delay(), stop(), or release().
    private val musicLock = Any()
    private val ambienceLock = Any()
    private val musicTransitionSeq = AtomicLong(0L)
    @Volatile
    private var musicTransitionJob: Job? = null
    @Volatile
    private var musicDuckJob: Job? = null
    private var preparedMusicKey: String? = null

    private val radioLock = Any()
    private val radioQueue = ArrayDeque<RadioAnnouncementType>()
    private val lastRadioTypeMs = mutableMapOf<RadioAnnouncementType, Long>()
    private val activeUtteranceToken = AtomicLong(0L)

    @Volatile
    private var activeUtteranceId: String? = null

    @Volatile
    private var isRadioSpeaking = false

    @Volatile
    private var radioBusyUntilMs = 0L
    @Volatile
    private var radioReleaseJob: Job? = null

    private val _radioHistory = CopyOnWriteArrayList<String>()
    val radioHistory: List<String> get() = _radioHistory.toList()

    private val _sfxEventHistory = CopyOnWriteArrayList<String>()
    val sfxEventHistory: List<String> get() = _sfxEventHistory.toList()

    private val _musicTransitionHistory = CopyOnWriteArrayList<String>()
    val musicTransitionHistory: List<String> get() = _musicTransitionHistory.toList()

    val isRadioBusy: Boolean
        get() = isRadioSpeaking || clockMsProvider() < radioBusyUntilMs

    val isAmbienceActive: Boolean
        get() = ambienceRequested && !isMuted && !audioFocusPaused && !isReleased.get() && (masterVolume * ambienceVolume > 0.001f)

    val effectiveMusicGain: Float
        get() = if (isMusicMuted || !musicRequested || audioFocusPaused || isReleased.get()) {
            0f
        } else {
            (BASE_MUSIC_GAIN * masterVolume * musicVolume * currentMusicDuckFactor * externalFocusDuckFactor * musicTransitionRampFactor)
                .coerceIn(0f, MAX_MIX_GAIN)
        }

    val effectiveAmbienceGain: Float
        get() = if (isMuted || !ambienceRequested || audioFocusPaused || isReleased.get()) {
            0f
        } else {
            (BASE_AMBIENCE_GAIN * masterVolume * ambienceVolume * externalFocusDuckFactor).coerceIn(0f, MAX_MIX_GAIN)
        }

    val isMusicPlayingActive: Boolean
        get() = musicRequested && !isMusicMuted && !audioFocusPaused && !isReleased.get() && (masterVolume * musicVolume > 0.001f)

    init {
        if (context != null) {
            val appCtx = context.applicationContext
            appCacheDir = File(appCtx.cacheDir, "war_sfx").apply { mkdirs() }
            audioManager = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            initializeSoundPool(appCtx)
            initializeRadioTts(appCtx)
        }
    }

    /**
     * Backward-compatible audio mute setter: when [radioEnabled] is omitted, it follows [sfxEnabled].
     * UI settings pass all 3 independent toggles explicitly so SFX, Music, and Radio can be muted separately.
     */
    fun setAudioEnabled(
        sfxEnabled: Boolean,
        musicEnabled: Boolean,
        radioEnabled: Boolean = sfxEnabled
    ) {
        isMuted = !sfxEnabled
        isMusicMuted = !musicEnabled
        isRadioMuted = !radioEnabled
        syncMusicPlayback()
        syncAmbiencePlayback()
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
        syncMusicPlayback()
        syncAmbiencePlayback()
    }

    fun setMusicContext(
        empire: EmpireType,
        phase: MusicPhase,
        stageNumber: Int = 1,
        isFinalBattle: Boolean = false,
        isMiniBoss: Boolean = false
    ) {
        if (isReleased.get()) return
        val clampedStage = stageNumber.coerceIn(1, 4)
        val key = "${empire.name}:${phase.name}:s$clampedStage:f${if (isFinalBattle) 1 else 0}:m${if (isMiniBoss) 1 else 0}"
        val changed: Boolean
        synchronized(musicLock) {
            changed = (
                currentMusicEmpire != empire ||
                    currentMusicPhase != phase ||
                    currentStageNumber != clampedStage ||
                    isFinalBattleMusic != isFinalBattle ||
                    isMiniBossMusic != isMiniBoss
                )
            if (!changed && preparedMusicKey == key) {
                return
            }
            currentMusicEmpire = empire
            currentMusicPhase = phase
            currentStageNumber = clampedStage
            isFinalBattleMusic = isFinalBattle
            isMiniBossMusic = isMiniBoss
            if (changed || _musicTransitionHistory.lastOrNull() != key) {
                if (_musicTransitionHistory.size >= 128) {
                    _musicTransitionHistory.removeAt(0)
                }
                _musicTransitionHistory.add(key)
            }
        }
        val cacheDir = appCacheDir ?: return
        transitionMusicTrack(cacheDir, empire, phase, key, clampedStage, isFinalBattle, isMiniBoss)
    }

    fun startMusic() {
        musicRequested = true
        if (!isMusicMuted) {
            requestAudioFocusIfNeeded()
        }
        syncMusicPlayback()
    }

    fun pauseMusic() {
        musicRequested = false
        syncMusicPlayback()
        if (!ambienceRequested) {
            abandonAudioFocus()
        }
    }

    fun startAmbience() {
        ambienceRequested = true
        if (!isMuted) {
            requestAudioFocusIfNeeded()
        }
        syncAmbiencePlayback()
    }

    fun pauseAmbience() {
        ambienceRequested = false
        syncAmbiencePlayback()
        if (!musicRequested) {
            abandonAudioFocus()
        }
    }

    fun requestAudioFocusIfNeeded() {
        if (isReleased.get() || hasAudioFocus) return
        val am = audioManager ?: return
        try {
            val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = audioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setWillPauseWhenDucked(false)
                    .setOnAudioFocusChangeListener(audioFocusListener)
                    .build()
                    .also { audioFocusRequest = it }
                am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    audioFocusListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN
                ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            }
            hasAudioFocus = granted
            if (granted) {
                audioFocusPaused = false
                externalFocusDuckFactor = 1.0f
            }
        } catch (_: Exception) {
            // Headless/restricted environments continue gracefully
        }
    }

    fun abandonAudioFocus() {
        val am = audioManager ?: return
        if (!hasAudioFocus) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(audioFocusListener)
            }
        } catch (_: Exception) {
        } finally {
            hasAudioFocus = false
        }
    }

    internal fun handleAudioFocusChange(focusChange: Int) {
        if (isReleased.get()) return
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                audioFocusPaused = true
                externalFocusDuckFactor = 1.0f
                hasAudioFocus = false
                stopRadioSpeech()
                syncMusicPlayback()
                syncAmbiencePlayback()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                audioFocusPaused = true
                syncMusicPlayback()
                syncAmbiencePlayback()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                audioFocusPaused = false
                externalFocusDuckFactor = 0.25f
                syncMusicPlayback()
                syncAmbiencePlayback()
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                audioFocusPaused = false
                externalFocusDuckFactor = 1.0f
                hasAudioFocus = true
                syncMusicPlayback()
                syncAmbiencePlayback()
            }
        }
    }

    fun resetRadioState() {
        synchronized(radioLock) {
            radioQueue.clear()
            lastRadioTypeMs.clear()
            isRadioSpeaking = false
            radioBusyUntilMs = 0L
            activeUtteranceId = null
            activeUtteranceToken.incrementAndGet()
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
            activeUtteranceId = null
            activeUtteranceToken.incrementAndGet()
        }
        restoreMusicDuck(immediate = true)
    }

    private fun hasActiveMusicPlayer(): Boolean =
        synchronized(musicLock) { musicPlayer != null }

    private fun updateMusicDuckFactor(ducked: Boolean) {
        isMusicDucked = ducked
        val targetDuck = if (ducked) DUCKED_MUSIC_FACTOR else 1.0f
        if (!hasActiveMusicPlayer() || isReleased.get()) {
            musicDuckJob?.cancel()
            currentMusicDuckFactor = targetDuck
            syncMusicPlayback()
            return
        }
        musicDuckJob?.cancel()
        musicDuckJob = scope.launch {
            val start = currentMusicDuckFactor
            val steps = if (ducked) 5 else 8
            val stepDelayMs = if (ducked) 28L else 36L
            for (step in 1..steps) {
                if (isReleased.get()) return@launch
                val t = step.toFloat() / steps.toFloat()
                currentMusicDuckFactor = start + (targetDuck - start) * t
                syncMusicPlayback()
                delay(stepDelayMs)
            }
            currentMusicDuckFactor = targetDuck
            syncMusicPlayback()
        }
    }

    private fun restoreMusicDuck(immediate: Boolean = false) {
        isMusicDucked = false
        if (immediate || !hasActiveMusicPlayer() || isReleased.get()) {
            musicDuckJob?.cancel()
            currentMusicDuckFactor = 1.0f
            syncMusicPlayback()
        } else {
            updateMusicDuckFactor(ducked = false)
        }
    }

    private fun syncMusicPlayback() {
        synchronized(musicLock) {
            val player = musicPlayer ?: return
            if (isReleased.get() || !isMusicPrepared.get()) return
            try {
                val vol = effectiveMusicGain
                if (!isMusicMuted && musicRequested && !audioFocusPaused && vol > 0.001f) {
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
    }

    private fun syncAmbiencePlayback() {
        synchronized(ambienceLock) {
            val player = ambiencePlayer ?: return
            if (isReleased.get() || !isAmbiencePrepared.get()) return
            try {
                val vol = effectiveAmbienceGain
                if (!isMuted && ambienceRequested && !audioFocusPaused && vol > 0.001f) {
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
                                    onRadioUtteranceCompleted(expectedUtteranceId = utteranceId)
                                }
                                @Deprecated("Deprecated in Java")
                                override fun onError(utteranceId: String?) {
                                    onRadioUtteranceCompleted(expectedUtteranceId = utteranceId)
                                }
                                override fun onError(utteranceId: String?, errorCode: Int) {
                                    onRadioUtteranceCompleted(expectedUtteranceId = utteranceId)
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
                .setMaxStreams(8)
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
        pool.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0 && sampleId > 0) {
                loadedSampleIds.add(sampleId)
            }
        }

        scope.launch {
            if (isReleased.get()) return@launch
            try {
                val sfxDir = appCacheDir ?: File(appContext.cacheDir, "war_sfx").apply { mkdirs() }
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
                    SFX_MISSION_COMPLETE to { generateMissionCompleteFanfare() },
                    SFX_ENEMY_ROTOR to { generateEnemyRotor() },
                    SFX_JET_FLYBY to { generateJetFlyby() },
                    SFX_LASER to { generateLaserFire() },
                    SFX_FIRE_ATTACK to { generateFireAttack() },
                    SFX_BOMB_DROP to { generateBombDrop() }
                )
                for ((idx, generator) in specs) {
                    if (isReleased.get()) return@launch
                    val wavFile = File(sfxDir, "sfx_${idx}_v3.wav")
                    if (!wavFile.exists() || wavFile.length() < 44L) {
                        writeWavFile(wavFile, normalizeSamples(generator()))
                    }
                    soundIds[idx] = pool.load(wavFile.absolutePath, 1)
                }
                isReady.set(true)

                val initialEmpire = currentMusicEmpire
                val initialPhase = currentMusicPhase
                val initialStage = currentStageNumber
                val initialFinal = isFinalBattleMusic
                val initialMini = isMiniBossMusic
                val initialKey = "${initialEmpire.name}:${initialPhase.name}:s$initialStage:f${if (initialFinal) 1 else 0}:m${if (initialMini) 1 else 0}"
                transitionMusicTrack(sfxDir, initialEmpire, initialPhase, initialKey, initialStage, initialFinal, initialMini)

                val ambFile = File(sfxDir, "ambience_rotor_v2.wav")
                if (!ambFile.exists() || ambFile.length() < 44L) {
                    writeWavFile(ambFile, normalizeSamples(generateRotorAndEngineAmbience()))
                }
                prepareAmbiencePlayer(ambFile)
            } catch (_: Exception) {
                // Keep gameplay silent rather than crashing if storage/audio fails
            }
        }
    }

    private fun musicFileFor(
        sfxDir: File,
        empire: EmpireType,
        phase: MusicPhase,
        stageNumber: Int = 1,
        isFinalBattle: Boolean = false,
        isMiniBoss: Boolean = false
    ): File = File(
        sfxDir,
        "bgm_${empire.name.lowercase()}_${phase.name.lowercase()}_s${stageNumber.coerceIn(1, 4)}_f${if (isFinalBattle) 1 else 0}_m${if (isMiniBoss) 1 else 0}_v3.wav"
    )

    private fun transitionMusicTrack(
        sfxDir: File,
        empire: EmpireType,
        phase: MusicPhase,
        targetKey: String,
        stageNumber: Int = 1,
        isFinalBattle: Boolean = false,
        isMiniBoss: Boolean = false
    ) {
        if (isReleased.get()) return
        val seq = musicTransitionSeq.incrementAndGet()
        musicTransitionJob?.cancel()
        musicTransitionJob = scope.launch {
            if (isReleased.get() || seq != musicTransitionSeq.get()) return@launch
            try {
                val bgmFile = musicFileFor(sfxDir, empire, phase, stageNumber, isFinalBattle, isMiniBoss)
                if (!bgmFile.exists() || bgmFile.length() < 44L) {
                    val samples = generateStageMusicTrack(empire, phase, stageNumber, isFinalBattle, isMiniBoss)
                    writeWavFile(bgmFile, normalizeSamples(samples))
                }
                if (isReleased.get() || seq != musicTransitionSeq.get()) return@launch

                val nextPlayer = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    setDataSource(bgmFile.absolutePath)
                    isLooping = phase != MusicPhase.VICTORY_CUE
                    setOnErrorListener { _, _, _ ->
                        isMusicPrepared.set(false)
                        true
                    }
                    if (phase == MusicPhase.VICTORY_CUE) {
                        setOnCompletionListener {
                            if (!isReleased.get() && currentMusicPhase == MusicPhase.VICTORY_CUE) {
                                setMusicContext(currentMusicEmpire, MusicPhase.EXPLORATION)
                            }
                        }
                    }
                    prepare()
                }
                if (isReleased.get() || seq != musicTransitionSeq.get()) {
                    nextPlayer.release()
                    return@launch
                }

                // Smooth fade out of previous music player while holding lock only for fast checks/swaps
                val shouldFadePrev = synchronized(musicLock) { musicPlayer != null && isMusicPrepared.get() }
                if (shouldFadePrev) {
                    for (step in 5 downTo 0) {
                        if (isReleased.get() || seq != musicTransitionSeq.get()) {
                            safeReleaseMediaPlayer(nextPlayer)
                            return@launch
                        }
                        musicTransitionRampFactor = step / 5f
                        syncMusicPlayback()
                        delay(28L)
                    }
                }

                // Atomically swap players under musicLock; release evicted/aborted player outside the lock
                var playerToRelease: MediaPlayer? = null
                var installed = false
                synchronized(musicLock) {
                    if (isReleased.get() || seq != musicTransitionSeq.get()) {
                        playerToRelease = nextPlayer
                    } else {
                        playerToRelease = musicPlayer
                        isMusicPrepared.set(false)
                        musicPlayer = nextPlayer
                        preparedMusicKey = targetKey
                        isMusicPrepared.set(true)
                        installed = true
                    }
                }
                safeStopAndReleaseMediaPlayer(playerToRelease)
                if (!installed) {
                    return@launch
                }

                // Smooth fade in of the new track
                musicTransitionRampFactor = 0.05f
                syncMusicPlayback()
                for (step in 1..6) {
                    if (isReleased.get() || seq != musicTransitionSeq.get()) return@launch
                    musicTransitionRampFactor = step / 6f
                    syncMusicPlayback()
                    delay(28L)
                }
                musicTransitionRampFactor = 1.0f
                syncMusicPlayback()
            } catch (_: Exception) {
                musicTransitionRampFactor = 1.0f
            }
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
                setOnErrorListener { _, _, _ ->
                    synchronized(ambienceLock) { isAmbiencePrepared.set(false) }
                    true
                }
                prepare()
            }
            var playerToRelease: MediaPlayer? = null
            var installed = false
            synchronized(ambienceLock) {
                if (isReleased.get()) {
                    playerToRelease = mp
                } else {
                    playerToRelease = ambiencePlayer
                    ambiencePlayer = mp
                    isAmbiencePrepared.set(true)
                    installed = true
                }
            }
            safeStopAndReleaseMediaPlayer(playerToRelease)
            if (installed) {
                syncAmbiencePlayback()
            }
        } catch (_: Exception) {
            // Safe fallback on headless environments
        }
    }

    private fun safeReleaseMediaPlayer(player: MediaPlayer?) {
        if (player == null) return
        try {
            player.release()
        } catch (_: Exception) {}
    }

    private fun safeStopAndReleaseMediaPlayer(player: MediaPlayer?) {
        if (player == null) return
        try {
            if (player.isPlaying) player.stop()
        } catch (_: Exception) {}
        try {
            player.release()
        } catch (_: Exception) {}
    }

    // Combat & Military Radio Sound Triggers
    fun playMachineGun() = playSound(SFX_MG, volume = 0.48f, minIntervalMs = 90L, eventTag = "MG")
    fun playRocketLaunch() = playSound(SFX_ROCKET, volume = 0.72f, minIntervalMs = 130L, eventTag = "ROCKET")
    fun playMissileLaunch() = playSound(SFX_MISSILE, volume = 0.76f, minIntervalMs = 190L, eventTag = "MISSILE")
    fun playExplosion() = playSound(SFX_EXPLOSION, volume = 0.78f, minIntervalMs = 95L, eventTag = "EXPLOSION")
    fun playTargetLockBeep() = playSound(SFX_LOCK, volume = 0.44f, minIntervalMs = 220L, eventTag = "LOCK")
    fun playBossWarning() {
        playSound(SFX_BOSS_WARN, volume = 0.82f, minIntervalMs = 550L, eventTag = "BOSS_ALARM")
    }
    fun playDragonRoar() = playSound(SFX_DRAGON, volume = 0.76f, minIntervalMs = 450L, eventTag = "DRAGON_ROAR")
    fun playPlasmaCharge() = playSound(SFX_PLASMA, volume = 0.68f, minIntervalMs = 260L, eventTag = "PLASMA")
    fun playHeavyCannon() = playSound(SFX_CANNON, volume = 0.76f, minIntervalMs = 240L, eventTag = "CANNON")
    fun playRadioStaticSquelch() = playRadioChannelSound(SFX_RADIO_STATIC, volume = 0.36f, minIntervalMs = 140L, eventTag = "RADIO_STATIC")
    fun playMilitaryAlertBeep() = playRadioChannelSound(SFX_MILITARY_BEEP, volume = 0.56f, minIntervalMs = 180L, eventTag = "MILITARY_BEEP")
    fun playMissionComplete() = playSound(SFX_MISSION_COMPLETE, volume = 0.80f, minIntervalMs = 600L, eventTag = "MISSION_COMPLETE")
    fun playFinalVictory() = playSound(SFX_MISSION_COMPLETE, volume = 0.88f, minIntervalMs = 400L, eventTag = "FINAL_VICTORY")
    fun playEnemyRotor() = playSound(SFX_ENEMY_ROTOR, volume = 0.28f, minIntervalMs = 460L, eventTag = "ENEMY_ROTOR")
    fun playJetFlyby() = playSound(SFX_JET_FLYBY, volume = 0.62f, minIntervalMs = 340L, eventTag = "JET_FLYBY")
    fun playLaserFire() = playSound(SFX_LASER, volume = 0.72f, minIntervalMs = 260L, eventTag = "LASER")
    fun playFireAttack() = playSound(SFX_FIRE_ATTACK, volume = 0.68f, minIntervalMs = 240L, eventTag = "FIRE_ATTACK")
    fun playBombDrop() = playSound(SFX_BOMB_DROP, volume = 0.60f, minIntervalMs = 220L, eventTag = "BOMB_DROP")

    // Exact 8 Required English Military Radio Voice Announcements
    fun playRadioMissionStart(): Boolean = enqueueRadioAnnouncement(RadioAnnouncementType.MISSION_START)
    fun playRadioEnemyDetection(): Boolean = enqueueRadioAnnouncement(RadioAnnouncementType.ENEMY_DETECTION)
    fun playRadioIncomingAttack(): Boolean = enqueueRadioAnnouncement(RadioAnnouncementType.INCOMING_ATTACK)
    fun playRadioWaveTransition(): Boolean = enqueueRadioAnnouncement(RadioAnnouncementType.WAVE_TRANSITION)
    fun playRadioWaveCleared(): Boolean = enqueueRadioAnnouncement(RadioAnnouncementType.WAVE_CLEARED)
    fun playRadioBigBossArrival(): Boolean = enqueueRadioAnnouncement(RadioAnnouncementType.BIG_BOSS_ARRIVAL)
    fun playRadioBigBossDefeated(): Boolean = enqueueRadioAnnouncement(RadioAnnouncementType.BIG_BOSS_DEFEATED)
    fun playRadioNextCycle(): Boolean = enqueueRadioAnnouncement(RadioAnnouncementType.NEXT_CYCLE)
    // Additive Global 1v1 Online Military Radio cues
    fun playRadioOnlineSearching(): Boolean = enqueueRadioAnnouncement(RadioAnnouncementType.ONLINE_SEARCHING)
    fun playRadioOnlineChallengerFound(): Boolean = enqueueRadioAnnouncement(RadioAnnouncementType.ONLINE_CHALLENGER_FOUND)
    fun playRadioOnlineConnectionLost(): Boolean = enqueueRadioAnnouncement(RadioAnnouncementType.ONLINE_CONNECTION_LOST)
    fun playRadioOnlineReconnected(): Boolean = enqueueRadioAnnouncement(RadioAnnouncementType.ONLINE_RECONNECTED)

    fun enqueueRadioAnnouncement(type: RadioAnnouncementType): Boolean {
        if (isRadioMuted || isReleased.get()) return false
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

    /**
     * Deterministically completes the active radio utterance (useful both when TTS finishes
     * and in unit tests to verify queued announcement dispatch and music duck restoration).
     */
    fun completeActiveRadioForTest() {
        onRadioUtteranceCompleted(expectedUtteranceId = activeUtteranceId)
    }

    private fun dispatchRadioAnnouncement(type: RadioAnnouncementType) {
        if (isRadioMuted || isReleased.get()) {
            onRadioUtteranceCompleted(expectedUtteranceId = activeUtteranceId)
            return
        }
        val token = activeUtteranceToken.incrementAndGet()
        val utteranceId = "radio_${type.name}_$token"
        activeUtteranceId = utteranceId

        // Duck background music smoothly while keeping SFX/rotor/warnings clear
        updateMusicDuckFactor(ducked = true)

        _radioHistory.add(type.line)
        playRadioStaticSquelch()
        when (type) {
            RadioAnnouncementType.BIG_BOSS_ARRIVAL -> if (!isMuted) playBossWarning()
            RadioAnnouncementType.BIG_BOSS_DEFEATED,
            RadioAnnouncementType.WAVE_CLEARED -> if (!isMuted) playMissionComplete()
            else -> playMilitaryAlertBeep()
        }

        val effVol = (masterVolume * radioVolume).coerceIn(0f, 1f)
        val ttsEngine = tts
        val spokeViaTts = if (ttsEngine != null && isTtsReady.get()) {
            try {
                val params = Bundle().apply {
                    putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, effVol)
                }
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
            onRadioUtteranceCompleted(expectedUtteranceId = utteranceId)
        }
    }

    private fun onRadioUtteranceCompleted(expectedUtteranceId: String? = null) {
        val nextType: RadioAnnouncementType?
        synchronized(radioLock) {
            if (expectedUtteranceId != null &&
                activeUtteranceId != null &&
                expectedUtteranceId != activeUtteranceId
            ) {
                return
            }
            activeUtteranceId = null
            radioReleaseJob?.cancel()
            radioReleaseJob = null
            isRadioSpeaking = false
            radioBusyUntilMs = 0L

            nextType = if (!isRadioMuted && !isReleased.get()) {
                var selected: RadioAnnouncementType? = null
                while (radioQueue.isNotEmpty() && selected == null) {
                    val candidate = radioQueue.removeFirstOrNull() ?: break
                    val now = clockMsProvider()
                    val prevMs = lastRadioTypeMs[candidate]
                    if (prevMs == null || (now - prevMs) >= candidate.cooldownMs) {
                        isRadioSpeaking = true
                        radioBusyUntilMs = now + RADIO_UTTERANCE_MIN_DURATION_MS
                        lastRadioTypeMs[candidate] = now
                        selected = candidate
                    }
                }
                selected
            } else {
                radioQueue.clear()
                null
            }
        }
        if (nextType != null) {
            dispatchRadioAnnouncement(nextType)
        } else {
            // Smoothly restore music volume once radio announcements finish
            restoreMusicDuck(immediate = false)
        }
    }

    private fun playRadioChannelSound(index: Int, volume: Float, minIntervalMs: Long, eventTag: String) {
        // Radio squelch/beep plays whenever either Radio or SFX is active (so radio still has authentic squelch even if SFX muted)
        if ((isRadioMuted && isMuted) || isReleased.get()) return
        val effVol = (volume * masterVolume * maxOf(radioVolume, sfxVolume)).coerceIn(0f, MAX_MIX_GAIN)
        if (effVol <= 0.001f) return
        dispatchSoundPool(index, effVol, minIntervalMs, eventTag)
    }

    private fun playSound(index: Int, volume: Float, minIntervalMs: Long, eventTag: String? = null) {
        if (isMuted || isReleased.get()) return
        val effVol = (volume * masterVolume * sfxVolume).coerceIn(0f, MAX_MIX_GAIN)
        if (effVol <= 0.001f) return
        dispatchSoundPool(index, effVol, minIntervalMs, eventTag)
    }

    private fun dispatchSoundPool(index: Int, effVol: Float, minIntervalMs: Long, eventTag: String?) {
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
        if (sid == 0 || (loadedSampleIds.isNotEmpty() && !loadedSampleIds.contains(sid))) return

        try {
            pool.play(sid, effVol, effVol, 1, 0, 1.0f)
        } catch (_: Exception) {}
    }

    fun release() {
        if (isReleased.compareAndSet(false, true)) {
            isReady.set(false)
            isTtsReady.set(false)
            musicRequested = false
            ambienceRequested = false
            audioFocusPaused = false
            loadedSampleIds.clear()
            musicTransitionSeq.incrementAndGet()
            musicTransitionJob?.cancel()
            musicDuckJob?.cancel()
            radioReleaseJob?.cancel()
            abandonAudioFocus()

            // Detach all native audio handles atomically under locks, then release off the UI thread
            val ttsToRelease = tts.also { tts = null }
            val poolToRelease = soundPool.also { soundPool = null }
            val musicToRelease: MediaPlayer? = synchronized(musicLock) {
                isMusicPrepared.set(false)
                preparedMusicKey = null
                musicPlayer.also { musicPlayer = null }
            }
            val ambienceToRelease: MediaPlayer? = synchronized(ambienceLock) {
                isAmbiencePrepared.set(false)
                ambiencePlayer.also { ambiencePlayer = null }
            }
            scope.cancel()

            if (ttsToRelease != null || poolToRelease != null || musicToRelease != null || ambienceToRelease != null) {
                val cleanup = Runnable {
                    try {
                        ttsToRelease?.stop()
                        ttsToRelease?.shutdown()
                    } catch (_: Exception) {}
                    try {
                        poolToRelease?.release()
                    } catch (_: Exception) {}
                    safeStopAndReleaseMediaPlayer(musicToRelease)
                    safeStopAndReleaseMediaPlayer(ambienceToRelease)
                }
                try {
                    cleanupExecutor.execute(cleanup)
                } catch (_: Exception) {
                    cleanup.run()
                }
            }
        }
    }

    internal fun isReleasedForTest(): Boolean = isReleased.get()
    internal fun isMusicPlayerAttachedForTest(): Boolean = synchronized(musicLock) { musicPlayer != null }
    internal fun isAmbiencePlayerAttachedForTest(): Boolean = synchronized(ambienceLock) { ambiencePlayer != null }

    /**
     * Synthesizes original orchestral + electronic military action music tailored to [empire] and [phase].
     * Uses overlap-added loop tails and soft normalization so loops are seamless and free of clipping.
     */
    internal fun generateMusicTrack(empire: EmpireType, phase: MusicPhase): ShortArray {
        return generateStageMusicTrack(
            empire = empire,
            phase = phase,
            stageNumber = 1,
            isFinalBattle = false,
            isMiniBoss = false
        )
    }

    internal fun generateStageMusicTrack(
        empire: EmpireType,
        phase: MusicPhase,
        stageNumber: Int = 1,
        isFinalBattle: Boolean = false,
        isMiniBoss: Boolean = false
    ): ShortArray {
        val durationSec = when (phase) {
            MusicPhase.EXPLORATION -> 8
            MusicPhase.REGULAR_COMBAT -> 4
            MusicPhase.BOSS_BATTLE -> 4
            MusicPhase.VICTORY_CUE -> 2
        }
        val numSamples = sampleRate * durationSec
        val loopSamples = if (phase == MusicPhase.VICTORY_CUE) numSamples else numSamples + (sampleRate * 0.03f).toInt()
        val raw = DoubleArray(loopSamples)
        val stagePitchOffset = if (isFinalBattle) 2 else (stageNumber.coerceIn(1, 4) - 1)
        val tensionBoost = if (isFinalBattle) 1.24 else if (isMiniBoss) 1.12 else 1.0 + (stageNumber.coerceIn(1, 4) - 1) * 0.04

        // Distinct Empire Harmonic Themes (Root Hz & Scale Ratios)
        val bassRoot: Double
        val motifSemitones: IntArray
        val chordRootsSemitones: IntArray
        val brassBrightness: Double
        val synthMix: Double
        when (empire) {
            EmpireType.DRAGON -> {
                // Heroic Phrygian D-minor orchestral brass & volcanic timpani
                bassRoot = 73.42 // D2
                motifSemitones = intArrayOf(0, 1, 5, 7, 8, 7, 5, 1)
                chordRootsSemitones = intArrayOf(0, 1, 5, 0)
                brassBrightness = 0.85
                synthMix = 0.45
            }
            EmpireType.ALIEN -> {
                // Cosmic C#-minor / sci-fi pulsing synth arpeggio + atmospheric pad
                bassRoot = 69.30 // C#2
                motifSemitones = intArrayOf(0, 3, 7, 11, 12, 7, 6, 3)
                chordRootsSemitones = intArrayOf(0, 6, 3, 7)
                brassBrightness = 0.50
                synthMix = 0.88
            }
            EmpireType.ORC -> {
                // Heavy Dorian C2/G1 war-march brass + industrial percussion
                bassRoot = 65.41 // C2
                motifSemitones = intArrayOf(0, 3, 5, 7, 10, 7, 5, 3)
                chordRootsSemitones = intArrayOf(0, 3, 5, 10)
                brassBrightness = 0.92
                synthMix = 0.40
            }
            EmpireType.HUMAN -> {
                // Heroic A-minor aviation anthem with crisp snare cadence & horn fifths
                bassRoot = 55.00 // A1
                motifSemitones = intArrayOf(0, 4, 7, 12, 9, 7, 5, 2)
                chordRootsSemitones = intArrayOf(0, 5, 7, 4)
                brassBrightness = 0.80
                synthMix = 0.65
            }
        }

        val tunedBassRoot = if (stagePitchOffset == 0) bassRoot else bassRoot * 2.0.pow(stagePitchOffset / 12.0)

        fun semiToFreq(root: Double, semi: Int): Double = root * 2.0.pow(semi / 12.0)

        when (phase) {
            MusicPhase.EXPLORATION -> {
                val barSamples = numSamples / 4
                val pulseSamples = numSamples / 16
                var bassPhase = 0.0
                var padPhase1 = 0.0
                var padPhase2 = 0.0
                var hornPhase = 0.0
                for (i in 0 until loopSamples) {
                    val idx = i % numSamples
                    val bar = (idx / barSamples).coerceIn(0, 3)
                    val pulseIdx = (idx / pulseSamples).coerceIn(0, 15)
                    val pulseProg = (idx % pulseSamples).toDouble() / pulseSamples
                    val barProg = (idx % barSamples).toDouble() / barSamples

                    val chordSemi = chordRootsSemitones[bar]
                    val fBass = semiToFreq(tunedBassRoot, chordSemi)
                    val fFifth = semiToFreq(tunedBassRoot * 2.0, chordSemi + 7)
                    val fHorn = semiToFreq(tunedBassRoot * 4.0, motifSemitones[pulseIdx % motifSemitones.size])

                    bassPhase += 2.0 * PI * fBass / sampleRate
                    padPhase1 += 2.0 * PI * (fBass * 2.0) / sampleRate
                    padPhase2 += 2.0 * PI * fFifth / sampleRate
                    hornPhase += 2.0 * PI * fHorn / sampleRate

                    val swellEnv = sin(PI * barProg).coerceIn(0.15, 1.0)
                    val pulseEnv = exp(-pulseProg * 3.2) * sin(PI * pulseProg.coerceAtMost(0.5))

                    val subBass = (sin(bassPhase) * 0.65 + sin(bassPhase * 2.0) * 0.25) * 0.36 * (0.45 + 0.55 * pulseEnv)
                    val stringsPad = (sin(padPhase1) + sin(padPhase2) * 0.72 + sin(padPhase1 * 2.0) * 0.22) * 0.16 * swellEnv
                    val lightHorn = if (pulseIdx % 2 == 0) {
                        (sin(hornPhase) * 0.65 + sin(hornPhase * 2.0) * 0.25 * brassBrightness) * 0.19 * exp(-pulseProg * 2.6)
                    } else 0.0
                    // Soft exploration pulse kick on bar beats
                    val beatProg = (idx % (barSamples / 2)).toDouble() / (barSamples / 2)
                    val kick = if (beatProg < 0.18) sin(2.0 * PI * (95.0 - beatProg * 240.0) * (beatProg * 0.4)) * exp(-beatProg * 20.0) * 0.24 else 0.0

                    raw[i] = subBass + stringsPad + lightHorn + kick
                }
            }

            MusicPhase.REGULAR_COMBAT -> {
                val barSamples = numSamples / 4
                val stepSamples = numSamples / 16
                var bassPhase = 0.0
                var arpPhase = 0.0
                var brassPhase = 0.0
                for (i in 0 until loopSamples) {
                    val idx = i % numSamples
                    val bar = (idx / barSamples).coerceIn(0, 3)
                    val step = (idx / stepSamples).coerceIn(0, 15)
                    val stepProg = (idx % stepSamples).toDouble() / stepSamples
                    val chordSemi = chordRootsSemitones[bar]

                    val fBass = semiToFreq(tunedBassRoot, chordSemi)
                    val fArp = semiToFreq(tunedBassRoot * 4.0, chordSemi + motifSemitones[step % motifSemitones.size])
                    val fBrass = semiToFreq(tunedBassRoot * 2.0, chordSemi + if (step % 4 == 0) 7 else 0)

                    bassPhase += 2.0 * PI * fBass / sampleRate
                    arpPhase += 2.0 * PI * fArp / sampleRate
                    brassPhase += 2.0 * PI * fBrass / sampleRate

                    val bassEnv = exp(-stepProg * 3.8)
                    val bass = (sin(bassPhase) * 0.65 + sin(bassPhase * 2.0) * 0.35 + sin(bassPhase * 3.0) * 0.15) * 0.38 * (0.35 + 0.65 * bassEnv)
                    val arpEnv = exp(-stepProg * 4.5)
                    val arp = (sin(arpPhase) * 0.6 + sin(arpPhase * 2.0) * 0.35 * synthMix) * 0.22 * arpEnv
                    val brass = (sin(brassPhase) + sin(brassPhase * 2.0) * 0.4 * brassBrightness + sin(brassPhase * 3.0) * 0.22) * 0.18

                    // Kick on 0, 2, 4, 6... (every half-bar beat) + snare on odd beats
                    val kick = if (step % 2 == 0 && stepProg < 0.45) {
                        val kt = stepProg * (stepSamples.toDouble() / sampleRate)
                        sin(2.0 * PI * (130.0 * exp(-kt * 18.0) + 42.0) * kt) * exp(-kt * 14.0) * 0.42
                    } else 0.0
                    val snare = if (step % 4 == 2 && stepProg < 0.35) {
                        val n = ((i * 1103515245 + 12345) and 0x7fff) / 16384.0 - 1.0
                        n * exp(-stepProg * 9.5) * 0.22
                    } else 0.0
                    val hat = if (step % 2 == 1 && stepProg < 0.18) {
                        val n = ((i * 214013 + 2531011) and 0x7fff) / 16384.0 - 1.0
                        n * exp(-stepProg * 18.0) * 0.08
                    } else 0.0

                    raw[i] = bass + arp + brass + kick + snare + hat
                }
            }

            MusicPhase.BOSS_BATTLE -> {
                val barSamples = numSamples / 4
                val stepSamples = numSamples / 32
                var bassPhase = 0.0
                var leadPhase = 0.0
                var hornPhase = 0.0
                for (i in 0 until loopSamples) {
                    val idx = i % numSamples
                    val bar = (idx / barSamples).coerceIn(0, 3)
                    val step = (idx / stepSamples).coerceIn(0, 31)
                    val stepProg = (idx % stepSamples).toDouble() / stepSamples
                    val chordSemi = chordRootsSemitones[bar]

                    // Urgent dramatic tritone/octave alternating bass + double-time lead ostinato
                    val octaveJump = if (step % 2 == 1) 12 else 0
                    val fBass = semiToFreq(tunedBassRoot, chordSemi + octaveJump)
                    val fLead = semiToFreq(tunedBassRoot * 4.0, chordSemi + motifSemitones[step % motifSemitones.size])
                    val fHorn = semiToFreq(tunedBassRoot * 2.0, chordSemi + if (step % 8 < 4) 7 else 6)

                    bassPhase += 2.0 * PI * fBass / sampleRate
                    leadPhase += 2.0 * PI * fLead / sampleRate
                    hornPhase += 2.0 * PI * fHorn / sampleRate

                    val bass = (sin(bassPhase) * 0.7 + sin(bassPhase * 2.0) * 0.35 + sin(bassPhase * 3.0) * 0.2) * 0.40 * exp(-stepProg * 3.0)
                    val lead = (sin(leadPhase) * 0.6 + sin(leadPhase * 2.0) * 0.4 * synthMix + sin(leadPhase * 3.0) * 0.2) * 0.25 * exp(-stepProg * 3.5)
                    val horn = (sin(hornPhase) + sin(hornPhase * 2.0) * 0.5 * brassBrightness + sin(hornPhase * 3.0) * 0.25) * 0.22

                    // Double-kick war drums + heavy snare hits
                    val kick = if (step % 2 == 0 && stepProg < 0.55) {
                        val kt = stepProg * (stepSamples.toDouble() / sampleRate)
                        sin(2.0 * PI * (150.0 * exp(-kt * 22.0) + 46.0) * kt) * exp(-kt * 16.0) * 0.45
                    } else 0.0
                    val snare = if (step % 4 == 2 && stepProg < 0.45) {
                        val n = ((i * 1103515245 + 12345) and 0x7fff) / 16384.0 - 1.0
                        (n * 0.75 + sin(2.0 * PI * 185.0 * (i.toDouble() / sampleRate)) * 0.25) * exp(-stepProg * 8.0) * 0.28
                    } else 0.0

                    raw[i] = bass + lead + horn + kick + snare
                }
            }

            MusicPhase.VICTORY_CUE -> {
                // Triumphant brass fanfare cadence ending with warm fade-out
                val chordProgression = intArrayOf(0, 5, 7, 12)
                val noteLen = numSamples / 4
                var leadPhase = 0.0
                var fifthPhase = 0.0
                var bassPhase = 0.0
                for (i in 0 until numSamples) {
                    val nIdx = (i / noteLen).coerceIn(0, 3)
                    val localProg = (i % noteLen).toDouble() / noteLen
                    val fadeIn = (i.toDouble() / (sampleRate * 0.01)).coerceIn(0.0, 1.0)
                    val overallTail = if (i > numSamples * 0.75) {
                        ((numSamples - 1 - i).coerceAtLeast(0).toDouble()) / (numSamples * 0.25)
                    } else 1.0
                    val fNote = semiToFreq(tunedBassRoot * 4.0, chordProgression[nIdx])
                    val fFifth = semiToFreq(tunedBassRoot * 4.0, chordProgression[nIdx] + 7)
                    val fBass = semiToFreq(tunedBassRoot, chordProgression[nIdx])

                    leadPhase += 2.0 * PI * fNote / sampleRate
                    fifthPhase += 2.0 * PI * fFifth / sampleRate
                    bassPhase += 2.0 * PI * fBass / sampleRate

                    val env = fadeIn * sin(PI * localProg.coerceIn(0.0, 1.0)) * (0.6 + 0.4 * (1.0 - localProg)) * overallTail
                    val fanfare = (sin(leadPhase) * 0.55 + sin(fifthPhase) * 0.35 + sin(leadPhase * 2.0) * 0.25 * brassBrightness) * 0.42 * env
                    val lowBass = sin(bassPhase) * 0.32 * env
                    raw[i] = fanfare + lowBass
                }
            }
        }

        // Overlap-add loop tail into loop start for seamless zero-click cyclic loops
        if (phase != MusicPhase.VICTORY_CUE) {
            val crossfadeSamples = loopSamples - numSamples
            for (k in 0 until crossfadeSamples) {
                val fadeIn = k.toDouble() / crossfadeSamples
                val fadeOut = 1.0 - fadeIn
                raw[k] = raw[k] * fadeIn + raw[numSamples + k] * fadeOut
            }
        }

        return ShortArray(numSamples) { i ->
            (tanh(raw[i] * 0.92 * tensionBoost.coerceAtMost(1.08)) * 24000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun normalizeSamples(input: ShortArray): ShortArray {
        var peak = 1
        for (s in input) {
            val a = abs(s.toInt())
            if (a > peak) peak = a
        }
        val maxTarget = 25800.0
        if (peak <= maxTarget) return input
        val scale = maxTarget / peak.toDouble()
        return ShortArray(input.size) { i ->
            (input[i] * scale).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun generateRotorAndEngineAmbience(): ShortArray {
        val durationSec = 2
        val numSamples = sampleRate * durationSec
        val raw = DoubleArray(numSamples)
        for (i in 0 until numSamples) {
            val t = i.toDouble() / sampleRate
            // Helicopter rotor blade chop (~13 Hz exact integer cycle over 2s) + turbine hum
            val rotorLfo = 0.5 + 0.5 * sin(2.0 * PI * 13.0 * t)
            val rotorThump = sin(2.0 * PI * 52.0 * t) * rotorLfo * 0.52
            val turbine = sin(2.0 * PI * 118.0 * t) * 0.16 + sin(2.0 * PI * 236.0 * t) * 0.08
            val airRush = (Math.random() * 2.0 - 1.0) * 0.10 * (0.4 + 0.6 * rotorLfo)
            raw[i] = rotorThump + turbine + airRush
        }
        // Smooth 30ms seam blend across boundary
        val seam = (sampleRate * 0.03f).toInt()
        for (k in 0 until seam) {
            val w = k.toDouble() / seam
            val endVal = raw[numSamples - seam + k]
            raw[k] = raw[k] * w + endVal * (1.0 - w)
        }
        return ShortArray(numSamples) { i ->
            (raw[i] * 10500.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun generateMachineGun(): ShortArray {
        val numSamples = (sampleRate * 60) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val freq = 140.0 - (t * 400.0)
            val noise = (Math.random() * 2.0 - 1.0) * 0.4
            val tone = if (sin(2.0 * PI * freq * t) > 0) 0.6 else -0.6
            val envelope = 1.0 - (i.toDouble() / numSamples)
            ((tone + noise) * envelope * 21000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun generateRocketLaunch(): ShortArray {
        val numSamples = (sampleRate * 180) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val noise = (Math.random() * 2.0 - 1.0) * 0.65
            val whoosh = sin(2.0 * PI * (220.0 + t * 600.0) * t) * 0.4
            val envelope = sin(PI * (i.toDouble() / numSamples))
            ((noise + whoosh) * envelope * 23500.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun generateMissileLaunch(): ShortArray {
        val numSamples = (sampleRate * 260) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val noise = (Math.random() * 2.0 - 1.0) * 0.72
            val sub = sin(2.0 * PI * 90.0 * t) * 0.55
            val envelope = (1.0 - (i.toDouble() / numSamples)) * (if (i < 400) (i.toDouble() / 400) else 1.0)
            ((noise + sub) * envelope * 24000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun generateExplosion(): ShortArray {
        val numSamples = (sampleRate * 320) / 1000
        return ShortArray(numSamples) { i ->
            val noise = (Math.random() * 2.0 - 1.0)
            val decay = exp(-i.toDouble() / (sampleRate * 0.08))
            (noise * decay * 25500.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun generateTargetLockBeep(): ShortArray {
        val numSamples = (sampleRate * 80) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val env = sin(PI * (i.toDouble() / numSamples))
            val tone = sin(2.0 * PI * 1800.0 * t)
            (tone * env * 19000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun generateBossWarning(): ShortArray {
        val numSamples = (sampleRate * 600) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val freq = if ((t * 4).toInt() % 2 == 0) 440.0 else 660.0
            val tone = sin(2.0 * PI * freq * t)
            val envelope = (1.0 - (i.toDouble() / numSamples)).coerceIn(0.0, 1.0)
            (tone * envelope * 24000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun generateDragonRoar(): ShortArray {
        val numSamples = (sampleRate * 500) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val freq = 110.0 - (t * 60.0)
            val noise = (Math.random() * 2.0 - 1.0) * 0.65
            val tone = sin(2.0 * PI * freq * t) * 0.55
            val envelope = sin(PI * (i.toDouble() / numSamples))
            ((tone + noise) * envelope * 24000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun generatePlasmaCharge(): ShortArray {
        val numSamples = (sampleRate * 280) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val freq = 300.0 + (t * 1200.0)
            val tone = sin(2.0 * PI * freq * t)
            val envelope = (i.toDouble() / numSamples).coerceIn(0.0, 1.0) * (1.0 - (i.toDouble() / numSamples) * 0.25)
            (tone * envelope * 22500.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun generateHeavyCannon(): ShortArray {
        val numSamples = (sampleRate * 400) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val bass = sin(2.0 * PI * 65.0 * t) * 0.68
            val noise = (Math.random() * 2.0 - 1.0) * 0.45
            val decay = exp(-i.toDouble() / (sampleRate * 0.09))
            ((bass + noise) * decay * 25000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun generateRadioStatic(): ShortArray {
        val numSamples = (sampleRate * 110) / 1000
        return ShortArray(numSamples) { i ->
            val env = sin(PI * (i.toDouble() / numSamples))
            val hiss = (Math.random() * 2.0 - 1.0) * 0.45
            val squelchTone = sin(2.0 * PI * 1350.0 * (i.toDouble() / sampleRate)) * 0.15
            ((hiss + squelchTone) * env * 17500.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun generateMilitaryAlertBeep(): ShortArray {
        val numSamples = (sampleRate * 160) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val freq = if (i < numSamples / 2) 1046.5 else 1318.5
            val env = sin(PI * ((i % (numSamples / 2)).toDouble() / (numSamples / 2)))
            (sin(2.0 * PI * freq * t) * env * 19500.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun generateMissionCompleteFanfare(): ShortArray {
        val numSamples = (sampleRate * 480) / 1000
        val notes = doubleArrayOf(523.25, 659.25, 783.99, 1046.5)
        val noteLen = numSamples / 4
        return ShortArray(numSamples) { i ->
            val nIdx = (i / noteLen).coerceIn(0, 3)
            val localProg = (i % noteLen).toDouble() / noteLen
            val env = (1.0 - localProg * 0.45) * sin(PI * localProg.coerceIn(0.05, 0.95))
            val t = i.toDouble() / sampleRate
            (sin(2.0 * PI * notes[nIdx] * t) * env * 21500.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun generateEnemyRotor(): ShortArray {
        val numSamples = (sampleRate * 320) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val env = sin(PI * (i.toDouble() / numSamples))
            val bladePulse = 0.5 + 0.5 * sin(2.0 * PI * 19.0 * t)
            val thump = sin(2.0 * PI * 68.0 * t) * bladePulse * 0.65
            val air = (Math.random() * 2.0 - 1.0) * 0.22 * bladePulse
            ((thump + air) * env * 19500.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun generateJetFlyby(): ShortArray {
        val numSamples = (sampleRate * 420) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val progress = i.toDouble() / numSamples
            // Doppler pitch sweep downward as jet passes overhead
            val jetFreq = 640.0 * exp(-progress * 1.15) + 140.0
            val turbine = sin(2.0 * PI * jetFreq * t) * 0.42 + sin(2.0 * PI * jetFreq * 1.5 * t) * 0.20
            val afterburner = (Math.random() * 2.0 - 1.0) * 0.62
            val dopplerEnv = sin(PI * progress).pow(1.1)
            ((turbine + afterburner) * dopplerEnv * 23500.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun generateLaserFire(): ShortArray {
        val numSamples = (sampleRate * 300) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val progress = i.toDouble() / numSamples
            val sweepFreq = 1650.0 - progress * 920.0
            val beam = sin(2.0 * PI * sweepFreq * t) * 0.55 + sin(2.0 * PI * sweepFreq * 2.0 * t) * 0.30
            val crackle = (Math.random() * 2.0 - 1.0) * 0.18
            val env = (1.0 - progress * 0.55) * sin(PI * progress.coerceIn(0.02, 0.98))
            ((beam + crackle) * env * 22500.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun generateFireAttack(): ShortArray {
        val numSamples = (sampleRate * 340) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val progress = i.toDouble() / numSamples
            val flameRoar = (Math.random() * 2.0 - 1.0) * 0.72
            val lowWoosh = sin(2.0 * PI * (125.0 + 95.0 * sin(2.0 * PI * 6.0 * t)) * t) * 0.42
            val env = sin(PI * progress).pow(0.85)
            ((flameRoar + lowWoosh) * env * 23000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun generateBombDrop(): ShortArray {
        val numSamples = (sampleRate * 280) / 1000
        return ShortArray(numSamples) { i ->
            val t = i.toDouble() / sampleRate
            val progress = i.toDouble() / numSamples
            val whistleFreq = 860.0 - progress * 540.0
            val whistle = sin(2.0 * PI * whistleFreq * t) * 0.58
            val wind = (Math.random() * 2.0 - 1.0) * 0.25
            val env = sin(PI * progress.coerceIn(0.04, 0.96))
            ((whistle + wind) * env * 20500.0).toInt().coerceIn(-32767, 32767).toShort()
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
        private const val SFX_ENEMY_ROTOR = 12
        private const val SFX_JET_FLYBY = 13
        private const val SFX_LASER = 14
        private const val SFX_FIRE_ATTACK = 15
        private const val SFX_BOMB_DROP = 16
        private const val SFX_COUNT = 17

        private const val MAX_RADIO_QUEUE = 4
        private const val RADIO_UTTERANCE_MIN_DURATION_MS = 1_450L

        const val DUCKED_MUSIC_FACTOR = 0.36f
        const val BASE_MUSIC_GAIN = 0.30f
        const val BASE_AMBIENCE_GAIN = 0.22f
        const val MAX_MIX_GAIN = 0.88f

        // Shared daemon executor ensures native MediaPlayer/SoundPool/TTS release never stalls the UI thread
        private val cleanupExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "HeliwarAudioCleanup").apply { isDaemon = true }
        }
    }
}
