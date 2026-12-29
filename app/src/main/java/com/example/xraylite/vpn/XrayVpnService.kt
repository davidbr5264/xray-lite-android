package com.example.xraylite.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import com.example.xraylite.config.AppMode
import com.example.xraylite.config.AppPrefs
import com.example.xraylite.config.SecureStore
import com.example.xraylite.config.XrayConfigBuilder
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
    /** [blocking] means the tunnel is still up with nothing reading it, so traffic is dropped. */
    data class Failed(val reason: String, val blocking: Boolean) : VpnState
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
        // Fewer, larger packets through the TUN cost less CPU per byte. This is the local link
        // only, and a full packet still fits one of Xray's 8 KB buffers.
        const val MTU = 8000
        private const val CHANNEL_ID = "xraylite_vpn"
        private const val NOTIFICATION_ID = 1
        private const val TAG = "XrayVpnService"

        private val mutableState = MutableStateFlow<VpnState>(VpnState.Disconnected)
        val state: StateFlow<VpnState> = mutableState
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            worker.execute { shutDown(startId) }
            return START_NOT_STICKY
        }
        // Our Connect button, an Always-on VPN start, or a restart after the system killed us.
        startForeground(NOTIFICATION_ID, buildNotification("Connecting"))
        mutableState.value = VpnState.Connecting
        worker.execute { startTunnel() }
        return START_STICKY
    }

    private fun startTunnel() {
        // Traffic is dropped, not leaked, while no core is reading the old tunnel.
        stopCore()
        try {
            establishTunnel()
            val outbound = XrayConfigBuilder.extractOutbound(SecureStore.load(this))
            val config = XrayConfigBuilder.build(outbound, MTU, AppPrefs.lanBypass(this))

            val controller = Libv2ray.newCoreController(object : CoreCallbackHandler {
                override fun startup(): Long = 0L
                override fun shutdown(): Long = 0L
                override fun onEmitStatus(status: Long, msg: String?): Long = 0L
            })
            coreController = controller
            // Xray duplicates the descriptor; this service still owns and closes it.
            controller.startLoop(config, checkNotNull(tunInterface).fd)

            mutableState.value = VpnState.Connected
            notify("Connected")
        } catch (e: Exception) {
            Log.e(TAG, "Could not start tunnel", e)
            stopCore()
            // Kill switch: keep the tunnel until the user disconnects.
            val blocking = tunInterface != null
            mutableState.value = VpnState.Failed(e.message ?: e.javaClass.simpleName, blocking)
            notify(if (blocking) "Failed: traffic is blocked" else "Failed")
        }
    }

    private fun establishTunnel() {
        val builder = Builder()
            .setSession("XrayLite")
            .setMtu(MTU)
            .addAddress("172.19.0.1", 30)
            .addRoute("0.0.0.0", 0)
            // Route IPv6 too, otherwise it bypasses the VPN.
            .addAddress("fdfe:dcba:9876::1", 126)
            .addRoute("::", 0)
            .addDnsServer("1.1.1.1")
            .addDnsServer("8.8.8.8")
        applyAppFilter(builder)
        // Apps keep treating Wi-Fi as unmetered while connected.
        if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false)
        val next = builder.establish() ?: error("VPN permission is not granted")
        // Close the old tunnel only once the new one is up, so there is no gap.
        runCatching { tunInterface?.close() }
        tunInterface = next
    }

    /** Xray's own connections must always stay outside the tunnel. */
    private fun applyAppFilter(builder: Builder) {
        val mode = AppPrefs.appMode(this)
        val selected = AppPrefs.selectedApps(this) - packageName
        if (mode == AppMode.ONLY_SELECTED) {
            // Uninstalled apps are skipped.
            val added = selected.count { runCatching { builder.addAllowedApplication(it) }.isSuccess }
            // With nothing added, Android would tunnel every app, including this one.
            check(added > 0) { "Per-app proxy: select at least one app" }
        } else {
            builder.addDisallowedApplication(packageName)
            if (mode == AppMode.EXCEPT_SELECTED) {
                selected.forEach { runCatching { builder.addDisallowedApplication(it) } }
            }
        }
    }

    private fun stopCore() {
        runCatching { coreController?.stopLoop() }
            .onFailure { Log.w(TAG, "Core did not stop cleanly", it) }
        coreController = null
    }

    private fun closeTunnel() {
        stopCore()
        runCatching { tunInterface?.close() }
        tunInterface = null
    }

    private fun shutDown(startId: Int) {
        closeTunnel()
        mutableState.value = VpnState.Disconnected
        // A newer start request keeps the service (and its notification) alive.
        if (stopSelfResult(startId)) stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun notify(text: String) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(text))
    }

    override fun onRevoke() {
        // Another VPN took over, or the user revoked permission.
        stopSelf()
    }

    override fun onDestroy() {
        worker.execute {
            closeTunnel()
            mutableState.value = VpnState.Disconnected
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
