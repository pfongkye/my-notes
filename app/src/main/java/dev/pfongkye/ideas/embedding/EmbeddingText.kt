package dev.pfongkye.ideas.embedding

import dev.pfongkye.ideas.data.CardSources
import dev.pfongkye.ideas.data.SearchText
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.sqrt

/**
 * The text that is embedded for a card, and its hash. It is made from the same stored text as the search index, with
 * the Markdown removed by [SearchText.plain], but not folded: an embedding model reads accents and case. A "previous"
 * reading counts as the current one until a re-read replaces it, as in [CardSources]. The hash tells the worker that a
 * card was edited, merged or re-read since its vector was made.
 */
object EmbeddingText {
    fun of(sources: CardSources): String = listOf(
        sources.title,
        sources.tags.joinToString(", "),
        sources.summary,
        sources.body,
        sources.questions.joinToString("\n"),
        sources.transcript,
        sources.imageText,
        sources.diagram,
    ).map { SearchText.plain(it) }.filter { it.isNotBlank() }.joinToString("\n")

    fun hash(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}

/**
 * How a vector is stored: L2-normalised float32, little endian, 4 bytes per number.
 *
 * Normalised, so cosine similarity is a plain dot product and the length of a cloud vector (providers differ) no
 * longer matters. Float32 and not int8: a 768-number vector is 3,072 bytes (int8 would be 768 plus a scale), 5,000
 * cards are 15 MB (int8: 3.8 MB), small next to the photos and audio of a library and to its backup. Int8 rounding
 * changes scores by about 1 percent and could reorder close neighbours, and it adds a scale to store and to apply. The
 * saving does not justify that. Revisit if a library reaches hundreds of thousands of cards.
 */
object VectorCodec {
    /** Returns the normalised bytes, or null for a vector that cannot be used (empty, zero, or not finite). */
    fun encode(vector: FloatArray): ByteArray? {
        if (vector.isEmpty()) return null
        var sum = 0.0
        for (v in vector) {
            if (!v.isFinite()) return null
            sum += v.toDouble() * v
        }
        if (sum <= 0.0) return null
        val norm = sqrt(sum)
        val buffer = ByteBuffer.allocate(vector.size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        for (v in vector) buffer.putFloat((v / norm).toFloat())
        return buffer.array()
    }

    fun decode(bytes: ByteArray): FloatArray {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(bytes.size / Float.SIZE_BYTES) { buffer.getFloat() }
    }

    /** Bytes of the vectors of a library: cards x dimension x 4. */
    fun sizeBytes(cards: Long, dimension: Int): Long = cards * dimension * Float.SIZE_BYTES
}
