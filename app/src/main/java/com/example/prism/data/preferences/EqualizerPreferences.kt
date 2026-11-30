package com.example.prism.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.prism.domain.model.equalizer.EqualizerConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import java.io.IOException

private val Context.equalizerDataStore: DataStore<Preferences> by preferencesDataStore(name = "equalizer_preferences")

@Serializable
private data class VersionedEqualizerConfig(
    val schemaVersion: Int = EqualizerPreferences.CURRENT_SCHEMA_VERSION,
    val config: EqualizerConfig = EqualizerConfig(),
)

class EqualizerPreferences(
    private val context: Context,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    },
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }

    private val configKey = stringPreferencesKey("equalizer_config_json")

    val equalizerConfigFlow: Flow<EqualizerConfig> = context.equalizerDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                Timber.e(exception, "Error reading equalizer preferences DataStore")
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            val jsonStr = prefs[configKey]
            if (jsonStr != null) {
                decodeConfig(jsonStr)
            } else {
                EqualizerConfig()
            }
        }

    internal fun encodeConfig(config: EqualizerConfig): String =
        json.encodeToString(
            VersionedEqualizerConfig.serializer(),
            VersionedEqualizerConfig(schemaVersion = CURRENT_SCHEMA_VERSION, config = config),
        )

    internal fun decodeConfig(jsonStr: String): EqualizerConfig {
        return try {
            val obj = json.parseToJsonElement(jsonStr).jsonObject
            val version = obj["schemaVersion"]?.jsonPrimitive?.intOrNull
            when (version) {
                null -> json.decodeFromString(EqualizerConfig.serializer(), jsonStr)
                1 -> {
                    val configEl = obj["config"] ?: return EqualizerConfig()
                    json.decodeFromJsonElement(EqualizerConfig.serializer(), configEl)
                }
                else -> {
                    Timber.w("Unknown EqualizerPreferences schemaVersion=%s, falling back to default", version)
                    EqualizerConfig()
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to decode EqualizerConfig from DataStore, falling back to default")
            EqualizerConfig()
        }
    }

    suspend fun saveEqualizerConfig(config: EqualizerConfig) {
        try {
            val jsonStr = encodeConfig(config)
            context.equalizerDataStore.edit { prefs ->
                prefs[configKey] = jsonStr
            }
        } catch (e: Exception) {
            Timber.e(e, "Error saving equalizer configuration to DataStore")
        }
    }
}
