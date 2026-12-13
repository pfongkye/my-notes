package dev.pfongkye.ideas.capture

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.importCandidates
import dev.pfongkye.ideas.data.planImport
import kotlinx.coroutines.launch

/**
 * Receives ACTION_SEND and ACTION_SEND_MULTIPLE (images, PDFs, text) and stores everything shared
 * in one capture, which is queued like any other. It has no screen: it shows a toast and closes.
 */
class ShareReceiverActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repository = (application as IdeasApp).container.captures
        val candidates = importCandidates(this, streamUris(intent))
        val plan = planImport(candidates, intent.getStringExtra(Intent.EXTRA_TEXT))
        if (plan.isEmpty) {
            toast(R.string.import_nothing)
            finish()
            return
        }
        lifecycleScope.launch {
            try {
                repository.importCapture(plan.items, plan.text)
                toast(if (plan.skipped > 0) R.string.import_saved_some_skipped else R.string.import_saved)
            } catch (e: Exception) {
                toast(R.string.import_failed)
            }
            finish()
        }
    }

    private fun toast(message: Int) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun streamUris(intent: Intent): List<Uri> {
        val uris = LinkedHashSet<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)?.let { uris += it }
            Intent.ACTION_SEND_MULTIPLE ->
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)?.let { uris += it }
        }
        if (uris.isEmpty()) {
            val clip: ClipData? = intent.clipData
            if (clip != null) for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris += it }
        }
        return uris.toList()
    }
}
