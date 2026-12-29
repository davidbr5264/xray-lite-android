package com.example.xraylite.vpn

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import com.example.xraylite.MainActivity
import com.example.xraylite.config.SecureStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/** Quick Settings toggle for the VPN. */
class VpnTileService : TileService() {

    private var scope: CoroutineScope? = null
    private var updates: Job? = null

    override fun onStartListening() {
        updates?.cancel()
        val mainScope = scope ?: MainScope().also { scope = it }
        updates = mainScope.launch { XrayVpnService.state.collect { render(it) } }
    }

    override fun onStopListening() {
        updates?.cancel()
    }

    override fun onClick() {
        // Nobody should be able to switch the VPN from the lock screen.
        if (isLocked) unlockAndRun { toggle() } else toggle()
    }

    private fun toggle() {
        val service = Intent(this, XrayVpnService::class.java)
        if (isOn(XrayVpnService.state.value)) {
            startService(service.setAction(XrayVpnService.ACTION_STOP))
            return
        }
        // The VPN consent dialog and node setup both need the app on screen.
        if (VpnService.prepare(this) != null || SecureStore.load(this).isBlank()) {
            openApp()
            return
        }
        try {
            startForegroundService(service.setAction(XrayVpnService.ACTION_START))
        } catch (e: IllegalStateException) {
            // Some Android versions refuse a start from the background.
            Log.w("VpnTileService", "Could not start from the tile", e)
            openApp()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
            )
        } else {
            startActivityAndCollapse(intent)
        }
    }

    private fun isOn(state: VpnState): Boolean =
        state == VpnState.Connected || state == VpnState.Connecting ||
            (state is VpnState.Failed && state.blocking)

    private fun render(state: VpnState) {
        val tile = qsTile ?: return
        tile.state = if (isOn(state)) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = when (state) {
                VpnState.Disconnected -> "Off"
                VpnState.Connecting -> "Connecting"
                VpnState.Connected -> "Connected"
                is VpnState.Failed -> if (state.blocking) "Blocked" else "Failed"
            }
        }
        tile.updateTile()
    }

    override fun onDestroy() {
        updates?.cancel()
        super.onDestroy()
    }
}
