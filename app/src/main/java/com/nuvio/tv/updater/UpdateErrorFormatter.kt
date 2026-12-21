package com.nuvio.tv.updater

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Formats GitHub rate-limit errors using `Retry-After` / `X-RateLimit-Reset`
 * without ever surfacing raw HTTP status codes (e.g., 403/429) to the user.
 */
object UpdateErrorFormatter {

    fun formatRateLimitMessage(
        retryAfterHeader: String?,
        rateLimitResetHeader: String?,
        nowMs: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): String {
        val retryAtMs = parseRetryAtMs(retryAfterHeader, rateLimitResetHeader, nowMs)
        return if (retryAtMs != null) {
            val fmt = SimpleDateFormat("HH:MM".replace("MM", "mm"), Locale.US).apply {
                this.timeZone = timeZone
            }
            "GitHub is rate-limiting update checks, retry at ${fmt.format(Date(retryAtMs))}"
        } else {
            "GitHub is rate-limiting update checks, please try again later"
        }
    }

    fun parseRetryAtMs(
        retryAfterHeader: String?,
        rateLimitResetHeader: String?,
        nowMs: Long,
    ): Long? {
        val retrySec = retryAfterHeader?.trim()?.toLongOrNull()
        if (retrySec != null && retrySec > 0L) {
            return nowMs + retrySec * 1_000L
        }
        val resetEpochSec = rateLimitResetHeader?.trim()?.toLongOrNull()
        if (resetEpochSec != null && resetEpochSec > 0L) {
            val resetMs = resetEpochSec * 1_000L
            if (resetMs >= nowMs) return resetMs
        }
        return null
    }

    fun sanitizeUserMessage(rawMessage: String?): String {
        val msg = rawMessage.orEmpty()
        if (msg.contains("403") || msg.contains("429") || msg.contains("rate limit", ignoreCase = true)) {
            return "GitHub is rate-limiting update checks, please try again later"
        }
        val stripped = msg.replace(Regex("\\bHTTP\\s+\\d{3}\\b", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\berror\\s+\\d{3}\\b", RegexOption.IGNORE_CASE), "error")
            .trim()
        return stripped.ifBlank { "Unable to check for updates right now" }
    }
}