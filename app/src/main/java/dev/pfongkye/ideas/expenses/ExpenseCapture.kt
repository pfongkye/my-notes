package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.data.PurchasedItemEntity
import java.time.LocalDate

/** Why the recogniser gave no text. */
enum class SpeechFailure { NO_MATCH, NO_PERMISSION, UNAVAILABLE, NETWORK, LANGUAGE, OTHER }

sealed interface SpeechResult {
    data class Text(val text: String) : SpeechResult

    data class Failed(val reason: SpeechFailure) : SpeechResult
}

/** Speech to text for one phrase. The real one wraps the system recogniser, tests use a fake. */
interface SpeechInput {
    val available: Boolean

    /** False when the audio may leave the phone (no on-device recogniser). */
    val onDevice: Boolean get() = true

    /** Listens for one phrase and calls [onResult] once, on the main thread. */
    fun start(onResult: (SpeechResult) -> Unit)

    fun stop()

    /** Ends the listening and still delivers what was heard so far. Defaults to [stop] for inputs that cannot do it. */
    fun finish() = stop()
}

sealed interface ScanResult {
    data class Code(val value: String) : ScanResult

    data object Cancelled : ScanResult

    data object Failed : ScanResult
}

/** Reads one barcode. The real one is the Google code scanner, tests use a fake. */
interface BarcodeScanner {
    suspend fun scan(): ScanResult
}

/** What the sheet gets from a scan. Nothing is saved by it. */
sealed interface ScanOutcome {
    /** A code bought before: its name, last unit price and category fill the draft. */
    data class Known(val code: String, val item: PurchasedItemEntity) : ScanOutcome

    /** A new code: the user types a name and a price, which are remembered when the expense is saved. */
    data class Unknown(val code: String) : ScanOutcome

    data object Cancelled : ScanOutcome

    data object Failed : ScanOutcome
}

sealed interface DictationOutcome {
    /** The [transcript] and the draft read from it, to show in the editable preview. */
    data class Heard(val transcript: String, val draft: ExpenseDraft) : DictationOutcome

    data class Failed(val reason: SpeechFailure) : DictationOutcome
}

/**
 * Voice and barcode entry. Both only produce a draft for the user to edit: saving is a separate step, so a wrong
 * recognition or a wrong scan never reaches the stored expenses.
 */
class ExpenseCapture(
    private val speech: SpeechInput,
    private val scanner: BarcodeScanner,
    /** The item remembered for a barcode, or null. No network lookup. */
    private val itemOf: suspend (String) -> PurchasedItemEntity?,
) {
    val canListen: Boolean get() = speech.available

    /** False when listening would use a recogniser service that may send the audio off the phone. */
    val listensOnDevice: Boolean get() = speech.onDevice

    fun dictate(today: LocalDate, history: List<HistoryItem>, categories: List<ParserCategory>? = null, onOutcome: (DictationOutcome) -> Unit) {
        speech.start { result ->
            onOutcome(
                when (result) {
                    is SpeechResult.Text -> DictationOutcome.Heard(result.text, ExpenseTextParser.parse(result.text, today, history, categories = categories))
                    is SpeechResult.Failed -> DictationOutcome.Failed(result.reason)
                },
            )
        }
    }

    /** Cancels the listening. Nothing is delivered. */
    fun stopDictation() = speech.stop()

    /** The user is done speaking: the phrase heard so far is delivered through the callback of [dictate]. */
    fun finishDictation() = speech.finish()

    suspend fun scan(): ScanOutcome = when (val result = scanner.scan()) {
        is ScanResult.Code -> itemOf(result.value)?.let { ScanOutcome.Known(result.value, it) } ?: ScanOutcome.Unknown(result.value)
        ScanResult.Cancelled -> ScanOutcome.Cancelled
        ScanResult.Failed -> ScanOutcome.Failed
    }
}
