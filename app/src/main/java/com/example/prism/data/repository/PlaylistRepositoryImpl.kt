package com.example.prism.data.repository

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.room.withTransaction
import com.example.prism.core.util.DispatcherProvider
import com.example.prism.data.db.AppDatabase
import com.example.prism.data.entity.Playlist
import com.example.prism.data.entity.Song
import com.example.prism.domain.model.PlaylistWithCount
import com.example.prism.domain.repository.PlaylistRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class PlaylistRepositoryImpl(
    private val database: AppDatabase,
    private val dispatchers: DispatcherProvider,
) : PlaylistRepository {

    companion object {
        const val FAVORITES_PLAYLIST_NAME = PlaylistRepository.FAVORITES_PLAYLIST_NAME

        private val PAGING_CONFIG = PagingConfig(
            pageSize = 40,
            initialLoadSize = 40,
            prefetchDistance = 25,
            maxSize = 400,
            enablePlaceholders = false,
        )
    }

    private val playlistDao = database.playlistDao()

    override val playlistsWithCountsFlow: Flow<List<PlaylistWithCount>> =
        playlistDao.getAllPlaylistsWithCounts()

    override fun getFavoriteSongIds(): Flow<Set<String>> =
        playlistDao.getPlaylistSongIdsFlow(PlaylistRepository.FAVORITES_PLAYLIST_NAME)
            .map { it.toSet() }
            .flowOn(dispatchers.default)

    /**
     * Toggles favorite status for [song].
     *
     * The entire read-check-write cycle runs inside a [withTransaction] block so that
     * concurrent calls cannot produce duplicate playlist rows or duplicate PlaylistSong rows.
     * [getOrCreateFavorites] uses INSERT OR IGNORE + SELECT to prevent races at the
     * playlist-creation level as well.
     */
    override suspend fun toggleFavorite(song: Song) = withContext(dispatchers.io) {
        database.withTransaction {
            val playlist = playlistDao.getOrCreatePlaylistByName(
                PlaylistRepository.FAVORITES_PLAYLIST_NAME,
                System.currentTimeMillis(),
            )
            val isFav = playlistDao.isSongInPlaylist(playlist.id, song.id)
            if (isFav) {
                playlistDao.deletePlaylistSong(playlist.id, song.id)
            } else {
                playlistDao.insertPlaylistSongAtEnd(playlist.id, song.id)
            }
        }
    }

    override suspend fun createPlaylist(name: String) = withContext(dispatchers.io) {
        val now = System.currentTimeMillis()
        playlistDao.insert(Playlist(name = name, createdAt = now, updatedAt = now))
        Unit
    }

    override suspend fun deletePlaylist(id: Long) = withContext(dispatchers.io) {
        playlistDao.deletePlaylist(id)
    }

    /**
     * Adds [songId] to [playlistId] at the next available position.
     *
     * Uses [insertPlaylistSongAtEnd] which performs `MAX(position)+1` atomically inside
     * a single SQL statement, eliminating the read-then-insert race that caused
     * duplicate position values under concurrent access.
     */
    override suspend fun addSongToPlaylist(playlistId: Long, songId: String) =
        withContext(dispatchers.io) {
            playlistDao.insertPlaylistSongAtEnd(playlistId, songId)
        }

    override suspend fun addSongsToPlaylist(playlistId: Long, songIds: List<String>) =
        withContext(dispatchers.io) {
            playlistDao.insertPlaylistSongsAtEnd(playlistId, songIds)
        }

    override suspend fun removeSongFromPlaylist(playlistId: Long, songId: String) =
        withContext(dispatchers.io) {
            playlistDao.deletePlaylistSong(playlistId, songId)
        }

    override fun getSongsForPlaylist(id: Long): Flow<List<Song>> =
        playlistDao.getSongsForPlaylist(id)

    /** Paging source for [PlaylistDetailScreen] — streams songs in position order. */
    override fun getSongsForPlaylistPaging(id: Long): Flow<PagingData<Song>> =
        Pager(config = PAGING_CONFIG) {
            playlistDao.getSongsForPlaylistPaging(id)
        }.flow

    /**
     * Returns all song IDs for a playlist in position order without loading full Song rows.
     * Used by [PlaybackManager] to build a playlist-scoped queue.
     */
    override suspend fun getSongIdsByPlaylistId(id: Long): List<String> = withContext(dispatchers.io) {
        playlistDao.getSongIdsByPlaylistId(id)
    }
}

fun isFavoritesPlaylist(name: String): Boolean =
    PlaylistRepository.isFavorites(name)
