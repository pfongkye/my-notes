package dev.pfongkye.ideas.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction

/**
 * The vector of one card, made by one model. One row per card, so a library holds the vectors of one model at a time:
 * a row whose [modelId] is not the current model is ignored by search and replaced when the card is embedded again.
 * Deleting the card deletes its row. A row with [dim] 0 and no bytes means "this card has no text to embed" and
 * stops it from being tried again until its text changes.
 *
 * [vector] is the L2-normalised float32 vector, little endian (see `VectorCodec`). [textHash] is the SHA-256 of the
 * text that was embedded (see `EmbeddingText`), so an edit, a merge or a "Relire" is found by comparing hashes.
 * Derived data: it can always be rebuilt from the cards.
 */
@Entity(
    tableName = "embedding",
    foreignKeys = [
        ForeignKey(entity = CardEntity::class, parentColumns = ["id"], childColumns = ["card_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("model_id")],
)
class EmbeddingEntity(
    @PrimaryKey @ColumnInfo(name = "card_id") val cardId: String,
    @ColumnInfo(name = "model_id") val modelId: String,
    val dim: Int,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val vector: ByteArray,
    @ColumnInfo(name = "text_hash") val textHash: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

class EmbeddingHash(val cardId: String, val textHash: String)

class EmbeddingVector(val cardId: String, val dim: Int, val vector: ByteArray)

@Dao
abstract class EmbeddingDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun put(row: EmbeddingEntity)

    @Query("SELECT COUNT(*) FROM card WHERE id = :cardId")
    protected abstract suspend fun cardCount(cardId: String): Int

    /** Saves the rows of the cards that still exist: a card deleted while its text was being embedded is skipped. */
    @Transaction
    open suspend fun putAll(rows: List<EmbeddingEntity>): Int {
        var saved = 0
        for (row in rows) {
            if (cardCount(row.cardId) == 0) continue
            put(row)
            saved++
        }
        return saved
    }

    /** The hash stored for each card embedded with [modelId]. Other models' rows are not listed: they count as missing. */
    @Query("SELECT card_id AS cardId, text_hash AS textHash FROM embedding WHERE model_id = :modelId")
    abstract suspend fun hashes(modelId: String): List<EmbeddingHash>

    @Query("SELECT id FROM card ORDER BY createdAt, id")
    abstract suspend fun cardIds(): List<String>

    /** Cards without a row of [modelId]. The cheap start check: it cannot see an edited text, the worker's hash check does. */
    @Query("SELECT COUNT(*) FROM card WHERE id NOT IN (SELECT card_id FROM embedding WHERE model_id = :modelId)")
    abstract suspend fun countMissing(modelId: String): Int

    @Query("SELECT COUNT(*) FROM card")
    abstract suspend fun countCards(): Int

    /** Rows of [modelId], with or without a vector: the cards the model has been through. */
    @Query("SELECT COUNT(*) FROM embedding WHERE model_id = :modelId")
    abstract suspend fun countDone(modelId: String): Int

    /** The vectors search can use: [modelId] only, and no "no text" marker. */
    @Query("SELECT card_id AS cardId, dim, vector FROM embedding WHERE model_id = :modelId AND dim > 0")
    abstract suspend fun vectors(modelId: String): List<EmbeddingVector>

    @Query("SELECT DISTINCT model_id FROM embedding")
    abstract suspend fun modelIds(): List<String>
}

enum class LinkKind { RELATED, MERGED_FROM }

enum class LinkState { SUGGESTED, ACCEPTED, DISMISSED }

/**
 * A relation between two cards: [LinkKind.RELATED] is a choice of the user (accepted, or dismissed so that the pair is
 * never suggested again), [LinkKind.MERGED_FROM] says the "from" card was made from the "to" card.
 *
 * Only `from_card_id` is a foreign key: deleting the "from" card deletes the link. `to_card_id` is not, because a
 * MERGED_FROM link points to a card that no longer exists (the absorbed one), and a foreign key would delete the
 * record at the moment it is written. Links of a deleted card are removed by `CardDao.deleteCard`, which is the only
 * place a card is deleted. Links are never indexed: they do not change what a search finds.
 */
@Entity(
    tableName = "link",
    foreignKeys = [
        ForeignKey(entity = CardEntity::class, parentColumns = ["id"], childColumns = ["from_card_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [
        Index("from_card_id"),
        Index("to_card_id"),
        Index(value = ["from_card_id", "to_card_id", "kind"], unique = true),
    ],
)
data class LinkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "from_card_id") val fromCardId: String,
    @ColumnInfo(name = "to_card_id") val toCardId: String,
    val kind: LinkKind,
    val state: LinkState,
)

@Dao
interface LinkDao {
    /** Adds the link unless the same pair and kind exists. Returns the new id, or -1 when it existed. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(link: LinkEntity): Long

    @Query("UPDATE link SET state = :state WHERE id = :id")
    suspend fun setState(id: Long, state: LinkState)

    @Query("SELECT * FROM link WHERE from_card_id = :cardId OR to_card_id = :cardId ORDER BY id")
    suspend fun linksOf(cardId: String): List<LinkEntity>

    @Query("SELECT * FROM link WHERE state = :state ORDER BY id")
    suspend fun withState(state: LinkState): List<LinkEntity>

    @Query("DELETE FROM link WHERE id = :id")
    suspend fun delete(id: Long)
}
