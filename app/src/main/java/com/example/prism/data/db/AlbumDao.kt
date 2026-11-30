package com.example.prism.data.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.example.prism.data.entity.Album
import kotlinx.coroutines.flow.Flow

@Dao
interface AlbumDao {

    // ── Basic queries ────────────────────────────────────────────────────────

    @Query("SELECT * FROM albums ORDER BY albumName ASC")
    fun getAllAlbums(): Flow<List<Album>>

    /** Paging source for [AlbumsTab] — uses [index_albums_albumName]. */
    @Query("SELECT * FROM albums ORDER BY albumName ASC")
    fun getAllAlbumsPaging(): PagingSource<Int, Album>

    @Query("""
        SELECT a.* FROM albums a
        INNER JOIN albums_fts ON a.rowid = albums_fts.docid
        WHERE albums_fts MATCH :query
        ORDER BY a.albumName ASC
    """)
    fun searchAlbumsFtsPaging(query: String): PagingSource<Int, Album>

    @Query("""
        SELECT * FROM albums
        WHERE rowid IN (SELECT docid FROM albums_fts WHERE albums_fts MATCH :query)
        ORDER BY albumName ASC
    """)
    fun searchAlbumsFts(query: String): Flow<List<Album>>

    @Query("SELECT * FROM albums WHERE id = :id")
    fun getAlbumByIdFlow(id: Long): Flow<Album?>

    @Query("SELECT customCoverUri FROM albums WHERE id = :id")
    suspend fun getCustomCoverUri(id: Long): String?

    /** Returns all non-empty custom cover URIs for orphan cleanup. Uses [index_albums_customCoverUri]. */
    @Query("SELECT customCoverUri FROM albums WHERE customCoverUri > ''")
    suspend fun getAllCustomCoverUris(): List<String>

    @Query("UPDATE albums SET customCoverUri = :customCoverUri WHERE id = :id")
    suspend fun updateCustomCoverUri(id: Long, customCoverUri: String)

    // ── Orphan cleanup ───────────────────────────────────────────────────────

    /** Deletes all album rows that have no corresponding songs (full-scan path). */
    @Query("DELETE FROM albums WHERE NOT EXISTS (SELECT 1 FROM songs WHERE songs.albumId = albums.id)")
    suspend fun deleteOrphans()

    /**
     * Deletes album rows for the given IDs only when they have no remaining songs.
     * Incremental-scan path: avoids a full-table scan for large libraries.
     */
    @Query(
        """
        DELETE FROM albums
        WHERE id IN (:albumIds)
          AND NOT EXISTS (SELECT 1 FROM songs WHERE songs.albumId = albums.id)
        """
    )
    suspend fun deleteOrphansForIds(albumIds: List<Long>)

    // ── Single-pass aggregation queries ─────────────────────────────────────

    /**
     * Aggregates all album metadata from songs in a single GROUP BY pass.
     * Replaces the former 9-correlated-subquery UPDATE that caused full-table scans.
     * Uses [index_songs_albumId_track_title_id] for the GROUP BY.
     */
    @Query(
        """
        SELECT
            albumId AS id,
            MIN(album) AS albumName,
            MIN(artist) AS artist,
            MAX(artworkUri) AS coverPath,
            MAX(mediaUri) AS representativeMediaUri,
            COUNT(*) AS songCount
        FROM songs
        GROUP BY albumId
        """,
    )
    suspend fun aggregateFromSongs(): List<AlbumAggregateRow>

    /**
     * Same as [aggregateFromSongs] but restricted to specific album IDs.
     * Used by the incremental scan path to avoid re-aggregating the entire library.
     */
    @Query(
        """
        SELECT
            albumId AS id,
            MIN(album) AS albumName,
            MIN(artist) AS artist,
            MAX(artworkUri) AS coverPath,
            MAX(mediaUri) AS representativeMediaUri,
            COUNT(*) AS songCount
        FROM songs
        WHERE albumId IN (:albumIds)
        GROUP BY albumId
        """,
    )
    suspend fun aggregateFromSongsForIds(albumIds: List<Long>): List<AlbumAggregateRow>

    /** Fetches current DB state for diff comparison (fields that the scanner owns). */
    @Query(
        """
        SELECT id, albumName, artist, coverPath, representativeMediaUri, songCount
        FROM albums
        """
    )
    suspend fun getAlbumSnapshots(): List<AlbumSyncSnapshot>

    @Query(
        """
        SELECT id, albumName, artist, coverPath, representativeMediaUri, songCount
        FROM albums
        WHERE id IN (:albumIds)
        """
    )
    suspend fun getAlbumSnapshotsForIds(albumIds: List<Long>): List<AlbumSyncSnapshot>

    // ── Insert / batch update ────────────────────────────────────────────────

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissingBatch(albums: List<Album>): List<Long>

    @Update(entity = Album::class)
    suspend fun updateMetadataBatch(updates: List<AlbumMetadataUpdate>)

    // ── Sync transactions ────────────────────────────────────────────────────

    /**
     * Re-aggregates all albums from `songs` using a single GROUP BY pass, then applies
     * a Kotlin-side diff to perform only the necessary inserts and updates while
     * preserving [Album.customCoverUri] and maintaining FTS4 trigger integrity.
     *
     * Complexity: O(albums) instead of O(albums × correlated_subqueries).
     */
    @Transaction
    suspend fun syncAllFromSongs() {
        val newData = aggregateFromSongs().associateBy { it.id }
        val existing = getAlbumSnapshots().associateBy { it.id }

        val toInsert = mutableListOf<Album>()
        val toUpdate = mutableListOf<AlbumMetadataUpdate>()

        for ((id, agg) in newData) {
            val snap = existing[id]
            if (snap == null) {
                toInsert.add(
                    Album(
                        id = agg.id,
                        albumName = agg.albumName,
                        artist = agg.artist,
                        coverPath = agg.coverPath,
                        representativeMediaUri = agg.representativeMediaUri,
                        songCount = agg.songCount,
                    )
                )
            } else if (
                snap.albumName != agg.albumName ||
                snap.artist != agg.artist ||
                snap.coverPath != agg.coverPath ||
                snap.representativeMediaUri != agg.representativeMediaUri ||
                snap.songCount != agg.songCount
            ) {
                toUpdate.add(
                    AlbumMetadataUpdate(
                        id = agg.id,
                        albumName = agg.albumName,
                        artist = agg.artist,
                        coverPath = agg.coverPath,
                        representativeMediaUri = agg.representativeMediaUri,
                        songCount = agg.songCount,
                    )
                )
            }
        }

        if (toInsert.isNotEmpty()) insertMissingBatch(toInsert)
        if (toUpdate.isNotEmpty()) updateMetadataBatch(toUpdate)
    }

    /**
     * Incremental variant of [syncAllFromSongs] scoped to [albumIds].
     * Does not touch albums outside the affected set, minimising write amplification.
     */
    @Transaction
    suspend fun syncFromSongsForIds(albumIds: List<Long>) {
        if (albumIds.isEmpty()) return
        val newData = aggregateFromSongsForIds(albumIds).associateBy { it.id }
        val existing = getAlbumSnapshotsForIds(albumIds).associateBy { it.id }

        val toInsert = mutableListOf<Album>()
        val toUpdate = mutableListOf<AlbumMetadataUpdate>()

        for ((id, agg) in newData) {
            val snap = existing[id]
            if (snap == null) {
                toInsert.add(
                    Album(
                        id = agg.id,
                        albumName = agg.albumName,
                        artist = agg.artist,
                        coverPath = agg.coverPath,
                        representativeMediaUri = agg.representativeMediaUri,
                        songCount = agg.songCount,
                    )
                )
            } else if (
                snap.albumName != agg.albumName ||
                snap.artist != agg.artist ||
                snap.coverPath != agg.coverPath ||
                snap.representativeMediaUri != agg.representativeMediaUri ||
                snap.songCount != agg.songCount
            ) {
                toUpdate.add(
                    AlbumMetadataUpdate(
                        id = agg.id,
                        albumName = agg.albumName,
                        artist = agg.artist,
                        coverPath = agg.coverPath,
                        representativeMediaUri = agg.representativeMediaUri,
                        songCount = agg.songCount,
                    )
                )
            }
        }

        if (toInsert.isNotEmpty()) insertMissingBatch(toInsert)
        if (toUpdate.isNotEmpty()) updateMetadataBatch(toUpdate)
    }
}
