package dev.pfongkye.ideas.capture

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID

/** Temporary files the camera app writes photos to. They live in the cache and are removed after import. */
object CameraFiles {
    private fun dir(context: Context) = File(context.cacheDir, "camera").apply { mkdirs() }

    /** A new empty `.jpg` and the content URI to give the camera app. */
    fun newPhotoUri(context: Context): Uri {
        val file = File(dir(context), "photo-${UUID.randomUUID()}.jpg")
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    fun clear(context: Context) {
        File(context.cacheDir, "camera").deleteRecursively()
    }
}
