package dev.pfongkye.ideas.expenses.imports

import dev.pfongkye.ideas.data.Settings

/** [ReceiptFolderStore] kept in the app settings (SharedPreferences). */
class SettingsReceiptFolderStore(private val settings: Settings) : ReceiptFolderStore {
    override var treeUri: String?
        get() = settings.receiptFolderUri
        set(value) { settings.receiptFolderUri = value }
    override var nameFilter: String
        get() = settings.receiptFolderFilter
        set(value) { settings.receiptFolderFilter = value }
    override var autoCheck: Boolean
        get() = settings.receiptFolderAuto
        set(value) { settings.receiptFolderAuto = value }
    override var lastCheckAt: Long
        get() = settings.receiptFolderLastCheck
        set(value) { settings.receiptFolderLastCheck = value }
    override var lastResult: ImportSummary?
        get() = settings.receiptFolderLastResult?.split(',')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 4 }
            ?.let { ImportSummary(it[0], it[1], it[2], it[3]) }
        set(value) { settings.receiptFolderLastResult = value?.let { "${it.imported},${it.duplicates},${it.unsupported},${it.failed}" } }
    override var status: ReceiptFolderStatus
        get() = ReceiptFolderStatus.entries.firstOrNull { it.name == settings.receiptFolderStatus }
            ?: if (settings.receiptFolderUri == null) ReceiptFolderStatus.NOT_SET else ReceiptFolderStatus.OK
        set(value) { settings.receiptFolderStatus = value.name }
    override var seen: Set<String>
        get() = settings.receiptFolderSeen
        set(value) { settings.receiptFolderSeen = value }
}
