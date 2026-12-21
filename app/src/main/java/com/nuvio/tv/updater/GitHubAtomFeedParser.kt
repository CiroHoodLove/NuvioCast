package com.nuvio.tv.updater

import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

data class ParsedReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long? = null,
    /** GitHub's "sha256:<hex>" asset digest when the API path supplied it; null from Atom. */
    val digest: String? = null,
)

data class ParsedRelease(
    val tagName: String,
    val name: String,
    val body: String,
    val prerelease: Boolean,
    val draft: Boolean = false,
    val htmlUrl: String? = null,
    val updatedAt: String? = null,
    val assets: List<ParsedReleaseAsset> = emptyList(),
)

/**
 * Parses GitHub's non-API `releases.atom` feed, `/releases/tag/{tag}` HTML (for Pre-release
 * badge detection), and `/releases/expanded_assets/{tag}` HTML (for APK download URLs),
 * plus ABI-aware APK asset selection.
 */
object GitHubAtomFeedParser {

    private val prereleaseTitleRegex = Regex(
        "(?:^|[\\s._-])(alpha|beta|rc|preview)(?:[\\s._-]|$)",
        RegexOption.IGNORE_CASE,
    )

    private val downloadHrefRegex = Regex(
        """href\s*=\s*["']([^"']*?/releases/download/[^"']+)["']""",
        RegexOption.IGNORE_CASE,
    )

    private val tagPathRegex = Regex("""/releases/tag/([^/?#]+)""")

    private val htmlPreReleaseBadgeRegex = Regex(
        """(?:Label--warning[^>]*>\s*Pre-release\s*<|>\s*Pre-release\s*</span>)""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    fun parseAtom(atomXml: String): List<ParsedRelease> {
        if (atomXml.isBlank()) return emptyList()
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(atomXml)))
        val entryNodes = doc.getElementsByTagName("entry")
        val out = ArrayList<ParsedRelease>(entryNodes.length)

        for (i in 0 until entryNodes.length) {
            val entry = entryNodes.item(i) as? Element ?: continue
            val idText = childText(entry, "id").orEmpty()
            val title = childText(entry, "title").orEmpty().trim()
            val updated = childText(entry, "updated")?.trim()
            val content = childText(entry, "content").orEmpty()

            var altUrl: String? = null
            val embeddedAssets = LinkedHashMap<String, ParsedReleaseAsset>()
            val links = entry.getElementsByTagName("link")
            for (j in 0 until links.length) {
                val link = links.item(j) as? Element ?: continue
                val rel = link.getAttribute("rel").ifBlank { "alternate" }
                val href = link.getAttribute("href").trim()
                if (href.isEmpty()) continue
                if (rel == "alternate" && altUrl == null) {
                    altUrl = href
                }
                if (href.contains("/releases/download/", ignoreCase = true) || rel == "enclosure") {
                    val fileName = href.substringAfterLast('/').substringBefore('?')
                    val size = link.getAttribute("length").toLongOrNull()
                    if (fileName.isNotEmpty()) {
                        embeddedAssets[href] = ParsedReleaseAsset(fileName, normalizeGitHubUrl(href), size)
                    }
                }
            }

            // Also inspect <content> HTML for direct /releases/download/ links if provided.
            for (m in downloadHrefRegex.findAll(content)) {
                val rawHref = m.groupValues[1]
                val full = normalizeGitHubUrl(rawHref)
                val fileName = full.substringAfterLast('/').substringBefore('?')
                if (fileName.isNotEmpty()) {
                    embeddedAssets.putIfAbsent(full, ParsedReleaseAsset(fileName, full))
                }
            }

            val tag = extractTag(altUrl, idText) ?: title.takeIf { it.isNotBlank() } ?: continue
            val semver = VersionUtils.parse(tag) ?: VersionUtils.parse(title)
            val isPre = (semver != null && semver.prerelease.isNotEmpty()) ||
                prereleaseTitleRegex.containsMatchIn(title) ||
                prereleaseTitleRegex.containsMatchIn(tag)

            out.add(
                ParsedRelease(
                    tagName = tag,
                    name = title.ifBlank { tag },
                    body = stripHtmlTags(content),
                    prerelease = isPre,
                    draft = false,
                    htmlUrl = altUrl,
                    updatedAt = updated,
                    assets = embeddedAssets.values.toList(),
                )
            )
        }
        return out
    }

    fun isTagHtmlPrerelease(tagPageHtml: String): Boolean =
        htmlPreReleaseBadgeRegex.containsMatchIn(tagPageHtml)

    fun parseExpandedAssetsHtml(html: String, tag: String? = null): List<ParsedReleaseAsset> {
        if (html.isBlank()) return emptyList()
        val seen = LinkedHashMap<String, ParsedReleaseAsset>()
        for (m in downloadHrefRegex.findAll(html)) {
            val url = normalizeGitHubUrl(m.groupValues[1])
            if (tag != null && !url.contains("/releases/download/$tag/", ignoreCase = true)) continue
            val fileName = url.substringAfterLast('/').substringBefore('?')
            if (fileName.isNotEmpty()) {
                seen.putIfAbsent(url, ParsedReleaseAsset(fileName, url))
            }
        }
        return seen.values.toList()
    }

    private fun extractTag(altUrl: String?, idText: String): String? {
        if (!altUrl.isNullOrBlank()) {
            tagPathRegex.find(altUrl)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        if (idText.isNotBlank()) {
            val candidate = idText.substringAfterLast('/').trim()
            if (candidate.isNotBlank()) return candidate
        }
        return null
    }

    private fun normalizeGitHubUrl(href: String): String =
        if (href.startsWith("http://", ignoreCase = true) || href.startsWith("https://", ignoreCase = true)) {
            href
        } else {
            "https://github.com/" + href.trimStart('/')
        }

    private fun childText(parent: Element, tagName: String): String? {
        val list = parent.getElementsByTagName(tagName)
        return if (list.length > 0) list.item(0)?.textContent else null
    }

    private fun stripHtmlTags(html: String): String =
        html.replace(Regex("<[^>]+>"), " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace(Regex("\\s+"), " ")
            .trim()
}

object AbiAssetPicker {

    private val knownAbiTokens = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")

    fun pickBestApk(
        assets: List<ParsedReleaseAsset>,
        supportedAbis: List<String>,
    ): ParsedReleaseAsset? {
        val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        if (apks.isEmpty()) return null
        for (abi in supportedAbis) {
            val exact = apks.firstOrNull { it.name.contains(abi, ignoreCase = true) }
            if (exact != null) return exact
        }
        val universal = apks.firstOrNull { asset ->
            asset.name.contains("universal", ignoreCase = true) ||
                knownAbiTokens.none { token -> asset.name.contains(token, ignoreCase = true) }
        }
        return universal ?: apks.firstOrNull()
    }
}