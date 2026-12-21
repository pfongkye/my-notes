package dev.pfongkye.ideas.ai.ondevice

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CaptureContent
import dev.pfongkye.ideas.ai.IdeaDraft
import dev.pfongkye.ideas.ai.IdeaDraftParser
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.ai.PromptNames
import dev.pfongkye.ideas.ai.Structurer
import dev.pfongkye.ideas.ai.StructuringDiagnostics
import kotlinx.coroutines.CancellationException

/**
 * Structuring with an installed Gemma model through LiteRT-LM. Same card as the cloud structurers. Invalid JSON
 * throws [AiException.InvalidOutput]: the pipeline then retries once and fails the capture. When no model is
 * installed it throws [AiException.ModelNotInstalled]. There is no fallback to a cloud provider.
 */
class OnDeviceStructurer(
    private val catalogue: ModelCatalogue,
    private val store: ModelStore,
    private val runtime: OnDeviceRuntime,
    private val prompts: PromptLoader,
    /** Receives one line without capture content when a reply cannot be read (Logcat in the app). */
    private val diagnostics: (String) -> Unit = {},
) : Structurer {
    override suspend fun structure(input: CaptureContent): IdeaDraft = run(input, retry = false)

    /** A different call: the brief card prompt and at most [RETRY_MAX_INPUT_CHARS] of input. */
    override suspend fun structureRetry(input: CaptureContent): IdeaDraft = run(input, retry = true)

    private suspend fun run(input: CaptureContent, retry: Boolean): IdeaDraft {
        val model = OnDeviceModelPolicy.pickModel(catalogue, store::isInstalled)
            ?: throw AiException.ModelNotInstalled(Capability.STRUCTURING)
        val full = input.toPromptText()
        if (full.length > MAX_INPUT_CHARS) throw AiException.OnDeviceInputTooLong()
        val cut = retry && full.length > RETRY_MAX_INPUT_CHARS
        val text = if (cut) cutAtLine(full, RETRY_MAX_INPUT_CHARS) else full
        val prompt = prompts.load(if (retry) PromptNames.STRUCTURE_ON_DEVICE_RETRY else PromptNames.STRUCTURE_ON_DEVICE)
        // The input goes in last, so text that looks like a placeholder is not replaced.
        val message = prompt.render(mapOf("language" to (input.languageHint ?: "auto"))).replace("{{input}}", text)
        val reply = runtime.withEngine(store.installedFile(model)) { engine -> guarded { if (retry) constrained(engine, message) else engine.generate(message) } }
        val draft = try {
            IdeaDraftParser.parse(reply)
        } catch (e: AiException.InvalidOutput) {
            val details = StructuringDiagnostics.of(reply, message, text.length, retry)
            diagnostics(details.logLine())
            throw AiException.InvalidOutput(e.message.orEmpty(), details)
        }
        return draft.copy(promptVersion = prompt.version, truncated = draft.truncated || cut)
    }

    /**
     * The retry asks the engine for a reply that follows the card schema. When that fails the engine is asked
     * the usual way, so a phone without it does no worse than before.
     */
    private suspend fun constrained(engine: OnDeviceEngine, message: String): String =
        try {
            engine.generateJson(message, IdeaDraftParser.schema.toString())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            diagnostics("constrained decoding failed (${e.javaClass.simpleName}), asking without it")
            engine.generate(message)
        }

    private fun cutAtLine(text: String, max: Int): String {
        val head = text.take(max)
        val at = head.lastIndexOf('\n')
        return if (at > max / 2) head.substring(0, at) else head
    }

    companion object {
        /**
         * About 4000 tokens of input, which with the prompt and a card of 700 tokens fits the 8192 token context of
         * [LiteRtLmOnDeviceEngineFactory]. Longer captures fail with a clear error instead of being cut silently.
         */
        const val MAX_INPUT_CHARS = 16_000

        /** The second try reads this much at most, so the card has room even when the first reply was cut off. */
        const val RETRY_MAX_INPUT_CHARS = 8_000
    }
}

/** Wraps what the native engine throws, so the pipeline sees an [AiException]. */
internal suspend fun <T> guarded(block: suspend () -> T): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: AiException) {
    throw e
} catch (e: Exception) {
    throw AiException.Unexpected(e)
}
