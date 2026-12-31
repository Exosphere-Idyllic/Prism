package com.example.prism.data.repository

import android.content.Context
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.room.withTransaction
import com.example.prism.core.util.DispatcherProvider
import com.example.prism.data.artwork.ArtworkStorage
import com.example.prism.data.db.AppDatabase
import com.example.prism.data.db.search.SearchQuery
import com.example.prism.data.entity.Album
import com.example.prism.data.entity.Artist
import com.example.prism.data.entity.Song
import com.example.prism.domain.repository.LibraryRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** Shared paging config — consistent across Songs, Albums, Artists and detail screens. */
private val DEFAULT_PAGING_CONFIG = PagingConfig(
    pageSize = 40,
    initialLoadSize = 40,
    prefetchDistance = 25,
    maxSize = 400,
    enablePlaceholders = false,
)

/**
 * Implementation of [LibraryRepository] handling music library queries.
 * Follows the Single Responsibility Principle (SRP).
 */
class LibraryRepositoryImpl(
    private val database: AppDatabase,
    private val dispatchers: DispatcherProvider,
    private val context: Context? = null,
    private val artworkStorage: ArtworkStorage? = null,
    private val onArtworkChanged: () -> Unit = {},
    private val onSongArtworkUpdated: (songId: String) -> Unit = {},
    private val onAlbumCoverUpdated: (albumId: Long) -> Unit = {},
    private val onOldArtworkReplaced: (oldUri: String) -> Unit = {},
) : LibraryRepository {

    private val songDao = database.songDao()
    private val albumDao = database.albumDao()
    private val artistDao = database.artistDao()

    override suspend fun getSongById(id: String?): Song? = withContext(dispatchers.io) {
        if (id == null) return@withContext null
        songDao.getSongByIdSync(id)
    }

    override suspend fun getAllSongs(): List<Song> = withContext(dispatchers.io) {
        songDao.getAllSongs()
    }

    override suspend fun getAllSongIds(): List<String> = withContext(dispatchers.io) {
        songDao.getAllSongIds()
    }

    override suspend fun getSongsByIds(ids: List<String>): List<Song> = withContext(dispatchers.io) {
        if (ids.isEmpty()) return@withContext emptyList()
        val songs = if (ids.size <= 500) {
            songDao.getSongsByIds(ids)
        } else {
            ids.chunked(500).flatMap { chunk -> songDao.getSongsByIds(chunk) }
        }
        val songMap = songs.associateBy { it.id }
        ids.mapNotNull { songMap[it] }
    }

    override fun getSongsFlow(query: String): Flow<PagingData<Song>> {
        return Pager(config = DEFAULT_PAGING_CONFIG) {
            // minLength = 1: "r" → "r*", Spotify-style prefix matching.
            // Empty query → getAllSongsPaging (no filter).
            val ftsQuery = if (query.isNotEmpty()) SearchQuery.toFtsMatch(query, minLength = 1) else null
            if (ftsQuery != null) songDao.searchSongsFts(ftsQuery)
            else songDao.getAllSongsPaging()
        }.flow
    }

    // ── Albums ───────────────────────────────────────────────────────────────

    override fun getAlbumsFlow(query: String): Flow<List<Album>> {
        val ftsQuery = if (query.isNotEmpty()) SearchQuery.toFtsMatch(query, minLength = 1) else null
        return if (ftsQuery != null) albumDao.searchAlbumsFts(ftsQuery)
        else albumDao.getAllAlbums()
    }

    override fun getAlbumsPagingFlow(query: String): Flow<PagingData<Album>> {
        return Pager(config = DEFAULT_PAGING_CONFIG) {
            val ftsQuery = if (query.isNotEmpty()) SearchQuery.toFtsMatch(query, minLength = 1) else null
            if (ftsQuery != null) albumDao.searchAlbumsFtsPaging(ftsQuery)
            else albumDao.getAllAlbumsPaging()
        }.flow
    }

    override fun getAlbumByIdFlow(id: Long): Flow<Album?> = albumDao.getAlbumByIdFlow(id)

    // ── Artists ──────────────────────────────────────────────────────────────

    override fun getArtistsFlow(query: String): Flow<List<Artist>> {
        val ftsQuery = if (query.isNotEmpty()) SearchQuery.toFtsMatch(query, minLength = 1) else null
        return if (ftsQuery != null) artistDao.searchArtistsFts(ftsQuery)
        else artistDao.getAllArtists()
    }

    override fun getArtistsPagingFlow(query: String): Flow<PagingData<Artist>> {
        return Pager(config = DEFAULT_PAGING_CONFIG) {
            val ftsQuery = if (query.isNotEmpty()) SearchQuery.toFtsMatch(query, minLength = 1) else null
            if (ftsQuery != null) artistDao.searchArtistsFtsPaging(ftsQuery)
            else artistDao.getAllArtistsPaging()
        }.flow
    }

    // ── Album / Artist detail ────────────────────────────────────────────────

    override fun getSongsByAlbum(id: Long): Flow<List<Song>> = songDao.getSongsByAlbum(id)

    override fun getSongsByAlbumPaging(id: Long): Flow<PagingData<Song>> {
        return Pager(config = DEFAULT_PAGING_CONFIG) {
            songDao.getSongsByAlbumPaging(id)
        }.flow
    }

    override suspend fun getSongIdsByAlbum(id: Long): List<String> = withContext(dispatchers.io) {
        songDao.getSongIdsByAlbum(id)
    }

    override fun getSongsByArtist(name: String): Flow<List<Song>> = songDao.getSongsByArtist(name)

    override fun getSongsByArtistPaging(name: String): Flow<PagingData<Song>> {
        return Pager(config = DEFAULT_PAGING_CONFIG) {
            songDao.getSongsByArtistPaging(name)
        }.flow
    }

    override suspend fun getSongIdsByArtist(name: String): List<String> = withContext(dispatchers.io) {
        songDao.getSongIdsByArtist(name)
    }

    // ── Artwork updates ──────────────────────────────────────────────────────

    override suspend fun updateSongArtwork(songId: String, artworkUri: String) = withContext(dispatchers.io) {
        val normalizedUri = if (context != null && artworkStorage != null) {
            artworkStorage.normalizeAndValidateCustomUri(context, artworkUri)
        } else {
            artworkUri.trim()
        }
        val oldUri = database.withTransaction {
            val prev = songDao.getCustomArtworkUri(songId)
            songDao.updateCustomArtworkUri(songId, normalizedUri)
            prev
        }
        onArtworkChanged()
        onSongArtworkUpdated(songId)
        if (!oldUri.isNullOrEmpty() && oldUri != normalizedUri) {
            onOldArtworkReplaced(oldUri)
        }
    }

    override suspend fun updateAlbumCover(albumId: Long, coverUri: String) = withContext(dispatchers.io) {
        val normalizedUri = if (context != null && artworkStorage != null) {
            artworkStorage.normalizeAndValidateCustomUri(context, coverUri)
        } else {
            coverUri.trim()
        }
        val oldUri = database.withTransaction {
            val prev = albumDao.getCustomCoverUri(albumId)
            albumDao.updateCustomCoverUri(albumId, normalizedUri)
            prev
        }
        onArtworkChanged()
        onAlbumCoverUpdated(albumId)
        if (!oldUri.isNullOrEmpty() && oldUri != normalizedUri) {
            onOldArtworkReplaced(oldUri)
        }
    }
}
