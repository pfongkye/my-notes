package dev.pfongkye.ideas.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * The search index: one row per card, one column per kind of text, so a match can be ranked and
 * labelled by where it was found. Text is Markdown-stripped and folded (see [SearchText]).
 * Never write to this table directly: [SearchIndexDao.reindexCard] and [SearchIndexSql] are the only writers.
 */
@Fts4(tokenizer = FtsOptions.TOKENIZER_UNICODE61, tokenizerArgs = ["remove_diacritics=2"], notIndexed = ["cardId"])
@Entity(tableName = "search_index")
data class SearchIndexEntity(
    val cardId: String,
    val title: String,
    val tags: String,
    val summary: String,
    val body: String,
    val questions: String,
    val transcript: String,
    val imageText: String,
    val diagram: String,
)

/** The original text of a card, as stored, before it is stripped and folded. */
data class CardSources(
    val cardId: String,
    val title: String,
    val tags: List<String>,
    val summary: String,
    val body: String,
    val questions: List<String>,
    val transcript: String,
    val imageText: String,
    val diagram: String,
) {
    fun toIndexRow() = SearchIndexEntity(
        cardId = cardId,
        title = SearchText.indexed(title),
        tags = SearchText.indexed(tags.joinToString(" ")),
        summary = SearchText.indexed(summary),
        body = SearchText.indexed(body),
        questions = SearchText.indexed(questions.joinToString("\n")),
        transcript = SearchText.indexed(transcript),
        imageText = SearchText.indexed(imageText),
        diagram = SearchText.indexed(diagram),
    )
}

/** Which kind of text of a card a search matched. */
enum class MatchField { TITLE, TAG, NOTE, TRANSCRIPT, IMAGE_TEXT, DIAGRAM }

/**
 * Keeps [SearchIndexEntity] in step with the card data. [reindexCard] rebuilds the whole row of a card
 * from the tables, so it is idempotent and any writer can call it inside its own transaction. Every
 * writer of card text, tags, questions or extractions in [CardDao] and [CaptureDao] calls it.
 */
@Dao
abstract class SearchIndexDao {
    @Query("SELECT * FROM card WHERE id = :cardId")
    protected abstract suspend fun indexCard(cardId: String): CardEntity?

    @Query(
        "SELECT tag.name FROM tag JOIN card_tag ON tag.id = card_tag.tagId WHERE card_tag.cardId = :cardId ORDER BY tag.name",
    )
    protected abstract suspend fun indexTags(cardId: String): List<String>

    @Query("SELECT text FROM question WHERE cardId = :cardId ORDER BY position")
    protected abstract suspend fun indexQuestions(cardId: String): List<String>

    /** Current readings only: OCR_PREVIOUS and DIAGRAM_PREVIOUS are the text a re-read replaces. */
    @Query(
        "SELECT e.* FROM extraction e JOIN card_capture cc ON cc.captureId = e.captureId WHERE cc.cardId = :cardId " +
            "AND e.kind IN ('TRANSCRIPT', 'OCR', 'DIAGRAM') ORDER BY e.createdAt, e.id",
    )
    protected abstract suspend fun indexExtractions(cardId: String): List<ExtractionEntity>

    @Query("SELECT cardId FROM card_capture WHERE captureId = :captureId")
    abstract suspend fun cardIdsOfCapture(captureId: String): List<String>

    @Query("SELECT cc.cardId FROM card_capture cc JOIN media m ON m.captureId = cc.captureId WHERE m.id = :mediaId")
    abstract suspend fun cardIdsOfMedia(mediaId: String): List<String>

    @Insert
    protected abstract suspend fun insertIndexRow(row: SearchIndexEntity)

    @Query("DELETE FROM search_index WHERE cardId = :cardId")
    protected abstract suspend fun deleteIndexRow(cardId: String)

    /** The text of a card as stored, or null when the card does not exist. */
    open suspend fun sourcesOf(cardId: String): CardSources? {
        val card = indexCard(cardId) ?: return null
        val extractions = indexExtractions(cardId)

        fun joined(kind: ExtractionKind) =
            extractions.filter { it.kind == kind && it.text.isNotBlank() }.joinToString("\n") { it.text }
        return CardSources(
            cardId = card.id,
            title = card.title,
            tags = indexTags(cardId),
            summary = card.summary,
            body = card.bodyMd,
            questions = indexQuestions(cardId),
            transcript = joined(ExtractionKind.TRANSCRIPT),
            imageText = joined(ExtractionKind.OCR),
            diagram = joined(ExtractionKind.DIAGRAM),
        )
    }

    /** Rebuilds the index row of a card, or removes it when the card is gone. */
    @Transaction
    open suspend fun reindexCard(cardId: String) {
        deleteIndexRow(cardId)
        val sources = sourcesOf(cardId) ?: return
        insertIndexRow(sources.toIndexRow())
    }

    @Transaction
    open suspend fun reindexCards(cardIds: Collection<String>) {
        cardIds.forEach { reindexCard(it) }
    }

    @Transaction
    open suspend fun reindexCardsOfCapture(captureId: String) = reindexCards(cardIdsOfCapture(captureId))

    @Transaction
    open suspend fun reindexCardsOfMedia(mediaId: String) = reindexCards(cardIdsOfMedia(mediaId))

    @Transaction
    open suspend fun removeFromIndex(cardId: String) = deleteIndexRow(cardId)
}

/**
 * Whole-index operations on a raw database: the 3 to 4 migration, [SearchRepository.rebuildIndex] and the
 * consistency check. Raw SQL is used because the migration runs before Room has a DAO, and one pass over
 * every table is much cheaper than a query per card.
 */
object SearchIndexSql {
    const val CREATE_TABLE =
        "CREATE VIRTUAL TABLE IF NOT EXISTS `search_index` USING FTS4(`cardId` TEXT NOT NULL, `title` TEXT NOT NULL, " +
            "`tags` TEXT NOT NULL, `summary` TEXT NOT NULL, `body` TEXT NOT NULL, `questions` TEXT NOT NULL, " +
            "`transcript` TEXT NOT NULL, `imageText` TEXT NOT NULL, `diagram` TEXT NOT NULL, " +
            "tokenize=unicode61 `remove_diacritics=2`, notindexed=`cardId`)"

    /** Empties the index and indexes every card. Returns the number of cards indexed. */
    fun rebuild(db: SupportSQLiteDatabase): Int {
        db.execSQL("DELETE FROM search_index")
        val tags = HashMap<String, MutableList<String>>()
        db.query("SELECT card_tag.cardId, tag.name FROM card_tag JOIN tag ON tag.id = card_tag.tagId ORDER BY tag.name").use {
            while (it.moveToNext()) tags.getOrPut(it.getString(0)) { mutableListOf() } += it.getString(1)
        }
        val questions = HashMap<String, MutableList<String>>()
        db.query("SELECT cardId, text FROM question ORDER BY cardId, position").use {
            while (it.moveToNext()) questions.getOrPut(it.getString(0)) { mutableListOf() } += it.getString(1)
        }
        val readings = HashMap<String, MutableMap<String, MutableList<String>>>()
        db.query(
            "SELECT cc.cardId, e.kind, e.text FROM extraction e JOIN card_capture cc ON cc.captureId = e.captureId " +
                "WHERE e.kind IN ('TRANSCRIPT', 'OCR', 'DIAGRAM') ORDER BY e.createdAt, e.id",
        ).use {
            while (it.moveToNext()) {
                val text = it.getString(2)
                if (text.isNotBlank()) {
                    readings.getOrPut(it.getString(0)) { mutableMapOf() }.getOrPut(it.getString(1)) { mutableListOf() } += text
                }
            }
        }
        val insert = db.compileStatement(
            "INSERT INTO search_index (cardId, title, tags, summary, body, questions, transcript, imageText, diagram) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
        )
        var count = 0
        try {
            db.query("SELECT id, title, summary, bodyMd FROM card").use {
                while (it.moveToNext()) {
                    val id = it.getString(0)
                    val mine = readings[id].orEmpty()
                    val row = CardSources(
                        cardId = id,
                        title = it.getString(1),
                        tags = tags[id].orEmpty(),
                        summary = it.getString(2),
                        body = it.getString(3),
                        questions = questions[id].orEmpty(),
                        transcript = mine["TRANSCRIPT"].orEmpty().joinToString("\n"),
                        imageText = mine["OCR"].orEmpty().joinToString("\n"),
                        diagram = mine["DIAGRAM"].orEmpty().joinToString("\n"),
                    ).toIndexRow()
                    insert.clearBindings()
                    listOf(
                        row.cardId, row.title, row.tags, row.summary, row.body,
                        row.questions, row.transcript, row.imageText, row.diagram,
                    ).forEachIndexed { index, value -> insert.bindString(index + 1, value) }
                    insert.executeInsert()
                    count++
                }
            }
        } finally {
            insert.close()
        }
        return count
    }

    /**
     * True when the index holds exactly one row for each card: same count, no card missing, no row of
     * a deleted card. A cheap check of the ids. It cannot see stale text, which only a writer that
     * skips [SearchIndexDao.reindexCard] could cause; tests cover every writer.
     */
    fun isConsistent(db: SupportSQLiteDatabase): Boolean {
        fun count(sql: String) = db.query(sql).use { if (it.moveToFirst()) it.getLong(0) else -1L }
        val cards = count("SELECT COUNT(*) FROM card")
        val rows = count("SELECT COUNT(*) FROM search_index")
        if (cards != rows) return false
        return count("SELECT COUNT(*) FROM card WHERE id NOT IN (SELECT cardId FROM search_index)") == 0L &&
            count("SELECT COUNT(*) FROM search_index WHERE cardId NOT IN (SELECT id FROM card)") == 0L
    }
}
