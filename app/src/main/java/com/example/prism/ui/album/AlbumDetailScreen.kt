package com.example.prism.ui.album

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import com.example.prism.R
import com.example.prism.core.util.resolveArtistName
import com.example.prism.data.entity.Song
import com.example.prism.player.PlaybackQueueSource
import com.example.prism.ui.components.AlbumHeroArtwork
import com.example.prism.ui.components.ArtworkEditBadge
import com.example.prism.ui.components.DetailHeroHeader
import com.example.prism.ui.components.DetailSongList
import com.example.prism.ui.components.DetailTopBar
import com.example.prism.ui.components.EditArtworkDialog
import com.example.prism.ui.library.LibraryViewModel
import com.example.prism.ui.player.PlaybackViewModel
import com.example.prism.ui.theme.AppBackgroundBrush
import com.example.prism.ui.theme.AppSurface
import com.example.prism.ui.theme.PrismTheme
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList

@Composable
fun AlbumDetailScreen(
    albumId: Long,
    albumName: String,
    playbackViewModel: PlaybackViewModel,
    libraryViewModel: LibraryViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    coverPath: String = "",
    customCoverUri: String = "",
) {
    val lazySongs = remember(albumId) { libraryViewModel.getSongsByAlbumPaging(albumId) }
        .collectAsLazyPagingItems()
    val currentAlbum by remember(albumId) { libraryViewModel.getAlbumByIdFlow(albumId) }
        .collectAsStateWithLifecycle(initialValue = null)
    val effectiveCustomCoverUri = currentAlbum?.customCoverUri ?: customCoverUri

    val favoriteSongIds by libraryViewModel.favoriteSongIds.collectAsStateWithLifecycle()
    val currentSong by playbackViewModel.currentSong.collectAsStateWithLifecycle()
    val isPlaying by playbackViewModel.isPlayingState.collectAsStateWithLifecycle()

    var showEditCoverDialog by remember { mutableStateOf(false) }

    val onPlayAll = remember(albumId, lazySongs, playbackViewModel) {
        {
            val firstSong = if (lazySongs.itemCount > 0) lazySongs.peek(0) else null
            if (firstSong != null) {
                playbackViewModel.playSong(firstSong, PlaybackQueueSource.Album(albumId))
            }
        }
    }
    val onPlaySong = remember(albumId, playbackViewModel) {
        { song: Song -> playbackViewModel.playSong(song, PlaybackQueueSource.Album(albumId)) }
    }
    val onToggleFavorite = remember(libraryViewModel) {
        { song: Song -> libraryViewModel.toggleFavorite(song) }
    }
    val onEditCover = remember { { showEditCoverDialog = true } }

    AlbumDetailContent(
        albumId = albumId,
        albumName = albumName,
        coverPath = coverPath,
        customCoverUri = effectiveCustomCoverUri,
        songs = lazySongs,
        albumArtist = currentAlbum?.artist,
        currentSongId = currentSong?.id,
        isPlaying = isPlaying,
        favoriteSongIds = favoriteSongIds,
        onBack = onBack,
        onPlayAll = onPlayAll,
        onPlaySong = onPlaySong,
        onToggleFavorite = onToggleFavorite,
        onEditCover = onEditCover,
        modifier = modifier,
    )

    if (showEditCoverDialog) {
        EditArtworkDialog(
            title = albumName,
            currentCustomUri = effectiveCustomCoverUri,
            onSave = { uri ->
                // Old internal file cleanup runs non-cancellably inside LibraryRepositoryImpl
                libraryViewModel.updateAlbumCover(albumId, uri)
            },
            onDismiss = { showEditCoverDialog = false }
        )
    }
}

@Composable
fun AlbumDetailContent(
    albumId: Long,
    albumName: String,
    coverPath: String,
    customCoverUri: String,
    songs: LazyPagingItems<Song>,
    albumArtist: String?,
    currentSongId: String?,
    isPlaying: Boolean,
    favoriteSongIds: ImmutableSet<String>,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onPlaySong: (Song) -> Unit,
    onToggleFavorite: (Song) -> Unit,
    onEditCover: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val firstSong = if (songs.itemCount > 0) songs.peek(0) else null
    val unknownArtistLabel = stringResource(R.string.unknown_artist)
    val artistName = remember(albumArtist, firstSong?.artist, unknownArtistLabel) {
        resolveArtistName(albumArtist ?: firstSong?.artist, unknownArtistLabel)
    }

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
                title = albumName,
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
                        title = albumName,
                        subtitle = artistName,
                        actionButtonText = stringResource(R.string.play_album),
                        onActionClick = onPlayAll,
                        artwork = {
                            Box(
                                modifier = Modifier
                                    .size(160.dp)
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(AppSurface)
                                    .clickable(onClick = onEditCover)
                            ) {
                                AlbumHeroArtwork(
                                    albumId = albumId,
                                    coverUri = coverPath.ifEmpty { firstSong?.artworkUri ?: "" },
                                    customCoverUri = customCoverUri.ifEmpty { firstSong?.customArtworkUri ?: "" },
                                    contentDescription = stringResource(R.string.cd_album_art),
                                    size = 256,
                                    modifier = Modifier.fillMaxSize()
                                )
                                ArtworkEditBadge(
                                    contentDescription = stringResource(R.string.cd_edit_artwork),
                                    badgeSize = 32.dp,
                                    iconSize = 16.dp,
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(8.dp),
                                )
                            }
                        }
                    )
                },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
fun AlbumDetailContent(
    albumId: Long,
    albumName: String,
    coverPath: String,
    customCoverUri: String,
    songs: ImmutableList<Song>,
    currentSongId: String?,
    isPlaying: Boolean,
    favoriteSongIds: ImmutableSet<String>,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onPlaySong: (Song) -> Unit,
    onToggleFavorite: (Song) -> Unit,
    onEditCover: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val unknownArtistLabel = stringResource(R.string.unknown_artist)
    val artistName = remember(songs, unknownArtistLabel) {
        resolveArtistName(songs.firstOrNull()?.artist, unknownArtistLabel)
    }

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
                title = albumName,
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
                        title = albumName,
                        subtitle = artistName,
                        actionButtonText = stringResource(R.string.play_album),
                        onActionClick = onPlayAll,
                        artwork = {
                            Box(
                                modifier = Modifier
                                    .size(160.dp)
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(AppSurface)
                                    .clickable(onClick = onEditCover)
                            ) {
                                AlbumHeroArtwork(
                                    albumId = albumId,
                                    coverUri = coverPath.ifEmpty { songs.firstOrNull()?.artworkUri ?: "" },
                                    customCoverUri = customCoverUri.ifEmpty { songs.firstOrNull()?.customArtworkUri ?: "" },
                                    contentDescription = stringResource(R.string.cd_album_art),
                                    size = 256,
                                    modifier = Modifier.fillMaxSize()
                                )
                                ArtworkEditBadge(
                                    contentDescription = stringResource(R.string.cd_edit_artwork),
                                    badgeSize = 32.dp,
                                    iconSize = 16.dp,
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(8.dp),
                                )
                            }
                        }
                    )
                },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF0A0A0F, widthDp = 390, heightDp = 844)
@Composable
private fun AlbumDetailContentPreview() {
    PrismTheme {
        AlbumDetailContent(
            albumId = 3L,
            albumName = "Currents",
            coverPath = "",
            customCoverUri = "",
            songs = persistentListOf(
                Song("1", "Let It Happen", "Tame Impala", "Currents", 3L, "", "", 467_000L, 0L),
                Song("2", "The Less I Know The Better", "Tame Impala", "Currents", 3L, "", "", 216_000L, 0L),
            ),
            currentSongId = "1",
            isPlaying = true,
            favoriteSongIds = persistentSetOf("1"),
            onBack = {},
            onPlayAll = {},
            onPlaySong = {},
            onToggleFavorite = {},
        )
    }
}
