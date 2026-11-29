package com.example.prism.data.media

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import androidx.room.Room
import com.example.prism.core.util.DispatcherProvider
import com.example.prism.data.db.AppDatabase
import com.example.prism.data.entity.Song
import com.example.prism.data.preferences.ScanPreferences
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowContentResolver

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class MediaStoreScannerTest {

    private val testDispatcher = StandardTestDispatcher()
    private val scannerScope = CoroutineScope(SupervisorJob() + testDispatcher)
    private val dispatchers = object : DispatcherProvider {
        override val main: CoroutineDispatcher = testDispatcher
        override val io: CoroutineDispatcher = testDispatcher
        override val default: CoroutineDispatcher = testDispatcher
    }

    private lateinit var app: Application
    private lateinit var database: AppDatabase
    private lateinit var scanPreferences: ScanPreferences
    private var mediaRows: List<Triple<Long, Long, String>> = emptyList()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        app = RuntimeEnvironment.getApplication()
        Shadows.shadowOf(app).grantPermissions(
            Manifest.permission.READ_MEDIA_AUDIO,
            Manifest.permission.READ_EXTERNAL_STORAGE,
        )
        database = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        scanPreferences = mockk(relaxed = true)
        coEvery { scanPreferences.getLastScanTimestamp() } returns 1000L
        coEvery { scanPreferences.getLastFullReconcileTimestamp() } returns 0L

        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?,
            ): Cursor {
                val cols = projection ?: arrayOf(MediaStore.Audio.Media._ID)
                val cursor = MatrixCursor(cols)
                val rowsToEmit = if (selection?.contains("IN (") == true && selectionArgs != null) {
                    val requestedIds = selectionArgs.mapNotNull { it.toLongOrNull() }.toSet()
                    mediaRows.filter { it.first in requestedIds }
                } else {
                    mediaRows
                }
                for ((id, dateMod, title) in rowsToEmit) {
                    val row = Array<Any?>(cols.size) { idx ->
                        when (cols[idx]) {
                            MediaStore.Audio.Media._ID -> id
                            MediaStore.Audio.Media.DATE_MODIFIED -> dateMod
                            MediaStore.Audio.Media.TITLE -> title
                            MediaStore.Audio.Media.ARTIST -> "Artist $id"
                            MediaStore.Audio.Media.ALBUM -> "Album $id"
                            MediaStore.Audio.Media.ALBUM_ID -> id
                            MediaStore.Audio.Media.DURATION -> 180_000L
                            MediaStore.Audio.Media.TRACK -> 1
                            else -> null
                        }
                    }
                    cursor.addRow(row)
                }
                return cursor
            }

            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        }
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, provider)
    }

    @After
    fun tearDown() {
        scannerScope.cancel()
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun noChangesScan_skipsLastScanTimestampWrite() = kotlinx.coroutines.runBlocking {
        database.songDao().insertAllIgnore(
            listOf(
                Song(
                    id = "10",
                    title = "Track 10",
                    artist = "Artist 10",
                    album = "Album 10",
                    albumId = 10L,
                    mediaUri = "content://media/external/audio/media/10",
                    artworkUri = "",
                    duration = 180_000L,
                    dateModified = 500L,
                )
            )
        )
        mediaRows = listOf(Triple(10L, 500L, "Track 10"))

        val scanner = MediaStoreScannerImpl(
            app = app,
            scope = scannerScope,
            database = database,
            dispatchers = dispatchers,
            scanPreferences = scanPreferences,
        )
        scanner.triggerScan()
        testDispatcher.scheduler.advanceUntilIdle()

        // No additions, modifications, or deletions -> must NOT fsync DataStore timestamp
        coVerify(exactly = 0) { scanPreferences.setLastScanTimestamp(any()) }
        assertEquals(1, database.songDao().getSongCountSync())
    }

    @Test
    fun addedSongInMediaStore_upsertsAndPersistsTimestamp() = kotlinx.coroutines.runBlocking {
        database.songDao().insertAllIgnore(
            listOf(
                Song(
                    id = "10",
                    title = "Track 10",
                    artist = "Artist 10",
                    album = "Album 10",
                    albumId = 10L,
                    mediaUri = "content://media/external/audio/media/10",
                    artworkUri = "",
                    duration = 180_000L,
                    dateModified = 500L,
                )
            )
        )
        mediaRows = listOf(
            Triple(10L, 500L, "Track 10"),
            Triple(20L, 600L, "New Track 20"),
        )

        val scanner = MediaStoreScannerImpl(
            app = app,
            scope = scannerScope,
            database = database,
            dispatchers = dispatchers,
            scanPreferences = scanPreferences,
        )
        scanner.triggerScan()
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify(exactly = 1) { scanPreferences.setLastScanTimestamp(any()) }
        assertEquals(2, database.songDao().getSongCountSync())
    }
}
