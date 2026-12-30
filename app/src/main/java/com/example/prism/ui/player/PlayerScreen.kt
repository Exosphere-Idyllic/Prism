package com.example.prism.ui.player

import androidx.compose.animation.Animatable
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Tune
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.prism.R
import com.example.prism.core.util.resolveArtistName
import com.example.prism.data.entity.Song
import com.example.prism.data.preferences.SettingsPreferences
import com.example.prism.data.preferences.SettingsState
import com.example.prism.domain.model.LyricsSource
import com.example.prism.domain.model.SongLyrics
import com.example.prism.player.ABLoopState
import com.example.prism.player.ProgressState
import com.example.prism.player.SleepTimerState
import com.example.prism.player.VolumeState
import com.example.prism.ui.components.ArtworkEditBadge
import com.example.prism.ui.components.EditArtworkDialog
import com.example.prism.ui.components.PlayerSongArtwork
import com.example.prism.ui.components.PrismCircleIconButton
import com.example.prism.ui.components.PrismScreenTopBar
import com.example.prism.ui.library.LibraryViewModel
import com.example.prism.ui.lockscreen.LockScreenSessionActivity
import com.example.prism.ui.player.components.ABLoopSheet
import com.example.prism.ui.player.components.LyricsDisplay
import com.example.prism.ui.player.components.PlaybackControls
import com.example.prism.ui.player.components.PlaybackProgress
import com.example.prism.ui.player.components.PlaybackSpeedSheet
import com.example.prism.ui.player.components.PlaybackToolsBar
import com.example.prism.ui.player.components.SleepTimerSheet
import com.example.prism.ui.player.components.SongDetailsSheet
import com.example.prism.ui.player.components.VolumeControlSheet
import com.example.prism.ui.theme.AppBgBottom
import com.example.prism.ui.theme.AppBgTop
import com.example.prism.ui.theme.AppSurface2
import com.example.prism.ui.theme.AppTextPrimary
import com.example.prism.ui.theme.AppTextSecondary
import com.example.prism.ui.theme.PrismTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

private enum class ActivePlayerSheet {
    NONE,
    AB_LOOP,
    SPEED,
    SLEEP_TIMER,
    VOLUME,
    DETAILS,
}

@Composable
fun PlayerScreen(
    viewModel: PlaybackViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onNavigateToEqualizer: () -> Unit = {},
    lyricsViewModel: LyricsViewModel = koinViewModel(),
    libraryViewModel: LibraryViewModel = koinViewModel(),
    settingsPreferences: SettingsPreferences = koinInject(),
) {
    val currentSong by viewModel.currentSong.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val settings by settingsPreferences.settingsFlow.collectAsStateWithLifecycle(
        initialValue = SettingsState()
    )
    val isPlaying by viewModel.isPlayingState.collectAsStateWithLifecycle()
    val shuffleEnabled by viewModel.shuffleModeState.collectAsStateWithLifecycle()
    val repeatMode by viewModel.repeatModeState.collectAsStateWithLifecycle()
    val playbackSpeed by viewModel.playbackSpeedState.collectAsStateWithLifecycle()
    val abLoopState by viewModel.abLoopState.collectAsStateWithLifecycle()
    val sleepTimerState by viewModel.sleepTimerState.collectAsStateWithLifecycle()
    val volumeState by viewModel.volumeState.collectAsStateWithLifecycle()
    val songDetails by viewModel.selectedSongDetails.collectAsStateWithLifecycle()
    val isLoadingDetails by viewModel.isLoadingDetails.collectAsStateWithLifecycle()
    val songLyrics by lyricsViewModel.songLyrics.collectAsStateWithLifecycle()

    var showEditArtworkDialog by remember { mutableStateOf(false) }
    var activeSheet by remember { mutableStateOf(ActivePlayerSheet.NONE) }

    LaunchedEffect(currentSong?.id) {
        lyricsViewModel.loadLyrics(currentSong)
    }

    val onSelectLyricsSource = remember(lyricsViewModel) {
        { source: LyricsSource -> lyricsViewModel.selectSource(source) }
    }
    val onPlayPauseToggle = remember(viewModel) { { viewModel.togglePlayPause() } }
    val onNext = remember(viewModel) { { viewModel.next() } }
    val onPrevious = remember(viewModel) { { viewModel.previous() } }
    val onToggleShuffle = remember(viewModel) { { viewModel.toggleShuffle() } }
    val onToggleRepeat = remember(viewModel) { { viewModel.toggleRepeatMode() } }
    val onSeek = remember(viewModel) { { ms: Long -> viewModel.seekTo(ms) } }
    val onEditArtwork = remember { { showEditArtworkDialog = true } }
    val onOpenDetails = remember(viewModel, currentSong) {
        {
            currentSong?.let { song ->
                viewModel.loadSongDetails(song)
                activeSheet = ActivePlayerSheet.DETAILS
            }
            Unit
        }
    }

    PlayerContent(
        currentSong = currentSong,
        isPlaying = isPlaying,
        shuffleEnabled = shuffleEnabled,
        repeatMode = repeatMode,
        playbackSpeed = playbackSpeed,
        abLoopState = abLoopState,
        sleepTimerState = sleepTimerState,
        volumeState = volumeState,
        progressState = viewModel.progressState,
        songLyrics = songLyrics,
        onSelectLyricsSource = onSelectLyricsSource,
        onBack = onBack,
        onNavigateToEqualizer = onNavigateToEqualizer,
        onPlayPauseToggle = onPlayPauseToggle,
        onNext = onNext,
        onPrevious = onPrevious,
        onToggleShuffle = onToggleShuffle,
        onToggleRepeat = onToggleRepeat,
        onSeek = onSeek,
        onEditArtwork = onEditArtwork,
        onOpenABLoop = { activeSheet = ActivePlayerSheet.AB_LOOP },
        onOpenSpeed = { activeSheet = ActivePlayerSheet.SPEED },
        onOpenTimer = { activeSheet = ActivePlayerSheet.SLEEP_TIMER },
        onOpenVolume = {
            viewModel.refreshVolume()
            activeSheet = ActivePlayerSheet.VOLUME
        },
        onOpenDetails = onOpenDetails,
        showLockScreenButton = settings.lockScreenSessionEnabled && currentSong != null,
        onOpenLockScreen = {
            context.startActivity(LockScreenSessionActivity.createIntent(context))
        },
        modifier = modifier,
    )

    if (showEditArtworkDialog && currentSong != null) {
        val song = currentSong!!
        EditArtworkDialog(
            title = song.title,
            currentCustomUri = song.customArtworkUri,
            onSave = { uri ->
                libraryViewModel.updateSongArtwork(song.id, uri)
            },
            onDismiss = { showEditArtworkDialog = false }
        )
    }

    when (activeSheet) {
        ActivePlayerSheet.NONE -> Unit
        ActivePlayerSheet.AB_LOOP -> ABLoopSheet(
            abLoopState = abLoopState,
            onSetA = { viewModel.setLoopPointA() },
            onSetB = { viewModel.setLoopPointB() },
            onAdjustA = { viewModel.adjustLoopPointA(it) },
            onAdjustB = { viewModel.adjustLoopPointB(it) },
            onClear = { viewModel.clearABLoop() },
            onDismiss = { activeSheet = ActivePlayerSheet.NONE },
        )
        ActivePlayerSheet.SPEED -> PlaybackSpeedSheet(
            speed = playbackSpeed,
            onSpeedChange = { viewModel.setPlaybackSpeed(it) },
            onDismiss = { activeSheet = ActivePlayerSheet.NONE },
        )
        ActivePlayerSheet.SLEEP_TIMER -> SleepTimerSheet(
            sleepTimerState = sleepTimerState,
            onStartMinutes = { viewModel.startSleepTimer(it) },
            onStartEndOfTrack = { viewModel.startSleepTimerEndOfTrack() },
            onAddMinutes = { viewModel.addSleepTimerMinutes(it) },
            onCancel = { viewModel.cancelSleepTimer() },
            onDismiss = { activeSheet = ActivePlayerSheet.NONE },
        )
        ActivePlayerSheet.VOLUME -> VolumeControlSheet(
            volumeState = volumeState,
            onVolumeFractionChange = { viewModel.setVolumeFraction(it) },
            onToggleMute = { viewModel.toggleMute() },
            onDismiss = { activeSheet = ActivePlayerSheet.NONE },
        )
        ActivePlayerSheet.DETAILS -> SongDetailsSheet(
            details = songDetails,
            isLoading = isLoadingDetails,
            onDismiss = {
                activeSheet = ActivePlayerSheet.NONE
                viewModel.clearSongDetails()
            },
        )
    }
}

@Composable
fun PlayerContent(
    currentSong: Song?,
    isPlaying: Boolean,
    shuffleEnabled: Boolean,
    repeatMode: Int,
    progressState: StateFlow<ProgressState>,
    songLyrics: SongLyrics?,
    onSelectLyricsSource: (LyricsSource) -> Unit,
    onBack: () -> Unit,
    onPlayPauseToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onToggleShuffle: () -> Unit,
    onToggleRepeat: () -> Unit,
    onSeek: (Long) -> Unit,
    onEditArtwork: () -> Unit = {},
    onNavigateToEqualizer: () -> Unit = {},
    playbackSpeed: Float = 1.0f,
    abLoopState: ABLoopState = ABLoopState.Off,
    sleepTimerState: SleepTimerState = SleepTimerState.Off,
    volumeState: VolumeState = VolumeState(),
    onOpenABLoop: () -> Unit = {},
    onOpenSpeed: () -> Unit = {},
    onOpenTimer: () -> Unit = {},
    onOpenVolume: () -> Unit = {},
    onOpenDetails: () -> Unit = {},
    showLockScreenButton: Boolean = false,
    onOpenLockScreen: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val currentOnBack by rememberUpdatedState(onBack)
    val unknownArtistLabel = stringResource(R.string.unknown_artist)
    val artistText = remember(currentSong?.artist, unknownArtistLabel) {
        resolveArtistName(currentSong?.artist, unknownArtistLabel)
    }

    var showLyrics by remember { mutableStateOf(false) }

    // Use Animatable so the color transition runs purely in the draw phase.
    val animatedTopColor = remember { Animatable(AppBgTop) }
    var targetBgColor by remember { mutableStateOf(AppBgTop) }
    val onPrimaryColorExtracted: (Color) -> Unit = remember {
        { color ->
            targetBgColor = color.copy(alpha = 0.35f)
        }
    }
    if (!LocalInspectionMode.current) {
        LaunchedEffect(currentSong?.id) {
            targetBgColor = AppBgTop
            animatedTopColor.snapTo(AppBgTop)
        }
        LaunchedEffect(targetBgColor) {
            animatedTopColor.animateTo(
                targetValue = targetBgColor,
                animationSpec = tween(durationMillis = 600, easing = FastOutSlowInEasing),
            )
        }
    }

    val toggleLyrics = remember { { showLyrics = !showLyrics } }
    val currentPositionProvider = remember(progressState) {
        { progressState.value.currentPosition }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(animatedTopColor.value, AppBgBottom)
                    )
                )
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // ── Top bar ────────────────────────────────────────────────────
            PrismScreenTopBar(
                title = stringResource(R.string.now_playing_uppercase),
                onBack = { currentOnBack() },
                trailingContent = {
                    if (showLockScreenButton) {
                        PrismCircleIconButton(
                            icon = Icons.Default.Lock,
                            contentDescription = stringResource(R.string.cd_open_lock_screen),
                            onClick = onOpenLockScreen,
                        )
                    }
                    PrismCircleIconButton(
                        icon = Icons.Default.Tune,
                        contentDescription = stringResource(R.string.cd_equalizer),
                        onClick = onNavigateToEqualizer,
                    )
                    PrismCircleIconButton(
                        icon = if (showLyrics) Icons.Default.Album else Icons.Default.Lyrics,
                        contentDescription = stringResource(
                            if (showLyrics) R.string.cd_artwork else R.string.cd_lyrics,
                        ),
                        isActive = showLyrics,
                        onClick = toggleLyrics,
                    )
                },
            )

            Spacer(modifier = Modifier.height(8.dp))

            // ── Center Stage: Artwork or Lyrics ────────────────────────────
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Crossfade(
                    targetState = showLyrics,
                    animationSpec = tween(350, easing = FastOutSlowInEasing),
                    label = "playerCenterCrossfade",
                ) { isLyricsVisible ->
                    if (isLyricsVisible) {
                        LyricsDisplay(
                            songLyrics = songLyrics,
                            currentPositionProvider = currentPositionProvider,
                            onSelectSource = onSelectLyricsSource,
                            onSeekTo = onSeek,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        PlayerArtworkStage(
                            currentSong = currentSong,
                            artistText = artistText,
                            onPrimaryColorExtracted = onPrimaryColorExtracted,
                            onEditArtwork = onEditArtwork,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // ── Progress ───────────────────────────────────────────────────
            PlaybackProgress(
                progressStateFlow = progressState,
                onSeek = onSeek,
                abLoopState = abLoopState,
            )

            Spacer(modifier = Modifier.height(16.dp))

            // ── Controls ───────────────────────────────────────────────────
            PlaybackControls(
                isPlaying = isPlaying,
                shuffleEnabled = shuffleEnabled,
                repeatMode = repeatMode,
                onPlayPauseToggle = onPlayPauseToggle,
                onNext = onNext,
                onPrevious = onPrevious,
                onToggleShuffle = onToggleShuffle,
                onToggleRepeat = onToggleRepeat,
            )

            Spacer(modifier = Modifier.height(12.dp))

            // ── Secondary Tools ────────────────────────────────────────────
            PlaybackToolsBar(
                abLoopState = abLoopState,
                playbackSpeed = playbackSpeed,
                sleepTimerState = sleepTimerState,
                volumeState = volumeState,
                hasSong = currentSong != null,
                onOpenABLoop = onOpenABLoop,
                onOpenSpeed = onOpenSpeed,
                onOpenTimer = onOpenTimer,
                onOpenVolume = onOpenVolume,
                onOpenDetails = onOpenDetails,
            )

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun PlayerArtworkStage(
    currentSong: Song?,
    artistText: String,
    onPrimaryColorExtracted: (Color) -> Unit,
    onEditArtwork: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxSize(),
    ) {
        Crossfade(
            targetState = currentSong,
            animationSpec = tween(400, easing = FastOutSlowInEasing),
            label = "albumArtCrossfade",
            modifier = Modifier
                .weight(1f, fill = false)
                .sizeIn(maxWidth = 300.dp, maxHeight = 300.dp)
                .aspectRatio(1f),
        ) { crossfadeSong ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .shadow(32.dp, RoundedCornerShape(24.dp))
                    .clip(RoundedCornerShape(24.dp))
                    .background(AppSurface2)
                    .clickable(onClick = onEditArtwork),
            ) {
                PlayerSongArtwork(
                    song = crossfadeSong,
                    contentDescription = stringResource(R.string.cd_album_art),
                    onPrimaryColorExtracted = onPrimaryColorExtracted,
                    modifier = Modifier.fillMaxSize(),
                )
                ArtworkEditBadge(
                    contentDescription = stringResource(R.string.cd_edit_artwork),
                    badgeSize = 36.dp,
                    iconSize = 18.dp,
                    containerColor = AppSurface2.copy(alpha = 0.85f),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(12.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(28.dp))

        Text(
            text = currentSong?.title ?: stringResource(R.string.no_song_playing),
            color = AppTextPrimary,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = artistText,
            color = AppTextSecondary,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Preview(showBackground = true, showSystemUi = false, widthDp = 390, heightDp = 844)
@Composable
private fun PlayerContentPreview() {
    val progressFlow = remember {
        MutableStateFlow(
            ProgressState(currentPosition = 95_000L, duration = 243_000L)
        )
    }
    PrismTheme {
        PlayerContent(
            currentSong = Song(
                id = "preview_player",
                title = "Let It Happen",
                artist = "Tame Impala",
                album = "Currents",
                albumId = 3L,
                mediaUri = "",
                artworkUri = "",
                duration = 467_000L,
                dateModified = 0L,
            ),
            isPlaying = true,
            shuffleEnabled = false,
            repeatMode = 0,
            progressState = progressFlow,
            songLyrics = null,
            onSelectLyricsSource = {},
            onBack = {},
            onPlayPauseToggle = {},
            onNext = {},
            onPrevious = {},
            onToggleShuffle = {},
            onToggleRepeat = {},
            onSeek = {},
            volumeState = VolumeState(current = 10, max = 15),
        )
    }
}
