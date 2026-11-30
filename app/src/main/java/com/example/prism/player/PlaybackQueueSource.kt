package com.example.prism.player

import com.example.prism.data.entity.Song

/**
 * Describes the source context for a playback queue, used by [PlaybackManager.playSong]
 * to resolve the correct ordered song ID list from the database without passing large
 * in-memory [Song] lists across the UI→player boundary.
 *
 * - [AllLibrary]: shuffles / plays through the entire library (default).
 * - [Album]: plays through a specific album (ordered by track, then title).
 * - [Artist]: plays through all songs by a given artist (ordered by title).
 * - [Playlist]: plays through a named playlist (ordered by user-defined position).
 * - [CustomSongs]: caller provides an explicit in-memory list; used when the list is
 *   already available (e.g. small local collections) to avoid a redundant DB round-trip.
 */
sealed interface PlaybackQueueSource {
    /** Queue the entire library ordered by title. */
    data object AllLibrary : PlaybackQueueSource

    /** Queue all songs in [albumId] ordered by track number, then title. */
    data class Album(val albumId: Long) : PlaybackQueueSource

    /** Queue all songs by [artistName] ordered by title. */
    data class Artist(val artistName: String) : PlaybackQueueSource

    /** Queue songs in [playlistId] ordered by their playlist position. */
    data class Playlist(val playlistId: Long) : PlaybackQueueSource

    /**
     * Queue an explicit, caller-supplied list of songs. Use when the list is already
     * in memory (e.g. PlaylistsTab, AddToPlaylistDialog) to avoid a DB round-trip.
     */
    data class CustomSongs(val songs: List<Song>) : PlaybackQueueSource
}
