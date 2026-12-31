package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.data.BudgetAlertStateEntity
import dev.pfongkye.ideas.data.BudgetEntity
import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import dev.pfongkye.ideas.data.ExpenseDao
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.ExpenseReceiptInfoEntity
import dev.pfongkye.ideas.data.MerchantCategoryEntity
import dev.pfongkye.ideas.data.PendingReceiptEntity
import dev.pfongkye.ideas.data.PendingReceiptState
import dev.pfongkye.ideas.data.ProductAliasEntity
import dev.pfongkye.ideas.data.ProductEntity
import dev.pfongkye.ideas.data.PurchasedItemEntity
import dev.pfongkye.ideas.data.ReceiptLineEntity
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Currency
import java.util.Locale

/** A budget that just reached [level]. The screens show it and the notifier posts it. */
data class BudgetAlertEvent(val budget: BudgetEntity, val month: String, val level: BudgetLevel, val status: BudgetStatus)

/** "Same as [productName]?": the receipt name with this [key] looks like the existing product [productId] but is not sure enough to link alone. */
data class ProductSuggestion(val key: String, val productId: Long, val productName: String)

/**
 * The question to ask after the user gave expense [expenseId] the category [categoryId]: the merchant [merchantKey] has
 * similar expenses, see [SimilarExpenses.Analysis]. [similar] are all of them, so the screen can show and apply them.
 */
data class CategoryPropagation(
    val expenseId: Long,
    val merchantKey: String,
    val categoryId: Long,
    val analysis: SimilarExpenses.Analysis,
    val similar: List<ExpenseEntity>,
)

/**
 * What a household phone knows about the product of a received line: its [name] and [barcode]. They only name a product
 * this phone has to create; a product that already matches the line keeps its own.
 */
data class ProductSeed(val name: String?, val barcode: String?)

/** What happened to an add, rename or remove of a category. */
enum class CategoryResult { OK, EMPTY, DUPLICATE, LAST_ACTIVE, NOT_FOUND }

/** Stores expenses, keeps the items bought before and the budgets, and says which budgets just crossed a threshold. */
class ExpenseRepository(
    val dao: ExpenseDao,
    val receipts: ReceiptStore? = null,
    /** The household sync log. Null in tests that do not sync: then nothing but the expense tables is touched. */
    private val syncLog: dev.pfongkye.ideas.sync.SyncLog? = null,
    /** The currency code new expenses use. */
    val currency: () -> String = { defaultCurrency() },
) {
    /** Makes the read, write, read sequence of [save] run one at a time, so two quick saves cannot see the same "before" level. */
    private val saveLock = Mutex()

    /** Makes add, rename and remove of categories run one at a time, so their check and write cannot interleave. */
    private val categoryLock = Mutex()

    /** Makes finding, creating, renaming and merging products run one at a time, so a key never gets two products. */
    private val productLock = Mutex()

    /** Adds the default categories the first time. Safe to call again. */
    suspend fun ensureSeeded() {
        if (dao.categoryCount() > 0) return
        dao.insertCategories(
            ExpenseCategories.defaults.mapIndexed { i, c ->
                ExpenseCategoryEntity(name = c.name, iconKey = c.iconKey, color = c.color, sort = i, builtin = true, key = c.name)
            },
        )
    }

    /** The active categories as the parsers need them. */
    suspend fun parserCategories(): List<ParserCategory> =
        dao.activeCategories().map { ParserCategory(it.id, it.key, if (it.builtin) null else it.name) }

    /**
     * Adds a category named [name], or brings back a removed one with the same label (it takes the typed name).
     * [labelOf] gives the name the user sees for a category, which a default one translates.
     */
    suspend fun addCategory(name: String, labelOf: (ExpenseCategoryEntity) -> String = { it.name }): CategoryResult = categoryLock.withLock {
        val typed = name.trim()
        if (typed.isEmpty()) return@withLock CategoryResult.EMPTY
        val all = dao.categories()
        val wanted = same(typed)
        if (all.any { !it.archived && same(labelOf(it)) == wanted }) return@withLock CategoryResult.DUPLICATE
        val sort = (all.maxOfOrNull { it.sort } ?: -1) + 1
        val archived = all.firstOrNull { it.archived && same(labelOf(it)) == wanted }
        if (archived != null) {
            dao.updateCategory(archived.copy(name = typed, builtin = false, archived = false, sort = sort))
        } else {
            val look = ExpenseCategories.palette[all.size % ExpenseCategories.palette.size]
            dao.insertCategory(ExpenseCategoryEntity(name = typed, iconKey = look.first, color = look.second, sort = sort, builtin = false))
        }
        CategoryResult.OK
    }

    /** Gives an active category the name [name]. A default one then shows this text instead of its translation. */
    suspend fun renameCategory(id: Long, name: String, labelOf: (ExpenseCategoryEntity) -> String = { it.name }): CategoryResult = categoryLock.withLock {
        val typed = name.trim()
        if (typed.isEmpty()) return@withLock CategoryResult.EMPTY
        val all = dao.activeCategories()
        val target = all.firstOrNull { it.id == id } ?: return@withLock CategoryResult.NOT_FOUND
        if (all.any { it.id != id && same(labelOf(it)) == same(typed) }) return@withLock CategoryResult.DUPLICATE
        if (typed != labelOf(target)) dao.updateCategory(target.copy(name = typed, builtin = false))
        CategoryResult.OK
    }

    /**
     * Removes a category from the choices: it is archived, not deleted, so the expenses that use it keep its label. Its
     * budgets go. The last active category cannot be removed.
     */
    suspend fun removeCategory(id: Long): CategoryResult = categoryLock.withLock {
        val all = dao.activeCategories()
        val target = all.firstOrNull { it.id == id } ?: return@withLock CategoryResult.NOT_FOUND
        if (all.size <= 1) return@withLock CategoryResult.LAST_ACTIVE
        dao.updateCategory(target.copy(archived = true))
        dao.deleteBudgetsOfCategory(id)
        CategoryResult.OK
    }

    private fun same(label: String) = CategoryMatcher.comparable(label)

    /**
     * Inserts a new expense (id 0) or replaces an existing one together with its product [lines] (null keeps the lines it has), updates the items bought before for a new one, and returns
     * the budgets that crossed a threshold for the first time this month.
     */
    suspend fun save(expense: ExpenseEntity, lines: List<ReceiptLine>? = null): List<BudgetAlertEvent> = saveWithId(expense, lines).second

    /** Same as [save], and also returns the id of the row written, which a caller that links the expense to something else needs. */
    suspend fun saveWithId(given: ExpenseEntity, lines: List<ReceiptLine>? = null): Pair<Long, List<BudgetAlertEvent>> = saveLock.withLock {
        // A new expense with no category (nothing chosen, nothing the parsers found) follows what is known of its merchant.
        val expense = if (given.id == 0L && given.categoryId == null) given.copy(categoryId = rememberedCategory(given.title)) else given
        val old = if (expense.id != 0L) dao.expense(expense.id) else null
        val scopes = listOfNotNull(MonthRange.ofEpochDay(expense.dateDay) to expense.categoryId, old?.let { MonthRange.ofEpochDay(it.dateDay) to it.categoryId }).distinct()
        val before = statusesOf(scopes)
        val id = saveWithProducts(expense, lines, old)
        if (old == null) rememberItem(expense.copy(id = id))
        // A receipt that was replaced or removed in the edit is no longer needed.
        if (old?.receiptPath != null && old.receiptPath != expense.receiptPath) receipts?.delete(old.receiptPath)
        id to alertsSince(scopes, before)
    }

    /** The budget statuses of each (month, category) scope, read now. */
    private suspend fun statusesOf(scopes: List<Pair<MonthRange, Long?>>): Map<Pair<MonthRange, Long?>, Map<BudgetEntity, BudgetStatus>> =
        scopes.associateWith { statuses(it.first, it.second) }

    /**
     * The alerts to raise now that the scopes changed from [before]: for each budget that rose to a level not yet
     * notified this month, the event, and the alert state is stored. Shared by a local save and by a household sync, so
     * both alert the same way.
     */
    private suspend fun alertsSince(
        scopes: List<Pair<MonthRange, Long?>>,
        before: Map<Pair<MonthRange, Long?>, Map<BudgetEntity, BudgetStatus>>,
    ): List<BudgetAlertEvent> {
        val events = mutableListOf<BudgetAlertEvent>()
        for (scope in scopes) {
            val after = statuses(scope.first, scope.second)
            val month = scope.first.key
            for ((budget, status) in after) {
                val previous = before.getValue(scope).entries.firstOrNull { it.key.id == budget.id }?.value?.level ?: BudgetLevel.OK
                val last = dao.alertLevel(budget.id, month)?.let { BudgetLevel.entries[it] } ?: BudgetLevel.OK
                val notify = BudgetAlerts.evaluate(previous, status.level, last) ?: continue
                dao.putAlertState(BudgetAlertStateEntity(budget.id, month, notify.ordinal))
                events += BudgetAlertEvent(budget, month, notify, status)
            }
        }
        return events
    }

    // Categories shared by the expenses of a merchant

    /** The id of the default "Other" category, or null when it does not exist. */
    private suspend fun defaultCategoryId(): Long? = dao.categories().firstOrNull { it.key == DEFAULT_CATEGORY_KEY }?.id

    /**
     * The category a new expense titled [title] gets when the user chose none: first what the user decided for this
     * merchant, then the one category all similar expenses already share. Null when neither applies. An archived
     * category is never used. The parsers' keyword matching runs before this in the screens and wins when it finds one.
     */
    suspend fun rememberedCategory(title: String): Long? {
        val key = SimilarExpenses.merchantKey(title)
        if (key.isEmpty()) return null
        val active = dao.activeCategories().map { it.id }.toSet()
        dao.merchantCategory(key)?.takeIf { !it.kept && it.categoryId in active }?.let { return it.categoryId }
        val similar = SimilarExpenses.findSimilar(title, 0, dao.allExpenses())
        return SimilarExpenses.agreedCategory(defaultCategoryId(), similar)?.takeIf { it in active }
    }

    /**
     * The question to ask after expense [expenseId] was saved with a category the user chose, or null when there is
     * none: no category, the default one, no similar expense, or the user already kept this exact conflict as it is.
     * Reads only: nothing is changed before [applyCategory].
     */
    suspend fun categoryPropagation(expenseId: Long): CategoryPropagation? {
        val expense = dao.expense(expenseId) ?: return null
        val categoryId = expense.categoryId ?: return null
        val default = defaultCategoryId()
        if (categoryId == default) return null
        val key = SimilarExpenses.merchantKey(expense.title)
        if (key.isEmpty()) return null
        val similar = SimilarExpenses.findSimilar(expense, dao.allExpenses())
        val analysis = SimilarExpenses.analyse(categoryId, default, similar)
        if (analysis is SimilarExpenses.Analysis.NoSimilar) return null
        if (analysis is SimilarExpenses.Analysis.Conflict && dao.merchantCategory(key)?.let { it.kept && it.categoryId == categoryId } == true) return null
        return CategoryPropagation(expenseId, key, categoryId, analysis, similar)
    }

    /**
     * Gives all [expenseIds] the category [categoryId] and remembers it for the merchant [merchantKey], so its next
     * expenses and bank drafts get it too. Only called after the user said yes.
     */
    suspend fun applyCategory(expenseIds: List<Long>, categoryId: Long, merchantKey: String, now: Long = System.currentTimeMillis()) {
        saveLock.withLock {
            expenseIds.distinct().chunked(SQL_CHUNK).forEach { dao.setCategory(it, categoryId) }
            if (merchantKey.isNotEmpty()) dao.putMerchantCategory(MerchantCategoryEntity(merchantKey, categoryId, kept = false, updated = now))
        }
    }

    /**
     * The user looked at the similar expenses of [merchantKey] and chose to leave them. The prompt for the same
     * [categoryId] does not come back; nothing is remembered as the merchant's category. A category the user already
     * chose for the merchant stays: the single row of the merchant is not replaced by the marker (the prompt may then
     * come back for this conflict, which costs a tap, where losing the memory would silently stop auto-assignment).
     */
    suspend fun rememberKeepAsIs(merchantKey: String, categoryId: Long, now: Long = System.currentTimeMillis()) {
        if (merchantKey.isEmpty()) return
        if (dao.merchantCategory(merchantKey)?.kept == false) return
        dao.putMerchantCategory(MerchantCategoryEntity(merchantKey, categoryId, kept = true, updated = now))
    }

    /**
     * Deletes the row, and its product lines with it. The receipt file stays until [finalizeDelete], so that undo can bring
     * the expense back whole. Returns the lines that went, to hand back to [restore].
     */
    suspend fun delete(expense: ExpenseEntity): List<ReceiptLine> {
        val lines = linesOf(expense.id)
        dao.deleteExpense(expense)
        return lines
    }

    /**
     * Replaces the product lines of the saved expense [expenseId] with those of a new reading, and leaves every other field
     * as the user saved it. A reading that found no product changes nothing. Returns whether the lines were replaced.
     */
    suspend fun replaceLines(expenseId: Long, lines: List<ReceiptLine>): Boolean {
        if (lines.isEmpty()) return false
        return saveLock.withLock {
            val expense = dao.expense(expenseId) ?: return@withLock false
            saveWithProducts(expense, lines, expense)
            true
        }
    }

    suspend fun expense(id: Long): ExpenseEntity? = dao.expense(id)

    /** The product lines of an expense, in receipt order. */
    suspend fun linesOf(expenseId: Long): List<ReceiptLine> = dao.receiptLines(expenseId).map { it.toLine() }

    /** The undo time of a deleted expense is over: deletes its receipt file. */
    fun finalizeDelete(expense: ExpenseEntity) = receipts?.delete(expense.receiptPath)

    /** What was bought with this barcode, or null. */
    suspend fun itemByBarcode(code: String): PurchasedItemEntity? = dao.purchasedItem(code)

    /** Deletes the receipt files no expense refers to. */
    /** Deletes receipt files no expense refers to. Files younger than [minAgeMs] stay, they may belong to an open sheet. */
    suspend fun sweepReceipts(minAgeMs: Long = RECEIPT_SWEEP_MIN_AGE_MS) =
        receipts?.sweep((dao.receiptPaths() + dao.pendingReceiptPaths()).toSet(), minAgeMs)

    // Receipts read in the background

    /** Receipts being read or waiting for the user, newest first. */
    fun observePending(): Flow<List<PendingReceipt>> = combine(dao.observePendingReceipts(), dao.observePendingLines()) { list, lines ->
        val byId = lines.groupBy { it.pendingId }
        list.map { row -> PendingReceipt.of(row, byId[row.id].orEmpty().map { it.toLine() }) }
    }

    suspend fun pending(id: String): PendingReceipt? = dao.pendingReceipt(id)?.let { PendingReceipt.of(it, dao.pendingLines(id).map { l -> l.toLine() }) }

    /** Records that the receipt file [receiptPath] is being read. The file is then kept until the draft is saved or discarded. */
    suspend fun createPending(receiptPath: String, now: Long = System.currentTimeMillis(), contentHash: String? = null): PendingReceipt {
        val entity = PendingReceiptEntity(
            id = UUID.randomUUID().toString(),
            receiptPath = receiptPath,
            contentHash = contentHash,
            state = PendingReceiptState.RUNNING,
            createdAt = now,
            updatedAt = now,
        )
        dao.putPendingReceipt(entity)
        return PendingReceipt.of(entity)
    }

    /** Whether a receipt that is still a draft, or a saved expense, has the file hash [hash]. A discarded or deleted one no longer counts. */
    suspend fun hasLivePendingHash(hash: String): Boolean = dao.pendingWithHash(hash) > 0 || dao.receiptInfoWithHash(hash) > 0

    /** Whether a file with this hash was ever imported by a share or a folder check, see [rememberImportedHash]. */
    suspend fun wasImported(hash: String): Boolean = dao.importedHashCount(hash) > 0

    suspend fun rememberImportedHash(hash: String, now: Long = System.currentTimeMillis()) =
        dao.rememberImportedHash(dev.pfongkye.ideas.data.ImportedReceiptHashEntity(hash, now))

    /** Stores what the reading found, with the product [lines]. Returns the updated draft, or null when it was discarded meanwhile. */
    suspend fun markDone(id: String, draft: ExpenseDraft, lines: List<ReceiptLine> = emptyList(), now: Long = System.currentTimeMillis()): PendingReceipt? {
        val row = dao.pendingReceipt(id) ?: return null
        val done = row.copy(
            state = PendingReceiptState.DONE,
            problem = null,
            amountMinor = draft.amountMinor,
            title = draft.title,
            categoryId = draft.categoryId,
            categoryKey = draft.categoryKey,
            dateDay = draft.date?.toEpochDay(),
            quantity = draft.quantity,
            updatedAt = now,
        ).withReading(draft.payments, draft.store)
        // A reading that finds no product keeps the ones of the previous reading.
        val kept = if (lines.isEmpty()) dao.pendingLines(id).map { it.toLine() } else lines
        return if (dao.updatePendingWithLines(done, kept.toPendingEntities(id)) > 0) PendingReceipt.of(done, kept) else null
    }

    suspend fun markFailed(id: String, problem: ReceiptProblem, now: Long = System.currentTimeMillis()): PendingReceipt? {
        val row = dao.pendingReceipt(id) ?: return null
        val failed = row.copy(state = PendingReceiptState.FAILED, problem = problem.name, updatedAt = now)
        return if (dao.updatePendingReceipt(failed) > 0) PendingReceipt.of(failed) else null
    }

    /**
     * Puts a failed or read draft back to RUNNING for a new reading. Returns false when it does not exist. The products of
     * the previous reading stay stored: [markDone] replaces them when the new reading finds some and keeps them otherwise.
     */
    suspend fun markRunning(id: String, now: Long = System.currentTimeMillis()): Boolean {
        val row = dao.pendingReceipt(id) ?: return false
        val reset = row.copy(
            state = PendingReceiptState.RUNNING, problem = null, amountMinor = null, title = null, categoryId = null,
            categoryKey = null, dateDay = null, quantity = null, updatedAt = now,
        ).withReading(null, null)
        return dao.updatePendingWithLines(reset, dao.pendingLines(id)) > 0
    }

    /** The ids of the drafts that are still RUNNING. After a restart or a restore their work may be gone. */
    suspend fun runningPendingIds(): List<String> = dao.runningPendingReceipts().map { it.id }

    /** Removes the draft. Its file goes too, unless an expense already refers to it. */
    suspend fun discardPending(id: String) {
        val row = dao.pendingReceipt(id) ?: return
        dao.deletePendingReceipt(id)
        if (row.receiptPath !in dao.receiptPaths()) receipts?.delete(row.receiptPath)
    }

    /**
     * Saves [expense] (which must carry the receipt file of the draft) and then removes the draft row. The expense row
     * is written first, so the file is always referenced by one of the two and never orphaned.
     */
    suspend fun completePending(id: String, expense: ExpenseEntity, lines: List<ReceiptLine>? = null): List<BudgetAlertEvent> =
        completePendingWithId(id, expense, lines).second

    /** Same as [completePending], and also returns the id of the expense, for the offer to link it to a bank draft. */
    suspend fun completePendingWithId(id: String, expense: ExpenseEntity, lines: List<ReceiptLine>? = null): Pair<Long, List<BudgetAlertEvent>> {
        val row = dao.pendingReceipt(id)
        val saved = saveWithId(if (row != null && expense.receiptPath == null) expense.copy(receiptPath = row.receiptPath) else expense, lines)
        dao.putReceiptInfoAndDeletePending(row?.toReceiptInfo(saved.first), id)
        return saved
    }

    /** This draft with the payments and the shop block of a reading, or with none of them. The date stays in `dateDay`. */
    private fun PendingReceiptEntity.withReading(payments: ReceiptPayments?, store: ReceiptStoreInfo?) = copy(
        storeName = store?.name, storeAddress = store?.address, storePostcode = store?.postcode, storeTown = store?.town,
        receiptMinute = store?.timeMinuteOfDay,
        receiptTotalMinor = payments?.totalMinor, payCardMinor = payments?.cardMinor, payVoucherMinor = payments?.voucherMinor,
        payCashMinor = payments?.cashMinor, payOtherMinor = payments?.otherMinor, discountMinor = payments?.discountMinor,
    )

    /** What the draft knows about its receipt, kept with the saved expense [expenseId]. Null when it knows nothing. */
    private fun PendingReceiptEntity.toReceiptInfo(expenseId: Long): ExpenseReceiptInfoEntity? {
        val info = ExpenseReceiptInfoEntity(
            expenseId = expenseId, contentHash = contentHash,
            storeName = storeName, storeAddress = storeAddress, storePostcode = storePostcode, storeTown = storeTown,
            receiptDay = dateDay, receiptMinute = receiptMinute, receiptTotalMinor = receiptTotalMinor,
            payCardMinor = payCardMinor, payVoucherMinor = payVoucherMinor, payCashMinor = payCashMinor,
            payOtherMinor = payOtherMinor, discountMinor = discountMinor,
        )
        val empty = info.copy(expenseId = 0, receiptDay = null) == ExpenseReceiptInfoEntity(expenseId = 0)
        return info.takeUnless { empty }
    }

    /** What the draft [row] knows about its receipt, as the info of the expense [expenseId], for the linker. */
    internal fun receiptInfoOf(row: PendingReceiptEntity, expenseId: Long): ExpenseReceiptInfoEntity? = row.toReceiptInfo(expenseId)

    /** The receipt info kept with the expense [expenseId], or null. */
    suspend fun receiptInfo(expenseId: Long): ExpenseReceiptInfoEntity? = dao.receiptInfo(expenseId)

    /**
     * Puts back a deleted expense with its id and its product [lines] (undo). Does not alert. The [info] the expense had
     * (deleting the expense removed it with the cascade) comes back with it, with the bank link dropped when that
     * movement is gone.
     */
    suspend fun restore(expense: ExpenseEntity, lines: List<ReceiptLine> = emptyList(), info: ExpenseReceiptInfoEntity? = null) {
        saveWithProducts(expense, lines, null)
        if (info != null) {
            val bank = info.bankTxId?.takeIf { dao.bankTransactionCount(it) > 0 }
            dao.putReceiptInfo(info.copy(expenseId = expense.id, bankTxId = bank))
        }
    }


    // Household sync

    /**
     * Runs [block], which applies data received from another phone, with every write lock of this repository held and
     * inside one transaction with the sync guard on (the triggers write no "changed here" marks for it). The locks are
     * taken before the transaction starts, in the order every save uses (save, category, product), so a local save and
     * a sync cannot wait for each other. Afterwards the budgets of the months and categories the block touched are
     * checked like after a local save, and the events are returned for the notifier. Receipt files of expenses the
     * block deleted are removed once the transaction is committed.
     */
    internal suspend fun <T> writeSynced(block: suspend (SyncedWriter) -> T): Pair<T, List<BudgetAlertEvent>> {
        val log = checkNotNull(syncLog) { "The repository was built without a sync log" }
        return saveLock.withLock {
            categoryLock.withLock {
                productLock.withLock {
                    val writer = SyncedWriter()
                    val result = log.withGuard {
                        val value = block(writer)
                        value to alertsSince(writer.scopes, writer.before)
                    }
                    writer.deletedReceipts.forEach { receipts?.delete(it) }
                    result
                }
            }
        }
    }

    /**
     * Runs [block], a local change of several expenses that must be one unit (linking a receipt to a bank movement), with
     * the write locks held in the order of [writeSynced]. Unlike [writeSynced] the sync guard stays off, so the household
     * sees an edit for the expense that stays and a delete (tombstone) for the one that goes. The budget alerts of the
     * months and categories the block touched are returned, as after a save. Files named in `deletedReceipts` are removed
     * once the block is done.
     */
    internal suspend fun <T> writeLocal(block: suspend (SyncedWriter) -> T): Pair<T, List<BudgetAlertEvent>> =
        saveLock.withLock {
            categoryLock.withLock {
                productLock.withLock {
                    val writer = SyncedWriter()
                    val value = block(writer)
                    val events = alertsSince(writer.scopes, writer.before)
                    writer.deletedReceipts.forEach { receipts?.delete(it) }
                    value to events
                }
            }
        }

    /**
     * The writes the sync engine may make inside [writeSynced]. No item is remembered, no merchant category is learned and
     * no alert is raised per expense: a received expense is somebody else's purchase.
     */
    internal inner class SyncedWriter {
        internal val scopes = mutableListOf<Pair<MonthRange, Long?>>()
        internal val before = mutableMapOf<Pair<MonthRange, Long?>, Map<BudgetEntity, BudgetStatus>>()
        internal val deletedReceipts = mutableListOf<String>()

        internal suspend fun touch(expense: ExpenseEntity) {
            val scope = MonthRange.ofEpochDay(expense.dateDay) to expense.categoryId
            if (scope in before) return
            scopes += scope
            before[scope] = statuses(scope.first, scope.second)
        }

        /** Inserts ([old] null, the id of [expense] is ignored) or replaces [old] with [expense] and its [lines]. Returns the row id. */
        suspend fun save(expense: ExpenseEntity, lines: List<ReceiptLine>, seeds: List<ProductSeed?>, old: ExpenseEntity?): Long {
            old?.let { touch(it) }
            touch(expense)
            return writeWithProducts(if (old != null) expense.copy(id = old.id) else expense.copy(id = 0), lines, old, seeds)
        }

        suspend fun delete(expense: ExpenseEntity) {
            touch(expense)
            dao.deleteExpense(expense)
            expense.receiptPath?.let { deletedReceipts += it }
        }
    }

    // Product inventory

    /**
     * Saves the expense with its product [lines] (null keeps the stored ones). Products made for the save, and those the
     * [old] lines had, go again when no line refers to them, so a failed save or an edit leaves none behind.
     */
    private suspend fun saveWithProducts(expense: ExpenseEntity, lines: List<ReceiptLine>?, old: ExpenseEntity?): Long =
        productLock.withLock { writeWithProducts(expense, lines, old) }

    /** The body of [saveWithProducts], for a caller that already holds [productLock]. [seeds] are per line, see [ProductSeed]. */
    private suspend fun writeWithProducts(expense: ExpenseEntity, lines: List<ReceiptLine>?, old: ExpenseEntity?, seeds: List<ProductSeed?> = emptyList()): Long {
        val created = mutableListOf<Long>()
        val replaced = if (lines != null && old != null) dao.receiptLines(old.id).mapNotNull { it.productId } else emptyList()
        try {
            return dao.saveExpense(expense, lines?.toEntities(expense.id)?.withProducts(expense.barcode, created, lines.map { it.confirmedProductId }, seeds))
        } finally {
            val candidates = (created + replaced).distinct()
            if (candidates.isNotEmpty()) withContext(NonCancellable) { dao.deleteUnusedProducts(candidates) }
        }
    }

    /**
     * Gives each line the product its name stands for: the one an alias points to, else a new one (its id added to
     * [created]). With one line and a [barcode] the product with that barcode wins, and a product without barcode gets
     * it. A name that already belongs to another product keeps that alias.
     */
    private suspend fun List<ReceiptLineEntity>.withProducts(barcode: String?, created: MutableList<Long>, confirmed: List<Long?> = emptyList(), seeds: List<ProductSeed?> = emptyList()): List<ReceiptLineEntity> {
        val code = barcode?.trim()?.takeIf { it.isNotEmpty() && size == 1 }
        var known: List<KnownProduct>? = null
        return mapIndexed { index, line ->
            val key = ProductNormaliser.key(line.name)
            if (key.isEmpty()) return@mapIndexed line
            val byCode = code?.let { dao.productByBarcode(it) }
            val alias = dao.aliasTarget(key)
            // A product the user confirmed in the sheet, when it still exists. Its alias is written here, with the save.
            val chosen = if (byCode == null && alias == null) confirmed.getOrNull(index)?.takeIf { dao.product(it) != null } else null
            val fuzzy = if (byCode == null && alias == null && chosen == null) {
                val products = known ?: knownProducts().also { known = it }
                ProductMatcher.best(key, line.unit.orEmpty(), line.unitPriceMinor, products)?.takeIf { it.level == MatchLevel.AUTO }
            } else null
            val reused = byCode?.id ?: alias ?: chosen ?: fuzzy?.product?.id
            val seed = seeds.getOrNull(index)
            val id = reused ?: newProduct(seed?.name?.trim()?.takeIf { it.isNotEmpty() } ?: line.name.trim(), key, seed?.barcode).also { new ->
                created += new
                // Later lines of this receipt may be a spelling of this new product.
                known = known?.plus(KnownProduct(new, line.name.trim(), listOf(key), line.unit, line.unitPriceMinor))
            }
            if (fuzzy != null || chosen != null) dao.putAlias(ProductAliasEntity(key, id))
            if (reused != null) known = known?.map { if (it.id == id && key !in it.keys) it.copy(keys = it.keys + key) else it }
            if (code != null && byCode == null) dao.product(id)?.takeIf { it.barcode == null }?.let { dao.updateProduct(it.copy(barcode = code)) }
            if (byCode != null && alias == null) dao.putAlias(ProductAliasEntity(key, id))
            line.copy(productId = id)
        }
    }

    /** The products with their keys, unit and last unit price, for [ProductMatcher]. A product bought in several units takes the latest. */
    suspend fun knownProducts(): List<KnownProduct> {
        val keys = dao.aliases().groupBy({ it.productId }, { it.aliasKey })
        val prices = dao.lastPrices().groupBy { it.productId }.mapValues { (_, rows) -> rows.maxByOrNull { it.day } }
        return dao.products().map { p ->
            val last = prices[p.id]
            KnownProduct(p.id, p.displayName, (keys[p.id].orEmpty() + p.normalisedKey).distinct(), last?.unit, last?.unitPriceMinor)
        }
    }

    /**
     * The "Same as X?" questions for receipt [lines] (null for a line the user has not finished): for each key with no exact
     * or alias product, the product [ProductMatcher] finds when it is not sure enough to link by itself. Lines that would be
     * linked on save are left out, as the user has nothing to decide. Read-only, so it does not take [productLock] and never
     * delays a save; a save that races it only makes the answer one edit old.
     */
    suspend fun suggestionsFor(lines: List<ReceiptLine?>): List<ProductSuggestion> {
        val wanted = lines.filterNotNull().map { it to ProductNormaliser.key(it.name) }.filter { (_, key) -> key.isNotEmpty() && dao.aliasTarget(key) == null }
        if (wanted.isEmpty()) return emptyList()
        val products = knownProducts()
        return wanted.mapNotNull { (line, key) ->
            ProductMatcher.best(key, line.quantity.unit.orEmpty(), line.unitPriceMinor, products)
                ?.takeIf { it.level == MatchLevel.SUGGEST }
                ?.let { ProductSuggestion(key, it.product.id, it.product.name) }
        }.distinctBy { it.key }
    }

    private suspend fun newProduct(name: String, key: String, barcode: String? = null): Long {
        val code = barcode?.trim()?.takeIf { it.isNotEmpty() && dao.productByBarcode(it) == null }
        val id = dao.insertProduct(ProductEntity(displayName = name, normalisedKey = key, barcode = code, createdAt = System.currentTimeMillis()))
        dao.putAlias(ProductAliasEntity(key, id))
        return id
    }

    /** Gives a product the name [name]. Its key does not change, so later receipts still find it. False when blank or unknown. */
    suspend fun renameProduct(id: Long, name: String): Boolean = productLock.withLock {
        val typed = name.trim()
        val product = dao.product(id)
        if (typed.isEmpty() || product == null) return@withLock false
        if (typed != product.displayName) dao.updateProduct(product.copy(displayName = typed))
        true
    }

    /**
     * Merges [sourceId] into [targetId]: the lines and the names of the source now belong to the target, so a later receipt
     * that says the source name lands on the target. False when the same, or when one does not exist.
     */
    suspend fun mergeProducts(sourceId: Long, targetId: Long): Boolean = productLock.withLock {
        if (sourceId == targetId) return@withLock false
        val source = dao.product(sourceId) ?: return@withLock false
        val target = dao.product(targetId) ?: return@withLock false
        dao.mergeProducts(source, target)
        true
    }

    /** Sets the category of a product, or null to follow the category of each expense. */
    suspend fun setProductCategory(id: Long, categoryId: Long?) = productLock.withLock {
        dao.product(id)?.let { dao.updateProduct(it.copy(categoryId = categoryId)) }
    }

    /** Links a barcode to a product. False when the product does not exist. */
    suspend fun setProductBarcode(id: Long, barcode: String?): Boolean = productLock.withLock {
        val product = dao.product(id) ?: return@withLock false
        dao.updateProduct(product.copy(barcode = barcode?.trim()?.takeIf { it.isNotEmpty() }))
        true
    }

    /** Spent against each budget that applies to [month] and [categoryId] (the overall budget and the category one). */
    suspend fun statuses(month: MonthRange, categoryId: Long?): Map<BudgetEntity, BudgetStatus> {
        val applicable = effectiveBudgets(dao.budgets(), month.key).filter { it.categoryId == null || it.categoryId == categoryId }
        return applicable.associateWith { b ->
            val spent = if (b.categoryId == null) dao.sumRange(month.startDay, month.endDay) else dao.sumRangeCategory(month.startDay, month.endDay, b.categoryId)
            BudgetStatus(b.limitMinor, spent, b.warnPercent)
        }
    }

    /** Sets, or removes when [limitMinor] is null or not positive, the repeating monthly limit of a category (null: overall). */
    suspend fun setBudget(categoryId: Long?, limitMinor: Long?, warnPercent: Int) {
        val existing = dao.budgetFor(categoryId, null)
        when {
            limitMinor == null || limitMinor <= 0 -> existing?.let { dao.deleteBudget(it.id) }
            existing == null -> dao.insertBudget(BudgetEntity(categoryId = categoryId, month = null, limitMinor = limitMinor, warnPercent = warnPercent.coerceIn(1, 100)))
            else -> dao.updateBudget(existing.copy(limitMinor = limitMinor, warnPercent = warnPercent.coerceIn(1, 100)))
        }
    }

    /** Remembers what was bought so it can be added again in one tap. The key is the barcode or the normalised name. */
    private suspend fun rememberItem(expense: ExpenseEntity) {
        val name = expense.title.trim()
        if (name.isEmpty()) return
        val key = expense.barcode?.takeIf { it.isNotBlank() } ?: ExpenseTextParser.normalize(name)
        val unit = expense.amountMinor / expense.quantity.coerceAtLeast(1)
        val old = dao.purchasedItem(key)
        dao.putPurchasedItem(
            PurchasedItemEntity(
                key = key,
                name = name,
                lastUnitPrice = unit,
                categoryId = expense.categoryId ?: old?.categoryId,
                timesBought = (old?.timesBought ?: 0) + 1,
                lastBoughtAt = expense.dateDay,
                barcode = expense.barcode ?: old?.barcode,
            ),
        )
    }

    /** Words the parser compares a typed title with. */
    suspend fun history(): List<HistoryItem> {
        val active = dao.activeCategories().map { it.id }.toSet()
        return dao.purchasedItems().map { HistoryItem(it.name, it.categoryId?.takeIf { id -> id in active }) }
    }

    /**
     * Deletes every expense, budget, item, category and bank draft, then adds the default categories again (without
     * Water). The bank rows go too: they point at expenses, and without them the remembered confirmed and dismissed
     * movements would hide purchases the user now has no record of. The bank connection itself (session, key) is not in
     * Room, so it is ended by the caller, see `BankSyncController.disconnect`.
     *
     * Deleting everything does not reach the other phones of a household: the rows are removed with the sync guard on,
     * so the triggers write no tombstones, and the sync tables are cleared with them. The caller must also leave the
     * household (see `ExpensesViewModel.deleteAll`), otherwise the next sync would bring the data back.
     */
    suspend fun deleteAll() {
        val log = syncLog
        if (log == null) {
            dao.clearAll()
        } else {
            log.withGuard {
                dao.clearAll()
                log.clearAll()
            }
        }
        receipts?.clear()
        ensureSeeded()
    }

    companion object {
        /** Key of the default category an expense without a real category shows as. */
        const val DEFAULT_CATEGORY_KEY = "Other"

        /** Ids per statement, under the old SQLite limit of 999 variables. */
        private const val SQL_CHUNK = 500

        const val RECEIPT_SWEEP_MIN_AGE_MS = 24L * 60 * 60 * 1000

        /** The currency of the phone's region, or EUR when there is none. */
        fun defaultCurrency(locale: Locale = Locale.getDefault()): String =
            runCatching { Currency.getInstance(locale).currencyCode }.getOrDefault("EUR")
    }
}
