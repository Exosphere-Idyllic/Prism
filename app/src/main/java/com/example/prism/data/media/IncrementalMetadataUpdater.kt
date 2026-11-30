package com.example.prism.data.media

import androidx.room.withTransaction
import com.example.prism.data.db.AppDatabase
import com.example.prism.data.db.SongMetadataRef
import com.example.prism.data.entity.Song
import timber.log.Timber

/**
 * Handles atomic synchronization of the Album and Artist materialized tables from the Song table.
 *
 * Employs single-pass `GROUP BY` aggregations + Kotlin diff + batch `@Insert`/`@Update`
 * (safe on API 24–29 where `ON CONFLICT DO UPDATE` is unsupported), avoiding large heap
 * allocations and guaranteeing that user-customized cover URIs are never lost.
 */
class IncrementalMetadataUpdater(private val database: AppDatabase) {
    private val albumDao = database.albumDao()
    private val artistDao = database.artistDao()

    companion object {
        private const val SQLITE_CHUNK_SIZE = 500
    }

    suspend fun updateMetadata(
        toUpsert: List<Song>,
        oldSongRefs: List<SongMetadataRef>,
        deletedSongRefs: List<SongMetadataRef>,
        isFullScan: Boolean,
    ) {
        try {
            database.withTransaction {
                if (isFullScan) {
                    // Delete orphaned records whose songs no longer exist
                    albumDao.deleteOrphans()
                    artistDao.deleteOrphans()

                    // Re-aggregate all albums and artists in a single GROUP BY pass
                    albumDao.syncAllFromSongs()
                    artistDao.syncAllFromSongs()
                } else {
                    val affectedAlbumIds = HashSet<Long>(toUpsert.size + oldSongRefs.size + deletedSongRefs.size)
                    val affectedArtistNames = HashSet<String>(toUpsert.size + oldSongRefs.size + deletedSongRefs.size)

                    toUpsert.forEach {
                        affectedAlbumIds.add(it.albumId)
                        affectedArtistNames.add(it.artist)
                    }
                    oldSongRefs.forEach {
                        affectedAlbumIds.add(it.albumId)
                        affectedArtistNames.add(it.artist)
                    }
                    deletedSongRefs.forEach {
                        affectedAlbumIds.add(it.albumId)
                        affectedArtistNames.add(it.artist)
                    }

                    if (affectedAlbumIds.isEmpty() && affectedArtistNames.isEmpty()) return@withTransaction

                    // Re-sync affected albums and artists in chunks to respect SQLite bind limits
                    if (affectedAlbumIds.isNotEmpty()) {
                        affectedAlbumIds.chunked(SQLITE_CHUNK_SIZE).forEach { chunk ->
                            albumDao.syncFromSongsForIds(chunk)
                        }
                    }

                    if (affectedArtistNames.isNotEmpty()) {
                        affectedArtistNames.chunked(SQLITE_CHUNK_SIZE).forEach { chunk ->
                            artistDao.syncFromSongsForNames(chunk)
                        }
                    }

                    // Targeted orphan cleanup scoped to affected IDs/names — avoids full-table scans
                    if (deletedSongRefs.isNotEmpty() || oldSongRefs.isNotEmpty()) {
                        affectedAlbumIds.chunked(SQLITE_CHUNK_SIZE).forEach { chunk ->
                            albumDao.deleteOrphansForIds(chunk)
                        }
                        affectedArtistNames.chunked(SQLITE_CHUNK_SIZE).forEach { chunk ->
                            artistDao.deleteOrphansForNames(chunk)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to update metadata atomically")
            throw e
        }
    }
}
