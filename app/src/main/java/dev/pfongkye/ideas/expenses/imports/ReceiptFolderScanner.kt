package dev.pfongkye.ideas.expenses.imports

import java.io.InputStream

/** What one check of the watched folder did. */
sealed interface ScanResult {
    data object NotSet : ScanResult

    data object NeedsRepick : ScanResult

    data class Done(val summary: ImportSummary) : ScanResult
}

/**
 * Imports the new receipts of the watched folder through the shared [ReceiptImporter] (hash dedup, remembered forever).
 * Direct children only. The user's files are never modified: they are listed and read. A lost permission sets
 * NEEDS_REPICK and imports nothing.
 */
class ReceiptFolderScanner(
    private val store: ReceiptFolderStore,
    private val lister: FolderLister,
    private val importer: ReceiptImporter,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun scan(): ScanResult {
        val tree = store.treeUri ?: return ScanResult.NotSet
        val entries = try {
            if (!lister.hasPermission(tree)) throw SecurityException("permission lost")
            lister.list(tree)
        } catch (e: SecurityException) {
            store.status = ReceiptFolderStatus.NEEDS_REPICK
            store.lastCheckAt = now()
            return ScanResult.NeedsRepick
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // Provider hiccup: not a lost permission, report a failed check and try again later.
            store.status = ReceiptFolderStatus.OK
            store.lastCheckAt = now()
            store.lastResult = ImportSummary(failed = 1)
            return ScanResult.Done(ImportSummary(failed = 1))
        }
        val filter = store.nameFilter.trim().lowercase()
        val seen = store.seen.toMutableSet()
        var total = ImportSummary()
        for (entry in entries) {
            if (entry.isDirectory) continue
            if (filter.isNotEmpty() && filter !in entry.name.lowercase()) continue
            if (entry.signature in seen) continue
            val source = object : ReceiptSource {
                override val name = entry.name
                override val mime = entry.mime
                override fun open(): InputStream? = lister.open(tree, entry)
            }
            // Files of another type are ignored quietly: a folder holds more than receipts.
            if (ReceiptImporter.extensionOf(source) == null) continue
            val outcome = importer.importOne(source, ImportDedup.REMEMBERED)
            if (outcome != ImportOutcome.FAILED) seen += entry.signature
            total += ImportSummary.of(outcome)
        }
        store.seen = seen.toList().takeLast(MAX_SEEN).toSet()
        store.status = ReceiptFolderStatus.OK
        store.lastCheckAt = now()
        store.lastResult = total
        return ScanResult.Done(total)
    }

    companion object {
        private const val MAX_SEEN = 2000
    }
}
