package dev.pfongkye.ideas.capture

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.pfongkye.ideas.R

class CaptureTileService : TileService() {

    override fun onStartListening() {
        val tile = qsTile ?: return
        val recording = RecorderState.state.value.recording
        tile.state = if (recording) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(if (recording) R.string.widget_stop else R.string.tile_label)
        tile.updateTile()
    }

    override fun onClick() {
        val intent = Intent(this, QuickCaptureActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivityAndCollapse(
            PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE),
        )
    }

    companion object {
        /** Asks the system to call onStartListening again so the tile shows the current state. */
        fun requestRefresh(context: Context) {
            requestListeningState(context, ComponentName(context, CaptureTileService::class.java))
        }
    }
}
