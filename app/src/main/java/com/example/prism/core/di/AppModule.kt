package com.example.prism.core.di

import com.example.prism.core.util.DefaultDispatcherProvider
import com.example.prism.core.util.DispatcherProvider
import com.example.prism.data.artwork.AlbumArtFetcher
import com.example.prism.data.db.AppDatabase
import com.example.prism.data.db.DatabaseMaintenance
import com.example.prism.data.media.MusicScannerManager
import com.example.prism.data.repository.LibraryRepositoryImpl
import com.example.prism.data.repository.LyricsRepositoryImpl
import com.example.prism.data.repository.PlaylistRepositoryImpl
import com.example.prism.domain.repository.LibraryRepository
import com.example.prism.domain.repository.LyricsRepository
import com.example.prism.domain.repository.PlaylistRepository
import com.example.prism.domain.repository.ScannerRepository
import com.example.prism.data.preferences.EqualizerPreferences
import com.example.prism.data.preferences.PlaybackPreferences
import com.example.prism.data.preferences.SettingsPreferences
import com.example.prism.data.repository.EqualizerRepositoryImpl
import com.example.prism.domain.repository.EqualizerRepository
import com.example.prism.player.CustomCommandDispatcher
import com.example.prism.player.PlaybackManager
import com.example.prism.player.PlaybackManagerImpl
import com.example.prism.player.PlaybackSessionCoordinator
import com.example.prism.player.SystemVolumeController
import com.example.prism.data.media.SongDetailsResolver
import com.example.prism.player.floating.FloatingExperienceController
import com.example.prism.player.floating.OverlayFloatingController
import com.example.prism.player.ProgressTracker
import com.example.prism.player.effects.EqualizerAudioProcessor
import com.example.prism.player.effects.EqualizerController
import com.example.prism.player.effects.EqualizerControllerImpl
import com.example.prism.ui.equalizer.EqualizerViewModel
import com.example.prism.ui.library.LibraryViewModel
import com.example.prism.ui.player.LyricsViewModel
import com.example.prism.ui.player.PlaybackViewModel
import com.example.prism.ui.settings.SettingsViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val appModule = module {
    single<DispatcherProvider> { DefaultDispatcherProvider() }
    single { CoroutineScope(SupervisorJob() + get<DispatcherProvider>().default) }
    single { AppDatabase.build(get(), get()) }
    single { DatabaseMaintenance(database = get()) }
    single { com.example.prism.data.artwork.ArtworkStorage(dispatchers = get()) }
    single<LibraryRepository> {
        val appScope: CoroutineScope = get()
        val appDispatchers: DispatcherProvider = get()
        val appContext: android.content.Context = get()
        val artworkStorage: com.example.prism.data.artwork.ArtworkStorage = get()
        LibraryRepositoryImpl(
            database = get(),
            dispatchers = appDispatchers,
            context = appContext,
            artworkStorage = artworkStorage,
            onArtworkChanged = { AlbumArtFetcher.clearNegativeCache() },
            onSongArtworkUpdated = { songId ->
                get<PlaybackManager>().refreshSongMetadata(songId)
            },
            onAlbumCoverUpdated = { albumId ->
                get<PlaybackManager>().refreshAlbumMetadata(albumId)
            },
            onOldArtworkReplaced = { oldUri ->
                appScope.launch(appDispatchers.io + NonCancellable) {
                    artworkStorage.deleteIfInternalFile(appContext, oldUri)
                }
            },
        )
    }
    single<PlaylistRepository> { PlaylistRepositoryImpl(database = get(), dispatchers = get()) }

    single { com.example.prism.data.preferences.ScanPreferences(context = get()) }

    single<ScannerRepository> {
        MusicScannerManager(
            app = get(),
            scope = get(),
            database = get(),
            dispatchers = get(),
            scanPreferences = get(),
            artworkStorage = get(),
        )
    }

    single { PlaybackPreferences(context = get()) }

    single { SettingsPreferences(context = get()) }

    single { PlaybackSessionCoordinator() }

    single { SystemVolumeController(context = get(), dispatchers = get(), scope = get()) }

    single { SongDetailsResolver(context = get(), dispatchers = get()) }

    single { ProgressTracker(dispatchers = get(), scope = get()) }

    single {
        PlaybackManagerImpl(
            app = get(),
            repository = get<LibraryRepository>(),
            playlistRepository = get<PlaylistRepository>(),
            preferences = get(),
            dispatchers = get(),
            scope = get(),
            progressTracker = get(),
            scannerRepository = get<ScannerRepository>(),
            sessionCoordinator = get(),
            settingsPreferences = get(),
        )
    }
    single<PlaybackManager> { get<PlaybackManagerImpl>() }
    single<CustomCommandDispatcher> { get<PlaybackManagerImpl>() }

    single<LyricsRepository> {
        LyricsRepositoryImpl(
            context = get(),
            database = get(),
            dispatchers = get(),
        )
    }

    single { EqualizerPreferences(context = get()) }

    single<EqualizerRepository> {
        EqualizerRepositoryImpl(
            preferences = get(),
            scope = get(),
            dispatchers = get(),
        )
    }

    single { EqualizerAudioProcessor() }

    single<EqualizerController> {
        EqualizerControllerImpl(
            equalizerRepository = get(),
            commandDispatcher = get(),
            scope = get(),
            dispatchers = get(),
        )
    }

    viewModel {
        LibraryViewModel(
            libraryRepository = get<LibraryRepository>(),
            playlistRepository = get<PlaylistRepository>(),
            scannerRepository = get<ScannerRepository>(),
            dispatchers = get(),
        )
    }
    viewModel {
        PlaybackViewModel(
            playbackManager = get(),
            volumeController = get(),
            songDetailsResolver = get(),
        )
    }
    viewModel { LyricsViewModel(lyricsRepository = get(), dispatchers = get()) }
    viewModel {
        EqualizerViewModel(
            repository = get<EqualizerRepository>(),
            controller = get<EqualizerController>(),
            dispatchers = get<DispatcherProvider>(),
        )
    }

    single<FloatingExperienceController> {
        OverlayFloatingController(
            context = get(),
            settingsPreferences = get(),
        )
    }

    viewModel {
        SettingsViewModel(
            settingsPreferences = get(),
            floatingController = get(),
        )
    }
}
