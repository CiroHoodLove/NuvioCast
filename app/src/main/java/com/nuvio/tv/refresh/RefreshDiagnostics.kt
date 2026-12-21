package com.nuvio.tv.refresh

import android.util.Log

/**
 * G10: `NvRefresh` log tag + ring buffer of the last 20 cycle records.
 */
object RefreshDiagnostics {
    const val TAG = "NvRefresh"
    private const val CAPACITY = 20

    data class CycleRecord(
        val timestampMs: Long,
        val tier: Tier,
        val source: RefreshSource,
        val outcome: Outcome,
        val unitsRun: Int,
        val bytesRead: Long,
        val peakHeapMb: Int,
        val denyReason: Deny? = null,
        val shadowOnly: Boolean = false,
        val note: String? = null,
    )

    private val lock = Any()
    private val ring = ArrayDeque<CycleRecord>(CAPACITY)

    fun record(entry: CycleRecord) {
        synchronized(lock) {
            if (ring.size >= CAPACITY) ring.removeFirst()
            ring.addLast(entry)
        }
        Log.i(
            TAG,
            "tier=${entry.tier} src=${entry.source} outcome=${entry.outcome} " +
                "units=${entry.unitsRun} bytes=${entry.bytesRead} peakHeap=${entry.peakHeapMb}MB " +
                "deny=${entry.denyReason ?: "none"} shadow=${entry.shadowOnly}" +
                (entry.note?.let { " note=$it" } ?: ""),
        )
    }

    fun logShadow(wouldAdmit: Admission, stopgapRan: Boolean, tier: Tier, note: String) {
        Log.i(TAG, "SHADOW tier=$tier governor=$wouldAdmit stopgapRan=$stopgapRan $note")
    }

    fun snapshot(): List<CycleRecord> = synchronized(lock) { ring.toList() }

    fun clear() = synchronized(lock) { ring.clear() }
}