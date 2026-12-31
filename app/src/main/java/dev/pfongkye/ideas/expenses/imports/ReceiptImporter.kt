package dev.pfongkye.ideas.expenses.imports

import dev.pfongkye.ideas.data.ImportException
import dev.pfongkye.ideas.data.MediaFiles
import dev.pfongkye.ideas.expenses.ExpenseRepository
import dev.pfongkye.ideas.expenses.ReceiptStore
import dev.pfongkye.ideas.expenses.ReceiptTypes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.security.MessageDigest

/**
 * A file offered for import: a shared uri or a file of the watched folder. Behind an interface so the importer does not
 * depend on Android and tests use fakes. [open] may throw (the file vanished, the permission is gone).
 */
interface ReceiptSource {
    val name: String?
    val mime: String?

    fun open(): InputStream?
}

/** How many files of one import ended in each way. */
data class ImportSummary(val imported: Int = 0, val duplicates: Int = 0, val unsupported: Int = 0, val failed: Int = 0) {
    operator fun plus(other: ImportSummary) = ImportSummary(
        imported + other.imported,
        duplicates + other.duplicates,
        unsupported + other.unsupported,
        failed + other.failed,
    )

    val isEmpty: Boolean get() = imported + duplicates + unsupported + failed == 0

    companion object {
        fun of(outcome: ImportOutcome) = when (outcome) {
            ImportOutcome.IMPORTED -> ImportSummary(imported = 1)
            ImportOutcome.DUPLICATE -> ImportSummary(duplicates = 1)
            ImportOutcome.UNSUPPORTED -> ImportSummary(unsupported = 1)
            ImportOutcome.FAILED -> ImportSummary(failed = 1)
        }
    }
}

enum class ImportOutcome { IMPORTED, DUPLICATE, UNSUPPORTED, FAILED }

/**
 * What counts as "already imported". A share is an explicit request, so only a receipt that is still a draft blocks it
 * (sharing again a receipt the user discarded imports it again). A folder check runs without being asked, so it
 * remembers every hash forever: a receipt the user discarded must not come back on the next check.
 */
enum class ImportDedup { LIVE_ONLY, REMEMBERED }

/**
 * The one import path of the share target and the watched folder. Each file is copied to the receipt store at once,
 * hashed (SHA-256 of the bytes), and kept as a pending receipt that the existing background reading ([enqueue]) picks
 * up, exactly like a photo taken in the app. A duplicate deletes its copy. The user's original is only read.
 */
class ReceiptImporter(
    private val repository: ExpenseRepository,
    private val store: ReceiptStore,
    /** Queues the background reading of a pending receipt id, see `ReceiptAnalysisScheduler.enqueue`. */
    private val enqueue: (String) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** One file at a time: a share and a folder check must not both import the same new file. */
    private val lock = Mutex()

    suspend fun import(sources: List<ReceiptSource>, dedup: ImportDedup): ImportSummary =
        sources.fold(ImportSummary()) { total, source -> total + ImportSummary.of(importOne(source, dedup)) }

    suspend fun importOne(source: ReceiptSource, dedup: ImportDedup): ImportOutcome = lock.withLock {
        withContext(Dispatchers.IO) { run(source, dedup) }
    }

    private suspend fun run(source: ReceiptSource, dedup: ImportDedup): ImportOutcome {
        val extension = extensionOf(source) ?: return ImportOutcome.UNSUPPORTED
        var name: String? = null
        // Once the pending row exists it owns the file, so a later failure must not delete it.
        var pendingCreated = false
        try {
            name = source.open()?.use { store.import(it, extension) } ?: return ImportOutcome.FAILED
            val file = store.file(name) ?: return ImportOutcome.FAILED
            if (extension == "pdf" && !ReceiptTypes.startsLikePdf(file)) {
                store.delete(name)
                return ImportOutcome.UNSUPPORTED
            }
            val hash = sha256(file.inputStream())
            val duplicate = repository.hasLivePendingHash(hash) || (dedup == ImportDedup.REMEMBERED && repository.wasImported(hash))
            if (duplicate) {
                store.delete(name)
                return ImportOutcome.DUPLICATE
            }
            val pending = repository.createPending(name, now(), hash)
            pendingCreated = true
            repository.rememberImportedHash(hash, now())
            enqueue(pending.id)
            return ImportOutcome.IMPORTED
        } catch (e: ImportException) {
            // Too large: the store already removed the partial file.
            return ImportOutcome.FAILED
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (!pendingCreated) name?.let(store::delete)
            throw e
        } catch (e: Exception) {
            if (!pendingCreated) name?.let(store::delete)
            return ImportOutcome.FAILED
        }
    }

    companion object {
        private val ALLOWED = setOf("pdf", "jpg", "png", "webp", "heic", "heif")

        /** The stored extension of [source], or null when it is not a PDF or an image. Text files are not receipts here. */
        fun extensionOf(source: ReceiptSource): String? =
            ReceiptTypes.extensionOf(MediaFiles.canonicalMime(source.mime, source.name))?.takeIf { it in ALLOWED }

        fun sha256(input: InputStream): String {
            val digest = MessageDigest.getInstance("SHA-256")
            input.use {
                val buffer = ByteArray(8192)
                while (true) {
                    val n = it.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
