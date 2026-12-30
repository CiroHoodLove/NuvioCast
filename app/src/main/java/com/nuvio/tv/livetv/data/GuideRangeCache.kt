package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.EpgProgram
import java.util.IdentityHashMap

/**
 * Extra guide hours belong to recently browsed channels, never to an all-channel time span.
 * Accessed under the repository's range mutex. The database remains the complete guide.
 */
internal class GuideRangeCache(
    private val maxChannels: Int = 400,
    private val maxPrograms: Int = 80_000
) {
    data class Window(val from: Long, val to: Long) {
        fun contains(from: Long, to: Long) = from >= this.from && to <= this.to
        fun includes(p: EpgProgram) = p.stopMs > from && p.startMs < to
    }

    private val windows = LinkedHashMap<String, Window>(16, 0.75f, true)

    fun covers(channel: String, from: Long, to: Long): Boolean = windows[channel]?.contains(from, to) == true

    fun record(channels: Collection<String>, from: Long, to: Long) {
        channels.forEach { windows[it] = Window(from, to) }
    }

    /** An archive can add rows without proving that it supplied every show in that interval. */
    fun track(channel: String) {
        val known = windows.remove(channel)
        windows[channel] = known ?: Window(Long.MAX_VALUE, Long.MIN_VALUE)
    }

    fun clear() = windows.clear()
    fun removeAll(channels: Collection<String>) = channels.forEach { windows.remove(it) }
    fun channels(): Set<String> = windows.keys.toSet()

    data class Retained(val programs: Map<String, List<EpgProgram>>, val incomplete: Set<String>)

    /** A new all-channel baseline must union, rather than replace, browsed hours. */
    fun mergeBase(
        read: Map<String, List<EpgProgram>>,
        keep: Map<String, List<EpgProgram>>,
        base: Window,
        visible: Set<String> = emptySet(),
        viewport: Window? = null,
        basePrograms: Map<String, List<EpgProgram>>? = null,
        pinnedWindows: Map<String, List<Window>> = emptyMap(),
        maxChannels: Int = this.maxChannels,
        maxPrograms: Int = this.maxPrograms,
        canonicalOf: (String) -> String = { it },
        aliasesOf: (String) -> List<String> = ::listOf
    ): Retained {
        val trimKeys: Set<String>? = if (basePrograms === read) {
            if (windows.isEmpty() && visible.isEmpty() && pinnedWindows.isEmpty()) {
                return Retained(read, emptySet())
            }
            HashSet<String>(windows.size + visible.size + pinnedWindows.size).apply {
                for (k in windows.keys) add(canonicalOf(k))
                for (k in visible) add(canonicalOf(k))
                for (k in pinnedWindows.keys) add(canonicalOf(k))
            }
        } else null
        val merged = HashMap(read)
        val shared = IdentityHashMap<List<EpgProgram>, IdentityHashMap<List<EpgProgram>, List<EpgProgram>>>()
        if (trimKeys != null) {
            for (canonical in trimKeys) {
                val list = keep[canonical] ?: aliasesOf(canonical).firstNotNullOfOrNull { keep[it] } ?: continue
                val current = merged[canonical]
                val nextList = if (current.isNullOrEmpty() || current === list) list else shared.getOrPut(current) { IdentityHashMap() }
                    .getOrPut(list) { mergeGuideShows(current, list) }
                for (alias in aliasesOf(canonical)) merged[alias] = nextList
            }
        } else {
            keep.forEach { (channel, list) ->
                val current = merged[channel]
                merged[channel] = if (current.isNullOrEmpty() || current === list) list else shared.getOrPut(current) { IdentityHashMap() }
                    .getOrPut(list) { mergeGuideShows(current, list) }
            }
        }
        return retain(
            merged, base, visible, viewport,
            trimBase = true, basePrograms = basePrograms, pinnedWindows = pinnedWindows,
            maxChannels = maxChannels, maxPrograms = maxPrograms, trimKeys = trimKeys,
            canonicalOf = canonicalOf, aliasesOf = aliasesOf
        )
    }

    /**
     * Evicted channels keep now/next, including the playing channel. Currently visible channels
     * are evicted last and first shrink to their viewport instead of going blank. A pathological
     * viewport may itself exceed the programme target; it is still limited to these channels and
     * hours, rather than retaining entire groups' days to satisfy that target.
     */
    fun retain(
        programs: Map<String, List<EpgProgram>>,
        base: Window,
        visible: Set<String> = emptySet(),
        viewport: Window? = null,
        trimBase: Boolean = false,
        basePrograms: Map<String, List<EpgProgram>>? = null,
        pinnedWindows: Map<String, List<Window>> = emptyMap(),
        // Lower limits for one call: 0 and 0 let go of every browsed channel that isn't on screen.
        maxChannels: Int = this.maxChannels,
        maxPrograms: Int = this.maxPrograms,
        trimKeys: Set<String>? = null,
        canonicalOf: (String) -> String = { it },
        aliasesOf: (String) -> List<String> = ::listOf
    ): Retained {
        var next: HashMap<String, List<EpgProgram>>? = null
        val filtered = IdentityHashMap<List<EpgProgram>, MutableMap<Triple<Window?, List<Window>, List<EpgProgram>?>, List<EpgProgram>>>()
        fun shownWindows(channel: String): List<Window> {
            val hasViewport = viewport != null && channel in visible
            val pins = pinnedWindows[channel]
            return when {
                pins.isNullOrEmpty() && !hasViewport -> emptyList()
                pins.isNullOrEmpty() -> listOf(viewport!!)
                !hasViewport -> pins
                else -> pins + viewport!!
            }
        }
        fun isBase(channel: String, p: EpgProgram): Boolean {
            if (basePrograms == null) return base.includes(p)
            val b = basePrograms[channel] ?: return false
            val size = b.size
            if (size == 0) return false
            if (b[0].startMs == p.startMs) return true
            if (size == 1) return false
            if (b[1].startMs == p.startMs) return true
            for (i in 2 until size) if (b[i].startMs == p.startMs) return true
            return false
        }
        fun keep(channel: String, extra: Window?) {
            val map = next ?: programs
            val canonical = canonicalOf(channel)
            val targetKeys = aliasesOf(canonical)
            val list = map[canonical] ?: targetKeys.firstNotNullOfOrNull { map[it] } ?: return
            val shown = shownWindows(canonical)
            val baseList = basePrograms?.get(canonical)
            if (extra == null && shown.isEmpty() && basePrograms != null && baseList === list &&
                targetKeys.all { map[it] === list }
            ) return
            val byWindow = filtered.getOrPut(list) { HashMap() }
            val kept = byWindow.getOrPut(Triple(extra, shown, baseList)) {
                if (list.all { p -> isBase(canonical, p) || extra?.includes(p) == true || shown.any { it.includes(p) } }) list
                else list.filter { p -> isBase(canonical, p) || extra?.includes(p) == true || shown.any { it.includes(p) } }
            }
            if (kept !== list || targetKeys.any { map[it] !== kept }) {
                val out = next ?: HashMap(programs).also { next = it }
                if (kept.isEmpty()) {
                    for (k in targetKeys) out.remove(k)
                } else {
                    for (k in targetKeys) out[k] = kept
                }
            }
        }

        if (trimBase) {
            val known = windows.toMap()
            (trimKeys ?: programs.keys).forEach { keep(it, known[it]) }
        }
        if (windows.isEmpty()) return Retained(next ?: programs, emptySet())
        val incomplete = HashSet<String>()
        val costs = HashMap<String, Int>()
        windows.keys.forEach { channel ->
            costs[channel] = (next ?: programs)[channel].orEmpty().count { !isBase(channel, it) }
        }
        var count = costs.values.sum()
        // Snapshot iteration: access-order lookups above may change recency, removals below do.
        while (windows.size > maxChannels || count > maxPrograms) {
            val candidate = windows.keys.firstOrNull { it !in visible && it !in pinnedWindows }
            if (candidate == null) {
                // Retain just the displayed hours if a long full-group prefetch filled the budget.
                windows.keys.toList().forEach { channel ->
                    val shown = shownWindows(channel)
                    keep(channel, null)
                    incomplete += channel
                    val known = windows[channel]!!
                    val covered = shown.mapNotNull { window ->
                        val from = maxOf(known.from, window.from)
                        val to = minOf(known.to, window.to)
                        if (from < to) Window(from, to) else null
                    }
                    // A prefetch can finish before the new viewport's query. Keeping any rows
                    // already there must not claim that the missing hours were read as well.
                    if (covered.isNotEmpty()) windows[channel] = covered.last()
                    else if ((next ?: programs)[channel].orEmpty().any { !isBase(channel, it) }) {
                        // Visible rows can predate the latest complete read. Keep charging them
                        // to the budget, without claiming any interval is fully covered.
                        windows[channel] = Window(Long.MAX_VALUE, Long.MIN_VALUE)
                    } else windows.remove(channel)
                }
                break
            }
            windows.remove(candidate)
            count -= costs.remove(candidate) ?: 0
            keep(candidate, null)
            incomplete += candidate
        }
        return Retained(next ?: programs, incomplete)
    }
}

/** Keep existing records at duplicate start times, including their already-loaded details. */
internal fun mergeGuideShows(current: List<EpgProgram>?, added: List<EpgProgram>): List<EpgProgram> {
    if (current === added) return added
    if (current.isNullOrEmpty()) return added
    if (added.isEmpty()) return current
    var extra: ArrayList<EpgProgram>? = null
    if (current.size <= 8) {
        for (p in added) {
            val start = p.startMs
            var found = false
            for (c in current) {
                if (c.startMs == start) { found = true; break }
            }
            if (!found) (extra ?: ArrayList<EpgProgram>().also { extra = it }).add(p)
        }
    } else {
        val starts = HashSet<Long>(current.size * 2)
        for (c in current) starts.add(c.startMs)
        for (p in added) {
            if (p.startMs !in starts) (extra ?: ArrayList<EpgProgram>().also { extra = it }).add(p)
        }
    }
    val missing = extra ?: return current
    return (current + missing).sortedBy { it.startMs }
}
