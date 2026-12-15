package com.example.core.screencast

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.core.accessibility.JarvisAccessibilityBridge
import com.example.ui.AiMasterOverlayActivity

/**
 * Quick Settings Notification Shade Tile ("AI Master").
 * One tap from ANY app collapses the shade, captures a real full-screen Accessibility screenshot
 * of the underlying app, and slides up the Google Gemini-style AI Master Assistant!
 */
class AiMasterTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, AiMasterOverlayActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            putExtra(AiMasterOverlayActivity.EXTRA_TRIGGER_SOURCE, "QUICK_TILE")
            putExtra(AiMasterOverlayActivity.EXTRA_HAS_PRECAPTURE, false)
            putExtra(AiMasterOverlayActivity.EXTRA_DELAY_CAPTURE_MS, 380L)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                4017,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val a11yReady = JarvisAccessibilityBridge.state.value.isServiceConnected
        tile.label = "AI Master"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (a11yReady) "স্ক্রিন + ভয়েস" else "ভয়েস প্রস্তুত"
        }
        tile.state = if (a11yReady) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
}
