package dev.pfongkye.ideas.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/** What a row of `expense_embedding` is about. Stored as text. */
enum class EmbeddingKind { EXPENSE, PRODUCT, BANK }

/**
 * The vector of one expense, one receipt product or one pending bank draft, made by one model. Same rules as
 * [EmbeddingEntity] (one row per source, so one model at a time, [dim] 0 means "no text", hash of the embedded text),
 * with two differences. The key is the pair ([kind], [refId]) because three tables feed it, so there is no foreign key
 * and a row of a deleted source is removed by the runner's orphan sweep and ignored by every query meanwhile. And the
 * text is never the amount or the date: those stay fields used for filters. Derived data, rebuilt from the module.
 */
@Entity(
    tableName = "expense_embedding",
    primaryKeys = ["kind", "ref_id"],
    indices = [Index("model_id")],
)
class ExpenseEmbeddingEntity(
    val kind: EmbeddingKind,
    @ColumnInfo(name = "ref_id") val refId: Long,
    @ColumnInfo(name = "model_id") val modelId: String,
    val dim: Int,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val vector: ByteArray,
    @ColumnInfo(name = "text_hash") val textHash: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

class ExpenseEmbeddingHash(val kind: EmbeddingKind, val refId: Long, val textHash: String)

/** A row whose source exists. Products count only while a receipt line points at them, drafts only while pending. */
private const val LIVE = "((kind = 'EXPENSE' AND ref_id IN (SELECT id FROM expense))" +
    " OR (kind = 'PRODUCT' AND ref_id IN (SELECT product_id FROM receipt_line WHERE product_id IS NOT NULL))" +
    " OR (kind = 'BANK' AND ref_id IN (SELECT id FROM bank_transaction WHERE state = 'PENDING')))"

@Dao
abstract class ExpenseEmbeddingDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun putAll(rows: List<ExpenseEmbeddingEntity>)

    /** The hash stored for each source embedded with [modelId]. Other models' rows are not listed: they count as missing. */
    @Query("SELECT kind, ref_id AS refId, text_hash AS textHash FROM expense_embedding WHERE model_id = :modelId")
    abstract suspend fun hashes(modelId: String): List<ExpenseEmbeddingHash>

    /**
     * The vectors search can use: [modelId] only, no "no text" marker, and only rows whose source still exists. The key
     * is `KIND:id`, the form `VectorSearch` takes as a card id.
     */
    @Query("SELECT kind || ':' || ref_id AS cardId, dim, vector FROM expense_embedding WHERE model_id = :modelId AND dim > 0 AND $LIVE")
    abstract suspend fun vectors(modelId: String): List<EmbeddingVector>

    /** Rows of [modelId] whose source still exists, with or without a vector. */
    @Query("SELECT COUNT(*) FROM expense_embedding WHERE model_id = :modelId AND $LIVE")
    abstract suspend fun countDone(modelId: String): Int

    /** How many sources can be embedded now: every expense, every product with a receipt line, every pending draft. */
    @Query(
        "SELECT (SELECT COUNT(*) FROM expense) + (SELECT COUNT(DISTINCT product_id) FROM receipt_line WHERE product_id IS NOT NULL)" +
            " + (SELECT COUNT(*) FROM bank_transaction WHERE state = 'PENDING')",
    )
    abstract suspend fun countSources(): Int

    /** Removes the rows whose source is gone (deleted expense, product without lines, draft that is no longer pending). */
    @Query("DELETE FROM expense_embedding WHERE NOT ($LIVE)")
    abstract suspend fun deleteOrphans()

    /** The full reindex action: every row goes, the next run makes them again. */
    @Query("DELETE FROM expense_embedding")
    abstract suspend fun clearAll()

    @Query("SELECT DISTINCT model_id FROM expense_embedding")
    abstract suspend fun modelIds(): List<String>
}
