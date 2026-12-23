package dev.pfongkye.ideas.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.expenses.BarcodeScanner
import dev.pfongkye.ideas.expenses.ExpenseCapture
import dev.pfongkye.ideas.expenses.ScanResult
import dev.pfongkye.ideas.expenses.SpeechErrors
import dev.pfongkye.ideas.expenses.SpeechFailure
import dev.pfongkye.ideas.expenses.SpeechInput
import dev.pfongkye.ideas.expenses.SpeechResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

/**
 * The system speech recogniser. It uses the on-device recogniser when the phone has one, so the audio stays on the
 * phone, and the default recogniser service otherwise (which may send audio to its provider). It never uses the
 * notes recording service.
 */
class SystemSpeechInput(
    private val context: Context,
    /** The language of the setting, or null for "auto": then the language of the app (not only of the system) is used. */
    private val languageTag: () -> String? = { null },
    /** False when the user chose "on-device only": the default recogniser service is then not used as a fallback. */
    private val allowNetwork: () -> Boolean = { true },
) : SpeechInput {
    private var recognizer: SpeechRecognizer? = null

    override val available: Boolean
        get() = SpeechRecognizer.isOnDeviceRecognitionAvailable(context) || SpeechRecognizer.isRecognitionAvailable(context)

    override val onDevice: Boolean
        get() = SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    override fun start(onResult: (SpeechResult) -> Unit) {
        stop()
        val onDeviceFirst = SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        if (!onDeviceFirst && !SpeechRecognizer.isRecognitionAvailable(context)) {
            return onResult(SpeechResult.Failed(SpeechFailure.UNAVAILABLE))
        }
        listen(onDeviceFirst, onResult)
    }

    private fun listen(onDevice: Boolean, onResult: (SpeechResult) -> Unit) {
        val created = try {
            if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context)
        } catch (e: Exception) {
            return onResult(SpeechResult.Failed(SpeechFailure.UNAVAILABLE))
        }
        var done = false
        fun finish(result: SpeechResult) {
            if (done) return
            done = true
            stop()
            onResult(result)
        }
        created.setRecognitionListener(
            object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}

                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                    finish(if (text.isNullOrEmpty()) SpeechResult.Failed(SpeechFailure.NO_MATCH) else SpeechResult.Text(text))
                }

                override fun onError(error: Int) {
                    val failure = SpeechErrors.failureOf(error)
                    // The on-device recogniser often lacks the language pack (French on a phone set to English, for
                    // example). The default service has it, so try that once, unless the user chose on-device only.
                    if (onDevice && !done && SpeechErrors.isOnDeviceUnusable(error) && allowNetwork() &&
                        SpeechRecognizer.isRecognitionAvailable(context)
                    ) {
                        done = true
                        stop()
                        listen(false, onResult)
                    } else {
                        finish(SpeechResult.Failed(failure))
                    }
                }
            },
        )
        recognizer = created
        try {
            created.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag() ?: java.util.Locale.getDefault().toLanguageTag()),
            )
        } catch (e: Exception) {
            finish(SpeechResult.Failed(SpeechFailure.OTHER))
        }
    }

    /** Cancels: nothing is delivered. */
    override fun stop() {
        recognizer?.let {
            it.setRecognitionListener(null)
            it.destroy()
        }
        recognizer = null
    }

    /** The user is done speaking: the recogniser delivers what it heard to the listener. */
    override fun finish() {
        recognizer?.stopListening()
    }
}

/** The Google code scanner (Google Play services). It has its own camera screen, so the app needs no camera permission for it. */
class GmsBarcodeScannerAdapter(private val context: Context) : BarcodeScanner {
    override suspend fun scan(): ScanResult = suspendCancellableCoroutine { cont ->
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E, Barcode.FORMAT_QR_CODE)
            .build()
        try {
            GmsBarcodeScanning.getClient(context, options).startScan()
                .addOnSuccessListener { code -> cont.resume(code.rawValue?.trim()?.takeIf { it.isNotEmpty() }?.let(ScanResult::Code) ?: ScanResult.Failed) }
                .addOnCanceledListener { cont.resume(ScanResult.Cancelled) }
                .addOnFailureListener { cont.resume(ScanResult.Failed) }
        } catch (e: Exception) {
            cont.resume(ScanResult.Failed)
        }
    }
}

/** What the sheet needs to start and stop dictation. */
class Dictation(val listening: Boolean, val toggle: () -> Unit)

/**
 * Microphone button logic: asks for RECORD_AUDIO at first use, listens with [ExpenseCapture], and falls back to the
 * speech screen of the system (RecognizerIntent) when the phone has no recogniser service. [onText] gets the transcript.
 */
@Composable
fun rememberDictation(
    capture: ExpenseCapture?,
    onText: (String) -> Unit,
    onFailure: (SpeechFailure) -> Unit,
    languageTag: () -> String? = { null },
): Dictation {
    val context = LocalContext.current
    val text by rememberUpdatedState(onText)
    val failed by rememberUpdatedState(onFailure)
    val language by rememberUpdatedState(languageTag)
    var listening by remember { mutableStateOf(false) }
    val screen = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val heard = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
        if (result.resultCode == Activity.RESULT_OK && !heard.isNullOrEmpty()) text(heard) else failed(SpeechFailure.NO_MATCH)
    }
    fun begin() {
        if (capture == null) return failed(SpeechFailure.UNAVAILABLE)
        if (!capture.canListen) {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language() ?: java.util.Locale.getDefault().toLanguageTag())
            try {
                screen.launch(intent)
            } catch (e: Exception) {
                failed(SpeechFailure.UNAVAILABLE)
            }
            return
        }
        listening = true
        capture.dictate(java.time.LocalDate.now(), emptyList()) { outcome ->
            listening = false
            when (outcome) {
                is dev.pfongkye.ideas.expenses.DictationOutcome.Heard -> text(outcome.transcript)
                is dev.pfongkye.ideas.expenses.DictationOutcome.Failed -> failed(outcome.reason)
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) begin() else failed(SpeechFailure.NO_PERMISSION)
    }
    DisposableEffect(capture) { onDispose { capture?.stopDictation() } }
    return Dictation(listening) {
        if (listening) {
            // Stop means "I have finished speaking": the recogniser still delivers the phrase, through the callback.
            capture?.finishDictation()
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            begin()
        } else {
            permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}

/** The text for a dictation that gave nothing. */
fun speechFailureRes(reason: SpeechFailure): Int = when (reason) {
    SpeechFailure.NO_MATCH -> R.string.expense_voice_no_match
    SpeechFailure.NO_PERMISSION -> R.string.expense_voice_permission
    SpeechFailure.UNAVAILABLE -> R.string.expense_voice_unavailable
    SpeechFailure.NETWORK -> R.string.expense_voice_network_error
    SpeechFailure.LANGUAGE -> R.string.expense_voice_language
    SpeechFailure.OTHER -> R.string.expense_voice_failed
}

internal fun showToast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

/** The receipt image decoded at about [maxEdge] pixels, or null while loading or when the file is unreadable. */
@Composable
private fun rememberReceiptBitmap(file: File?, maxEdge: Int): Bitmap? {
    val bitmap by produceState<Bitmap?>(null, file) {
        value = if (file == null) null else withContext(Dispatchers.IO) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }
    return bitmap
}

/** Small preview of a receipt. Tap to open [ReceiptViewer]. */
@Composable
fun ReceiptThumbnail(file: File, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val bitmap = rememberReceiptBitmap(file, 256)
    val description = stringResource(R.string.expense_receipt_open)
    Box(modifier.size(72.dp).clickable(onClickLabel = description, onClick = onClick), contentAlignment = Alignment.Center) {
        bitmap?.let { Image(it.asImageBitmap(), contentDescription = description, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
    }
}

/** Full screen view of a receipt. */
@Composable
fun ReceiptViewer(file: File, onClose: () -> Unit) {
    val bitmap = rememberReceiptBitmap(file, 2048)
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize()) {
            bitmap?.let {
                Image(it.asImageBitmap(), contentDescription = stringResource(R.string.expense_receipt), contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
            TextButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd)) { Text(stringResource(R.string.action_close)) }
        }
    }
}

/** The text for a receipt that could not be read. The form stays as it is and can be filled by hand. */
fun receiptProblemRes(problem: dev.pfongkye.ideas.expenses.ReceiptProblem): Int = when (problem) {
    dev.pfongkye.ideas.expenses.ReceiptProblem.NO_KEY -> R.string.expense_receipt_no_key
    dev.pfongkye.ideas.expenses.ReceiptProblem.BLOCKED -> R.string.expense_receipt_blocked
    dev.pfongkye.ideas.expenses.ReceiptProblem.NO_MODEL -> R.string.expense_receipt_no_model
    dev.pfongkye.ideas.expenses.ReceiptProblem.NETWORK -> R.string.expense_receipt_network
    dev.pfongkye.ideas.expenses.ReceiptProblem.TOO_LARGE -> R.string.expense_receipt_too_large
    dev.pfongkye.ideas.expenses.ReceiptProblem.UNSUPPORTED -> R.string.expense_receipt_unsupported
    dev.pfongkye.ideas.expenses.ReceiptProblem.OTHER -> R.string.expense_receipt_unreadable
}
