package dev.pfongkye.ideas.learn.curriculum

import java.io.File
import java.io.IOException
import java.io.InputStream

/** Where a listed pack comes from. */
enum class PackOrigin { BUNDLED, USER }

/** One pack in the list of the Curriculum screen. [indicative] is true only for a bundled pack that says it is an example. */
data class PackEntry(val pack: CurriculumPack, val origin: PackOrigin) {
    val indicative: Boolean get() = origin == PackOrigin.BUNDLED && pack.meta.isIndicativeExample
}

/** The answer of [CurriculumPackImporter.import]. */
sealed interface ImportResult {
    data class Imported(val entry: PackEntry) : ImportResult

    /** Nothing was stored. [errors] has one precise message per problem. */
    data class Rejected(val errors: List<String>) : ImportResult
}

/**
 * Imports packs of the user or the tutor (R52.2). The file comes from a picker as a stream. It is size-limited,
 * validated by [CurriculumPackLoader] and stored in [userDir] (`files/learn/curriculum/user/`) as `<id>.json`.
 *
 * A pack id that matches a bundled id, or a pack already imported, is rejected, so a user pack never replaces or
 * hides a bundled example. Ids are also limited to `[a-z0-9._-]` so the id is a safe file name.
 * [bundled] gives the bundled packs. A profile can have no pack: nothing here chooses one.
 */
class CurriculumPackImporter(
    private val userDir: File,
    private val bundled: () -> List<CurriculumPack>,
) {
    /** Reads [stream] (closed by this call) and stores the pack when it is valid. */
    fun import(stream: InputStream): ImportResult {
        val text = try {
            stream.use { readLimited(it) }
        } catch (e: TooLarge) {
            return ImportResult.Rejected(listOf("The file is larger than ${MAX_BYTES / (1024 * 1024)} MB"))
        } catch (e: IOException) {
            return ImportResult.Rejected(listOf("The file could not be read: ${e.message ?: "unknown error"}"))
        }
        val pack = try {
            CurriculumPackLoader.parse(text)
        } catch (e: CurriculumPackException) {
            return ImportResult.Rejected(e.errors)
        }
        val errors = idErrors(pack.id)
        if (errors.isNotEmpty()) return ImportResult.Rejected(errors)
        try {
            userDir.mkdirs()
            val target = File(userDir, "${pack.id}.json")
            val temp = File(userDir, "${pack.id}.json.tmp")
            temp.writeText(text, Charsets.UTF_8)
            if (!temp.renameTo(target)) {
                temp.delete()
                return ImportResult.Rejected(listOf("The pack could not be stored"))
            }
        } catch (e: IOException) {
            return ImportResult.Rejected(listOf("The pack could not be stored: ${e.message ?: "unknown error"}"))
        }
        return ImportResult.Imported(PackEntry(pack, PackOrigin.USER))
    }

    private fun idErrors(id: String): List<String> {
        if (!ID_PATTERN.matches(id)) {
            return listOf("Pack id '$id' is not allowed: use 1 to 64 characters from a-z, 0-9, dot, dash and underscore, starting with a letter or digit")
        }
        if (bundled().any { it.id == id }) return listOf("Pack id '$id' is already used by a bundled example. Change the id in the file")
        if (File(userDir, "$id.json").exists()) return listOf("A pack with id '$id' is already imported. Delete it first or change the id")
        return emptyList()
    }

    /** The bundled examples first, then the user packs by name. A damaged user file is skipped. */
    fun list(): List<PackEntry> {
        val user = userDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty().sortedBy { it.name }.mapNotNull { f ->
            try {
                PackEntry(CurriculumPackLoader.parse(f.readText(Charsets.UTF_8)), PackOrigin.USER)
            } catch (_: CurriculumPackException) {
                null
            } catch (_: IOException) {
                null
            }
        }
        return bundled().map { PackEntry(it, PackOrigin.BUNDLED) } + user
    }

    /** Deletes a user pack. A bundled pack, an unknown id or an unsafe id does nothing and returns false. */
    fun delete(id: String): Boolean {
        if (!ID_PATTERN.matches(id)) return false
        val f = File(userDir, "$id.json")
        return f.isFile && f.delete()
    }

    private class TooLarge : IOException()

    private fun readLimited(input: InputStream): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_BYTES) throw TooLarge()
            out.write(buf, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    companion object {
        /** Largest pack file accepted. The bundled French pack is about 200 KB. */
        const val MAX_BYTES = 2 * 1024 * 1024
        val ID_PATTERN = Regex("[a-z0-9][a-z0-9._-]{0,63}")
    }
}

/** The example packs in the app assets. They are indicative examples, not a curriculum chosen for anyone. */
object BundledCurriculum {
    val FILES = listOf("fr-education-nationale.json")

    /** Loads every bundled example. A bundled file that fails validation is a build error, so it throws. */
    fun load(reader: CurriculumAssetReader): List<CurriculumPack> = FILES.map { CurriculumPackLoader.loadAsset(reader, it) }
}
