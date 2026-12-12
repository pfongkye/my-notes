package dev.pfongkye.ideas.ui

import dev.pfongkye.ideas.data.CardField

/** The text the user sees while editing a card. Tags and questions are plain text fields. */
data class CardEditForm(
    val title: String,
    val summary: String,
    val body: String,
    val tags: String,
    val questions: String,
)

/** "a, b,, A" becomes [a, b]. Blank entries and case-insensitive duplicates are dropped. */
fun parseTags(text: String): List<String> =
    text.split(',', '\n')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase() }

/** One question per line. Blank lines are dropped. */
fun parseQuestions(text: String): List<String> =
    text.lines().map { it.trim() }.filter { it.isNotEmpty() }

fun tagsToText(tags: List<String>): String = tags.joinToString(", ")

fun questionsToText(questions: List<String>): String = questions.joinToString("\n")

/** Names (see [CardField]) of the fields that differ between [original] and [edited]. */
fun changedFields(original: CardEditForm, edited: CardEditForm): Set<String> = buildSet {
    if (edited.title != original.title) add(CardField.TITLE)
    if (edited.summary != original.summary) add(CardField.SUMMARY)
    if (edited.body != original.body) add(CardField.BODY)
    if (parseTags(edited.tags) != parseTags(original.tags)) add(CardField.TAGS)
    if (parseQuestions(edited.questions) != parseQuestions(original.questions)) add(CardField.QUESTIONS)
}
