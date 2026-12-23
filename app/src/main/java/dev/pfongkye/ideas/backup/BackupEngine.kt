package dev.pfongkye.ideas.backup

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** What a backup reads. [workDir] holds the temporary database snapshot and is cleaned after each run. */
class BackupSource(
    val databaseFile: File,
    val mediaDir: File,
    val pdfDir: File,
    /** Receipt images of the expenses module (`files/expenses/receipts`). */
    val receiptsDir: File,
    val settings: SettingsBackup,
    val workDir: File,
    val appVersionName: String,
    val appVersionCode: Long,
)

/** Progress after each file. Bytes count the data of the files, not the compressed ZIP. */
data class BackupProgress(val filesDone: Int, val filesTotal: Int, val bytesDone: Long, val bytesTotal: Long)

class BackupCancelledException : Exception("Backup cancelled")

/** Why a backup failed, mapped by the UI to a message. */
enum class BackupFailure { NO_SPACE, FOLDER_ACCESS, WRITE_FAILED, RENAME_FAILED, VERIFY_FAILED, CHANGED_DURING_BACKUP }

class BackupException(message: String, cause: Throwable? = null, val failure: BackupFailure = BackupFailure.WRITE_FAILED) :
    Exception(message, cause)

data class BackupResult(val name: String, val manifest: BackupManifest, val zipBytes: Long)

/**
 * Writes a backup ZIP to a [BackupDestination] as a stream, so memory use does not depend on the library size.
 *
 * Two passes over the files: the first hashes them to build `manifest.json`, which is written as the first
 * ZIP entry; the second streams them and checks that size and hash did not change meanwhile. A file that
 * changed fails the backup instead of producing an archive that would not verify. The database is not
 * affected: it is a snapshot taken once.
 *
 * On cancel or failure the partly written file is deleted from the destination.
 */
class BackupEngine(private val source: BackupSource) {
    private class Item(val path: String, val file: File, val size: Long, val sha256: String)

    fun run(
        destination: BackupDestination,
        now: Long = System.currentTimeMillis(),
        onProgress: (BackupProgress) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): BackupResult {
        val name = BackupFormat.fileName(now)
        val work = File(source.workDir, "snapshot-$now").apply { deleteRecursively(); mkdirs() }
        var started = false
        try {
            val snapshot = File(work, "ideas.db")
            val schema = DatabaseSnapshot.create(source.databaseFile, snapshot)
            val counts = DatabaseSnapshot.counts(snapshot)
            val settingsBytes = source.settings.exportJson().toByteArray(Charsets.UTF_8)
            val settingsFile = File(work, "settings.json").apply { writeBytes(settingsBytes) }

            val items = mutableListOf<Item>()
            fun add(path: String, file: File) {
                if (isCancelled()) throw BackupCancelledException()
                items += hashed(path, file, isCancelled)
            }
            add(BackupPaths.DATABASE, snapshot)
            add(BackupPaths.SETTINGS, settingsFile)
            collect(source.mediaDir, BackupPaths.MEDIA_PREFIX).forEach { (p, f) -> add(p, f) }
            collect(source.pdfDir, BackupPaths.PDF_PREFIX).forEach { (p, f) -> add(p, f) }
            collect(source.receiptsDir, BackupPaths.RECEIPTS_PREFIX).forEach { (p, f) -> add(p, f) }

            val manifest = BackupManifest(
                formatVersion = BackupManifest.FORMAT_VERSION,
                appVersionName = source.appVersionName,
                appVersionCode = source.appVersionCode,
                schemaVersion = schema,
                createdAt = now,
                counts = counts,
                files = items.map { ManifestFile(it.path, it.size, it.sha256) },
            )
            val bytesTotal = manifest.totalBytes

            val counting = CountingOutputStream(destination.openOutput(name))
            started = true
            ZipOutputStream(counting.buffered(BUFFER)).use { zip ->
                zip.setLevel(Deflater.BEST_SPEED)
                val manifestBytes = manifest.toJson().toByteArray(Charsets.UTF_8)
                zip.putNextEntry(entry(BackupManifest.NAME, now))
                zip.write(manifestBytes)
                zip.closeEntry()
                var bytesDone = 0L
                items.forEachIndexed { index, item ->
                    zip.putNextEntry(entry(item.path, now))
                    val digest = MessageDigest.getInstance("SHA-256")
                    var copied = 0L
                    item.file.inputStream().use { input ->
                        val buffer = ByteArray(BUFFER)
                        while (true) {
                            if (isCancelled()) throw BackupCancelledException()
                            val n = input.read(buffer)
                            if (n < 0) break
                            digest.update(buffer, 0, n)
                            zip.write(buffer, 0, n)
                            copied += n
                        }
                    }
                    zip.closeEntry()
                    if (copied != item.size || hex(digest.digest()) != item.sha256) {
                        throw BackupException("${item.path} changed while the backup ran", failure = BackupFailure.CHANGED_DURING_BACKUP)
                    }
                    bytesDone += copied
                    onProgress(BackupProgress(index + 1, items.size, bytesDone, bytesTotal))
                }
            }
            destination.finish(name)
            return BackupResult(name, manifest, counting.count)
        } catch (e: Throwable) {
            if (started) runCatching { destination.abort(name) }
            throw e
        } finally {
            work.deleteRecursively()
        }
    }

    /**
     * [run], then reads the finished file back from the destination: its size must equal what was written (or be unknown, as on a provider that reports none) and
     * every entry must read with a valid CRC and match the manifest ([BackupVerifier.verifyStream]). A backup that
     * does not verify is deleted and reported as [BackupFailure.VERIFY_FAILED]. This reads the data without a
     * seekable file, because a cloud provider may not support random access.
     */
    fun runVerified(
        destination: BackupDestination,
        now: Long = System.currentTimeMillis(),
        onProgress: (BackupProgress) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): BackupResult {
        val result = run(destination, now, onProgress, isCancelled)
        try {
            val listed = destination.list().firstOrNull { it.name == result.name }
            val ok = listed != null && (listed.size == result.zipBytes || listed.size == SIZE_UNKNOWN) &&
                destination.openInput(result.name).use { BackupVerifier.verifyStream(it, result.manifest, isCancelled) }
            if (!ok) throw BackupException("${result.name} did not verify after writing", failure = BackupFailure.VERIFY_FAILED)
        } catch (e: BackupCancelledException) {
            runCatching { destination.delete(result.name) }
            throw e
        } catch (e: BackupException) {
            runCatching { destination.delete(result.name) }
            throw e
        } catch (e: Exception) {
            runCatching { destination.delete(result.name) }
            throw BackupException("${result.name} could not be read back", e, BackupFailure.VERIFY_FAILED)
        }
        return result
    }

    private fun entry(path: String, now: Long) = ZipEntry(path).apply { time = now }

    private fun collect(dir: File, prefix: String): List<Pair<String, File>> {
        if (!dir.isDirectory) return emptyList()
        return dir.walkTopDown().filter { it.isFile && !java.nio.file.Files.isSymbolicLink(it.toPath()) }
            .map { prefix + it.relativeTo(dir).invariantSeparatorsPath to it }
            .sortedBy { it.first }
            .toList()
    }

    private fun hashed(path: String, file: File, isCancelled: () -> Boolean): Item {
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                if (isCancelled()) throw BackupCancelledException()
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
                size += n
            }
        }
        return Item(path, file, size, hex(digest.digest()))
    }

    private class CountingOutputStream(private val out: OutputStream) : OutputStream() {
        var count = 0L
            private set

        override fun write(b: Int) { out.write(b); count++ }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); count += len }
        override fun flush() = out.flush()
        override fun close() = out.close()
    }

    companion object {
        const val BUFFER = 64 * 1024

        /** What a provider that gives no size reports. A real backup is never empty, so 0 means unknown. */
        const val SIZE_UNKNOWN = 0L

        fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

        fun sha256(input: InputStream, limit: Long = Long.MAX_VALUE): Pair<Long, String> {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(BUFFER)
            var total = 0L
            while (total <= limit) {
                val n = input.read(buffer, 0, minOf(buffer.size.toLong(), limit - total + 1).toInt())
                if (n < 0) break
                digest.update(buffer, 0, n)
                total += n
            }
            return total to hex(digest.digest())
        }
    }
}
