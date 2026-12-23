package dev.pfongkye.ideas.embedding

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.EmbeddingClient
import dev.pfongkye.ideas.ai.EmbeddingReadiness
import dev.pfongkye.ideas.ai.EmbeddingResult
import dev.pfongkye.ideas.data.CaptureEntity
import dev.pfongkye.ideas.data.CaptureStatus
import dev.pfongkye.ideas.data.CaptureType
import dev.pfongkye.ideas.data.CardEntity
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.ExtractionEntity
import dev.pfongkye.ideas.data.ExtractionKind
import dev.pfongkye.ideas.data.IdeasDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A client that gives each text a vector made from its length, and remembers what it was asked. */
private class FakeEmbedder : EmbeddingClient {
    val texts = mutableListOf<String>()
    var batches = 0
    var failWith: Exception? = null
    var failTimes = 0
    var onBatch: (suspend (Int) -> Unit)? = null
    var dimension = 3

    override suspend fun embed(texts: List<String>): EmbeddingResult {
        batches++
        onBatch?.invoke(batches)
        if (failTimes > 0) {
            failTimes--
            throw failWith!!
        }
        this.texts += texts
        return EmbeddingResult(texts.map { t -> FloatArray(dimension) { i -> (t.length + i + 1).toFloat() } }, tokens = null)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EmbeddingRunnerTest {
    private lateinit var db: IdeasDatabase
    private var nextId = 0
    private val model = "device|m1"

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), IdeasDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    private fun addCard(title: String, body: String = "", at: Long = 1): Pair<String, String> = runBlocking {
        val capture = "cap${nextId++}"
        db.captureDao().insertCapture(CaptureEntity(capture, CaptureType.VOICE, at, at, CaptureStatus.PROCESSING, null))
        val id = "card${nextId++}"
        assertTrue(db.cardDao().insertDraftAsCard(CardEntity(id, title, "", body, CardStatus.INBOX, at, at, "", "v1"), capture, emptyList(), emptyList()))
        id to capture
    }

    private fun runner(batchSize: Int = 2) = EmbeddingRunner(db, now = { 100 }, batchSize = batchSize)

    private fun vectorIds(m: String = model) = runBlocking { db.embeddingDao().vectors(m).map { it.cardId }.sorted() }

    @Test
    fun backfill_embedsEveryCard_inBatches_withProgress_andIsIdempotent() = runBlocking {
        val ids = (1..5).map { addCard("Idea $it", "Body of **idea** $it", at = it.toLong()).first }
        val client = FakeEmbedder()
        val progress = mutableListOf<Pair<Int, Int>>()
        val outcome = runner().run(model, client, onProgress = { d, t -> progress += d to t })
        assertEquals(RunOutcome.Done(5), outcome)
        assertEquals(ids.sorted(), vectorIds())
        assertEquals(3, client.batches)
        assertEquals(5 to 5, progress.last())
        // The text is the stripped Markdown, not folded.
        assertTrue(client.texts.any { it == "Idea 1\nBody of idea 1" })
        // Stored normalised, 3 numbers of 4 bytes.
        val row = db.embeddingDao().vectors(model).first()
        assertEquals(3, row.dim)
        assertEquals(12, row.vector.size)
        val v = VectorCodec.decode(row.vector)
        assertEquals(1.0, v.sumOf { it.toDouble() * it }, 1e-5)
        // A second run has nothing to do and makes no request.
        assertEquals(RunOutcome.Done(0), runner().run(model, client))
        assertEquals(3, client.batches)
        assertEquals(0, db.embeddingDao().countMissing(model))
    }

    @Test
    fun edit_embedsAgainOnlyTheEditedCard() = runBlocking {
        val (a, _) = addCard("A", "one")
        val (b, _) = addCard("B", "two")
        val client = FakeEmbedder()
        runner().run(model, client)
        client.texts.clear()
        db.cardDao().updateCardFields(a, "A", "", "one changed", "body", now = 50)
        assertEquals(listOf(a), runner().pending(model))
        runner().run(model, client)
        assertEquals(listOf("A\none changed"), client.texts)
        assertEquals(listOf(a, b).sorted(), vectorIds())
    }

    @Test
    fun relire_aNewReading_changesTheTextAndTheVector() = runBlocking {
        val (card, capture) = addCard("Photo", "")
        db.cardDao().upsertExtraction(ExtractionEntity("e1", capture, null, ExtractionKind.OCR, "first reading", "P", "m", null, 5))
        val client = FakeEmbedder()
        runner().run(model, client)
        assertEquals(listOf("Photo\nfirst reading"), client.texts)
        db.cardDao().upsertExtraction(ExtractionEntity("e1", capture, null, ExtractionKind.OCR, "second reading", "P", "m", null, 6))
        assertEquals(listOf(card), runner().pending(model))
        runner().run(model, client)
        assertEquals("Photo\nsecond reading", client.texts.last())
    }

    @Test
    fun delete_removesTheVector_andAMergeIsAnEditOfTheKeptCard() = runBlocking {
        val (a, _) = addCard("A", "one")
        val (b, _) = addCard("B", "two")
        val client = FakeEmbedder()
        runner().run(model, client)
        assertEquals(2, db.embeddingDao().countDone(model))
        // Merge: the kept card gets the text of both, the other card is deleted.
        db.cardDao().updateCardFields(a, "A", "", "one\n\ntwo", "body", now = 60)
        db.cardDao().deleteCard(b)
        assertEquals(listOf(a), vectorIds())
        assertEquals(listOf(a), runner().pending(model))
        runner().run(model, client)
        assertEquals("A\none two", client.texts.last())
        assertEquals(1, db.embeddingDao().countDone(model))
    }

    @Test
    fun aCardDeletedWhileItsTextIsBeingEmbedded_leavesNoRow() = runBlocking {
        val (a, _) = addCard("A", "one")
        addCard("B", "two")
        val client = FakeEmbedder()
        client.onBatch = { db.cardDao().deleteCard(a) }
        runner(batchSize = 10).run(model, client)
        assertEquals(1, db.embeddingDao().countDone(model))
        assertTrue(a !in vectorIds())
    }

    @Test
    fun modelChange_ignoresOldVectors_andReplacesThemOneByOne() = runBlocking {
        val (a, _) = addCard("A", "one")
        val (b, _) = addCard("B", "two")
        val client = FakeEmbedder()
        runner().run("cloud|old", client)
        assertEquals(listOf(a, b).sorted(), vectorIds("cloud|old"))
        // Search uses the vectors of the current model only: the old ones are not seen.
        assertTrue(vectorIds("cloud|new").isEmpty())
        assertEquals(2, db.embeddingDao().countMissing("cloud|new"))
        client.dimension = 5
        runner().run("cloud|new", client)
        assertEquals(listOf(a, b).sorted(), vectorIds("cloud|new"))
        assertTrue(vectorIds("cloud|old").isEmpty())
        assertEquals(listOf("cloud|new"), db.embeddingDao().modelIds())
        assertEquals(5, db.embeddingDao().vectors("cloud|new").first().dim)
    }

    @Test
    fun aCardWithoutText_getsAMarker_andIsNotTriedAgain() = runBlocking {
        addCard("", "")
        val client = FakeEmbedder()
        runner().run(model, client)
        assertEquals(0, client.batches)
        assertEquals(1, db.embeddingDao().countDone(model))
        assertTrue(vectorIds().isEmpty())
        assertTrue(runner().pending(model).isEmpty())
    }

    @Test
    fun cancel_keepsTheBatchesAlreadySaved_andTheNextRunFinishes() = runBlocking {
        repeat(4) { addCard("Idea $it", "text", at = it.toLong()) }
        val client = FakeEmbedder()
        val secondBatchStarted = CompletableDeferred<Unit>()
        client.onBatch = { n ->
            if (n == 2) {
                secondBatchStarted.complete(Unit)
                CompletableDeferred<Unit>().await()
            }
        }
        val run = async(start = CoroutineStart.UNDISPATCHED) { runner(batchSize = 2).run(model, client) }
        secondBatchStarted.await()
        run.cancelAndJoin()
        assertEquals(2, db.embeddingDao().countDone(model))
        client.onBatch = null
        assertEquals(RunOutcome.Done(2), runner(batchSize = 2).run(model, client))
        assertEquals(4, db.embeddingDao().countDone(model))
    }

    @Test
    fun pause_stopsBetweenBatches() = runBlocking {
        repeat(4) { addCard("Idea $it", "text") }
        val client = FakeEmbedder()
        var paused = false
        client.onBatch = { paused = true }
        val outcome = runner(batchSize = 2).run(model, client, isPaused = { paused })
        assertEquals(RunOutcome.Paused(2), outcome)
        assertEquals(2, db.embeddingDao().countDone(model))
    }

    private fun job(
        client: EmbeddingClient,
        readiness: EmbeddingReadiness = EmbeddingReadiness.READY,
        paused: Boolean = false,
        memoryOk: Boolean = true,
        model: String? = this.model,
    ) = EmbeddingJob(runner(), { readiness }, { model }, { client }, { paused }, { memoryOk })

    @Test
    fun retry_afterATransientFailure_thenGivesUpOnTheLastAttempt_andKeepsProgress() = runBlocking {
        repeat(4) { addCard("Idea $it", "text") }
        val client = FakeEmbedder()
        client.failWith = AiException.Network(java.io.IOException("down"))
        client.failTimes = 2
        // The first batch succeeds, the second fails: partial progress is kept.
        client.onBatch = { n -> if (n == 1) client.failTimes = 0 else if (n == 2) client.failTimes = 2 }
        val first = job(client).execute(attempt = 0)
        assertTrue(first is JobResult.Retry)
        assertEquals(2, db.embeddingDao().countDone(model))
        // Still failing on the last attempt: it fails for good.
        client.onBatch = null
        client.failTimes = 5
        assertTrue(job(client).execute(attempt = EmbeddingJob.MAX_ATTEMPTS - 1) is JobResult.Failed)
        // Works again: the rest is done.
        client.failTimes = 0
        assertEquals(JobResult.Done(2), job(client).execute(attempt = 1))
        assertEquals(4, db.embeddingDao().countDone(model))
    }

    @Test
    fun aFailureThatRetryingDoesNotFix_failsAtOnce() = runBlocking {
        addCard("A", "text")
        val client = FakeEmbedder()
        client.failWith = AiException.Http(401, retryable = false)
        client.failTimes = 1
        val result = job(client).execute(attempt = 0)
        assertTrue(result is JobResult.Failed)
        assertEquals(0, db.embeddingDao().countDone(model))
    }

    @Test
    fun nothingRunsBeforeTheUserConfirmed_orWhilePaused_orWithoutAModel() = runBlocking {
        addCard("A", "text")
        val client = FakeEmbedder()
        for (state in EmbeddingReadiness.entries.filter { it != EmbeddingReadiness.READY }) {
            assertEquals(JobResult.NotReady(state), job(client, readiness = state).execute(0))
        }
        assertEquals(JobResult.Paused, job(client, paused = true).execute(0))
        assertEquals(JobResult.NotReady(EmbeddingReadiness.MODEL_MISSING), job(client, model = null).execute(0))
        assertEquals(0, client.batches)
        assertEquals(0, db.embeddingDao().countDone(model))
    }

    @Test
    fun lowMemoryOnDevice_retriesWithoutLoadingTheModel() = runBlocking {
        addCard("A", "text")
        val client = FakeEmbedder()
        assertTrue(job(client, memoryOk = false).execute(0) is JobResult.Retry)
        assertEquals(0, client.batches)
    }

    @Test
    fun theStartCheck_countsCardsWithoutAVectorOfTheCurrentModel() = runBlocking {
        addCard("A", "one")
        addCard("B", "two")
        assertEquals(2, db.embeddingDao().countMissing(model))
        runner().run(model, FakeEmbedder())
        assertEquals(0, db.embeddingDao().countMissing(model))
        // After a restore made with another model every card is missing again, and nothing is read to find out.
        assertEquals(2, db.embeddingDao().countMissing("cloud|other"))
        addCard("C", "three")
        assertEquals(1, db.embeddingDao().countMissing(model))
    }

    @Test
    fun codec_normalises_andRefusesUnusableVectors() {
        val bytes = VectorCodec.encode(floatArrayOf(3f, 4f))!!
        assertArrayEquals(floatArrayOf(0.6f, 0.8f), VectorCodec.decode(bytes), 1e-6f)
        assertNull(VectorCodec.encode(floatArrayOf(0f, 0f)))
        assertNull(VectorCodec.encode(floatArrayOf(1f, Float.NaN)))
        assertNull(VectorCodec.encode(FloatArray(0)))
        assertEquals(15_360_000L, VectorCodec.sizeBytes(5_000, 768))
    }
}
