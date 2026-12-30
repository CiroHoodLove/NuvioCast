package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.EpgProgram

/** Complete now/next reads, independent of optional browsed hours. Accessed under rangeMutex. */
internal class GuideNowNext {
    private data class Read(val at: Long, val programs: List<EpgProgram>)
    private val reads = HashMap<String, Read>()
    private val pending = HashMap<String, Long>()
    private var sequence = 0L
    private var lastRetainedKeys: Set<String>? = null
    private var dueCacheKeys: Set<String>? = null
    private var earliestDueAt = Long.MIN_VALUE
    private var latestReadAt = Long.MIN_VALUE
    private var cachedPrograms: Map<String, List<EpgProgram>>? = null
    data class Request internal constructor(val id: Long, val keys: List<String>, val at: Long)

    private fun invalidateDueCache() {
        dueCacheKeys = null
        earliestDueAt = Long.MIN_VALUE
        latestReadAt = Long.MIN_VALUE
    }

    fun clear() {
        reads.clear()
        pending.clear()
        lastRetainedKeys = null
        cachedPrograms = null
        invalidateDueCache()
    }

    fun removeAll(keys: Collection<String>) {
        var removedAny = false
        keys.forEach {
            if (reads.remove(it) != null) removedAny = true
            pending.remove(it)
        }
        if (removedAny) {
            lastRetainedKeys = null
            cachedPrograms = null
            invalidateDueCache()
        }
    }

    fun retainKeys(keys: Set<String>) {
        if (keys === lastRetainedKeys) return
        val removedReads = reads.keys.retainAll(keys)
        pending.keys.retainAll(keys)
        lastRetainedKeys = keys
        if (removedReads) {
            cachedPrograms = null
            invalidateDueCache()
        } else if (dueCacheKeys !== keys) {
            invalidateDueCache()
        }
    }

    /** Request order, rather than wall-clock order, also permits intentional backward offsets. */
    fun request(keys: Collection<String>, at: Long): Request {
        val request = Request(++sequence, keys.toList(), at)
        request.keys.forEach { pending[it] = request.id }
        return request
    }

    /** Refill at programme boundaries, or retry a missing guide after five minutes. */
    fun due(keys: Collection<String>, at: Long): List<String> {
        if (keys === dueCacheKeys && at >= latestReadAt && at < earliestDueAt) return emptyList()
        var out: ArrayList<String>? = null
        val trackBounds = keys === lastRetainedKeys
        var minDue = Long.MAX_VALUE
        var maxAt = Long.MIN_VALUE
        var allPresent = true
        for (key in keys) {
            val read = reads[key]
            val isDue = if (read == null) {
                allPresent = false
                true
            } else {
                val dueAt = if (read.programs.isEmpty()) read.at + EMPTY_RETRY_MS else read.programs.first().stopMs
                if (at < read.at || dueAt <= at) true else {
                    if (trackBounds) {
                        if (dueAt < minDue) minDue = dueAt
                        if (read.at > maxAt) maxAt = read.at
                    }
                    false
                }
            }
            if (isDue) (out ?: ArrayList<String>().also { out = it }).add(key)
        }
        if (out == null) {
            if (trackBounds && allPresent) {
                dueCacheKeys = keys
                earliestDueAt = minDue
                latestReadAt = maxAt
            }
            return emptyList()
        }
        return out!!
    }

    fun record(keys: Collection<String>, programs: Map<String, List<EpgProgram>>, at: Long): Boolean =
        record(request(keys, at), programs)

    /** Returns true when at least one channel's non-empty programme list changed. */
    fun record(request: Request, programs: Map<String, List<EpgProgram>>): Boolean {
        var changed = false
        var updated = false
        request.keys.forEach { key ->
            if (pending[key] == request.id) {
                val prev = reads[key]
                val next = programs[key].orEmpty()
                if (prev == null) {
                    if (next.isNotEmpty()) changed = true
                } else if (prev.programs !== next && (prev.programs.isNotEmpty() || next.isNotEmpty()) && prev.programs != next) {
                    changed = true
                }
                reads[key] = Read(request.at, next)
                pending.remove(key)
                updated = true
            }
        }
        if (updated) invalidateDueCache()
        if (changed) cachedPrograms = null
        return changed
    }

    fun programs(): Map<String, List<EpgProgram>> = cachedPrograms ?: buildMap {
        reads.forEach { (key, read) -> if (read.programs.isNotEmpty()) put(key, read.programs) }
    }.also { cachedPrograms = it }

    companion object { private const val EMPTY_RETRY_MS = 5 * 60_000L }
}
