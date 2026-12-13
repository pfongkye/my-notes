package dev.pfongkye.ideas.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.capture.CameraFiles

/** The ways to add images, PDFs or text files, and to draw one. None of them needs a storage permission. */
class AttachActions(
    val takePhoto: () -> Unit,
    val pickImages: () -> Unit,
    val pickFiles: () -> Unit,
    /** Opens the drawing canvas. Needs no permission and no other app, so it is allowed during a voice note. */
    val draw: () -> Unit = {},
)

/** MIME types offered by the document picker. */
internal val FILE_PICKER_TYPES = arrayOf("application/pdf", "text/plain", "image/*")

/**
 * Photo Picker for images, the system document picker for PDFs and text, and the camera app
 * through a FileProvider. CAMERA is requested at first use, because the camera app needs it
 * when the manifest declares it. Every pick ends in [onPicked].
 */
@Composable
fun rememberAttachActions(onDraw: () -> Unit = {}, onPicked: (List<Uri>) -> Unit): AttachActions {
    val context = LocalContext.current
    val picked by rememberUpdatedState(onPicked)
    val drawing by rememberUpdatedState(onDraw)
    var photoUri by rememberSaveable { mutableStateOf<Uri?>(null) }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val uri = photoUri
        photoUri = null
        if (saved && uri != null) picked(listOf(uri))
    }
    fun launchCamera() {
        val uri = CameraFiles.newPhotoUri(context)
        photoUri = uri
        camera.launch(uri)
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera() else Toast.makeText(context, R.string.camera_permission_denied, Toast.LENGTH_LONG).show()
    }
    val images = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) picked(uris)
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) picked(uris)
    }
    return AttachActions(
        takePhoto = {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
            if (granted) launchCamera() else cameraPermission.launch(Manifest.permission.CAMERA)
        },
        pickImages = { images.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        pickFiles = { files.launch(FILE_PICKER_TYPES) },
        draw = { drawing() },
    )
}
