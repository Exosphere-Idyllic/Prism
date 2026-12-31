package com.example.prism.player

import android.content.ContentUris
import android.os.Bundle
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.example.prism.core.util.DispatcherProvider
import com.example.prism.data.artwork.PrismArtworkUri
import com.example.prism.data.preferences.LastPlaybackSnapshot
import com.example.prism.data.preferences.PlaybackPreferences
import com.example.prism.data.preferences.SettingsPreferences
import com.example.prism.data.preferences.SettingsState
import com.example.prism.domain.model.equalizer.EqBand
import com.example.prism.domain.model.equalizer.EqualizerConfig
import com.example.prism.domain.model.equalizer.EqualizerPresets
import com.example.prism.domain.repository.EqualizerRepository
import com.example.prism.domain.repository.LibraryRepository
import com.example.prism.domain.repository.PlaylistRepository
import com.example.prism.player.effects.EqualizerAudioProcessor
import com.example.prism.player.effects.EqualizerCommands
import com.example.prism.player.floating.FloatingExperienceController
import com.example.prism.player.notification.PrismMediaNotificationProvider
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber
import kotlin.time.Duration.Companion.milliseconds

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService(), KoinComponent {

    companion object {
        private const val RESUMPTION_WINDOW_SIZE = 31
    }

    private var mediaSession: MediaSession? = null
    private var exoPlayer: ExoPlayer? = null
    private var sessionPlayer: PrismSessionPlayer? = null
    private val equalizerAudioProcessor: EqualizerAudioProcessor by inject()
    private val equalizerRepository: EqualizerRepository by inject()
    private val playbackPreferences: PlaybackPreferences by inject()
    private val settingsPreferences: SettingsPreferences by inject()
    private val libraryRepository: LibraryRepository by inject()
    private val playlistRepository: PlaylistRepository by inject()
    private val floatingController: FloatingExperienceController by inject()
    private val sessionCoordinator: PlaybackSessionCoordinator by inject()
    private val dispatchers: DispatcherProvider by inject()

    /** Coroutine scope for service-lifetime async work (e.g. CoilBitmapLoader, timers, A-B loop). */
    private val serviceScope by lazy { CoroutineScope(SupervisorJob() + dispatchers.default) }

    @Volatile
    private var currentSettings: SettingsState = SettingsState()
    private val currentSongIdFlow = MutableStateFlow<String?>(null)
    private val repeatModeFlow = MutableStateFlow(Player.REPEAT_MODE_OFF)
    private val favoriteIdsFlow = MutableStateFlow<Set<String>>(emptySet())

    private var abLoopMonitorJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var sleepTimerEndTimeMs: Long = 0L
    private var sleepTimerTotalMs: Long = 0L
    private var volumeBeforeFade: Float = 1.0f
    private var isFadingOut: Boolean = false

    private val json = Json { ignoreUnknownKeys = true }

    override fun onCreate() {
        super.onCreate()

        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()

        // Local audio storage needs shallow buffering — reduces ExoPlayer startup latency and native RAM.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs              */ 10_000,
                /* maxBufferMs              */ 20_000,
                /* bufferForPlaybackMs      */ 500,
                /* bufferForPlaybackAfterRebufferMs */ 1_500,
            )
            .build()

        val renderersFactory = PrismRenderersFactory(this, equalizerAudioProcessor)

        val player = ExoPlayer.Builder(this, renderersFactory)
            .setAudioAttributes(audioAttributes, true) // Automatically handles audio focus
            .setHandleAudioBecomingNoisy(true) // Updated dynamically from SettingsPreferences
            .setWakeMode(C.WAKE_MODE_LOCAL) // Keeps CPU awake for playback with screen off
            .setSeekBackIncrementMs(SettingsState.DEFAULT_SEEK_INCREMENT_SECONDS * 1_000L)
            .setSeekForwardIncrementMs(SettingsState.DEFAULT_SEEK_INCREMENT_SECONDS * 1_000L)
            .setLoadControl(loadControl)
            .build()
        exoPlayer = player

        // Restore playback speed, shuffle, and repeat even if the service is started headless.
        serviceScope.launch(dispatchers.io) {
            val savedSpeed = playbackPreferences.getPlaybackSpeed()
            val savedShuffle = playbackPreferences.getShuffleEnabled()
            val savedRepeat = playbackPreferences.getRepeatMode()
            val savedSettings = settingsPreferences.getSettings()
            currentSettings = savedSettings
            withContext(dispatchers.main) {
                if (exoPlayer === player) {
                    player.setPlaybackSpeed(savedSpeed)
                    player.repeatMode = savedRepeat
                    applyPlayerSettings(player, savedSettings)
                    repeatModeFlow.value = savedRepeat
                    sessionCoordinator.updateShuffleState(savedShuffle)
                }
            }
        }

        // Initialize equalizer configuration from persistent state
        val initialEqConfig = equalizerRepository.equalizerConfig.value
        equalizerAudioProcessor.setConfig(initialEqConfig)
        updateAudioOffload(player, initialEqConfig.enabled)

        // Attach background listeners for A-B Loop, End-of-Track Sleep Timer, and MediaButton prefs
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                evaluateABLoopMonitor(player)
                if (!isPlaying && currentSettings.rememberPlaybackState && player.currentMediaItem != null) {
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    serviceScope.launch(dispatchers.io) {
                        playbackPreferences.updateLastPlaybackPosition(pos)
                    }
                }
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                repeatModeFlow.value = repeatMode
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val newSongId = mediaItem?.mediaId
                currentSongIdFlow.value = newSongId
                val currentLoop = sessionCoordinator.abLoopState.value
                val loopSongId = when (currentLoop) {
                    is ABLoopState.PointASet -> currentLoop.songId
                    is ABLoopState.Active -> currentLoop.songId
                    ABLoopState.Off -> null
                }
                if (loopSongId != null && loopSongId != newSongId) {
                    clearABLoop()
                }

                if (
                    sessionCoordinator.sleepTimerState.value is SleepTimerState.EndOfTrack &&
                    (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                        reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
                ) {
                    player.pause()
                    if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                        player.seekTo(0L)
                    }
                    sessionCoordinator.updateSleepTimerState(SleepTimerState.Off)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (
                    playbackState == Player.STATE_ENDED &&
                    sessionCoordinator.sleepTimerState.value is SleepTimerState.EndOfTrack
                ) {
                    sessionCoordinator.updateSleepTimerState(SleepTimerState.Off)
                }
            }
        })

        val wrappedPlayer = PrismSessionPlayer(
            player = player,
            initialShuffleEnabled = sessionCoordinator.shuffleEnabled.value,
            onShuffleRequested = { enabled -> sessionCoordinator.requestSetShuffle(enabled) },
        )
        sessionPlayer = wrappedPlayer

        val intent = packageManager.getLaunchIntentForPackage(packageName)
            ?: android.content.Intent(this, com.example.prism.MainActivity::class.java)
        val sessionActivity = android.app.PendingIntent.getActivity(
            this,
            0,
            intent,
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )

        PrismMediaNotificationProvider.deleteLegacyChannel(this)
        setMediaNotificationProvider(
            PrismMediaNotificationProvider.create(
                context = this,
                isCustomEnabled = { currentSettings.quickControlsNotificationEnabled },
                isFavorite = {
                    val songId = exoPlayer?.currentMediaItem?.mediaId
                    songId != null && songId in favoriteIdsFlow.value
                },
                isPillVisible = { floatingController.isVisible.value },
                floatingMode = { currentSettings.floatingMode },
            )
        )

        val initialButtons = PrismMediaNotificationProvider.buildMediaButtonPreferences(
            context = this,
            settings = currentSettings,
            shuffleEnabled = sessionCoordinator.shuffleEnabled.value,
            repeatMode = player.repeatMode,
            isFavorite = false,
            hasCurrentSong = false,
        )

        val session = MediaSession.Builder(this, wrappedPlayer)
            .setBitmapLoader(
                CacheBitmapLoader(
                    CoilBitmapLoader(context = this, scope = serviceScope, dispatchers = dispatchers)
                )
            )
            .setSessionActivity(sessionActivity)
            .setMediaButtonPreferences(initialButtons)
            .setCallback(createSessionCallback(player))
            .build()
        mediaSession = session

        // Keep MediaSession shuffle state synchronized with PlaybackManager without double-shuffling.
        serviceScope.launch(dispatchers.main) {
            sessionCoordinator.shuffleEnabled.collect { enabled ->
                wrappedPlayer.setManagedShuffleEnabled(enabled)
            }
        }

        // Track favorite IDs for dynamic heart button state in both native and custom notifications.
        serviceScope.launch(dispatchers.io) {
            playlistRepository.getFavoriteSongIds().collect { ids ->
                val previous = favoriteIdsFlow.value
                favoriteIdsFlow.value = ids
                if (ids != previous) {
                    withContext(dispatchers.main) {
                        triggerNotificationUpdate()
                    }
                }
            }
        }

        // Trigger notification repaint when floating pill visibility changes in custom mode.
        serviceScope.launch(dispatchers.main) {
            var firstEmission = true
            floatingController.isVisible.collect {
                if (firstEmission) {
                    firstEmission = false
                } else if (currentSettings.quickControlsNotificationEnabled) {
                    triggerNotificationUpdate()
                }
            }
        }

        // Apply settings changes live to ExoPlayer and MediaNotification controller commands.
        serviceScope.launch(dispatchers.main) {
            settingsPreferences.settingsFlow.collect { settings ->
                val previous = currentSettings
                val seekModeChanged = settings.mediaNotifUseSeekButtons != previous.mediaNotifUseSeekButtons
                val notifModeChanged =
                    settings.quickControlsNotificationEnabled != previous.quickControlsNotificationEnabled ||
                        settings.floatingMode != previous.floatingMode
                currentSettings = settings
                applyPlayerSettings(player, settings)
                if (seekModeChanged) {
                    updateNotificationControllerCommands(session, settings)
                }
                if (notifModeChanged) {
                    triggerNotificationUpdate()
                }
            }
        }

        // Keep MediaSession media button preferences synced with state & user configuration.
        serviceScope.launch(dispatchers.main) {
            combine(
                currentSongIdFlow,
                favoriteIdsFlow,
                sessionCoordinator.shuffleEnabled,
                repeatModeFlow,
                settingsPreferences.settingsFlow,
            ) { songId, favIds, shuffle, repeat, settings ->
                PrismMediaNotificationProvider.buildMediaButtonPreferences(
                    context = this@PlaybackService,
                    settings = settings,
                    shuffleEnabled = shuffle,
                    repeatMode = repeat,
                    isFavorite = songId != null && songId in favIds,
                    hasCurrentSong = songId != null,
                )
            }.collect { buttons ->
                mediaSession?.setMediaButtonPreferences(buttons)
            }
        }
    }

    private fun applyPlayerSettings(player: ExoPlayer, settings: SettingsState) {
        val incrementMs = SettingsState.normalizeSeekIncrement(settings.seekIncrementSeconds) * 1_000L
        player.setSeekBackIncrementMs(incrementMs)
        player.setSeekForwardIncrementMs(incrementMs)
        player.setHandleAudioBecomingNoisy(settings.pauseOnHeadsetDisconnect)
    }

    private fun buildNotificationPlayerCommands(useSeekButtons: Boolean): Player.Commands {
        val builder = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
        if (useSeekButtons) {
            builder
                .remove(Player.COMMAND_SEEK_TO_PREVIOUS)
                .remove(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .remove(Player.COMMAND_SEEK_TO_NEXT)
                .remove(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        }
        return builder.build()
    }

    private fun buildCustomSessionCommands(): androidx.media3.session.SessionCommands {
        return MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
            .add(SessionCommand(EqualizerCommands.COMMAND_SET_EQ_CONFIG, Bundle.EMPTY))
            .add(SessionCommand(EqualizerCommands.COMMAND_SET_EQ_ENABLED, Bundle.EMPTY))
            .add(SessionCommand(EqualizerCommands.COMMAND_SET_EQ_PREAMP, Bundle.EMPTY))
            .add(SessionCommand(EqualizerCommands.COMMAND_SET_EQ_BAND, Bundle.EMPTY))
            .add(SessionCommand(EqualizerCommands.COMMAND_APPLY_PRESET, Bundle.EMPTY))
            .add(SessionCommand(EqualizerCommands.COMMAND_RESET_EQ, Bundle.EMPTY))
            .add(SessionCommand(PrismMediaNotificationProvider.COMMAND_TOGGLE_SHUFFLE, Bundle.EMPTY))
            .add(SessionCommand(PrismMediaNotificationProvider.COMMAND_CYCLE_REPEAT, Bundle.EMPTY))
            .add(SessionCommand(PrismMediaNotificationProvider.COMMAND_TOGGLE_FAVORITE, Bundle.EMPTY))
            .add(SessionCommand(PlaybackSessionCommands.COMMAND_SET_AB_LOOP, Bundle.EMPTY))
            .add(SessionCommand(PlaybackSessionCommands.COMMAND_CLEAR_AB_LOOP, Bundle.EMPTY))
            .add(SessionCommand(PlaybackSessionCommands.COMMAND_START_SLEEP_TIMER, Bundle.EMPTY))
            .add(SessionCommand(PlaybackSessionCommands.COMMAND_START_SLEEP_TIMER_END_OF_TRACK, Bundle.EMPTY))
            .add(SessionCommand(PlaybackSessionCommands.COMMAND_ADD_SLEEP_TIMER_MINUTES, Bundle.EMPTY))
            .add(SessionCommand(PlaybackSessionCommands.COMMAND_CANCEL_SLEEP_TIMER, Bundle.EMPTY))
            .build()
    }

    private fun updateNotificationControllerCommands(session: MediaSession, settings: SettingsState) {
        val notifController = session.mediaNotificationControllerInfo ?: return
        session.setAvailableCommands(
            notifController,
            buildCustomSessionCommands(),
            buildNotificationPlayerCommands(settings.mediaNotifUseSeekButtons),
        )
    }

    private fun createSessionCallback(player: ExoPlayer): MediaSession.Callback {
        return object : MediaSession.Callback {
            override fun onConnect(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
            ): MediaSession.ConnectionResult {
                val customCommands = buildCustomSessionCommands()
                val songId = player.currentMediaItem?.mediaId
                val buttons = PrismMediaNotificationProvider.buildMediaButtonPreferences(
                    context = this@PlaybackService,
                    settings = currentSettings,
                    shuffleEnabled = sessionCoordinator.shuffleEnabled.value,
                    repeatMode = player.repeatMode,
                    isFavorite = songId != null && songId in favoriteIdsFlow.value,
                    hasCurrentSong = songId != null,
                )
                val playerCommands = if (session.isMediaNotificationController(controller)) {
                    buildNotificationPlayerCommands(currentSettings.mediaNotifUseSeekButtons)
                } else {
                    MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS
                }
                return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(customCommands)
                    .setAvailablePlayerCommands(playerCommands)
                    .setMediaButtonPreferences(buttons)
                    .build()
            }

            override fun onCustomCommand(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand,
                args: Bundle,
            ): ListenableFuture<SessionResult> {
                when (customCommand.customAction) {
                    EqualizerCommands.COMMAND_SET_EQ_CONFIG -> {
                        if (controller.packageName == packageName) {
                            val config = equalizerRepository.equalizerConfig.value
                            equalizerAudioProcessor.setConfig(config)
                            updateAudioOffload(player, config.enabled)
                        } else {
                            val configJson = args.getString(EqualizerCommands.EXTRA_CONFIG_JSON)
                            if (configJson != null) {
                                serviceScope.launch(dispatchers.default) {
                                    try {
                                        val config = json.decodeFromString<EqualizerConfig>(configJson)
                                        equalizerAudioProcessor.setConfig(config)
                                        withContext(dispatchers.main) {
                                            updateAudioOffload(player, config.enabled)
                                        }
                                    } catch (e: Exception) {
                                        Timber.e(e, "Error decoding EqualizerConfig in onCustomCommand")
                                    }
                                }
                            }
                        }
                    }
                    EqualizerCommands.COMMAND_SET_EQ_ENABLED -> {
                        val enabled = args.getBoolean(EqualizerCommands.EXTRA_ENABLED, false)
                        val current = equalizerAudioProcessor.getConfig()
                        equalizerAudioProcessor.setConfig(current.copy(enabled = enabled))
                        updateAudioOffload(player, enabled)
                    }
                    EqualizerCommands.COMMAND_SET_EQ_PREAMP -> {
                        val preamp = args.getFloat(EqualizerCommands.EXTRA_PREAMP_DB, 0f)
                        val current = equalizerAudioProcessor.getConfig()
                        equalizerAudioProcessor.setConfig(current.copy(preampDb = preamp))
                    }
                    EqualizerCommands.COMMAND_SET_EQ_BAND -> {
                        val bandJson = args.getString(EqualizerCommands.EXTRA_BAND_JSON)
                        if (bandJson != null) {
                            try {
                                val band = json.decodeFromString<EqBand>(bandJson)
                                val current = equalizerAudioProcessor.getConfig()
                                val updatedBands = current.bands.map { if (it.id == band.id) band else it }
                                equalizerAudioProcessor.setConfig(current.copy(bands = updatedBands))
                            } catch (e: Exception) {
                                Timber.e(e, "Error decoding EqBand in onCustomCommand")
                            }
                        }
                    }
                    EqualizerCommands.COMMAND_APPLY_PRESET -> {
                        val presetName = args.getString(EqualizerCommands.EXTRA_PRESET_NAME)
                        if (presetName != null) {
                            val gains = EqualizerPresets.getGains(presetName)
                            if (gains != null) {
                                val current = equalizerAudioProcessor.getConfig()
                                val updatedBands = current.bands.mapIndexed { index, band ->
                                    val newGain = gains.getOrNull(index) ?: band.gainDb
                                    band.copy(gainDb = newGain)
                                }
                                equalizerAudioProcessor.setConfig(
                                    current.copy(bands = updatedBands, selectedPreset = presetName)
                                )
                            }
                        }
                    }
                    EqualizerCommands.COMMAND_RESET_EQ -> {
                        val current = equalizerAudioProcessor.getConfig()
                        equalizerAudioProcessor.setConfig(
                            current.copy(
                                preampDb = 0f,
                                selectedPreset = "Flat",
                                bands = EqualizerConfig.defaultBands(),
                            )
                        )
                    }
                    PrismMediaNotificationProvider.COMMAND_TOGGLE_SHUFFLE -> {
                        sessionCoordinator.requestToggleShuffle()
                    }
                    PrismMediaNotificationProvider.COMMAND_CYCLE_REPEAT -> {
                        sessionCoordinator.requestCycleRepeat()
                    }
                    PrismMediaNotificationProvider.COMMAND_TOGGLE_FAVORITE -> {
                        val currentSongId = player.currentMediaItem?.mediaId
                        if (!currentSongId.isNullOrBlank()) {
                            serviceScope.launch(dispatchers.io) {
                                val song = libraryRepository.getSongById(currentSongId) ?: return@launch
                                playlistRepository.toggleFavorite(song)
                            }
                        }
                    }
                    PlaybackSessionCommands.COMMAND_SET_AB_LOOP -> {
                        val songId = args.getString(PlaybackSessionCommands.EXTRA_AB_SONG_ID)
                            ?: player.currentMediaItem?.mediaId
                        val startMs = args.getLong(PlaybackSessionCommands.EXTRA_AB_START_MS, -1L)
                        val endMs = args.getLong(PlaybackSessionCommands.EXTRA_AB_END_MS, -1L)
                        if (songId != null && startMs >= 0L) {
                            if (endMs >= startMs + PlaybackSessionCommands.MIN_AB_LOOP_DURATION_MS) {
                                sessionCoordinator.updateABLoopState(
                                    ABLoopState.Active(songId = songId, startMs = startMs, endMs = endMs)
                                )
                            } else {
                                sessionCoordinator.updateABLoopState(
                                    ABLoopState.PointASet(songId = songId, startMs = startMs)
                                )
                            }
                            evaluateABLoopMonitor(player)
                        }
                    }
                    PlaybackSessionCommands.COMMAND_CLEAR_AB_LOOP -> {
                        clearABLoop()
                    }
                    PlaybackSessionCommands.COMMAND_START_SLEEP_TIMER -> {
                        val durationMs = args.getLong(PlaybackSessionCommands.EXTRA_TIMER_DURATION_MS, 0L)
                        if (durationMs > 0L) {
                            startSleepTimerCountdown(player, durationMs)
                        }
                    }
                    PlaybackSessionCommands.COMMAND_START_SLEEP_TIMER_END_OF_TRACK -> {
                        cancelSleepTimerInternal(player, updateState = false)
                        sessionCoordinator.updateSleepTimerState(SleepTimerState.EndOfTrack)
                    }
                    PlaybackSessionCommands.COMMAND_ADD_SLEEP_TIMER_MINUTES -> {
                        val minutes = args.getInt(PlaybackSessionCommands.EXTRA_TIMER_ADD_MINUTES, 0)
                        if (minutes > 0) {
                            addSleepTimerMinutes(player, minutes)
                        }
                    }
                    PlaybackSessionCommands.COMMAND_CANCEL_SLEEP_TIMER -> {
                        cancelSleepTimerInternal(player, updateState = true)
                    }
                }
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }

            override fun onAddMediaItems(
                mediaSession: MediaSession,
                controller: MediaSession.ControllerInfo,
                mediaItems: List<MediaItem>,
            ): ListenableFuture<List<MediaItem>> {
                val resolvedItems = mediaItems.map { resolveMediaItem(it) }
                return Futures.immediateFuture(resolvedItems)
            }

            override fun onPlaybackResumption(
                mediaSession: MediaSession,
                controller: MediaSession.ControllerInfo,
                isForPlayback: Boolean,
            ): ListenableFuture<MediaItemsWithStartPosition> {
                val future = SettableFuture.create<MediaItemsWithStartPosition>()
                serviceScope.launch(dispatchers.io) {
                    try {
                        val settings = settingsPreferences.getSettings()
                        if (!settings.rememberPlaybackState) {
                            future.setException(
                                UnsupportedOperationException("Playback resumption disabled in settings")
                            )
                            return@launch
                        }
                        val snapshot = playbackPreferences.getLastPlaybackSnapshot()
                        if (snapshot == null) {
                            future.setException(IllegalStateException("No previous playback state stored"))
                            return@launch
                        }
                        val song = libraryRepository.getSongById(snapshot.songId)
                        if (song == null) {
                            future.setException(IllegalStateException("Last played song no longer available"))
                            return@launch
                        }
                        if (!isForPlayback) {
                            future.set(
                                MediaItemsWithStartPosition(
                                    listOf(resolveMediaItem(song.toMediaItem())),
                                    0,
                                    C.TIME_UNSET,
                                )
                            )
                            return@launch
                        }

                        val queueIds = resolveQueueIdsForSnapshot(snapshot)
                        val orderedIds = if (queueIds.contains(song.id)) queueIds else listOf(song.id) + queueIds
                        val rawIndex = orderedIds.indexOf(song.id).coerceAtLeast(0)
                        val windowSize = RESUMPTION_WINDOW_SIZE.coerceAtMost(orderedIds.size)
                        val start = (rawIndex - windowSize / 2)
                            .coerceIn(0, (orderedIds.size - windowSize).coerceAtLeast(0))
                        val end = (start + windowSize).coerceAtMost(orderedIds.size)
                        val windowSongs = libraryRepository.getSongsByIds(orderedIds.subList(start, end))
                            .ifEmpty { listOf(song) }
                        val resolvedItems = windowSongs.map { resolveMediaItem(it.toMediaItem()) }
                        val startIndex = windowSongs.indexOfFirst { it.id == song.id }.coerceAtLeast(0)
                        val startPosition = snapshot.positionMs.coerceIn(0L, song.duration.coerceAtLeast(0L))
                        future.set(MediaItemsWithStartPosition(resolvedItems, startIndex, startPosition))
                    } catch (e: Exception) {
                        future.setException(e)
                    }
                }
                return future
            }
        }
    }

    private suspend fun resolveQueueIdsForSnapshot(snapshot: LastPlaybackSnapshot): List<String> {
        return when (snapshot.queueType) {
            LastPlaybackSnapshot.QUEUE_TYPE_ALBUM ->
                snapshot.queueArg?.toLongOrNull()?.let { libraryRepository.getSongIdsByAlbum(it) }
                    ?: libraryRepository.getAllSongIds()
            LastPlaybackSnapshot.QUEUE_TYPE_ARTIST ->
                snapshot.queueArg?.let { libraryRepository.getSongIdsByArtist(it) }
                    ?: libraryRepository.getAllSongIds()
            LastPlaybackSnapshot.QUEUE_TYPE_PLAYLIST ->
                snapshot.queueArg?.toLongOrNull()?.let { playlistRepository.getSongIdsByPlaylistId(it) }
                    ?: libraryRepository.getAllSongIds()
            else -> libraryRepository.getAllSongIds()
        }
    }

    private fun resolveMediaItem(item: MediaItem): MediaItem {
        val needsUri = item.localConfiguration == null
        val needsArtwork = item.mediaMetadata.artworkUri == null &&
            item.mediaMetadata.artworkData == null &&
            item.mediaId.isNotBlank()
        if (!needsUri && !needsArtwork) return item

        val builder = item.buildUpon()
        if (needsUri) {
            val uri = item.requestMetadata.mediaUri ?: (
                item.mediaId.toLongOrNull()?.let { id ->
                    ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                } ?: item.mediaId.toUri()
            )
            builder.setUri(uri)
        }
        if (needsArtwork) {
            val updatedMetadata = item.mediaMetadata.buildUpon()
                .setArtworkUri(PrismArtworkUri.forSong(item.mediaId))
                .build()
            builder.setMediaMetadata(updatedMetadata)
        }
        return builder.build()
    }

    private fun evaluateABLoopMonitor(player: ExoPlayer) {
        val state = sessionCoordinator.abLoopState.value
        if (state is ABLoopState.Active && player.isPlaying) {
            if (abLoopMonitorJob?.isActive == true) return
            abLoopMonitorJob = serviceScope.launch(dispatchers.main) {
                while (isActive) {
                    val active = sessionCoordinator.abLoopState.value as? ABLoopState.Active ?: break
                    if (!player.isPlaying) break
                    if (player.currentMediaItem?.mediaId == active.songId) {
                        val pos = player.currentPosition
                        if (pos >= active.endMs) {
                            player.seekTo(active.startMs)
                        }
                    }
                    delay(50.milliseconds)
                }
            }
        } else {
            abLoopMonitorJob?.cancel()
            abLoopMonitorJob = null
        }
    }

    private fun clearABLoop() {
        abLoopMonitorJob?.cancel()
        abLoopMonitorJob = null
        sessionCoordinator.updateABLoopState(ABLoopState.Off)
    }

    private fun startSleepTimerCountdown(player: ExoPlayer, durationMs: Long) {
        cancelSleepTimerInternal(player, updateState = false)
        volumeBeforeFade = player.volume.coerceIn(0f, 1f).takeIf { it > 0f } ?: 1.0f
        isFadingOut = false
        sleepTimerTotalMs = durationMs
        sleepTimerEndTimeMs = System.currentTimeMillis() + durationMs
        sessionCoordinator.updateSleepTimerState(
            SleepTimerState.Countdown(remainingMs = durationMs, totalMs = durationMs)
        )

        sleepTimerJob = serviceScope.launch(dispatchers.main) {
            while (isActive) {
                val remaining = (sleepTimerEndTimeMs - System.currentTimeMillis()).coerceAtLeast(0L)
                if (remaining <= 0L) {
                    player.pause()
                    player.volume = volumeBeforeFade
                    isFadingOut = false
                    sessionCoordinator.updateSleepTimerState(SleepTimerState.Off)
                    break
                }

                sessionCoordinator.updateSleepTimerState(
                    SleepTimerState.Countdown(remainingMs = remaining, totalMs = sleepTimerTotalMs)
                )

                val fadeWindow = PlaybackSessionCommands.SLEEP_TIMER_FADE_OUT_MS
                if (remaining <= fadeWindow && player.isPlaying) {
                    isFadingOut = true
                    val factor = (remaining.toFloat() / fadeWindow.toFloat()).coerceIn(0f, 1f)
                    player.volume = volumeBeforeFade * factor
                    delay(100.milliseconds)
                } else {
                    if (isFadingOut) {
                        player.volume = volumeBeforeFade
                        isFadingOut = false
                    }
                    delay(minOf(1_000L, remaining).milliseconds)
                }
            }
        }
    }

    private fun addSleepTimerMinutes(player: ExoPlayer, minutes: Int) {
        val addMs = minutes * 60_000L
        val currentState = sessionCoordinator.sleepTimerState.value
        if (currentState is SleepTimerState.Countdown) {
            val newRemaining = (sleepTimerEndTimeMs - System.currentTimeMillis()).coerceAtLeast(0L) + addMs
            sleepTimerTotalMs += addMs
            sleepTimerEndTimeMs = System.currentTimeMillis() + newRemaining
            if (isFadingOut) {
                player.volume = volumeBeforeFade
                isFadingOut = false
            }
            sessionCoordinator.updateSleepTimerState(
                SleepTimerState.Countdown(remainingMs = newRemaining, totalMs = sleepTimerTotalMs)
            )
        } else {
            startSleepTimerCountdown(player, addMs)
        }
    }

    private fun cancelSleepTimerInternal(player: ExoPlayer, updateState: Boolean) {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        sleepTimerEndTimeMs = 0L
        sleepTimerTotalMs = 0L
        if (isFadingOut) {
            player.volume = volumeBeforeFade
            isFadingOut = false
        }
        if (updateState) {
            sessionCoordinator.updateSleepTimerState(SleepTimerState.Off)
        }
    }

    private fun updateAudioOffload(player: ExoPlayer, eqEnabled: Boolean) {
        val offloadMode = if (eqEnabled) {
            AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
        } else {
            AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
        }
        val preferences = AudioOffloadPreferences.Builder()
            .setAudioOffloadMode(offloadMode)
            .build()

        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setAudioOffloadPreferences(preferences)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: android.content.Intent?) {
        val player = exoPlayer
        if (currentSettings.stopOnTaskRemoved || !isPlaybackOngoing || (player?.mediaItemCount == 0)) {
            pauseAllPlayersAndStopSelf()
        }
    }

    override fun onDestroy() {
        val player = exoPlayer
        if (currentSettings.rememberPlaybackState && player?.currentMediaItem != null) {
            val pos = player.currentPosition.coerceAtLeast(0L)
            serviceScope.launch(dispatchers.io + NonCancellable) {
                playbackPreferences.updateLastPlaybackPosition(pos)
            }
        }
        abLoopMonitorJob?.cancel()
        abLoopMonitorJob = null
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        mediaSession?.let { session ->
            exoPlayer?.release()
            session.release()
        }
        mediaSession = null
        exoPlayer = null
        sessionPlayer = null
        serviceScope.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }
}
