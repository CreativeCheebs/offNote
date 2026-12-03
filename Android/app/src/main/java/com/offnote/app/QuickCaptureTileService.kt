package com.offnote.app

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * "Quick note" tile for the notification-shade quick settings (control panel).
 * Opens QuickCaptureActivity, the same lock-screen capture screen the
 * notification tap uses - just the capture UI, never the outbox or settings.
 *
 * Lock-screen behavior (OS rule, not workable around): on a secure lock
 * screen the tile is still visible in the shade, but tapping it prompts the
 * user to unlock first; QuickCaptureActivity then opens over the animating
 * keyguard (it is showWhenLocked). On a swipe-only lock screen it opens
 * directly with no prompt.
 */
class QuickCaptureTileService : TileService() {

    override fun onTileAdded() = updateState()
    override fun onStartListening() = updateState()

    override fun onClick() {
        if (isLocked && isSecure) {
            unlockAndRun { openCapture() }
        } else {
            openCapture()
        }
    }

    private fun openCapture() {
        val intent = Intent(this, QuickCaptureActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(
                    this,
                    0,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        } else {
            @Suppress("DEPRECATION")
            @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(intent)
        }
    }

    private fun updateState() {
        qsTile?.state = Tile.STATE_ACTIVE
        qsTile?.updateTile()
    }
}
