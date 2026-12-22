package dev.pfongkye.ideas.capture

import dev.pfongkye.ideas.data.ImportCandidate
import dev.pfongkye.ideas.data.MediaFiles
import dev.pfongkye.ideas.data.MediaKind

/** What the share receiver does with an incoming share. */
enum class ShareRoute {
    /** Import into Notes as before, without asking. */
    NOTES,

    /** One PDF was shared and the forms module is on: ask Notes or Forms. The answer is not remembered. */
    ASK_NOTES_OR_FORMS,
}

object ShareRouting {
    /**
     * Only a single shared PDF with the forms module switched on triggers the question. Several items, other
     * types, or the module being off all keep the import into Notes exactly as it was.
     */
    fun decide(formsModuleEnabled: Boolean, candidates: List<ImportCandidate<*>>): ShareRoute {
        val singlePdf = candidates.size == 1 && MediaFiles.kindOf(candidates[0].mimeType) == MediaKind.PDF
        return if (formsModuleEnabled && singlePdf) ShareRoute.ASK_NOTES_OR_FORMS else ShareRoute.NOTES
    }
}
