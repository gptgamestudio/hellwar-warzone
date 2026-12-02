package com.example.game.network

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.IOException

private val Context.tacticalSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = TacticalSettingsManager.PREFS_NAME,
    produceMigrations = { context ->
        listOf(SharedPreferencesMigration(context, TacticalSettingsManager.PREFS_NAME))
    }
)

data class TacticalSettings(
    val soundAndMusicEnabled: Boolean = true,
    val sfxEnabled: Boolean = true,
    val musicEnabled: Boolean = true,
    val radioEnabled: Boolean = true,
    val sfxVolume: Float = 1.0f,
    val musicVolume: Float = 1.0f,
    val radioVolume: Float = 1.0f,
    val hapticsEnabled: Boolean = true,
    val screenShakeEnabled: Boolean = true,
    val autoFireByDefault: Boolean = false
) {
    val isSfxActive: Boolean get() = soundAndMusicEnabled && sfxEnabled
    val isMusicActive: Boolean get() = soundAndMusicEnabled && musicEnabled
    val isRadioActive: Boolean get() = soundAndMusicEnabled && radioEnabled
}

/**
 * Device-local persistence backed by Jetpack Preferences DataStore for global game sound/music/radio
 * toggles, independent channel volumes, haptics, camera recoil, and weapons preferences.
 */
class TacticalSettingsManager private constructor(
    private val dataStore: DataStore<Preferences>?,
    private val prefs: SharedPreferences?,
    private val scope: CoroutineScope
) {
    constructor(prefs: SharedPreferences? = null) : this(
        dataStore = null,
        prefs = prefs,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    )

    constructor(
        dataStore: DataStore<Preferences>,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    ) : this(
        dataStore = dataStore,
        prefs = null,
        scope = scope
    )

    private val stateLock = Any()
    private val _settings = MutableStateFlow(readFromPrefs())
    val settings: StateFlow<TacticalSettings> = _settings.asStateFlow()

    private var lastWriteJob: Job? = null
    private var pendingWriteOps: Int = 0
    private var writeSequence: Long = 0L

    init {
        if (dataStore != null) {
            scope.launch {
                dataStore.data
                    .catch { exception ->
                        if (exception is IOException) {
                            emit(emptyPreferences())
                        } else {
                            throw exception
                        }
                    }
                    .collect { preferences ->
                        val shouldVerifyLatest = synchronized(stateLock) {
                            if (pendingWriteOps == 0 && writeSequence == 0L) {
                                _settings.value = mapPreferences(preferences)
                                false
                            } else {
                                pendingWriteOps == 0
                            }
                        }
                        if (shouldVerifyLatest) {
                            val seqBefore = synchronized(stateLock) { writeSequence }
                            val latestPrefs = try {
                                dataStore.data.first()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Throwable) {
                                null
                            }
                            if (latestPrefs != null) {
                                val mapped = mapPreferences(latestPrefs)
                                synchronized(stateLock) {
                                    if (pendingWriteOps == 0 && writeSequence == seqBefore) {
                                        _settings.value = mapped
                                    }
                                }
                            }
                        }
                    }
            }
        }
    }

    private fun readFromPrefs(): TacticalSettings {
        if (prefs == null) return TacticalSettings()
        val sfx = prefs.getBoolean(KEY_SFX_ENABLED, true)
        val music = prefs.getBoolean(KEY_MUSIC_ENABLED, true)
        val radio = prefs.getBoolean(KEY_RADIO_ENABLED, true)
        val master = prefs.getBoolean(KEY_SOUND_AND_MUSIC_ENABLED, sfx || music || radio)
        return TacticalSettings(
            soundAndMusicEnabled = master,
            sfxEnabled = sfx,
            musicEnabled = music,
            radioEnabled = radio,
            sfxVolume = prefs.getFloat(KEY_SFX_VOLUME, 1.0f).coerceIn(0f, 1f),
            musicVolume = prefs.getFloat(KEY_MUSIC_VOLUME, 1.0f).coerceIn(0f, 1f),
            radioVolume = prefs.getFloat(KEY_RADIO_VOLUME, 1.0f).coerceIn(0f, 1f),
            hapticsEnabled = prefs.getBoolean(KEY_HAPTICS_ENABLED, true),
            screenShakeEnabled = prefs.getBoolean(KEY_SCREEN_SHAKE, true),
            autoFireByDefault = prefs.getBoolean(KEY_AUTO_FIRE_DEFAULT, false)
        )
    }

    private fun mapPreferences(preferences: Preferences): TacticalSettings {
        val sfx = preferences[DS_KEY_SFX_ENABLED] ?: true
        val music = preferences[DS_KEY_MUSIC_ENABLED] ?: true
        val radio = preferences[DS_KEY_RADIO_ENABLED] ?: true
        val master = preferences[DS_KEY_SOUND_AND_MUSIC_ENABLED] ?: (sfx || music || radio)
        return TacticalSettings(
            soundAndMusicEnabled = master,
            sfxEnabled = sfx,
            musicEnabled = music,
            radioEnabled = radio,
            sfxVolume = (preferences[DS_KEY_SFX_VOLUME] ?: 1.0f).coerceIn(0f, 1f),
            musicVolume = (preferences[DS_KEY_MUSIC_VOLUME] ?: 1.0f).coerceIn(0f, 1f),
            radioVolume = (preferences[DS_KEY_RADIO_VOLUME] ?: 1.0f).coerceIn(0f, 1f),
            hapticsEnabled = preferences[DS_KEY_HAPTICS_ENABLED] ?: true,
            screenShakeEnabled = preferences[DS_KEY_SCREEN_SHAKE] ?: true,
            autoFireByDefault = preferences[DS_KEY_AUTO_FIRE_DEFAULT] ?: false
        )
    }

    private fun updateSetting(
        transform: (TacticalSettings) -> TacticalSettings,
        writePrefs: SharedPreferences.Editor.() -> Unit,
        writeDataStore: (MutablePreferences) -> Unit
    ) {
        synchronized(stateLock) {
            _settings.value = transform(_settings.value)
            if (dataStore != null) {
                writeSequence += 1L
                pendingWriteOps += 1
                val previousJob = lastWriteJob
                lastWriteJob = scope.launch {
                    var committed: Preferences? = null
                    try {
                        previousJob?.join()
                        committed = dataStore.edit { prefs ->
                            writeDataStore(prefs)
                        }
                    } finally {
                        synchronized(stateLock) {
                            pendingWriteOps = (pendingWriteOps - 1).coerceAtLeast(0)
                            if (pendingWriteOps == 0 && committed != null) {
                                _settings.value = mapPreferences(committed)
                            }
                        }
                    }
                }
            } else {
                prefs?.edit {
                    writePrefs(this)
                }
            }
        }
    }

    /**
     * Master global toggle that enables or disables sound effects, music, and radio together.
     */
    fun setSoundAndMusicEnabled(enabled: Boolean) {
        updateSetting(
            transform = {
                it.copy(
                    soundAndMusicEnabled = enabled,
                    sfxEnabled = enabled,
                    musicEnabled = enabled,
                    radioEnabled = enabled
                )
            },
            writePrefs = {
                putBoolean(KEY_SOUND_AND_MUSIC_ENABLED, enabled)
                putBoolean(KEY_SFX_ENABLED, enabled)
                putBoolean(KEY_MUSIC_ENABLED, enabled)
                putBoolean(KEY_RADIO_ENABLED, enabled)
            },
            writeDataStore = { prefs ->
                prefs[DS_KEY_SOUND_AND_MUSIC_ENABLED] = enabled
                prefs[DS_KEY_SFX_ENABLED] = enabled
                prefs[DS_KEY_MUSIC_ENABLED] = enabled
                prefs[DS_KEY_RADIO_ENABLED] = enabled
            }
        )
    }

    fun setSfxEnabled(enabled: Boolean) {
        updateSetting(
            transform = { it.copy(sfxEnabled = enabled) },
            writePrefs = { putBoolean(KEY_SFX_ENABLED, enabled) },
            writeDataStore = { prefs -> prefs[DS_KEY_SFX_ENABLED] = enabled }
        )
    }

    fun setMusicEnabled(enabled: Boolean) {
        updateSetting(
            transform = { it.copy(musicEnabled = enabled) },
            writePrefs = { putBoolean(KEY_MUSIC_ENABLED, enabled) },
            writeDataStore = { prefs -> prefs[DS_KEY_MUSIC_ENABLED] = enabled }
        )
    }

    fun setRadioEnabled(enabled: Boolean) {
        updateSetting(
            transform = { it.copy(radioEnabled = enabled) },
            writePrefs = { putBoolean(KEY_RADIO_ENABLED, enabled) },
            writeDataStore = { prefs -> prefs[DS_KEY_RADIO_ENABLED] = enabled }
        )
    }

    fun setSfxVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        updateSetting(
            transform = { it.copy(sfxVolume = clamped) },
            writePrefs = { putFloat(KEY_SFX_VOLUME, clamped) },
            writeDataStore = { prefs -> prefs[DS_KEY_SFX_VOLUME] = clamped }
        )
    }

    fun setMusicVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        updateSetting(
            transform = { it.copy(musicVolume = clamped) },
            writePrefs = { putFloat(KEY_MUSIC_VOLUME, clamped) },
            writeDataStore = { prefs -> prefs[DS_KEY_MUSIC_VOLUME] = clamped }
        )
    }

    fun setRadioVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        updateSetting(
            transform = { it.copy(radioVolume = clamped) },
            writePrefs = { putFloat(KEY_RADIO_VOLUME, clamped) },
            writeDataStore = { prefs -> prefs[DS_KEY_RADIO_VOLUME] = clamped }
        )
    }

    fun setHapticsEnabled(enabled: Boolean) {
        updateSetting(
            transform = { it.copy(hapticsEnabled = enabled) },
            writePrefs = { putBoolean(KEY_HAPTICS_ENABLED, enabled) },
            writeDataStore = { prefs -> prefs[DS_KEY_HAPTICS_ENABLED] = enabled }
        )
    }

    fun setScreenShakeEnabled(enabled: Boolean) {
        updateSetting(
            transform = { it.copy(screenShakeEnabled = enabled) },
            writePrefs = { putBoolean(KEY_SCREEN_SHAKE, enabled) },
            writeDataStore = { prefs -> prefs[DS_KEY_SCREEN_SHAKE] = enabled }
        )
    }

    fun setAutoFireByDefault(enabled: Boolean) {
        updateSetting(
            transform = { it.copy(autoFireByDefault = enabled) },
            writePrefs = { putBoolean(KEY_AUTO_FIRE_DEFAULT, enabled) },
            writeDataStore = { prefs -> prefs[DS_KEY_AUTO_FIRE_DEFAULT] = enabled }
        )
    }

    suspend fun awaitPendingWrites(): TacticalSettings {
        val ds = dataStore
        while (true) {
            val jobToWait = synchronized(stateLock) { lastWriteJob }
            if (jobToWait != null && !jobToWait.isCompleted) {
                jobToWait.join()
                continue
            }
            if (ds == null) {
                return synchronized(stateLock) { _settings.value }
            }
            val seqBefore = synchronized(stateLock) { writeSequence }
            val current = mapPreferences(
                ds.data
                    .catch { exception ->
                        if (exception is IOException) {
                            emit(emptyPreferences())
                        } else {
                            throw exception
                        }
                    }
                    .first()
            )
            var shouldRetry = false
            val settled = synchronized(stateLock) {
                if (pendingWriteOps > 0 || writeSequence != seqBefore) {
                    shouldRetry = true
                    _settings.value
                } else {
                    _settings.value = current
                    current
                }
            }
            if (!shouldRetry) {
                return settled
            }
        }
    }

    companion object {
        const val PREFS_NAME = "hellwar_tactical_settings"
        private const val KEY_SOUND_AND_MUSIC_ENABLED = "sound_and_music_enabled"
        private const val KEY_SFX_ENABLED = "sfx_enabled"
        private const val KEY_MUSIC_ENABLED = "music_enabled"
        private const val KEY_RADIO_ENABLED = "radio_enabled"
        private const val KEY_SFX_VOLUME = "sfx_volume"
        private const val KEY_MUSIC_VOLUME = "music_volume"
        private const val KEY_RADIO_VOLUME = "radio_volume"
        private const val KEY_HAPTICS_ENABLED = "haptics_enabled"
        private const val KEY_SCREEN_SHAKE = "screen_shake_enabled"
        private const val KEY_AUTO_FIRE_DEFAULT = "auto_fire_by_default"

        private val DS_KEY_SOUND_AND_MUSIC_ENABLED = booleanPreferencesKey(KEY_SOUND_AND_MUSIC_ENABLED)
        private val DS_KEY_SFX_ENABLED = booleanPreferencesKey(KEY_SFX_ENABLED)
        private val DS_KEY_MUSIC_ENABLED = booleanPreferencesKey(KEY_MUSIC_ENABLED)
        private val DS_KEY_RADIO_ENABLED = booleanPreferencesKey(KEY_RADIO_ENABLED)
        private val DS_KEY_SFX_VOLUME = floatPreferencesKey(KEY_SFX_VOLUME)
        private val DS_KEY_MUSIC_VOLUME = floatPreferencesKey(KEY_MUSIC_VOLUME)
        private val DS_KEY_RADIO_VOLUME = floatPreferencesKey(KEY_RADIO_VOLUME)
        private val DS_KEY_HAPTICS_ENABLED = booleanPreferencesKey(KEY_HAPTICS_ENABLED)
        private val DS_KEY_SCREEN_SHAKE = booleanPreferencesKey(KEY_SCREEN_SHAKE)
        private val DS_KEY_AUTO_FIRE_DEFAULT = booleanPreferencesKey(KEY_AUTO_FIRE_DEFAULT)

        @Volatile
        private var instance: TacticalSettingsManager? = null

        fun getInstance(context: Context): TacticalSettingsManager {
            return instance ?: synchronized(this) {
                instance ?: TacticalSettingsManager(
                    dataStore = context.applicationContext.tacticalSettingsDataStore
                ).also { instance = it }
            }
        }

        internal fun resetForTest() {
            instance = null
        }
    }
}
