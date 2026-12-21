package com.nuvio.tv.updater

import com.nuvio.tv.data.remote.dto.GitHubReleaseDto

internal object ReleaseSelector {
    private val prereleaseNamePattern = Regex(
        "(?:^|[\\s._-])(alpha|beta|rc|preview)(?:[\\s._-]|$)",
        RegexOption.IGNORE_CASE
    )

    fun eligibleReleases(
        releases: List<GitHubReleaseDto>,
        channel: UpdateChannel
    ): List<GitHubReleaseDto> {
        val candidates = releases
            .asSequence()
            .filterNot(GitHubReleaseDto::draft)
            .mapNotNull { release ->
                val version = releaseVersion(release) ?: return@mapNotNull null
                ReleaseCandidate(
                    release = release,
                    version = version,
                    prerelease = isPrerelease(release, version)
                )
            }
            .filter { candidate -> channel == UpdateChannel.BETA || !candidate.prerelease }
            .toList()
        val sorted = if (channel == UpdateChannel.BETA) {
            candidates.sortedWith { a, b -> compareForBeta(a.version, b.version) }
        } else {
            candidates.sortedByDescending(ReleaseCandidate::version)
        }
        return sorted.map(ReleaseCandidate::release)
    }

    /**
     * Test channel order: base version first, newest first; within one base version
     * the test track (prerelease) ahead of the final. Plain semver puts the final
     * ahead of its own test builds, so a stable install on the Test channel would be
     * offered itself and never see the test builds published after it.
     */
    private fun compareForBeta(a: SemanticVersion, b: SemanticVersion): Int {
        compareValues(b.major, a.major).takeIf { it != 0 }?.let { return it }
        compareValues(b.minor, a.minor).takeIf { it != 0 }?.let { return it }
        compareValues(b.patch, a.patch).takeIf { it != 0 }?.let { return it }
        val aPrerelease = a.prerelease.isNotEmpty()
        val bPrerelease = b.prerelease.isNotEmpty()
        if (aPrerelease != bPrerelease) return if (aPrerelease) -1 else 1
        if (!aPrerelease) return 0
        return b.compareTo(a)
    }

    private fun releaseVersion(release: GitHubReleaseDto): SemanticVersion? =
        VersionUtils.parse(release.tagName) ?: VersionUtils.parse(release.name)

    private fun isPrerelease(
        release: GitHubReleaseDto,
        version: SemanticVersion
    ): Boolean = release.prerelease ||
        version.prerelease.isNotEmpty() ||
        prereleaseNamePattern.containsMatchIn(release.name.orEmpty())

    private data class ReleaseCandidate(
        val release: GitHubReleaseDto,
        val version: SemanticVersion,
        val prerelease: Boolean
    )
}
