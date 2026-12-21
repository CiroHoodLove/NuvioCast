package com.nuvio.tv.core.image

import androidx.compose.runtime.mutableStateOf
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * While a video plays (the Live TV / Sports player is open) pictures are fetched and decoded one at a time, so the stream keeps
 * the network and the decoder to itself. Off otherwise: requests run in parallel as before. Switched by MuiPlayer.
 */
class PlaybackDecodeGate : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult =
        if (playing) one.withPermit { chain.proceed() } else chain.proceed()

    companion object {
        // Snapshot state, not a plain volatile: composables that gate decorative work on
        // playback (shimmers) must recompose the moment playback starts or stops. Plain
        // reads/writes keep the same API for the interceptor and MuiPlayer.
        private val playingState = mutableStateOf(false)

        var playing: Boolean
            get() = playingState.value
            set(value) {
                playingState.value = value
                // Refresh v2 G2: the player layer owns the playback signal. MuiPlayer
                // raises this before playback starts, so refresh cancels on intent;
                // clearing it starts the 60 s zap grace in AppHealthGate.
                if (value) {
                    com.nuvio.tv.refresh.AppHealthGate.onPlaybackIntent()
                } else {
                    com.nuvio.tv.refresh.AppHealthGate.onPlaybackState(
                        false,
                        android.os.SystemClock.elapsedRealtime(),
                    )
                }
            }

        private val one = Semaphore(1)
    }
}
