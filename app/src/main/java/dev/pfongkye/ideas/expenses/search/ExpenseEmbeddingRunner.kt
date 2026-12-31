package dev.pfongkye.ideas.expenses.search

import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.EmbeddingClient
import dev.pfongkye.ideas.ai.EmbeddingConsent
import dev.pfongkye.ideas.ai.EmbeddingLimits
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.data.ExpenseEmbeddingEntity
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.embedding.EmbeddingPass
import dev.pfongkye.ideas.embedding.EmbeddingRunner
import dev.pfongkye.ideas.embedding.RunOutcome
import dev.pfongkye.ideas.embedding.SequentialEmbeddingPass
import dev.pfongkye.ideas.embedding.VectorCodec
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * The expense side of [dev.pfongkye.ideas.embedding.EmbeddingRunner]: brings the vectors of expenses, receipt products
 * and pending bank drafts up to date for one model, with the same loop. Documents without a vector of the model, with
 * another text hash (edit) or embedded by another model are done again, in batches saved as it goes. A source that was
 * deleted has no foreign key to remove its row, so every run starts by sweeping the rows without a source. Failures
 * from the client are not caught here: [dev.pfongkye.ideas.embedding.EmbeddingJob] decides about retries.
 */
class ExpenseEmbeddingRunner(
    private val database: IdeasDatabase,
    private val now: () -> Long = System::currentTimeMillis,
    private val batchSize: Int = EmbeddingLimits.BATCH_SIZE,
) : EmbeddingPass {
    private val dao = database.expenseEmbeddingDao()

    /** The documents whose stored hash is missing or differs, in a stable order. */
    suspend fun pending(modelId: String): List<ExpenseDoc> = pending(modelId, emptySet())

    /** [unusable] holds `key|hash` of texts the model returned no usable vector for, so one run does not try them twice. */
    private suspend fun pending(modelId: String, unusable: Set<String>): List<ExpenseDoc> {
        val stored = dao.hashes(modelId).associate { (it.kind to it.refId) to it.textHash }
        return ExpenseSearchDocs.load(database).filter { doc ->
            val hash = ExpenseEmbeddingText.hash(doc)
            stored[doc.kind to doc.id] != hash && "${doc.key}|$hash" !in unusable
        }
    }

    /** Sources without a row of [modelId]. The cheap start check (two counts): it cannot see an edited text, the run's hash check does. */
    suspend fun countMissing(modelId: String): Int = (dao.countSources() - dao.countDone(modelId)).coerceAtLeast(0)

    /** Forgets every vector, so the next run embeds everything again. */
    suspend fun reindexAll() = dao.clearAll()

    override suspend fun run(
        modelId: String,
        client: EmbeddingClient,
        isPaused: () -> Boolean,
        onProgress: suspend (done: Int, total: Int) -> Unit,
    ): RunOutcome {
        dao.deleteOrphans()
        var done = 0
        var total = 0
        val unusable = HashSet<String>()
        // Sources edited while a pass runs are found by the next pass, so the loop ends only on a pass with nothing to do.
        while (true) {
            val queue = pending(modelId, unusable)
            if (queue.isEmpty()) return RunOutcome.Done(done)
            total += queue.size
            onProgress(done, total)
            for (batch in queue.chunked(batchSize)) {
                currentCoroutineContext().ensureActive()
                if (isPaused()) return RunOutcome.Paused(done)
                done += embedBatch(modelId, client, batch, unusable)
                onProgress(done, total)
            }
        }
    }

    private suspend fun embedBatch(modelId: String, client: EmbeddingClient, docs: List<ExpenseDoc>, unusable: MutableSet<String>): Int {
        val withText = docs.filter { ExpenseEmbeddingText.of(it).isNotBlank() }
        val vectors = if (withText.isEmpty()) emptyList() else client.embed(withText.map { ExpenseEmbeddingText.of(it) }).vectors
        if (vectors.size != withText.size) throw IllegalStateException("The client returned ${vectors.size} vectors for ${withText.size} texts")
        val byKey = withText.indices.associate { withText[it].key to vectors[it] }
        val stamp = now()
        val rows = docs.mapNotNull { doc ->
            val text = ExpenseEmbeddingText.of(doc)
            val hash = ExpenseEmbeddingText.hash(doc)
            if (text.isBlank()) return@mapNotNull ExpenseEmbeddingEntity(doc.kind, doc.id, modelId, 0, ByteArray(0), hash, stamp)
            val vector = byKey.getValue(doc.key)
            val bytes = VectorCodec.encode(vector)
            if (bytes == null) {
                unusable += "${doc.key}|$hash"
                return@mapNotNull null
            }
            ExpenseEmbeddingEntity(doc.kind, doc.id, modelId, vector.size, bytes, hash, stamp)
        }
        dao.putAll(rows)
        return docs.size
    }
}

/**
 * Runs [inner] only while [allowed] is true. The expense text is private financial data: with a cloud embedding
 * provider it is embedded only after the user allowed it for that provider, so without that the pass does nothing and
 * nothing is sent.
 */
class GatedEmbeddingPass(private val allowed: () -> Boolean, private val inner: EmbeddingPass) : EmbeddingPass {
    /** The gate is read again between batches (through [isPaused]), so taking the consent back stops a run at once. */
    override suspend fun run(
        modelId: String,
        client: EmbeddingClient,
        isPaused: () -> Boolean,
        onProgress: suspend (done: Int, total: Int) -> Unit,
    ): RunOutcome =
        if (allowed()) inner.run(modelId, client, { isPaused() || !allowed() }, onProgress) else RunOutcome.Done(0)
}

/** The rule for sending expense text to a provider, and the chain of passes of the background job that applies it. */
object ExpenseSearchConsent {
    /**
     * True when expense text may be embedded: on device always, with a cloud provider only when [stored] is the
     * signature of the current provider and model (a changed provider or model asks again).
     */
    fun allowed(config: AiConfig, stored: String?): Boolean =
        config.mode(Capability.EMBEDDINGS) != ProcessingMode.CLOUD || stored == EmbeddingConsent.signature(config)

    /** The passes of the embedding job: the cards, then the expenses behind the consent read from [stored] at each use. */
    fun jobPass(database: IdeasDatabase, config: AiConfig, stored: () -> String?): EmbeddingPass = SequentialEmbeddingPass(
        listOf(
            EmbeddingRunner(database),
            GatedEmbeddingPass({ allowed(config, stored()) }, ExpenseEmbeddingRunner(database)),
        ),
    )
}
