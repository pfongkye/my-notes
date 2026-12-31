package dev.pfongkye.ideas.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SyncWireTest {
    private val full = WireExpense(
        syncId = "s1", hlc = "0000000001000-0000-a", amountMinor = 1250, currency = "EUR", dateDay = 20000, title = "Carrefour",
        note = "n", source = "RECEIPT", quantity = 2, barcode = "123", createdAt = 99,
        category = WireCategory("Food", "Food", "cart", 5),
        lines = listOf(WireLine(0, "Milk", 1000, null, 100, 100, productName = "Whole milk", productBarcode = "999")),
    )

    @Test
    fun everyMessageRoundTrips() {
        val messages = listOf(
            Hello(1, 1, "dev", "Phone", "epoch", 7, "tag", "bm9uY2U="),
            Auth("mac"),
            Pull(12),
            Batch(listOf(full), 5, true),
            Bye,
        )
        for (m in messages) assertEquals(m, SyncCodec.decode(SyncCodec.encode(m)))
    }

    @Test
    fun unknownKeysAreIgnoredSoALaterVersionCanAddFields() {
        val text = """{"k":"pull","afterSeq":3,"future":{"a":1}}"""
        assertEquals(Pull(3), SyncCodec.decode(text.toByteArray()))
        val batch = """{"k":"batch","records":[{"id":"s","h":"x","new":1}],"upToSeq":1,"more":false,"extra":true}"""
        assertEquals("s", (SyncCodec.decode(batch.toByteArray()) as Batch).records.single().syncId)
    }

    @Test
    fun defaultsAreNotWrittenAndATombstoneIsTiny() {
        val tomb = SyncCodec.encode(Batch(listOf(WireExpense("sid", "h", deleted = true, mergedInto = "w")), 1, false)).toString(Charsets.UTF_8)
        assertTrue(tomb, tomb.contains("\"x\":true"))
        assertFalse(tomb, tomb.contains("\"ti\""))
        assertFalse(tomb, tomb.contains("\"cu\""))
        assertTrue(tomb.length < 120)
    }

    @Test
    fun garbageIsCorruptNotACrash() {
        for (bad in listOf("", "not json", """{"k":"nope"}""", """{"k":"pull"}""", """{"k":"pull","afterSeq":"x"}""")) {
            try {
                SyncCodec.decode(bad.toByteArray())
                fail("accepted $bad")
            } catch (_: SyncError.Corrupt) {
            }
        }
    }

    @Test
    fun anExpenseSurvivesTheHeldRowText() {
        assertEquals(full, SyncCodec.decodeExpense(SyncCodec.encodeExpense(full)))
    }

    @Test
    fun batchingIsBoundedByCountAndBytesButAlwaysTakesOne() {
        val records = (1..10).map { full.copy(syncId = "s$it", title = "t".repeat(1000)) }
        assertEquals(10, SyncCodec.fit(records))
        assertEquals(4, SyncCodec.fit(records, maxRecords = 4))
        val one = SyncCodec.encodeExpense(records[0]).length
        assertEquals(2, SyncCodec.fit(records, maxBytes = one * 2 + 10))
        assertEquals(1, SyncCodec.fit(records, maxBytes = 10))
        assertEquals(0, SyncCodec.fit(emptyList()))
    }

    @Test
    fun theEndpointNameCarriesTheTagAndTheDeviceId() {
        assertEquals("abc" to "dev-1", SyncEndpointName.parse(SyncEndpointName.of("abc", "dev-1")))
        assertEquals("abc" to "dev.1", SyncEndpointName.parse(SyncEndpointName.of("abc", "dev.1")))
        assertEquals(null, SyncEndpointName.parse("nodot"))
        assertEquals(null, SyncEndpointName.parse(".x"))
    }
}
