package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.ai.ondevice.OnDeviceSpeechPolicy
import dev.pfongkye.ideas.pdf.voice.DictationCleaner
import org.junit.Assert.assertEquals
import org.junit.Test

class PromptEchoTest {
    @Test
    fun anEchoOfTheWholePromptLeavesNothing() {
        val echo = "Transcribe the speech in this audio clip verbatim.\n\nRules:\n- Output only the transcript text. No commentary, no title, no quotes, no timestamps, no speaker labels.\n" +
            "- Write the words in the language they are spoken. Do not translate. Do not summarise or correct the content.\n" +
            "- Expected language: auto. If it is \"auto\", detect the spoken language yourself.\n- Use normal punctuation.\n- If the clip contains no speech, output nothing."
        assertEquals("", OnDeviceSpeechPolicy.cleanReply(echo))
        assertEquals("", DictationCleaner.clean(echo))
    }

    @Test
    fun theInstructionInsideTheTextIsRemovedAndTheSpokenWordsStay() {
        assertEquals("Dupont", DictationCleaner.clean("Transcribe the speech in this audio clip verbatim The speech is in Japanese... Dupont"))
        assertEquals("Marie Dupont", OnDeviceSpeechPolicy.cleanReply("Marie Dupont\nTranscribe the speech in this audio clip verbatim."))
    }

    @Test
    fun ordinaryTextIsUntouched() {
        assertEquals("Je suis né à Lyon.", PromptEcho.strip("Je suis né à Lyon."))
    }
}
