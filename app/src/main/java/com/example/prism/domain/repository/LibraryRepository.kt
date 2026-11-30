package com.example.prism.domain.repository

import androidx.paging.PagingData
import com.example.prism.data.entity.Album
import com.example.prism.data.entity.Artist
import com.example.prism.data.entity.Song
import kotlinx.coroutines.flow.Flow

interface LibraryRepository {
    fun getSongsFlow(query: String): Flow<PagingData<Song>>
    fun getAlbumsFlow(query: String): Flow<List<Album>>
    fun getAlbumsPagingFlow(query: String): Flow<PagingData<Album>>
    fun getArtistsFlow(query: String): Flow<List<Artist>>
    fun getArtistsPagingFlow(query: String): Flow<PagingData<Artist>>
    fun getAlbumByIdFlow(id: Long): Flow<Album?>
    suspend fun getSongById(id: String?): Song?
    suspend fun getAllSongs(): List<Song>
    suspend fun getAllSongIds(): List<String>
    suspend fun getSongsByIds(ids: List<String>): List<Song>
    fun getSongsByAlbum(id: Long): Flow<List<Song>>
    fun getSongsByAlbumPaging(id: Long): Flow<PagingData<Song>>
    suspend fun getSongIdsByAlbum(id: Long): List<String>
    fun getSongsByArtist(name: String): Flow<List<Song>>
    fun getSongsByArtistPaging(name: String): Flow<PagingData<Song>>
    suspend fun getSongIdsByArtist(name: String): List<String>
    suspend fun updateSongArtwork(songId: String, artworkUri: String)
    suspend fun updateAlbumCover(albumId: Long, coverUri: String)
}
