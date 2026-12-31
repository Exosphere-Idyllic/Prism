package com.example.prism.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable data object SongList : NavKey
@Serializable data object Player : NavKey
@Serializable data object Equalizer : NavKey
@Serializable data object Settings : NavKey
@Serializable data class AlbumDetail(val albumId: Long, val albumName: String, val coverPath: String = "", val customCoverUri: String = "") : NavKey
@Serializable data class ArtistDetail(val artistName: String) : NavKey
@Serializable data class PlaylistDetail(val playlistId: Long, val playlistName: String) : NavKey
