package dev.pfongkye.ideas.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoredErrorTest {
    @Test
    fun roundTripsKeyAndArguments() {
        val text = StoredError.encode("low_memory", listOf("Gemma 4 E4B", "100", "200", ""))
        assertEquals("ERR:low_memory|Gemma 4 E4B|100|200|", text)
        assertEquals(StoredError.Parsed("low_memory", listOf("Gemma 4 E4B", "100", "200", "")), StoredError.parse(text))
    }

    @Test
    fun separatorInAnArgumentCannotBreakTheFormat() {
        val parsed = StoredError.parse(StoredError.encode("k", listOf("a|b")))
        assertEquals(listOf("a/b"), parsed?.args)
    }

    @Test
    fun plainTextIsNotAKey() {
        assertNull(StoredError.parse("The provider refused the API key (HTTP 401)"))
        assertNull(StoredError.parse(null))
    }

    @Test
    fun exceptionsWithAKeyAreStoredAsKeysAndProviderMessagesAsText() {
        assertEquals("ERR:input_too_long", AiException.OnDeviceInputTooLong().toStoredError())
        assertEquals("ERR:vision_unavailable", AiException.OnDeviceVisionUnavailable().toStoredError())
        assertEquals("ERR:model_not_installed|IMAGE_READING", AiException.ModelNotInstalled(Capability.IMAGE_READING).toStoredError())
        assertEquals("The provider refused the API key (HTTP 401)", AiException.Http(401, false).toStoredError())
    }

    @Test
    fun lowMemoryTextHasNumbersAndNoPromiseOfARetry() {
        val e = AiException.OnDeviceLowMemory("Gemma 4 E4B", 3_435_973_837L, 4_187_593_113L, LowMemoryReason.LOW_FREE_MEMORY, "Gemma 4 E2B")
        assertEquals("ERR:low_memory|Gemma 4 E4B|3435973837|4187593113|Gemma 4 E2B", e.toStoredError())
        assertTrue(e.message!!.contains("3.2 GB available"))
        assertTrue(e.message!!.contains("3.9 GB needed"))
        assertFalse(e.message!!.contains("will retry"))
    }
}
