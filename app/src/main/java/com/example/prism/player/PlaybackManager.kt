package com.example.prism.player

import android.app.Application
import android.content.ComponentName
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.example.prism.core.util.DispatcherProvider
import com.example.prism.core.util.PlayTapProbe
import com.example.prism.data.entity.Song
import com.example.prism.data.preferences.LastPlaybackSnapshot
import com.example.prism.data.preferences.PlaybackPreferences
import com.example.prism.data.preferences.SettingsPreferences
import com.example.prism.domain.repository.LibraryRepository
import com.example.prism.domain.repository.PlaylistRepository
import com.example.prism.domain.repository.ScannerRepository
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

data class PlaybackError(
    val message: String,
    val errorCode: Int,
    val errorCodeName: String,
    val timestamp: Long = System.currentTimeMillis(),
)

interface PlaybackManager {
    val currentSong: StateFlow<Song?>
    val isPlayingState: StateFlow<Boolean>
    val progressState: StateFlow<ProgressState>
    val shuffleModeState: StateFlow<Boolean>
    val repeatModeState: StateFlow<Int>
    val playbackSpeedState: StateFlow<Float>
    val abLoopState: StateFlow<ABLoopState>
    val sleepTimerState: StateFlow<SleepTimerState>
    val playbackError: StateFlow<PlaybackError?>

    fun playSong(song: Song, queueSource: PlaybackQueueSource = PlaybackQueueSource.AllLibrary)
    fun togglePlayPause()
    fun next()
    fun previous()
    fun seekTo(positionMs: Long)
    fun toggleShuffle()
    fun setShuffleEnabled(enabled: Boolean)
    fun toggleRepeatMode()
    fun setPlaybackSpeed(speed: Float)
    fun setLoopPointA(positionMs: Long? = null)
    fun setLoopPointB(positionMs: Long? = null)
    fun adjustLoopPointA(deltaMs: Long)
    fun adjustLoopPointB(deltaMs: Long)
    fun clearABLoop()
    fun startSleepTimer(durationMs: Long)
    fun startSleepTimerEndOfTrack()
    fun addSleepTimerMinutes(minutes: Int)
    fun cancelSleepTimer()
    fun clearPlaybackError()
    fun refreshSongMetadata(songId: String) = Unit
    fun refreshAlbumMetadata(albumId: Long) = Unit
    fun release()
}

class PlaybackManagerImpl(
    private val app: Application,
    private val repository: LibraryRepository,
    private val playlistRepository: PlaylistRepository,
    private val preferences: PlaybackPreferences,
    private val dispatchers: DispatcherProvider,
    private val scope: CoroutineScope,
    private val progressTracker: ProgressTracker = ProgressTracker(dispatchers, scope),
    private val scannerRepository: ScannerRepository? = null,
    private val sessionCoordinator: PlaybackSessionCoordinator = PlaybackSessionCoordinator(),
    private val settingsPreferences: SettingsPreferences? = null,
) : PlaybackManager, CustomCommandDispatcher {

    @Volatile
    private var cachedLibraryIds: List<String>? = null

    companion object {
        /**
         * Window size for MediaItems sent to ExoPlayer via Binder IPC.
         * Enforces safety against [android.os.TransactionTooLargeException] (1 MB Binder cap).
         */
        private const val INITIAL_WINDOW = 31
        private const val EXPAND_THRESHOLD = 20
        private const val MAX_WINDOW_SIZE = 60
        private const val KEEP_PREVIOUS_COUNT = 10
    }

    private val _currentSong = MutableStateFlow<Song?>(null)
    override val currentSong = _currentSong.asStateFlow()

    private val _isPlayingState = MutableStateFlow(false)
    override val isPlayingState = _isPlayingState.asStateFlow()

    private val _playbackError = MutableStateFlow<PlaybackError?>(null)
    override val playbackError = _playbackError.asStateFlow()

    override fun clearPlaybackError() {
        _playbackError.value = null
    }

    private val _shuffleModeState = MutableStateFlow(false)
    override val shuffleModeState = _shuffleModeState.asStateFlow()

    private val _repeatModeState = MutableStateFlow(Player.REPEAT_MODE_OFF)
    override val repeatModeState = _repeatModeState.asStateFlow()

    private val _playbackSpeedState = MutableStateFlow(PlaybackSessionCommands.DEFAULT_PLAYBACK_SPEED)
    override val playbackSpeedState = _playbackSpeedState.asStateFlow()

    override val abLoopState: StateFlow<ABLoopState> = sessionCoordinator.abLoopState
    override val sleepTimerState: StateFlow<SleepTimerState> = sessionCoordinator.sleepTimerState
    override val progressState = progressTracker.progressState

    @Volatile
    private var originalQueueIds: List<String> = emptyList()

    @Volatile
    private var shuffledQueueIds: List<String> = emptyList()

    @Volatile
    private var activePlaylist: List<Song> = emptyList()

    @Volatile
    private var activePlaylistById: Map<String, Song> = emptyMap()

    @Volatile
    private var activeWindowStart: Int = 0

    @Volatile
    private var cachedContextSongs: Map<String, Song>? = null

    @Volatile
    private var activeQueueType: String = LastPlaybackSnapshot.QUEUE_TYPE_ALL_LIBRARY

    @Volatile
    private var activeQueueArg: String? = null

    private val queueGeneration = AtomicLong(0L)
    private var expandJob: Job? = null

    private val pendingPlay = AtomicReference<Pair<Song, PlaybackQueueSource>?>(null)

    @Volatile
    private var mediaController: MediaController? = null
    @Volatile
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var playJob: Job? = null
    private var shuffleJob: Job? = null
    private var playerListener: Player.Listener? = null
    private var externalShuffleJob: Job? = null
    private var externalRepeatJob: Job? = null

    private val controllerListener = object : MediaController.Listener {
        override fun onDisconnected(controller: MediaController) {
            Timber.w("MediaController disconnected from service")
            mediaController = null
            _isPlayingState.value = false
            progressTracker.attachController(null)
        }
    }

    init {
        scope.launch(dispatchers.main) {
            val (restoredShuffle, restoredRepeat, restoredSpeed) = withContext(dispatchers.io) {
                Triple(
                    preferences.getShuffleEnabled(),
                    preferences.getRepeatMode(),
                    preferences.getPlaybackSpeed(),
                )
            }
            _shuffleModeState.value = restoredShuffle
            _repeatModeState.value = restoredRepeat
            _playbackSpeedState.value = restoredSpeed
            sessionCoordinator.updateShuffleState(restoredShuffle)
            mediaController?.repeatMode = restoredRepeat
            mediaController?.setPlaybackSpeed(restoredSpeed)
        }

        externalShuffleJob = scope.launch(dispatchers.main) {
            sessionCoordinator.externalShuffleRequests.collect { requested ->
                val target = requested ?: !_shuffleModeState.value
                setShuffleEnabled(target)
            }
        }

        externalRepeatJob = scope.launch(dispatchers.main) {
            sessionCoordinator.externalRepeatCycleRequests.collect {
                toggleRepeatMode()
            }
        }

        scannerRepository?.let { scanner ->
            scope.launch(dispatchers.io) {
                var wasLoading = false
                scanner.isLoading.collect { loading ->
                    if (wasLoading && !loading) {
                        cachedLibraryIds = null
                        Timber.d("Invalidated cachedLibraryIds on scan completion")
                    }
                    wasLoading = loading
                }
            }
        }
    }

    @Synchronized
    private fun initializeController() {
        if (mediaController != null || controllerFuture != null) return

        try {
            val sessionToken = SessionToken(app, ComponentName(app, PlaybackService::class.java))
            val future = MediaController.Builder(app, sessionToken)
                .setListener(controllerListener)
                .buildAsync()
            controllerFuture = future

            future.addListener({
                try {
                    val controller = future.get() ?: return@addListener
                    mediaController = controller
                    setupController(controller)
                    pendingPlay.getAndSet(null)?.let { (song, source) ->
                        playSong(song, source)
                    }
                } catch (e: Exception) {
                    Timber.e(e, "MediaController init failed")
                    mediaController = null
                } finally {
                    controllerFuture = null
                }
            }, ContextCompat.getMainExecutor(app))
        } catch (e: Exception) {
            Timber.e(e, "SessionToken or MediaController build failed")
            mediaController = null
            controllerFuture = null
        }
    }

    private fun setupController(controller: MediaController) {
        playerListener?.let { mediaController?.removeListener(it) }

        controller.repeatMode = _repeatModeState.value
        controller.setPlaybackSpeed(_playbackSpeedState.value)

        if (controller.mediaItemCount > 0) {
            syncStateFromController(controller)
        }

        // Pre-warm cachedLibraryIds in the background so the first tap-to-play
        // resolveIds phase finds a cache hit (~5 ms) instead of doing a cold DB query (~109 ms).
        if (cachedLibraryIds == null) {
            scope.launch(dispatchers.io) {
                val ids = repository.getAllSongIds()
                if (cachedLibraryIds == null) cachedLibraryIds = ids
            }
        }

        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _isPlayingState.value = isPlaying
                progressTracker.onPlayingChanged(isPlaying)
                if (!isPlaying) {
                    persistCurrentSnapshot(controller.currentPosition.coerceAtLeast(0L))
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                progressTracker.onDurationChanged(controller.duration)
                if (playbackState == Player.STATE_ENDED) {
                    _isPlayingState.value = false
                    progressTracker.onPlayingChanged(false)
                }
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                if (_repeatModeState.value != repeatMode) {
                    _repeatModeState.value = repeatMode
                    scope.launch(dispatchers.io) {
                        preferences.setRepeatMode(repeatMode)
                    }
                }
            }

            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
                val speed = PlaybackSessionCommands.clampSpeed(playbackParameters.speed)
                if (abs(_playbackSpeedState.value - speed) > 0.001f) {
                    _playbackSpeedState.value = speed
                    scope.launch(dispatchers.io) {
                        preferences.setPlaybackSpeed(speed)
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                Timber.e(error, "Playback error: ${error.errorCodeName}")
                _isPlayingState.value = false
                progressTracker.onPlayingChanged(false)
                _playbackError.value = PlaybackError(
                    message = error.localizedMessage ?: "Playback error",
                    errorCode = error.errorCode,
                    errorCodeName = error.errorCodeName,
                )
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val songId = mediaItem?.mediaId
                if (songId == null) {
                    _currentSong.value = null
                    return
                }

                val song = activePlaylistById[songId]
                if (song != null) {
                    updateCurrentSong(song, controller)
                } else {
                    scope.launch(dispatchers.io) {
                        val dbSong = repository.getSongById(songId)
                        withContext(dispatchers.main) {
                            if (mediaController?.currentMediaItem?.mediaId == songId) {
                                updateCurrentSong(dbSong, controller)
                            }
                        }
                    }
                }

                // Incremental queue expansion when user advances near the end of active window
                val activeQueue = if (_shuffleModeState.value) shuffledQueueIds else originalQueueIds
                val currentIndex = controller.currentMediaItemIndex
                if (currentIndex >= EXPAND_THRESHOLD && (activeWindowStart + activePlaylist.size) < activeQueue.size) {
                    expandQueueIfNeeded(controller)
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK ||
                    reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT
                ) {
                    progressTracker.onPositionDiscontinuity(newPosition.positionMs)
                }
            }
        }
        controller.addListener(listener)
        playerListener = listener
        progressTracker.attachController(controller)
    }

    private fun syncStateFromController(controller: MediaController) {
        val currentMediaId = controller.currentMediaItem?.mediaId
        val song = activePlaylistById[currentMediaId]
        _currentSong.value = song
        _isPlayingState.value = controller.isPlaying
        progressTracker.syncFromController(controller)

        if (song == null && currentMediaId != null) {
            scope.launch(dispatchers.io) {
                val dbSong = repository.getSongById(currentMediaId)
                if (dbSong != null) {
                    withContext(dispatchers.main) {
                        if (mediaController?.currentMediaItem?.mediaId == currentMediaId) {
                            _currentSong.value = dbSong
                        }
                    }
                }
            }
        }
    }

    private fun updateCurrentSong(song: Song?, controller: MediaController) {
        _currentSong.value = song
        val resolvedDuration = when {
            controller.duration > 0L -> controller.duration
            (song?.duration ?: 0L) > 0L -> song!!.duration
            else -> 0L
        }
        progressTracker.onDurationChanged(resolvedDuration)
        if (song != null) {
            persistCurrentSnapshot(positionMs = 0L, songIdOverride = song.id)
        }
    }

    private fun persistCurrentSnapshot(positionMs: Long, songIdOverride: String? = null) {
        val songId = songIdOverride ?: _currentSong.value?.id ?: return
        val qType = activeQueueType
        val qArg = activeQueueArg
        scope.launch(dispatchers.io) {
            val shouldRemember = settingsPreferences?.getSettings()?.rememberPlaybackState ?: true
            if (!shouldRemember) return@launch
            preferences.saveLastPlaybackSnapshot(
                LastPlaybackSnapshot(
                    songId = songId,
                    positionMs = positionMs.coerceAtLeast(0L),
                    queueType = qType,
                    queueArg = qArg,
                )
            )
        }
    }

    private suspend fun resolveSongs(ids: List<String>): List<Song> {
        if (ids.isEmpty()) return emptyList()
        val cached = cachedContextSongs
        return if (cached != null && cached.isNotEmpty()) {
            val resolvedFromCache = ids.mapNotNull { cached[it] }
            if (resolvedFromCache.size == ids.size) {
                resolvedFromCache
            } else {
                val missingIds = ids.filterNot { cached.containsKey(it) }
                val fromDb = repository.getSongsByIds(missingIds).associateBy { it.id }
                ids.mapNotNull { cached[it] ?: fromDb[it] }
            }
        } else {
            repository.getSongsByIds(ids)
        }
    }

    override fun playSong(song: Song, queueSource: PlaybackQueueSource) {
        val controller = mediaController
        if (controller == null) {
            pendingPlay.set(song to queueSource)
            initializeController()
            return
        }
        playJob?.cancel()
        shuffleJob?.cancel()
        expandJob?.cancel()
        queueGeneration.incrementAndGet()
        PlayTapProbe.onPlayStart(hasPlaylist = queueSource !is PlaybackQueueSource.AllLibrary)

        playJob = scope.launch(dispatchers.main) {
            val isShuffle = _shuffleModeState.value

            val (windowSongs, windowStart, mediaItems) = withContext(dispatchers.io) {
                val originalIds: List<String> = when (queueSource) {
                    is PlaybackQueueSource.CustomSongs -> {
                        activeQueueType = LastPlaybackSnapshot.QUEUE_TYPE_ALL_LIBRARY
                        activeQueueArg = null
                        cachedContextSongs = queueSource.songs.associateBy { it.id }
                        val ids = queueSource.songs.map { it.id }
                        if (ids.any { it == song.id }) ids else listOf(song.id) + ids
                    }
                    is PlaybackQueueSource.Album -> {
                        activeQueueType = LastPlaybackSnapshot.QUEUE_TYPE_ALBUM
                        activeQueueArg = queueSource.albumId.toString()
                        cachedContextSongs = null
                        val ids = repository.getSongIdsByAlbum(queueSource.albumId)
                        if (ids.any { it == song.id }) ids else listOf(song.id) + ids
                    }
                    is PlaybackQueueSource.Artist -> {
                        activeQueueType = LastPlaybackSnapshot.QUEUE_TYPE_ARTIST
                        activeQueueArg = queueSource.artistName
                        cachedContextSongs = null
                        val ids = repository.getSongIdsByArtist(queueSource.artistName)
                        if (ids.any { it == song.id }) ids else listOf(song.id) + ids
                    }
                    is PlaybackQueueSource.Playlist -> {
                        activeQueueType = LastPlaybackSnapshot.QUEUE_TYPE_PLAYLIST
                        activeQueueArg = queueSource.playlistId.toString()
                        cachedContextSongs = null
                        val ids = playlistRepository.getSongIdsByPlaylistId(queueSource.playlistId)
                        if (ids.any { it == song.id }) ids else listOf(song.id) + ids
                    }
                    is PlaybackQueueSource.AllLibrary -> {
                        activeQueueType = LastPlaybackSnapshot.QUEUE_TYPE_ALL_LIBRARY
                        activeQueueArg = null
                        cachedContextSongs = null
                        val ids = cachedLibraryIds ?: repository.getAllSongIds().also { cachedLibraryIds = it }
                        if (ids.any { it == song.id }) ids else listOf(song.id) + ids
                    }
                }
                PlayTapProbe.onPhase("resolveIds")
                originalQueueIds = originalIds

                val activeQueue = if (isShuffle) {
                    val remaining = ArrayList<String>(originalIds.size)
                    for (id in originalIds) {
                        if (id != song.id) remaining.add(id)
                    }
                    remaining.shuffle()
                    val shuffled = ArrayList<String>(remaining.size + 1).apply {
                        add(song.id)
                        addAll(remaining)
                    }
                    shuffledQueueIds = shuffled
                    shuffled
                } else {
                    shuffledQueueIds = emptyList()
                    originalIds
                }

                val rawIndex = activeQueue.indexOf(song.id).coerceAtLeast(0)
                val windowSize = INITIAL_WINDOW.coerceAtMost(activeQueue.size)
                val halfWindow = windowSize / 2
                val start = (rawIndex - halfWindow).coerceIn(0, (activeQueue.size - windowSize).coerceAtLeast(0))
                val end = (start + windowSize).coerceAtMost(activeQueue.size)

                val windowIds = activeQueue.subList(start, end)
                val songs = resolveSongs(windowIds)
                PlayTapProbe.onPhase("resolveSongs")

                val items = songs.toMediaItems()
                PlayTapProbe.onPhase("toMediaItems")
                Triple(songs, start, items)
            }

            activeWindowStart = windowStart
            activePlaylist = windowSongs
            activePlaylistById = windowSongs.associateBy { it.id }

            val startIndex = windowSongs.indexOfFirst { it.id == song.id }.coerceAtLeast(0)

            try {
                _playbackError.value = null
                _currentSong.value = song
                controller.repeatMode = _repeatModeState.value
                controller.setPlaybackSpeed(_playbackSpeedState.value)
                controller.setMediaItems(mediaItems, startIndex, 0L)
                PlayTapProbe.onPhase("setMediaItems")
                if (controller.playbackState == Player.STATE_IDLE) controller.prepare()
                controller.play()
                PlayTapProbe.onPhase("play")
            } catch (e: Exception) {
                Timber.e(e, "setMediaItems failed in playSong")
            } finally {
                PlayTapProbe.onPlayEnd()
            }
        }
    }

    private fun expandQueueIfNeeded(controller: MediaController) {
        val activeQueue = if (_shuffleModeState.value) shuffledQueueIds else originalQueueIds
        val currentEnd = activeWindowStart + activePlaylist.size
        val newEnd = (currentEnd + INITIAL_WINDOW).coerceAtMost(activeQueue.size)
        if (newEnd <= currentEnd) return

        val idsToAdd = activeQueue.subList(currentEnd, newEnd).toList()
        val expectedGen = queueGeneration.get()
        expandJob?.cancel()

        expandJob = scope.launch(dispatchers.io) {
            val songsToAdd = resolveSongs(idsToAdd)
            val newItems = songsToAdd.toMediaItems()

            withContext(dispatchers.main) {
                if (queueGeneration.get() != expectedGen) return@withContext
                try {
                    controller.addMediaItems(newItems)
                    val updatedPlaylist = activePlaylist + songsToAdd
                    activePlaylist = updatedPlaylist
                    activePlaylistById = updatedPlaylist.associateBy { it.id }
                    Timber.d("Expanded queue by %d items (total in active window: %d)", newItems.size, activePlaylist.size)

                    val currentIndex = controller.currentMediaItemIndex
                    if (activePlaylist.size > MAX_WINDOW_SIZE && currentIndex > KEEP_PREVIOUS_COUNT) {
                        val pruneCount = currentIndex - KEEP_PREVIOUS_COUNT
                        if (pruneCount > 0 && pruneCount < activePlaylist.size) {
                            controller.removeMediaItems(0, pruneCount)
                            val pruned = activePlaylist.drop(pruneCount)
                            activePlaylist = pruned
                            activePlaylistById = pruned.associateBy { it.id }
                            activeWindowStart += pruneCount
                            Timber.d(
                                "Pruned %d played items from window (new active size: %d, windowStart: %d)",
                                pruneCount,
                                activePlaylist.size,
                                activeWindowStart,
                            )
                        }
                    }
                } catch (e: Exception) {
                    Timber.e(e, "Failed to expand queue in PlaybackManager")
                }
            }
        }
    }

    override fun toggleShuffle() {
        setShuffleEnabled(!_shuffleModeState.value)
    }

    override fun setShuffleEnabled(enabled: Boolean) {
        if (_shuffleModeState.value == enabled) {
            sessionCoordinator.updateShuffleState(enabled)
            return
        }
        _shuffleModeState.value = enabled
        sessionCoordinator.updateShuffleState(enabled)
        scope.launch(dispatchers.io) {
            preferences.setShuffleEnabled(enabled)
        }

        val controller = mediaController ?: return
        val currentSong = _currentSong.value ?: return
        if (originalQueueIds.isEmpty()) return

        shuffleJob?.cancel()
        expandJob?.cancel()
        val expectedGen = queueGeneration.incrementAndGet()
        shuffleJob = scope.launch(dispatchers.main) {
            val (windowSongs, windowStart, mediaItems) = withContext(dispatchers.io) {
                val activeQueue = if (enabled) {
                    val remaining = ArrayList<String>(originalQueueIds.size)
                    for (id in originalQueueIds) {
                        if (id != currentSong.id) remaining.add(id)
                    }
                    remaining.shuffle()
                    val shuffled = ArrayList<String>(remaining.size + 1).apply {
                        add(currentSong.id)
                        addAll(remaining)
                    }
                    shuffledQueueIds = shuffled
                    shuffled
                } else {
                    shuffledQueueIds = emptyList()
                    originalQueueIds
                }

                val rawIndex = activeQueue.indexOf(currentSong.id).coerceAtLeast(0)
                val windowSize = INITIAL_WINDOW.coerceAtMost(activeQueue.size)
                val halfWindow = windowSize / 2
                val start = (rawIndex - halfWindow).coerceIn(0, (activeQueue.size - windowSize).coerceAtLeast(0))
                val end = (start + windowSize).coerceAtMost(activeQueue.size)

                val windowIds = activeQueue.subList(start, end)
                val songs = resolveSongs(windowIds)
                Triple(songs, start, songs.toMediaItems())
            }

            if (queueGeneration.get() != expectedGen) return@launch

            val startIndex = windowSongs.indexOfFirst { it.id == currentSong.id }.coerceAtLeast(0)
            activeWindowStart = windowStart
            activePlaylist = windowSongs
            activePlaylistById = windowSongs.associateBy { it.id }

            try {
                // Mutate the queue around the active MediaItem instead of calling setMediaItems()
                // so ExoPlayer never interrupts, pauses, or re-buffers the current track.
                val currentIdx = controller.currentMediaItemIndex
                val currentItem = controller.currentMediaItem
                if (currentIdx != C.INDEX_UNSET && currentItem?.mediaId == currentSong.id) {
                    val totalCount = controller.mediaItemCount
                    if (currentIdx + 1 < totalCount) {
                        controller.removeMediaItems(currentIdx + 1, totalCount)
                    }
                    if (currentIdx > 0) {
                        controller.removeMediaItems(0, currentIdx)
                    }
                    val beforeItems = if (startIndex > 0) mediaItems.subList(0, startIndex) else emptyList()
                    val afterItems = if (startIndex + 1 < mediaItems.size) {
                        mediaItems.subList(startIndex + 1, mediaItems.size)
                    } else {
                        emptyList()
                    }
                    if (beforeItems.isNotEmpty()) {
                        controller.addMediaItems(0, beforeItems)
                    }
                    if (afterItems.isNotEmpty()) {
                        controller.addMediaItems(controller.mediaItemCount, afterItems)
                    }
                } else {
                    val wasPlaying = controller.playWhenReady
                    val currentPos = controller.currentPosition.coerceAtLeast(0L)
                    controller.setMediaItems(mediaItems, startIndex, currentPos)
                    controller.playWhenReady = wasPlaying
                }
            } catch (e: Exception) {
                Timber.e(e, "Queue reorder failed in setShuffleEnabled")
            }
        }
    }

    override fun toggleRepeatMode() {
        val nextMode = when (_repeatModeState.value) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_OFF
            else -> Player.REPEAT_MODE_OFF
        }
        _repeatModeState.value = nextMode
        mediaController?.repeatMode = nextMode
        scope.launch(dispatchers.io) {
            preferences.setRepeatMode(nextMode)
        }
    }

    override fun setPlaybackSpeed(speed: Float) {
        val clamped = PlaybackSessionCommands.clampSpeed(speed)
        _playbackSpeedState.value = clamped
        mediaController?.setPlaybackSpeed(clamped)
        scope.launch(dispatchers.io) {
            preferences.setPlaybackSpeed(clamped)
        }
    }

    override fun setLoopPointA(positionMs: Long?) {
        val song = _currentSong.value ?: return
        val rawPos = positionMs ?: progressState.value.currentPosition
        val duration = progressState.value.duration.takeIf { it > 0L } ?: song.duration.coerceAtLeast(0L)
        val clampedA = if (duration > 0L) rawPos.coerceIn(0L, duration) else rawPos.coerceAtLeast(0L)

        val currentLoop = abLoopState.value
        val existingEnd = (currentLoop as? ABLoopState.Active)?.takeIf { it.songId == song.id }?.endMs

        if (existingEnd != null && existingEnd >= clampedA + PlaybackSessionCommands.MIN_AB_LOOP_DURATION_MS) {
            sendABLoopCommand(song.id, clampedA, existingEnd)
        } else {
            sendABLoopCommand(song.id, clampedA, -1L)
        }
    }

    override fun setLoopPointB(positionMs: Long?) {
        val song = _currentSong.value ?: return
        val rawPos = positionMs ?: progressState.value.currentPosition
        val duration = progressState.value.duration.takeIf { it > 0L } ?: song.duration.coerceAtLeast(0L)
        val clampedB = if (duration > 0L) rawPos.coerceIn(0L, duration) else rawPos.coerceAtLeast(0L)

        val currentStart = when (val state = abLoopState.value) {
            is ABLoopState.PointASet -> if (state.songId == song.id) state.startMs else null
            is ABLoopState.Active -> if (state.songId == song.id) state.startMs else null
            ABLoopState.Off -> null
        }

        if (currentStart == null) {
            // If A wasn't set yet, treat start as 0 ms so users can tap B immediately.
            if (clampedB >= PlaybackSessionCommands.MIN_AB_LOOP_DURATION_MS) {
                sendABLoopCommand(song.id, 0L, clampedB)
            }
            return
        }

        if (clampedB >= currentStart + PlaybackSessionCommands.MIN_AB_LOOP_DURATION_MS) {
            sendABLoopCommand(song.id, currentStart, clampedB)
        } else if (currentStart >= clampedB + PlaybackSessionCommands.MIN_AB_LOOP_DURATION_MS) {
            // If user picked B earlier than A, swap them for convenience.
            sendABLoopCommand(song.id, clampedB, currentStart)
        }
    }

    override fun adjustLoopPointA(deltaMs: Long) {
        val current = abLoopState.value
        val song = _currentSong.value ?: return
        val duration = progressState.value.duration.takeIf { it > 0L } ?: song.duration.coerceAtLeast(0L)
        when (current) {
            is ABLoopState.PointASet -> if (current.songId == song.id) {
                val nextA = (current.startMs + deltaMs).let {
                    if (duration > 0L) it.coerceIn(0L, duration) else it.coerceAtLeast(0L)
                }
                sendABLoopCommand(song.id, nextA, -1L)
            }
            is ABLoopState.Active -> if (current.songId == song.id) {
                val maxA = (current.endMs - PlaybackSessionCommands.MIN_AB_LOOP_DURATION_MS).coerceAtLeast(0L)
                val nextA = (current.startMs + deltaMs).coerceIn(0L, maxA)
                sendABLoopCommand(song.id, nextA, current.endMs)
            }
            ABLoopState.Off -> Unit
        }
    }

    override fun adjustLoopPointB(deltaMs: Long) {
        val current = abLoopState.value as? ABLoopState.Active ?: return
        val song = _currentSong.value ?: return
        if (current.songId != song.id) return
        val duration = progressState.value.duration.takeIf { it > 0L } ?: song.duration.coerceAtLeast(0L)
        val minB = current.startMs + PlaybackSessionCommands.MIN_AB_LOOP_DURATION_MS
        val maxB = if (duration > minB) duration else Long.MAX_VALUE
        val nextB = (current.endMs + deltaMs).coerceIn(minB, maxB)
        sendABLoopCommand(song.id, current.startMs, nextB)
    }

    override fun clearABLoop() {
        sessionCoordinator.updateABLoopState(ABLoopState.Off)
        sendCustomCommand(PlaybackSessionCommands.COMMAND_CLEAR_AB_LOOP, Bundle.EMPTY)
    }

    private fun sendABLoopCommand(songId: String, startMs: Long, endMs: Long) {
        val optimistic = if (endMs >= startMs + PlaybackSessionCommands.MIN_AB_LOOP_DURATION_MS) {
            ABLoopState.Active(songId = songId, startMs = startMs, endMs = endMs)
        } else {
            ABLoopState.PointASet(songId = songId, startMs = startMs)
        }
        sessionCoordinator.updateABLoopState(optimistic)
        val args = Bundle().apply {
            putString(PlaybackSessionCommands.EXTRA_AB_SONG_ID, songId)
            putLong(PlaybackSessionCommands.EXTRA_AB_START_MS, startMs)
            putLong(PlaybackSessionCommands.EXTRA_AB_END_MS, endMs)
        }
        sendCustomCommand(PlaybackSessionCommands.COMMAND_SET_AB_LOOP, args)
    }

    override fun startSleepTimer(durationMs: Long) {
        if (durationMs <= 0L) return
        sessionCoordinator.updateSleepTimerState(
            SleepTimerState.Countdown(remainingMs = durationMs, totalMs = durationMs)
        )
        val args = Bundle().apply {
            putLong(PlaybackSessionCommands.EXTRA_TIMER_DURATION_MS, durationMs)
        }
        sendCustomCommand(PlaybackSessionCommands.COMMAND_START_SLEEP_TIMER, args)
    }

    override fun startSleepTimerEndOfTrack() {
        sessionCoordinator.updateSleepTimerState(SleepTimerState.EndOfTrack)
        sendCustomCommand(PlaybackSessionCommands.COMMAND_START_SLEEP_TIMER_END_OF_TRACK, Bundle.EMPTY)
    }

    override fun addSleepTimerMinutes(minutes: Int) {
        if (minutes <= 0) return
        val args = Bundle().apply {
            putInt(PlaybackSessionCommands.EXTRA_TIMER_ADD_MINUTES, minutes)
        }
        sendCustomCommand(PlaybackSessionCommands.COMMAND_ADD_SLEEP_TIMER_MINUTES, args)
    }

    override fun cancelSleepTimer() {
        sessionCoordinator.updateSleepTimerState(SleepTimerState.Off)
        sendCustomCommand(PlaybackSessionCommands.COMMAND_CANCEL_SLEEP_TIMER, Bundle.EMPTY)
    }

    override fun togglePlayPause() {
        val controller = mediaController ?: run {
            initializeController()
            return
        }
        if (controller.isPlaying) controller.pause() else controller.play()
    }

    override fun next() {
        mediaController?.seekToNext()
    }

    override fun previous() {
        mediaController?.seekToPrevious()
    }

    override fun seekTo(positionMs: Long) {
        progressTracker.onSeek(positionMs)
        mediaController?.seekTo(positionMs)
        persistCurrentSnapshot(positionMs)
    }

    override fun refreshSongMetadata(songId: String) {
        scope.launch(dispatchers.io) {
            val updatedSong = repository.getSongById(songId) ?: return@launch
            withContext(dispatchers.main) {
                applyUpdatedSongMetadata(updatedSong)
            }
        }
    }

    override fun refreshAlbumMetadata(albumId: Long) {
        val matchingSong = _currentSong.value?.takeIf { it.albumId == albumId }
        if (matchingSong != null) {
            refreshSongMetadata(matchingSong.id)
        }
    }

    private fun applyUpdatedSongMetadata(updatedSong: Song) {
        if (_currentSong.value?.id == updatedSong.id) {
            _currentSong.value = updatedSong
        }
        val idxInPlaylist = activePlaylist.indexOfFirst { it.id == updatedSong.id }
        if (idxInPlaylist >= 0) {
            val mutable = activePlaylist.toMutableList()
            mutable[idxInPlaylist] = updatedSong
            activePlaylist = mutable
            activePlaylistById = mutable.associateBy { it.id }
        }
        val controller = mediaController ?: return
        for (i in 0 until controller.mediaItemCount) {
            if (controller.getMediaItemAt(i).mediaId == updatedSong.id) {
                controller.replaceMediaItem(i, updatedSong.toMediaItem())
                break
            }
        }
    }

    override fun sendCustomCommand(action: String, args: Bundle) {
        scope.launch(dispatchers.main) {
            val controller = mediaController ?: run {
                Timber.w("MediaController not connected yet; custom command %s dropped", action)
                return@launch
            }
            controller.sendCustomCommand(SessionCommand(action, Bundle.EMPTY), args)
        }
    }

    override fun release() {
        externalShuffleJob?.cancel()
        externalShuffleJob = null
        externalRepeatJob?.cancel()
        externalRepeatJob = null
        playerListener?.let { mediaController?.removeListener(it) }
        controllerFuture?.let { MediaController.releaseFuture(it) }
        mediaController?.release()
        mediaController = null
        controllerFuture = null
        progressTracker.release()
        playJob?.cancel()
        shuffleJob?.cancel()
        expandJob?.cancel()
    }
}
