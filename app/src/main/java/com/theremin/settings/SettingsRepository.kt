package com.theremin.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json

/** Loads and saves the settings and custom presets. */
interface SettingsRepository {
    suspend fun load(): SavedState
    suspend fun save(state: SavedState)
}

private val Context.store: DataStore<Preferences> by preferencesDataStore(name = "theremin")

private val json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    encodeDefaults = false
}

/** One JSON document in Preferences DataStore. Unreadable data falls back to defaults. */
class DataStoreSettingsRepository(context: Context) : SettingsRepository {
    private val store = context.applicationContext.store
    private val key = stringPreferencesKey("state")

    override suspend fun load(): SavedState =
        store.data.first()[key]?.let { decode(it) } ?: SavedState()

    override suspend fun save(state: SavedState) {
        store.edit { it[key] = encode(state) }
    }

    companion object {
        fun encode(state: SavedState): String = json.encodeToString(SavedState.serializer(), state)
        fun decode(text: String): SavedState? = runCatching { json.decodeFromString(SavedState.serializer(), text) }.getOrNull()
    }
}

class InMemorySettingsRepository(private var state: SavedState = SavedState()) : SettingsRepository {
    override suspend fun load() = state
    override suspend fun save(state: SavedState) { this.state = state }
}
