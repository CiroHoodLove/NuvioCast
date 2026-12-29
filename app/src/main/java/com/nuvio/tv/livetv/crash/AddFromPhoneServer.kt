package com.nuvio.tv.livetv.crash

import android.content.res.Resources
import android.view.View
import com.nuvio.tv.R
import com.nuvio.tv.livetv.mui.FirstRunValidation
import com.nuvio.tv.livetv.mui.ValidationMessages
import java.io.InputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * "Add from your phone": a small page on the home network for adding an M3U playlist, an Xtream
 * login, a Stalker portal or a TV guide (EPG) from a phone instead of typing with the remote. Like
 * [PhoneInputServer]: only runs while the screen that asked for it is open, nothing leaves the
 * home network, and the address has a random code in it so only someone who sees the TV can use it.
 */
object AddFromPhoneServer {

    /**
     * Gate A token policy (decided: Option 2 [STRICT_EXPIRE_ON_ACCEPT]).
     * Option 1 ([READ_ONLY_STATUS]): phone polls read-only status every 2s until import ends or 5 min.
     * Option 2 ([STRICT_EXPIRE_ON_ACCEPT]): token dies immediately on accept; no status endpoint or polling.
     */
    enum class TokenPolicy {
        READ_ONLY_STATUS,
        STRICT_EXPIRE_ON_ACCEPT
    }

    /** Chosen Gate A policy: strict expire on accept. */
    val DEFAULT_TOKEN_POLICY: TokenPolicy = TokenPolicy.STRICT_EXPIRE_ON_ACCEPT

    enum class ImportPhase(val wireName: String) {
        WAITING("waiting"),
        IMPORTING("importing"),
        SENT("sent"),
        DONE("done"),
        ERROR("error")
    }

    data class ImportStatusSnapshot(
        val phase: ImportPhase = ImportPhase.WAITING,
        val message: String = "",
        val channelsFound: Int = 0,
        val guideStage: String = "",
        val canEdit: Boolean = false
    )

    /**
     * All Gate A fork-dependent decisions isolated in one place (fork rows 1-7).
     * Flipping [TokenPolicy] switches every fork line cleanly without touching non-fork logic.
     */
    object TokenFork {
        /** Fork row 6: endpoints page/submit/status vs page/submit. */
        fun exposesStatusEndpoint(policy: TokenPolicy): Boolean = policy == TokenPolicy.READ_ONLY_STATUS

        /** Fork row 1: phone polls status 2s vs stops at accept (no polling code emitted). */
        fun includesPollingInPage(policy: TokenPolicy): Boolean = policy == TokenPolicy.READ_ONLY_STATUS

        /** Fork row 2: Edit details offered once TV back on From phone vs not offered. */
        fun allowsEditDetails(policy: TokenPolicy): Boolean = policy == TokenPolicy.READ_ONLY_STATUS

        /** Fork row 3 & 4: page states Importing/Sent/Could not import vs only Sent to your TV. */
        fun includesProgressStates(policy: TokenPolicy): Boolean = policy == TokenPolicy.READ_ONLY_STATUS

        /** Fork row 5 & 7: session stays alive through Importing+error (up to 5 min) vs dies at accept. */
        fun keepSessionAliveAfterAccept(policy: TokenPolicy): Boolean = policy == TokenPolicy.READ_ONLY_STATUS

        /** Fork row 5: reopen submit on same token when TV returns to From phone after failure. */
        fun allowsReopenForEdit(policy: TokenPolicy): Boolean = policy == TokenPolicy.READ_ONLY_STATUS

        /** Fork row 4: accepted response text. */
        fun acceptedMessage(policy: TokenPolicy, fallback: String): String =
            if (policy == TokenPolicy.STRICT_EXPIRE_ON_ACCEPT) "Sent to your TV" else fallback

        /** Fork row 3: accepted state sent back to phone. */
        fun acceptedPhase(policy: TokenPolicy): ImportPhase =
            if (policy == TokenPolicy.READ_ONLY_STATUS) ImportPhase.IMPORTING else ImportPhase.SENT

        /** Fork row 5 & 7: expire token and close session immediately on accept for Option 2. */
        fun onSubmitAccepted(policy: TokenPolicy, handle: Handle) {
            if (!keepSessionAliveAfterAccept(policy)) {
                handle.stop()
            }
        }
    }

    internal const val MAX_FORM_BYTES = 8_192
    internal const val MAX_WRONG_TOKEN_ATTEMPTS = 5

    private val ICON_PROBE_PATHS = setOf("favicon.ico", "apple-touch-icon.png", "apple-touch-icon-precomposed.png")
    internal const val STATUS_TTL_MS = 5 * 60_000L
    internal const val TOKEN_BYTES = 16 // 128-bit = 32 hex chars

    /**
     * An immutable snapshot from the Activity's app-localized resources. No Resources or
     * Context survives collection, and each server instance keeps its own language.
     */
    data class Texts(
        val languageTag: String,
        val isRtl: Boolean,
        val title: String,
        val brandName: String,
        val connectedTo: String,
        val heading: String,
        val instructions: String,
        val whatToAdd: String,
        val m3uTab: String,
        val xtreamTab: String,
        val stalkerTab: String,
        val epgTab: String,
        val nameLabel: String,
        val providerPlaceholder: String,
        val playlistLabel: String,
        val playlistPlaceholder: String,
        val epgOptionalLabel: String,
        val epgPlaceholder: String,
        val userAgentLabel: String,
        val userAgentPlaceholder: String,
        val serverLabel: String,
        val serverPlaceholder: String,
        val usernameLabel: String,
        val passwordLabel: String,
        val includeLive: String,
        val includeVod: String,
        val epgLabel: String,
        val send: String,
        val networkNote: String,
        val guidePlaceholder: String,
        val sending: String,
        val unreachable: String,
        val notFound: String,
        val nothingToSend: String,
        val missing: String,
        val couldNotAdd: String,
        val playlistMissing: String,
        val playlistScheme: String,
        val epgScheme: String,
        val serverMissing: String,
        val serverInvalid: String,
        val credentialsMissing: String,
        val inclusionMissing: String,
        val epgMissing: String,
        val epgFileLabel: String = "Or send a guide file from this phone (.xml or .xml.gz)",
        val epgFileTooBig: String = "That file is too big for the TV",
        val epgFileFailed: String = "The file didn't arrive in full, or isn't a TV guide (XMLTV). Try again",
        val epgFileSending: String = "Sending the file…",
        val kindMissing: String,
        val portalLabel: String,
        val macLabel: String,
        val usernameOptional: String,
        val passwordOptional: String,
        val advanced: String,
        val advancedNote: String,
        val serialLabel: String,
        val deviceIdLabel: String,
        val deviceId2Label: String,
        val signatureLabel: String,
        val timezoneLabel: String,
        val languageLabel: String,
        val portalInvalid: String,
        val macInvalid: String
    ) {
        companion object {
            private fun iptvBrand(value: String, brand: String): String =
                if (!com.nuvio.tv.BuildConfig.IS_IPTV_ONLY) value
                else value.replace("NuvioCast", brand).replace("Nuvio", brand)

            fun from(resources: Resources, tvName: String): Texts {
                val configuration = resources.configuration
                val languageTag = configuration.locales.takeIf { !it.isEmpty }
                    ?.get(0)?.toLanguageTag()?.takeIf { it.isNotBlank() } ?: "en"
                val brand = if (com.nuvio.tv.BuildConfig.IS_IPTV_ONLY) {
                    resources.getString(R.string.app_name)
                } else {
                    resources.getString(R.string.iptv_phone_brand_name)
                }
                return Texts(
                    languageTag = languageTag,
                    isRtl = configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL,
                    title = iptvBrand(resources.getString(R.string.iptv_phone_title), brand),
                    brandName = brand,
                    connectedTo = resources.getString(R.string.iptv_phone_connected_to, tvName),
                    heading = iptvBrand(resources.getString(R.string.iptv_phone_heading), brand),
                    instructions = iptvBrand(resources.getString(R.string.iptv_phone_instructions), brand),
                    whatToAdd = resources.getString(R.string.iptv_phone_what_to_add),
                    m3uTab = resources.getString(R.string.iptv_phone_m3u_tab),
                    xtreamTab = resources.getString(R.string.iptv_phone_xtream_tab),
                    stalkerTab = resources.getString(R.string.iptv_phone_stalker_tab),
                    epgTab = resources.getString(R.string.iptv_phone_epg_tab),
                    nameLabel = resources.getString(R.string.iptv_phone_name_label),
                    providerPlaceholder = resources.getString(R.string.iptv_phone_provider_placeholder),
                    playlistLabel = resources.getString(R.string.iptv_phone_playlist_label),
                    playlistPlaceholder = resources.getString(R.string.iptv_phone_playlist_placeholder),
                    epgOptionalLabel = resources.getString(R.string.iptv_phone_epg_optional_label),
                    epgPlaceholder = resources.getString(R.string.iptv_phone_epg_placeholder),
                    userAgentLabel = resources.getString(R.string.iptv_phone_user_agent_label),
                    userAgentPlaceholder = resources.getString(R.string.iptv_phone_user_agent_placeholder),
                    serverLabel = resources.getString(R.string.iptv_phone_server_label),
                    serverPlaceholder = resources.getString(R.string.iptv_phone_server_placeholder),
                    usernameLabel = resources.getString(R.string.iptv_phone_username_label),
                    passwordLabel = resources.getString(R.string.iptv_phone_password_label),
                    includeLive = resources.getString(R.string.iptv_phone_include_live),
                    includeVod = resources.getString(R.string.iptv_phone_include_vod),
                    epgLabel = resources.getString(R.string.iptv_phone_epg_label),
                    send = resources.getString(R.string.iptv_phone_send),
                    networkNote = iptvBrand(resources.getString(R.string.iptv_phone_network_note), brand),
                    guidePlaceholder = resources.getString(R.string.iptv_phone_guide_placeholder),
                    sending = resources.getString(R.string.iptv_phone_sending),
                    unreachable = resources.getString(R.string.iptv_phone_unreachable),
                    notFound = resources.getString(R.string.iptv_phone_not_found),
                    nothingToSend = resources.getString(R.string.iptv_phone_nothing_to_send),
                    missing = resources.getString(R.string.iptv_phone_missing),
                    couldNotAdd = resources.getString(R.string.iptv_phone_could_not_add),
                    playlistMissing = resources.getString(R.string.iptv_phone_playlist_missing),
                    playlistScheme = resources.getString(R.string.iptv_phone_playlist_scheme),
                    epgScheme = resources.getString(R.string.iptv_phone_epg_scheme),
                    serverMissing = resources.getString(R.string.iptv_phone_server_missing),
                    serverInvalid = resources.getString(R.string.iptv_phone_server_invalid),
                    credentialsMissing = resources.getString(R.string.iptv_phone_credentials_missing),
                    inclusionMissing = resources.getString(R.string.iptv_phone_inclusion_missing),
                    epgMissing = resources.getString(R.string.iptv_phone_epg_missing),
                    epgFileLabel = resources.getString(R.string.iptv_phone_epg_file_label),
                    epgFileTooBig = resources.getString(R.string.iptv_phone_epg_file_too_big),
                    epgFileFailed = resources.getString(R.string.iptv_phone_epg_file_failed),
                    epgFileSending = resources.getString(R.string.iptv_phone_epg_file_sending),
                    kindMissing = resources.getString(R.string.iptv_phone_kind_missing),
                    portalLabel = resources.getString(R.string.iptv_settings_portal_url),
                    macLabel = resources.getString(R.string.iptv_settings_provider_issued_mac_address),
                    usernameOptional = resources.getString(R.string.iptv_settings_username_optional),
                    passwordOptional = resources.getString(R.string.iptv_settings_password_optional),
                    advanced = resources.getString(R.string.iptv_settings_advanced_provider_settings),
                    advancedNote = resources.getString(R.string.iptv_settings_only_enter_values_supplied_by_your_provider),
                    serialLabel = resources.getString(R.string.iptv_settings_serial_number_optional),
                    deviceIdLabel = resources.getString(R.string.iptv_settings_device_id_optional),
                    deviceId2Label = resources.getString(R.string.iptv_settings_device_id_2_optional),
                    signatureLabel = resources.getString(R.string.iptv_settings_signature_optional),
                    timezoneLabel = resources.getString(R.string.iptv_settings_provider_time_zone),
                    languageLabel = resources.getString(R.string.iptv_settings_language),
                    portalInvalid = resources.getString(R.string.iptv_settings_enter_the_full_http_or_https_portal_url),
                    macInvalid = resources.getString(R.string.iptv_settings_enter_the_mac_address_supplied_by_your_provider)
                )
            }
        }
    }

    /**
     * What the phone sent. [kind] is "m3u", "xtream", "stalker" or "epg". [epgUrl]: the guide link
     * typed in with a playlist, login or portal ("" = none). [stalker]: the portal ("stalker" only).
     */
    data class Entry(
        val kind: String,
        val name: String,
        val url: String,
        val epgUrl: String,
        val userAgent: String,
        val server: String,
        val username: String,
        val password: String,
        val includeLive: Boolean,
        val includeVod: Boolean,
        val stalker: com.nuvio.stalker.StalkerConfig? = null
    )

    class Handle internal constructor(
        val url: String,
        /** Host and port only — safe to show under the QR code on TV (never contains the token). */
        val displayAddress: String,
        val tokenPolicy: TokenPolicy,
        private val socket: ServerSocket,
        private val statusRef: AtomicReference<ImportStatusSnapshot>,
        private val submitAccepted: AtomicBoolean,
        private val stopped: AtomicBoolean,
        private val locked: AtomicBoolean,
        private val statusExpiresAtMs: AtomicLong
    ) {
        val isStopped: Boolean get() = stopped.get()
        val isLocked: Boolean get() = locked.get()

        fun currentStatus(): ImportStatusSnapshot = statusRef.get()

        fun updateStatus(
            phase: ImportPhase,
            message: String = "",
            channelsFound: Int = 0,
            guideStage: String = "",
            canEdit: Boolean = false
        ) {
            if (stopped.get()) return
            statusRef.set(ImportStatusSnapshot(phase, message, channelsFound, guideStage, canEdit))
            if (phase == ImportPhase.DONE && statusExpiresAtMs.get() == 0L) {
                statusExpiresAtMs.set(System.currentTimeMillis() + 5_000L)
            }
        }

        /** Option 1 only: reopen submit on the same token when TV returns to From phone after failure. */
        fun reopenForEdit(): Boolean {
            if (!TokenFork.allowsReopenForEdit(tokenPolicy)) return false
            if (stopped.get() || locked.get()) return false
            submitAccepted.set(false)
            statusExpiresAtMs.set(System.currentTimeMillis() + STATUS_TTL_MS)
            statusRef.set(ImportStatusSnapshot(ImportPhase.WAITING, canEdit = true))
            return true
        }

        fun stop() {
            if (stopped.compareAndSet(false, true)) {
                statusRef.set(ImportStatusSnapshot(ImportPhase.ERROR, "Session closed"))
                runCatching { socket.close() }
            }
        }
    }

    /**
     * Null when there's no home network. [onEntry] runs on a background thread with a checked
     * entry and returns the line shown on the phone ("Added …"). [logo] is retained for binary
     * compatibility with existing callers and is intentionally ignored (no image requests on page).
     */
    fun start(
        texts: Texts,
        accent: String,
        logo: () -> ByteArray?,
        tokenPolicy: TokenPolicy = DEFAULT_TOKEN_POLICY,
        onConnected: () -> Unit = {},
        onLocked: () -> Unit = {},
        onAccepted: (Entry) -> Unit = {},
        onEntry: (Entry) -> String
    ): Handle? {
        @Suppress("UNUSED_EXPRESSION") logo
        val ip = localAddress() ?: return null
        val server = bind() ?: return null
        val token = randomToken()
        val tokenBytes = token.toByteArray(Charsets.UTF_8)
        val wrongTokens = AtomicInteger(0)
        val submitAccepted = AtomicBoolean(false)
        val stopped = AtomicBoolean(false)
        val locked = AtomicBoolean(false)
        val connectedOnce = AtomicBoolean(false)
        val statusExpiresAtMs = AtomicLong(0L)
        val statusRef = AtomicReference(ImportStatusSnapshot(ImportPhase.WAITING))
        val displayAddress = "$ip:${server.localPort}"
        val handle = Handle(
            url = "http://$displayAddress/$token",
            displayAddress = displayAddress,
            tokenPolicy = tokenPolicy,
            socket = server,
            statusRef = statusRef,
            submitAccepted = submitAccepted,
            stopped = stopped,
            locked = locked,
            statusExpiresAtMs = statusExpiresAtMs
        )
        Thread {
            while (!server.isClosed && !stopped.get()) {
                val client = try { server.accept() } catch (e: Exception) { break }
                Thread {
                    serve(
                        client = client,
                        token = token,
                        tokenBytes = tokenBytes,
                        handle = handle,
                        texts = texts,
                        accent = accent,
                        wrongTokens = wrongTokens,
                        submitAccepted = submitAccepted,
                        locked = locked,
                        connectedOnce = connectedOnce,
                        statusExpiresAtMs = statusExpiresAtMs,
                        onConnected = onConnected,
                        onLocked = onLocked,
                        onAccepted = onAccepted,
                        onEntry = onEntry
                    )
                }.apply { isDaemon = true; start() }
            }
        }.apply { isDaemon = true; name = "add-from-phone"; start() }
        return handle
    }

    private fun bind(): ServerSocket? {
        for (port in 8686..8695) {
            val s = runCatching { ServerSocket(port) }.getOrNull()
            if (s != null) return s
        }
        return runCatching { ServerSocket(0) }.getOrNull()
    }

    /** 128-bit cryptographically random token rendered as 32 lowercase hex chars. */
    internal fun randomToken(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(TOKEN_BYTES)
        random.nextBytes(bytes)
        val hex = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            hex[i * 2] = digits[v ushr 4]
            hex[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(hex)
    }

    internal fun tokenMatches(candidate: String, expectedBytes: ByteArray): Boolean {
        val candidateBytes = candidate.toByteArray(Charsets.UTF_8)
        return MessageDigest.isEqual(candidateBytes, expectedBytes)
    }

    private fun localAddress(): String? = runCatching {
        val found = NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { nif -> nif.inetAddresses.toList().filter { it is Inet4Address && it.isSiteLocalAddress }.map { nif.name to it.hostAddress } }
        (found.firstOrNull { it.first.startsWith("wlan") || it.first.startsWith("eth") } ?: found.firstOrNull())?.second
    }.getOrNull()

    /** One line of the request head, read byte by byte (the body that follows is read as bytes). */
    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
            if (sb.length > 8192) return sb.toString()
        }
    }

    private const val SECURITY_HEADERS =
        "Cache-Control: no-store\r\n" +
            "Referrer-Policy: no-referrer\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            "Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'\r\n" +
            "Connection: close\r\n\r\n"

    private fun serve(
        client: Socket,
        token: String,
        tokenBytes: ByteArray,
        handle: Handle,
        texts: Texts,
        accent: String,
        wrongTokens: AtomicInteger,
        submitAccepted: AtomicBoolean,
        locked: AtomicBoolean,
        connectedOnce: AtomicBoolean,
        statusExpiresAtMs: AtomicLong,
        onConnected: () -> Unit,
        onLocked: () -> Unit,
        onAccepted: (Entry) -> Unit,
        onEntry: (Entry) -> String
    ) {
        runCatching {
            client.use { c ->
                c.soTimeout = 10_000
                val input = c.getInputStream().buffered()
                val request = readLine(input).orEmpty()
                var length = 0
                var longLength = 0L
                var accept = ""
                while (true) {
                    val l = readLine(input) ?: break
                    if (l.isEmpty()) break
                    if (l.startsWith("content-length:", ignoreCase = true)) {
                        longLength = l.substringAfter(':').trim().toLongOrNull() ?: 0L
                        length = longLength.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    } else if (l.startsWith("accept:", ignoreCase = true)) {
                        accept = l.substringAfter(':').trim()
                    }
                }
                val method = request.substringBefore(' ')
                val rawTarget = request.split(' ').getOrNull(1).orEmpty()
                val path = rawTarget.substringBefore('?').trim('/')
                val firstSegment = path.substringBefore('/')
                val subPath = if ('/' in path) path.substringAfter('/') else ""
                val wantsHtml = accept.contains("text/html", ignoreCase = true) && !accept.contains("application/json", ignoreCase = true)
                val out = c.getOutputStream()
                fun send(status: String, type: String, body: ByteArray) {
                    out.write(
                        ("HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n$SECURITY_HEADERS").toByteArray()
                    )
                    out.write(body)
                    out.flush()
                }
                fun sendNotFound() = send("404 Not Found", "text/plain; charset=utf-8", texts.notFound.toByteArray(Charsets.UTF_8))

                if (handle.isStopped || locked.get()) {
                    sendNotFound()
                    return@use
                }
                if (!tokenMatches(firstSegment, tokenBytes)) {
                    sendNotFound()
                    // Browsers auto-request icons; those are not token guesses.
                    val iconProbe = firstSegment in ICON_PROBE_PATHS
                    if (!iconProbe && wrongTokens.incrementAndGet() >= MAX_WRONG_TOKEN_ATTEMPTS) {
                        locked.set(true)
                        handle.stop()
                        runCatching { onLocked() }
                    }
                    return@use
                }

                val expiresAt = statusExpiresAtMs.get()
                if (expiresAt > 0L && System.currentTimeMillis() > expiresAt) {
                    sendNotFound()
                    handle.stop()
                    return@use
                }

                when {
                    method == "GET" && subPath.isEmpty() -> {
                        if (connectedOnce.compareAndSet(false, true)) runCatching { onConnected() }
                        send(
                            "200 OK",
                            "text/html; charset=utf-8",
                            buildPage(token, texts, accent, handle.tokenPolicy).toByteArray(Charsets.UTF_8)
                        )
                    }
                    // Fork row 6: read-only status endpoint (Option 1 only; 404 under Option 2).
                    method == "GET" && subPath == "status" -> {
                        if (!TokenFork.exposesStatusEndpoint(handle.tokenPolicy)) {
                            sendNotFound()
                        } else {
                            val s = handle.currentStatus()
                            send("200 OK", "application/json", statusJson(s))
                        }
                    }
                    // A guide file chosen on the phone, sent as it is (plain XML or .gz).
                    // Kept working per spec; not part of board 33's four segments.
                    method == "POST" && subPath == "epgfile" -> {
                        if (submitAccepted.get()) {
                            send("409 Conflict", "application/json", json(false, "Already submitted"))
                            return@use
                        }
                        val query = rawTarget.substringAfter('?', "")
                        val name = parseForm(query)["name"].orEmpty().trim().take(80)
                        val size = longLength
                        if (size <= 0L) { send("400 Bad Request", "application/json", json(false, texts.nothingToSend)); return@use }
                        if (size > com.nuvio.tv.livetv.data.GuideUploads.MAX_BYTES) { send("200 OK", "application/json", json(false, texts.epgFileTooBig)); return@use }
                        c.soTimeout = 30_000
                        val id = com.nuvio.tv.livetv.data.GuideUploads.receive(input, size)
                        if (id == null) {
                            send("200 OK", "application/json", json(false, texts.epgFileFailed))
                        } else {
                            if (!submitAccepted.compareAndSet(false, true)) {
                                send("409 Conflict", "application/json", json(false, "Already submitted"))
                                return@use
                            }
                            val entry = Entry("epgfile", name, com.nuvio.tv.livetv.data.GuideUploads.SCHEME + id, "", "", "", "", "", false, false)
                            acceptAndRespond(entry, handle, texts, accent, statusExpiresAtMs, wantsHtml, onAccepted, onEntry, ::send)
                        }
                    }
                    method == "POST" && subPath == "add" -> {
                        if (submitAccepted.get()) {
                            val msg = "Already submitted"
                            if (wantsHtml) send("409 Conflict", "text/html; charset=utf-8", resultPage(texts, accent, false, msg).toByteArray(Charsets.UTF_8))
                            else send("409 Conflict", "application/json", json(false, msg))
                            return@use
                        }
                        if (longLength > MAX_FORM_BYTES.toLong()) {
                            val msg = "Submission too large"
                            if (wantsHtml) send("413 Payload Too Large", "text/html; charset=utf-8", resultPage(texts, accent, false, msg).toByteArray(Charsets.UTF_8))
                            else send("413 Payload Too Large", "application/json", json(false, msg))
                            return@use
                        }
                        if (length !in 1..MAX_FORM_BYTES) {
                            send("400 Bad Request", "application/json", json(false, texts.nothingToSend))
                            return@use
                        }
                        val bytes = ByteArray(length)
                        var read = 0
                        while (read < length) {
                            val n = input.read(bytes, read, length - read)
                            if (n < 0) break
                            read += n
                        }
                        val form = parseForm(String(bytes, 0, read, Charsets.UTF_8))
                        val (entry, problem) = validate(form, texts)
                        if (entry == null) {
                            val err = problem ?: texts.missing
                            if (wantsHtml) send("200 OK", "text/html; charset=utf-8", resultPage(texts, accent, false, err).toByteArray(Charsets.UTF_8))
                            else send("200 OK", "application/json", json(false, err))
                        } else {
                            if (!submitAccepted.compareAndSet(false, true)) {
                                val msg = "Already submitted"
                                if (wantsHtml) send("409 Conflict", "text/html; charset=utf-8", resultPage(texts, accent, false, msg).toByteArray(Charsets.UTF_8))
                                else send("409 Conflict", "application/json", json(false, msg))
                                return@use
                            }
                            acceptAndRespond(entry, handle, texts, accent, statusExpiresAtMs, wantsHtml, onAccepted, onEntry, ::send)
                        }
                    }
                    else -> sendNotFound()
                }
            }
        }
    }

    private fun acceptAndRespond(
        entry: Entry,
        handle: Handle,
        texts: Texts,
        accent: String,
        statusExpiresAtMs: AtomicLong,
        wantsHtml: Boolean,
        onAccepted: (Entry) -> Unit,
        onEntry: (Entry) -> String,
        send: (String, String, ByteArray) -> Unit
    ) {
        val policy = handle.tokenPolicy
        val acceptedPhase = TokenFork.acceptedPhase(policy)
        val acceptedMsg = TokenFork.acceptedMessage(policy, texts.sending)
        if (TokenFork.keepSessionAliveAfterAccept(policy)) {
            statusExpiresAtMs.set(System.currentTimeMillis() + STATUS_TTL_MS)
            handle.updateStatus(acceptedPhase, acceptedMsg)
        }
        // Notify TV immediately so Importing appears the moment submit is accepted.
        runCatching { onAccepted(entry) }
        if (wantsHtml) {
            send("200 OK", "text/html; charset=utf-8", resultPage(texts, accent, true, acceptedMsg).toByteArray(Charsets.UTF_8))
        } else {
            send(
                "200 OK",
                "application/json",
                "{\"ok\":true,\"state\":${quote(acceptedPhase.wireName)},\"message\":${quote(acceptedMsg)}}".toByteArray(Charsets.UTF_8)
            )
        }
        // Fork row 5 & 7: Option 2 kills the token & closes the server immediately after accept.
        TokenFork.onSubmitAccepted(policy, handle)
        Thread {
            val result = runCatching { onEntry(entry) }
            if (TokenFork.keepSessionAliveAfterAccept(policy) && !handle.isStopped) {
                result.onSuccess { msg ->
                    if (handle.currentStatus().phase == ImportPhase.IMPORTING) {
                        handle.updateStatus(ImportPhase.DONE, msg)
                    }
                }.onFailure {
                    handle.updateStatus(ImportPhase.ERROR, texts.couldNotAdd, canEdit = true)
                }
            }
        }.apply { isDaemon = true; name = "add-from-phone-import"; start() }
    }

    private fun parseForm(body: String): Map<String, String> =
        body.split('&').filter { it.isNotEmpty() }.associate { pair ->
            val k = pair.substringBefore('=')
            val v = pair.substringAfter('=', "")
            fun dec(s: String) = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)
            val key = dec(k)
            val raw = dec(v)
            // Preserve whitespace for passwords and Stalker advanced provider keys (parity with TV forms).
            val preserve = key == "pass" || key == "spass" || key == "serial" || key == "devid" || key == "devid2" || key == "sig"
            key to if (preserve) raw else raw.trim()
        }

    private fun Texts.toValidationMessages() = ValidationMessages(
        playlistMissing = playlistMissing,
        playlistScheme = playlistScheme,
        epgScheme = epgScheme,
        serverMissing = serverMissing,
        serverInvalid = serverInvalid,
        credentialsMissing = credentialsMissing,
        inclusionMissing = inclusionMissing,
        epgMissing = epgMissing,
        portalInvalid = portalInvalid,
        macInvalid = macInvalid
    )

    /** The entry, or why it can't be added (shared pure-Kotlin validation with TV forms). */
    internal fun validate(f: Map<String, String>, texts: Texts): Pair<Entry?, String?> {
        val msgs = texts.toValidationMessages()
        val kind = f["kind"].orEmpty()
        val name = f["name"].orEmpty().take(80)
        // Without JS the EPG tab posts eurl/eua and unchecked checkboxes are omitted;
        // the js marker tells the two submission shapes apart.
        val js = f["js"] == "1"
        val rawUrl = if (kind == "epg" && !js) f["eurl"].orEmpty() else (if (kind == "epg") f["eurl"]?.takeIf { it.isNotBlank() } else null) ?: f["url"].orEmpty()
        val rawEpg = f["epg"].orEmpty()
        val rawServer = f["server"].orEmpty()
        val user = f["user"].orEmpty()
        val pass = f["pass"].orEmpty()
        val includeLive = if (js) f["live"] != "0" else f["live"] == "1"
        val includeVod = if (js) f["vod"] != "0" else f["vod"] == "1"
        val url = if (kind == "m3u" || kind == "epg") FirstRunValidation.normalizeHttpUrl(rawUrl) else rawUrl
        val epg = FirstRunValidation.normalizeHttpUrl(rawEpg)
        val server = if (kind == "xtream") FirstRunValidation.normalizeHttpUrl(rawServer) else rawServer
        val ua = (if (kind == "epg" && !js) f["eua"].orEmpty() else (if (kind == "epg") f["eua"]?.takeIf { it.isNotBlank() } else null) ?: f["ua"].orEmpty()).take(300)
        val entry = Entry(
            kind = kind, name = name, url = url, epgUrl = epg, userAgent = ua,
            server = server, username = user, password = pass,
            includeLive = includeLive, includeVod = includeVod
        )
        return when (kind) {
            "m3u" -> {
                val err = FirstRunValidation.validateM3u(url, epg, msgs)
                if (err != null) null to err.message else entry to null
            }
            "xtream" -> {
                val err = FirstRunValidation.validateXtream(server, user, pass, epg, includeLive, includeVod, msgs)
                if (err != null) null to err.message else entry to null
            }
            "stalker" -> {
                val portal = f["portal"].orEmpty()
                val rawMac = f["mac"].orEmpty()
                val err = FirstRunValidation.validateStalker(portal, rawMac, epg, includeLive, includeVod, msgs)
                if (err != null) null to err.message
                else {
                    val mac = FirstRunValidation.normalizeMac(rawMac) ?: return null to texts.macInvalid
                    entry.copy(stalker = com.nuvio.stalker.StalkerConfig(
                        portal, mac, f["suser"].orEmpty(), f["spass"].orEmpty(), f["serial"].orEmpty(),
                        f["devid"].orEmpty(), f["devid2"].orEmpty(), f["sig"].orEmpty(),
                        f["tz"].orEmpty().ifBlank { "UTC" }, f["lang"].orEmpty().ifBlank { "en" }
                    )) to null
                }
            }
            "epg" -> {
                val err = FirstRunValidation.validateEpg(url, msgs)
                if (err != null) null to err.message else entry to null
            }
            else -> null to texts.kindMissing
        }
    }

    /** JSON string literals also safe inside an HTML script block. */
    private fun quote(s: String): String = buildString(s.length + 2) {
        append('"')
        for (c in s) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '<' -> append("\\u003c")
                '>' -> append("\\u003e")
                '&' -> append("\\u0026")
                '\u2028' -> append("\\u2028")
                '\u2029' -> append("\\u2029")
                else -> if (c.code < 0x20) {
                    append("\\u")
                    append(c.code.toString(16).padStart(4, '0'))
                } else append(c)
            }
        }
        append('"')
    }

    private fun json(ok: Boolean, message: String) = "{\"ok\":$ok,\"message\":${quote(message)}}".toByteArray(Charsets.UTF_8)

    private fun statusJson(s: ImportStatusSnapshot) =
        ("{\"phase\":${quote(s.phase.wireName)},\"message\":${quote(s.message)}," +
            "\"channelsFound\":${s.channelsFound},\"guideStage\":${quote(s.guideStage)}," +
            "\"canEdit\":${s.canEdit}}").toByteArray(Charsets.UTF_8)

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

    /** Relative-luminance contrast foreground for Mistral phone pages (crisp on white, red, purple, blue). */
    internal fun iptvAccentForeground(accent: String): String {
        val hex = accent.removePrefix("#").trim()
        if (hex.length != 6) return "#0B0B10"
        val r = hex.substring(0, 2).toIntOrNull(16) ?: return "#0B0B10"
        val g = hex.substring(2, 4).toIntOrNull(16) ?: return "#0B0B10"
        val b = hex.substring(4, 6).toIntOrNull(16) ?: return "#0B0B10"
        val lum = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
        return if (lum > 0.56) "#0B0B10" else "#FFFFFF"
    }

    /** Transparent inline SVG wordmark (CSP-safe under default-src 'none', zero network requests). */
    internal fun iptvWordmarkSvg(brandName: String): String =
        """<svg class="wordmark" width="132" height="28" viewBox="0 0 132 28" role="img" aria-label="${esc(brandName)}" xmlns="http://www.w3.org/2000/svg">""" +
            """<rect x="0" y="6" width="4" height="16" rx="2" fill="var(--accent)"/>""" +
            """<text x="12" y="21" fill="#F5F7F8" font-family="-apple-system,Roboto,Segoe UI,sans-serif" font-size="20" font-weight="700" letter-spacing="0.4">${esc(brandName)}</text>""" +
            """</svg>"""

    /** One shared dark visual system for all four Mistral phone LAN pages (no external fonts/CDN). */
    internal fun iptvPhoneSharedCss(accent: String, wide: Boolean = false): String = """
:root{--accent:${esc(accent)};--accent-fg:${iptvAccentForeground(accent)};--bg:#000;--card:#1C1C1E;--field:#262629;--border:#2C2C30;--field-border:#3A3A3F;--text:#F5F7F8;--muted:#9A9AA3;--danger:#E5534B;--ok:#3FB950}
*{box-sizing:border-box}
body{margin:0;background:var(--bg);color:var(--text);font:16px/1.45 -apple-system,Roboto,"Segoe UI",sans-serif;-webkit-font-smoothing:antialiased}
main{max-width:${if (wide) "640px" else "460px"};margin:0 auto;padding:24px 18px 36px;display:flex;flex-direction:column;gap:16px}
.top{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap}
.top-center{display:flex;flex-direction:column;align-items:center;gap:12px}
.brand{display:flex;align-items:center;gap:10px}
.wordmark{display:block;height:28px;width:auto;background:transparent}
.logo{display:block;max-width:210px;max-height:44px;width:auto;height:auto;background:transparent;border:0}
.chip{display:inline-flex;align-items:center;gap:8px;background:var(--card);border:1px solid var(--border);border-radius:999px;padding:6px 12px;font-size:14px;color:var(--text)}
.dot{width:8px;height:8px;border-radius:50%;background:var(--ok);flex:none}
h1{margin:0 0 4px;font-size:23px;line-height:1.2;font-weight:700}
h2{margin:0;font-size:19px;font-weight:700}
.sub{margin:0;font-size:15px;color:var(--muted);line-height:1.45}
.card{background:var(--card);border:1px solid var(--border);border-radius:20px;padding:20px;display:flex;flex-direction:column;gap:12px}
.card.center{align-items:center;text-align:center}
.seg{position:absolute;opacity:0;pointer-events:none}
.tabs{display:grid;grid-template-columns:repeat(4,1fr);gap:4px;background:var(--card);border:1px solid var(--border);border-radius:14px;padding:4px}
.tabs label{min-height:48px;display:flex;align-items:center;justify-content:center;border-radius:10px;font-size:15px;color:var(--muted);cursor:pointer;text-align:center;padding:4px}
#k-m3u:checked~.tabs label[for=k-m3u],#k-xtream:checked~.tabs label[for=k-xtream],#k-stalker:checked~.tabs label[for=k-stalker],#k-epg:checked~.tabs label[for=k-epg]{background:var(--accent);color:var(--accent-fg);font-weight:700}
[data-for]{display:none!important}
#k-m3u:checked~form [data-for~="m3u"],#k-xtream:checked~form [data-for~="xtream"],#k-stalker:checked~form [data-for~="stalker"],#k-epg:checked~form [data-for~="epg"]{display:flex!important}
form{display:flex;flex-direction:column;gap:14px}
.field{display:flex;flex-direction:column;gap:6px}
label.fl{font-size:15px;color:var(--muted)}
input:not([type]),input[type=text],input[type=url],input[type=password],input[type=file]{min-height:52px;background:var(--field);border:1px solid var(--field-border);border-radius:14px;padding:10px 14px;color:var(--text);font-size:16px;font-family:inherit;width:100%}
input:focus{outline:none;border-color:var(--accent)}
input.err{border-color:var(--danger)}
.check{display:flex;align-items:center;gap:10px;font-size:16px;color:var(--text);min-height:44px}
.check input{width:22px;height:22px;accent-color:var(--accent)}
textarea{width:100%;height:50vh;background:var(--field);color:var(--text);border:1px solid var(--field-border);border-radius:14px;font-family:ui-monospace,SFMono-Regular,Menlo,monospace;font-size:12px;padding:12px}
.btn,.send,.alt,.download{display:inline-flex;align-items:center;justify-content:center;width:100%;min-height:50px;border:0;border-radius:999px;font-size:16px;font-weight:700;font-family:inherit;cursor:pointer;padding:0 20px;text-decoration:none}
.btn,.send{background:var(--accent);color:var(--accent-fg)}
.send{margin-top:4px}
.btn.alt,.alt,.download{background:var(--field);color:var(--text);border:1px solid var(--field-border)}
.btn:disabled,.send:disabled{opacity:.55;cursor:not-allowed}
a{color:var(--accent);text-decoration:none}
a.link{font-size:14px;text-align:center;color:var(--muted);text-decoration:underline}
.bar{width:100%;height:6px;border-radius:3px;background:#3A3A3F;overflow:hidden}
.bar>div{width:45%;height:100%;background:var(--accent);border-radius:3px;animation:ind 1.4s ease-in-out infinite}
@keyframes ind{0%{transform:translateX(-100%)}100%{transform:translateX(240%)}}
#file{display:none}
#fname{font-size:13px;color:var(--muted);text-align:center;min-height:18px;word-break:break-all}
#msg{min-height:22px;font-size:15px;text-align:center;line-height:1.4}
#msg.bad{color:var(--danger)}
#msg.ok{color:var(--ok)}
#full{display:none}
.note{margin:0;font-size:13px;color:var(--muted);text-align:center;line-height:1.5}
[hidden]{display:none!important}
@media(prefers-reduced-motion:reduce){.bar>div{animation:none;width:100%}}
"""

    /** Minimal HTML response for non-JS POST submissions (no credentials echoed). */
    private fun resultPage(texts: Texts, accent: String, ok: Boolean, message: String): String =
        if (com.nuvio.tv.BuildConfig.IS_IPTV_ONLY) {
            """<!doctype html>
<html lang="${esc(texts.languageTag)}" dir="${if (texts.isRtl) "rtl" else "ltr"}"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${esc(texts.title)}</title>
<style>${iptvPhoneSharedCss(accent)}</style></head><body><main>
<div class="top-center">${iptvWordmarkSvg(texts.brandName)}</div>
<div class="card center">
<svg width="36" height="36" viewBox="0 0 24 24" fill="none" aria-hidden="true"><circle cx="12" cy="12" r="10" stroke="${if (ok) "#3FB950" else "#E5534B"}" stroke-width="2"/><path d="${if (ok) "M8 12.5l2.5 2.5L16 9.5" else "M12 8v5M12 16h.01"}" stroke="${if (ok) "#3FB950" else "#E5534B"}" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg>
<h1>${esc(if (ok) texts.title else texts.couldNotAdd)}</h1>
<p class="sub">${esc(message)}</p>
</div></main></body></html>"""
        } else {
            """<!doctype html>
<html lang="${esc(texts.languageTag)}" dir="${if (texts.isRtl) "rtl" else "ltr"}"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${esc(texts.title)}</title>
<style>
:root{--accent:${esc(accent)}}
*{box-sizing:border-box}
body{margin:0;background:#000;color:#fff;font:16px/1.45 -apple-system,Roboto,"Segoe UI",sans-serif}
main{max-width:440px;margin:0 auto;padding:48px 20px;display:flex;flex-direction:column;gap:16px;text-align:center}
.card{background:#242424;border-radius:20px;padding:28px 20px;display:flex;flex-direction:column;align-items:center;gap:12px}
h1{margin:0;font-size:22px}
p{margin:0;font-size:16px;color:#9A9A9A}
</style></head><body><main><div class="card">
<svg width="36" height="36" viewBox="0 0 24 24" fill="none" aria-hidden="true"><circle cx="12" cy="12" r="10" stroke="${if (ok) "#3FB950" else "#E5534B"}" stroke-width="2"/><path d="${if (ok) "M8 12.5l2.5 2.5L16 9.5" else "M12 8v5M12 16h.01"}" stroke="${if (ok) "#3FB950" else "#E5534B"}" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg>
<h1>${esc(if (ok) texts.title else texts.couldNotAdd)}</h1>
<p>${esc(message)}</p>
</div></main></body></html>"""
        }

    /** Self-contained phone import page (<30 KB, inline SVG, no images, no external hosts, works without JS). */
    internal fun buildPage(
        token: String,
        texts: Texts,
        accent: String,
        tokenPolicy: TokenPolicy = DEFAULT_TOKEN_POLICY
    ): String {
        val safeAction = "/${esc(token)}/add"
        val includePolling = TokenFork.includesPollingInPage(tokenPolicy)
        val includeProgressStates = TokenFork.includesProgressStates(tokenPolicy)
        val allowEdit = TokenFork.allowsEditDetails(tokenPolicy)
        // Fork row 1 & 3: Option 2 emits ZERO polling JS and only the Sent to your TV view.
        val statusPanelHtml = if (includeProgressStates) {
            """<section id="statusCard" class="card" hidden aria-live="polite">
<div id="stIcon" aria-hidden="true"></div>
<h2 id="stTitle"></h2>
<p id="stSub" class="sub"></p>
<div id="stBarWrap" class="bar" hidden><div id="stBarFill"></div></div>
${if (allowEdit) """<button type="button" id="editBtn" class="alt" hidden>Edit details</button>""" else ""}
</section>"""
        } else {
            """<section id="statusCard" class="card" hidden aria-live="polite">
<svg width="36" height="36" viewBox="0 0 24 24" fill="none" aria-hidden="true"><circle cx="12" cy="12" r="10" stroke="#3FB950" stroke-width="2"/><path d="M8 12.5l2.5 2.5L16 9.5" stroke="#3FB950" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg>
<h2>Sent to your TV</h2>
<p class="sub">You can close this page.</p>
</section>"""
        }
        val pollScript = if (includePolling) {
            """var timer=null,startedAt=0;
function stopPoll(){if(timer){clearInterval(timer);timer=null}}
function setIcon(kind){var e=document.getElementById('stIcon');
if(kind==='ok')e.innerHTML='<svg width="36" height="36" viewBox="0 0 24 24" fill="none"><circle cx="12" cy="12" r="10" stroke="#3FB950" stroke-width="2"/><path d="M8 12.5l2.5 2.5L16 9.5" stroke="#3FB950" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg>';
else if(kind==='err')e.innerHTML='<svg width="36" height="36" viewBox="0 0 24 24" fill="none"><circle cx="12" cy="12" r="10" stroke="#E5534B" stroke-width="2"/><path d="M12 8v5M12 16h.01" stroke="#E5534B" stroke-width="2" stroke-linecap="round"/></svg>';
else e.innerHTML='<svg width="36" height="36" viewBox="0 0 24 24" fill="none"><circle cx="12" cy="12" r="10" stroke="#444" stroke-width="2"/><path d="M12 2a10 10 0 0 1 10 10" stroke="var(--accent)" stroke-width="2" stroke-linecap="round"/></svg>'}
function renderStatus(s){var sc=document.getElementById('statusCard'),t=document.getElementById('stTitle'),sub=document.getElementById('stSub'),bw=document.getElementById('stBarWrap'),eb=document.getElementById('editBtn');
document.getElementById('f').hidden=true;sc.hidden=false;
if(s.phase==='importing'){setIcon('load');t.textContent='Importing on your TV';sub.textContent=s.channelsFound>0?(s.channelsFound+' channels found'+(s.guideStage?' · '+s.guideStage:'')):(s.message||labels.sending);bw.hidden=false;if(eb)eb.hidden=true}
else if(s.phase==='done'||s.phase==='sent'){stopPoll();setIcon('ok');t.textContent='Sent to your TV';sub.textContent=s.message||'Finish setup on your TV.';bw.hidden=true;if(eb)eb.hidden=true}
else if(s.phase==='error'){stopPoll();setIcon('err');t.textContent='Could not import';sub.textContent=s.message||labels.couldNotAdd;bw.hidden=true;if(eb)eb.hidden=!s.canEdit}
else if(s.phase==='waiting'&&s.canEdit){stopPoll();sc.hidden=true;document.getElementById('f').hidden=false}}
function startPoll(){stopPoll();startedAt=Date.now();timer=setInterval(function(){
if(Date.now()-startedAt>300000){stopPoll();return}
fetch(base+'/status',{cache:'no-store'}).then(function(r){if(!r.ok){stopPoll();return null}return r.json()}).then(function(s){if(s)renderStatus(s)}).catch(function(){stopPoll()})},2000)}
${if (allowEdit) """var editBtn=document.getElementById('editBtn');if(editBtn)editBtn.onclick=function(){document.getElementById('statusCard').hidden=true;document.getElementById('f').hidden=false;document.querySelectorAll('input[type=password]').forEach(function(i){i.value=''})};""" else ""}"""
        } else {
            ""
        }
        val onAcceptScript = if (includePolling) {
            """renderStatus({phase:j.state||'importing',message:j.message||labels.sending,channelsFound:0,canEdit:false});startPoll();"""
        } else {
            """document.getElementById('f').hidden=true;document.getElementById('statusCard').hidden=false;"""
        }

        val pageStyle = if (com.nuvio.tv.BuildConfig.IS_IPTV_ONLY) iptvPhoneSharedCss(accent) else """
:root{--accent:${esc(accent)};--bg:#000;--card:#242424;--field:#2D2D2D;--muted:#9A9A9A;--danger:#E5534B;--ok:#3FB950}
*{box-sizing:border-box}
body{margin:0;background:var(--bg);color:#fff;font:16px/1.45 -apple-system,Roboto,"Segoe UI",sans-serif}
main{max-width:460px;margin:0 auto;padding:24px 18px 36px;display:flex;flex-direction:column;gap:18px}
.top{display:flex;align-items:center;justify-content:space-between;gap:12px}
.brand{display:flex;align-items:center;gap:10px;font-weight:700;font-size:18px}
.chip{display:inline-flex;align-items:center;gap:8px;background:var(--card);border-radius:999px;padding:6px 12px;font-size:16px;color:#fff}
.dot{width:8px;height:8px;border-radius:50%;background:var(--ok);flex:none}
h1{margin:0 0 4px;font-size:24px;line-height:1.2}
h2{margin:0;font-size:20px}
.sub{margin:0;font-size:16px;color:var(--muted)}
.seg{position:absolute;opacity:0;pointer-events:none}
.tabs{display:grid;grid-template-columns:repeat(4,1fr);gap:4px;background:var(--card);border-radius:14px;padding:4px}
.tabs label{min-height:48px;display:flex;align-items:center;justify-content:center;border-radius:10px;font-size:16px;color:var(--muted);cursor:pointer;text-align:center;padding:4px}
#k-m3u:checked~.tabs label[for=k-m3u],#k-xtream:checked~.tabs label[for=k-xtream],#k-stalker:checked~.tabs label[for=k-stalker],#k-epg:checked~.tabs label[for=k-epg]{background:var(--accent);color:#000;font-weight:700}
[data-for]{display:none!important}
#k-m3u:checked~form [data-for~="m3u"],#k-xtream:checked~form [data-for~="xtream"],#k-stalker:checked~form [data-for~="stalker"],#k-epg:checked~form [data-for~="epg"]{display:flex!important}
form{display:flex;flex-direction:column;gap:14px}
.field{display:flex;flex-direction:column;gap:6px}
label.fl{font-size:16px;color:var(--muted)}
input[type=text],input[type=url],input[type=password],input[type=file]{min-height:52px;background:var(--field);border:1px solid #3A3A3A;border-radius:14px;padding:10px 14px;color:#fff;font-size:16px;font-family:inherit;width:100%}
input:focus{outline:none;border-color:var(--accent)}
input.err{border-color:var(--danger)}
.check{display:flex;align-items:center;gap:10px;font-size:16px;color:#fff;min-height:44px}
.check input{width:22px;height:22px;accent-color:var(--accent)}
.send,.alt{min-height:52px;border:0;border-radius:999px;font-size:16px;font-weight:700;font-family:inherit;cursor:pointer;padding:0 20px}
.send{background:var(--accent);color:#000;margin-top:4px}
.send:disabled{opacity:.6}
.alt{background:var(--card);color:#fff;border:1px solid #3A3A3A}
.card{background:var(--card);border-radius:20px;padding:28px 20px;display:flex;flex-direction:column;align-items:center;gap:12px;text-align:center}
.bar{width:100%;height:6px;border-radius:3px;background:#444;overflow:hidden}
.bar>div{width:45%;height:100%;background:var(--accent);border-radius:3px;animation:ind 1.4s ease-in-out infinite}
@keyframes ind{0%{transform:translateX(-100%)}100%{transform:translateX(240%)}}
#msg{min-height:22px;font-size:16px;text-align:center}
#msg.bad{color:var(--danger)}#msg.ok{color:var(--ok)}
.note{margin:0;font-size:16px;color:var(--muted);text-align:center}
[hidden]{display:none!important}
@media(prefers-reduced-motion:reduce){.bar>div{animation:none;width:100%}}
"""
        val brandHtml = if (com.nuvio.tv.BuildConfig.IS_IPTV_ONLY) {
            """<div class="brand">${iptvWordmarkSvg(texts.brandName)}</div>"""
        } else {
            """<div class="brand"><svg width="26" height="26" viewBox="0 0 24 24" fill="none" aria-hidden="true"><rect x="2" y="4" width="20" height="14" rx="4" stroke="var(--accent)" stroke-width="2"/><path d="M8 21h8" stroke="var(--accent)" stroke-width="2" stroke-linecap="round"/></svg><span>${esc(texts.brandName)}</span></div>"""
        }

        return """<!doctype html>
<html lang="${esc(texts.languageTag)}" dir="${if (texts.isRtl) "rtl" else "ltr"}"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${esc(texts.title)}</title>
<style>$pageStyle</style></head><body><main>
<div class="top">
$brandHtml
<div class="chip"><span class="dot"></span><span>${esc(texts.connectedTo)}</span></div>
</div>
<div><h1>${esc(texts.heading)}</h1><p class="sub">${esc(texts.instructions)}</p></div>
<input class="seg" type="radio" name="kind" id="k-m3u" form="f" value="m3u" checked>
<input class="seg" type="radio" name="kind" id="k-xtream" form="f" value="xtream">
<input class="seg" type="radio" name="kind" id="k-stalker" form="f" value="stalker">
<input class="seg" type="radio" name="kind" id="k-epg" form="f" value="epg">
<div class="tabs" role="tablist" aria-label="${esc(texts.whatToAdd)}">
<label for="k-m3u">${esc(texts.m3uTab)}</label>
<label for="k-xtream">${esc(texts.xtreamTab)}</label>
<label for="k-stalker">${esc(texts.stalkerTab)}</label>
<label for="k-epg">${esc(texts.epgTab)}</label>
</div>
${statusPanelHtml}
<form id="f" method="post" action="$safeAction" autocomplete="off" novalidate>
<input type="hidden" id="jsInput" name="js" value="0">
<div class="field"><label class="fl" for="name">${esc(texts.nameLabel)}</label><input id="name" name="name" type="text" dir="auto" placeholder="${esc(texts.providerPlaceholder)}"></div>
<div class="field" data-for="m3u"><label class="fl" for="url">${esc(texts.playlistLabel)}</label><input id="url" name="url" type="url" dir="ltr" inputmode="url" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="${esc(texts.playlistPlaceholder)}"></div>
<div class="field" data-for="m3u"><label class="fl" for="ua">${esc(texts.userAgentLabel)}</label><input id="ua" name="ua" type="text" dir="ltr" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="${esc(texts.userAgentPlaceholder)}"></div>
<div class="field" data-for="xtream"><label class="fl" for="server">${esc(texts.serverLabel)}</label><input id="server" name="server" type="url" dir="ltr" inputmode="url" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="${esc(texts.serverPlaceholder)}"></div>
<div class="field" data-for="xtream"><label class="fl" for="user">${esc(texts.usernameLabel)}</label><input id="user" name="user" type="text" dir="auto" autocapitalize="off" autocorrect="off" spellcheck="false"></div>
<div class="field" data-for="xtream"><label class="fl" for="pass">${esc(texts.passwordLabel)}</label><input id="pass" name="pass" type="password" dir="ltr" autocapitalize="off" autocorrect="off" spellcheck="false"></div>
<div class="field" data-for="stalker"><label class="fl" for="portal">${esc(texts.portalLabel)}</label><input id="portal" name="portal" type="url" dir="ltr" inputmode="url" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="https://…/stalker_portal/c/"></div>
<div class="field" data-for="stalker"><label class="fl" for="mac">${esc(texts.macLabel)}</label><input id="mac" name="mac" type="text" dir="ltr" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="00:00:00:00:00:00"></div>
<label class="check" data-for="xtream stalker"><input id="live" name="live" type="checkbox" value="1" checked>${esc(texts.includeLive)}</label>
<label class="check" data-for="m3u xtream stalker"><input id="vod" name="vod" type="checkbox" value="1" checked>${esc(texts.includeVod)}</label>
<div class="field" data-for="m3u xtream stalker"><label class="fl" for="epg">${esc(texts.epgOptionalLabel)}</label><input id="epg" name="epg" type="url" dir="ltr" inputmode="url" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="${esc(texts.epgPlaceholder)}"></div>
<div class="field" data-for="epg"><label class="fl" for="eurl">${esc(texts.epgLabel)}</label><input id="eurl" name="eurl" type="url" dir="ltr" inputmode="url" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="${esc(texts.epgPlaceholder)}"></div>
<div class="field" data-for="epg"><label class="fl" for="efile">${esc(texts.epgFileLabel)}</label><input id="efile" type="file" accept=".xml,.gz,.xmltv,application/xml,text/xml,application/gzip"></div>
<div class="field" data-for="epg"><label class="fl" for="eua">${esc(texts.userAgentLabel)}</label><input id="eua" name="eua" type="text" dir="ltr" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="${esc(texts.userAgentPlaceholder)}"></div>
<button class="send" type="submit" id="send">${esc(texts.send)}</button>
<div id="msg" role="status"></div>
</form>
<p class="note">${esc(texts.networkNote)}</p>
</main>
<script>
var labels={provider:${quote(texts.providerPlaceholder)},guide:${quote(texts.guidePlaceholder)},sending:${quote(texts.sending)},unreachable:${quote(texts.unreachable)},file:${quote(texts.epgFileSending)},couldNotAdd:${quote(texts.couldNotAdd)}};
var base=location.pathname.replace(/\/$/,'');
function curKind(){var c=document.querySelector('input[name=kind]:checked');return c?c.value:'m3u'}
function syncKind(){var k=curKind();document.getElementById('jsInput').value='1';document.getElementById('name').placeholder=k==='epg'?labels.guide:labels.provider;msg('','')}
document.querySelectorAll('input[name=kind]').forEach(function(r){r.onchange=syncKind});syncKind();
function msg(t,c){var m=document.getElementById('msg');m.textContent=t;m.className=c}
function v(id){return document.getElementById(id).value.trim()}
function normUrl(s){return (!s||/^[a-z]+:\/\//i.test(s))?s:((s.indexOf('.')>=0||s.indexOf(':')>=0)?'http://'+s:s)}
function normMac(s){var h=s.replace(/[:-]/g,'').replace(/\s+/g,'').toUpperCase();return /^[0-9A-F]{12}$/.test(h)?h.match(/.{2}/g).join(':'):s}
$pollScript
document.getElementById('f').onsubmit=function(e){e.preventDefault();
var k=curKind();var gf=document.getElementById('efile').files[0];
if(k==='epg'&&gf){var fb=document.getElementById('send');fb.disabled=true;msg(labels.file,'');
fetch(base+'/epgfile?name='+encodeURIComponent(v('name')||gf.name.replace(/\.(xml|gz|xmltv)+$/i,'')),{method:'POST',headers:{'Content-Type':'application/octet-stream','Accept':'application/json'},body:gf})
.then(function(r){return r.json()}).then(function(j){if(j.ok){$onAcceptScript}else msg(j.message,'bad')})
.catch(function(){msg(labels.unreachable,'bad')}).finally(function(){fb.disabled=false});return}
var p=new URLSearchParams();p.set('js','1');p.set('kind',k);p.set('name',v('name'));
if(k==='m3u'){p.set('url',normUrl(v('url')));p.set('epg',normUrl(v('epg')));p.set('ua',v('ua'));p.set('vod',document.getElementById('vod').checked?'1':'0')}
else if(k==='xtream'){p.set('server',normUrl(v('server')));p.set('user',v('user'));p.set('pass',document.getElementById('pass').value);
p.set('live',document.getElementById('live').checked?'1':'0');p.set('vod',document.getElementById('vod').checked?'1':'0');p.set('epg',normUrl(v('epg')))}
else if(k==='stalker'){p.set('portal',v('portal'));p.set('mac',normMac(v('mac')));
p.set('live',document.getElementById('live').checked?'1':'0');p.set('vod',document.getElementById('vod').checked?'1':'0');p.set('epg',normUrl(v('epg')))}
else{p.set('url',normUrl(v('eurl')));p.set('ua',v('eua'))}
var b=document.getElementById('send');b.disabled=true;msg(labels.sending,'');
fetch(base+'/add',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded','Accept':'application/json'},body:p.toString()})
.then(function(r){return r.json()}).then(function(j){
if(j.ok){document.querySelectorAll('input[type=password]').forEach(function(i){i.value=''});$onAcceptScript}
else msg(j.message,'bad')})
.catch(function(){msg(labels.unreachable,'bad')})
.finally(function(){b.disabled=false})};
</script></body></html>"""
    }
}
