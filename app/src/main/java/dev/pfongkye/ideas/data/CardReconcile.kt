package dev.pfongkye.ideas.data

import dev.pfongkye.ideas.ai.IdeaDraft

/** What a new AI draft may change on a card that already exists. */
data class CardRefresh(
    val title: String,
    val summary: String,
    val bodyMd: String,
    val replaceTags: Boolean,
    val replaceQuestions: Boolean,
)

/**
 * Reconciles a fresh [draft] with an existing card, for example after a drawing was edited and
 * read again. Fields the user edited (R4.3, [CardEntity.userEditedFields]) are never overwritten;
 * every other field is regenerated. The card's status and creation time stay as they are.
 */
fun reconcileDraft(current: CardEntity, draft: IdeaDraft): CardRefresh {
    val edited = current.userEditedFields.split(',').filter { it.isNotBlank() }.toSet()
    return CardRefresh(
        title = if (CardField.TITLE in edited) current.title else draft.title,
        summary = if (CardField.SUMMARY in edited) current.summary else draft.summary,
        bodyMd = if (CardField.BODY in edited) current.bodyMd else draft.bodyMd,
        replaceTags = CardField.TAGS !in edited,
        replaceQuestions = CardField.QUESTIONS !in edited,
    )
}
