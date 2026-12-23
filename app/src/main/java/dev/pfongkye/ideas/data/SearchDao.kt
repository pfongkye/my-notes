package dev.pfongkye.ideas.data

import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** A card that matched, with the folded text of each column so the match can be ranked and labelled. */
data class SearchRow(
    val cardId: String,
    val createdAt: Long,
    val title: String,
    val tags: String,
    val summary: String,
    val body: String,
    val questions: String,
    val transcript: String,
    val imageText: String,
    val diagram: String,
)

data class CardIdAndDate(val cardId: String, val createdAt: Long)

data class TagCount(val id: Long, val name: String, val cards: Int)

/**
 * Search queries. The optional filters share one shape: a flag says whether the filter applies, the list
 * or bound holds its value (an empty list is a valid, never matching, SQL list that the flag turns off).
 */
@Dao
abstract class SearchDao {
    /** Cards matching [match] (a [SearchQuery.toMatch] string) and the filters, unordered. */
    @Query(
        "SELECT search_index.cardId AS cardId, card.createdAt AS createdAt, search_index.title AS title, " +
            "search_index.tags AS tags, search_index.summary AS summary, search_index.body AS body, " +
            "search_index.questions AS questions, search_index.transcript AS transcript, " +
            "search_index.imageText AS imageText, search_index.diagram AS diagram " +
            "FROM search_index JOIN card ON card.id = search_index.cardId " +
            "WHERE search_index MATCH :match " +
            "AND (:anyStatus = 1 OR card.status IN (:statuses)) " +
            "AND (:tagCount = 0 OR (SELECT COUNT(DISTINCT tagId) FROM card_tag WHERE cardId = card.id AND tagId IN (:tagIds)) = :tagCount) " +
            "AND (:anySource = 1 OR EXISTS (SELECT 1 FROM card_capture cc JOIN capture c ON c.id = cc.captureId " +
            "WHERE cc.cardId = card.id AND c.type IN (:sources))) " +
            "AND card.createdAt >= :from AND card.createdAt <= :to",
    )
    abstract suspend fun search(
        match: String,
        anyStatus: Int,
        statuses: List<String>,
        tagCount: Int,
        tagIds: List<Long>,
        anySource: Int,
        sources: List<String>,
        from: Long,
        to: Long,
    ): List<SearchRow>

    /** Cards matching only the filters, newest first. For an empty query. */
    @Query(
        "SELECT card.id AS cardId, card.createdAt AS createdAt FROM card WHERE " +
            "(:anyStatus = 1 OR card.status IN (:statuses)) " +
            "AND (:tagCount = 0 OR (SELECT COUNT(DISTINCT tagId) FROM card_tag WHERE cardId = card.id AND tagId IN (:tagIds)) = :tagCount) " +
            "AND (:anySource = 1 OR EXISTS (SELECT 1 FROM card_capture cc JOIN capture c ON c.id = cc.captureId " +
            "WHERE cc.cardId = card.id AND c.type IN (:sources))) " +
            "AND card.createdAt >= :from AND card.createdAt <= :to ORDER BY card.createdAt DESC, card.id",
    )
    abstract suspend fun filterOnly(
        anyStatus: Int,
        statuses: List<String>,
        tagCount: Int,
        tagIds: List<Long>,
        anySource: Int,
        sources: List<String>,
        from: Long,
        to: Long,
    ): List<CardIdAndDate>

    /** Every tag in use with its number of cards, most used first, for the tag picker. */
    @Query(
        "SELECT tag.id AS id, tag.name AS name, COUNT(card_tag.cardId) AS cards FROM tag " +
            "JOIN card_tag ON card_tag.tagId = tag.id GROUP BY tag.id ORDER BY cards DESC, tag.name",
    )
    abstract fun observeTagCounts(): Flow<List<TagCount>>
}
