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

/** [type] is a CaptureType name. */
data class CardSourceRow(val cardId: String, val type: String, val imagePath: String?)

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
            "AND card.createdAt >= :from AND card.createdAt <= :to " +
            "AND ${CardVisibility.VISIBLE_SQL}",
    )
    abstract suspend fun search(
        match: String,
        anyStatus: Int,
        statuses: List<String>,
        tagCount: Int,
        tagIds: List<Long>,
        from: Long,
        to: Long,
        includeHidden: Int,
        archivedChosen: Int,
    ): List<SearchRow>

    /** Cards matching only the filters, newest first. For an empty query. */
    @Query(
        "SELECT card.id AS cardId, card.createdAt AS createdAt FROM card WHERE " +
            "(:anyStatus = 1 OR card.status IN (:statuses)) " +
            "AND (:tagCount = 0 OR (SELECT COUNT(DISTINCT tagId) FROM card_tag WHERE cardId = card.id AND tagId IN (:tagIds)) = :tagCount) " +
            "AND card.createdAt >= :from AND card.createdAt <= :to AND ${CardVisibility.VISIBLE_SQL} " +
            "ORDER BY card.createdAt DESC, card.id",
    )
    abstract suspend fun filterOnly(
        anyStatus: Int,
        statuses: List<String>,
        tagCount: Int,
        tagIds: List<Long>,
        from: Long,
        to: Long,
        includeHidden: Int,
        archivedChosen: Int,
    ): List<CardIdAndDate>

    /**
     * One row per capture of a card whose type is in [types] and image of that capture (null path when it
     * has none), to decide the source type. Other capture types are left out in SQL.
     */
    @Query(
        "SELECT cc.cardId AS cardId, c.type AS type, m.relativePath AS imagePath FROM card_capture cc " +
            "JOIN capture c ON c.id = cc.captureId LEFT JOIN media m ON m.captureId = c.id AND m.kind = 'IMAGE' " +
            "WHERE c.type IN (:types)",
    )
    abstract suspend fun sourceRows(types: List<String>): List<CardSourceRow>

    /** Cards without any capture. */
    @Query("SELECT id FROM card WHERE id NOT IN (SELECT cardId FROM card_capture)")
    abstract suspend fun cardsWithoutCapture(): List<String>

    /**
     * A value that changes whenever the index or the cards do (Room re-emits on every write to these
     * tables), without loading any card. The search runs again on each emission.
     */
    @Query("SELECT (SELECT COUNT(*) FROM search_index) + (SELECT COUNT(*) FROM card)")
    abstract fun observeChanges(): Flow<Int>

    /** Every tag in use with its number of cards, most used first, for the tag picker. */
    @Query(
        "SELECT tag.id AS id, tag.name AS name, COUNT(card_tag.cardId) AS cards FROM tag " +
            "JOIN card_tag ON card_tag.tagId = tag.id GROUP BY tag.id ORDER BY cards DESC, tag.name",
    )
    abstract fun observeTagCounts(): Flow<List<TagCount>>
}
