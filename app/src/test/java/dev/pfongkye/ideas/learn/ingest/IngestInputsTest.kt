package dev.pfongkye.ideas.learn.ingest

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PassageSplitterTest {
    @Test
    fun splitsAtMarkdownHeadingsWithPathsAndStableIds() {
        val passages = PassageSplitter.split(ARTICLE)
        assertEquals(listOf("p1", "p2", "p3"), passages.map { it.id })
        assertEquals(listOf("Photosynthesis", "Inputs"), passages[1].headingPath.let { listOf(it[0], it[1]) })
        assertEquals(2, passages[1].level)
        assertEquals(passages, PassageSplitter.split(ARTICLE))
        assertNotEquals(passages[1].hash, passages[2].hash)
    }

    @Test
    fun plainTextHeadingsNeedALineOfTheirOwn() {
        val text = "INTRODUCTION\n\nCells are the unit of life and they divide.\n\n1.2 Cell division\n\nMitosis makes two cells. It is not a heading: Mitosis 2. Yes"
        val passages = PassageSplitter.split(text)
        assertEquals(listOf("INTRODUCTION", "1.2 Cell division"), passages.map { it.heading })
    }

    @Test
    fun aLongSectionIsCutAtParagraphs() {
        val paragraph = "Word ".repeat(150).trim() + "."
        val passages = PassageSplitter.split("# Long\n\n" + List(6) { paragraph }.joinToString("\n\n"))
        assertTrue(passages.size > 1)
        assertTrue(passages.all { it.text.length <= PassageSplitter.MAX_PASSAGE_CHARS + 10 })
        assertTrue(passages.all { it.heading == "Long" })
    }

    @Test
    fun theOutlineListsEachHeadingOnce() {
        val passages = PassageSplitter.split("# A\n\n" + "x ".repeat(900) + "\n\n" + ("y ".repeat(500) + "\n\n").repeat(2) + "# B\n\ntext")
        assertEquals(listOf("A", "B"), PassageSplitter.outline(passages).map { it.title })
    }

    @Test
    fun cleaningJoinsHyphenatedWordsAndDropsPageNumbers() {
        assertEquals("The chloro" + "phyll absorbs light.\n\nNext", TextCleaner.clean("The chloro-\nphyll absorbs light.\n\n12\n\nNext"))
    }
}

class HtmlExtractorTest {
    private val page = """<!DOCTYPE html><html lang="fr-FR"><head><title>Titre &amp; suite</title>
        <link rel="license" href="https://creativecommons.org/licenses/by-sa/4.0/"><script>var x = "<p>no</p>";</script></head>
        <body><nav><a>Menu</a></nav><div class="cookie-banner">Accept cookies</div>
        <main><h1>La cellule</h1><p>La cellule est l&#39;unité du vivant.</p><h2>Le noyau</h2><ul><li>Il contient l'ADN</li></ul>
        <pre>let secret = 1;</pre><footer>Footer text</footer></main></body></html>"""

    @Test
    fun keepsMainTextAndHeadingsAndDropsBoilerplate() {
        val out = HtmlExtractor.extract(page)
        assertEquals("Titre & suite", out.title)
        assertEquals("fr", out.language)
        assertTrue(out.text.contains("# La cellule"))
        assertTrue(out.text.contains("## Le noyau"))
        assertTrue(out.text.contains("La cellule est l'unité du vivant."))
        assertTrue(out.text.contains("- Il contient l'ADN"))
        assertFalse(out.text.contains("Menu") || out.text.contains("cookies") || out.text.contains("Footer") || out.text.contains("var x"))
    }

    @Test
    fun codeBlocksAreDroppedOnRequest() {
        assertTrue(HtmlExtractor.extract(page).text.contains("let secret"))
        assertFalse(HtmlExtractor.extract(page, dropCodeBlocks = true).text.contains("let secret"))
    }

    @Test
    fun readsTheLicenceLinkTheTagDeclares() {
        assertEquals(listOf("https://creativecommons.org/licenses/by-sa/4.0/"), HtmlExtractor.metadata(page).licenseUrls)
    }
}

class RobotsTxtTest {
    @Test
    fun ourGroupBeatsTheStarGroupAndTheLongestRuleWins() {
        val robots = RobotsTxt.parse(
            "User-agent: *\nDisallow: /\n\nUser-agent: MyNotesLearn\nDisallow: /private/\nAllow: /private/open\nDisallow: /*.pdf$\n",
        )
        assertTrue(robots.allows("/docs/a"))
        assertFalse(robots.allows("/private/x"))
        assertTrue(robots.allows("/private/open/page"))
        assertFalse(robots.allows("/files/a.pdf"))
        assertTrue(robots.allows("/files/a.pdf?x=1"))
    }

    @Test
    fun theStarGroupAppliesWhenNoGroupNamesUs() {
        val robots = RobotsTxt.parse("User-agent: Googlebot\nDisallow:\n\nUser-agent: *\nDisallow: /admin\n")
        assertFalse(robots.allows("/admin/x"))
        assertTrue(robots.allows("/a"))
    }

    @Test
    fun anEmptyDisallowAllowsEverything() {
        assertTrue(RobotsTxt.parse("User-agent: *\nDisallow:\n").allows("/x"))
    }
}

class UrlFetcherTest {
    private val http = FakeHttp()
    private val fetcher = UrlFetcher(http)
    private val body = "<html><body><main><h1>T</h1><p>" + "A sentence of text. ".repeat(5) + "</p></main></body></html>"

    private fun fetch(url: String) = runBlocking { fetcher.fetch(url) }

    private fun failure(r: UrlResult) = (r as UrlResult.Failed).reason

    @Test
    fun aPageIsFetchedAndItsTextExtracted() {
        http.html("https://example.org/a", body)
        val page = fetch("https://example.org/a") as UrlResult.Page
        assertTrue(page.page.text.contains("# T"))
        assertEquals("https://example.org/robots.txt", http.requested.first())
    }

    @Test
    fun robotsDisallowStopsTheFetch() {
        http.route("https://example.org/robots.txt", FakeHttp.response(200, "text/plain", "User-agent: *\nDisallow: /secret"))
        http.html("https://example.org/secret/a", body)
        http.html("https://example.org/open", body)
        assertEquals(UrlFailure.DISALLOWED_BY_ROBOTS, failure(fetch("https://example.org/secret/a")))
        assertFalse(http.requested.contains("https://example.org/secret/a"))
        assertTrue(fetch("https://example.org/open") is UrlResult.Page)
    }

    @Test
    fun aServerErrorOnRobotsMeansNoFetch() {
        http.route("https://example.org/robots.txt", FakeHttp.response(503, null, ""))
        assertEquals(UrlFailure.DISALLOWED_BY_ROBOTS, failure(fetch("https://example.org/a")))
    }

    @Test
    fun aRedirectWithinTheOriginIsFollowed() {
        http.route("https://example.org/a", FakeHttp.response(301, null, "", location = "/b"))
        http.html("https://example.org/b", body)
        assertEquals("https://example.org/b", (fetch("https://example.org/a") as UrlResult.Page).finalUrl)
    }

    @Test
    fun aRedirectToAnotherOriginNeedsHttps() {
        http.route("https://example.org/a", FakeHttp.response(302, null, "", location = "http://other.org/b"))
        assertEquals(UrlFailure.REDIRECT_REFUSED, failure(fetch("https://example.org/a")))
        http.route("https://example.org/c", FakeHttp.response(302, null, "", location = "https://other.org/b"))
        http.html("https://other.org/b", body)
        assertTrue(fetch("https://example.org/c") is UrlResult.Page)
        // https to http on the same host is another origin too.
        http.route("https://example.org/d", FakeHttp.response(302, null, "", location = "http://example.org/b"))
        assertEquals(UrlFailure.REDIRECT_REFUSED, failure(fetch("https://example.org/d")))
    }

    @Test
    fun theRobotsFileOfTheRedirectTargetIsChecked() {
        http.route("https://example.org/a", FakeHttp.response(302, null, "", location = "https://other.org/b"))
        http.route("https://other.org/robots.txt", FakeHttp.response(200, "text/plain", "User-agent: *\nDisallow: /"))
        assertEquals(UrlFailure.DISALLOWED_BY_ROBOTS, failure(fetch("https://example.org/a")))
    }

    @Test
    fun redirectLoopsStop() {
        http.route("https://example.org/a", FakeHttp.response(302, null, "", location = "/a"))
        assertEquals(UrlFailure.TOO_MANY_REDIRECTS, failure(fetch("https://example.org/a")))
    }

    @Test
    fun contentTypeAndSizeAreChecked() {
        http.route("https://example.org/pdf", FakeHttp.response(200, "application/pdf", "%PDF"))
        assertEquals(UrlFailure.UNSUPPORTED_TYPE, failure(fetch("https://example.org/pdf")))
        http.route("https://example.org/big", FakeHttp.response(200, "text/html", "x", truncated = true))
        assertEquals(UrlFailure.TOO_LARGE, failure(fetch("https://example.org/big")))
        http.route("https://example.org/missing", FakeHttp.response(404, "text/html", "no"))
        assertEquals(UrlFailure.HTTP_ERROR, failure(fetch("https://example.org/missing")))
        assertEquals(UrlFailure.INVALID_URL, failure(fetch("ftp://example.org/x")))
        assertEquals(UrlFailure.INVALID_URL, failure(fetch("not a url")))
        assertEquals(UrlFailure.NETWORK, failure(fetch("https://example.org/unreachable")))
    }

    @Test
    fun theLanguageIsGuessedFromTheText() {
        val fr = "<html><body><main><h1>Titre</h1><p>" + "La cellule est une unité de base et elle est dans le corps pour la vie. ".repeat(3) + "</p></main></body></html>"
        http.html("https://example.org/fr", fr)
        assertEquals("fr", ((fetch("https://example.org/fr")) as UrlResult.Page).page.language)
    }

    @Test
    fun redirectPolicyIsAPureRule() {
        assertTrue(UrlFetcher.redirectAllowed("http://a.org/x".toHttpUrl(), "http://a.org/y".toHttpUrl()))
        assertTrue(UrlFetcher.redirectAllowed("http://a.org/x".toHttpUrl(), "https://b.org/y".toHttpUrl()))
        assertFalse(UrlFetcher.redirectAllowed("http://a.org/x".toHttpUrl(), "http://b.org/y".toHttpUrl()))
    }
}

/** The real OkHttp layer against a local server. The sandbox cannot reach the web. */
class OkHttpFetcherTest {
    @Test
    fun readsRobotsRedirectsAndLimitsOverHttp() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse.Builder().code(404).build())
            server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "/b").build())
            val html = "<html><body><main><h1>T</h1><p>Hello there, this is the page.</p></main></body></html>"
            server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "text/html").body(html).build())
            server.start()
            val result = UrlFetcher(OkHttpFetcher()).fetch(server.url("/a").toString())
            assertEquals(server.url("/b").toString(), (result as UrlResult.Page).finalUrl)
            assertEquals("/robots.txt", server.takeRequest().url.encodedPath)
            assertTrue(server.takeRequest().headers["User-Agent"]!!.startsWith("MyNotesLearn"))
        }
    }

    @Test
    fun aRedirectToAnotherPortOverHttpIsRefused() = runBlocking {
        MockWebServer().use { other ->
            other.start()
            MockWebServer().use { server ->
                server.enqueue(MockResponse.Builder().code(404).build())
                server.enqueue(MockResponse.Builder().code(302).addHeader("Location", other.url("/x").toString()).build())
                server.start()
                val result = UrlFetcher(OkHttpFetcher()).fetch(server.url("/a").toString())
                assertEquals(UrlFailure.REDIRECT_REFUSED, (result as UrlResult.Failed).reason)
                assertEquals(0, other.requestCount)
            }
        }
    }

    @Test
    fun aBodyOverTheLimitIsCutAndRefused() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse.Builder().code(404).build())
            server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "text/html").body("a".repeat((UrlLimits.MAX_PAGE_BYTES + 10).toInt())).build())
            server.start()
            val result = UrlFetcher(OkHttpFetcher()).fetch(server.url("/big").toString())
            assertEquals(UrlFailure.TOO_LARGE, (result as UrlResult.Failed).reason)
        }
    }

    @Test
    fun robotsDisallowOverHttpMakesNoPageRequest() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse.Builder().code(200).body("User-agent: *\nDisallow: /a").build())
            server.start()
            val result = UrlFetcher(OkHttpFetcher()).fetch(server.url("/a").toString())
            assertEquals(UrlFailure.DISALLOWED_BY_ROBOTS, (result as UrlResult.Failed).reason)
            assertEquals(1, server.requestCount)
        }
    }
}
