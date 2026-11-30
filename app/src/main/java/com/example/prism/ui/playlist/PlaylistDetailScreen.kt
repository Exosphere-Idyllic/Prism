package com.example.prism.ui.playlist

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import com.example.prism.R
import com.example.prism.data.entity.Song
import com.example.prism.domain.repository.PlaylistRepository
import com.example.prism.player.PlaybackQueueSource
import com.example.prism.ui.components.DetailHeroHeader
import com.example.prism.ui.components.DetailSongList
import com.example.prism.ui.components.DetailTopBar
import com.example.prism.ui.library.LibraryViewModel
import com.example.prism.ui.player.PlaybackViewModel
import com.example.prism.ui.theme.AppAccentBg
import com.example.prism.ui.theme.AppAccentSoft
import com.example.prism.ui.theme.AppBackgroundBrush
import com.example.prism.ui.theme.AppDeleteTint
import com.example.prism.ui.theme.PrismTheme
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList

@Composable
fun PlaylistDetailScreen(
    playlistId: Long,
    playlistName: String,
    playbackViewModel: PlaybackViewModel,
    libraryViewModel: LibraryViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lazySongs = remember(playlistId) { libraryViewModel.getSongsForPlaylistPaging(playlistId) }
        .collectAsLazyPagingItems()
    val favoriteSongIds by libraryViewModel.favoriteSongIds.collectAsStateWithLifecycle()
    val currentSong by playbackViewModel.currentSong.collectAsStateWithLifecycle()
    val isPlaying by playbackViewModel.isPlayingState.collectAsStateWithLifecycle()

    val onPlayAll = remember(playlistId, lazySongs, playbackViewModel) {
        {
            val firstSong = if (lazySongs.itemCount > 0) lazySongs.peek(0) else null
            if (firstSong != null) {
                playbackViewModel.playSong(firstSong, PlaybackQueueSource.Playlist(playlistId))
            }
        }
    }
    val onPlaySong = remember(playlistId, playbackViewModel) {
        { song: Song -> playbackViewModel.playSong(song, PlaybackQueueSource.Playlist(playlistId)) }
    }
    val onToggleFavorite = remember(libraryViewModel) {
        { song: Song -> libraryViewModel.toggleFavorite(song) }
    }
    val onRemoveSong = remember(playlistId, libraryViewModel) {
        { song: Song -> libraryViewModel.removeSongFromPlaylist(playlistId, song.id) }
    }

    PlaylistDetailContent(
        playlistName = playlistName,
        songs = lazySongs,
        currentSongId = currentSong?.id,
        isPlaying = isPlaying,
        favoriteSongIds = favoriteSongIds,
        onBack = onBack,
        onPlayAll = onPlayAll,
        onPlaySong = onPlaySong,
        onToggleFavorite = onToggleFavorite,
        onRemoveSong = onRemoveSong,
        modifier = modifier,
    )
}

@Composable
fun PlaylistDetailContent(
    playlistName: String,
    songs: LazyPagingItems<Song>,
    currentSongId: String?,
    isPlaying: Boolean,
    favoriteSongIds: ImmutableSet<String>,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onPlaySong: (Song) -> Unit,
    onToggleFavorite: (Song) -> Unit,
    onRemoveSong: (Song) -> Unit,
    modifier: Modifier = Modifier,
) {
    val displayName = if (PlaylistRepository.isFavorites(playlistName)) {
        stringResource(R.string.playlist_favorites)
    } else {
        playlistName
    }
    val songCountText = pluralStringResource(R.plurals.songs_count, songs.itemCount, songs.itemCount)
    val removeContentDesc = stringResource(R.string.cd_remove)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(brush = AppBackgroundBrush)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            DetailTopBar(
                title = displayName,
                onBack = onBack
            )

            DetailSongList(
                songs = songs,
                currentSongId = currentSongId,
                isPlaying = isPlaying,
                favoriteSongIds = favoriteSongIds,
                onSongSelected = onPlaySong,
                onFavoriteToggle = onToggleFavorite,
                headerContent = {
                    DetailHeroHeader(
                        title = displayName,
                        subtitle = songCountText,
                        actionButtonText = stringResource(R.string.play_playlist),
                        onActionClick = onPlayAll,
                        artwork = {
                            Box(
                                modifier = Modifier
                                    .size(100.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(AppAccentBg),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MusicNote,
                                    contentDescription = null,
                                    tint = AppAccentSoft,
                                    modifier = Modifier.size(44.dp)
                                )
                            }
                        }
                    )
                },
                trailingAction = { song ->
                    val onRemove = remember(song, onRemoveSong) { { onRemoveSong(song) } }
                    IconButton(onClick = onRemove, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = removeContentDesc,
                            tint = AppDeleteTint.copy(alpha = 0.7f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
fun PlaylistDetailContent(
    playlistName: String,
    songs: ImmutableList<Song>,
    currentSongId: String?,
    isPlaying: Boolean,
    favoriteSongIds: ImmutableSet<String>,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onPlaySong: (Song) -> Unit,
    onToggleFavorite: (Song) -> Unit,
    onRemoveSong: (Song) -> Unit,
    modifier: Modifier = Modifier,
) {
    val displayName = if (PlaylistRepository.isFavorites(playlistName)) {
        stringResource(R.string.playlist_favorites)
    } else {
        playlistName
    }
    val songCountText = pluralStringResource(R.plurals.songs_count, songs.size, songs.size)
    val removeContentDesc = stringResource(R.string.cd_remove)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(brush = AppBackgroundBrush)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            DetailTopBar(
                title = displayName,
                onBack = onBack
            )

            DetailSongList(
                songs = songs,
                currentSongId = currentSongId,
                isPlaying = isPlaying,
                favoriteSongIds = favoriteSongIds,
                onSongSelected = onPlaySong,
                onFavoriteToggle = onToggleFavorite,
                headerContent = {
                    DetailHeroHeader(
                        title = displayName,
                        subtitle = songCountText,
                        actionButtonText = stringResource(R.string.play_playlist),
                        onActionClick = onPlayAll,
                        artwork = {
                            Box(
                                modifier = Modifier
                                    .size(100.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(AppAccentBg),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MusicNote,
                                    contentDescription = null,
                                    tint = AppAccentSoft,
                                    modifier = Modifier.size(44.dp)
                                )
                            }
                        }
                    )
                },
                trailingAction = { song ->
                    val onRemove = remember(song, onRemoveSong) { { onRemoveSong(song) } }
                    IconButton(onClick = onRemove, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = removeContentDesc,
                            tint = AppDeleteTint.copy(alpha = 0.7f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF0A0A0F, widthDp = 390, heightDp = 844)
@Composable
private fun PlaylistDetailContentPreview() {
    PrismTheme {
        PlaylistDetailContent(
            playlistName = "Late Night Synth",
            songs = persistentListOf(
                Song("1", "Midnight City", "M83", "Hurry Up", 1L, "", "", 243_000L, 0L),
                Song("2", "Instant Crush", "Daft Punk", "RAM", 2L, "", "", 337_000L, 0L),
            ),
            currentSongId = "1",
            isPlaying = true,
            favoriteSongIds = persistentSetOf("1"),
            onBack = {},
            onPlayAll = {},
            onPlaySong = {},
            onToggleFavorite = {},
            onRemoveSong = {},
        )
    }
}
