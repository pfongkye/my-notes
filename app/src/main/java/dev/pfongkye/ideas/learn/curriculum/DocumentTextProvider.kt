package dev.pfongkye.ideas.learn.curriculum

/** A document whose text the ingestion step already extracted, offered as input for a proposal. */
data class DocumentSource(val id: String, val title: String)

/**
 * Where the text of a document comes from. The ingestion step (PDF, scan, URL, text) implements it later. This module
 * never extracts text itself: it only takes text that is already there.
 */
interface DocumentTextProvider {
    /** The documents of [profileId] that have extracted text. */
    suspend fun sources(profileId: String): List<DocumentSource>

    /** The extracted text of [sourceId], or null when it is gone or empty. */
    suspend fun text(profileId: String, sourceId: String): String?
}

/** Used until ingestion exists: no documents. The user pastes text instead. */
object NoDocumentTextProvider : DocumentTextProvider {
    override suspend fun sources(profileId: String): List<DocumentSource> = emptyList()

    override suspend fun text(profileId: String, sourceId: String): String? = null
}
