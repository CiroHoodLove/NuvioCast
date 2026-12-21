package com.nuvio.tv.livetv.sports.load

import com.nuvio.tv.livetv.sports.load.MiniJson.boolOrDefault
import com.nuvio.tv.livetv.sports.load.MiniJson.intOrDefault
import com.nuvio.tv.livetv.sports.load.MiniJson.longOrDefault
import com.nuvio.tv.livetv.sports.load.MiniJson.stringOrNull
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Append-only JSONL persistence for CrestIndex with atomic compaction at 2x live size
 * and negative-cache ladder: 24 h / 3 d / 14 d (design section 8.2 & 8.6).
 *
 * Call load() off the main thread on first Sports or TV surface, never at cold start.
 */
class CrestStore(
    private val file: File,
    val index: CrestIndex,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val minCompactRecords: Int = DEFAULT_MIN_COMPACT_RECORDS,
    private val logger: (String) -> Unit = {}
) {
    private val ioLock = Any()
    private val loaded = AtomicBoolean(false)
    private var totalRecordsOnDisk: Int = 0

    fun isLoaded(): Boolean = loaded.get()

    fun diskRecordCount(): Int = synchronized(ioLock) { totalRecordsOnDisk }

    /**
     * Loads `crest_index.jsonl` into [index]. Must be called off the main thread.
     * Tolerates truncated/corrupt trailing lines from a mid-append crash.
     */
    fun load(): Int = synchronized(ioLock) {
        if (!file.exists()) {
            totalRecordsOnDisk = 0
            loaded.set(true)
            return 0
        }
        index.clear(emitChange = false)
        var parsedRecords = 0
        var skippedLines = 0
        val tempMap = LinkedHashMap<String, CrestRef>()

        file.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.forEach { rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty()) return@forEach
                try {
                    val obj = MiniJson.parseObject(line)
                    val op = obj.stringOrNull("op") ?: "put"
                    val key = obj.stringOrNull("key") ?: return@forEach
                    parsedRecords++
                    if (op == "del") {
                        tempMap.remove(key)
                    } else {
                        val ref = deserializeRef(key, obj)
                        if (ref != null) {
                            tempMap[key] = ref
                        }
                    }
                } catch (_: Exception) {
                    skippedLines++
                }
            }
        }

        if (skippedLines > 0) {
            logger("CrestStore skipped $skippedLines malformed JSONL line(s) during load")
        }

        for (ref in tempMap.values) {
            index.put(ref, emitChange = false)
        }
        totalRecordsOnDisk = parsedRecords
        loaded.set(true)
        if (tempMap.isNotEmpty()) {
            // Single conflated wake-up for UI bound before off-main load completed.
            index.put(tempMap.values.last(), emitChange = true)
        }
        index.size()
    }

    fun recordResolved(
        key: String,
        kind: TeamKind,
        provider: CrestProvider,
        url: String,
        diskKey: String,
        bytes: Int,
        candidateSignature: String,
        priorAttemptState: CrestAttemptState? = null
    ): CrestRef {
        val now = clockMs()
        val prev = priorAttemptState ?: index.get(key)?.toAttemptState() ?: CrestAttemptState.NONE
        val ref = CrestRef(
            key = key,
            kind = kind,
            provider = provider,
            url = url,
            diskKey = diskKey,
            bytes = bytes,
            status = CrestStatus.RESOLVED,
            resolvedAt = now,
            missUntil = 0L,
            missCount = 0,
            reason = null,
            candidateSignature = candidateSignature,
            tsdbAttempted = prev.tsdbAttempted || provider == CrestProvider.TSDB,
            tsdbMissed = if (provider == CrestProvider.TSDB) false else prev.tsdbMissed,
            espnAttempted = prev.espnAttempted || provider == CrestProvider.ESPN,
            espnMissed = if (provider == CrestProvider.ESPN) false else prev.espnMissed
        )
        putAndPersist(ref)
        return ref
    }

    /**
     * Records a definitive miss with the 24 h / 3 d / 14 d ladder (design section 8.6).
     * Never call this for HTTP 429 or transient network failures.
     *
     * [advanceLadder] = false records the miss (attempt flags, missUntil) without
     * stepping the ladder: closing the second candidate of a two-candidate national
     * inside one resolve cycle must not jump the wait from 24 h to 3 d (review M2).
     */
    fun recordMiss(
        key: String,
        kind: TeamKind,
        provider: CrestProvider?,
        reason: String,
        candidateSignature: String,
        advanceLadder: Boolean = true
    ): CrestRef {
        val now = clockMs()
        val existing = index.get(key)
        val sameContext = existing != null &&
            existing.kind == kind &&
            existing.candidateSignature == candidateSignature

        val newMissCount = when {
            sameContext && existing.status == CrestStatus.MISS && advanceLadder -> existing.missCount + 1
            sameContext && existing.status == CrestStatus.MISS -> existing.missCount.coerceAtLeast(1)
            else -> 1
        }
        val waitMs = negativeCacheWaitMs(newMissCount)
        val prevTsdbAttempted = if (sameContext) existing.tsdbAttempted else false
        val prevTsdbMissed = if (sameContext) existing.tsdbMissed else false
        val prevEspnAttempted = if (sameContext) existing.espnAttempted else false
        val prevEspnMissed = if (sameContext) existing.espnMissed else false

        val ref = CrestRef(
            key = key,
            kind = kind,
            provider = provider,
            url = null,
            diskKey = null,
            bytes = 0,
            status = CrestStatus.MISS,
            resolvedAt = now,
            missUntil = now + waitMs,
            missCount = newMissCount,
            reason = reason,
            candidateSignature = candidateSignature,
            tsdbAttempted = prevTsdbAttempted || provider == CrestProvider.TSDB,
            tsdbMissed = prevTsdbMissed || provider == CrestProvider.TSDB,
            espnAttempted = prevEspnAttempted || provider == CrestProvider.ESPN,
            espnMissed = prevEspnMissed || provider == CrestProvider.ESPN
        )
        putAndPersist(ref)
        return ref
    }

    /**
     * Returns true if [key] is inside its negative-cache window for the same identity kind
     * and candidate signature. Clears the stale negative cache entry if identity/candidate changed.
     */
    fun isNegativeCached(
        key: String,
        kind: TeamKind,
        candidateSignature: String,
        nowMs: Long = clockMs()
    ): Boolean {
        val existing = index.get(key) ?: return false
        if (existing.status != CrestStatus.MISS) return false

        // A new identity kind or new candidate ID clears negative cache (design section 8.6)
        if (existing.kind != kind || existing.candidateSignature != candidateSignature) {
            removeAndPersist(key)
            return false
        }
        return nowMs < existing.missUntil
    }

    fun putAndPersist(ref: CrestRef) {
        synchronized(ioLock) {
            val evicted = index.put(ref)
            appendLinesLocked(
                buildList {
                    add(serializePut(ref))
                    evicted.forEach { add(serializeDelete(it)) }
                }
            )
            maybeCompactLocked()
        }
    }

    fun removeAndPersist(key: String) {
        synchronized(ioLock) {
            if (index.remove(key) != null) {
                appendLinesLocked(listOf(serializeDelete(key)))
                maybeCompactLocked()
            }
        }
    }

    fun compact(): Unit = synchronized(ioLock) {
        compactLocked()
    }

    private fun appendLinesLocked(lines: List<String>) {
        file.parentFile?.mkdirs()
        FileOutputStream(file, true).use { fos ->
            val payload = buildString {
                for (line in lines) {
                    append(line)
                    append('\n')
                }
            }
            fos.write(payload.toByteArray(Charsets.UTF_8))
            fos.flush()
            runCatching { fos.fd.sync() }
        }
        totalRecordsOnDisk += lines.size
    }

    private fun maybeCompactLocked() {
        val live = index.size()
        if (totalRecordsOnDisk >= minCompactRecords && totalRecordsOnDisk >= live * 2) {
            compactLocked()
        }
    }

    private fun compactLocked() {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        val snapshot = index.snapshot()
        FileOutputStream(tmp, false).use { fos ->
            val writer = fos.bufferedWriter(Charsets.UTF_8)
            for (ref in snapshot) {
                writer.write(serializePut(ref))
                writer.newLine()
            }
            writer.flush()
            runCatching { fos.fd.sync() }
        }
        try {
            Files.move(
                tmp.toPath(),
                file.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                tmp.toPath(),
                file.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        }
        totalRecordsOnDisk = snapshot.size
    }

    private fun serializePut(ref: CrestRef): String {
        val map = LinkedHashMap<String, Any?>(16)
        map["op"] = "put"
        map["key"] = ref.key
        map["kind"] = ref.kind.name
        map["provider"] = ref.provider?.name
        map["url"] = ref.url
        map["diskKey"] = ref.diskKey
        map["bytes"] = ref.bytes
        map["status"] = ref.status.name
        map["resolvedAt"] = ref.resolvedAt
        map["missUntil"] = ref.missUntil
        map["missCount"] = ref.missCount
        map["reason"] = ref.reason
        map["sig"] = ref.candidateSignature
        map["ta"] = ref.tsdbAttempted
        map["tm"] = ref.tsdbMissed
        map["ea"] = ref.espnAttempted
        map["em"] = ref.espnMissed
        return MiniJson.stringify(map)
    }

    private fun serializeDelete(key: String): String {
        val map = LinkedHashMap<String, Any?>(2)
        map["op"] = "del"
        map["key"] = key
        return MiniJson.stringify(map)
    }

    private fun deserializeRef(key: String, obj: Map<String, Any?>): CrestRef? {
        val kindStr = obj.stringOrNull("kind") ?: return null
        val kind = runCatching { TeamKind.valueOf(kindStr) }.getOrNull() ?: return null
        val statusStr = obj.stringOrNull("status") ?: return null
        val status = runCatching { CrestStatus.valueOf(statusStr) }.getOrNull() ?: return null
        val provider = obj.stringOrNull("provider")?.let { p ->
            runCatching { CrestProvider.valueOf(p) }.getOrNull()
        }
        return CrestRef(
            key = key,
            kind = kind,
            provider = provider,
            url = obj.stringOrNull("url"),
            diskKey = obj.stringOrNull("diskKey"),
            bytes = obj.intOrDefault("bytes", 0),
            status = status,
            resolvedAt = obj.longOrDefault("resolvedAt", 0L),
            missUntil = obj.longOrDefault("missUntil", 0L),
            missCount = obj.intOrDefault("missCount", 0),
            reason = obj.stringOrNull("reason"),
            candidateSignature = obj.stringOrNull("sig") ?: "",
            tsdbAttempted = obj.boolOrDefault("ta", false),
            tsdbMissed = obj.boolOrDefault("tm", false),
            espnAttempted = obj.boolOrDefault("ea", false),
            espnMissed = obj.boolOrDefault("em", false)
        )
    }

    companion object {
        const val FILE_NAME = "crest_index.jsonl"
        const val DEFAULT_MIN_COMPACT_RECORDS = 64

        const val MISS_WAIT_1_MS = 24L * 60L * 60L * 1000L       // 24 h
        const val MISS_WAIT_2_MS = 3L * 24L * 60L * 60L * 1000L  // 3 d
        const val MISS_WAIT_3_MS = 14L * 24L * 60L * 60L * 1000L // 14 d

        fun negativeCacheWaitMs(missCount: Int): Long = when {
            missCount <= 1 -> MISS_WAIT_1_MS
            missCount == 2 -> MISS_WAIT_2_MS
            else -> MISS_WAIT_3_MS
        }

        fun candidateSignature(plan: CrestPlan): String {
            if (plan.candidates.isEmpty()) return "none"
            // "|cap2" versions the byte-cap policy: misses recorded under the old
            // 96 KB / 256 KB caps (valid badges rejected by size) no longer match,
            // so isNegativeCached clears them instead of holding a 24 h flag.
            return plan.candidates.joinToString("|") { "${it.provider.name}:${it.expectedId}" } + "|cap2"
        }
    }
}
