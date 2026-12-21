package com.nuvio.tv.livetv.mui

import java.net.URI

/**
 * Pure-Kotlin state machine, focus-order model, and validation logic for Surface 6 (First Run).
 * Contains zero Android types so every path and rule is directly JVM-testable (Gate A).
 */
enum class FirstRunOrigin {
    LIVE_TV,
    SPORTS
}

enum class FirstRunSource {
    M3U,
    XTREAM,
    STALKER,
    ADDON,
    PHONE
}

enum class PhoneSessionUiState {
    WAITING,
    CONNECTED,
    TIMED_OUT,
    NO_NETWORK
}

enum class GuideImportStage {
    NONE,
    WAITING,
    READING,
    DONE
}

sealed interface FirstRunStep {
    data object Welcome : FirstRunStep
    data object SourceChoice : FirstRunStep
    data class Form(val source: FirstRunSource) : FirstRunStep
    data object FromPhone : FirstRunStep
    data class Importing(val label: String, val isGuide: Boolean, val source: FirstRunSource?) : FirstRunStep
    data class ImportError(val reason: String, val source: FirstRunSource?, val canEditDetails: Boolean) : FirstRunStep
    data object GuideFound : FirstRunStep
    data object GuideStep : FirstRunStep
    data class GuideError(val reason: String) : FirstRunStep
    data object EntryShimmer : FirstRunStep
    data class Finished(val origin: FirstRunOrigin) : FirstRunStep
}

data class FirstRunState(
    val origin: FirstRunOrigin,
    val hasExistingPlaylist: Boolean,
    val step: FirstRunStep,
    val lastSource: FirstRunSource = FirstRunSource.M3U,
    val lastFormValues: Map<String, String> = emptyMap(),
    val phoneSessionState: PhoneSessionUiState = PhoneSessionUiState.WAITING,
    val channelsFound: Int = 0,
    val guideStage: GuideImportStage = GuideImportStage.NONE,
    val progressFraction: Float = 0f,
    val addedPlaylistId: String? = null,
    val addedEpgId: String? = null,
    val submittedEpgUrl: String = ""
)

class FirstRunStateMachine(
    private val origin: FirstRunOrigin,
    private val hasExistingPlaylist: Boolean,
    private val allowPhoneEditDetails: Boolean = true
) {
    var state: FirstRunState = FirstRunState(
        origin = origin,
        hasExistingPlaylist = hasExistingPlaylist,
        step = initialStep(origin, hasExistingPlaylist)
    )
        private set

    fun onGetStarted(): FirstRunState {
        if (state.step == FirstRunStep.Welcome) {
            state = state.copy(step = FirstRunStep.SourceChoice)
        }
        return state
    }

    fun onSelectSource(source: FirstRunSource): FirstRunState {
        val nextStep = if (source == FirstRunSource.PHONE) FirstRunStep.FromPhone else FirstRunStep.Form(source)
        state = state.copy(
            lastSource = source,
            phoneSessionState = if (source == FirstRunSource.PHONE) PhoneSessionUiState.WAITING else state.phoneSessionState,
            step = nextStep
        )
        return state
    }

    fun onPhoneSessionState(sessionState: PhoneSessionUiState): FirstRunState {
        state = state.copy(phoneSessionState = sessionState)
        return state
    }

    fun onSubmitForm(
        source: FirstRunSource,
        label: String,
        values: Map<String, String>,
        epgUrl: String = ""
    ): FirstRunState {
        // Never retain passwords across error/edit hops in state.
        val safeValues = values.filterKeys { it != "pass" && it != "spass" }
        state = state.copy(
            lastSource = source,
            lastFormValues = safeValues,
            submittedEpgUrl = epgUrl,
            channelsFound = 0,
            guideStage = if (epgUrl.isNotBlank()) GuideImportStage.WAITING else GuideImportStage.NONE,
            progressFraction = 0.08f,
            step = FirstRunStep.Importing(label = label, isGuide = false, source = source)
        )
        return state
    }

    fun onPhoneAccepted(source: FirstRunSource, label: String, epgUrl: String = ""): FirstRunState {
        state = state.copy(
            lastSource = FirstRunSource.PHONE,
            submittedEpgUrl = epgUrl,
            channelsFound = 0,
            guideStage = if (epgUrl.isNotBlank()) GuideImportStage.WAITING else GuideImportStage.NONE,
            progressFraction = 0.08f,
            step = FirstRunStep.Importing(label = label, isGuide = false, source = source)
        )
        return state
    }

    fun onUpdateAddedIds(playlistId: String? = state.addedPlaylistId, epgId: String? = state.addedEpgId): FirstRunState {
        state = state.copy(addedPlaylistId = playlistId, addedEpgId = epgId)
        return state
    }

    fun onImportProgress(
        channelsFound: Int = state.channelsFound,
        guideStage: GuideImportStage = state.guideStage,
        fraction: Float = state.progressFraction
    ): FirstRunState {
        if (state.step !is FirstRunStep.Importing) return state
        state = state.copy(
            channelsFound = channelsFound.coerceAtLeast(state.channelsFound),
            guideStage = guideStage,
            progressFraction = fraction.coerceIn(0f, 1f)
        )
        return state
    }

    /**
     * Guide-skip rule (spec section 8):
     * - Non-addon playlist with guide listings > 0 and no guide error -> GuideFound (skips GuideStep).
     * - Guide error -> GuideError.
     * - 0 listings or add-on list -> GuideStep.
     */
    fun onPlaylistImportSucceeded(
        guideListingCount: Int,
        guideError: String?,
        isAddon: Boolean
    ): FirstRunState {
        val next = when {
            !isAddon && guideListingCount > 0 && guideError.isNullOrBlank() -> FirstRunStep.GuideFound
            !guideError.isNullOrBlank() -> FirstRunStep.GuideError(guideError)
            else -> FirstRunStep.GuideStep
        }
        state = state.copy(
            guideStage = if (guideListingCount > 0) GuideImportStage.DONE else GuideImportStage.NONE,
            progressFraction = 1f,
            step = next
        )
        return state
    }

    fun onImportFailed(reason: String): FirstRunState {
        val current = state.step as? FirstRunStep.Importing
        if (current?.isGuide == true) {
            state = state.copy(step = FirstRunStep.GuideError(reason))
            return state
        }
        val canEdit = state.lastSource != FirstRunSource.PHONE || allowPhoneEditDetails
        state = state.copy(
            step = FirstRunStep.ImportError(
                reason = reason,
                source = current?.source ?: state.lastSource,
                canEditDetails = canEdit
            )
        )
        return state
    }

    fun onRetry(): FirstRunState {
        when (val step = state.step) {
            is FirstRunStep.ImportError -> {
                state = state.copy(
                    channelsFound = 0,
                    progressFraction = 0.08f,
                    step = FirstRunStep.Importing(
                        label = state.lastFormValues["name"].orEmpty().ifBlank { "Playlist" },
                        isGuide = false,
                        source = step.source ?: state.lastSource
                    )
                )
            }
            is FirstRunStep.GuideError -> {
                state = state.copy(
                    progressFraction = 0.12f,
                    guideStage = GuideImportStage.READING,
                    step = FirstRunStep.Importing(label = "Guide", isGuide = true, source = null)
                )
            }
            else -> Unit
        }
        return state
    }

    fun onEditDetails(): FirstRunState {
        val err = state.step as? FirstRunStep.ImportError ?: return state
        if (!err.canEditDetails) return state
        state = if (state.lastSource == FirstRunSource.PHONE) {
            state.copy(
                phoneSessionState = PhoneSessionUiState.WAITING,
                step = FirstRunStep.FromPhone
            )
        } else {
            state.copy(step = FirstRunStep.Form(state.lastSource))
        }
        return state
    }

    fun onGuideFoundComplete(): FirstRunState {
        if (state.step == FirstRunStep.GuideFound) {
            state = state.copy(step = FirstRunStep.EntryShimmer)
        }
        return state
    }

    fun onSubmitGuide(label: String, values: Map<String, String>): FirstRunState {
        state = state.copy(
            lastFormValues = values,
            guideStage = GuideImportStage.READING,
            progressFraction = 0.12f,
            step = FirstRunStep.Importing(label = label.ifBlank { "Guide" }, isGuide = true, source = null)
        )
        return state
    }

    fun onGuideImportSucceeded(): FirstRunState {
        state = state.copy(
            guideStage = GuideImportStage.DONE,
            progressFraction = 1f,
            step = FirstRunStep.EntryShimmer
        )
        return state
    }

    fun onAddGuideFromError(): FirstRunState {
        state = state.copy(step = FirstRunStep.GuideStep)
        return state
    }

    fun onSkipGuide(): FirstRunState {
        state = state.copy(step = FirstRunStep.EntryShimmer)
        return state
    }

    fun onFirstRowsArrived(): FirstRunState {
        if (state.step == FirstRunStep.EntryShimmer) {
            state = state.copy(step = FirstRunStep.Finished(origin))
        }
        return state
    }

    fun onCancelImporting(): FirstRunState {
        val importing = state.step as? FirstRunStep.Importing ?: return state
        state = if (importing.isGuide) {
            state.copy(addedEpgId = null, progressFraction = 0f, step = FirstRunStep.GuideStep)
        } else if (state.lastSource == FirstRunSource.PHONE) {
            state.copy(
                addedPlaylistId = null,
                addedEpgId = null,
                channelsFound = 0,
                progressFraction = 0f,
                step = FirstRunStep.FromPhone
            )
        } else {
            state.copy(
                addedPlaylistId = null,
                addedEpgId = null,
                channelsFound = 0,
                progressFraction = 0f,
                step = FirstRunStep.Form(state.lastSource)
            )
        }
        return state
    }

    /**
     * Returns true if Back was handled inside First Run; false to delegate to the hosting screen.
     */
    fun onBack(): Boolean {
        when (val step = state.step) {
            FirstRunStep.Welcome -> return false
            FirstRunStep.SourceChoice -> {
                state = if (origin == FirstRunOrigin.LIVE_TV && !hasExistingPlaylist) {
                    state.copy(step = FirstRunStep.Welcome)
                } else {
                    state.copy(step = FirstRunStep.Finished(origin))
                }
            }
            is FirstRunStep.Form, FirstRunStep.FromPhone -> {
                state = state.copy(step = FirstRunStep.SourceChoice)
            }
            is FirstRunStep.Importing -> {
                onCancelImporting()
            }
            is FirstRunStep.ImportError -> {
                state = if (step.canEditDetails && state.lastSource != FirstRunSource.PHONE) {
                    state.copy(step = FirstRunStep.Form(state.lastSource))
                } else {
                    state.copy(step = FirstRunStep.SourceChoice)
                }
            }
            FirstRunStep.GuideStep, is FirstRunStep.GuideError -> {
                onSkipGuide()
            }
            FirstRunStep.GuideFound -> Unit
            FirstRunStep.EntryShimmer -> {
                state = state.copy(step = FirstRunStep.Finished(origin))
            }
            is FirstRunStep.Finished -> return false
        }
        return true
    }

    companion object {
        fun initialStep(origin: FirstRunOrigin, hasExistingPlaylist: Boolean): FirstRunStep =
            if (origin == FirstRunOrigin.LIVE_TV && !hasExistingPlaylist) FirstRunStep.Welcome
            else FirstRunStep.SourceChoice
    }
}

/** Pure focus-order model (no wrap) for Gate A JVM tests and D-pad consistency. */
object FirstRunFocusOrder {
    val sourceTiles: List<FirstRunSource> = listOf(
        FirstRunSource.M3U,
        FirstRunSource.XTREAM,
        FirstRunSource.STALKER,
        FirstRunSource.ADDON,
        FirstRunSource.PHONE
    )

    val guideStepOrder: List<String> = listOf("name", "address", "add_guide", "skip")
    val importErrorOrder: List<String> = listOf("retry", "edit_details", "back")
    val guideErrorOrder: List<String> = listOf("retry", "add_guide", "skip")
    const val BADGES_FOCUSABLE: Boolean = false

    fun moveTileIndex(currentIndex: Int, delta: Int): Int =
        (currentIndex + delta).coerceIn(0, sourceTiles.lastIndex)
}

data class ValidationMessages(
    val playlistMissing: String,
    val playlistScheme: String,
    val epgScheme: String,
    val serverMissing: String,
    val serverInvalid: String,
    val credentialsMissing: String,
    val inclusionMissing: String,
    val epgMissing: String,
    val portalInvalid: String,
    val macInvalid: String
)

data class FieldError(val fieldKey: String, val message: String)

/** Shared pure-Kotlin validation used identically by TV forms and AddFromPhoneServer. */
object FirstRunValidation {
    private val MAC_RAW_REGEX = Regex("^[0-9a-fA-F]{12}$")
    private val MAC_DELIMITED_REGEX = Regex("^[0-9a-fA-F]{2}([:-][0-9a-fA-F]{2}){5}$")

    fun isHttpUrl(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

    /** Prepends http:// when omitted on a host/domain/IP:port address; leaves explicit schemes intact. */
    fun normalizeHttpUrl(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return ""
        if (t.contains("://")) return t
        return if (t.contains('.') || t.contains(':')) "http://$t" else t
    }

    /** Accepts 12 hex digits or colon/hyphen separated pairs and normalises to XX:XX:XX:XX:XX:XX. */
    fun normalizeMac(raw: String): String? {
        val t = raw.trim()
        if (MAC_DELIMITED_REGEX.matches(t)) return t.replace('-', ':').uppercase()
        val stripped = t.replace(":", "").replace("-", "").replace(" ", "")
        if (MAC_RAW_REGEX.matches(stripped)) {
            return stripped.uppercase().chunked(2).joinToString(":")
        }
        return null
    }

    fun isValidPortalUrl(raw: String): Boolean {
        val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return false
        return uri.scheme?.lowercase() in listOf("http", "https") &&
            !uri.host.isNullOrBlank() &&
            uri.rawUserInfo == null
    }

    fun validateM3u(url: String, epgUrl: String, m: ValidationMessages): FieldError? = when {
        url.isBlank() -> FieldError("url", m.playlistMissing)
        !isHttpUrl(url) -> FieldError("url", m.playlistScheme)
        epgUrl.isNotBlank() && !isHttpUrl(epgUrl) -> FieldError("epg", m.epgScheme)
        else -> null
    }

    fun validateXtream(
        server: String,
        user: String,
        pass: String,
        epgUrl: String,
        includeLive: Boolean,
        includeVod: Boolean,
        m: ValidationMessages
    ): FieldError? = when {
        server.isBlank() -> FieldError("server", m.serverMissing)
        !isHttpUrl(server) && !server.contains('.') && !server.contains(':') -> FieldError("server", m.serverInvalid)
        user.isBlank() && !server.contains("username=", ignoreCase = true) -> FieldError("user", m.credentialsMissing)
        pass.isBlank() && !server.contains("username=", ignoreCase = true) -> FieldError("pass", m.credentialsMissing)
        !includeLive && !includeVod -> FieldError("live", m.inclusionMissing)
        epgUrl.isNotBlank() && !isHttpUrl(epgUrl) -> FieldError("epg", m.epgScheme)
        else -> null
    }

    fun validateStalker(
        portal: String,
        mac: String,
        epgUrl: String,
        includeLive: Boolean,
        includeVod: Boolean,
        m: ValidationMessages
    ): FieldError? = when {
        !isValidPortalUrl(portal) -> FieldError("portal", m.portalInvalid)
        normalizeMac(mac) == null -> FieldError("mac", m.macInvalid)
        !includeLive && !includeVod -> FieldError("live", m.inclusionMissing)
        epgUrl.isNotBlank() && !isHttpUrl(epgUrl) -> FieldError("epg", m.epgScheme)
        else -> null
    }

    fun validateEpg(url: String, m: ValidationMessages): FieldError? = when {
        url.isBlank() -> FieldError("url", m.epgMissing)
        !isHttpUrl(url) -> FieldError("url", m.epgScheme)
        else -> null
    }
}
