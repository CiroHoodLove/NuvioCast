package com.nuvio.tv.updater

internal data class SemanticVersion(
    val major: Long,
    val minor: Long,
    val patch: Long,
    val prerelease: List<String>
) : Comparable<SemanticVersion> {
    override fun compareTo(other: SemanticVersion): Int {
        compareValues(major, other.major).takeIf { it != 0 }?.let { return it }
        compareValues(minor, other.minor).takeIf { it != 0 }?.let { return it }
        compareValues(patch, other.patch).takeIf { it != 0 }?.let { return it }

        if (prerelease.isEmpty() && other.prerelease.isEmpty()) return 0
        if (prerelease.isEmpty()) return 1
        if (other.prerelease.isEmpty()) return -1

        val sharedSize = minOf(prerelease.size, other.prerelease.size)
        for (index in 0 until sharedSize) {
            comparePrereleaseIdentifier(
                prerelease[index],
                other.prerelease[index]
            ).takeIf { it != 0 }?.let { return it }
        }
        return compareValues(prerelease.size, other.prerelease.size)
    }

    private fun comparePrereleaseIdentifier(left: String, right: String): Int {
        val leftNumeric = left.all(Char::isDigit)
        val rightNumeric = right.all(Char::isDigit)

        if (leftNumeric && rightNumeric) {
            val normalizedLeft = left.trimStart('0').ifEmpty { "0" }
            val normalizedRight = right.trimStart('0').ifEmpty { "0" }
            compareValues(normalizedLeft.length, normalizedRight.length)
                .takeIf { it != 0 }
                ?.let { return it }
            return normalizedLeft.compareTo(normalizedRight)
        }
        if (leftNumeric) return -1
        if (rightNumeric) return 1
        return left.compareTo(right)
    }
}

internal object VersionUtils {
    private val versionPattern = Regex(
        "^(\\d+)\\.(\\d+)\\.(\\d+)" +
            "(?:-([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?" +
            "(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?$"
    )

    fun normalize(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.trim().removePrefix("v").removePrefix("V")
    }

    fun parse(raw: String?): SemanticVersion? {
        val match = versionPattern.matchEntire(normalize(raw)) ?: return null
        return SemanticVersion(
            major = match.groupValues[1].toLongOrNull() ?: return null,
            minor = match.groupValues[2].toLongOrNull() ?: return null,
            patch = match.groupValues[3].toLongOrNull() ?: return null,
            prerelease = match.groupValues[4]
                .takeIf(String::isNotEmpty)
                ?.split('.')
                .orEmpty()
        )
    }

    fun isPrerelease(raw: String?): Boolean = parse(raw)?.prerelease?.isNotEmpty() == true

    fun isRemoteNewer(remote: String?, local: String?): Boolean {
        val remoteVersion = parse(remote) ?: return false
        val localVersion = parse(local) ?: return false
        return remoteVersion > localVersion
    }

    fun isSameBase(left: String?, right: String?): Boolean {
        val a = parse(left) ?: return false
        val b = parse(right) ?: return false
        return a.major == b.major && a.minor == b.minor && a.patch == b.patch
    }

    private val versionCodePattern = Regex("""VersionCode:\s*(\d+)""")

    /** The release workflow writes the build's versionCode into the release notes. */
    fun parseVersionCode(notes: String?): Long? =
        notes?.let { versionCodePattern.find(it)?.groupValues?.get(1)?.toLongOrNull() }

    /**
     * Whether [remote] should be offered to a build running [local] on [channel].
     *
     * Test builds (1.2.0-beta.6.N) and stable builds (1.2.0) share a base version, so
     * plain semver ordering breaks both directions of the Test/Stable cycle: a stable
     * build is semver-newer than its own test builds, which hides newer test builds
     * from a stable install on the Test channel, and an older-base stable is never
     * semver-newer than a test build, which blocks reverting. Release versionCodes
     * always rise (100 + release run number), so when the release notes carry one it
     * decides installability: Android only installs upwards.
     */
    fun isOfferable(
        remote: String?,
        local: String?,
        channel: UpdateChannel,
        remoteVersionCode: Long? = null,
        localVersionCode: Int = 0
    ): Boolean {
        val remoteVersion = parse(remote) ?: return false
        val localVersion = parse(local) ?: return false
        if (normalize(remote) == normalize(local)) return false
        if (remoteVersionCode != null && localVersionCode > 0 && remoteVersionCode <= localVersionCode) {
            return false
        }
        return when (channel) {
            // Stable channel: a newer stable, or any stable offered to a test build
            // so switching back from Test reverts by updating.
            UpdateChannel.STABLE ->
                remoteVersion.prerelease.isEmpty() &&
                    (remoteVersion > localVersion || localVersion.prerelease.isNotEmpty())
            // Test channel: a newer build, or a same-base test build offered to a
            // stable install so switching to Test resumes test updates.
            UpdateChannel.BETA ->
                remoteVersion > localVersion ||
                    (remoteVersion.prerelease.isNotEmpty() &&
                        localVersion.prerelease.isEmpty() &&
                        isSameBase(remote, local))
        }
    }

    /**
     * Tag-only check for an already downloaded APK: could it still be installed over
     * [local]? The download already passed the versionCode gate when it was offered.
     */
    fun isInstallableTag(tag: String?, local: String?): Boolean {
        val remoteVersion = parse(tag) ?: return false
        val localVersion = parse(local) ?: return false
        if (normalize(tag) == normalize(local)) return false
        return remoteVersion > localVersion ||
            (localVersion.prerelease.isNotEmpty() && remoteVersion.prerelease.isEmpty()) ||
            (remoteVersion.prerelease.isNotEmpty() &&
                localVersion.prerelease.isEmpty() &&
                isSameBase(tag, local))
    }
}
