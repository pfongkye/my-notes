package dev.pfongkye.ideas.ui

import dev.pfongkye.ideas.learn.curriculum.Difficulty
import dev.pfongkye.ideas.learn.ingest.Citation
import dev.pfongkye.ideas.learn.ingest.DraftCard
import dev.pfongkye.ideas.learn.ingest.DraftType
import dev.pfongkye.ideas.learn.ingest.GenerationStats
import dev.pfongkye.ideas.learn.ingest.IngestStage
import dev.pfongkye.ideas.learn.ingest.IngestUiState
import dev.pfongkye.ideas.learn.ingest.LicenseDetector
import dev.pfongkye.ideas.learn.ingest.LicenseId
import dev.pfongkye.ideas.learn.ingest.OutlineEntry
import dev.pfongkye.ideas.learn.ingest.Source
import dev.pfongkye.ideas.learn.ingest.SourceLicense
import dev.pfongkye.ideas.learn.ingest.SourcePreview
import dev.pfongkye.ideas.learn.ingest.SourceStatus
import dev.pfongkye.ideas.learn.ingest.SourceType

/** Invented sample content for the ingestion screens. No third-party text is used. */
object IngestSamples {
    private const val URL = "https://en.wikipedia.org/wiki/Photosynthesis"

    val source = Source(
        "s1", "p1", SourceType.URL, "Photosynthesis", URL,
        SourceLicense.build(LicenseId.CC_BY_SA_4_0, "Photosynthesis", URL, "2027-01-01", author = "Wikipedia contributors"),
        "en", SourceStatus.READY, stats = GenerationStats(droppedNoCitation = 2, droppedDuplicate = 1, droppedInvalid = 1),
    )

    val unknownSource = source.copy(license = SourceLicense.unknown("Photosynthesis", URL, "2027-01-01"), status = SourceStatus.PREVIEW)

    val cards = listOf(
        DraftCard(
            "c1", "p1", "s1", DraftType.CLOZE, Difficulty.RECALL, "The green pigment that absorbs sunlight in leaves is [...].", "chlorophyll",
            citation = Citation("p1", "The green pigment chlorophyll absorbs sunlight in the leaves."),
        ),
        DraftCard(
            "c2", "p1", "s1", DraftType.MULTIPLE_CHOICE, Difficulty.RECOGNITION, "What does photosynthesis release as a by-product?", "Oxygen",
            choices = listOf("Oxygen", "Nitrogen", "Methane", "Helium"),
            citation = Citation("p3", "Photosynthesis releases oxygen as a by-product."),
        ),
        DraftCard(
            "c3", "p1", "s1", DraftType.SCENARIO, Difficulty.APPLY, "A plant sits in a sealed dark box for a week. Which input is missing?", "Light",
            citation = Citation("p1", "Plants make sugar from light."),
        ),
    )

    private val outline = listOf(OutlineEntry(1, "Photosynthesis", 1), OutlineEntry(2, "Inputs", 1), OutlineEntry(2, "Outputs", 1))

    fun preview(source: Source = this.source, summary: String? = "The source explains how plants turn light, water and carbon dioxide into sugar and oxygen.") =
        SourcePreview(source, outline, 3, 1840, summary)

    val add = IngestUiState()
    val addChild = IngestUiState(childProfile = true, message = dev.pfongkye.ideas.learn.ingest.IngestMessage.Blocked(dev.pfongkye.ideas.learn.ingest.IngestBlock.CHILD_URL))
    val previewState = IngestUiState(
        stage = IngestStage.PREVIEW, source = unknownSource, preview = preview(unknownSource),
        proposal = LicenseDetector.detect(URL),
    )
    val review = IngestUiState(stage = IngestStage.REVIEW, source = source, drafts = cards)
    val reviewChild = review.copy(childProfile = true, message = dev.pfongkye.ideas.learn.ingest.IngestMessage.ParentNeeded)

}
