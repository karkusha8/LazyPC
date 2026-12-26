package com.example.lazypc.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.lazyPcSettingsDataStore by preferencesDataStore(
    name = "lazypc_settings"
)

data class LazyPcSettings(
    val mouseSensitivity: Float = 50f,
    val dragModeDefault: Boolean = false,
    val clipboardSyncEnabled: Boolean = true
)

class LazyPcSettingsStore(context: Context) {
    private val dataStore = context.applicationContext.lazyPcSettingsDataStore

    val settings: Flow<LazyPcSettings> = dataStore.data
        .catch { error ->
            if (error is IOException) {
                emit(emptyPreferences())
            } else {
                throw error
            }
        }
        .map { preferences ->
            val storedSensitivity = preferences[MOUSE_SENSITIVITY]
            val isNewSensitivityScale = preferences[MOUSE_SENSITIVITY_SCALE_V2] ?: false
            val sensitivityLevel = when {
                storedSensitivity == null -> 50f
                isNewSensitivityScale -> storedSensitivity.coerceIn(1f, 100f)
                else -> legacyMultiplierToLevel(storedSensitivity.coerceIn(0.5f, 2.0f))
            }

            LazyPcSettings(
                mouseSensitivity = sensitivityLevel,
                dragModeDefault = preferences[DRAG_MODE_DEFAULT] ?: false,
                clipboardSyncEnabled = preferences[CLIPBOARD_SYNC_ENABLED] ?: true
            )
        }

    suspend fun setMouseSensitivity(value: Float) {
        dataStore.edit { preferences ->
            preferences[MOUSE_SENSITIVITY] = value.coerceIn(1f, 100f)
            preferences[MOUSE_SENSITIVITY_SCALE_V2] = true
        }
    }

    private fun legacyMultiplierToLevel(multiplier: Float): Float {
        return (if (multiplier <= 1f) {
            1f + ((multiplier - 0.5f) / 0.5f) * 49f
        } else {
            50f + (multiplier - 1f) * 50f
        }).coerceIn(1f, 100f)
    }

    suspend fun setDragModeDefault(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[DRAG_MODE_DEFAULT] = enabled
        }
    }

    suspend fun setClipboardSyncEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[CLIPBOARD_SYNC_ENABLED] = enabled
        }
    }

    private companion object {
        val MOUSE_SENSITIVITY = floatPreferencesKey("mouse_sensitivity")
        val MOUSE_SENSITIVITY_SCALE_V2 = booleanPreferencesKey("mouse_sensitivity_scale_v2")
        val DRAG_MODE_DEFAULT = booleanPreferencesKey("drag_mode_default")
        val CLIPBOARD_SYNC_ENABLED = booleanPreferencesKey("clipboard_sync_enabled")
    }
}
