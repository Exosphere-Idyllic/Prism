package com.example.prism.domain.repository

import androidx.paging.PagingData
import com.example.prism.domain.model.PlaylistWithCount
import com.example.prism.data.entity.Song
import kotlinx.coroutines.flow.Flow

interface PlaylistRepository {
    companion object {
        const val FAVORITES_PLAYLIST_NAME = "Favorites"

        fun isFavorites(name: String): Boolean =
            name.equals(FAVORITES_PLAYLIST_NAME, ignoreCase = true)
    }

    val playlistsWithCountsFlow: Flow<List<PlaylistWithCount>>
    fun getFavoriteSongIds(): Flow<Set<String>>
    suspend fun toggleFavorite(song: Song)
    suspend fun createPlaylist(name: String)
    suspend fun deletePlaylist(id: Long)
    suspend fun addSongToPlaylist(playlistId: Long, songId: String)
    suspend fun addSongsToPlaylist(playlistId: Long, songIds: List<String>)
    suspend fun removeSongFromPlaylist(playlistId: Long, songId: String)
    fun getSongsForPlaylist(id: Long): Flow<List<Song>>
    fun getSongsForPlaylistPaging(id: Long): Flow<PagingData<Song>>
    suspend fun getSongIdsByPlaylistId(id: Long): List<String>
}
