package dev.pfongkye.ideas.embedding

import dev.pfongkye.ideas.ai.EmbeddingClient
import dev.pfongkye.ideas.ai.EmbeddingLimits
import dev.pfongkye.ideas.data.EmbeddingEntity
import dev.pfongkye.ideas.data.IdeasDatabase
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

sealed interface RunOutcome {
    /** Every card has a vector of the model. [embedded] is how many were made in this run. */
    data class Done(val embedded: Int) : RunOutcome

    /** The user paused. What was done is saved. */
    data class Paused(val embedded: Int) : RunOutcome
}

/**
 * Brings the vectors of the library up to date for one model: cards without a vector of [modelId], cards whose text
 * changed (edit, merge, "Relire", new reading) and cards embedded by another model. Cards that were deleted have no
 * row (the foreign key removes it). Vectors are saved per batch, so a stop (cancel, pause, a failure, the system
 * ending the job) loses at most one batch and the next run goes on where this one stopped. Failures from the client
 * are not caught here: [EmbeddingJob] decides about retries.
 */
class EmbeddingRunner(
    private val database: IdeasDatabase,
    private val now: () -> Long = System::currentTimeMillis,
    private val batchSize: Int = EmbeddingLimits.BATCH_SIZE,
) {
    private val dao = database.embeddingDao()

    /** Ids of the cards whose stored hash is missing or differs, in creation order. */
    suspend fun pending(modelId: String): List<String> = pending(modelId, emptySet())

    /** [unusable] holds `id|hash` of texts the model returned no usable vector for, so one run does not try them twice. */
    private suspend fun pending(modelId: String, unusable: Set<String>): List<String> {
        val stored = dao.hashes(modelId).associate { it.cardId to it.textHash }
        val result = ArrayList<String>()
        for (chunk in dao.cardIds().chunked(READ_CHUNK)) {
            val sources = database.cardDao().sourcesOfAll(chunk)
            for (id in chunk) {
                val card = sources[id] ?: continue
                val hash = EmbeddingText.hash(EmbeddingText.of(card))
                if (stored[id] != hash && "$id|$hash" !in unusable) result += id
            }
        }
        return result
    }

    /**
     * @param isPaused read between batches.
     * @param onProgress called with the cards done and the cards to do in this run, at the start and after each batch.
     */
    suspend fun run(
        modelId: String,
        client: EmbeddingClient,
        isPaused: () -> Boolean = { false },
        onProgress: suspend (done: Int, total: Int) -> Unit = { _, _ -> },
    ): RunOutcome {
        var done = 0
        var total = 0
        val unusable = HashSet<String>()
        // Cards edited while a pass runs are found by the next pass, so the loop ends only on a pass with nothing to do.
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

    /** Embeds one batch and saves it. Returns the number of cards that were in the batch and still exist. */
    private suspend fun embedBatch(modelId: String, client: EmbeddingClient, ids: List<String>, unusable: MutableSet<String>): Int {
        val sources = database.cardDao().sourcesOfAll(ids)
        val items = ids.mapNotNull { id -> sources[id]?.let { id to EmbeddingText.of(it) } }
        val withText = items.filter { it.second.isNotBlank() }
        val vectors = if (withText.isEmpty()) emptyList() else client.embed(withText.map { it.second }).vectors
        if (vectors.size != withText.size) throw IllegalStateException("The client returned ${vectors.size} vectors for ${withText.size} texts")
        val byId = withText.indices.associate { withText[it].first to vectors[it] }
        val stamp = now()
        val rows = items.mapNotNull { (id, text) ->
            val hash = EmbeddingText.hash(text)
            if (text.isBlank()) return@mapNotNull EmbeddingEntity(id, modelId, 0, ByteArray(0), hash, stamp)
            val vector = byId.getValue(id)
            val bytes = VectorCodec.encode(vector)
            if (bytes == null) {
                unusable += "$id|$hash"
                return@mapNotNull null
            }
            EmbeddingEntity(id, modelId, vector.size, bytes, hash, stamp)
        }
        dao.putAll(rows)
        return items.size
    }

    private companion object {
        const val READ_CHUNK = 200
    }
}
