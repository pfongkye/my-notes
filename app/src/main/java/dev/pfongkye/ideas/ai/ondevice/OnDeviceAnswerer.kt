package dev.pfongkye.ideas.ai.ondevice

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Answerer
import dev.pfongkye.ideas.ai.Capability

/**
 * Ask my ideas with an installed Gemma model through LiteRT-LM. The caller cuts the cards to the token budget
 * (`AnswerLimits.onDevice`). Cancelling the coroutine stops the generation. Throws [AiException.ModelNotInstalled] when
 * no model is installed. There is no fallback to a cloud provider.
 *
 * Not verified on a device: how well a 2B model stays grounded in the cards and cites their ids.
 */
class OnDeviceAnswerer(
    private val catalogue: ModelCatalogue,
    private val store: ModelStore,
    private val runtime: OnDeviceRuntime,
) : Answerer {
    override suspend fun answer(system: String, user: String): String {
        val model = OnDeviceModelPolicy.pickModel(catalogue, store::isInstalled)
            ?: throw AiException.ModelNotInstalled(Capability.ANSWERING)
        return runtime.withEngine(store.installedFile(model)) { engine -> guarded { engine.generate("$system\n\n$user") } }
    }
}
