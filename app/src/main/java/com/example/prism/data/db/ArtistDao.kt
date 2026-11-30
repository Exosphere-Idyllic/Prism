package com.example.prism.data.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.example.prism.data.entity.Artist
import kotlinx.coroutines.flow.Flow

@Dao
interface ArtistDao {

    // ── Basic queries ────────────────────────────────────────────────────────

    @Query("SELECT * FROM artists ORDER BY name ASC")
    fun getAllArtists(): Flow<List<Artist>>

    /** Paging source for [ArtistsTab]. */
    @Query("SELECT * FROM artists ORDER BY name ASC")
    fun getAllArtistsPaging(): PagingSource<Int, Artist>

    @Query("""
        SELECT a.* FROM artists a
        INNER JOIN artists_fts ON a.rowid = artists_fts.docid
        WHERE artists_fts MATCH :query
        ORDER BY a.name ASC
    """)
    fun searchArtistsFtsPaging(query: String): PagingSource<Int, Artist>

    @Query("""
        SELECT * FROM artists
        WHERE rowid IN (SELECT docid FROM artists_fts WHERE artists_fts MATCH :query)
        ORDER BY name ASC
    """)
    fun searchArtistsFts(query: String): Flow<List<Artist>>

    // ── Orphan cleanup ───────────────────────────────────────────────────────

    /** Deletes all artist rows that have no corresponding songs (full-scan path). */
    @Query("DELETE FROM artists WHERE NOT EXISTS (SELECT 1 FROM songs WHERE songs.artist = artists.name)")
    suspend fun deleteOrphans()

    /**
     * Deletes artist rows for the given names only when they have no remaining songs.
     * Incremental-scan path: avoids a full-table scan for large libraries.
     */
    @Query(
        """
        DELETE FROM artists
        WHERE name IN (:names)
          AND NOT EXISTS (SELECT 1 FROM songs WHERE songs.artist = artists.name)
        """
    )
    suspend fun deleteOrphansForNames(names: List<String>)

    // ── Single-pass aggregation queries ─────────────────────────────────────

    /**
     * Aggregates all artist metadata from songs in a single GROUP BY pass.
     * Uses [index_songs_artist_albumId] covering index — no Song row reads required.
     * Replaces the former double-correlated-subquery UPDATE that caused full-table scans
     * and 2 TEMP B-TREE materializations per artist row.
     */
    @Query(
        """
        SELECT artist AS name, COUNT(*) AS songCount, COUNT(DISTINCT albumId) AS albumCount
        FROM songs
        GROUP BY artist
        """,
    )
    suspend fun aggregateFromSongs(): List<ArtistAggregateRow>

    /**
     * Same as [aggregateFromSongs] but restricted to specific artist names.
     * Incremental scan path — avoids re-aggregating the entire library.
     */
    @Query(
        """
        SELECT artist AS name, COUNT(*) AS songCount, COUNT(DISTINCT albumId) AS albumCount
        FROM songs
        WHERE artist IN (:names)
        GROUP BY artist
        """,
    )
    suspend fun aggregateFromSongsForNames(names: List<String>): List<ArtistAggregateRow>

    // ── Insert / batch update ────────────────────────────────────────────────

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissingBatch(artists: List<Artist>): List<Long>

    @Update(entity = Artist::class)
    suspend fun updateCountsBatch(updates: List<ArtistAggregateRow>)

    // ── Sync transactions ────────────────────────────────────────────────────

    /**
     * Re-aggregates all artists from `songs` using a single GROUP BY pass, then applies
     * a Kotlin-side diff to perform only the necessary inserts and updates while
     * firing FTS4 triggers cleanly via Room's Update mechanism.
     *
     * Complexity: O(artists) instead of O(artists × correlated_subqueries).
     */
    @Transaction
    suspend fun syncAllFromSongs() {
        val newData = aggregateFromSongs().associateBy { it.name }
        val existingNames = getAllArtistNames().toSet()

        val toInsert = mutableListOf<Artist>()
        val toUpdate = mutableListOf<ArtistAggregateRow>()

        for ((name, agg) in newData) {
            if (!existingNames.contains(name)) {
                toInsert.add(Artist(name = agg.name, songCount = agg.songCount, albumCount = agg.albumCount))
            } else {
                // Always update — counts may have changed; @Update fires FTS triggers correctly.
                toUpdate.add(agg)
            }
        }

        if (toInsert.isNotEmpty()) insertMissingBatch(toInsert)
        if (toUpdate.isNotEmpty()) updateCountsBatch(toUpdate)
    }

    /**
     * Incremental variant of [syncAllFromSongs] scoped to [names].
     * Does not touch artists outside the affected set.
     */
    @Transaction
    suspend fun syncFromSongsForNames(names: List<String>) {
        if (names.isEmpty()) return
        val newData = aggregateFromSongsForNames(names).associateBy { it.name }
        val existingNames = getArtistNamesForNames(names).toSet()

        val toInsert = mutableListOf<Artist>()
        val toUpdate = mutableListOf<ArtistAggregateRow>()

        for ((name, agg) in newData) {
            if (!existingNames.contains(name)) {
                toInsert.add(Artist(name = agg.name, songCount = agg.songCount, albumCount = agg.albumCount))
            } else {
                toUpdate.add(agg)
            }
        }

        if (toInsert.isNotEmpty()) insertMissingBatch(toInsert)
        if (toUpdate.isNotEmpty()) updateCountsBatch(toUpdate)
    }

    // ── Internal helpers ─────────────────────────────────────────────────────

    @Query("SELECT name FROM artists")
    suspend fun getAllArtistNames(): List<String>

    @Query("SELECT name FROM artists WHERE name IN (:names)")
    suspend fun getArtistNamesForNames(names: List<String>): List<String>
}
