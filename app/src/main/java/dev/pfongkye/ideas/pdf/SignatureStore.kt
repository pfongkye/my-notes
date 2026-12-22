package dev.pfongkye.ideas.pdf

import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The saved signatures, one JSON file each in [root]. The app puts [root] in `noBackupFilesDir/pdf-signatures/`,
 * next to but outside `noBackupFilesDir/pdf/`, which is what the backup copies, so a backup never carries a
 * signature. Nothing here is sent anywhere. See docs/decisions.md.
 */
class SignatureStore(private val root: File, private val clock: () -> Long = System::currentTimeMillis) : SignatureSource {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun file(id: String) = File(root, "$id.json")

    /** Oldest first. A file that cannot be read is skipped. */
    fun list(): List<Signature> =
        root.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
            .mapNotNull { read(it) }
            .sortedWith(compareBy({ it.createdAt }, { it.id }))

    override fun get(id: String): Signature? =
        if (id.isSafeId()) file(id).takeIf { it.isFile }?.let { read(it) } else null

    fun add(name: String, drawing: NormalizedSignature): Signature {
        val signature = Signature(newOverlayId(), cleanName(name), drawing.aspect, drawing.strokes, clock())
        write(signature)
        return signature
    }

    fun rename(id: String, name: String): Signature? {
        val current = get(id) ?: return null
        return current.copy(name = cleanName(name)).also { write(it) }
    }

    fun delete(id: String): Boolean = id.isSafeId() && file(id).delete()

    private fun read(f: File): Signature? =
        runCatching { json.decodeFromString<Signature>(f.readText()) }.getOrNull()

    private fun write(signature: Signature) {
        root.mkdirs()
        val tmp = File(root, "${signature.id}.tmp")
        tmp.writeText(json.encodeToString(signature))
        Files.move(tmp.toPath(), file(signature.id).toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    /** Ids come from the overlay file, so anything that could leave [root] is refused. */
    private fun String.isSafeId() = isNotEmpty() && all { it.isLetterOrDigit() || it == '-' }

    private fun cleanName(name: String) = name.trim().take(MAX_NAME).ifEmpty { "Signature" }

    companion object {
        const val FOLDER = "pdf-signatures"
        const val MAX_NAME = 40
    }
}
