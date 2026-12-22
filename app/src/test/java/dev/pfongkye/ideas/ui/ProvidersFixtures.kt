package dev.pfongkye.ideas.ui

import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.KeyTestResult
import dev.pfongkye.ideas.ai.ModelWarning
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.RecommendReason
import dev.pfongkye.ideas.ai.openrouter.CloudModel

/** Made-up data for the providers screen tests and screenshots. Prices are dollars per token. */
object ProvidersFixtures {
    val catalogue = listOf(
        CloudModel("google/gemini-3.8-flash", "Google: Gemini 3.8 Flash", 0.00000015, 0.0000006, 1_048_576, setOf("text", "image"), setOf("text")),
        CloudModel("anthropic/claude-sonnet-5.5", "Anthropic: Claude Sonnet 5.5", 0.000003, 0.000015, 500_000, setOf("text", "image"), setOf("text")),
        CloudModel("meta-llama/llama-4-free", "Meta: Llama 4 (free)", 0.0, 0.0, 128_000, setOf("text"), setOf("text")),
        CloudModel("openai/gpt-5.4-mini", "OpenAI: GPT-5.4 Mini", 0.0000004, 0.0000016, 400_000, setOf("text", "image"), setOf("text")),
        CloudModel("openrouter/auto", "Auto Router", null, null, 2_000_000, setOf("text", "image"), setOf("text")),
    )

    private fun step(
        capability: Capability,
        provider: Provider,
        model: String,
        mode: ProcessingMode = ProcessingMode.CLOUD,
        supported: Boolean = true,
        options: List<PickerOption> = emptyList(),
        warning: ModelWarning? = null,
    ) = StepProviderState(capability, mode, provider, model, supported, options, warning)

    private val orImageOptions = listOf(
        PickerOption("google/gemini-3.8-flash", "Gemini 3.8 Flash", RecommendReason.BALANCED),
        PickerOption("google/gemini-3.1-flash-lite", "Gemini 3.1 Flash Lite", RecommendReason.CHEAP),
        PickerOption("anthropic/claude-sonnet-5.5", "Claude Sonnet 5.5", RecommendReason.BEST),
    )

    val steps = listOf(
        step(
            Capability.SPEECH_TO_TEXT, Provider.GEMINI, "gemini-3.8-flash",
            options = listOf(PickerOption("gemini-3.8-flash", "Gemini 3.8 Flash", RecommendReason.BALANCED), PickerOption("gemini-3.1-flash-lite", "Gemini 3.1 Flash Lite", RecommendReason.CHEAP)),
        ),
        step(
            Capability.STRUCTURING, Provider.OPENROUTER, "google/gemini-3.8-flash",
            options = orImageOptions + PickerOption("openai/gpt-5.4-mini", "openai/gpt-5.4-mini"),
        ),
        step(
            Capability.IMAGE_READING, Provider.OPENROUTER, "meta-llama/llama-4-free",
            options = orImageOptions, warning = ModelWarning.NO_IMAGE_INPUT,
        ),
    )

    val base = ProvidersUiState(
        keySaved = mapOf(Provider.GEMINI to true, Provider.OPENAI to false, Provider.OPENROUTER to true),
        steps = steps,
    )

    val keysOnly = base.copy(steps = emptyList())

    val unavailable = base.copy(
        steps = listOf(steps[0].copy(provider = Provider.OPENAI, model = "gpt-5.4-mini", supported = false, options = emptyList())),
    )

    val keyOk = keysOnly.copy(keyTest = mapOf(Provider.OPENROUTER to KeyTestResult.Valid))
    val keyFailed = keysOnly.copy(
        keyTest = mapOf(Provider.OPENROUTER to KeyTestResult.Rejected(401), Provider.GEMINI to KeyTestResult.Offline),
    )

    val browser = BrowserState(
        capability = Capability.IMAGE_READING,
        models = catalogue,
        total = catalogue.size,
        fetchedAtMillis = 1_780_000_000_000L,
        fromCache = true,
    )
}
