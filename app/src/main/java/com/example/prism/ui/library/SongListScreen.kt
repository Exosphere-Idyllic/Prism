package com.example.prism.ui.library

import android.Manifest
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import com.example.prism.R
import com.example.prism.data.entity.Album
import com.example.prism.data.entity.Artist
import com.example.prism.data.entity.Song
import com.example.prism.domain.model.PlaylistWithCount
import com.example.prism.ui.components.EditArtworkDialog
import com.example.prism.ui.components.EmptyLibrary
import com.example.prism.ui.components.MiniPlayer
import com.example.prism.ui.components.NoSearchResults
import com.example.prism.ui.components.PermissionRequest
import com.example.prism.ui.components.SearchBar
import com.example.prism.ui.components.SongList
import com.example.prism.ui.components.SongListItem
import com.example.prism.ui.components.SongListShimmer
import com.example.prism.ui.components.rememberDefaultCoverPainters
import com.example.prism.ui.components.rememberSongListItemLabels
import com.example.prism.ui.player.PlaybackViewModel
import com.example.prism.ui.player.components.SongDetailsSheet
import com.example.prism.ui.playlist.AddToPlaylistDialog
import com.example.prism.ui.playlist.CreatePlaylistDialog
import com.example.prism.ui.theme.AppAccent
import com.example.prism.ui.theme.AppBackgroundBrush
import com.example.prism.ui.theme.AppTextPrimary
import com.example.prism.ui.theme.AppTextSecondary
import com.example.prism.ui.theme.PrismTheme
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.coroutines.flow.StateFlow

enum class LibraryTab(@param:StringRes val titleRes: Int) {
    Biblioteca(R.string.tab_library),
    Albumes(R.string.tab_albums),
    Playlists(R.string.tab_playlists),
    Artistas(R.string.tab_artists),
}

@Composable
fun SongListScreen(
    playbackViewModel: PlaybackViewModel,
    libraryViewModel: LibraryViewModel,
    onNavigateToPlayer: () -> Unit,
    onNavigateToAlbum: (Long, String, String, String) -> Unit,
    onNavigateToArtist: (String) -> Unit,
    onNavigateToPlaylist: (Long, String) -> Unit,
    onNavigateToSettings: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val songsListState = rememberLazyListState()
    val albumsGridState = rememberLazyGridState()
    val playlistsListState = rememberLazyListState()
    val artistsListState = rememberLazyListState()

    var selectedTab by remember { mutableStateOf(LibraryTab.Biblioteca) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var songToAddToPlaylist by remember { mutableStateOf<Song?>(null) }
    var songToEditArtwork by remember { mutableStateOf<Song?>(null) }
    var songForDetails by remember { mutableStateOf<Song?>(null) }

    // Clear the search query on tab switch without subscribing SongListScreen root to searchQuery.
    LaunchedEffect(selectedTab) {
        if (libraryViewModel.searchQuery.value.isNotEmpty()) {
            libraryViewModel.setSearchQuery("")
        }
    }

    val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, permission) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        )
    }

    LifecycleResumeEffect(permission) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            permission
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted != hasPermission) {
            hasPermission = granted
            if (granted) libraryViewModel.loadLocalSongs()
        }
        onPauseOrDispose { }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
        if (granted) libraryViewModel.loadLocalSongs()
    }

    val currentOnNavigateToPlayer by rememberUpdatedState(onNavigateToPlayer)
    val onSongSelected: (Song) -> Unit = remember(playbackViewModel) {
        { song: Song ->
            playbackViewModel.playSong(song)
            currentOnNavigateToPlayer()
        }
    }
    val onFavoriteToggle = remember(libraryViewModel) {
        { song: Song -> libraryViewModel.toggleFavorite(song) }
    }
    val onAddToPlaylist = remember {
        { song: Song -> songToAddToPlaylist = song }
    }
    val onEditArtwork = remember {
        { song: Song -> songToEditArtwork = song }
    }
    val onShowDetails = remember(playbackViewModel) {
        { song: Song ->
            songForDetails = song
            playbackViewModel.loadSongDetails(song)
        }
    }
    val onSearchQueryChange = remember(libraryViewModel) {
        { query: String -> libraryViewModel.setSearchQuery(query) }
    }
    val onDeletePlaylist = remember(libraryViewModel) {
        { id: Long -> libraryViewModel.deletePlaylist(id) }
    }
    val onCreatePlaylistClick = remember { { showCreateDialog = true } }
    val onRequestPermission = remember(permissionLauncher, permission) {
        { permissionLauncher.launch(permission) }
    }

    // Collect paging streams at screen scope so paging keeps its state across quick tab switches,
    // while keeping high-churn playback/search/count states scoped to individual slots below.
    val lazySongs = libraryViewModel.songsFlow.collectAsLazyPagingItems()
    val lazyAlbums = libraryViewModel.albumsPagingFlow.collectAsLazyPagingItems()
    val lazyArtists = libraryViewModel.artistsPagingFlow.collectAsLazyPagingItems()

    Box(modifier = modifier.fillMaxSize()) {
        SongListScaffold(
            selectedTab = selectedTab,
            onSelectTab = { selectedTab = it },
            hasPermission = hasPermission,
            onRequestPermission = onRequestPermission,
            headerContent = {
                val totalSongs by libraryViewModel.totalSongsCount.collectAsStateWithLifecycle()
                LibraryHeader(
                    totalSongs = totalSongs,
                    onSettingsClick = onNavigateToSettings,
                )
            },
            searchBarContent = {
                val searchQuery by libraryViewModel.searchQuery.collectAsStateWithLifecycle()
                SearchBar(
                    query = searchQuery,
                    onQueryChange = onSearchQueryChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .padding(bottom = 12.dp),
                )
            },
            miniPlayerContent = {
                val currentSong by playbackViewModel.currentSong.collectAsStateWithLifecycle()
                val isPlaying by playbackViewModel.isPlayingState.collectAsStateWithLifecycle()
                val onPlayPauseToggle = remember(playbackViewModel) {
                    { playbackViewModel.togglePlayPause() }
                }
                currentSong?.let { miniPlayerSong ->
                    MiniPlayer(
                        song = miniPlayerSong,
                        isPlaying = isPlaying,
                        progressStateFlow = playbackViewModel.progressState,
                        onPlayPauseToggle = onPlayPauseToggle,
                        onOpenPlayer = currentOnNavigateToPlayer,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            },
            tabContent = { activeTab ->
                when (activeTab) {
                    LibraryTab.Biblioteca -> {
                        val currentSong by playbackViewModel.currentSong.collectAsStateWithLifecycle()
                        val isPlaying by playbackViewModel.isPlayingState.collectAsStateWithLifecycle()
                        val isLoading by libraryViewModel.isLoading.collectAsStateWithLifecycle()
                        val searchQuery by libraryViewModel.searchQuery.collectAsStateWithLifecycle()
                        val favoriteSongIds by libraryViewModel.favoriteSongIds.collectAsStateWithLifecycle(persistentSetOf())

                        SongsTabContent(
                            lazySongs = lazySongs,
                            isLoading = isLoading,
                            isSearchActive = searchQuery.isNotEmpty(),
                            searchQuery = searchQuery,
                            currentSong = currentSong,
                            isPlaying = isPlaying,
                            favoriteSongIds = favoriteSongIds,
                            onSongSelected = onSongSelected,
                            onFavoriteToggle = onFavoriteToggle,
                            onAddToPlaylist = onAddToPlaylist,
                            onEditArtwork = onEditArtwork,
                            onShowDetails = onShowDetails,
                            listState = songsListState,
                        )
                    }
                    LibraryTab.Albumes -> {
                        val isLoading by libraryViewModel.isLoading.collectAsStateWithLifecycle()
                        AlbumsTabContent(
                            albums = lazyAlbums,
                            isLoading = isLoading,
                            gridState = albumsGridState,
                            onNavigateToAlbum = onNavigateToAlbum,
                        )
                    }
                    LibraryTab.Playlists -> {
                        val playlists by libraryViewModel.playlistsWithCountsFlow.collectAsStateWithLifecycle(persistentListOf())
                        PlaylistsTabContent(
                            playlists = playlists,
                            listState = playlistsListState,
                            onCreatePlaylistClick = onCreatePlaylistClick,
                            onNavigateToPlaylist = onNavigateToPlaylist,
                            onDeletePlaylist = onDeletePlaylist,
                        )
                    }
                    LibraryTab.Artistas -> {
                        val isLoading by libraryViewModel.isLoading.collectAsStateWithLifecycle()
                        ArtistsTabContent(
                            artists = lazyArtists,
                            isLoading = isLoading,
                            listState = artistsListState,
                            onNavigateToArtist = onNavigateToArtist,
                        )
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        // ── Dialogs ───────────────────────────────
        if (showCreateDialog) {
            CreatePlaylistDialog(
                onCreate = { libraryViewModel.createPlaylist(it) },
                onDismiss = { showCreateDialog = false }
            )
        }
        songToAddToPlaylist?.let { song ->
            val playlists by libraryViewModel.playlistsWithCountsFlow.collectAsStateWithLifecycle(persistentListOf())
            AddToPlaylistDialog(
                song = song,
                playlists = playlists,
                onSelectPlaylist = { playlistId -> libraryViewModel.addSongToPlaylist(playlistId, song.id) },
                onDismiss = { songToAddToPlaylist = null },
            )
        }
        songToEditArtwork?.let { song ->
            EditArtworkDialog(
                title = song.title,
                currentCustomUri = song.customArtworkUri,
                onSave = { uri ->
                    // Old internal file cleanup runs non-cancellably inside LibraryRepositoryImpl
                    libraryViewModel.updateSongArtwork(song.id, uri)
                },
                onDismiss = { songToEditArtwork = null }
            )
        }
        songForDetails?.let {
            val details by playbackViewModel.selectedSongDetails.collectAsStateWithLifecycle()
            val isLoadingDetails by playbackViewModel.isLoadingDetails.collectAsStateWithLifecycle()
            SongDetailsSheet(
                details = details,
                isLoading = isLoadingDetails,
                onDismiss = {
                    songForDetails = null
                    playbackViewModel.clearSongDetails()
                },
            )
        }
    }
}

@Composable
fun SongListScaffold(
    selectedTab: LibraryTab,
    onSelectTab: (LibraryTab) -> Unit,
    hasPermission: Boolean,
    onRequestPermission: () -> Unit,
    headerContent: @Composable () -> Unit,
    searchBarContent: @Composable () -> Unit,
    miniPlayerContent: @Composable BoxScope.() -> Unit,
    tabContent: @Composable (LibraryTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(brush = AppBackgroundBrush)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding()
        ) {
            headerContent()
            searchBarContent()
            LibraryTabRow(
                selectedTab = selectedTab,
                onSelectTab = onSelectTab,
            )

            if (!hasPermission) {
                PermissionRequest(
                    onRequestPermission = onRequestPermission,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            } else {
                Box(modifier = Modifier.weight(1f)) {
                    tabContent(selectedTab)
                }
            }
        }

        miniPlayerContent()
    }
}

@Composable
fun LibraryHeader(
    totalSongs: Int,
    modifier: Modifier = Modifier,
    onSettingsClick: (() -> Unit)? = null,
) {
    val colors = PrismTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(top = 20.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.app_name),
                color = colors.textPrimary,
                fontSize = 28.sp,
                fontWeight = FontWeight.ExtraBold,
            )
            if (totalSongs > 0) {
                Text(
                    text = pluralStringResource(R.plurals.songs_count, totalSongs, totalSongs),
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                )
            }
        }
        if (onSettingsClick != null) {
            com.example.prism.ui.components.PrismCircleIconButton(
                icon = Icons.Default.Settings,
                contentDescription = stringResource(R.string.cd_settings),
                onClick = onSettingsClick,
                containerColor = colors.surface2,
                iconTint = colors.textPrimary,
            )
        }
    }
}

@Composable
private fun LibraryTabRow(
    selectedTab: LibraryTab,
    onSelectTab: (LibraryTab) -> Unit,
) {
    SecondaryScrollableTabRow(
        selectedTabIndex = selectedTab.ordinal,
        containerColor = Color.Transparent,
        contentColor = AppTextPrimary,
        edgePadding = 24.dp,
        divider = {},
        indicator = {
            TabRowDefaults.SecondaryIndicator(
                Modifier.tabIndicatorOffset(selectedTab.ordinal),
                color = AppAccent,
                height = 2.dp
            )
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
    ) {
        LibraryTab.entries.forEach { tab ->
            val onClick = remember(tab, onSelectTab) { { onSelectTab(tab) } }
            Tab(
                selected = selectedTab == tab,
                onClick = onClick,
                text = {
                    Text(
                        text = stringResource(tab.titleRes),
                        fontWeight = if (selectedTab == tab) FontWeight.SemiBold else FontWeight.Normal,
                        fontSize = 14.sp,
                    )
                },
                selectedContentColor = AppTextPrimary,
                unselectedContentColor = AppTextSecondary
            )
        }
    }
}

@Composable
private fun SongsTabContent(
    lazySongs: LazyPagingItems<Song>,
    isLoading: Boolean,
    isSearchActive: Boolean,
    searchQuery: String,
    currentSong: Song?,
    isPlaying: Boolean,
    favoriteSongIds: kotlinx.collections.immutable.ImmutableSet<String>,
    onSongSelected: (Song) -> Unit,
    onFavoriteToggle: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onEditArtwork: (Song) -> Unit,
    onShowDetails: (Song) -> Unit,
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    // Only show the full shimmer skeleton when there are no items yet (initial DB load).
    val isSongsLoading = lazySongs.itemCount == 0 &&
        (lazySongs.loadState.refresh is LoadState.Loading || isLoading)
    if (isSongsLoading) {
        SongListShimmer(modifier = modifier.fillMaxSize())
    } else if (lazySongs.itemCount == 0) {
        if (!isSearchActive) {
            EmptyLibrary(modifier = modifier.fillMaxSize())
        } else {
            NoSearchResults(query = searchQuery, modifier = modifier.fillMaxSize())
        }
    } else {
        if (!LocalInspectionMode.current) {
            val activity = LocalContext.current as? ComponentActivity
            var hasReportedDrawn by remember { mutableStateOf(false) }
            if (!hasReportedDrawn) {
                LaunchedEffect(Unit) {
                    activity?.reportFullyDrawn()
                    hasReportedDrawn = true
                }
            }
        }
        SongList(
            songs = lazySongs,
            currentSong = currentSong,
            isPlaying = isPlaying,
            favoriteSongIds = favoriteSongIds,
            onSongSelected = onSongSelected,
            onFavoriteToggle = onFavoriteToggle,
            onAddToPlaylist = onAddToPlaylist,
            onEditArtwork = onEditArtwork,
            onShowDetails = onShowDetails,
            listState = listState,
            modifier = modifier,
        )
    }
}

@Composable
private fun AlbumsTabContent(
    albums: LazyPagingItems<Album>,
    isLoading: Boolean,
    gridState: LazyGridState,
    onNavigateToAlbum: (Long, String, String, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isAlbumsLoading = albums.itemCount == 0 &&
        (albums.loadState.refresh is LoadState.Loading || isLoading)
    val defaultCoverPainters = rememberDefaultCoverPainters()
    if (isAlbumsLoading) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = AppAccent)
        }
    } else if (albums.itemCount == 0) {
        EmptyLibrary(modifier = modifier.fillMaxSize())
    } else {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            state = gridState,
            contentPadding = PaddingValues(start = 24.dp, top = 8.dp, end = 24.dp, bottom = 100.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = modifier.fillMaxSize(),
        ) {
            items(
                count = albums.itemCount,
                key = albums.itemKey { it.id },
                contentType = albums.itemContentType { "album" },
            ) { index ->
                val album = albums[index] ?: return@items
                val onClick = remember(album.id, album.albumName, album.coverPath, album.customCoverUri, onNavigateToAlbum) {
                    { onNavigateToAlbum(album.id, album.albumName, album.coverPath, album.customCoverUri) }
                }
                AlbumGridItem(
                    album = album,
                    defaultCoverPainters = defaultCoverPainters,
                    onClick = onClick,
                )
            }
        }
    }
}

// TODO: paginate if dataset > 500 playlists.
@Composable
private fun PlaylistsTabContent(
    playlists: ImmutableList<PlaylistWithCount>,
    listState: LazyListState,
    onCreatePlaylistClick: () -> Unit,
    onNavigateToPlaylist: (Long, String) -> Unit,
    onDeletePlaylist: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.End
        ) {
            Button(
                onClick = onCreatePlaylistClick,
                colors = ButtonDefaults.buttonColors(containerColor = AppAccent),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.new_playlist_title), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }

        if (playlists.isEmpty()) {
            EmptyLibrary(modifier = Modifier.weight(1f).fillMaxWidth())
        } else {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(start = 24.dp, top = 8.dp, end = 24.dp, bottom = 100.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f).fillMaxWidth()
            ) {
                items(
                    items = playlists,
                    key = { it.id },
                    contentType = { "playlist" }
                ) { playlist ->
                    val onClick = remember(playlist.id, playlist.name, onNavigateToPlaylist) {
                        { onNavigateToPlaylist(playlist.id, playlist.name) }
                    }
                    val onDelete = remember(playlist.id, onDeletePlaylist) {
                        { onDeletePlaylist(playlist.id) }
                    }
                    PlaylistListItem(
                        playlist = playlist,
                        onClick = onClick,
                        onDelete = onDelete,
                    )
                }
            }
        }
    }
}

@Composable
private fun ArtistsTabContent(
    artists: LazyPagingItems<Artist>,
    isLoading: Boolean,
    listState: LazyListState,
    onNavigateToArtist: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isArtistsLoading = artists.itemCount == 0 &&
        (artists.loadState.refresh is LoadState.Loading || isLoading)
    if (isArtistsLoading) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = AppAccent)
        }
    } else if (artists.itemCount == 0) {
        EmptyLibrary(modifier = modifier.fillMaxSize())
    } else {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(start = 24.dp, top = 8.dp, end = 24.dp, bottom = 100.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = modifier.fillMaxSize()
        ) {
            items(
                count = artists.itemCount,
                key = artists.itemKey { it.name },
                contentType = artists.itemContentType { "artist" },
            ) { index ->
                val artist = artists[index] ?: return@items
                val onClick = remember(artist.name, onNavigateToArtist) {
                    { onNavigateToArtist(artist.name) }
                }
                ArtistListItem(artist = artist, onClick = onClick)
            }
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF0A0A0F, widthDp = 390, heightDp = 844)
@Composable
private fun SongListScreenPreview() {
    val sampleSongs = remember {
        persistentListOf(
            Song("1", "Midnight City", "M83", "Hurry Up, We're Dreaming", 1L, "", "", 243_000L, 0L),
            Song("2", "Let It Happen", "Tame Impala", "Currents", 2L, "", "", 467_000L, 0L),
            Song("3", "Instant Crush", "Daft Punk", "RAM", 3L, "", "", 337_000L, 0L),
        )
    }
    PrismTheme {
        SongListScaffold(
            selectedTab = LibraryTab.Biblioteca,
            onSelectTab = {},
            hasPermission = true,
            onRequestPermission = {},
            headerContent = { LibraryHeader(totalSongs = 128) },
            searchBarContent = {
                SearchBar(
                    query = "",
                    onQueryChange = {},
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .padding(bottom = 12.dp),
                )
            },
            miniPlayerContent = {
                MiniPlayer(
                    song = sampleSongs.first(),
                    isPlaying = true,
                    progressFraction = { 0.38f },
                    onPlayPauseToggle = {},
                    onOpenPlayer = {},
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                )
            },
            tabContent = {
                val painters = rememberDefaultCoverPainters()
                val labels = rememberSongListItemLabels()
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 100.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(sampleSongs, key = { it.id }) { song ->
                        SongListItem(
                            song = song,
                            isSelected = song.id == "1",
                            isCurrentPlaying = song.id == "1",
                            isFavorite = song.id != "3",
                            onSongSelected = {},
                            onFavoriteToggle = {},
                            defaultCoverPainters = painters,
                            labels = labels,
                        )
                    }
                }
            },
        )
    }
}
