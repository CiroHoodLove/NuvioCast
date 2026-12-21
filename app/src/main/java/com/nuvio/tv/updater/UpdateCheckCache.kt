package com.nuvio.tv.updater

import com.nuvio.tv.livetv.sports.load.TsdbJson
import java.io.File

data class CachedUpdateSnapshot(
    val etag: String?,
    val lastSuccessAtMs: Long,
    val releases: List<ParsedRelease>,
)

interface UpdateCacheStorage {
    fun read(): String?
    fun write(raw: String)
}

class FileUpdateCacheStorage(private val file: File) : UpdateCacheStorage {
    override fun read(): String? = if (file.exists()) runCatching { file.readText() }.getOrNull() else null
    override fun write(raw: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(raw)
        if (!tmp.renameTo(file)) {
            file.writeText(raw)
            tmp.delete()
        }
    }
}

class InMemoryUpdateCacheStorage : UpdateCacheStorage {
    private var data: String? = null
    override fun read(): String? = data
    override fun write(raw: String) {
        data = raw
    }
}

/**
 * Persists ETag, last successful update result, and timestamp.
 * Manual "verify updates" within 5 minutes of a successful check reuses cached results
 * unless forced twice inside that 5-minute window.
 */
class UpdateCheckCache(
    private val storage: UpdateCacheStorage,
    private val manualCacheWindowMs: Long = DEFAULT_MANUAL_WINDOW_MS,
) {
    private var cachedSnapshot: CachedUpdateSnapshot? = null
    private val manualAttemptsInWindow = ArrayList<Long>()

    @Synchronized
    fun load(): CachedUpdateSnapshot? {
        cachedSnapshot?.let { return it }
        val raw = storage.read() ?: return null
        val obj = TsdbJson.parseObject(raw) ?: return null
        val etag = TsdbJson.str(obj, "etag")
        val lastSuccessAtMs = TsdbJson.long(obj, "lastSuccessAtMs") ?: 0L
        val releases = TsdbJson.arr(obj["releases"]).orEmpty().mapNotNull { item ->
            val r = TsdbJson.obj(item) ?: return@mapNotNull null
            val tag = TsdbJson.str(r, "tagName") ?: return@mapNotNull null
            val assets = TsdbJson.arr(r["assets"]).orEmpty().mapNotNull { aItem ->
                val a = TsdbJson.obj(aItem) ?: return@mapNotNull null
                val name = TsdbJson.str(a, "name") ?: return@mapNotNull null
                val url = TsdbJson.str(a, "downloadUrl") ?: return@mapNotNull null
                ParsedReleaseAsset(name, url, TsdbJson.long(a, "sizeBytes"), TsdbJson.str(a, "digest"))
            }
            ParsedRelease(
                tagName = tag,
                name = TsdbJson.str(r, "name") ?: tag,
                body = TsdbJson.str(r, "body").orEmpty(),
                prerelease = TsdbJson.bool(r, "prerelease"),
                draft = TsdbJson.bool(r, "draft"),
                htmlUrl = TsdbJson.str(r, "htmlUrl"),
                updatedAt = TsdbJson.str(r, "updatedAt"),
                assets = assets,
            )
        }
        return CachedUpdateSnapshot(etag, lastSuccessAtMs, releases).also { cachedSnapshot = it }
    }

    @Synchronized
    fun save(etag: String?, nowMs: Long, releases: List<ParsedRelease>) {
        val snap = CachedUpdateSnapshot(etag, nowMs, releases)
        cachedSnapshot = snap
        manualAttemptsInWindow.clear()
        val payload = linkedMapOf<String, Any?>(
            "etag" to etag,
            "lastSuccessAtMs" to nowMs,
            "releases" to releases.map { r ->
                linkedMapOf<String, Any?>(
                    "tagName" to r.tagName,
                    "name" to r.name,
                    "body" to r.body,
                    "prerelease" to r.prerelease,
                    "draft" to r.draft,
                    "htmlUrl" to r.htmlUrl,
                    "updatedAt" to r.updatedAt,
                    "assets" to r.assets.map { a ->
                        linkedMapOf<String, Any?>(
                            "name" to a.name,
                            "downloadUrl" to a.downloadUrl,
                            "sizeBytes" to a.sizeBytes,
                            "digest" to a.digest,
                        )
                    },
                )
            },
        )
        storage.write(TsdbJson.stringify(payload))
    }

    @Synchronized
    fun touchTimestamp(nowMs: Long) {
        val cur = load() ?: return
        save(cur.etag, nowMs, cur.releases)
    }

    /**
     * Returns cached snapshot when a manual check occurs within 5 minutes of the last
     * successful check, unless the user has already forced a check once within that window
     * ("reuses cache unless forced twice").
     */
    @Synchronized
    fun tryReuseForManualCheck(nowMs: Long): CachedUpdateSnapshot? {
        val snap = load() ?: return null
        if (snap.releases.isEmpty()) return null
        if (nowMs - snap.lastSuccessAtMs >= manualCacheWindowMs) {
            manualAttemptsInWindow.clear()
            return null
        }
        manualAttemptsInWindow.removeAll { it < snap.lastSuccessAtMs || nowMs - it >= manualCacheWindowMs }
        manualAttemptsInWindow.add(nowMs)
        // 1st manual click inside window -> reuse cache; 2nd click ("forced twice") -> bypass cache.
        return if (manualAttemptsInWindow.size < 2) snap else null
    }

    companion object {
        const val DEFAULT_MANUAL_WINDOW_MS = 5L * 60_000L
    }
}