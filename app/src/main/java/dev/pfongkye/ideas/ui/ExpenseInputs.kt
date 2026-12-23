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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import dev.pfongkye.ideas.expenses.ReceiptAnalyser
import dev.pfongkye.ideas.expenses.ReceiptKind
import dev.pfongkye.ideas.expenses.ReceiptText
import dev.pfongkye.ideas.expenses.SpeechFailure
import dev.pfongkye.ideas.pdf.PlatformPdfEngine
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

/** What a receipt file shows: its first page or image, the pages of a PDF, or the start of a text file. [failed] when it cannot be shown. */
private data class ReceiptPreview(val bitmap: Bitmap? = null, val pages: Int = 0, val text: String? = null, val failed: Boolean = false)

/** The longest text shown for a text receipt. */
private const val PREVIEW_CHARS = 20_000

/** Decodes [file] at about [maxEdge] pixels. Never throws: a file that cannot be shown gives [ReceiptPreview.failed]. */
private fun loadPreview(file: File, maxEdge: Int): ReceiptPreview = try {
    when (ReceiptKind.of(file)) {
        ReceiptKind.IMAGE -> {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
            val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ReceiptPreview(bitmap, failed = bitmap == null)
        }
        ReceiptKind.PDF -> PlatformPdfEngine(file).use { engine ->
            val size = engine.pageSize(0)
            val width = if (size.height > size.width) (maxEdge * size.width / size.height).toInt() else maxEdge
            ReceiptPreview(kotlinx.coroutines.runBlocking { engine.render(0, width.coerceAtLeast(1)) }, pages = engine.pageCount)
        }
        ReceiptKind.TEXT -> ReceiptPreview(text = ReceiptText.read(file).take(PREVIEW_CHARS))
    }
} catch (e: Exception) {
    ReceiptPreview(failed = true)
}

@Composable
private fun rememberReceiptPreview(file: File?, maxEdge: Int): ReceiptPreview? {
    val preview by produceState<ReceiptPreview?>(null, file) {
        value = if (file == null) null else withContext(Dispatchers.IO) { loadPreview(file, maxEdge) }
    }
    return preview
}

/** Small preview of a receipt: the image, the first page of a PDF, or a TXT mark for a text file. Tap to open [ReceiptViewer]. */
@Composable
fun ReceiptThumbnail(file: File, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val preview = rememberReceiptPreview(file, 256)
    val description = stringResource(R.string.expense_receipt_open)
    Box(modifier.size(72.dp).clickable(onClickLabel = description, onClick = onClick), contentAlignment = Alignment.Center) {
        val bitmap = preview?.bitmap
        if (bitmap != null) {
            Image(bitmap.asImageBitmap(), contentDescription = description, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else if (preview != null && ReceiptKind.of(file) != ReceiptKind.IMAGE) {
            Text(if (ReceiptKind.of(file) == ReceiptKind.PDF) "PDF" else "TXT", style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** The intent that shows [file] in another app, through a copy in `cache/receipt-share`. Null when the copy fails. */
internal fun receiptViewIntent(context: Context, file: File): Intent? = try {
    val folder = File(context.cacheDir, "receipt-share").apply { deleteRecursively(); mkdirs() }
    val copy = file.copyTo(File(folder, file.name), overwrite = true)
    val mime = when (ReceiptKind.of(file)) {
        ReceiptKind.PDF -> "application/pdf"
        ReceiptKind.TEXT -> "text/plain"
        ReceiptKind.IMAGE -> ReceiptAnalyser.mimeOf(file)
    }
    Intent(Intent.ACTION_VIEW)
        .setDataAndType(androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".fileprovider", copy), mime)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
} catch (e: Exception) {
    null
}

/** Full screen view of a receipt: the image, the first page of a PDF with its page count, or the text. PDF and text can be opened in another app. */
@Composable
fun ReceiptViewer(file: File, onClose: () -> Unit) {
    val preview = rememberReceiptPreview(file, 2048)
    val context = LocalContext.current
    val kind = ReceiptKind.of(file)
    val noViewer = stringResource(R.string.expense_receipt_no_viewer)
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                val bitmap = preview?.bitmap
                val text = preview?.text
                if (bitmap != null) {
                    Image(bitmap.asImageBitmap(), contentDescription = stringResource(R.string.expense_receipt), contentScale = ContentScale.Fit, modifier = if (kind == ReceiptKind.IMAGE) Modifier.fillMaxSize() else Modifier.fillMaxSize().padding(top = 48.dp, bottom = 48.dp))
                } else if (text != null) {
                    SelectionContainer {
                        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxSize().padding(top = 48.dp, start = 16.dp, end = 16.dp).verticalScroll(rememberScrollState()))
                    }
                } else if (preview?.failed == true) {
                    Text(stringResource(R.string.expense_receipt_preview_failed), modifier = Modifier.align(Alignment.Center).padding(16.dp))
                }
                if (kind != ReceiptKind.IMAGE) {
                    Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(if (kind == ReceiptKind.PDF && (preview?.pages ?: 0) > 0) stringResource(R.string.expense_receipt_pdf_pages, preview?.pages ?: 0) else "", style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = {
                            val intent = receiptViewIntent(context, file)
                            try {
                                context.startActivity(intent ?: throw android.content.ActivityNotFoundException())
                            } catch (e: android.content.ActivityNotFoundException) {
                                showToast(context, noViewer)
                            }
                        }) { Text(stringResource(R.string.expense_receipt_open_with)) }
                    }
                }
                TextButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd)) { Text(stringResource(R.string.action_close)) }
            }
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
    dev.pfongkye.ideas.expenses.ReceiptProblem.PASSWORD -> R.string.expense_receipt_password
    dev.pfongkye.ideas.expenses.ReceiptProblem.DAMAGED -> R.string.expense_receipt_damaged
    dev.pfongkye.ideas.expenses.ReceiptProblem.NO_TEXT -> R.string.expense_receipt_no_text
    dev.pfongkye.ideas.expenses.ReceiptProblem.ENCODING -> R.string.expense_receipt_encoding
    dev.pfongkye.ideas.expenses.ReceiptProblem.OTHER -> R.string.expense_receipt_unreadable
}
