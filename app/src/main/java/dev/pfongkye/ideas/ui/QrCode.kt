package dev.pfongkye.ideas.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import dev.pfongkye.ideas.R
import kotlinx.coroutines.delay

/** Draws a QR code with ZXing (core only, pure Java). */
object QrCodes {
    private const val BLACK = 0xFF000000.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()

    /**
     * The code for [text] as ARGB pixels, [size] x [size], black on white with a quiet zone of 2 modules (the scanner
     * needs some). The size is rounded down to a whole number of pixels per module, so the edges stay sharp.
     */
    fun pixels(text: String, size: Int = 512): Pair<IntArray, Int> {
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 2)
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
        val width = matrix.width
        val pixels = IntArray(width * matrix.height) { i -> if (matrix.get(i % width, i / width)) BLACK else WHITE }
        return pixels to width
    }

    fun bitmap(text: String, size: Int = 512): Bitmap {
        val (pixels, width) = pixels(text, size)
        return Bitmap.createBitmap(pixels, width, pixels.size / width, Bitmap.Config.ARGB_8888)
    }
}

/**
 * The household QR code, hidden until the user taps it. While it shows, the window is secure (no screenshot, no screen
 * recording, blank in the recents list), and it hides again after [hideAfterMs], when the app goes to the background
 * and when the screen is recreated, because the code is the key to the household.
 *
 * [initiallyRevealed] only exists so that a screenshot test can show the code.
 */
@Composable
fun QrPanel(text: String, modifier: Modifier = Modifier, initiallyRevealed: Boolean = false, hideAfterMs: Long = QR_HIDE_AFTER_MS) {
    var revealed by remember { mutableStateOf(initiallyRevealed) }
    LaunchedEffect(revealed) {
        if (revealed) {
            delay(hideAfterMs)
            revealed = false
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { revealed = false }
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (revealed) {
            SecureWindow()
            val image = remember(text) { QrCodes.bitmap(text).asImageBitmap() }
            Box(Modifier.background(Color.White).padding(8.dp)) {
                Image(
                    bitmap = image,
                    contentDescription = stringResource(R.string.household_qr_description),
                    modifier = Modifier.size(240.dp),
                    filterQuality = FilterQuality.None,
                )
            }
            Text(stringResource(R.string.household_qr_auto_hide), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { revealed = false }) { Text(stringResource(R.string.household_qr_hide)) }
        } else {
            Card(
                modifier = Modifier.fillMaxWidth().clickable { revealed = true },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.household_qr_hidden), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

const val QR_HIDE_AFTER_MS = 2 * 60 * 1000L
