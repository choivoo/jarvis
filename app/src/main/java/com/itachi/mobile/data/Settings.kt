package com.itachi.mobile.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.LocalDate

private val Context.store: DataStore<Preferences> by preferencesDataStore("settings")

enum class CoreStyle(val label: String) { OWNER("삼구옥 테마"), ORIGINAL("오리지널 조리개") }
enum class ThemeMode(val label: String) { SYSTEM("시스템"), DARK("어둡게"), LIGHT("밝게") }

data class Settings(
    val onboarded: Boolean = false,
    val coreStyle: CoreStyle = CoreStyle.OWNER,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val reducedMotion: Boolean = false,
    val soundEffects: Boolean = true,
    val speak: Boolean = true,
    val speechVolume: Float = 1f,
    val quiet: Boolean = false,
    val privacy: Boolean = false,
    val emergencyStop: Boolean = false,
    val onDeviceSpeech: Boolean = true,
    val continuous: Boolean = false,
    val excluded: Set<String> = emptySet(),
    val cloudEnabled: Boolean = false,
    val cloudModel: String = "",
    val cloudDailyLimit: Int = 30,
    val dailyBriefing: Boolean = false,
    val briefingHour: Int = 8,
)

class SettingsStore(private val context: Context) {
    object K {
        val onboarded = booleanPreferencesKey("onboarded")
        val coreStyle = stringPreferencesKey("core_style")
        val theme = stringPreferencesKey("theme")
        val reducedMotion = booleanPreferencesKey("reduced_motion")
        val soundEffects = booleanPreferencesKey("sound_effects")
        val speak = booleanPreferencesKey("speak")
        val speechVolume = floatPreferencesKey("speech_volume")
        val quiet = booleanPreferencesKey("quiet")
        val privacy = booleanPreferencesKey("privacy")
        val emergencyStop = booleanPreferencesKey("emergency_stop")
        val onDeviceSpeech = booleanPreferencesKey("on_device_speech")
        val continuous = booleanPreferencesKey("continuous")
        val excluded = stringSetPreferencesKey("excluded")
        val cloudEnabled = booleanPreferencesKey("cloud_enabled")
        val cloudModel = stringPreferencesKey("cloud_model")
        val cloudDailyLimit = intPreferencesKey("cloud_daily_limit")
        val cloudDay = longPreferencesKey("cloud_day")
        val cloudCount = intPreferencesKey("cloud_count")
        val dailyBriefing = booleanPreferencesKey("daily_briefing")
        val briefingHour = intPreferencesKey("briefing_hour")
    }

    val flow: Flow<Settings> = context.store.data.map { p ->
        val d = Settings()
        Settings(
            onboarded = p[K.onboarded] ?: d.onboarded,
            coreStyle = CoreStyle.entries.find { it.name == p[K.coreStyle] } ?: d.coreStyle,
            theme = ThemeMode.entries.find { it.name == p[K.theme] } ?: d.theme,
            reducedMotion = p[K.reducedMotion] ?: d.reducedMotion,
            soundEffects = p[K.soundEffects] ?: d.soundEffects,
            speak = p[K.speak] ?: d.speak,
            speechVolume = p[K.speechVolume] ?: d.speechVolume,
            quiet = p[K.quiet] ?: d.quiet,
            privacy = p[K.privacy] ?: d.privacy,
            emergencyStop = p[K.emergencyStop] ?: d.emergencyStop,
            onDeviceSpeech = p[K.onDeviceSpeech] ?: d.onDeviceSpeech,
            continuous = p[K.continuous] ?: d.continuous,
            excluded = p[K.excluded] ?: d.excluded,
            cloudEnabled = p[K.cloudEnabled] ?: d.cloudEnabled,
            cloudModel = p[K.cloudModel] ?: d.cloudModel,
            cloudDailyLimit = p[K.cloudDailyLimit] ?: d.cloudDailyLimit,
            dailyBriefing = p[K.dailyBriefing] ?: d.dailyBriefing,
            briefingHour = p[K.briefingHour] ?: d.briefingHour,
        )
    }

    suspend fun now(): Settings = flow.first()
    suspend fun <T> set(key: Preferences.Key<T>, value: T) { context.store.edit { it[key] = value } }
    suspend fun reset() { context.store.edit { it.clear() } }

    /** Counts one cloud request against today's limit. Returns false, without counting, when the limit is used up. */
    suspend fun takeCloudRequest(): Boolean {
        var ok = false
        context.store.edit { p ->
            val today = LocalDate.now().toEpochDay()
            val used = if (p[K.cloudDay] == today) p[K.cloudCount] ?: 0 else 0
            ok = used < (p[K.cloudDailyLimit] ?: Settings().cloudDailyLimit)
            if (ok) { p[K.cloudDay] = today; p[K.cloudCount] = used + 1 }
        }
        return ok
    }

    val cloudUsedToday: Flow<Int> = context.store.data.map { p ->
        if (p[K.cloudDay] == LocalDate.now().toEpochDay()) p[K.cloudCount] ?: 0 else 0
    }
}
