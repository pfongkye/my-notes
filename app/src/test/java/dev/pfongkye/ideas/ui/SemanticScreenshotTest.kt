package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.EmbeddingEstimate
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.RecommendReason
import dev.pfongkye.ideas.ai.SpeechToText
import dev.pfongkye.ideas.ai.Transcript
import dev.pfongkye.ideas.data.CaptureStatus
import dev.pfongkye.ideas.data.CaptureType
import dev.pfongkye.ideas.data.CardEntity
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.MatchField
import dev.pfongkye.ideas.data.MergePlan
import dev.pfongkye.ideas.data.MergeSnapshot
import dev.pfongkye.ideas.data.RelatedCard
import dev.pfongkye.ideas.data.RelatedState
import dev.pfongkye.ideas.data.SearchHit
import dev.pfongkye.ideas.data.SearchSnippet
import dev.pfongkye.ideas.data.TagCount
import dev.pfongkye.ideas.embedding.EmbeddingProgress
import dev.pfongkye.ideas.pdf.voice.DictationRecorder
import dev.pfongkye.ideas.pdf.voice.DictationRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the semantic search screens into docs/pr-screenshots/semantic-search, in English and French, on a 360 dp
 * wide screen with the font at 1.3, and in landscape for two of them. Skipped unless Gradle is run with -Pscreenshots.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class SemanticScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val now = 1_780_000_000_000L
    private val day = 86_400_000L

    private val cards = listOf(
        CardListItem("a", "Offline-first sync for the notes app", "Use a local queue and replay it when the network returns.", listOf("sync", "android"), now, CardStatus.INBOX),
        CardListItem("b", "Weekly review ritual", "Ten minutes on Sunday to sort the inbox.", listOf("habits"), now - day, CardStatus.KEPT),
        CardListItem("c", "Rangement du garage", "Étagères au mur, boîtes étiquetées.", listOf("maison"), now - 3 * day, CardStatus.KEPT),
    )

    private fun result(id: String, bySense: Boolean, snippet: SearchSnippet?, vararg fields: MatchField) =
        SearchResult(SearchHit(id, now, 10, fields.toList(), bySense = bySense), snippet)

    private val searchState = SearchUiState(
        query = "réseau",
        loaded = true,
        semantic = SemanticPhase.DONE,
        results = listOf(
            result("a", true, null),
            result("c", true, null),
        ),
    )

    private val detail = CardDetail(
        card = CardEntity(
            "1", "Offline-first sync for the notes app", "Use a local queue and replay it when the network returns.",
            "Store every edit in a local queue.\n\nReplay the queue in order when connectivity returns.",
            CardStatus.INBOX, now, now, "", "structure-v1",
        ),
        tags = listOf("android", "sync"),
        questions = listOf("What happens on conflicting edits?"),
        edited = emptySet(),
    )
    private val source = CardSource("c1", now, 42_000, null)

    private val related = RelatedState(
        suggestions = listOf(
            RelatedCard("r1", "Sync conflicts and last-write-wins", "Two phones edit the same card while offline.", 0.82f),
            RelatedCard("r2", "Weekly review ritual", "Ten minutes on Sunday to sort the inbox.", 0.64f),
        ),
        linked = listOf(RelatedCard("r3", "Whiteboard sketch of the sync flow", "A diagram of the queue and the server.", 0.9f)),
    )

    private val plan = MergePlan(
        keptId = "1", absorbedId = "r1", title = detail.card.title, summary = detail.card.summary, bodyMd = "", userEditedFields = "",
        tags = listOf("android", "sync", "conflict"), questions = emptyList(), movedCaptureIds = listOf("c9"),
        addedTags = listOf("conflict"), addedQuestions = 2, titleFromAbsorbed = false, summaryFromAbsorbed = false,
        absorbedTitle = "Sync conflicts and last-write-wins", keptDate = "12/06/2026", absorbedDate = "10/06/2026",
        absorbedSummaryInBody = true,
    )

    private val snapshot = MergeSnapshot(
        plan, detail.card, detail.card, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
        null, null, emptyList(), emptyList(), now,
    )

    private val captures = listOf(
        SourceCapture("c1", now - 2 * day, CaptureType.VOICE, CaptureStatus.DONE),
        SourceCapture("c2", now - day, CaptureType.IMAGE, CaptureStatus.DONE),
    )

    private val dictation = DictationRunner(
        recorder = object : DictationRecorder {
            override fun start(file: File) {}
            override fun stop(): Long? = null
            override fun level() = 0f
        },
        speech = { object : SpeechToText { override suspend fun transcribe(audio: File, lang: String?) = Transcript("", "", "") } },
        tempDir = File(System.getProperty("java.io.tmpdir"), "semantic-shots"),
        language = { null },
        scope = CoroutineScope(Dispatchers.Unconfined),
    )

    private fun ask(state: AskUiState): @Composable () -> Unit = {
        AskScreen(state, dictation, dictationOpen = false, actions = AskActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}))
    }

    private val answered = AskUiState(
        question = "Comment synchroniser les notes hors ligne ?", phase = AskPhase.ANSWERED,
        answer = "Gardez chaque modification dans une file locale et rejouez-la dans l'ordre au retour du réseau [1]. " +
            "En cas de conflit, la dernière écriture gagne pour l'instant [2].",
        sources = listOf(AskSourceItem("a", "Offline-first sync for the notes app"), AskSourceItem("b", "Sync conflicts and last-write-wins")),
        consulted = 5,
    )

    private val embeddingStep = StepProviderState(
        Capability.EMBEDDINGS, ProcessingMode.CLOUD, Provider.OPENAI, "text-embedding-3-small", true,
        listOf(PickerOption("text-embedding-3-small", "Text Embedding 3 Small", RecommendReason.CHEAP)), null,
    )
    private val answeringStep = StepProviderState(
        Capability.ANSWERING, ProcessingMode.CLOUD, Provider.GEMINI, "gemini-3.8-flash", true,
        listOf(PickerOption("gemini-3.8-flash", "Gemini 3.8 Flash", RecommendReason.BALANCED)), null,
    )

    private fun providers(steps: List<StepProviderState>, progress: EmbeddingProgress = EmbeddingProgress.Idle, choice: EmbeddingChoiceState? = null) =
        ProvidersFixtures.base.copy(steps = steps, embeddingProgress = progress, embeddingChoice = choice)

    @Test
    fun searchByMeaning() = shootScaled("search-by-meaning", 1.3f, height = 700) {
        LibraryScreen(
            false, 0, null, cards, emptyList(), null, { QueuedReason.WAITING }, AttachActions({}, {}, {}),
            {}, {}, {}, {}, {}, {}, {},
            search = SearchUi(searchState, listOf(TagCount(1, "sync", 3)), {}, {}, {}),
        )
    }

    @Test
    fun embeddingChoiceDialog() = shootScaled("embedding-choice-dialog", 1.3f, height = 800, dialog = true) {
        ProvidersScreen(
            providers(listOf(embeddingStep.copy(needsChoice = true)), choice = EmbeddingChoiceState(false, Provider.OPENAI, "text-embedding-3-small", EmbeddingEstimate.of(List(42) { 2400 }, 0.02))),
            ProvidersActions(),
        )
    }

    @Test
    fun embeddingBackfillProgress() = shootScaled("embedding-backfill-progress", 1.3f, height = 800, steps = ::scrollToEmbeddings) {
        ProvidersScreen(providers(listOf(embeddingStep), EmbeddingProgress.Running(17, 42)), ProvidersActions())
    }

    @Test
    fun providersNewSteps() = shootScaled("providers-new-steps", 1.3f, height = 850, steps = ::scrollToBothSteps) {
        ProvidersScreen(providers(listOf(embeddingStep.copy(needsChoice = true), answeringStep), EmbeddingProgress.Waiting), ProvidersActions())
    }

    @Test
    fun relatedIdeas() = shootScaled("related-ideas", 1.3f, height = 1200) {
        CardDetailScreen(detail, null, source, null, {}, {}, { _, _ -> }, {}, {}, related = related)
    }

    @Test
    fun mergeConfirmation() = shootLandscape("merge-confirmation", 1.3f, dialog = true) {
        CardDetailScreen(detail, null, source, null, {}, {}, { _, _ -> }, {}, {}, related = related, mergePreview = plan)
    }

    @Test
    fun mergeUndo() = shootScaled("merge-undo", 1.3f, height = 800) {
        CardDetailScreen(detail, null, source, null, {}, {}, { _, _ -> }, {}, {}, undoableMerge = snapshot)
    }

    @Test
    fun splitDialog() = shootLandscape("split-dialog", 1.3f, dialog = true, steps = { lang ->
        val label = if (lang == "fr") "Séparer" else "Split"
        compose.onAllNodesWithText(label)[0].performScrollTo().performClick()
    }) {
        CardDetailScreen(detail, null, source, null, {}, {}, { _, _ -> }, {}, {}, captures = captures)
    }

    @Test
    fun askAnswer() = shootScaled("ask-answer", 1.3f, height = 850, content = ask(answered))

    @Test
    fun askRefusal() = shootScaled(
        "ask-refusal", 1.3f, height = 700,
        content = ask(AskUiState(question = "Quel est le code du portail ?", phase = AskPhase.REFUSED, consulted = 5)),
    )

    private fun scrollToEmbeddings(lang: String) {
        val review = if (lang == "fr") "Vérifier avant d'indexer" else "Review before indexing"
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(review))
    }

    private fun scrollToBothSteps(lang: String) {
        val title = if (lang == "fr") "Recherche par le sens (embeddings)" else "Search by meaning (embeddings)"
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(title))
        compose.onNode(hasScrollAction()).performTouchInput { swipeUp(startY = height * 0.9f, endY = height * 0.3f) }
    }

    private fun shootScaled(
        name: String, fontScale: Float, height: Int = 891, dialog: Boolean = false, steps: (String) -> Unit = {}, content: @Composable () -> Unit,
    ) = shoot(name, 360, height, fontScale, dialog, steps) { Box(Modifier.width(360.dp)) { content() } }

    private fun shootLandscape(
        name: String, fontScale: Float, width: Int = 800, height: Int = 360, dialog: Boolean = false, steps: (String) -> Unit = {},
        content: @Composable () -> Unit,
    ) = shoot(name, width, height, fontScale, dialog, steps) { Box(Modifier.size(width.dp, height.dp)) { content() } }

    private fun shoot(name: String, width: Int, height: Int, fontScale: Float, dialog: Boolean, steps: (String) -> Unit, content: @Composable () -> Unit) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        for (lang in listOf("en", "fr")) {
            RuntimeEnvironment.setQualifiers("+$lang-w${width}dp-h${height}dp")
            compose.setContent {
                IdeasTheme {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) { content() }
                }
            }
            steps(lang)
            val node = if (dialog) compose.onNode(isDialog()) else compose.onRoot()
            node.captureRoboImage(File(dir, "$name-$lang.png").path)
        }
    }
}
