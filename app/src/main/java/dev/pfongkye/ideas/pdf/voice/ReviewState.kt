package dev.pfongkye.ideas.pdf.voice

/** Where a value from the saved details comes from: shown as `Mes informations › Paul › Date de naissance` instead of a quote. Holds names, never values. */
data class ProfileSource(val person: String, val field: String)

/**
 * One proposed value in the review sheet. [value] is the text to write, or the label of the chosen option for a choice,
 * whose index in [FillTarget.options] is [option]. [quote] is the words of the user it comes from, empty when the model gave none.
 * [flagged] is the "À vérifier" mark of [FillValidator.Status.NEEDS_CHECK]: the value was not found as said, or a weak match of a saved detail.
 * [source] is set when the value was copied from the saved details of the user: the sheet shows it instead of a quote.
 * [other] is the competing proposal for the same target (a spoken value over a saved one, or the reverse): [ReviewAction.UseOther] swaps them.
 */
data class ReviewItem(
    val target: FillTarget,
    val value: String,
    val option: Int?,
    val quote: String,
    val flagged: Boolean,
    val accepted: Boolean,
    val source: ProfileSource? = null,
    val other: ReviewItem? = null,
) {
    val id: String get() = target.id
    val page: Int get() = target.page
    val label: String get() = target.label
}

sealed interface ReviewAction {
    /** Accept a skipped item, or skip an accepted one. */
    data class Toggle(val id: String) : ReviewAction

    /** The user changed the value. For a choice, [option] is the index of the picked option. An edited item is accepted and no longer flagged. */
    data class Edit(val id: String, val value: String, val option: Int? = null) : ReviewAction

    /** Puts the competing proposal of the item in its place (accepted), and keeps the current one as the competing one. */
    data class UseOther(val id: String) : ReviewAction

    /** "Tout appliquer": every unflagged item is accepted. A flagged item stays as the user left it: only a tap or an edit accepts it. */
    data object AcceptAll : ReviewAction
}

/**
 * The state of the review sheet. Pure: [reduce] returns a new state, so the rules are tested on the JVM.
 * Only accepted items are applied. Items flagged "À vérifier" start skipped.
 */
data class ReviewState(val items: List<ReviewItem>) {
    val accepted: List<ReviewItem> get() = items.filter { it.accepted }
    val acceptedCount: Int get() = items.count { it.accepted }

    /** The items per page (0 based), in page order. */
    val byPage: List<Pair<Int, List<ReviewItem>>> get() = items.groupBy { it.page }.toList().sortedBy { it.first }

    fun reduce(action: ReviewAction): ReviewState = when (action) {
        is ReviewAction.Toggle -> update(action.id) { it.copy(accepted = !it.accepted) }
        is ReviewAction.Edit -> update(action.id) { edit(it, action) }
        is ReviewAction.UseOther -> update(action.id) { item ->
            item.other?.copy(accepted = true, other = item.copy(other = null)) ?: item
        }
        ReviewAction.AcceptAll -> copy(items = items.map { it.copy(accepted = it.accepted || !it.flagged) })
    }

    private fun edit(item: ReviewItem, action: ReviewAction.Edit): ReviewItem {
        val value = action.value.trim()
        if (value.isEmpty()) return item
        if (item.target.kind == TargetKind.TEXT) return item.copy(value = value, accepted = true, flagged = false, source = null)
        val index = action.option ?: return item
        val option = item.target.options.getOrNull(index) ?: return item
        return item.copy(value = option.label, option = index, accepted = true, flagged = false, source = null)
    }

    private fun update(id: String, change: (ReviewItem) -> ReviewItem): ReviewState =
        copy(items = items.map { if (it.id == id) change(it) else it })

    companion object {
        /**
         * Saved-detail proposals ([saved]) and spoken ones together. A target proposed by both takes the spoken value, which the
         * user said on purpose (a correction), with the saved one as the competing proposal ([ReviewAction.UseOther]). A spoken
         * value flagged "À vérifier" does not replace a saved one: it would start skipped and leave the field empty.
         */
        fun merge(saved: List<ReviewItem>, spoken: List<ReviewItem>): ReviewState {
            val byTarget = spoken.associateBy { it.id }
            val kept = saved.map { s ->
                val said = byTarget[s.id]
                when {
                    said == null -> s
                    said.flagged -> s.copy(other = said)
                    else -> said.copy(other = s)
                }
            }
            val savedIds = saved.map { it.id }.toSet()
            return ReviewState(kept + spoken.filter { it.id !in savedIds })
        }

        /** The review of [fills]: everything on except the values flagged "À vérifier". */
        fun of(fills: List<FillValidator.Fill>): ReviewState = ReviewState(
            fills.map {
                val flagged = it.status == FillValidator.Status.NEEDS_CHECK
                ReviewItem(it.target, it.value, it.option, it.quote, flagged, accepted = !flagged)
            },
        )
    }
}
