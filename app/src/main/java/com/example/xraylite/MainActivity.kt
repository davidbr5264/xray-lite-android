package com.example.xraylite

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import com.example.xraylite.config.SecureStore
import com.example.xraylite.ui.MainScreen
import com.example.xraylite.ui.XrayTheme
import com.example.xraylite.vpn.VpnStatus
import com.example.xraylite.vpn.XrayVpnService

class MainActivity : ComponentActivity() {

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) startVpn()
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* The VPN works either way; only the notification is hidden. */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        SecureStore.migrate(this)
        // No screenshots or recordings of credentials, and no taps through overlays.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window.decorView.filterTouchesWhenObscured = true
        if (Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(true)

        if (Build.VERSION.SDK_INT >= 33 && savedInstanceState == null &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent {
            XrayTheme {
                MainScreen(
                    onConnect = ::requestVpnAndStart,
                    onDisconnect = ::stopVpn,
                    readClipboard = ::clipboardText,
                    clearClipboard = ::clearClipboard,
                    openVpnSettings = { startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
                )
            }
        }
    }

    // Follow the VPN process's state only while on screen.
    override fun onStart() {
        super.onStart()
        VpnStatus.bind(this)
    }

    override fun onStop() {
        VpnStatus.unbind(this)
        super.onStop()
    }

    private fun clipboardText(): String =
        getSystemService(ClipboardManager::class.java).primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()

    private fun clearClipboard() {
        if (Build.VERSION.SDK_INT >= 28) {
            getSystemService(ClipboardManager::class.java).clearPrimaryClip()
        }
    }

    private fun requestVpnAndStart() {
        val intent = VpnService.prepare(this)
        if (intent != null) vpnPermissionLauncher.launch(intent) else startVpn()
    }

    private fun startVpn() {
        startForegroundService(
            Intent(this, XrayVpnService::class.java).setAction(XrayVpnService.ACTION_START)
        )
    }

    private fun stopVpn() {
        startService(
            Intent(this, XrayVpnService::class.java).setAction(XrayVpnService.ACTION_STOP)
        )
    }
}
