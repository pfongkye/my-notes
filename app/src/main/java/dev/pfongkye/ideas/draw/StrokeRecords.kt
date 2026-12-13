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

/** What a `.ink` file holds: the strokes and the text boxes. [texts] is empty for files written before the text tool. */
class StoredDrawing(val strokes: List<StrokeRecord>, val texts: List<TextBox>)

/**
 * Binary layout of a `.ink` file: magic, version, stroke count, then per stroke the tool, color,
 * width and the length-prefixed input batch. After the strokes comes an optional text section:
 * magic "TXT1", version, count, then per box x, y, size, color and the UTF-8 text with a length
 * prefix. Files without the section (written before the text tool) end after the last stroke and
 * load with no text. A corrupt or newer file raises [IOException].
 */
object StrokeRecordCodec {
    private const val MAGIC = 0x494E4B31 // "INK1"
    private const val VERSION = 1
    private const val MAX_STROKES = 100_000
    private const val CHUNK_BYTES = 64 * 1024
    private const val MAX_INPUT_BYTES = 32 * 1024 * 1024
    private const val TEXT_MAGIC = 0x54585431 // "TXT1"
    private const val TEXT_VERSION = 1
    private const val MAX_TEXT_BYTES = TextBoxes.MAX_TEXT_CHARS * 4

    fun encode(records: List<StrokeRecord>, output: OutputStream, texts: List<TextBox> = emptyList()) {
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
        if (texts.isNotEmpty()) {
            val kept = texts.take(TextBoxes.MAX_TEXTS)
            out.writeInt(TEXT_MAGIC)
            out.writeInt(TEXT_VERSION)
            out.writeInt(kept.size)
            kept.forEach {
                val bytes = TextBoxes.clampText(it.text).toByteArray(Charsets.UTF_8)
                out.writeFloat(it.x)
                out.writeFloat(it.y)
                out.writeFloat(it.sizeDp)
                out.writeInt(it.colorArgb)
                out.writeInt(bytes.size)
                out.write(bytes)
            }
        }
        out.flush()
    }

    fun decode(input: InputStream): List<StrokeRecord> = decodeDrawing(input).strokes

    fun decodeDrawing(input: InputStream): StoredDrawing {
        val data = DataInputStream(input)
        try {
            if (data.readInt() != MAGIC) throw IOException("Not a drawing file")
            if (data.readInt() != VERSION) throw IOException("Unsupported drawing version")
            val count = data.readInt()
            if (count !in 0..MAX_STROKES) throw IOException("Invalid stroke count")
            val strokes = List(count) {
                val tool = PenTool.entries.getOrNull(data.readUnsignedByte()) ?: throw IOException("Unknown tool")
                val color = data.readInt()
                val width = data.readFloat()
                val size = data.readInt()
                if (size !in 0..MAX_INPUT_BYTES) throw IOException("Invalid stroke size")
                StrokeRecord(tool, color, width, readBytes(data, size))
            }
            return StoredDrawing(strokes, readTexts(data))
        } catch (e: java.io.EOFException) {
            throw IOException("Truncated drawing file", e)
        }
    }

    /** The optional text section. A clean end of file before it means an old file with no text. */
    private fun readTexts(data: DataInputStream): List<TextBox> {
        val first = data.read()
        if (first < 0) return emptyList()
        val magic = (first shl 24) or (data.readUnsignedByte() shl 16) or (data.readUnsignedByte() shl 8) or data.readUnsignedByte()
        if (magic != TEXT_MAGIC) throw IOException("Unknown data after the strokes")
        if (data.readInt() != TEXT_VERSION) throw IOException("Unsupported text version")
        val count = data.readInt()
        if (count !in 0..TextBoxes.MAX_TEXTS) throw IOException("Invalid text count")
        return List(count) { index ->
            val x = data.readFloat()
            val y = data.readFloat()
            val size = data.readFloat()
            val color = data.readInt()
            val length = data.readInt()
            if (!x.isFinite() || !y.isFinite() || !size.isFinite() || size !in TextBoxes.MIN_SIZE_DP..TextBoxes.MAX_SIZE_DP) {
                throw IOException("Invalid text box")
            }
            if (length !in 0..MAX_TEXT_BYTES) throw IOException("Invalid text length")
            val text = String(readBytes(data, length), Charsets.UTF_8)
            TextBox(index + 1, TextBoxes.clampText(text), x, y, size, color)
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

    fun toBytes(records: List<StrokeRecord>, texts: List<TextBox> = emptyList()): ByteArray =
        ByteArrayOutputStream().also { encode(records, it, texts) }.toByteArray()

    fun fromBytes(bytes: ByteArray): List<StrokeRecord> = decode(ByteArrayInputStream(bytes))

    fun drawingFromBytes(bytes: ByteArray): StoredDrawing = decodeDrawing(ByteArrayInputStream(bytes))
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
