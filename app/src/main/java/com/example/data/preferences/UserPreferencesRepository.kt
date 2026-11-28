package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.GeminiModelOption
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.openJarvisPrefs: DataStore<Preferences> by preferencesDataStore(name = "openjarvis_prefs")

data class UserPreferences(
    val defaultModel: GeminiModelOption = GeminiModelOption.FLASH_3_8,
    val autoSpeakReplies: Boolean = false
)

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val DEFAULT_MODEL = stringPreferencesKey("default_model")
        val AUTO_SPEAK = booleanPreferencesKey("auto_speak_replies")
    }

    val preferencesFlow: Flow<UserPreferences> = context.openJarvisPrefs.data.map { prefs ->
        UserPreferences(
            defaultModel = GeminiModelOption.fromModelId(
                prefs[Keys.DEFAULT_MODEL] ?: GeminiModelOption.FLASH_3_8.modelId
            ),
            autoSpeakReplies = prefs[Keys.AUTO_SPEAK] ?: false
        )
    }

    suspend fun setDefaultModel(model: GeminiModelOption) {
        context.openJarvisPrefs.edit { prefs ->
            prefs[Keys.DEFAULT_MODEL] = model.modelId
        }
    }

    suspend fun setAutoSpeakReplies(enabled: Boolean) {
        context.openJarvisPrefs.edit { prefs ->
            prefs[Keys.AUTO_SPEAK] = enabled
        }
    }
}
