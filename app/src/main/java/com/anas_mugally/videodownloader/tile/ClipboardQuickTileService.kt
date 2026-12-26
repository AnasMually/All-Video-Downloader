package com.anas_mugally.videodownloader.tile

import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.service.quicksettings.PendingIntentActivityWrapper
import androidx.core.service.quicksettings.TileServiceCompat
import com.anas_mugally.videodownloader.ShareReceiverActivity

/**
 * Official Android Quick Settings Tile that opens the visible download sheet
 * so the user can check their clipboard on demand while respecting Android 10+
 * foreground clipboard privacy rules.
 */
class ClipboardQuickTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, ShareReceiverActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(ShareReceiverActivity.EXTRA_READ_CLIPBOARD, true)
        }
        val wrapper = PendingIntentActivityWrapper(
            this,
            TILE_REQUEST_CODE,
            intent,
            0,
            false,
        )
        TileServiceCompat.startActivityAndCollapse(this, wrapper)
    }

    companion object {
        private const val TILE_REQUEST_CODE = 51_001
    }
}
