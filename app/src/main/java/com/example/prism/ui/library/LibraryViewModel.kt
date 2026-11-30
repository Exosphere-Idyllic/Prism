package com.example.prism.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.example.prism.core.util.DefaultDispatcherProvider
import com.example.prism.core.util.DispatcherProvider
import com.example.prism.data.entity.Album
import com.example.prism.data.entity.Artist
import com.example.prism.data.entity.Song
import com.example.prism.domain.repository.LibraryRepository
import com.example.prism.domain.repository.PlaylistRepository
import com.example.prism.domain.repository.ScannerRepository
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * ViewModel for the music library screens (Songs, Albums, Artists, Playlists).
 * Adheres to the Interface Segregation Principle (ISP) by depending on fine-grained
 * repositories ([LibraryRepository], [PlaylistRepository], [ScannerRepository]) rather
 * than a monolithic God interface.
 */
class LibraryViewModel(
    private val libraryRepository: LibraryRepository,
    private val playlistRepository: PlaylistRepository,
    private val scannerRepository: ScannerRepository,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider(),
) : ViewModel() {

    val isLoading = scannerRepository.isLoading
    val totalSongsCount = scannerRepository.totalSongsCount

    private val _searchQuery = MutableStateFlow("")
    val searchQuery = _searchQuery.asStateFlow()

    private fun searchDebounce(query: String): Long = if (query.isEmpty()) 0L else 300L

    // ── Songs (Paging 3) ─────────────────────────────────────────────────────

    @OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.FlowPreview::class)
    val songsFlow: Flow<PagingData<Song>> = _searchQuery
        .debounce(::searchDebounce)
        .flatMapLatest { query ->
            libraryRepository.getSongsFlow(query)
        }
        .cachedIn(viewModelScope)

    // ── Albums (Paging 3) ────────────────────────────────────────────────────

    /**
     * Albums as a [PagingData] stream for [AlbumsTab].
     * Replaces the former [StateFlow<ImmutableList<Album>>] to handle libraries with
     * thousands of albums without loading all into memory at once.
     */
    @OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.FlowPreview::class)
    val albumsPagingFlow: Flow<PagingData<Album>> = _searchQuery
        .debounce(::searchDebounce)
        .flatMapLatest { query ->
            libraryRepository.getAlbumsPagingFlow(query)
        }
        .cachedIn(viewModelScope)

    // ── Artists (Paging 3) ───────────────────────────────────────────────────

    /**
     * Artists as a [PagingData] stream for [ArtistsTab].
     */
    @OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.FlowPreview::class)
    val artistsPagingFlow: Flow<PagingData<Artist>> = _searchQuery
        .debounce(::searchDebounce)
        .flatMapLatest { query ->
            libraryRepository.getArtistsPagingFlow(query)
        }
        .cachedIn(viewModelScope)

    // ── Playlists (Flow<List> — no paging; < 30 items in 99% of users) ──────

    // TODO: paginate if dataset > 500 playlists.
    val playlistsWithCountsFlow = playlistRepository.playlistsWithCountsFlow
        .map { it.toImmutableList() }
        .flowOn(dispatchers.default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), persistentListOf())

    val favoriteSongIds: StateFlow<ImmutableSet<String>> = playlistRepository.getFavoriteSongIds()
        .map { it.toImmutableSet() }
        .flowOn(dispatchers.default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), persistentSetOf())

    // The scanner repository is a singleton managed by MainApplication — we do NOT call
    // startObserving() or stopObserving() here to avoid conflicting lifecycle management.

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun toggleFavorite(song: Song) {
        viewModelScope.launch(dispatchers.io) { playlistRepository.toggleFavorite(song) }
    }

    fun createPlaylist(name: String) {
        viewModelScope.launch(dispatchers.io) { playlistRepository.createPlaylist(name) }
    }

    fun deletePlaylist(id: Long) {
        viewModelScope.launch(dispatchers.io) { playlistRepository.deletePlaylist(id) }
    }

    fun addSongToPlaylist(playlistId: Long, songId: String) {
        viewModelScope.launch(dispatchers.io) { playlistRepository.addSongToPlaylist(playlistId, songId) }
    }

    fun removeSongFromPlaylist(playlistId: Long, songId: String) {
        viewModelScope.launch(dispatchers.io) { playlistRepository.removeSongFromPlaylist(playlistId, songId) }
    }

    // ── Detail-screen data sources ───────────────────────────────────────────

    fun getSongsForPlaylist(id: Long) = playlistRepository.getSongsForPlaylist(id)

    /** Paging source for [PlaylistDetailScreen]. */
    fun getSongsForPlaylistPaging(id: Long) = playlistRepository.getSongsForPlaylistPaging(id)
        .cachedIn(viewModelScope)

    /** Flow<List> kept for backward-compat callers (e.g. small PlaylistsTab interactions). */
    fun getSongsByAlbum(id: Long) = libraryRepository.getSongsByAlbum(id)

    /** Paging source for [AlbumDetailScreen]. */
    fun getSongsByAlbumPaging(id: Long) = libraryRepository.getSongsByAlbumPaging(id)
        .cachedIn(viewModelScope)

    fun getSongsByArtist(name: String) = libraryRepository.getSongsByArtist(name)

    /** Paging source for [ArtistDetailScreen]. */
    fun getSongsByArtistPaging(name: String) = libraryRepository.getSongsByArtistPaging(name)
        .cachedIn(viewModelScope)

    /**
     * Live [Album] flow for a single ID — reacts to cover-art and metadata updates
     * directly from Room rather than scanning an in-memory list.
     */
    fun getAlbumByIdFlow(id: Long): Flow<Album?> = libraryRepository.getAlbumByIdFlow(id)

    // ── Artwork updates ──────────────────────────────────────────────────────

    fun updateSongArtwork(songId: String, artworkUri: String) {
        viewModelScope.launch(dispatchers.io) {
            libraryRepository.updateSongArtwork(songId, artworkUri)
        }
    }

    fun updateAlbumCover(albumId: Long, coverUri: String) {
        viewModelScope.launch(dispatchers.io) {
            libraryRepository.updateAlbumCover(albumId, coverUri)
        }
    }

    fun loadLocalSongs() {
        scannerRepository.triggerScan()
    }
}
