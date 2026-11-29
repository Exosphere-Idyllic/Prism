package com.example.prism.data.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.example.prism.data.entity.Song
import kotlinx.coroutines.flow.Flow

/**
 * Partial entity used by [SongDao.updateScanFields] to batch-update only scanner-owned
 * columns while leaving user-customized fields (`customArtworkUri`, `customLyricsUri`) intact.
 */
data class SongScanUpdate(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long,
    val mediaUri: String,
    val artworkUri: String,
    val duration: Long,
    val dateModified: Long,
    val track: Int,
)

@Dao
interface SongDao {
    @Query("SELECT * FROM songs ORDER BY title ASC")
    suspend fun getAllSongs(): List<Song>

    @Query("SELECT id FROM songs ORDER BY title ASC")
    suspend fun getAllSongIds(): List<String>

    @Query("SELECT COUNT(*) FROM songs")
    fun getSongCountFlow(): Flow<Int>

    /** Synchronous (blocking) count used at startup on the IO dispatcher to decide
     *  whether to defer the first MediaStore scan. */
    @Query("SELECT COUNT(*) FROM songs")
    fun getSongCountSync(): Int

    @Query("SELECT * FROM songs ORDER BY title ASC")
    fun getAllSongsPaging(): PagingSource<Int, Song>

    @Query("""
        SELECT * FROM songs
        WHERE rowid IN (SELECT docid FROM songs_fts WHERE songs_fts MATCH :query)
        ORDER BY title ASC
    """)
    fun searchSongsFts(query: String): PagingSource<Int, Song>

    @Query("SELECT id, dateModified FROM songs")
    suspend fun getSongsSyncInfo(): List<SongSyncInfo>

    @Query("DELETE FROM songs WHERE id IN (:ids)")
    suspend fun deleteSongsByIds(ids: List<String>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(songs: List<Song>): List<Long>

    @Update(entity = Song::class)
    suspend fun updateScanFields(songs: List<SongScanUpdate>): Int

    /**
     * Upserts songs while preserving user-set fields like [Song.customArtworkUri].
     * New songs are inserted; existing songs have only scanner-sourced columns updated
     * via a single compiled batch [updateScanFields] statement (eliminating N+1 queries).
     *
     * @param existingSyncInfo Pre-fetched sync info map (`id -> SongSyncInfo`) from the
     *   caller, avoiding a redundant full-table query when the caller already has this data.
     */
    @Transaction
    suspend fun upsertPreservingUserFields(
        songs: List<Song>,
        existingSyncInfo: Map<String, SongSyncInfo>? = null,
    ) {
        if (songs.isEmpty()) return
        val existing = existingSyncInfo ?: getSongsSyncInfo().associateBy { it.id }

        val toInsert = ArrayList<Song>(songs.size)
        val toUpdate = ArrayList<SongScanUpdate>(songs.size)
        for (song in songs) {
            val old = existing[song.id]
            when {
                old == null -> toInsert.add(song)
                song.dateModified > old.dateModified -> toUpdate.add(
                    SongScanUpdate(
                        id = song.id,
                        title = song.title,
                        artist = song.artist,
                        album = song.album,
                        albumId = song.albumId,
                        mediaUri = song.mediaUri,
                        artworkUri = song.artworkUri,
                        duration = song.duration,
                        dateModified = song.dateModified,
                        track = song.track,
                    ),
                )
            }
        }

        if (toInsert.isNotEmpty()) insertAllIgnore(toInsert)
        if (toUpdate.isNotEmpty()) updateScanFields(toUpdate)
    }

    @Query("SELECT * FROM songs WHERE albumId = :albumId ORDER BY track ASC, title ASC")
    fun getSongsByAlbum(albumId: Long): Flow<List<Song>>

    @Query("SELECT * FROM songs WHERE artist = :artist ORDER BY title ASC")
    fun getSongsByArtist(artist: String): Flow<List<Song>>

    @Query("SELECT * FROM songs WHERE id IN (:ids)")
    suspend fun getSongsByIds(ids: List<String>): List<Song>

    @Query("SELECT * FROM songs WHERE id = :id")
    suspend fun getSongByIdSync(id: String): Song?

    @Query("UPDATE songs SET customLyricsUri = :lyricsUri WHERE id = :id")
    suspend fun updateCustomLyricsUri(id: String, lyricsUri: String)

    @Query("UPDATE songs SET customArtworkUri = :artworkUri WHERE id = :id")
    suspend fun updateCustomArtworkUri(id: String, artworkUri: String)
}
