package dev.pfongkye.ideas.learn.ingest

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.Charset
import java.util.Locale
import java.util.concurrent.TimeUnit

/** The limits of a URL import. */
object UrlLimits {
    const val MAX_PAGE_BYTES = 2L * 1024 * 1024
    const val MAX_ROBOTS_BYTES = 512L * 1024
    const val MAX_REDIRECTS = 5
    const val TIMEOUT_SECONDS = 15L
    const val USER_AGENT = "MyNotesLearn/1.0 (personal study app; reads one page when the user asks)"

    /** The product token robots.txt groups are matched against. */
    const val ROBOTS_TOKEN = "mynoteslearn"
}

/** One HTTP answer. A 3xx is returned as it is: [UrlFetcher] decides whether to follow it. */
class FetchResponse(
    val code: Int,
    val contentType: String?,
    val location: String?,
    val body: ByteArray,
    /** True when the body was longer than the limit asked for, so [body] is cut. */
    val truncated: Boolean,
)

/** The HTTP layer. Tests use a fake or a mock web server behind [OkHttpFetcher]. It never follows redirects. */
interface HttpFetcher {
    @Throws(IOException::class)
    suspend fun get(url: String, maxBytes: Long): FetchResponse
}

class OkHttpFetcher(client: OkHttpClient = OkHttpClient()) : HttpFetcher {
    private val client = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(UrlLimits.TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    override suspend fun get(url: String, maxBytes: Long): FetchResponse = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("User-Agent", UrlLimits.USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9").build()
        client.newCall(request).execute().use { response ->
            val out = ByteArrayOutputStream()
            var truncated = false
            response.body.byteStream().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (out.size() + n > maxBytes) {
                        out.write(buffer, 0, (maxBytes - out.size()).toInt())
                        truncated = true
                        break
                    }
                    out.write(buffer, 0, n)
                }
            }
            FetchResponse(response.code, response.header("Content-Type"), response.header("Location"), out.toByteArray(), truncated)
        }
    }
}

/** Why a URL was not imported. */
enum class UrlFailure {
    INVALID_URL,
    DISALLOWED_BY_ROBOTS,
    REDIRECT_REFUSED,
    TOO_MANY_REDIRECTS,
    HTTP_ERROR,
    UNSUPPORTED_TYPE,
    TOO_LARGE,
    NETWORK,
    EMPTY,
}

sealed interface UrlResult {
    data class Page(val finalUrl: String, val page: ExtractedPage) : UrlResult

    data class Failed(val reason: UrlFailure, val detail: String? = null) : UrlResult
}

/**
 * robots.txt as RFC 9309 reads it: the group of our token, else the `*` group, the longest matching rule wins, and
 * Allow wins a tie. `*` and a final `$` work in paths.
 */
class RobotsTxt private constructor(private val rules: List<Rule>) {
    private class Rule(val allow: Boolean, val pattern: String)

    fun allows(path: String): Boolean {
        var best: Rule? = null
        var bestLength = -1
        for (rule in rules) {
            if (!matches(rule.pattern, path)) continue
            val length = rule.pattern.length
            if (length > bestLength || (length == bestLength && rule.allow && best?.allow == false)) {
                best = rule
                bestLength = length
            }
        }
        return best?.allow ?: true
    }

    private fun matches(pattern: String, path: String): Boolean {
        val anchored = pattern.endsWith("$")
        val body = if (anchored) pattern.dropLast(1) else pattern
        val regex = body.split("*").joinToString(".*") { Regex.escape(it) }
        return Regex(if (anchored) "^$regex$" else "^$regex").containsMatchIn(path)
    }

    companion object {
        val ALLOW_ALL = RobotsTxt(emptyList())
        val DISALLOW_ALL = RobotsTxt(listOf(Rule(false, "/")))

        fun parse(text: String, token: String = UrlLimits.ROBOTS_TOKEN): RobotsTxt {
            class Group(val agents: MutableList<String> = mutableListOf(), val rules: MutableList<Rule> = mutableListOf())
            val groups = mutableListOf<Group>()
            var current: Group? = null
            var collecting = false
            for (raw in text.lines()) {
                val line = raw.substringBefore('#').trim()
                val colon = line.indexOf(':')
                if (colon < 0) continue
                val field = line.substring(0, colon).trim().lowercase(Locale.ROOT)
                val value = line.substring(colon + 1).trim()
                when (field) {
                    "user-agent" -> {
                        if (!collecting || current == null) {
                            current = Group().also { groups += it }
                        }
                        current.agents += value.lowercase(Locale.ROOT)
                        collecting = true
                    }
                    "allow", "disallow" -> {
                        collecting = false
                        // An empty Disallow allows everything and adds no rule.
                        if (value.isNotEmpty()) current?.rules?.add(Rule(field == "allow", value))
                    }
                    else -> collecting = false
                }
            }
            val ours = groups.filter { g -> g.agents.any { it != "*" && token.contains(it) || it == token } }
            val chosen = ours.ifEmpty { groups.filter { "*" in it.agents } }
            return RobotsTxt(chosen.flatMap { it.rules })
        }
    }
}

/**
 * Fetches a page for Learn (R38.3): robots.txt first, manual redirects, a size limit, a content type check and the main
 * text. A redirect to another origin is followed only when the target is https (same origin means same scheme, host and
 * port, so an https page never falls back to http).
 */
class UrlFetcher(private val http: HttpFetcher) {
    /** The answer for robots.txt per origin, kept for this importer only. */
    private val robots = HashMap<String, RobotsTxt>()

    suspend fun fetch(input: String): UrlResult {
        var url = input.trim().toHttpUrlOrNull()
        if (url == null || (url.scheme != "http" && url.scheme != "https")) return UrlResult.Failed(UrlFailure.INVALID_URL)
        var hops = 0
        while (true) {
            if (!robotsFor(url!!).allows(pathWithQuery(url))) return UrlResult.Failed(UrlFailure.DISALLOWED_BY_ROBOTS, url.host)
            val response = try {
                http.get(url.toString(), UrlLimits.MAX_PAGE_BYTES)
            } catch (e: IOException) {
                return UrlResult.Failed(UrlFailure.NETWORK, e.javaClass.simpleName)
            }
            if (response.code in 300..399 && response.location != null) {
                if (++hops > UrlLimits.MAX_REDIRECTS) return UrlResult.Failed(UrlFailure.TOO_MANY_REDIRECTS)
                val next = url.resolve(response.location) ?: return UrlResult.Failed(UrlFailure.INVALID_URL)
                if (!redirectAllowed(url, next)) return UrlResult.Failed(UrlFailure.REDIRECT_REFUSED, next.host)
                url = next
                continue
            }
            if (response.code !in 200..299) return UrlResult.Failed(UrlFailure.HTTP_ERROR, response.code.toString())
            return read(url, response)
        }
    }

    private fun read(url: HttpUrl, response: FetchResponse): UrlResult {
        val mime = response.contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
        if (mime !in ALLOWED_TYPES) return UrlResult.Failed(UrlFailure.UNSUPPORTED_TYPE, mime)
        if (response.truncated) return UrlResult.Failed(UrlFailure.TOO_LARGE)
        val charset = charsetOf(response)
        val body = String(response.body, charset)
        val page = if (mime == "text/plain") {
            ExtractedPage(null, null, TextCleaner.clean(body), PageMetadata())
        } else {
            HtmlExtractor.extract(body, dropCodeBlocks = LicenseRules.forbidsCodeSamples(url.toString()))
        }
        if (page.text.isBlank()) return UrlResult.Failed(UrlFailure.EMPTY)
        val language = page.language ?: LanguageGuess.guess(page.text)
        return UrlResult.Page(url.toString(), page.copy(language = language, title = page.title ?: url.host))
    }

    private fun charsetOf(response: FetchResponse): Charset {
        val declared = Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE).find(response.contentType.orEmpty())?.groupValues?.get(1)
            ?: Regex("<meta[^>]+charset=[\"']?([\\w-]+)", RegexOption.IGNORE_CASE)
                .find(String(response.body, 0, minOf(response.body.size, 2048), Charsets.ISO_8859_1))?.groupValues?.get(1)
        return try {
            declared?.let { Charset.forName(it) } ?: Charsets.UTF_8
        } catch (_: Exception) {
            Charsets.UTF_8
        }
    }

    private suspend fun robotsFor(url: HttpUrl): RobotsTxt {
        val origin = originOf(url)
        robots[origin]?.let { return it }
        val robotsUrl = url.newBuilder().encodedPath("/robots.txt").query(null).fragment(null).build()
        val rules = try {
            var current = robotsUrl
            var result: RobotsTxt? = null
            var hops = 0
            while (result == null) {
                val response = http.get(current.toString(), UrlLimits.MAX_ROBOTS_BYTES)
                result = when {
                    // Redirects of robots.txt stay on the same origin. Anything else is not read, so the page is not fetched.
                    response.code in 300..399 -> {
                        val next = response.location?.let { current.resolve(it) }
                        if (next == null || originOf(next) != origin || ++hops > 3) RobotsTxt.DISALLOW_ALL else {
                            current = next
                            null
                        }
                    }
                    response.code in 200..299 -> RobotsTxt.parse(String(response.body, Charsets.UTF_8))
                    // No robots.txt: everything is allowed. A server error or no answer: nothing is (RFC 9309).
                    response.code in 400..499 -> RobotsTxt.ALLOW_ALL
                    else -> RobotsTxt.DISALLOW_ALL
                }
            }
            result
        } catch (_: IOException) {
            RobotsTxt.DISALLOW_ALL
        }
        robots[origin] = rules
        return rules
    }

    companion object {
        val ALLOWED_TYPES = setOf("text/html", "application/xhtml+xml", "text/plain")

        fun originOf(url: HttpUrl) = "${url.scheme}://${url.host}:${url.port}"

        fun pathWithQuery(url: HttpUrl): String = url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")

        /** Same origin always. Another origin only over https. */
        fun redirectAllowed(from: HttpUrl, to: HttpUrl): Boolean {
            if (to.scheme != "http" && to.scheme != "https") return false
            return originOf(from) == originOf(to) || to.scheme == "https"
        }
    }
}
