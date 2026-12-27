package com.nuvio.tv.core.image

import androidx.compose.runtime.mutableStateOf
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.request.ImageResult
import coil3.request.SuccessResult
import coil3.request.transformations
import coil3.size.Size
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * While a video plays (the Live TV / Sports player is open) pictures are fetched and decoded one at a time, so the stream keeps
 * the network and the decoder to itself. Off otherwise: requests run in parallel as before. Switched by MuiPlayer.
 *
 * Pictures already in the memory cache cost neither, so they don't wait in that line. Coil looks in
 * the cache after the interceptors, so the gate remembers which cache entry each request ended up in.
 */
class PlaybackDecodeGate(private val memoryCache: () -> MemoryCache?) : Interceptor {

    private data class Wanted(
        val data: String,
        val size: Size,
        val transformations: List<String>,
        val extras: Map<String, String>,
        val explicitKey: String?,
    )

    private val loaded = object : LinkedHashMap<Wanted, MemoryCache.Key>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Wanted, MemoryCache.Key>): Boolean =
            size > REMEMBERED
    }

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val wanted = wantedBy(chain)
        val result = if (playing && !inMemory(wanted)) one.withPermit { chain.proceed() } else chain.proceed()
        // Not when another interceptor swapped in a fallback picture: the first address still has to be fetched.
        if (wanted != null && result is SuccessResult && result.request.data == chain.request.data) {
            result.memoryCacheKey?.let { key -> synchronized(loaded) { loaded[wanted] = key } }
        }
        return result
    }

    private fun wantedBy(chain: Interceptor.Chain): Wanted? {
        val request = chain.request
        if (!request.memoryCachePolicy.readEnabled) return null
        // Addresses and files only: other data (bytes, bitmaps) must not be kept alive here.
        val data = when (val d = request.data) {
            is String -> d
            is coil3.Uri -> d.toString()
            is android.net.Uri -> d.toString()
            is java.io.File -> d.path
            else -> return null
        }
        return Wanted(data, chain.size, request.transformations.map { it.cacheKey }, request.memoryCacheKeyExtras, request.memoryCacheKey)
    }

    private fun inMemory(wanted: Wanted?): Boolean {
        if (wanted == null) return false
        val key = synchronized(loaded) { loaded[wanted] } ?: return false
        return memoryCache()?.get(key) != null
    }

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

        private const val REMEMBERED = 512
    }
}
