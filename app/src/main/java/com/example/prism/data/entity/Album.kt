package com.example.prism.data.entity

import androidx.compose.runtime.Immutable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Immutable
@Entity(
    tableName = "albums",
    indices = [
        Index(value = ["albumName"]),
        // Covering index for getAllCustomCoverUris() — avoids full scan with != '' filter
        Index(value = ["customCoverUri"]),
    ]
)
data class Album(
    @PrimaryKey val id: Long,
    val albumName: String,
    val artist: String,
    val coverPath: String,
    val songCount: Int,
    val customCoverUri: String = "",
    /** URI of one representative song for this album, used by [AlbumArtFetcher] to avoid
     *  an N+1 MediaStore lookup per album. Populated during sync and kept up to date. */
    @ColumnInfo(defaultValue = "''")
    val representativeMediaUri: String = "",
)
