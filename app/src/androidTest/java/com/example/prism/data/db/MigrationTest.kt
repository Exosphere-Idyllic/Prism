package com.example.prism.data.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val TEST_DB = "migration-test"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
    )

    @Test
    fun migrate2To3_populatesFts() {
        // 1. Crear DB versión 2 con datos
        helper.createDatabase(TEST_DB, 2).apply {
            execSQL("""
                INSERT INTO songs (id, title, artist, album, albumId, mediaUri, artworkUri,
                                   duration, dateModified, track)
                VALUES ('1', 'Rihanna Umbrella', 'Rihanna', 'Good Girl Gone Bad',
                        0, '', '', 0, 0, 0)
            """)
            execSQL("""
                INSERT INTO songs (id, title, artist, album, albumId, mediaUri, artworkUri,
                                   duration, dateModified, track)
                VALUES ('2', 'Rockstar', 'Post Malone', 'Beerbongs & Bentleys',
                        0, '', '', 0, 0, 0)
            """)
            close()
        }

        // 2. Ejecutar migración
        val db = helper.runMigrationsAndValidate(TEST_DB, 3, true, AppDatabase.MIGRATION_2_3)

        // 3. Verificar que FTS matchea
        val count = db.query("SELECT COUNT(*) FROM songs_fts WHERE songs_fts MATCH 'rih*'")
            .use {
                it.moveToFirst()
                it.getInt(0)
            }
        assertEquals(1, count)

        val count2 = db.query("SELECT COUNT(*) FROM songs_fts WHERE songs_fts MATCH 'rock*'")
            .use {
                it.moveToFirst()
                it.getInt(0)
            }
        assertEquals(1, count2)
    }

    @Test
    fun migrate2To3_triggersKeepSyncOnInsert() {
        helper.createDatabase(TEST_DB, 2).close()
        val db = helper.runMigrationsAndValidate(TEST_DB, 3, true, AppDatabase.MIGRATION_2_3)

        db.execSQL("""
            INSERT INTO songs (id, title, artist, album, albumId, mediaUri, artworkUri,
                               duration, dateModified, track)
            VALUES ('3', 'Bohemian Rhapsody', 'Queen', 'A Night at the Opera',
                    0, '', '', 0, 0, 0)
        """)

        val count = db.query("SELECT COUNT(*) FROM songs_fts WHERE songs_fts MATCH 'bohemian*'")
            .use {
                it.moveToFirst()
                it.getInt(0)
            }
        assertEquals(1, count)
    }

    @Test
    fun migrate3To4_populatesAlbumsFts() {
        helper.createDatabase(TEST_DB, 3).apply {
            execSQL("""
                INSERT INTO albums (id, albumName, artist, coverPath, songCount, customCoverUri)
                VALUES (1, 'Good Girl Gone Bad', 'Rihanna', '', 10, '')
            """)
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 4, true, AppDatabase.MIGRATION_3_4)

        val count = db.query("SELECT COUNT(*) FROM albums_fts WHERE albums_fts MATCH 'rih*'")
            .use {
                it.moveToFirst()
                it.getInt(0)
            }
        assertEquals(1, count)
    }

    @Test
    fun migrate4To5_populatesArtistsFts() {
        helper.createDatabase(TEST_DB, 4).apply {
            execSQL("""
                INSERT INTO artists (name, songCount, albumCount)
                VALUES ('Rihanna', 10, 1)
            """)
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 5, true, AppDatabase.MIGRATION_4_5)

        val count = db.query("SELECT COUNT(*) FROM artists_fts WHERE artists_fts MATCH 'rih*'")
            .use {
                it.moveToFirst()
                it.getInt(0)
            }
        assertEquals(1, count)
    }

    @Test
    fun migrate5To6_createsCompositeIndices() {
        helper.createDatabase(TEST_DB, 5).apply {
            execSQL("""
                INSERT INTO songs (id, title, artist, album, albumId, mediaUri, artworkUri,
                                   duration, dateModified, track, customArtworkUri, customLyricsUri)
                VALUES ('1', 'Test Song', 'Test Artist', 'Test Album',
                        1, '', '', 0, 0, 1, '', '')
            """)
            execSQL("""
                INSERT INTO playlists (id, name, createdAt, updatedAt)
                VALUES (1, 'Favorites', 0, 0)
            """)
            execSQL("""
                INSERT INTO playlist_songs (playlistId, songId, position)
                VALUES (1, '1', 0)
            """)
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 6, true, AppDatabase.MIGRATION_5_6)

        db.query("SELECT * FROM songs WHERE albumId = 1 ORDER BY track ASC, title ASC").use { cursor ->
            assertEquals(1, cursor.count)
        }

        db.query("SELECT * FROM songs WHERE artist = 'Test Artist' ORDER BY title ASC").use { cursor ->
            assertEquals(1, cursor.count)
        }

        db.query("SELECT id FROM songs ORDER BY title ASC").use { cursor ->
            assertEquals(1, cursor.count)
        }

        db.query("SELECT songId FROM playlist_songs WHERE playlistId = 1 ORDER BY position ASC").use { cursor ->
            assertEquals(1, cursor.count)
        }
    }

    @Test
    fun migrate6To7_updatesIndicesAndPopulatesRepresentativeMediaUri() {
        helper.createDatabase(TEST_DB, 6).apply {
            execSQL("""
                INSERT INTO songs (id, title, artist, album, albumId, mediaUri, artworkUri,
                                   duration, dateModified, track, customArtworkUri, customLyricsUri)
                VALUES ('10', 'Song A', 'Artist A', 'Album A',
                        42, 'content://media/external/audio/media/10', 'content://media/external/audio/albumart/42',
                        180000, 12345, 1, '', '')
            """)
            execSQL("""
                INSERT INTO albums (id, albumName, artist, coverPath, songCount, customCoverUri)
                VALUES (42, 'Album A', 'Artist A', 'content://media/external/audio/albumart/42', 1, 'file:///covers/custom.webp')
            """)
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 7, true, AppDatabase.MIGRATION_6_7)

        db.query("SELECT representativeMediaUri, customCoverUri FROM albums WHERE id = 42").use { cursor ->
            assertEquals(true, cursor.moveToFirst())
            assertEquals("content://media/external/audio/media/10", cursor.getString(0))
            assertEquals("file:///covers/custom.webp", cursor.getString(1))
        }

        db.query("SELECT id, dateModified FROM songs").use { cursor ->
            assertEquals(1, cursor.count)
        }
    }
}
