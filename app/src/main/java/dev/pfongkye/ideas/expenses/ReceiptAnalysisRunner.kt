package dev.pfongkye.ideas.expenses

import kotlinx.coroutines.CancellationException
import java.time.LocalDate

/**
 * The body of the background reading, apart from WorkManager so that tests can run it. It reads the receipt of one
 * pending row with [analyser], stores the draft or the problem, and tells [onDone] or [onFailed] once. The analyser
 * decides which reader is used, so the provider choice and "on-device only" are the same as for any other step.
 */
class ReceiptAnalysisRunner(
    private val repository: ExpenseRepository,
    private val analyser: ReceiptAnalyser,
    private val today: () -> LocalDate = { LocalDate.now() },
    private val onDone: (PendingReceipt) -> Unit = {},
    private val onFailed: (PendingReceipt) -> Unit = {},
) {
    enum class Result { DONE, FAILED, SKIPPED }

    /**
     * Cancellation is not caught: the row stays RUNNING and is queued again at the next app start, so a stop by the
     * system never loses a reading.
     */
    suspend fun run(id: String): Result {
        val pending = repository.pending(id) ?: return Result.SKIPPED
        if (pending.state != dev.pfongkye.ideas.data.PendingReceiptState.RUNNING) return Result.SKIPPED
        val file = repository.receipts?.file(pending.receiptPath)
        val outcome = if (file == null) {
            ReceiptOutcome.Failed(ReceiptProblem.OTHER)
        } else {
            try {
                analyser.analyse(file, today(), repository.history(), Money.digitsOf(repository.currency()), repository.parserCategories())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ReceiptOutcome.Failed(ReceiptProblem.OTHER)
            }
        }
        return when (outcome) {
            is ReceiptOutcome.Read -> {
                repository.markDone(id, outcome.draft, outcome.lines)?.let(onDone)
                Result.DONE
            }
            is ReceiptOutcome.Failed -> {
                repository.markFailed(id, outcome.problem)?.let(onFailed)
                Result.FAILED
            }
        }
    }
}

/**
 * The background reading of the receipt of an expense that is already saved. The new products replace the ones of the
 * expense when the reading found some, otherwise the expense stays as it is. The other fields are never touched, the user
 * may have corrected them. Apart from WorkManager so that tests can run it.
 */
class ExpenseRereadRunner(
    private val repository: ExpenseRepository,
    private val analyser: ReceiptAnalyser,
    private val today: () -> LocalDate = { LocalDate.now() },
) {
    enum class Result { REPLACED, UNCHANGED, FAILED, SKIPPED }

    /** Cancellation is not caught, so that a stop by the system lets WorkManager run the reading again. */
    suspend fun run(expenseId: Long): Result {
        val expense = repository.expense(expenseId) ?: return Result.SKIPPED
        val file = repository.receipts?.file(expense.receiptPath) ?: return Result.SKIPPED
        val outcome = try {
            analyser.analyse(file, today(), repository.history(), Money.digitsOf(repository.currency()), repository.parserCategories())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ReceiptOutcome.Failed(ReceiptProblem.OTHER)
        }
        return when (outcome) {
            is ReceiptOutcome.Failed -> Result.FAILED
            is ReceiptOutcome.Read -> if (repository.replaceLines(expenseId, outcome.lines)) Result.REPLACED else Result.UNCHANGED
        }
    }
}
