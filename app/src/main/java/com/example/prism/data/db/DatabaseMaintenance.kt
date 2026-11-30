package com.example.prism.data.db

import android.os.Build
import androidx.sqlite.db.SupportSQLiteDatabase
import timber.log.Timber

/**
 * Lightweight helper that runs periodic SQLite housekeeping tasks without blocking the
 * caller — all methods must be called from a background coroutine (typically [Dispatchers.IO]).
 *
 * ### WAL checkpoint
 * Room's WAL mode accumulates writes in a `-wal` sidecar file.  A PASSIVE checkpoint
 * lets readers finish naturally before moving frames to the main DB file.  Triggered
 * after every full scan and after large batch writes.
 *
 * ### PRAGMA optimize
 * Updates the internal statistics SQLite uses for the query planner (similar to ANALYZE
 * but incremental).  Only available on SQLite ≥ 3.18 (Android API 27+); silently skipped
 * on older devices via [runCatching].
 */
class DatabaseMaintenance(private val database: AppDatabase) {

    /**
     * Issues a PASSIVE WAL checkpoint, allowing pending frames to be written to the
     * main database file without blocking active readers.
     *
     * Call this after a full media-store scan or any large batch write, ideally from
     * [onWriteCompleted].
     */
    suspend fun checkpoint() {
        try {
            database.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(PASSIVE);").use { cursor ->
                if (cursor.moveToFirst() && cursor.columnCount >= 3) {
                    val busy = cursor.getInt(0)
                    val log = cursor.getInt(1)
                    val checkpointed = cursor.getInt(2)
                    Timber.d("WAL checkpoint: busy=%d log=%d checkpointed=%d", busy, log, checkpointed)
                }
            }
        } catch (e: Exception) {
            Timber.w(e, "WAL checkpoint failed (non-fatal)")
        }
    }

    /**
     * Runs `PRAGMA optimize` to update SQLite's query-planner statistics incrementally.
     *
     * Requires SQLite ≥ 3.18 (Android API 27+).  Wrapped in [runCatching] so it is a
     * silent no-op on API 24–26 where the pragma is unavailable.
     */
    suspend fun optimize() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) {
            // SQLite < 3.18 on API < 27 — pragma not available, skip silently.
            return
        }
        runCatching {
            database.openHelper.writableDatabase.query("PRAGMA optimize;").use { it.moveToFirst() }
            Timber.d("PRAGMA optimize completed")
        }.onFailure { e ->
            Timber.w(e, "PRAGMA optimize failed (non-fatal)")
        }
    }

    /**
     * Convenience hook to call after each scan or batch write.
     * Runs a checkpoint on every write; additionally runs PRAGMA optimize after full scans.
     *
     * @param isFullScan Whether this was triggered by a full library reconciliation.
     */
    suspend fun onWriteCompleted(isFullScan: Boolean) {
        checkpoint()
        if (isFullScan) optimize()
    }
}
