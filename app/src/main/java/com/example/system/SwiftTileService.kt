package com.example.system

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi

/**
 * Android Quick Settings Tile for SWIFT
 * Allows instant 1-tap activation from the phone's notification shade anywhere.
 */
@RequiresApi(Build.VERSION_CODES.N)
class SwiftTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTileState()
    }

    override fun onClick() {
        super.onClick()
        val isRunning = SwiftFloatingOverlayService.isRunning.value
        if (isRunning) {
            SwiftFloatingOverlayService.stop(this)
        } else {
            SwiftFloatingOverlayService.start(this)
        }
        updateTileState()
    }

    private fun updateTileState() {
        val tile = qsTile ?: return
        val isRunning = SwiftFloatingOverlayService.isRunning.value
        tile.state = if (isRunning) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (isRunning) "SWIFT: Active" else "SWIFT"
        tile.updateTile()
    }
}
