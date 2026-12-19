package dev.pfongkye.ideas.ai.ondevice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WordErrorRateTest {
    private fun wer(reference: String, hypothesis: String) = WordErrorRate.compute(reference, hypothesis)

    @Test
    fun identicalTextsHaveNoErrors() {
        assertEquals(0.0, wer("we build a solar bench", "we build a solar bench")!!, 1e-9)
    }

    @Test
    fun caseAndPunctuationAreIgnored() {
        assertEquals(0.0, wer("Hello, world! It's fine.", "hello world it s fine")!!, 1e-9)
    }

    @Test
    fun countsSubstitutionDeletionAndInsertion() {
        assertEquals(0.25, wer("one two three four", "one two tree four")!!, 1e-9)
        assertEquals(0.25, wer("one two three four", "one two four")!!, 1e-9)
        assertEquals(0.25, wer("one two three four", "one two three four five")!!, 1e-9)
    }

    @Test
    fun canExceedOneWhenTheHypothesisIsLonger() {
        assertEquals(4.0, wer("hi", "a b c d")!!, 1e-9)
    }

    @Test
    fun emptyHypothesisIsAllDeletions() {
        assertEquals(1.0, wer("one two", "")!!, 1e-9)
    }

    @Test
    fun emptyReferenceIsUndefined() {
        assertNull(wer("", "anything"))
        assertNull(wer("  ,. ", "anything"))
    }

    @Test
    fun accentedLettersCountAsLetters() {
        assertEquals(0.25, wer("l idée est là", "l idee est là")!!, 1e-9)
    }
}
