package com.example.prism

import android.app.Application
import android.content.Context
import android.os.StrictMode
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import com.example.prism.data.artwork.AlbumArtFetcher
import com.example.prism.data.artwork.AlbumArtworkKeyer
import com.example.prism.data.db.DatabaseMaintenance
import com.example.prism.domain.repository.ScannerRepository
import com.example.prism.data.artwork.SongArtworkKeyer
import com.example.prism.core.di.appModule
import com.example.prism.BuildConfig
import com.example.prism.core.util.DispatcherProvider
import com.example.prism.core.util.StartupMetrics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import com.example.prism.domain.repository.EqualizerRepository
import okio.Path.Companion.toPath
import org.koin.android.ext.android.get
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.context.startKoin
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import timber.log.Timber

class PrismApplication : Application(), SingletonImageLoader.Factory {

    override fun onCreate() {
        StartupMetrics.start()                             // ← Phase 0: absolute t0
        super.onCreate()
        StartupMetrics.mark("super.onCreate done")         // ← Phase 1

        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .penaltyLog()
                    .build(),
            )
        }

        startKoin {
            if (BuildConfig.DEBUG) {
                androidLogger(org.koin.core.logger.Level.ERROR)
            }
            androidContext(this@PrismApplication)
            modules(appModule)
        }
        StartupMetrics.mark("startKoin done")              // ← Phase 2

        // Defer MediaStore observation and Coil initialization to first onStart (one-shot).
        // Removing the observer after first start prevents redundant startObserving() calls
        // on every background/foreground transition, and avoids competing with frame 1.
        val appScope: CoroutineScope = get()
        val dispatchers: DispatcherProvider = get()
        val processLifecycle = ProcessLifecycleOwner.get().lifecycle
        var initialized = false
        processLifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                if (!initialized) {
                    initialized = true
                    appScope.launch(dispatchers.io) {
                        SingletonImageLoader.get(this@PrismApplication)
                        val scannerRepository: ScannerRepository = get()
                        scannerRepository.startObserving()
                    }
                } else {
                    get<com.example.prism.player.floating.FloatingExperienceController>().hideIfAutoShown()
                }
            }

            override fun onStop(owner: LifecycleOwner) {
                appScope.launch(dispatchers.io + NonCancellable) {
                    get<EqualizerRepository>().flush()
                    get<DatabaseMaintenance>().optimize()
                }
                appScope.launch(dispatchers.main) {
                    val settings = get<com.example.prism.data.preferences.SettingsPreferences>().getSettings()
                    val playbackManager = get<com.example.prism.player.PlaybackManager>()
                    val floatingController = get<com.example.prism.player.floating.FloatingExperienceController>()
                    if (
                        settings.floatingMode == com.example.prism.data.preferences.FloatingExperienceMode.OVERLAY &&
                        settings.autoShowFloatingOnBackground &&
                        playbackManager.isPlayingState.value &&
                        com.example.prism.player.floating.OverlayPermissionHelper.canDrawOverlays(this@PrismApplication)
                    ) {
                        floatingController.showAuto()
                    }
                }
            }
        })
        StartupMetrics.mark("scopes resolved")             // ← Phase 3
    }


    override fun newImageLoader(context: Context): ImageLoader {
        return ImageLoader.Builder(context)
            .precision(coil3.size.Precision.INEXACT)
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, 0.20) // 20% RAM for artwork to balance smooth scrolling and low-RAM headroom
                    .build()
            }
            .diskCache {
                val diskCacheDir = context.cacheDir.resolve("coil_image_cache").apply {
                    if (!exists()) {
                        mkdirs()
                    }
                }
                if (BuildConfig.DEBUG && (!diskCacheDir.exists() || !diskCacheDir.canWrite())) {
                    Timber.tag("PrismDiskCache").w(
                        "Coil disk cache directory not writable: %s (exists=%s, canWrite=%s)",
                        diskCacheDir.absolutePath,
                        diskCacheDir.exists(),
                        diskCacheDir.canWrite(),
                    )
                }
                DiskCache.Builder()
                    .directory(diskCacheDir.absolutePath.toPath())
                    .maxSizeBytes(128L * 1024 * 1024) // 128 MB disk cache
                    .build()
            }
            // Limit concurrent fetcher coroutines so fast-fling scrolling doesn't saturate
            // Dispatchers.IO and starve the main thread. Coil's default is unbounded.
            .fetcherCoroutineContext(kotlinx.coroutines.Dispatchers.IO.limitedParallelism(10))
            .decoderCoroutineContext(kotlinx.coroutines.Dispatchers.Default.limitedParallelism(4))
            .components {
                add(coil3.network.okhttp.OkHttpNetworkFetcherFactory())
                add(coil3.svg.SvgDecoder.Factory())
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    add(coil3.gif.AnimatedImageDecoder.Factory())
                } else {
                    add(coil3.gif.GifDecoder.Factory())
                }
                add(SongArtworkKeyer())
                add(AlbumArtworkKeyer())
                add(com.example.prism.data.artwork.MediaStoreArtworkKeyer())
                add(AlbumArtFetcher.SongFactory())
                add(AlbumArtFetcher.AlbumFactory())
                add(AlbumArtFetcher.UriFactory(libraryRepositoryProvider = { get() }))
            }
            .build()
    }
}