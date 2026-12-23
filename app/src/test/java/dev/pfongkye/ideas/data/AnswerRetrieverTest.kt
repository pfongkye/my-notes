package dev.pfongkye.ideas.data

import dev.pfongkye.ideas.ai.AnswerSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerRetrieverTest {
    private fun hit(id: String, at: Long = 1) = SearchHit(id, at, 1, emptyList())
    private fun source(id: String) = AnswerSource(id, "t$id", "text $id")

    @Test
    fun onlySignificantWordsAreSearchedAndAQuestionIsNotOneAndQuery() {
        assertEquals(listOf("quel", "banc", "solaire"), AnswerRetriever.significantWords("Quel est le banc solaire ?"))
        assertTrue(AnswerRetriever.significantWords("a b c").isEmpty())
        assertEquals(AnswerRetriever.MAX_WORDS, AnswerRetriever.significantWords((1..30).joinToString(" ") { "word$it" }).size)
    }

    @Test
    fun cardsRankByHowManyWordsTheyHaveThenByDate() = runTest {
        val index = mapOf("banc" to listOf(hit("a", 1), hit("b", 5)), "solaire" to listOf(hit("b", 5), hit("c", 9)))
        val r = AnswerRetriever(keyword = { index[it].orEmpty() }, semantic = { _, _ -> null }, load = { source(it) })
        assertEquals(listOf("b", "c", "a"), r.retrieve("banc solaire", 10).map { it.id })
        assertEquals(listOf("b", "c"), r.retrieve("banc solaire", 2).map { it.id })
    }

    @Test
    fun meaningRankingIsUsedWhenReadyAndMissingCardsAreSkipped() = runTest {
        val r = AnswerRetriever(
            keyword = { listOf(hit("a")) },
            semantic = { _, _ -> listOf(hit("z"), hit("gone"), hit("a")) },
            load = { if (it == "gone") null else source(it) },
        )
        assertEquals(listOf("z", "a"), r.retrieve("banc solaire", 5).map { it.id })
    }

    @Test
    fun noWordAndNoMeaningFindsNothing() = runTest {
        val r = AnswerRetriever(keyword = { emptyList() }, semantic = { _, _ -> null }, load = { source(it) })
        assertTrue(r.retrieve("?", 5).isEmpty())
    }

    @Test
    fun aCardIsReadAsSummaryThenBody() {
        val card = CardEntity("id", " Titre ", " Résumé ", "Corps\n- a", CardStatus.INBOX, 1, 1, "", "p")
        val s = AnswerRetriever.sourceOf(card)
        assertEquals("Titre", s.title)
        assertEquals("Résumé\n\nCorps\n- a", s.text)
    }
}
