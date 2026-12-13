package dev.pfongkye.ideas.ui

import dev.pfongkye.ideas.R

/** Result of importing picked files into the library. */
enum class ImportOutcome { SAVED, SAVED_SOME_SKIPPED, FAILED }

internal fun importOutcomeText(outcome: ImportOutcome): Int = when (outcome) {
    ImportOutcome.SAVED -> R.string.import_saved
    ImportOutcome.SAVED_SOME_SKIPPED -> R.string.import_saved_some_skipped
    ImportOutcome.FAILED -> R.string.import_failed
}
