package dev.pfongkye.ideas.ai.ondevice

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.FormFillRunner
import dev.pfongkye.ideas.ai.FormFillWire
import dev.pfongkye.ideas.ai.ProfileAwareFormFiller
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.ai.PromptNames
import dev.pfongkye.ideas.ai.RawFill
import dev.pfongkye.ideas.pdf.voice.FillTarget
import kotlinx.coroutines.CancellationException

/**
 * Voice filling with an installed Gemma model through LiteRT-LM. At most [FormFillWire.MAX_TARGETS_PER_CALL] targets
 * of one page go in a call, and fewer when the transcript and the field lines would not fit the token budget with the
 * prompt and the reply. The reply is asked as constrained JSON, then read leniently. When no model is installed it
 * throws [AiException.ModelNotInstalled]. There is no fallback to a cloud provider.
 *
 * Not verified on a device: how well a 2B model maps speech to fields. The review sheet and `FillValidator` are the safety net.
 */
class OnDeviceFormFiller(
    private val catalogue: ModelCatalogue,
    private val store: ModelStore,
    private val runtime: OnDeviceRuntime,
    private val prompts: PromptLoader,
    /** Receives one line without content when constrained decoding fails (Logcat in the app). */
    private val diagnostics: (String) -> Unit = {},
) : ProfileAwareFormFiller {
    override suspend fun fill(transcript: String, targets: List<FillTarget>, language: String?): List<RawFill> =
        fill(transcript, targets, language, emptyList())

    override suspend fun fill(transcript: String, targets: List<FillTarget>, language: String?, people: List<String>): List<RawFill> {
        if (targets.isEmpty() || transcript.isBlank()) return emptyList()
        val model = OnDeviceModelPolicy.pickModel(catalogue, store::isInstalled)
            ?: throw AiException.ModelNotInstalled(Capability.FORM_FILLING)
        val prompt = prompts.load(PromptNames.FILL_FORM_ON_DEVICE)
        val room = TokenBudget.maxInputChars(prompt.text.length + peopleLine(people).length)
        return runtime.withEngine(store.installedFile(model)) { engine ->
            FormFillRunner(room) { text, chunk ->
                val message = prompt.render(
                    mapOf("language" to (language ?: "auto"), "targets" to FormFillWire.describe(chunk), "people" to peopleLine(people), "transcript" to text.trim()),
                )
                guarded { constrained(engine, message) }
            }.run(transcript, targets)
        }
    }

    /** One line naming the people of the saved details (names and roles only), or nothing. */
    private fun peopleLine(people: List<String>): String =
        if (people.isEmpty()) "" else "PEOPLE the person may speak about (names only): " + people.joinToString("; ") { it.replace(Regex("\\s+"), " ").trim() } + "\n\n"

    private suspend fun constrained(engine: OnDeviceEngine, message: String): String =
        try {
            engine.generateJson(message, FormFillWire.schema.toString())
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiException) {
            throw e
        } catch (e: Exception) {
            diagnostics("constrained decoding failed (${e.javaClass.simpleName}), asking without it")
            engine.generate(message)
        }
}
