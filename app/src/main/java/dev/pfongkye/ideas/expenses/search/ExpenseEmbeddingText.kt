package dev.pfongkye.ideas.expenses.search

import dev.pfongkye.ideas.embedding.EmbeddingText

/**
 * The text that is embedded for a document, and its hash. [ExpenseDoc.text] already holds only words (title, category
 * name, note, receipt line names), so this only makes it short. A built in category is stored under its stable English
 * key, so the hash does not change when the app language does. The hash tells the runner that a source was edited.
 */
object ExpenseEmbeddingText {
    /** Longest text embedded for one document, in characters. A long receipt keeps its first lines. */
    const val MAX_CHARS = 1000

    fun of(doc: ExpenseDoc): String = doc.text.trim().let { if (it.length > MAX_CHARS) it.take(MAX_CHARS) else it }

    fun hash(doc: ExpenseDoc): String = EmbeddingText.hash(of(doc))
}
