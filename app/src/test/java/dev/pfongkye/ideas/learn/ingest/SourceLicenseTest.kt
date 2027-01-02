package dev.pfongkye.ideas.learn.ingest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceLicenseTest {
    private fun source(license: SourceLicense, id: String = "s") =
        Source(id, "p", SourceType.URL, "T", license.url.orEmpty(), license, "en", SourceStatus.READY)

    @Test
    fun wikipediaAttributionHasLinkLicenceNoticeAndChanges() {
        val l = SourceLicense.build(LicenseId.CC_BY_SA_4_0, "Photosynthesis", "https://en.wikipedia.org/wiki/Photosynthesis", "2027-01-01", "Shortened.", "Wikipedia contributors")
        assertTrue(l.attribution.contains("https://en.wikipedia.org/wiki/Photosynthesis"))
        assertTrue(l.attribution.contains("CC BY-SA 4.0 (https://creativecommons.org/licenses/by-sa/4.0/)"))
        assertTrue(l.attribution.contains("Changes: Shortened."))
        assertTrue(l.shareAlike)
        assertFalse(l.nonCommercial)
    }

    @Test
    fun mdnAttributionUsesTheMozillaFormat() {
        val url = "https://developer.mozilla.org/en-US/docs/Web/API/Foo"
        val l = SourceLicense.build(LicenseId.CC_BY_SA_2_5, "Foo", url, "2027-01-01", author = LicenseRules.defaultAuthor(url))
        assertTrue(l.attribution.startsWith("\"Foo\" by Mozilla Contributors, licensed under CC-BY-SA 2.5."))
        assertTrue(l.attribution.contains(url))
        assertEquals("CC-BY-SA-2.5", l.licenseId)
    }

    @Test
    fun ocwAndOpenStaxAreNonCommercialAndShareAlike() {
        val ocw = SourceLicense.build(LicenseId.CC_BY_NC_SA_4_0, "Lecture", "https://ocw.mit.edu/courses/x", "2027-01-01")
        assertTrue(ocw.nonCommercial && ocw.shareAlike)
        assertTrue(ocw.attribution.contains("Non-commercial use only"))
        val openstax = SourceLicense.build(LicenseId.CC_BY_NC_SA_4_0, "Algebra", "https://openstax.org/books/x", "2027-01-01")
        assertTrue(openstax.nonCommercial && openstax.shareAlike)
        // Even an unconfirmed OCW or OpenStax source carries the flags.
        assertTrue(SourceLicense.build(LicenseId.UNKNOWN, "L", "https://ocw.mit.edu/x", "2027-01-01").nonCommercial)
        assertTrue(SourceLicense.build(LicenseId.UNKNOWN, "L", "https://openstax.org/x", "2027-01-01").shareAlike)
        // A book whose own licence is less restrictive and confirmed by the user sets its own flags.
        val confirmed = SourceLicense.build(LicenseId.CC_BY_SA_4_0, "B", "https://openstax.org/books/y", "2027-01-01")
        assertFalse(confirmed.nonCommercial)
        // OCW terms fix both flags whatever the user picks.
        assertTrue(SourceLicense.build(LicenseId.CC_BY_SA_4_0, "L", "https://ocw.mit.edu/x", "2027-01-01").nonCommercial)
    }

    @Test
    fun unknownLicenceIsPrivateAndBlocksExport() {
        val unknown = SourceLicense.unknown("T", "https://example.org/a", "2027-01-01")
        assertTrue(unknown.attribution.contains("Licence unknown: private to this profile"))
        assertFalse(unknown.shareAlike || unknown.nonCommercial)
        val check = ExportPolicy.check(listOf(source(unknown, "u"), source(SourceLicense.build(LicenseId.CC_BY_SA_4_0, "T", null, "2027-01-01"), "k")))
        assertEquals(ExportCheck.Blocked(listOf("u")), check)
        assertFalse(ExportPolicy.canExport(source(unknown)))
    }

    @Test
    fun anExportedDeckCarriesTheStrictestLicenceAndTheAttributionList() {
        val sa = source(SourceLicense.build(LicenseId.CC_BY_SA_4_0, "A", "https://en.wikipedia.org/wiki/A", "2027-01-01"), "a")
        val nc = source(SourceLicense.build(LicenseId.CC_BY_NC_SA_4_0, "B", "https://ocw.mit.edu/b", "2027-01-01"), "b")
        val onlySa = ExportPolicy.check(listOf(sa)) as ExportCheck.Allowed
        assertEquals(LicenseId.CC_BY_SA_4_0, onlySa.deckLicense)
        val both = ExportPolicy.check(listOf(sa, nc)) as ExportCheck.Allowed
        assertEquals(LicenseId.CC_BY_NC_SA_4_0, both.deckLicense)
        assertEquals(2, both.attributions.size)
    }

    @Test
    fun detectorProposesFromThePageBeforeTheHost() {
        val fromPage = LicenseDetector.detect("https://example.org/a", PageMetadata(licenseUrls = listOf("https://creativecommons.org/licenses/by-sa/4.0/")))
        assertEquals(LicenseId.CC_BY_SA_4_0, fromPage.license)
        assertTrue(fromPage.fromPage)
        // A page that says something else than the host wins: licences are read per source.
        val ocwPage = LicenseDetector.detect("https://ocw.mit.edu/x", PageMetadata(licenseUrls = listOf("https://creativecommons.org/licenses/by-sa/4.0/")))
        assertEquals(LicenseId.CC_BY_SA_4_0, ocwPage.license)
    }

    @Test
    fun detectorFallsBackToTheHostAndNeverAssumesElse() {
        assertEquals(LicenseId.CC_BY_SA_4_0, LicenseDetector.detect("https://fr.wikipedia.org/wiki/X").license)
        assertEquals(LicenseId.CC_BY_SA_2_5, LicenseDetector.detect("https://developer.mozilla.org/en-US/docs/X").license)
        assertEquals(LicenseId.CC_BY_NC_SA_4_0, LicenseDetector.detect("https://ocw.mit.edu/courses/x").license)
        assertEquals(LicenseId.CC_BY_NC_SA_4_0, LicenseDetector.detect("https://openstax.org/books/x").license)
        assertEquals(LicenseId.UNKNOWN, LicenseDetector.detect("https://example.org/a").license)
        assertEquals(LicenseId.UNKNOWN, LicenseDetector.detect(null).license)
        // An unsupported version of a CC licence is not guessed.
        assertEquals(LicenseId.UNKNOWN, LicenseDetector.detect("https://example.org/a", PageMetadata(licenseUrls = listOf("https://creativecommons.org/licenses/by-sa/3.0/"))).license)
        assertTrue(LicenseDetector.detect("https://en.wikipedia.org/wiki/X").needsConfirmation)
        assertNull(LicenseDetector.detect("https://example.org/a").author)
    }

    @Test
    fun onlyMdnForbidsCodeSamples() {
        assertTrue(LicenseRules.forbidsCodeSamples("https://developer.mozilla.org/en-US/docs/X"))
        assertFalse(LicenseRules.forbidsCodeSamples("https://en.wikipedia.org/wiki/X"))
    }
}
