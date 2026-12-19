package dev.pfongkye.ideas.ai.ondevice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class ModelCatalogueTest {
    private fun model(extra: String = "", id: String = "m1", fileName: String = "m.bin", url: String = "https://x.org/m.bin") =
        """{"id":"$id","displayName":"M","task":"text+image","runtime":"litert-lm","url":"$url",
        "fileName":"$fileName","licenseName":"MIT","licenseUrl":"https://x.org/l"$extra}"""

    private fun catalogue(vararg models: String) = """{"version":1,"models":[${models.joinToString(",")}]}"""

    private fun assertInvalid(text: String) {
        try {
            ModelCatalogue.parse(text)
            fail("expected CatalogueException")
        } catch (_: CatalogueException) {
        }
    }

    @Test
    fun parsesValidModelWithNullHashAndSize() {
        val m = ModelCatalogue.parse(catalogue(model())).models.single()
        assertEquals("m1", m.id)
        assertEquals(ModelTask.TEXT_IMAGE, m.task)
        assertEquals(ModelRuntime.LITERT_LM, m.runtime)
        assertNull(m.sha256)
        assertNull(m.sizeBytes)
        assertNull(m.expectedSizeBytes)
        assertFalse(m.licenseGated)
    }

    @Test
    fun expectedSizePrefersExactOverHint() {
        val m = ModelCatalogue.parse(catalogue(model(""","sizeBytes":10,"approxSizeBytes":20"""))).models.single()
        assertEquals(10L, m.expectedSizeBytes)
        val h = ModelCatalogue.parse(catalogue(model(""","approxSizeBytes":20"""))).models.single()
        assertEquals(20L, h.expectedSizeBytes)
    }

    @Test
    fun ignoresUnknownFields() {
        val text = """{"version":1,"future":true,"models":[${model(""","somethingNew":42""")}]}"""
        assertEquals(1, ModelCatalogue.parse(text).models.size)
    }

    @Test
    fun acceptsValidSha256() {
        val hash = "a".repeat(64)
        assertEquals(hash, ModelCatalogue.parse(catalogue(model(""","sha256":"$hash""""))).models.single().sha256)
    }

    @Test
    fun rejectsMalformedJsonAndMissingFields() {
        assertInvalid("not json")
        assertInvalid("""{"models":[{"id":"x"}]}""")
        assertInvalid("""{"models":"nope"}""")
    }

    @Test
    fun rejectsUnknownTaskAndRuntime() {
        assertInvalid(catalogue(model().replace("text+image", "video")))
        assertInvalid(catalogue(model().replace("litert-lm", "tflite")))
    }

    @Test
    fun rejectsBadHash() {
        assertInvalid(catalogue(model(""","sha256":"abc"""")))
        assertInvalid(catalogue(model(""","sha256":"${"A".repeat(64)}"""")))
    }

    @Test
    fun rejectsUnsafeIdFileNameAndUrl() {
        assertInvalid(catalogue(model(id = "../evil")))
        assertInvalid(catalogue(model(id = "Upper")))
        assertInvalid(catalogue(model(fileName = "../m.bin")))
        assertInvalid(catalogue(model(fileName = ".hidden")))
        assertInvalid(catalogue(model(url = "http://x.org/m.bin")))
    }

    @Test
    fun rejectsDuplicateIdsAndNonPositiveSizes() {
        assertInvalid(catalogue(model(), model()))
        assertInvalid(catalogue(model(""","sizeBytes":0""")))
        assertInvalid(catalogue(model(""","minRamGb":-1""")))
    }

    @Test
    fun rejectsBenchmarkForWhisper() {
        assertInvalid(catalogue(model(""","benchmarkSupported":true""").replace("litert-lm", "whisper.cpp")))
    }

    @Test
    fun shippedCatalogueIsValidAndHasNoInventedHashes() {
        val file = File("src/main/assets/${ModelCatalogue.ASSET_PATH}")
        val catalogue = ModelCatalogue.parse(file.readText())
        val ids = catalogue.models.map { it.id }
        assertTrue(ids.containsAll(listOf("gemma-4-e2b-it", "gemma-4-e4b-it", "gemma-3n-e2b-it", "whisper-tiny", "whisper-base", "whisper-small")))
        // Exact hashes and sizes are unknown offline: they must stay null and be read from the server.
        assertTrue(catalogue.models.all { it.sha256 == null && it.sizeBytes == null })
        assertTrue(catalogue.models.filter { it.runtime == ModelRuntime.WHISPER_CPP }.none { it.benchmarkSupported })
    }
}
