package dev.pfongkye.ideas.learn.ingest

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Answerer
import dev.pfongkye.ideas.ai.ImageReader
import dev.pfongkye.ideas.ai.ModelJson
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.profile.LearnerProfile
import dev.pfongkye.ideas.learn.settings.CloudAllowed
import dev.pfongkye.ideas.learn.settings.LearnAiDecision
import dev.pfongkye.ideas.learn.settings.LearnAiGate
import dev.pfongkye.ideas.learn.settings.LearnBlock
import dev.pfongkye.ideas.learn.settings.LearnStep
import java.io.File
import java.io.IOException

/** The two calls of `LearnAiGate` that ingestion needs. An interface so tests can script the answers. */
interface IngestAiGate {
    suspend fun decide(profileId: String, step: LearnStep): LearnAiDecision

    suspend fun acknowledgeFirstUse(profileId: String, provider: Provider)
}

class LearnIngestGate(private val gate: LearnAiGate) : IngestAiGate {
    override suspend fun decide(profileId: String, step: LearnStep) = gate.decide(profileId, step)

    override suspend fun acknowledgeFirstUse(profileId: String, provider: Provider) = gate.acknowledgeFirstUse(profileId, provider)
}

/** Builds the model clients once the gate allowed a step. [decision] is `UseDevice` or `UseCloud`. The integration step implements it. */
interface IngestModels {
    fun text(decision: LearnAiDecision): Answerer

    fun reader(decision: LearnAiDecision): ImageReader
}

/** Why a step was refused before anything ran. */
enum class IngestBlock {
    /** URL import is off for child profiles (R23.4). */
    CHILD_URL,

    /** The module privacy value says nothing leaves the phone, so no page is fetched. */
    PRIVACY_URL,
    NO_PROFILE,
    STEP_OFF,
    GLOBAL_SWITCH,
    MODULE_ON_DEVICE_ONLY,
    NEEDS_CONFIRMATION,
    MISSING_KEY,
    MISSING_MODEL,
    ;

    companion object {
        fun from(block: LearnBlock): IngestBlock = when (block) {
            LearnBlock.NO_PROFILE -> NO_PROFILE
            LearnBlock.STEP_OFF -> STEP_OFF
            LearnBlock.GLOBAL_SWITCH -> GLOBAL_SWITCH
            LearnBlock.MODULE_ON_DEVICE_ONLY -> MODULE_ON_DEVICE_ONLY
            LearnBlock.NEEDS_CONFIRMATION -> NEEDS_CONFIRMATION
            LearnBlock.MISSING_KEY -> MISSING_KEY
            LearnBlock.MISSING_MODEL -> MISSING_MODEL
        }
    }
}

enum class IngestError {
    EMPTY_TEXT,
    FILE_TOO_LARGE,
    READ_FAILED,
    NETWORK,
    URL_INVALID,
    URL_ROBOTS,
    URL_REDIRECT,
    URL_HTTP,
    URL_TYPE,
    URL_TOO_LARGE,
    GENERATION_FAILED,
    NOT_FOUND,
}

/** The result of one pipeline step. A step that needs the first-use dialog did not run and sent nothing. */
sealed interface Step<out T> {
    data class Done<T>(val value: T) : Step<T>

    data class NeedsFirstUse(val step: LearnStep, val provider: Provider, val model: String) : Step<Nothing>

    data class Blocked(val reason: IngestBlock) : Step<Nothing>

    data class Failed(val error: IngestError, val detail: String? = null) : Step<Nothing>
}

/** The preview of a source (R38.5). [summary] is null when the model was not available or failed, [summaryBlocked] says why. */
data class SourcePreview(
    val source: Source,
    val outline: List<OutlineEntry>,
    val passageCount: Int,
    val characters: Int,
    val summary: String?,
    val summaryBlocked: IngestBlock? = null,
)

/**
 * The ingestion pipeline: extract, clean, split, preview, generate (R38.4). Every model call asks [gate] first, so the
 * module privacy value applies (R26, R27): a blocked step returns [Step.Blocked] and nothing is sent.
 *
 * Persistence goes through [sources] and [cards], which the integration step maps to the Learn tables.
 */
class IngestService(
    private val gate: IngestAiGate,
    /** What the module privacy value of a profile allows. Fetching a page is refused unless it is [CloudAllowed.Yes]. */
    private val privacyOf: suspend (profileId: String) -> CloudAllowed,
    private val models: IngestModels,
    private val prompts: PromptLoader,
    private val sources: SourceStore,
    private val cards: DraftCardStore,
    private val urlFetcher: UrlFetcher,
    private val today: () -> String,
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { java.util.UUID.randomUUID().toString() },
) {
    // ---- inputs -------------------------------------------------------------------------------------------------

    /**
     * Fetches a page. Child profiles cannot import a URL, and neither can a profile whose privacy value keeps everything
     * on the phone (R38.3). Nothing is requested in those cases.
     */
    suspend fun importUrl(profile: LearnerProfile, url: String): Step<ExtractedDocument> {
        if (profile.kind == LearnerKind.CHILD) return Step.Blocked(IngestBlock.CHILD_URL)
        if (privacyOf(profile.id) !is CloudAllowed.Yes) return Step.Blocked(IngestBlock.PRIVACY_URL)
        return when (val result = urlFetcher.fetch(url)) {
            is UrlResult.Page -> Step.Done(Extractors.fromPage(result.finalUrl, result.page))
            is UrlResult.Failed -> Step.Failed(
                when (result.reason) {
                    UrlFailure.INVALID_URL -> IngestError.URL_INVALID
                    UrlFailure.DISALLOWED_BY_ROBOTS -> IngestError.URL_ROBOTS
                    UrlFailure.REDIRECT_REFUSED, UrlFailure.TOO_MANY_REDIRECTS -> IngestError.URL_REDIRECT
                    UrlFailure.HTTP_ERROR -> IngestError.URL_HTTP
                    UrlFailure.UNSUPPORTED_TYPE -> IngestError.URL_TYPE
                    UrlFailure.TOO_LARGE -> IngestError.URL_TOO_LARGE
                    UrlFailure.NETWORK -> IngestError.NETWORK
                    UrlFailure.EMPTY -> IngestError.EMPTY_TEXT
                },
                result.detail,
            )
        }
    }

    fun importText(text: String, title: String? = null): Step<ExtractedDocument> {
        val doc = Extractors.fromText(text, title)
        return if (doc.text.isBlank()) Step.Failed(IngestError.EMPTY_TEXT) else Step.Done(doc)
    }

    /**
     * A PDF. Pages with a text layer are used as they are. Scanned pages, and every page on Android 14 (no text layer),
     * go through the "Document reading" step, which needs the gate (R38.2).
     */
    suspend fun importPdf(profile: LearnerProfile, name: String, pages: PdfPages): Step<ExtractedDocument> {
        val pass = Extractors.pdfTextPass(pages)
        var reader: ImageReader? = null
        var maxScan = IngestLimits.MAX_PDF_PAGES
        if (pass.scanned.isNotEmpty()) {
            when (val access = access(profile, LearnStep.DOCUMENT_READING)) {
                is Step.Done -> {
                    reader = models.reader(access.value)
                    if (access.value is LearnAiDecision.UseDevice) maxScan = IngestLimits.MAX_SCAN_PAGES_ON_DEVICE
                }
                // A PDF with some text is still usable when the reading step is refused: the scanned pages are left out.
                is Step.Blocked -> if (pass.texts.isEmpty()) return access
                is Step.NeedsFirstUse -> return access
                is Step.Failed -> return access
            }
        }
        return guardedRead { Extractors.pdfDocument(name, pages, pass, reader, maxScan, profile.contentLanguage.tag) }
    }

    /** Images of a photo or a camera scan, in page order. */
    suspend fun importImages(profile: LearnerProfile, name: String, files: List<Pair<File, String>>): Step<ExtractedDocument> {
        if (files.isEmpty()) return Step.Failed(IngestError.EMPTY_TEXT)
        return when (val access = access(profile, LearnStep.DOCUMENT_READING)) {
            is Step.Done -> guardedRead { Extractors.imageDocument(name, files, models.reader(access.value), profile.contentLanguage.tag) }
            is Step.NeedsFirstUse -> access
            is Step.Blocked -> access
            is Step.Failed -> access
        }
    }

    private suspend fun guardedRead(block: suspend () -> ExtractedDocument): Step<ExtractedDocument> = try {
        val doc = block()
        if (doc.text.isBlank()) Step.Failed(IngestError.EMPTY_TEXT) else Step.Done(doc)
    } catch (e: ExtractionFailed) {
        Step.Failed(e.error)
    } catch (e: AiException) {
        Step.Failed(if (e is AiException.Network) IngestError.NETWORK else IngestError.READ_FAILED, e.message)
    } catch (e: IOException) {
        Step.Failed(IngestError.READ_FAILED)
    }

    // ---- source, licence, preview --------------------------------------------------------------------------------

    /** What the detector proposes for [doc]. The user confirms it with [setLicense]. */
    fun proposeLicense(doc: ExtractedDocument): LicenseProposal =
        LicenseDetector.detect(doc.uri.takeIf { doc.type == SourceType.URL }, doc.metadata)

    /** Stores the split text and a source row. The licence is unknown until the user confirms one. */
    suspend fun createSource(profile: LearnerProfile, doc: ExtractedDocument): Source {
        val url = doc.uri.takeIf { doc.type == SourceType.URL }
        val source = Source(
            id = newId(),
            profileId = profile.id,
            type = doc.type,
            title = doc.title,
            uri = doc.uri,
            license = SourceLicense.unknown(doc.title, url, today()),
            language = doc.language,
            status = SourceStatus.PREVIEW,
            createdAt = now(),
        )
        sources.put(source)
        sources.putPassages(source.id, PassageSplitter.split(doc.text))
        return source
    }

    /** Sets the licence the user chose or accepted. Rebuilds the attribution and both flags. */
    suspend fun setLicense(profile: LearnerProfile, sourceId: String, license: LicenseId, author: String? = null, changedNote: String? = null): Source? {
        val source = sources.get(profile.id, sourceId) ?: return null
        val url = source.uri.takeIf { source.type == SourceType.URL }
        val built = SourceLicense.build(
            license, source.title, url, source.license.retrievedOn,
            changedNote ?: source.license.changedNote, author ?: LicenseRules.defaultAuthor(url),
        )
        return source.copy(license = built).also { sources.put(it) }
    }

    /** The headings and a generated summary of the source, before any card is created (R38.5). */
    suspend fun preview(profile: LearnerProfile, sourceId: String): Step<SourcePreview> {
        val source = sources.get(profile.id, sourceId) ?: return Step.Failed(IngestError.NOT_FOUND)
        val passages = sources.passages(sourceId)
        val outline = PassageSplitter.outline(passages)
        val base = SourcePreview(source, outline, passages.size, passages.sumOf { it.text.length }, summary = null)
        return when (val access = access(profile, LearnStep.CARD_GENERATION)) {
            is Step.Done -> Step.Done(base.copy(summary = summarise(access.value, source, profile, outline, passages)))
            is Step.NeedsFirstUse -> access
            is Step.Blocked -> Step.Done(base.copy(summaryBlocked = access.reason))
            is Step.Failed -> access
        }
    }

    private suspend fun summarise(decision: LearnAiDecision, source: Source, profile: LearnerProfile, outline: List<OutlineEntry>, passages: List<Passage>): String? {
        val system = prompts.load(IngestPrompts.SUMMARY).render(mapOf("language" to languageOf(source, profile)))
        val user = buildString {
            append("Title: ").append(source.title).append("\n\nOutline:\n")
            outline.forEach { append("  ".repeat(it.level - 1)).append("- ").append(it.title).append('\n') }
            append("\nStart of each section:\n")
            passages.forEach { append("[").append(it.id.uppercase()).append("] ").append(it.text.take(SUMMARY_LEAD_CHARS).replace('\n', ' ')).append('\n') }
        }.take(SUMMARY_INPUT_CHARS)
        return try {
            val reply = models.text(decision).answer(system, user)
            ModelJson.extractObject(reply)?.get("summary")?.let { ModelJson.text(it) }?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: AiException) {
            null
        }
    }

    // ---- generation ---------------------------------------------------------------------------------------------

    /**
     * Generates pending cards for [sourceId]. On a failure the source gets status ERROR with a message and no card is
     * kept (R39.4). Call it again to retry. Cards already generated for the source are replaced.
     */
    suspend fun generate(profile: LearnerProfile, sourceId: String): Step<GenerationResult> {
        val source = sources.get(profile.id, sourceId) ?: return Step.Failed(IngestError.NOT_FOUND)
        val decision = when (val access = access(profile, LearnStep.CARD_GENERATION)) {
            is Step.Done -> access.value
            is Step.NeedsFirstUse -> return access
            is Step.Blocked -> return access
            is Step.Failed -> return access
        }
        sources.put(source.copy(status = SourceStatus.GENERATING, error = null))
        cards.deleteBySource(profile.id, sourceId)
        val generator = CardGenerator(models.text(decision), prompts, newId, now)
        val known = cards.knownPrompts(profile.id).map(TextMatch::promptKey).toSet()
        return try {
            val url = source.uri.takeIf { source.type == SourceType.URL }
            val result = generator.generate(
                profileId = profile.id,
                sourceId = sourceId,
                passages = sources.passages(sourceId),
                language = languageOf(source, profile),
                learnerLevel = profile.level,
                known = known,
                forbidCode = LicenseRules.forbidsCodeSamples(url),
            )
            cards.insertAll(result.cards)
            sources.put(source.copy(status = SourceStatus.READY, error = null, stats = result.stats))
            Step.Done(result)
        } catch (e: GenerationFailed) {
            sources.put(source.copy(status = SourceStatus.ERROR, error = e.message))
            Step.Failed(IngestError.GENERATION_FAILED, e.message)
        }
    }

    private fun languageOf(source: Source, profile: LearnerProfile) = source.language ?: profile.contentLanguage.tag

    // ---- the gate -----------------------------------------------------------------------------------------------

    private suspend fun access(profile: LearnerProfile, step: LearnStep): Step<LearnAiDecision> =
        when (val decision = gate.decide(profile.id, step)) {
            LearnAiDecision.UseDevice -> Step.Done(decision)
            is LearnAiDecision.UseCloud -> Step.Done(decision)
            is LearnAiDecision.NeedsFirstUse -> Step.NeedsFirstUse(step, decision.provider, decision.model)
            is LearnAiDecision.Blocked -> Step.Blocked(IngestBlock.from(decision.reason))
        }

    /** Records that the user accepted the first-cloud-use dialog. The step is then decided again by the caller. */
    suspend fun acknowledgeFirstUse(profile: LearnerProfile, provider: Provider) = gate.acknowledgeFirstUse(profile.id, provider)

    private companion object {
        const val SUMMARY_LEAD_CHARS = 300
        const val SUMMARY_INPUT_CHARS = 8_000
    }
}
