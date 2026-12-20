package dev.pfongkye.ideas.ai.ondevice

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CaptureContent
import dev.pfongkye.ideas.ai.IdeaDraft
import dev.pfongkye.ideas.ai.IdeaDraftParser
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.ai.PromptNames
import dev.pfongkye.ideas.ai.Structurer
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
) : Structurer {
    override suspend fun structure(input: CaptureContent): IdeaDraft {
        val model = OnDeviceModelPolicy.pickModel(catalogue, store::isInstalled)
            ?: throw AiException.ModelNotInstalled(Capability.STRUCTURING)
        val text = input.toPromptText()
        if (text.length > MAX_INPUT_CHARS) throw AiException.OnDeviceInputTooLong()
        val prompt = prompts.load(PromptNames.STRUCTURE_ON_DEVICE)
        // The input goes in last, so text that looks like a placeholder is not replaced.
        val message = prompt.render(mapOf("language" to (input.languageHint ?: "auto"))).replace("{{input}}", text)
        val reply = runtime.withEngine(store.installedFile(model)) { engine -> guarded { engine.generate(message) } }
        return IdeaDraftParser.parse(reply).copy(promptVersion = prompt.version)
    }

    companion object {
        /**
         * About 4000 tokens of input, which with the prompt and a card of 700 tokens fits the 8192 token context of
         * [LiteRtLmOnDeviceEngineFactory]. Longer captures fail with a clear error instead of being cut silently.
         */
        const val MAX_INPUT_CHARS = 16_000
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
