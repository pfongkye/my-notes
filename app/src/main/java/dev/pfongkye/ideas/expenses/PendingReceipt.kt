package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.data.PendingReceiptEntity
import dev.pfongkye.ideas.data.PendingReceiptState
import java.time.LocalDate

/** A receipt photo read in the background, as the screens and the worker see it. */
data class PendingReceipt(
    val id: String,
    val receiptPath: String,
    val state: PendingReceiptState,
    /** Why the reading failed, when [state] is FAILED. */
    val problem: ReceiptProblem? = null,
    /** What the reading found, when [state] is DONE. May have no field at all. */
    val draft: ExpenseDraft? = null,
    /** The products the reading found, in receipt order. Empty when none. */
    val lines: List<ReceiptLine> = emptyList(),
    val createdAt: Long = 0,
    /** SHA-256 of the receipt file when it was imported by a share or a folder check. */
    val contentHash: String? = null,
) {
    companion object {
        fun of(e: PendingReceiptEntity, lines: List<ReceiptLine> = emptyList()) = PendingReceipt(
            id = e.id,
            receiptPath = e.receiptPath,
            state = e.state,
            problem = e.problem?.let { name -> ReceiptProblem.entries.firstOrNull { it.name == name } ?: ReceiptProblem.OTHER },
            draft = if (e.state == PendingReceiptState.DONE) {
                ExpenseDraft(
                    amountMinor = e.amountMinor,
                    title = e.title,
                    quantity = e.quantity,
                    categoryKey = e.categoryKey,
                    categoryId = e.categoryId,
                    date = e.dateDay?.let { LocalDate.ofEpochDay(it) },
                    payments = e.payments(),
                    store = e.store(),
                )
            } else {
                null
            },
            lines = if (e.state == PendingReceiptState.DONE) lines else emptyList(),
            createdAt = e.createdAt,
            contentHash = e.contentHash,
        )
    }
}

private fun PendingReceiptEntity.payments(): ReceiptPayments? = ReceiptPayments(
    totalMinor = receiptTotalMinor, cardMinor = payCardMinor, voucherMinor = payVoucherMinor, cashMinor = payCashMinor,
    otherMinor = payOtherMinor, discountMinor = discountMinor,
).takeUnless { it.isBlank }

private fun PendingReceiptEntity.store(): ReceiptStoreInfo? = ReceiptStoreInfo(
    name = storeName, address = storeAddress, postcode = storePostcode, town = storeTown,
    date = dateDay?.let { LocalDate.ofEpochDay(it) }, timeMinuteOfDay = receiptMinute,
).takeUnless { it.isBlank }

/** The values the expense form starts with when a pending receipt is opened. A null field is left empty. */
data class PrefilledForm(
    val amountMinor: Long?,
    val title: String?,
    val quantity: Int?,
    val categoryId: Long?,
    val date: LocalDate?,
    val receiptPath: String,
    val lines: List<ReceiptLine> = emptyList(),
)

/**
 * The form values of a read receipt. A category id of an item bought before wins over the key of a default category,
 * [categoryIdOfKey] finds the id of the active category with that key (null when it does not exist or was removed).
 */
fun PendingReceipt.toPrefilledForm(categoryIdOfKey: (String) -> Long? = { null }): PrefilledForm {
    val d = draft ?: ExpenseDraft()
    return PrefilledForm(
        amountMinor = d.amountMinor,
        title = d.title,
        quantity = d.quantity,
        categoryId = d.categoryId ?: d.categoryKey?.let(categoryIdOfKey),
        date = d.date,
        receiptPath = receiptPath,
        lines = lines,
    )
}
