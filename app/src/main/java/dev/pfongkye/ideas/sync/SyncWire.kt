package dev.pfongkye.ideas.sync

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * What goes between two phones (protocol 1). Keys are short on purpose: a Nearby payload is small, and a receipt with
 * dozens of lines is the biggest thing sent. Defaults are not written ([SyncCodec] does not encode them) and unknown
 * keys are ignored when reading, so a later version can add fields without breaking this one.
 *
 * A tombstone carries only [WireExpense.syncId], [WireExpense.hlc], [WireExpense.deleted] and [WireExpense.mergedInto].
 * Not sent, by design: the receipt file, embeddings, bank rows, budgets, merchant memory.
 */
@Serializable
data class WireCategory(
    /** The builtin key (`ExpenseCategoryEntity.key`), the best way to find the same category on another phone. */
    @SerialName("k") val key: String? = null,
    @SerialName("n") val name: String,
    @SerialName("i") val iconKey: String,
    @SerialName("c") val color: Int,
)

/** One product line of an expense. [productName] and [productBarcode] only seed a product when the receiver has none. */
@Serializable
data class WireLine(
    @SerialName("p") val position: Int,
    @SerialName("n") val name: String,
    @SerialName("q") val quantityMilli: Long,
    @SerialName("u") val unit: String? = null,
    @SerialName("up") val unitPriceMinor: Long,
    @SerialName("t") val totalMinor: Long,
    @SerialName("d") val discountMinor: Long = 0,
    @SerialName("dp") val discountPercent: Int? = null,
    @SerialName("pn") val productName: String? = null,
    @SerialName("pb") val productBarcode: String? = null,
)

/**
 * The version of one expense: [hlc] is its clock value (see [Hlc]), [deleted] makes it a tombstone and [mergedInto]
 * says the tombstone is the end of a duplicate merge. [createdAt] is in ms and keeps the order of the list.
 * [source] is the name of an `ExpenseSource`; a name this version does not know is read as TEXT.
 */
@Serializable
data class WireExpense(
    @SerialName("id") val syncId: String,
    @SerialName("h") val hlc: String,
    @SerialName("x") val deleted: Boolean = false,
    @SerialName("mi") val mergedInto: String? = null,
    @SerialName("a") val amountMinor: Long = 0,
    @SerialName("cu") val currency: String = "",
    @SerialName("dd") val dateDay: Long = 0,
    @SerialName("ti") val title: String = "",
    @SerialName("no") val note: String = "",
    @SerialName("so") val source: String = "TEXT",
    @SerialName("qt") val quantity: Int = 1,
    @SerialName("bc") val barcode: String? = null,
    @SerialName("ca") val createdAt: Long = 0,
    @SerialName("cat") val category: WireCategory? = null,
    @SerialName("ln") val lines: List<WireLine> = emptyList(),
)

/** The messages of a session. Hello and Auth travel in clear, all the others sealed (see [SyncCipher]). */
@Serializable
sealed interface SyncMessage

/**
 * The first message. [epoch] and [maxSeq] tell the other phone where this phone's log stands, [householdTag] (see
 * [SyncCrypto.householdTag]) lets a phone of another household stop at once, [nonce] is 16 random bytes in base64.
 */
@Serializable
@SerialName("hello")
data class Hello(
    val protocol: Int,
    val minProtocol: Int,
    val deviceId: String,
    val deviceName: String,
    val epoch: String,
    val maxSeq: Long,
    val householdTag: String,
    val nonce: String,
) : SyncMessage

/** Proof of the household key: [mac] in base64, see [SyncCrypto.authMac]. */
@Serializable
@SerialName("auth")
data class Auth(val mac: String) : SyncMessage

/** "Send me the records with a log number above [afterSeq]." */
@Serializable
@SerialName("pull")
data class Pull(val afterSeq: Long) : SyncMessage

/**
 * An answer to [Pull]. [upToSeq] is the highest log number the batch covers (rows the sender skipped because they came
 * from the receiver count as covered), [more] says another [Pull] from [upToSeq] will bring more.
 */
@Serializable
@SerialName("batch")
data class Batch(val records: List<WireExpense>, val upToSeq: Long, val more: Boolean) : SyncMessage

/** "I have everything I wanted from you." The session ends when both phones said it. */
@Serializable
@SerialName("bye")
data object Bye : SyncMessage

/** The protocol versions this build speaks, and the limits of a batch. */
object SyncProtocol {
    const val PROTOCOL = 1
    const val MIN_PROTOCOL = 1

    /** A batch has at most this many records... */
    const val MAX_RECORDS = 50

    /** ...and about this many bytes of JSON, so a sealed frame stays well under the 32 KB of a Nearby payload. */
    const val MAX_BYTES = 24 * 1024

    /** What one sealed message may weigh: the Nearby payload limit (32 KB) minus the transport header and the tag. */
    const val MAX_SEALED = 31 * 1024

    /** Largest message accepted from the other phone, before and after decompression. */
    const val MAX_MESSAGE = 256 * 1024
}

/** Reads and writes messages as JSON bytes. */
object SyncCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        classDiscriminator = "k"
    }

    fun encode(message: SyncMessage): ByteArray = json.encodeToString(SyncMessage.serializer(), message).toByteArray(Charsets.UTF_8)

    /** @throws SyncError.Corrupt when [bytes] are not a message of this protocol. */
    fun decode(bytes: ByteArray): SyncMessage = try {
        json.decodeFromString(SyncMessage.serializer(), String(bytes, Charsets.UTF_8))
    } catch (e: SerializationException) {
        throw SyncError.Corrupt("unreadable message", e)
    } catch (e: IllegalArgumentException) {
        throw SyncError.Corrupt("unreadable message", e)
    }

    /** One expense as JSON text, for the held rows. */
    fun encodeExpense(expense: WireExpense): String = json.encodeToString(WireExpense.serializer(), expense)

    fun decodeExpense(text: String): WireExpense = try {
        json.decodeFromString(WireExpense.serializer(), text)
    } catch (e: SerializationException) {
        throw SyncError.Corrupt("unreadable expense", e)
    } catch (e: IllegalArgumentException) {
        throw SyncError.Corrupt("unreadable expense", e)
    }

    /**
     * How many of the first [records] go into one batch: at most [maxRecords] and as many as keep the JSON under
     * [maxBytes], but always at least one, so a single big receipt cannot block the log.
     */
    /** The size of a batch of the one [record] after gzip (more than the other phone accepts counts as infinite), as [SyncCipher.seal] would make it (the tag is in the margin). */
    fun sealedSize(record: WireExpense): Int {
        val plain = encode(Batch(listOf(record), 0, false))
        if (plain.size > SyncProtocol.MAX_MESSAGE) return Int.MAX_VALUE
        return if (plain.size >= 128) minOf(plain.size, SyncCrypto.gzip(plain).size) else plain.size
    }

    fun fit(records: List<WireExpense>, maxRecords: Int = SyncProtocol.MAX_RECORDS, maxBytes: Int = SyncProtocol.MAX_BYTES): Int {
        var size = 0
        var count = 0
        for (record in records.take(maxRecords)) {
            size += json.encodeToString(WireExpense.serializer(), record).toByteArray(Charsets.UTF_8).size + 1
            if (count > 0 && size > maxBytes) break
            count++
        }
        return count
    }
}

/** The name a phone shows to Nearby: `<householdTag>.<deviceId>`, so a phone of another household is skipped unread. */
object SyncEndpointName {
    fun of(householdTag: String, deviceId: String) = "$householdTag.$deviceId"

    /** The tag and the device id, or null when [name] is not one of ours. */
    fun parse(name: String): Pair<String, String>? {
        val dot = name.indexOf('.')
        if (dot <= 0 || dot == name.lastIndex) return null
        return name.substring(0, dot) to name.substring(dot + 1)
    }
}
