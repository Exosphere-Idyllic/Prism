package com.example.prism.data.db

/** Lightweight projection returned by [SongDao.getSongsSyncInfo] — 2 columns vs 12. */
data class SongSyncInfo(
    val id: String,
    val dateModified: Long,
)

/**
 * Minimal song projection used for incremental scan diff computation.
 * Fetching only 3 columns (vs the full 12-column [Song]) cuts memory and IO
 * during large reconciliation passes.
 */
data class SongMetadataRef(
    val id: String,
    val albumId: Long,
    val artist: String,
)

/**
 * Result row from a single-pass GROUP BY aggregation over songs, used to populate
 * or update the [Album] table without N+1 correlated subqueries.
 */
data class AlbumAggregateRow(
    val id: Long,
    val albumName: String,
    val artist: String,
    val coverPath: String,
    val representativeMediaUri: String,
    val songCount: Int,
)

/**
 * Snapshot of an existing [Album] row used for diff computation inside [AlbumDao.syncAllFromSongs].
 * Avoids loading the full [Album] entity when only key fields are needed for comparison.
 */
data class AlbumSyncSnapshot(
    val id: Long,
    val albumName: String,
    val artist: String,
    val coverPath: String,
    val representativeMediaUri: String,
    val songCount: Int,
)

/**
 * Partial update model for [Album] rows — allows [AlbumDao.updateMetadataBatch] to
 * update only scanner-owned fields while leaving [Album.customCoverUri] intact.
 */
data class AlbumMetadataUpdate(
    val id: Long,
    val albumName: String,
    val artist: String,
    val coverPath: String,
    val representativeMediaUri: String,
    val songCount: Int,
)

/**
 * Result row from a single-pass GROUP BY aggregation over songs for artists,
 * used to populate or update the [Artist] table without N+1 correlated subqueries.
 */
data class ArtistAggregateRow(
    val name: String,
    val songCount: Int,
    val albumCount: Int,
)

