package com.example.prism.data.entity

import androidx.compose.runtime.Immutable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Immutable
@Entity(
    tableName = "songs",
    indices = [
        // Covering index for ORDER BY title (songs tab, all-library paging)
        Index(value = ["title", "id"]),
        // Covering index for getSongsSyncInfo() — eliminates full-table scan on 12-col Song rows
        Index(value = ["dateModified", "id"]),
        // Covering index for album detail ORDER BY track, title + getSongIdsByAlbum()
        Index(value = ["albumId", "track", "title", "id"]),
        // Covering index for artist detail ORDER BY title + getSongIdsByArtist()
        Index(value = ["artist", "title", "id"]),
        // Covering index used by artist aggregate GROUP BY artist (songCount + albumCount in 1 pass)
        Index(value = ["artist", "albumId"]),
        // Covering index for getAllCustomArtworkUris() — avoids full-table scan with != '' filter
        Index(value = ["customArtworkUri"]),
    ]
)
data class Song(
    @PrimaryKey val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long,
    val mediaUri: String,
    val artworkUri: String,
    val duration: Long,
    val dateModified: Long,
    val track: Int = 0,
    val customArtworkUri: String = "",
    @ColumnInfo(defaultValue = "''")
    val customLyricsUri: String = ""
)
