package com.example.prism.data.db

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.prism.data.entity.Album
import com.example.prism.data.entity.Artist
import com.example.prism.data.entity.Playlist
import com.example.prism.data.entity.PlaylistSong
import com.example.prism.data.entity.Song
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Verifies SQLite query execution plans (`EXPLAIN QUERY PLAN`) against the compiled Room
 * v7 schema to catch accidental index regressions, full-table scans, or TEMP B-TREE
 * materialisations in critical data-layer queries.
 */
@RunWith(RobolectricTestRunner::class)
class QueryPlanVerificationTest {

    private lateinit var db: AppDatabase
    private lateinit var sqliteDb: SupportSQLiteDatabase

    @Before
    fun setUp() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        sqliteDb = db.openHelper.writableDatabase

        val songs = (1..50).map { i ->
            val albumId = ((i - 1) % 10 + 1).toLong()
            val artist = "Artist ${(i - 1) % 5}"
            Song(
                id = "song-$i",
                title = "Song $i",
                artist = artist,
                album = "Album $albumId",
                albumId = albumId,
                mediaUri = "content://media/external/audio/media/$i",
                artworkUri = "content://media/external/audio/albumart/$albumId",
                duration = 180_000L,
                dateModified = 1_700_000_000L + i,
                track = i,
                customArtworkUri = if (i % 10 == 0) "file:///covers/$i.webp" else "",
            )
        }
        db.songDao().insertAllIgnore(songs)
        db.albumDao().syncAllFromSongs()
        db.artistDao().syncAllFromSongs()

        val p1 = db.playlistDao().insert(Playlist(name = "Favorites", createdAt = 1L, updatedAt = 1L))
        val p2 = db.playlistDao().insert(Playlist(name = "Chill", createdAt = 2L, updatedAt = 2L))
        db.playlistDao().insertPlaylistSongsBatch(
            listOf(
                PlaylistSong(playlistId = p1, songId = "song-1", position = 0),
                PlaylistSong(playlistId = p1, songId = "song-2", position = 1),
                PlaylistSong(playlistId = p2, songId = "song-3", position = 0),
            )
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun explain(sql: String, vararg args: Any): List<String> {
        val plan = mutableListOf<String>()
        sqliteDb.query("EXPLAIN QUERY PLAN $sql", args).use { cursor ->
            val detailCol = cursor.getColumnIndex("detail")
            while (cursor.moveToNext()) {
                if (detailCol >= 0) {
                    plan.add(cursor.getString(detailCol))
                }
            }
        }
        return plan
    }

    @Test
    fun syncInfoQuery_usesCoveringIndex() {
        val plan = explain("SELECT id, dateModified FROM songs")
        assertTrue(
            "Expected covering index scan for getSongsSyncInfo, got: $plan",
            plan.any { it.contains("COVERING INDEX", ignoreCase = true) },
        )
    }

    @Test
    fun getAllSongIds_usesCoveringIndex() {
        val plan = explain("SELECT id FROM songs ORDER BY title ASC")
        assertTrue(
            "Expected covering index scan for getAllSongIds, got: $plan",
            plan.any { it.contains("COVERING INDEX", ignoreCase = true) },
        )
    }

    @Test
    fun getSongIdsByAlbum_usesCoveringIndex() {
        val plan = explain("SELECT id FROM songs WHERE albumId = ? ORDER BY track ASC, title ASC", 1L)
        assertTrue(
            "Expected covering index search for getSongIdsByAlbum, got: $plan",
            plan.any { it.contains("COVERING INDEX", ignoreCase = true) },
        )
    }

    @Test
    fun getSongIdsByArtist_usesCoveringIndex() {
        val plan = explain("SELECT id FROM songs WHERE artist = ? ORDER BY title ASC", "Artist 0")
        assertTrue(
            "Expected covering index search for getSongIdsByArtist, got: $plan",
            plan.any { it.contains("COVERING INDEX", ignoreCase = true) },
        )
    }

    @Test
    fun customArtworkUris_usesCoveringIndex() {
        val plan = explain("SELECT customArtworkUri FROM songs WHERE customArtworkUri > ''")
        assertTrue(
            "Expected covering index search for getAllCustomArtworkUris, got: $plan",
            plan.any { it.contains("COVERING INDEX", ignoreCase = true) },
        )
    }

    @Test
    fun customCoverUris_usesCoveringIndex() {
        val plan = explain("SELECT customCoverUri FROM albums WHERE customCoverUri > ''")
        assertTrue(
            "Expected covering index search for getAllCustomCoverUris, got: $plan",
            plan.any { it.contains("COVERING INDEX", ignoreCase = true) },
        )
    }

    @Test
    fun artistAggregation_usesCoveringIndex() {
        val plan = explain(
            "SELECT artist AS name, COUNT(*) AS songCount, COUNT(DISTINCT albumId) AS albumCount " +
                "FROM songs GROUP BY artist"
        )
        assertTrue(
            "Expected covering index scan for ArtistDao.aggregateFromSongs, got: $plan",
            plan.any { it.contains("COVERING INDEX", ignoreCase = true) },
        )
    }

    @Test
    fun songsFtsJoin_avoidsListSubqueryMaterialization() {
        val plan = explain(
            "SELECT s.* FROM songs s INNER JOIN songs_fts ON s.rowid = songs_fts.docid " +
                "WHERE songs_fts MATCH ? ORDER BY s.title ASC",
            "Song*",
        )
        assertFalse(
            "Expected direct FTS JOIN without LIST SUBQUERY, got: $plan",
            plan.any { it.contains("LIST SUBQUERY", ignoreCase = true) },
        )
        assertTrue(
            "Expected VIRTUAL TABLE INDEX lookup for FTS4, got: $plan",
            plan.any { it.contains("songs_fts", ignoreCase = true) },
        )
    }

    @Test
    fun playlistsWithCounts_avoidsTempBTreeForOrderBy() {
        val plan = explain(
            "SELECT p.id AS id, p.name AS name, p.createdAt AS createdAt, p.updatedAt AS updatedAt, " +
                "(SELECT COUNT(*) FROM playlist_songs ps WHERE ps.playlistId = p.id) AS songCount " +
                "FROM playlists p ORDER BY p.name ASC"
        )
        assertFalse(
            "Expected index_playlists_name order without TEMP B-TREE FOR ORDER BY, got: $plan",
            plan.any { it.contains("USE TEMP B-TREE FOR ORDER BY", ignoreCase = true) },
        )
    }
}
