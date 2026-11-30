package com.example.prism.data.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.example.prism.data.entity.Playlist
import com.example.prism.data.entity.PlaylistSong
import com.example.prism.data.entity.Song
import com.example.prism.domain.model.PlaylistWithCount
import kotlinx.coroutines.flow.Flow

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists WHERE name = :name LIMIT 1")
    suspend fun getPlaylistByName(name: String): Playlist?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(playlist: Playlist): Long

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deletePlaylist(id: Long)

    /**
     * Correlated COUNT subquery replaces LEFT JOIN + GROUP BY, eliminating the TEMP B-TREE
     * ORDER BY materialisation on large playlist tables. Playlists with zero songs return 0.
     */
    @Query(
        """
        SELECT p.id AS id, p.name AS name, p.createdAt AS createdAt, p.updatedAt AS updatedAt,
               (SELECT COUNT(*) FROM playlist_songs ps WHERE ps.playlistId = p.id) AS songCount
        FROM playlists p
        ORDER BY p.name ASC
        """,
    )
    fun getAllPlaylistsWithCounts(): Flow<List<PlaylistWithCount>>

    @Query("DELETE FROM playlist_songs WHERE playlistId = :playlistId AND songId = :songId")
    suspend fun deletePlaylistSong(playlistId: Long, songId: String)

    /**
     * Batch-deletes a set of songs from a playlist in a single SQL statement
     * instead of looping [deletePlaylistSong] N times.
     */
    @Query(
        """
        DELETE FROM playlist_songs
        WHERE playlistId = :playlistId AND songId IN (:songIds)
        """,
    )
    suspend fun deletePlaylistSongs(playlistId: Long, songIds: List<String>)

    @Query("SELECT EXISTS(SELECT 1 FROM playlist_songs WHERE playlistId = :playlistId AND songId = :songId)")
    suspend fun isSongInPlaylist(playlistId: Long, songId: String): Boolean

    /** Returns the song IDs in a playlist, identified by name. */
    @Query(
        """
        SELECT ps.songId FROM playlist_songs ps
        INNER JOIN playlists p ON p.id = ps.playlistId
        WHERE p.name = :name
        ORDER BY ps.position ASC
        """,
    )
    fun getPlaylistSongIdsFlow(name: String): Flow<List<String>>

    @Query(
        """
        SELECT s.* FROM songs s
        JOIN playlist_songs ps ON s.id = ps.songId
        WHERE ps.playlistId = :playlistId
        ORDER BY ps.position ASC
        """,
    )
    fun getSongsForPlaylist(playlistId: Long): Flow<List<Song>>

    /**
     * Paging source for [PlaylistDetailScreen] — streams songs in position order.
     * Backed by [index_playlist_songs_playlistId_position_songId] covering index.
     */
    @Query(
        """
        SELECT s.* FROM songs s
        JOIN playlist_songs ps ON s.id = ps.songId
        WHERE ps.playlistId = :playlistId
        ORDER BY ps.position ASC
        """,
    )
    fun getSongsForPlaylistPaging(playlistId: Long): PagingSource<Int, Song>

    /**
     * Returns all song IDs for a playlist in position order without loading full Song rows.
     * Used by [PlaybackManager] to build the playback queue for a playlist source.
     * Covered by [index_playlist_songs_playlistId_position_songId] — index-only scan.
     */
    @Query(
        """
        SELECT songId FROM playlist_songs
        WHERE playlistId = :playlistId
        ORDER BY position ASC
        """,
    )
    suspend fun getSongIdsByPlaylistId(playlistId: Long): List<String>

    /**
     * Inserts a song into a playlist at the next available position atomically.
     * Using MAX(position) + 1 inside the INSERT avoids the race condition of
     * reading the count, then inserting — which could produce duplicate positions
     * under concurrent access.
     */
    @Query(
        """
        INSERT OR IGNORE INTO playlist_songs (playlistId, songId, position)
        SELECT :playlistId, :songId, COALESCE(MAX(position) + 1, 0)
        FROM playlist_songs WHERE playlistId = :playlistId
        """,
    )
    suspend fun insertPlaylistSongAtEnd(playlistId: Long, songId: String)

    /**
     * Reads the current max position once and assigns monotonically increasing positions
     * in-loop, avoiding N redundant `MAX(position)` subqueries inside the INSERT SELECT.
     * Uses a single transaction (via [@Transaction]) so no interleaved writers can
     * produce duplicate positions between the initial [maxPositionInPlaylist] read and
     * the batch of [insertPlaylistSongAtPosition] calls.
     */
    @Query("SELECT COALESCE(MAX(position), -1) FROM playlist_songs WHERE playlistId = :playlistId")
    suspend fun maxPositionInPlaylist(playlistId: Long): Int

    @Query(
        """
        INSERT OR IGNORE INTO playlist_songs (playlistId, songId, position)
        VALUES (:playlistId, :songId, :position)
        """,
    )
    suspend fun insertPlaylistSongAtPosition(playlistId: Long, songId: String, position: Int)

    /**
     * Batch insert variant used when the caller already holds a [PlaylistSong] list
     * with pre-computed positions. Single compiled statement — no loop overhead.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPlaylistSongsBatch(items: List<PlaylistSong>)

    /**
     * Adds multiple songs to a playlist in a single transaction, preserving input order.
     * Position is computed once from [maxPositionInPlaylist] and incremented in-process,
     * eliminating the N × `MAX(position)` subquery overhead of the previous implementation.
     */
    @Transaction
    suspend fun insertPlaylistSongsAtEnd(playlistId: Long, songIds: List<String>) {
        if (songIds.isEmpty()) return
        var nextPosition = maxPositionInPlaylist(playlistId) + 1
        val items = songIds.map { songId ->
            PlaylistSong(playlistId = playlistId, songId = songId, position = nextPosition++)
        }
        insertPlaylistSongsBatch(items)
    }

    /**
     * Atomically ensures a playlist exists by [name] and returns its row.
     * Uses INSERT OR IGNORE + SELECT to prevent duplicate-name races.
     */
    @Transaction
    suspend fun getOrCreatePlaylistByName(name: String, now: Long): Playlist {
        insert(Playlist(name = name, createdAt = now, updatedAt = now))
        return requireNotNull(getPlaylistByName(name)) {
            "Failed to retrieve or create playlist: $name"
        }
    }

    /**
     * Atomically ensures the "Favorites" playlist exists and returns its row.
     */
    @Transaction
    suspend fun getOrCreateFavorites(now: Long): Playlist =
        getOrCreatePlaylistByName("Favorites", now)
}
