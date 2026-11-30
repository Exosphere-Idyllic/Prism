package com.example.prism.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import timber.log.Timber
import java.io.IOException

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "music_repository_prefs")

class ScanPreferences(private val context: Context) {
    private val lastScanKey = longPreferencesKey("last_scan_timestamp")
    private val lastFullReconcileKey = longPreferencesKey("last_full_reconcile_timestamp")

    private val safePrefsFlow: Flow<Preferences> = context.dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                Timber.e(exception, "Error reading scan preferences from DataStore")
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }

    suspend fun getLastScanTimestamp(): Long {
        return try {
            safePrefsFlow.map { it[lastScanKey] ?: 0L }.first()
        } catch (_: Exception) {
            0L
        }
    }

    suspend fun setLastScanTimestamp(timestamp: Long) {
        try {
            context.dataStore.edit { it[lastScanKey] = timestamp }
        } catch (e: Exception) {
            Timber.e(e, "Error saving last scan timestamp to DataStore")
        }
    }

    /**
     * Persists the wall-clock timestamp of the last full MediaStore reconciliation.
     * Read at startup so [MediaStoreScannerImpl] can skip the reconciliation window
     * correctly even after a cold start.
     */
    suspend fun getLastFullReconcileTimestamp(): Long {
        return try {
            safePrefsFlow.map { it[lastFullReconcileKey] ?: 0L }.first()
        } catch (_: Exception) {
            0L
        }
    }

    suspend fun setLastFullReconcileTimestamp(timestamp: Long) {
        try {
            context.dataStore.edit { it[lastFullReconcileKey] = timestamp }
        } catch (e: Exception) {
            Timber.e(e, "Error saving last full reconcile timestamp to DataStore")
        }
    }
}
