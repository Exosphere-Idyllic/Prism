package com.example.prism.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.prism.core.util.DispatcherProvider
import com.example.prism.data.entity.Album
import com.example.prism.data.entity.AlbumFts
import com.example.prism.data.entity.Artist
import com.example.prism.data.entity.ArtistFts
import com.example.prism.data.entity.Playlist
import com.example.prism.data.entity.PlaylistSong
import com.example.prism.data.entity.Song
import com.example.prism.data.entity.SongFts
import kotlinx.coroutines.asExecutor

@Database(
    entities = [
        Song::class,
        Album::class,
        Artist::class,
        Playlist::class,
        PlaylistSong::class,
        SongFts::class,
        AlbumFts::class,
        ArtistFts::class,
    ],
    version = 7,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
    ],
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun songDao(): SongDao
    abstract fun albumDao(): AlbumDao
    abstract fun artistDao(): ArtistDao
    abstract fun playlistDao(): PlaylistDao

    companion object {
        internal val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 1. Tabla virtual FTS4 con external content
                db.execSQL("""
                    CREATE VIRTUAL TABLE IF NOT EXISTS `songs_fts`
                    USING FTS4(
                        `title` TEXT NOT NULL,
                        `artist` TEXT NOT NULL,
                        `album` TEXT NOT NULL,
                        content=`songs`,
                        tokenize=unicode61
                    )
                """.trimIndent())

                // 2. Triggers de sincronización (Room usa este patrón para contentEntity)
                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_songs_fts_BEFORE_UPDATE`
                    BEFORE UPDATE ON `songs`
                    BEGIN
                        DELETE FROM `songs_fts` WHERE `docid` = OLD.`rowid`;
                    END
                """.trimIndent())

                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_songs_fts_BEFORE_DELETE`
                    BEFORE DELETE ON `songs`
                    BEGIN
                        DELETE FROM `songs_fts` WHERE `docid` = OLD.`rowid`;
                    END
                """.trimIndent())

                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_songs_fts_AFTER_UPDATE`
                    AFTER UPDATE ON `songs`
                    BEGIN
                        INSERT INTO `songs_fts`(`docid`, `title`, `artist`, `album`)
                        VALUES (NEW.`rowid`, NEW.`title`, NEW.`artist`, NEW.`album`);
                    END
                """.trimIndent())

                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_songs_fts_AFTER_INSERT`
                    AFTER INSERT ON `songs`
                    BEGIN
                        INSERT INTO `songs_fts`(`docid`, `title`, `artist`, `album`)
                        VALUES (NEW.`rowid`, NEW.`title`, NEW.`artist`, NEW.`album`);
                    END
                """.trimIndent())

                // 3. Rebuild: CRÍTICO. Sin esto, usuarios con DB existente tendrían
                //    songs_fts vacío hasta que un UPDATE disparara el trigger.
                db.execSQL("INSERT INTO `songs_fts`(`songs_fts`) VALUES ('rebuild')")
            }
        }

        internal val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 1. Tabla virtual FTS4 con external content
                db.execSQL("""
                    CREATE VIRTUAL TABLE IF NOT EXISTS `albums_fts`
                    USING FTS4(
                        `albumName` TEXT NOT NULL,
                        `artist` TEXT NOT NULL,
                        content=`albums`,
                        tokenize=unicode61
                    )
                """.trimIndent())

                // 2. Triggers de sincronización
                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_albums_fts_BEFORE_UPDATE`
                    BEFORE UPDATE ON `albums`
                    BEGIN
                        DELETE FROM `albums_fts` WHERE `docid` = OLD.`rowid`;
                    END
                """.trimIndent())

                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_albums_fts_BEFORE_DELETE`
                    BEFORE DELETE ON `albums`
                    BEGIN
                        DELETE FROM `albums_fts` WHERE `docid` = OLD.`rowid`;
                    END
                """.trimIndent())

                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_albums_fts_AFTER_UPDATE`
                    AFTER UPDATE ON `albums`
                    BEGIN
                        INSERT INTO `albums_fts`(`docid`, `albumName`, `artist`)
                        VALUES (NEW.`rowid`, NEW.`albumName`, NEW.`artist`);
                    END
                """.trimIndent())

                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_albums_fts_AFTER_INSERT`
                    AFTER INSERT ON `albums`
                    BEGIN
                        INSERT INTO `albums_fts`(`docid`, `albumName`, `artist`)
                        VALUES (NEW.`rowid`, NEW.`albumName`, NEW.`artist`);
                    END
                """.trimIndent())

                // 3. Rebuild
                db.execSQL("INSERT INTO `albums_fts`(`albums_fts`) VALUES ('rebuild')")
            }
        }

        internal val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 1. Tabla virtual FTS4 con external content
                db.execSQL("""
                    CREATE VIRTUAL TABLE IF NOT EXISTS `artists_fts`
                    USING FTS4(
                        `name` TEXT NOT NULL,
                        content=`artists`,
                        tokenize=unicode61
                    )
                """.trimIndent())

                // 2. Triggers de sincronización
                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_artists_fts_BEFORE_UPDATE`
                    BEFORE UPDATE ON `artists`
                    BEGIN
                        DELETE FROM `artists_fts` WHERE `docid` = OLD.`rowid`;
                    END
                """.trimIndent())

                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_artists_fts_BEFORE_DELETE`
                    BEFORE DELETE ON `artists`
                    BEGIN
                        DELETE FROM `artists_fts` WHERE `docid` = OLD.`rowid`;
                    END
                """.trimIndent())

                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_artists_fts_AFTER_UPDATE`
                    AFTER UPDATE ON `artists`
                    BEGIN
                        INSERT INTO `artists_fts`(`docid`, `name`)
                        VALUES (NEW.`rowid`, NEW.`name`);
                    END
                """.trimIndent())

                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_artists_fts_AFTER_INSERT`
                    AFTER INSERT ON `artists`
                    BEGIN
                        INSERT INTO `artists_fts`(`docid`, `name`)
                        VALUES (NEW.`rowid`, NEW.`name`);
                    END
                """.trimIndent())

                // 3. Rebuild
                db.execSQL("INSERT INTO `artists_fts`(`artists_fts`) VALUES ('rebuild')")
            }
        }

        internal val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // ── songs: replace suboptimal indexes with covering variants ─────────────

                // Drop non-covering dateModified index (caused full SCAN on getSongsSyncInfo)
                db.execSQL("DROP INDEX IF EXISTS `index_songs_dateModified`")
                // Drop non-covering album index (unused — album name never queried standalone)
                db.execSQL("DROP INDEX IF EXISTS `index_songs_album`")
                // Drop non-covering albumId+track+title (replace with covering +id suffix)
                db.execSQL("DROP INDEX IF EXISTS `index_songs_albumId_track_title`")
                // Drop non-covering artist+title (replace with covering +id suffix)
                db.execSQL("DROP INDEX IF EXISTS `index_songs_artist_title`")

                // Covering index for getSongsSyncInfo(): SELECT id, dateModified FROM songs
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_songs_dateModified_id` ON `songs` (`dateModified`, `id`)")
                // Covering index for getSongsByAlbum + getSongIdsByAlbum (track, title order)
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_songs_albumId_track_title_id` ON `songs` (`albumId`, `track`, `title`, `id`)")
                // Covering index for getSongsByArtist + getSongIdsByArtist (title order)
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_songs_artist_title_id` ON `songs` (`artist`, `title`, `id`)")
                // Covering index for artist aggregate: SELECT artist, albumId GROUP BY artist
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_songs_artist_albumId` ON `songs` (`artist`, `albumId`)")
                // Covering index for getAllCustomArtworkUris(): WHERE customArtworkUri > ''
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_songs_customArtworkUri` ON `songs` (`customArtworkUri`)")

                // ── albums: remove stale artist index, add covering indexes ──────────────

                db.execSQL("DROP INDEX IF EXISTS `index_albums_artist`")
                // Covering index for getAllCustomCoverUris(): WHERE customCoverUri > ''
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_albums_customCoverUri` ON `albums` (`customCoverUri`)")

                // ── albums: add representativeMediaUri column ─────────────────────────────
                // Stores URI of one representative song to avoid N+1 MediaStore lookup per album.
                db.execSQL("ALTER TABLE `albums` ADD COLUMN `representativeMediaUri` TEXT NOT NULL DEFAULT ''")

                // Populate representativeMediaUri for existing rows — MAX(mediaUri) is deterministic
                // and consistent with the aggregate used during future syncs.
                db.execSQL(
                    """
                    UPDATE `albums`
                    SET `representativeMediaUri` = COALESCE(
                        (SELECT MAX(`mediaUri`) FROM `songs` WHERE `songs`.`albumId` = `albums`.`id`),
                        ''
                    )
                    """.trimIndent()
                )
            }
        }

        internal val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 1. Composite indices for songs (covering album and artist detail queries)
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_songs_albumId_track_title` ON `songs` (`albumId`, `track`, `title`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_songs_artist_title` ON `songs` (`artist`, `title`)")

                // 2. Covering index for getAllSongIds(): replaces single-column title index so
                //    `SELECT id FROM songs ORDER BY title ASC` executes as an index-only scan.
                db.execSQL("DROP INDEX IF EXISTS `index_songs_title`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_songs_title_id` ON `songs` (`title`, `id`)")

                // 3. Drop redundant single-column indices covered by the composite indices
                db.execSQL("DROP INDEX IF EXISTS `index_songs_artist`")
                db.execSQL("DROP INDEX IF EXISTS `index_songs_albumId`")

                // 4. Covering index for playlist_songs
                db.execSQL("DROP INDEX IF EXISTS `index_playlist_songs_playlistId_position`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_songs_playlistId_position_songId` ON `playlist_songs` (`playlistId`, `position`, `songId`)")
            }
        }

        fun build(
            context: Context,
            dispatchers: DispatcherProvider? = null,
        ): AppDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                "music_database",
            )
                .addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                .apply {
                    if (dispatchers != null) {
                        val ioExecutor = dispatchers.io.asExecutor()
                        setQueryExecutor(ioExecutor)
                        setTransactionExecutor(ioExecutor)
                    }
                }
                .addCallback(
                    object : Callback() {
                        override fun onOpen(db: SupportSQLiteDatabase) {
                            super.onOpen(db)
                            // Enable FK enforcement on connection open (WAL is already handled
                            // by setJournalMode(WRITE_AHEAD_LOGGING) above — do NOT call
                            // enableWriteAheadLogging() here as it disables the connection pool).
                            db.execSQL("PRAGMA foreign_keys = ON;")
                            // busy_timeout: allow writer to wait up to 5 s for the WAL lock
                            // before returning SQLITE_BUSY. Applied to the primary write connection;
                            // sufficient for single-writer WAL model used by Room.
                            runCatching { db.execSQL("PRAGMA busy_timeout = 5000;") }
                            // Cap WAL file size at 1 MiB to avoid unbounded growth on large scans.
                            // Returns one result row — use query() not execSQL().
                            runCatching { db.query("PRAGMA journal_size_limit = 1048576;").use { it.moveToFirst() } }
                            // NORMAL durability is correct for WAL mode (data safe on crash).
                            db.execSQL("PRAGMA synchronous = NORMAL;")
                            // Keep temp B-trees in memory instead of on-disk tmp files.
                            db.execSQL("PRAGMA temp_store = MEMORY;")
                            // 4 MiB page cache (negative value = KiB). Helps large scans stay in cache.
                            db.execSQL("PRAGMA cache_size = -4000;")
                        }
                    },
                )
                .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
                .build()
    }
}
