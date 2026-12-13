package dev.pfongkye.ideas.draw

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** The brush kinds of the drawing screen. The eraser removes whole strokes, so it is not a brush. */
enum class PenTool { PEN, HIGHLIGHTER }

/**
 * One stroke as stored in the `.ink` file next to a drawing. [inputs] is the stroke's input batch
 * encoded by `androidx.ink.storage`; the brush is rebuilt from [tool], [colorArgb] and [widthDp].
 * Keeping this record free of Ink types lets the file format be tested on the JVM.
 */
class StrokeRecord(val tool: PenTool, val colorArgb: Int, val widthDp: Float, val inputs: ByteArray) {
    override fun equals(other: Any?): Boolean =
        other is StrokeRecord && tool == other.tool && colorArgb == other.colorArgb &&
            widthDp == other.widthDp && inputs.contentEquals(other.inputs)

    override fun hashCode(): Int = 31 * (31 * (31 * tool.hashCode() + colorArgb) + widthDp.hashCode()) + inputs.contentHashCode()
}

/**
 * Binary layout of a `.ink` file: magic, version, stroke count, then per stroke the tool, color,
 * width and the length-prefixed input batch. A corrupt or newer file raises [IOException].
 */
object StrokeRecordCodec {
    private const val MAGIC = 0x494E4B31 // "INK1"
    private const val VERSION = 1
    private const val MAX_STROKES = 100_000
    private const val CHUNK_BYTES = 64 * 1024
    private const val MAX_INPUT_BYTES = 32 * 1024 * 1024

    fun encode(records: List<StrokeRecord>, output: OutputStream) {
        val out = DataOutputStream(output)
        out.writeInt(MAGIC)
        out.writeInt(VERSION)
        out.writeInt(records.size)
        records.forEach {
            out.writeByte(it.tool.ordinal)
            out.writeInt(it.colorArgb)
            out.writeFloat(it.widthDp)
            out.writeInt(it.inputs.size)
            out.write(it.inputs)
        }
        out.flush()
    }

    fun decode(input: InputStream): List<StrokeRecord> {
        val data = DataInputStream(input)
        try {
            if (data.readInt() != MAGIC) throw IOException("Not a drawing file")
            if (data.readInt() != VERSION) throw IOException("Unsupported drawing version")
            val count = data.readInt()
            if (count !in 0..MAX_STROKES) throw IOException("Invalid stroke count")
            return List(count) {
                val tool = PenTool.entries.getOrNull(data.readUnsignedByte()) ?: throw IOException("Unknown tool")
                val color = data.readInt()
                val width = data.readFloat()
                val size = data.readInt()
                if (size !in 0..MAX_INPUT_BYTES) throw IOException("Invalid stroke size")
                StrokeRecord(tool, color, width, readBytes(data, size))
            }
        } catch (e: java.io.EOFException) {
            throw IOException("Truncated drawing file", e)
        }
    }

    /** Reads [size] bytes in chunks, so a corrupt length field fails at the end of the data instead of allocating it all. */
    private fun readBytes(data: DataInputStream, size: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(size, CHUNK_BYTES))
        val chunk = ByteArray(minOf(size, CHUNK_BYTES))
        var left = size
        while (left > 0) {
            val n = data.read(chunk, 0, minOf(left, chunk.size))
            if (n < 0) throw java.io.EOFException()
            out.write(chunk, 0, n)
            left -= n
        }
        return out.toByteArray()
    }

    fun toBytes(records: List<StrokeRecord>): ByteArray = ByteArrayOutputStream().also { encode(records, it) }.toByteArray()

    fun fromBytes(bytes: ByteArray): List<StrokeRecord> = decode(ByteArrayInputStream(bytes))
}

/** A drawing waiting to be stored: the PNG that is read by the AI and the strokes that make it editable. */
data class PendingDrawing(val png: File, val strokes: File)

/** Where the strokes of a stored drawing live: `<mediaId>.ink` next to `<mediaId>.png`. */
object DrawingFiles {
    const val STROKES_EXTENSION = "ink"

    fun sidecarOf(png: File): File = File(png.parentFile, "${png.nameWithoutExtension}.$STROKES_EXTENSION")

    /** The editable strokes of a stored image, or null for photos and imported pictures. */
    fun strokesOf(image: File): File? = sidecarOf(image).takeIf { it.isFile }
}
