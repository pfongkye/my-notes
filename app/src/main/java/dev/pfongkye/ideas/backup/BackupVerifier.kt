package dev.pfongkye.ideas.backup

import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * Cheap checks on a backup. Nothing here reads the data of the files, so it is fast on a large archive
 * (a "last backup is readable" check). The full hash check is [RestoreValidator].
 */
object BackupVerifier {
    private const val MAX_MANIFEST_BYTES = 8L * 1024 * 1024

    /** Reads only the first ZIP entry of [input] and returns it when it is a valid `manifest.json`. */
    fun peekManifest(input: InputStream): BackupManifest? {
        val zip = ZipInputStream(input)
        val first = zip.nextEntry ?: return null
        if (first.name != BackupManifest.NAME) return null
        val bytes = zip.readNBytes((MAX_MANIFEST_BYTES + 1).toInt())
        if (bytes.size > MAX_MANIFEST_BYTES) return null
        return BackupManifest.parse(bytes.toString(Charsets.UTF_8))
    }

    /**
     * Reads the central directory of [file] and the manifest, and checks that the manifest and the directory
     * list the same entries with the same sizes. Returns the manifest, or null when anything does not match.
     */
    fun verifyStructure(file: File): BackupManifest? = try {
        ZipFile(file).use { zip ->
            val manifestEntry = zip.getEntry(BackupManifest.NAME) ?: return null
            if (manifestEntry.size !in 0..MAX_MANIFEST_BYTES) return null
            val manifest = BackupManifest.parse(zip.getInputStream(manifestEntry).use { it.readBytes().toString(Charsets.UTF_8) })
                ?: return null
            val entries = zip.entries().asSequence().filter { !it.isDirectory && it.name != BackupManifest.NAME }.toList()
            val sizes = entries.associate { it.name to it.size }
            if (sizes.size != entries.size) return null
            if (sizes.keys != manifest.files.map { it.path }.toSet()) return null
            if (manifest.files.any { sizes[it.path] != it.size }) return null
            manifest
        }
    } catch (e: Exception) {
        null
    }

    /**
     * Reads [input] once from the start: the first entry must be the manifest and equal [expected], every other
     * entry must read completely (ZipInputStream checks the CRC-32 of each) and the entries and sizes must be
     * exactly the ones the manifest lists. Used where the file cannot be opened with random access.
     */
    fun verifyStream(input: InputStream, expected: BackupManifest, isCancelled: () -> Boolean = { false }): Boolean = try {
        val zip = ZipInputStream(input)
        val first = zip.nextEntry
        if (first == null || first.name != BackupManifest.NAME) {
            false
        } else {
            val bytes = zip.readNBytes((MAX_MANIFEST_BYTES + 1).toInt())
            if (bytes.size > MAX_MANIFEST_BYTES || BackupManifest.parse(bytes.toString(Charsets.UTF_8)) != expected) {
                false
            } else {
                val sizes = mutableMapOf<String, Long>()
                val buffer = ByteArray(BackupEngine.BUFFER)
                while (true) {
                    val entry = zip.nextEntry ?: break
                    var n = 0L
                    while (true) {
                        if (isCancelled()) throw BackupCancelledException()
                        val r = zip.read(buffer)
                        if (r < 0) break
                        n += r
                    }
                    if (sizes.put(entry.name, n) != null) return false
                }
                sizes == expected.files.associate { it.path to it.size }
            }
        }
    } catch (e: java.io.IOException) {
        false
    }
}
