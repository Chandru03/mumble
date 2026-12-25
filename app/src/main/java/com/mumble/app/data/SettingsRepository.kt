package com.mumble.app.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mumble.app.audio.MicChoice
import com.mumble.app.llm.BackendPreference
import com.mumble.app.llm.GemmaModel
import com.mumble.app.model.Language
import com.mumble.app.model.OutputStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

enum class ThemePreference(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }

data class AppSettings(
    val model: GemmaModel = GemmaModel.E2B,
    val backend: BackendPreference = BackendPreference.AUTO,
    val language: Language = Language.AUTO,
    val mic: MicChoice = MicChoice.AUTO,
    val style: OutputStyle = OutputStyle.CLEAN,
    val typingWpm: Int = 40,
    val autoCopy: Boolean = true,
    val haptics: Boolean = true,
    val autoPaste: Boolean = false,
    val theme: ThemePreference = ThemePreference.DARK,
    val cloudEnabled: Boolean = false,
    val cloudModel: String = DEFAULT_CLOUD_MODEL,
    val hasApiKey: Boolean = false,
) {
    companion object {
        const val DEFAULT_CLOUD_MODEL = "gemini-flash-latest"
    }
}

private val Context.dataStore by preferencesDataStore("settings")

class SettingsRepository(private val context: Context, scope: CoroutineScope) {
    private val secrets = SecretBox("mumble_api_key")

    private val stored: Flow<AppSettings> = context.dataStore.data.map { it.toSettings() }

    /** For UI. Starts with defaults until the file is read; use [current] when correctness matters. */
    val state: StateFlow<AppSettings> = stored.stateIn(scope, SharingStarted.Eagerly, AppSettings())

    suspend fun current(): AppSettings = stored.first()

    suspend fun setModel(value: GemmaModel) = put(MODEL, value.name)
    suspend fun setBackend(value: BackendPreference) = put(BACKEND, value.name)
    suspend fun setLanguage(value: Language) = put(LANGUAGE, value.name)
    suspend fun setMic(value: MicChoice) = put(MIC, value.name)
    suspend fun setStyle(value: OutputStyle) = put(STYLE, value.name)
    suspend fun setTypingWpm(value: Int) = put(TYPING_WPM, value.coerceIn(10, 200))
    suspend fun setAutoCopy(value: Boolean) = put(AUTO_COPY, value)
    suspend fun setHaptics(value: Boolean) = put(HAPTICS, value)
    suspend fun setAutoPaste(value: Boolean) = put(AUTO_PASTE, value)
    suspend fun setTheme(value: ThemePreference) = put(THEME, value.name)
    suspend fun setCloudEnabled(value: Boolean) = put(CLOUD, value)
    suspend fun setCloudModel(value: String) =
        put(CLOUD_MODEL, value.trim().ifEmpty { AppSettings.DEFAULT_CLOUD_MODEL })

    /** Stores the key encrypted by the Android Keystore. Pass null to forget it. */
    suspend fun setApiKey(value: String?) {
        context.dataStore.edit { prefs ->
            if (value.isNullOrBlank()) {
                prefs.remove(API_KEY)
                prefs[CLOUD] = false
            } else {
                prefs[API_KEY] = secrets.encrypt(value.trim())
            }
        }
    }

    suspend fun apiKey(): String? = context.dataStore.data.first()[API_KEY]?.let(secrets::decrypt)

    private suspend fun <T> put(key: Preferences.Key<T>, value: T) {
        context.dataStore.edit { it[key] = value }
    }

    private fun Preferences.toSettings() = AppSettings(
        model = enumOr(MODEL, GemmaModel.E2B),
        backend = enumOr(BACKEND, BackendPreference.AUTO),
        language = enumOr(LANGUAGE, Language.AUTO),
        mic = enumOr(MIC, MicChoice.AUTO),
        style = enumOr(STYLE, OutputStyle.CLEAN),
        typingWpm = this[TYPING_WPM] ?: 40,
        autoCopy = this[AUTO_COPY] ?: true,
        haptics = this[HAPTICS] ?: true,
        autoPaste = this[AUTO_PASTE] ?: false,
        theme = enumOr(THEME, ThemePreference.DARK),
        cloudEnabled = this[CLOUD] ?: false,
        cloudModel = this[CLOUD_MODEL] ?: AppSettings.DEFAULT_CLOUD_MODEL,
        hasApiKey = this[API_KEY] != null,
    )

    private inline fun <reified T : Enum<T>> Preferences.enumOr(key: Preferences.Key<String>, default: T): T =
        this[key]?.let { name -> enumValues<T>().firstOrNull { it.name == name } } ?: default

    private companion object {
        val MODEL = stringPreferencesKey("model")
        val BACKEND = stringPreferencesKey("backend")
        val LANGUAGE = stringPreferencesKey("language")
        val MIC = stringPreferencesKey("mic")
        val STYLE = stringPreferencesKey("style")
        val TYPING_WPM = intPreferencesKey("typing_wpm")
        val AUTO_COPY = booleanPreferencesKey("auto_copy")
        val HAPTICS = booleanPreferencesKey("haptics")
        val AUTO_PASTE = booleanPreferencesKey("auto_paste")
        val THEME = stringPreferencesKey("theme")
        val CLOUD = booleanPreferencesKey("cloud")
        val CLOUD_MODEL = stringPreferencesKey("cloud_model")
        val API_KEY = stringPreferencesKey("api_key")
    }
}
