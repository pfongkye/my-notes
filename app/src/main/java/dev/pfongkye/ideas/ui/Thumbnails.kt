package dev.pfongkye.ideas.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream

/**
 * Decodes an image no larger than about [maxPx] on its longer side, so a 12 MP photo never
 * sits in memory at full size. [open] is called twice: once for the bounds, once for the pixels.
 */
internal fun decodeDownsampled(maxPx: Int, open: () -> InputStream?): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
    val longest = maxOf(bounds.outWidth, bounds.outHeight)
    if (longest <= 0) return null
    val options = BitmapFactory.Options().apply { inSampleSize = sampleSizeFor(longest, maxPx) }
    return open()?.use { BitmapFactory.decodeStream(it, null, options) }
}

/** Largest power of two that keeps the decoded image at least [maxPx] on its longer side. */
internal fun sampleSizeFor(longest: Int, maxPx: Int): Int {
    var sample = 1
    while (longest / (sample * 2) >= maxPx) sample *= 2
    return sample
}

/** Loads a downsampled bitmap off the main thread. Null while loading or when the file cannot be decoded. */
@Composable
internal fun rememberBitmap(key: Any, maxPx: Int, open: () -> InputStream?): Bitmap? {
    val bitmap by produceState<Bitmap?>(null, key, maxPx) {
        value = withContext(Dispatchers.IO) { runCatching { decodeDownsampled(maxPx, open) }.getOrNull() }
    }
    return bitmap
}
