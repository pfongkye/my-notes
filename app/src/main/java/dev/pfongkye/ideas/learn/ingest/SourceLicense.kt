package dev.pfongkye.ideas.learn.ingest

import java.net.URI
import java.util.Locale

/**
 * The licences Learn knows (docs/learn.md section 12). Anything else is [UNKNOWN], which keeps the cards private to the
 * profile and blocks export (R40.2).
 */
enum class LicenseId(val id: String, val label: String, val url: String?, val shareAlike: Boolean, val nonCommercial: Boolean) {
    CC_BY_SA_4_0("CC-BY-SA-4.0", "CC BY-SA 4.0", "https://creativecommons.org/licenses/by-sa/4.0/", shareAlike = true, nonCommercial = false),
    CC_BY_SA_2_5("CC-BY-SA-2.5", "CC BY-SA 2.5", "https://creativecommons.org/licenses/by-sa/2.5/", shareAlike = true, nonCommercial = false),
    CC_BY_NC_SA_4_0(
        "CC-BY-NC-SA-4.0", "CC BY-NC-SA 4.0", "https://creativecommons.org/licenses/by-nc-sa/4.0/",
        shareAlike = true, nonCommercial = true,
    ),
    UNKNOWN("unknown", "Unknown", null, shareAlike = false, nonCommercial = false),
    ;

    companion object {
        fun fromId(id: String?): LicenseId = entries.firstOrNull { it.id == id } ?: UNKNOWN
    }
}

/**
 * The licence columns of a `source` row (R40.1). [url] is the page the text came from, [retrievedOn] is an ISO date.
 * Both flags are stored, not recomputed, so the row stays true if the rules change later.
 */
data class SourceLicense(
    val licenseId: String,
    val attribution: String,
    val url: String?,
    val retrievedOn: String,
    val changedNote: String,
    val shareAlike: Boolean,
    val nonCommercial: Boolean,
) {
    val id: LicenseId get() = LicenseId.fromId(licenseId)
    val isUnknown: Boolean get() = id == LicenseId.UNKNOWN

    companion object {
        /** A source whose licence nobody confirmed. Private to the profile. */
        fun unknown(title: String, url: String?, retrievedOn: String, changedNote: String = DEFAULT_CHANGED_NOTE): SourceLicense =
            build(LicenseId.UNKNOWN, title, url, retrievedOn, changedNote, author = null)

        /** The licence row for [license] chosen by the user or accepted from a proposal. */
        fun build(
            license: LicenseId,
            title: String,
            url: String?,
            retrievedOn: String,
            changedNote: String = DEFAULT_CHANGED_NOTE,
            author: String? = null,
        ): SourceLicense {
            val flags = LicenseRules.flags(license, url)
            return SourceLicense(
                licenseId = license.id,
                attribution = AttributionBuilder.build(license, title, url, retrievedOn, changedNote, author),
                url = url,
                retrievedOn = retrievedOn,
                changedNote = changedNote,
                shareAlike = flags.first,
                nonCommercial = flags.second,
            )
        }
    }
}

const val DEFAULT_CHANGED_NOTE = "Rewritten as flashcards and short questions."

/** Hosts that carry a known licence and the rules that follow from them. */
object LicenseRules {
    fun host(url: String?): String? = try {
        url?.let { URI(it).host?.lowercase(Locale.ROOT) }
    } catch (_: Exception) {
        null
    }

    private fun hostIs(url: String?, domain: String): Boolean = host(url)?.let { it == domain || it.endsWith(".$domain") } == true

    fun isMdn(url: String?) = hostIs(url, "developer.mozilla.org")

    fun isOcw(url: String?) = hostIs(url, "ocw.mit.edu")

    fun isOpenStax(url: String?) = hostIs(url, "openstax.org")

    fun isWikipedia(url: String?) = hostIs(url, "wikipedia.org")

    /**
     * (shareAlike, nonCommercial) of a source. They come from the licence. OCW material is always both (its terms say
     * so, R40.5). OpenStax material without a confirmed licence is treated as both, as the spec says, and a confirmed
     * licence of the book sets its own flags.
     */
    fun flags(license: LicenseId, url: String?): Pair<Boolean, Boolean> = when {
        isOcw(url) -> true to true
        isOpenStax(url) && license == LicenseId.UNKNOWN -> true to true
        else -> license.shareAlike to license.nonCommercial
    }

    /** MDN code samples have mixed licences and cannot be told apart, so they are never copied into cards (R40.4). */
    fun forbidsCodeSamples(url: String?) = isMdn(url)

    /** The credited author of a host whose attribution format names one. */
    fun defaultAuthor(url: String?): String? = when {
        isMdn(url) -> "Mozilla Contributors"
        isOcw(url) -> "MIT OpenCourseWare"
        isOpenStax(url) -> "OpenStax"
        isWikipedia(url) -> "Wikipedia contributors"
        else -> null
    }
}

/** The attribution line stored with a source and shown on every card from it (R40.3). */
object AttributionBuilder {
    fun build(license: LicenseId, title: String, url: String?, retrievedOn: String, changedNote: String, author: String?): String {
        val name = title.trim().ifBlank { "Untitled" }
        val link = url?.let { " $it" }.orEmpty()
        val changes = changedNote.trim().ifBlank { DEFAULT_CHANGED_NOTE }
        return when (license) {
            // MDN format: "Title" by Mozilla Contributors, licensed under CC-BY-SA 2.5, with the link and the changes.
            LicenseId.CC_BY_SA_2_5 -> buildString {
                append('"').append(name).append('"')
                author?.let { append(" by ").append(it) }
                append(", licensed under CC-BY-SA 2.5.")
                append(link)
                append(" (see ").append(license.url).append(").")
                append(" Changes: ").append(changes)
            }
            // Wikipedia style: link, licence notice with the licence link, indication of changes.
            LicenseId.CC_BY_SA_4_0 -> buildString {
                append('"').append(name).append('"')
                author?.let { append(" by ").append(it) }
                append(".").append(link)
                append(" Retrieved ").append(retrievedOn).append(".")
                append(" Licensed under ").append(license.label).append(" (").append(license.url).append(").")
                append(" Changes: ").append(changes)
            }
            LicenseId.CC_BY_NC_SA_4_0 -> buildString {
                append('"').append(name).append('"')
                author?.let { append(" by ").append(it) }
                append(".").append(link)
                append(" Retrieved ").append(retrievedOn).append(".")
                append(" Licensed under ").append(license.label).append(" (").append(license.url).append(").")
                append(" Non-commercial use only. Share alike.")
                append(" Changes: ").append(changes)
            }
            LicenseId.UNKNOWN -> buildString {
                append('"').append(name).append('"').append(".").append(link)
                append(" Retrieved ").append(retrievedOn).append(".")
                append(" Licence unknown: private to this profile and not exported.")
            }
        }
    }
}

/** What the detector found and why. It is only a proposal: the user confirms or sets the licence. */
data class LicenseProposal(
    val license: LicenseId,
    /** The licence link or the host the proposal is based on, for the confirmation line. */
    val basis: String,
    val fromPage: Boolean,
    val author: String?,
) {
    /** A proposal never applies itself. */
    val needsConfirmation: Boolean get() = true
}

/** What a fetched page says about its own licence. */
data class PageMetadata(
    val title: String? = null,
    val language: String? = null,
    /** Every creativecommons.org licence link the page carries: `rel="license"` links and `meta` tags first. */
    val licenseUrls: List<String> = emptyList(),
)

/**
 * Proposes a licence from what the page declares, and only then from the host. Never assumes: the result is a
 * [LicenseProposal] that the user must confirm, and [LicenseId.UNKNOWN] when nothing matches.
 */
object LicenseDetector {
    private val ccUrl = Regex("creativecommons\\.org/licenses/([a-z-]+)/(\\d\\.\\d)", RegexOption.IGNORE_CASE)

    fun detect(url: String?, metadata: PageMetadata? = null): LicenseProposal {
        val author = LicenseRules.defaultAuthor(url)
        for (link in metadata?.licenseUrls.orEmpty()) {
            val match = ccUrl.find(link) ?: continue
            val id = fromCreativeCommons(match.groupValues[1].lowercase(Locale.ROOT), match.groupValues[2])
            if (id != LicenseId.UNKNOWN) return LicenseProposal(id, link, fromPage = true, author = author)
        }
        val byHost = when {
            LicenseRules.isWikipedia(url) -> LicenseId.CC_BY_SA_4_0
            LicenseRules.isMdn(url) -> LicenseId.CC_BY_SA_2_5
            LicenseRules.isOcw(url) || LicenseRules.isOpenStax(url) -> LicenseId.CC_BY_NC_SA_4_0
            else -> LicenseId.UNKNOWN
        }
        return LicenseProposal(byHost, LicenseRules.host(url).orEmpty(), fromPage = false, author = author)
    }

    /** Only the versions listed in the spec map to an id. A page under another version stays unknown. */
    fun fromCreativeCommons(kind: String, version: String): LicenseId = when {
        kind == "by-sa" && version == "4.0" -> LicenseId.CC_BY_SA_4_0
        kind == "by-sa" && version == "2.5" -> LicenseId.CC_BY_SA_2_5
        kind == "by-nc-sa" && version == "4.0" -> LicenseId.CC_BY_NC_SA_4_0
        else -> LicenseId.UNKNOWN
    }
}

/** What an export of cards may contain (R40.2, R40.6). */
sealed interface ExportCheck {
    /** Export is refused: these sources have an unknown licence. */
    data class Blocked(val sourceIds: List<String>) : ExportCheck

    /**
     * Export is allowed. [deckLicense] is the licence the deck must carry (the strictest of the sources, or null when
     * there is no share-alike source), [attributions] the list of attribution lines to ship with it.
     */
    data class Allowed(val deckLicense: LicenseId?, val attributions: List<String>) : ExportCheck
}

object ExportPolicy {
    fun canExport(source: Source): Boolean = !source.license.isUnknown

    fun check(sources: Collection<Source>): ExportCheck {
        val unknown = sources.filter { !canExport(it) }
        if (unknown.isNotEmpty()) return ExportCheck.Blocked(unknown.map { it.id })
        val deck = when {
            sources.any { it.license.nonCommercial } -> LicenseId.CC_BY_NC_SA_4_0
            sources.any { it.license.shareAlike } -> LicenseId.CC_BY_SA_4_0
            else -> null
        }
        return ExportCheck.Allowed(deck, sources.map { it.license.attribution }.distinct())
    }
}
