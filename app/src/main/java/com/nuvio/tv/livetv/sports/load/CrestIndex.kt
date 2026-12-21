package com.nuvio.tv.livetv.sports.load

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

enum class CrestStatus {
    RESOLVED,
    MISS
}

data class CrestRef(
    val key: String,
    val kind: TeamKind,
    val provider: CrestProvider?,
    val url: String?,
    val diskKey: String?,
    val bytes: Int,
    val status: CrestStatus,
    val resolvedAt: Long,
    val missUntil: Long,
    val missCount: Int,
    val reason: String? = null,
    val candidateSignature: String = "",
    val tsdbAttempted: Boolean = false,
    val tsdbMissed: Boolean = false,
    val espnAttempted: Boolean = false,
    val espnMissed: Boolean = false
) {
    fun toAttemptState(): CrestAttemptState = CrestAttemptState(
        crestAttempted = tsdbAttempted || espnAttempted,
        tsdbAttempted = tsdbAttempted,
        tsdbMissed = tsdbMissed,
        espnAttempted = espnAttempted,
        espnMissed = espnMissed
    )

    /**
     * Conservative 32-bit ART heap estimate including object & ConcurrentHashMap node overhead.
     */
    fun estimatedHeapBytes(): Int {
        var sum = BASE_ENTRY_OVERHEAD_BYTES
        sum += strBytes(key)
        sum += strBytes(url)
        sum += strBytes(diskKey)
        sum += strBytes(reason)
        sum += strBytes(candidateSignature)
        return sum
    }

    private fun strBytes(s: String?): Int = if (s == null) 0 else 40 + (s.length * 2)

    companion object {
        private const val BASE_ENTRY_OVERHEAD_BYTES = 160
    }
}

/**
 * O(1) main-thread-readable crest index capped at 3000 entries and 1 MB (design section 8.2).
 * Eviction prefers dropping expired MISS entries first, then oldest MISS, then oldest RESOLVED.
 */
class CrestIndex(
    val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val map = ConcurrentHashMap<String, CrestRef>()
    private val estimatedBytes = AtomicLong(0L)
    private val writeLock = Any()
    private val changeVersion = AtomicLong(0L)

    @Volatile
    private var changeListener: ((Long) -> Unit)? = null

    /** O(1), non-blocking, safe to call on the main thread during Compose bind. */
    fun get(key: String): CrestRef? = map[key]

    fun size(): Int = map.size

    fun estimatedHeapBytes(): Long = estimatedBytes.get()

    fun version(): Long = changeVersion.get()

    fun setChangeListener(listener: ((Long) -> Unit)?) {
        changeListener = listener
    }

    fun put(ref: CrestRef, emitChange: Boolean = true): List<String> {
        val evictedKeys = ArrayList<String>()
        synchronized(writeLock) {
            val prev = map.put(ref.key, ref)
            val delta = ref.estimatedHeapBytes().toLong() - (prev?.estimatedHeapBytes()?.toLong() ?: 0L)
            estimatedBytes.addAndGet(delta)
            enforceCapsLocked(clockMs(), evictedKeys)
        }
        if (emitChange) notifyChanged()
        return evictedKeys
    }

    fun remove(key: String, emitChange: Boolean = true): CrestRef? {
        val removed = synchronized(writeLock) {
            val r = map.remove(key)
            if (r != null) estimatedBytes.addAndGet(-r.estimatedHeapBytes().toLong())
            r
        }
        if (removed != null && emitChange) notifyChanged()
        return removed
    }

    fun clear(emitChange: Boolean = true) {
        synchronized(writeLock) {
            map.clear()
            estimatedBytes.set(0L)
        }
        if (emitChange) notifyChanged()
    }

    fun snapshot(): List<CrestRef> = ArrayList(map.values)

    private fun enforceCapsLocked(nowMs: Long, evictedOut: MutableList<String>) {
        if (map.size <= maxEntries && estimatedBytes.get() <= maxBytes) return

        // Sort eviction order: expired MISS first, then active MISS oldest first, then RESOLVED oldest first
        val candidates = map.values.sortedWith(
            compareBy<CrestRef>(
                { ref ->
                    when {
                        ref.status == CrestStatus.MISS && ref.missUntil <= nowMs -> 0
                        ref.status == CrestStatus.MISS -> 1
                        else -> 2
                    }
                },
                { ref ->
                    if (ref.status == CrestStatus.MISS) ref.missUntil else ref.resolvedAt
                },
                { it.key }
            )
        )

        for (candidate in candidates) {
            if (map.size <= maxEntries && estimatedBytes.get() <= maxBytes) break
            val removed = map.remove(candidate.key)
            if (removed != null) {
                estimatedBytes.addAndGet(-removed.estimatedHeapBytes().toLong())
                evictedOut.add(removed.key)
            }
        }
    }

    private fun notifyChanged() {
        val v = changeVersion.incrementAndGet()
        changeListener?.invoke(v)
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 3000
        const val DEFAULT_MAX_BYTES = 1_048_576L // 1 MB
    }
}
