package com.example.prism.data.media

import android.app.Application
import android.content.ContentUris
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.provider.MediaStore
import androidx.room.withTransaction
import com.example.prism.data.artwork.ArtworkStorage
import com.example.prism.data.db.AppDatabase
import com.example.prism.data.db.DatabaseMaintenance
import com.example.prism.data.entity.Song
import com.example.prism.data.preferences.ScanPreferences
import kotlinx.coroutines.CoroutineScope
import com.example.prism.core.util.DefaultDispatcherProvider
import com.example.prism.core.util.DispatcherProvider
import com.example.prism.core.util.ScanProbe
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds

interface MediaStoreScanner {
    val isLoading: kotlinx.coroutines.flow.StateFlow<Boolean>
    fun startObserving()
    fun stopObserving()
    fun triggerScan()
}

class MediaStoreScannerImpl(
    private val app: Application,
    private val scope: CoroutineScope,
    private val database: AppDatabase,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider(),
    private val scanPreferences: ScanPreferences = ScanPreferences(app),
    private val artworkStorage: ArtworkStorage = ArtworkStorage(dispatchers),
    private val databaseMaintenance: DatabaseMaintenance = DatabaseMaintenance(database),
    /** Called after a scan with the touched song and album IDs. */
    private val onScanChanged: ((changedSongIds: List<String>, changedAlbumIds: List<Long>, isFullScan: Boolean) -> Unit)? = null,
) : MediaStoreScanner {

    private val songDao = database.songDao()
    private val metadataUpdater = IncrementalMetadataUpdater(database)

    private val _isLoading = MutableStateFlow(value = false)
    override val isLoading = _isLoading.asStateFlow()

    private val contentObserverEvents = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    private var contentObserver: ContentObserver? = null

    /**
     * Conflated channel ensuring thread-safe, sequential scanning without race conditions.
     * If multiple events or scan triggers arrive while doScan() is executing, exactly
     * one follow-up scan is triggered immediately after the active pass finishes.
     */
    private val scanRequests = Channel<Boolean>(Channel.CONFLATED)

    private val hasStarted = AtomicBoolean(false)
    private var lastFullReconcileMs = 0L

    companion object {
        private const val RECONCILE_INTERVAL_MS = 5 * 60 * 1000L
        private const val STREAM_BATCH_SIZE = 500
        private const val SQLITE_CHUNK_SIZE = 500
    }    // Shared MediaStore projection — declared once, reused by all query helpers.
    private val songProjection = arrayOf(
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST,
        MediaStore.Audio.Media.ALBUM,
        MediaStore.Audio.Media.ALBUM_ID,
        MediaStore.Audio.Media.DURATION,
        MediaStore.Audio.Media.DATE_MODIFIED,
        MediaStore.Audio.Media.TRACK,
    )

    init {
        scope.launch(dispatchers.io) {
            // Restore persisted lastFullReconcileMs so the reconciliation window survives
            // process restarts — avoids a redundant full scan on every cold start.
            lastFullReconcileMs = scanPreferences.getLastFullReconcileTimestamp()

            launch {
                @OptIn(kotlinx.coroutines.FlowPreview::class)
                contentObserverEvents
                    .debounce(1000.milliseconds)
                    .collect {
                        scanRequests.trySend(false)
                    }
            }

            while (true) {
                val forceReconcile = scanRequests.receive()
                doScan(forceReconcile)
            }
        }
    }

    private fun hasAudioPermission(): Boolean {
        val permission = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            android.Manifest.permission.READ_MEDIA_AUDIO
        } else {
            android.Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return androidx.core.content.ContextCompat.checkSelfPermission(
            app,
            permission,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    override fun startObserving() {
        if (!hasAudioPermission()) {
            Timber.d("MediaStore scan observing deferred: missing audio storage permission")
            return
        }

        if (contentObserver == null) {
            val observer = object : ContentObserver(null) {
                override fun onChange(selfChange: Boolean, uri: Uri?) {
                    contentObserverEvents.tryEmit(Unit)
                }
            }
            try {
                app.contentResolver.registerContentObserver(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    true,
                    observer,
                )
                contentObserver = observer
            } catch (e: Exception) {
                Timber.e(e, "Failed to register content observer")
            }
        }
        if (hasStarted.compareAndSet(false, true)) {
            // Dispatch the DB check to IO so startObserving() never touches SQLite on the caller thread,
            // and defer initial incremental scan past the cold-start frame window (1200 ms) when
            // songs already exist in Room so MediaStore Binder queries never contend with startup UI.
            scope.launch(dispatchers.io) {
                val hasSongsAlready = database.songDao().getSongCountSync() > 0
                if (hasSongsAlready) {
                    kotlinx.coroutines.delay(1200)
                }
                if (hasStarted.get()) {
                    scanRequests.trySend(!hasSongsAlready)
                }
            }
        }
    }

    override fun triggerScan() {
        if (!hasAudioPermission()) {
            Timber.d("MediaStore triggerScan skipped: missing audio storage permission")
            return
        }
        scanRequests.trySend(true)
    }

    override fun stopObserving() {
        contentObserver?.let {
            app.contentResolver.unregisterContentObserver(it)
            contentObserver = null
        }
        hasStarted.set(false)
    }

    private suspend fun doScan(forceReconcile: Boolean = false) {
        val lastScanTimestamp = scanPreferences.getLastScanTimestamp()
        val roomSongsInfo = songDao.getSongsSyncInfo().associateBy { it.id }
        val isFullScan = roomSongsInfo.isEmpty()
        ScanProbe.onScanStart(isFullScan)
        ScanProbe.onPhase("getSongsSyncInfo")

        // For initial full scans (empty DB), display loading immediately.
        // For incremental scans (cold start with existing library), defer loading state
        // until actual changes are detected to avoid UI recomposition churn during startup.
        if (isFullScan) {
            _isLoading.value = true
        }

        var upsertCount = 0
        var deleteCount = 0

        val shouldReconcile = isFullScan || forceReconcile ||
            (System.currentTimeMillis() - lastFullReconcileMs >= RECONCILE_INTERVAL_MS)

        try {
            if (isFullScan) {
                lastFullReconcileMs = System.currentTimeMillis()
                scanPreferences.setLastFullReconcileTimestamp(lastFullReconcileMs)

                val changedSongIds = mutableListOf<String>()
                val changedAlbumIds = HashSet<Long>()

                // Stream MediaStore cursor in batches of STREAM_BATCH_SIZE (500) so large
                // libraries don't buffer 10k+ Song rows on heap or hold one giant WAL lock.
                withContext(NonCancellable) {
                    streamSongsFromMediaStore(batchSize = STREAM_BATCH_SIZE) { batch ->
                        database.withTransaction {
                            songDao.insertAllIgnore(batch)
                        }
                        upsertCount += batch.size
                        for (song in batch) {
                            changedSongIds.add(song.id)
                            changedAlbumIds.add(song.albumId)
                        }
                    }
                    ScanProbe.onPhase("streamFullScanUpsert")

                    metadataUpdater.updateMetadata(
                        toUpsert = emptyList(),
                        oldSongRefs = emptyList(),
                        deletedSongRefs = emptyList(),
                        isFullScan = true,
                    )
                    ScanProbe.onPhase("metadataSync")
                }

                onScanChanged?.invoke(changedSongIds, changedAlbumIds.toList(), true)

                val activeCoverUris = (songDao.getAllCustomArtworkUris() +
                    database.albumDao().getAllCustomCoverUris()).toSet()
                artworkStorage.deleteOrphanedCovers(app, activeCoverUris)

                scanPreferences.setLastScanTimestamp((System.currentTimeMillis() / 1000L) - 5)
                databaseMaintenance.onWriteCompleted(isFullScan = true)
            } else {
                // Single lightweight MediaStore pass (_ID + DATE_MODIFIED) replaces separate
                // ID-list + DATE_MODIFIED queries during reconciliation (~125 ms saved on cold scans).
                val mediaStoreEntries = if (shouldReconcile) queryMediaStoreEntries() else null
                ScanProbe.onPhase("queryMediaStoreEntries")

                val toUpsert = mutableListOf<Song>()
                val toDelete = mutableListOf<String>()

                if (mediaStoreEntries != null) {
                    lastFullReconcileMs = System.currentTimeMillis()
                    scanPreferences.setLastFullReconcileTimestamp(lastFullReconcileMs)
                    val changedOrAddedIds = mutableSetOf<Long>()

                    // 1. Detect added or modified songs in memory without hitting MediaStore a second time
                    for ((msId, msDateModified) in mediaStoreEntries) {
                        val dbInfo = roomSongsInfo[msId.toString()]
                        if (dbInfo == null || msDateModified > dbInfo.dateModified) {
                            changedOrAddedIds.add(msId)
                        }
                    }

                    if (changedOrAddedIds.isNotEmpty()) {
                        toUpsert.addAll(querySongsFromMediaStore(byIds = changedOrAddedIds))
                    }

                    // 2. Detect deleted songs
                    for (dbId in roomSongsInfo.keys) {
                        val dbIdLong = dbId.toLongOrNull() ?: -1L
                        if (!mediaStoreEntries.containsKey(dbIdLong)) {
                            toDelete.add(dbId)
                        }
                    }
                } else {
                    // Quick incremental scan (reconciliation deferred)
                    if (lastScanTimestamp > 0L) {
                        val modifiedSongs = querySongsFromMediaStore(modifiedAfter = lastScanTimestamp)
                        for (song in modifiedSongs) {
                            val dbInfo = roomSongsInfo[song.id]
                            if ((dbInfo == null) || (song.dateModified > dbInfo.dateModified)) {
                                toUpsert.add(song)
                            }
                        }
                    }
                }

                // Fetch lightweight 3-column SongMetadataRef projections instead of full 12-col Song rows.
                val oldSongRefs = if (toUpsert.isNotEmpty()) {
                    toUpsert.map { it.id }.chunked(SQLITE_CHUNK_SIZE).flatMap { songDao.getSongsMetadataByIds(it) }
                } else {
                    emptyList()
                }
                val deletedSongRefs = if (toDelete.isNotEmpty()) {
                    toDelete.chunked(SQLITE_CHUNK_SIZE).flatMap { songDao.getSongsMetadataByIds(it) }
                } else {
                    emptyList()
                }

                ScanProbe.onPhase("diffAndQueryChanged")

                val hasChanges = toUpsert.isNotEmpty() || toDelete.isNotEmpty()
                if (hasChanges) {
                    _isLoading.value = true
                }

                upsertCount = toUpsert.size
                deleteCount = toDelete.size

                // Skip the Room write transaction completely on 0-change incremental scans
                if (hasChanges) {
                    withContext(NonCancellable) {
                        database.withTransaction {
                            if (toUpsert.isNotEmpty()) {
                                toUpsert.chunked(SQLITE_CHUNK_SIZE).forEach { chunk ->
                                    songDao.upsertPreservingUserFields(chunk, existingSyncInfo = roomSongsInfo)
                                }
                            }
                            ScanProbe.onPhase("upsert")
                            if (toDelete.isNotEmpty()) {
                                toDelete.chunked(SQLITE_CHUNK_SIZE).forEach { chunk ->
                                    songDao.deleteSongsByIds(chunk)
                                }
                            }
                            ScanProbe.onPhase("delete")

                            metadataUpdater.updateMetadata(toUpsert, oldSongRefs, deletedSongRefs, isFullScan = false)
                            ScanProbe.onPhase("metadataSync")
                        }
                    }

                    val changedSongIds = (toUpsert.map { it.id } + toDelete).distinct()
                    val changedAlbumIds = (toUpsert.map { it.albumId } + oldSongRefs.map { it.albumId } + deletedSongRefs.map { it.albumId }).distinct()
                    onScanChanged?.invoke(changedSongIds, changedAlbumIds, false)

                    if (deletedSongRefs.isNotEmpty()) {
                        val activeCoverUris = (songDao.getAllCustomArtworkUris() +
                            database.albumDao().getAllCustomCoverUris()).toSet()
                        artworkStorage.deleteOrphanedCovers(app, activeCoverUris)
                    }

                    scanPreferences.setLastScanTimestamp((System.currentTimeMillis() / 1000L) - 5)
                    databaseMaintenance.onWriteCompleted(isFullScan = false)
                }
            }
            ScanProbe.onPhase("setLastScanTimestamp")
        } catch (e: Exception) {
            Timber.e(e, "Error during scan")
        } finally {
            ScanProbe.onScanEnd(upsertCount, deleteCount)
            _isLoading.value = false
        }
    }

    private fun queryMediaStoreEntries(): Map<Long, Long>? {
        val map = HashMap<Long, Long>(512)
        val uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DATE_MODIFIED,
        )
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        try {
            app.contentResolver.query(uri, projection, selection, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
                while (cursor.moveToNext()) {
                    map[cursor.getLong(idCol)] = cursor.getLong(dateCol)
                }
            } ?: return null
        } catch (e: Exception) {
            Timber.e(e, "Failed to query MediaStore entries")
            return null
        }
        return map
    }

    /**
     * Streams songs from MediaStore in fixed-size batches so full scans of large
     * libraries do not allocate all [Song] rows in memory at once.
     */
    private suspend fun streamSongsFromMediaStore(
        batchSize: Int,
        onBatch: suspend (List<Song>) -> Unit,
    ) {
        val uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val albumArtBaseUri = MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        val batch = ArrayList<Song>(batchSize)

        try {
            app.contentResolver.query(uri, songProjection, selection, null, null)?.use { cursor ->
                val cols = SongColumnIndices.from(cursor)
                while (cursor.moveToNext()) {
                    batch.add(parseSong(cursor, uri, albumArtBaseUri, cols))
                    if (batch.size >= batchSize) {
                        onBatch(batch.toList())
                        batch.clear()
                    }
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "MediaStore streaming query failed")
        }
        if (batch.isNotEmpty()) {
            onBatch(batch.toList())
        }
    }

    /**
     * Unified MediaStore query — replaces the former duplicated `queryMediaStore` /
     * `queryMediaStoreByIds` pair.  All cursor projection, column mapping, and row parsing
     * live here exactly once.
     *
     * @param modifiedAfter  When > 0, adds a `DATE_MODIFIED > ?` filter for incremental scans.
     * @param byIds          When non-empty, queries only the given MediaStore IDs (in chunks).
     */
    private fun querySongsFromMediaStore(
        modifiedAfter: Long = 0L,
        byIds: Set<Long> = emptySet(),
    ): List<Song> {
        val result = mutableListOf<Song>()
        val uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val albumArtBaseUri = MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI

        if (byIds.isNotEmpty()) {
            byIds.chunked(200).forEach { chunk ->
                val placeholders = chunk.joinToString(",") { "?" }
                val selection = "${MediaStore.Audio.Media._ID} IN ($placeholders) AND ${MediaStore.Audio.Media.IS_MUSIC} != 0"
                val selectionArgs = chunk.map { it.toString() }.toTypedArray()
                try {
                    app.contentResolver.query(uri, songProjection, selection, selectionArgs, null)
                        ?.use { cursor ->
                            val cols = SongColumnIndices.from(cursor)
                            while (cursor.moveToNext()) {
                                result.add(parseSong(cursor, uri, albumArtBaseUri, cols))
                            }
                        }
                } catch (e: Exception) {
                    Timber.e(e, "MediaStore chunk query failed")
                }
            }
            return result
        }

        val (selection, selectionArgs) = if (modifiedAfter > 0L) {
            "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DATE_MODIFIED} > ?" to
                arrayOf(modifiedAfter.toString())
        } else {
            "${MediaStore.Audio.Media.IS_MUSIC} != 0" to null
        }

        try {
            app.contentResolver.query(uri, songProjection, selection, selectionArgs, null)
                ?.use { cursor ->
                    val cols = SongColumnIndices.from(cursor)
                    while (cursor.moveToNext()) {
                        result.add(parseSong(cursor, uri, albumArtBaseUri, cols))
                    }
                }
        } catch (e: Exception) {
            Timber.e(e, "MediaStore query failed")
        }
        return result
    }

    // ── Cursor helpers ────────────────────────────────────────────────────────

    private class SongColumnIndices(
        val idCol: Int,
        val titleCol: Int,
        val artistCol: Int,
        val albumCol: Int,
        val albumIdCol: Int,
        val durationCol: Int,
        val dateModifiedCol: Int,
        val trackCol: Int,
    ) {
        companion object {
            fun from(cursor: Cursor) = SongColumnIndices(
                idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID),
                titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE),
                artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST),
                albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM),
                albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID),
                durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION),
                dateModifiedCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED),
                trackCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK),
            )
        }
    }

    private fun parseSong(
        cursor: Cursor,
        uri: Uri,
        albumArtBaseUri: Uri,
        cols: SongColumnIndices,
    ): Song {
        val id = cursor.getLong(cols.idCol)
        val albumId = cursor.getLong(cols.albumIdCol)
        val artworkUri = if (albumId > 0) {
            ContentUris.withAppendedId(albumArtBaseUri, albumId).toString()
        } else ""

        return Song(
            id = id.toString(),
            title = cursor.getString(cols.titleCol) ?: "Unknown",
            artist = cursor.getString(cols.artistCol) ?: "Unknown",
            album = cursor.getString(cols.albumCol) ?: "Unknown",
            albumId = albumId,
            mediaUri = ContentUris.withAppendedId(uri, id).toString(),
            artworkUri = artworkUri,
            duration = cursor.getLong(cols.durationCol),
            dateModified = cursor.getLong(cols.dateModifiedCol),
            track = cursor.getInt(cols.trackCol),
        )
    }
}
