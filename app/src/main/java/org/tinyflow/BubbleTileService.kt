// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.core.content.ContextCompat

/** Quick Settings tile: start or stop the floating bubble without opening TinyFlow. */
class BubbleTileService : TileService() {
    companion object {
        fun notifyChanged(context: Context) {
            runCatching {
                requestListeningState(context, ComponentName(context, BubbleTileService::class.java))
            }
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        refresh()
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val on = MicService.running.value != null
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "TinyFlow"
        tile.icon = Icon.createWithResource(this, R.drawable.ic_wave)
        tile.updateTile()
    }

    private fun accessibilityEnabled(): Boolean {
        val enabled = android.provider.Settings.Secure.getInt(
            contentResolver, "accessibility_enabled", 0
        ) == 1
        val services = android.provider.Settings.Secure.getString(
            contentResolver, "enabled_accessibility_services"
        ) ?: return false
        val component = ComponentName(this, BubbleService::class.java).flattenToString()
        return enabled && services.split(':').any { it.equals(component, ignoreCase = true) }
    }

    override fun onClick() {
        super.onClick()
        if (MicService.running.value != null) {
            MicService.setEnabled(this, false)
            stopService(Intent(this, MicService::class.java))
        } else {
            val ready = accessibilityEnabled() &&
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
                Models.pack(this).ready
            if (!ready) {
                Toast.makeText(this, "Open TinyFlow to finish setup.", Toast.LENGTH_SHORT).show()
            } else {
                MicService.setEnabled(this, true)
                try {
                    ContextCompat.startForegroundService(this, Intent(this, MicService::class.java))
                } catch (_: RuntimeException) {
                    MicService.setEnabled(this, false)
                    Toast.makeText(this, "Could not start TinyFlow.", Toast.LENGTH_SHORT).show()
                }
            }
        }
        refresh()
        // The service reports its running state asynchronously; refresh once it settles.
        Handler(Looper.getMainLooper()).postDelayed({ refresh() }, 350L)
    }
}
