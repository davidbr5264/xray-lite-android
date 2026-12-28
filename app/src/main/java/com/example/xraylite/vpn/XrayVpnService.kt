package com.example.xraylite.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray
import java.util.concurrent.Executors

sealed interface VpnState {
    data object Disconnected : VpnState
    data object Connecting : VpnState
    data object Connected : VpnState
    data class Failed(val reason: String) : VpnState
}

class XrayVpnService : VpnService() {

    // Core start/stop blocks, so it runs off the main thread, one operation at a time.
    private val worker = Executors.newSingleThreadExecutor()

    // Only touched on the worker thread.
    private var tunInterface: ParcelFileDescriptor? = null
    private var coreController: CoreController? = null

    companion object {
        const val ACTION_START = "com.example.xraylite.START"
        const val ACTION_STOP = "com.example.xraylite.STOP"
        const val EXTRA_CONFIG_JSON = "config_json"
        const val MTU = 1400
        private const val CHANNEL_ID = "xraylite_vpn"
        private const val NOTIFICATION_ID = 1
        private const val TAG = "XrayVpnService"

        private val mutableState = MutableStateFlow<VpnState>(VpnState.Disconnected)
        val state: StateFlow<VpnState> = mutableState
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val config = intent?.getStringExtra(EXTRA_CONFIG_JSON)
        if (intent?.action == ACTION_START && config != null) {
            // Must be called promptly after startForegroundService().
            startForeground(NOTIFICATION_ID, buildNotification("Connecting"))
            mutableState.value = VpnState.Connecting
            worker.execute { startTunnel(config, startId) }
        } else {
            worker.execute { shutDown(VpnState.Disconnected, startId) }
        }
        // The config is not persisted by the service, so a restart could not reconnect.
        return START_NOT_STICKY
    }

    private fun startTunnel(configJson: String, startId: Int) {
        closeTunnel()
        try {
            val pfd = Builder()
                .setSession("XrayLite")
                .setMtu(MTU)
                .addAddress("172.19.0.1", 30)
                .addRoute("0.0.0.0", 0)
                // Route IPv6 too, otherwise it bypasses the VPN.
                .addAddress("fdfe:dcba:9876::1", 126)
                .addRoute("::", 0)
                .addDnsServer("1.1.1.1")
                .addDnsServer("8.8.8.8")
                // Keeps Xray's own connections out of the tunnel.
                .addDisallowedApplication(packageName)
                .establish() ?: error("VPN permission is not granted")
            tunInterface = pfd

            val controller = Libv2ray.newCoreController(object : CoreCallbackHandler {
                override fun startup(): Long = 0L
                override fun shutdown(): Long = 0L
                override fun onEmitStatus(status: Long, msg: String?): Long = 0L
            })
            coreController = controller
            // Xray duplicates the descriptor; this service still owns and closes pfd.
            controller.startLoop(configJson, pfd.fd)

            mutableState.value = VpnState.Connected
            getSystemService(NotificationManager::class.java)
                .notify(NOTIFICATION_ID, buildNotification("Connected"))
        } catch (e: Exception) {
            Log.e(TAG, "Could not start tunnel", e)
            shutDown(VpnState.Failed(e.message ?: e.javaClass.simpleName), startId)
        }
    }

    private fun closeTunnel() {
        runCatching { coreController?.stopLoop() }
            .onFailure { Log.w(TAG, "Core did not stop cleanly", it) }
        coreController = null
        runCatching { tunInterface?.close() }
        tunInterface = null
    }

    private fun shutDown(finalState: VpnState, startId: Int) {
        closeTunnel()
        mutableState.value = finalState
        // A newer start request keeps the service (and its notification) alive.
        if (stopSelfResult(startId)) stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onRevoke() {
        // Another VPN took over, or the user revoked permission.
        stopSelf()
    }

    override fun onDestroy() {
        worker.execute {
            closeTunnel()
            if (mutableState.value !is VpnState.Failed) mutableState.value = VpnState.Disconnected
        }
        worker.shutdown()
        super.onDestroy()
    }

    private fun buildNotification(text: String): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "VPN Tunnel", NotificationManager.IMPORTANCE_LOW)
        )
        val stop = PendingIntent.getService(
            this, 0,
            Intent(this, XrayVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("XrayLite")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Disconnect", stop).build())
            .build()
    }
}
