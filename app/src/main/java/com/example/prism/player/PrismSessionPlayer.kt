package com.example.prism.player

import androidx.annotation.OptIn
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Wraps the underlying `ExoPlayer` for [androidx.media3.session.MediaSession] so that:
 * - `ExoPlayer` itself stays in linear (`shuffleModeEnabled = false`) mode and plays the
 *   pre-shuffled window supplied by [PlaybackManagerImpl] without double-shuffling.
 * - `MediaSession`, system notifications, Wear OS, and Android Auto see the true managed
 *   shuffle state and route shuffle toggle requests through [onShuffleRequested].
 */
@OptIn(UnstableApi::class)
class PrismSessionPlayer(
    player: Player,
    initialShuffleEnabled: Boolean = false,
    private val onShuffleRequested: (Boolean) -> Unit,
) : ForwardingSimpleBasePlayer(player) {

    @Volatile
    private var managedShuffleEnabled: Boolean = initialShuffleEnabled

    fun setManagedShuffleEnabled(enabled: Boolean) {
        if (managedShuffleEnabled == enabled) return
        managedShuffleEnabled = enabled
        invalidateState()
    }

    fun getManagedShuffleEnabled(): Boolean = managedShuffleEnabled

    override fun getState(): SimpleBasePlayer.State {
        return super.getState()
            .buildUpon()
            .setShuffleModeEnabled(managedShuffleEnabled)
            .build()
    }

    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> {
        onShuffleRequested(shuffleModeEnabled)
        return Futures.immediateVoidFuture()
    }
}
