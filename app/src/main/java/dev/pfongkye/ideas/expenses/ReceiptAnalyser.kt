package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.ImageReader
import kotlinx.coroutines.CancellationException
import java.io.File
import java.time.LocalDate

/** Why a receipt could not be read. The sheet shows one text per reason and leaves the form to the user. */
enum class ReceiptProblem {
    /** The step "Read images" is set to a provider without an API key. */
    NO_KEY,

    /** Cloud use is blocked ("on-device only") while the step is set to a provider. */
    BLOCKED,

    /** Set to on-device and no model that reads images is installed. */
    NO_MODEL,
    NETWORK,
    TOO_LARGE,
    UNSUPPORTED,
    OTHER,
}

sealed interface ReceiptOutcome {
    /** The text of the receipt was read. [draft] has the fields found, it may have none. */
    data class Read(val draft: ExpenseDraft) : ReceiptOutcome

    data class Failed(val problem: ReceiptProblem) : ReceiptOutcome
}

/**
 * Reads a receipt image with the image reader chosen in the providers settings (cloud or on-device, never a silent
 * fallback to the cloud, see [dev.pfongkye.ideas.ai.ProviderRegistry]) and turns its text into a draft with
 * [ReceiptTextParser]. Nothing is saved: the sheet fills the fields that the user did not touch.
 */
class ReceiptAnalyser(
    private val reader: () -> ImageReader,
    private val language: () -> String?,
) {
    suspend fun analyse(file: File, today: LocalDate, history: List<HistoryItem>, digits: Int, categories: List<ParserCategory>? = null): ReceiptOutcome {
        val imageReader = try {
            reader()
        } catch (e: AiException) {
            return ReceiptOutcome.Failed(problemOf(e))
        }
        val content = try {
            try {
                imageReader.read(file, mimeOf(file), language())
            } catch (e: AiException.InvalidOutput) {
                // A model reply that is not valid is retried once, like in the capture pipeline.
                imageReader.read(file, mimeOf(file), language())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiException) {
            return ReceiptOutcome.Failed(problemOf(e))
        } catch (e: Exception) {
            return ReceiptOutcome.Failed(ReceiptProblem.OTHER)
        }
        return ReceiptOutcome.Read(ReceiptTextParser.parse(content.text, today, history, digits, categories))
    }

    companion object {
        fun problemOf(e: AiException): ReceiptProblem = when (e) {
            is AiException.MissingApiKey -> ReceiptProblem.NO_KEY
            is AiException.CloudBlocked -> ReceiptProblem.BLOCKED
            is AiException.ModelNotInstalled, is AiException.OnDeviceVisionUnavailable -> ReceiptProblem.NO_MODEL
            is AiException.Network -> ReceiptProblem.NETWORK
            is AiException.Http -> if (e.code == 401 || e.code == 403) ReceiptProblem.NO_KEY else ReceiptProblem.NETWORK
            is AiException.FileTooLarge -> ReceiptProblem.TOO_LARGE
            is AiException.UnsupportedFile -> ReceiptProblem.UNSUPPORTED
            else -> ReceiptProblem.OTHER
        }

        fun mimeOf(file: File): String = when (file.extension.lowercase()) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "heic" -> "image/heic"
            "heif" -> "image/heif"
            else -> "image/jpeg"
        }
    }
}
