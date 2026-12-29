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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.xraylite.config.NodeImporter
import com.example.xraylite.config.SecureStore
import com.example.xraylite.config.SecurityPolicy
import com.example.xraylite.config.XrayConfigBuilder
import com.example.xraylite.vpn.VpnState
import com.example.xraylite.vpn.XrayVpnService

class MainActivity : ComponentActivity() {

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            startVpn()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* The VPN works either way; only the notification is hidden. */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
            MaterialTheme {
                var outboundText by remember { mutableStateOf(SecureStore.load(this)) }
                var inputError by rememberSaveable { mutableStateOf<String?>(null) }
                var importMessage by rememberSaveable { mutableStateOf<String?>(null) }
                val vpnState by XrayVpnService.state.collectAsState()
                val statusText = inputError ?: when (val s = vpnState) {
                    VpnState.Disconnected -> "Disconnected"
                    VpnState.Connecting -> "Connecting..."
                    VpnState.Connected -> "Connected"
                    is VpnState.Failed ->
                        "Failed: ${s.reason}" + if (s.blocking) ". Traffic is blocked until you disconnect." else ""
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .safeDrawingPadding()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("XrayLite", style = MaterialTheme.typography.headlineMedium)
                    Text("Status: $statusText")
                    Text(
                        "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.bodySmall
                    )

                    OutlinedTextField(
                        value = outboundText,
                        onValueChange = {
                            outboundText = it
                            inputError = null
                            importMessage = null
                        },
                        label = { Text("Paste Xray outbound JSON") },
                        keyboardOptions = KeyboardOptions(
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Password
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )

                    importMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

                    OutlinedButton(
                        onClick = {
                            runCatching {
                                NodeImporter.import(clipboardText())
                                    .let { it.copy(outbound = SecurityPolicy.harden(it.outbound)) }
                            }
                                .onSuccess { node ->
                                    outboundText = node.outbound.toString(2)
                                    SecureStore.save(this@MainActivity, outboundText)
                                    clearClipboard()
                                    inputError = null
                                    importMessage = "Imported: ${node.name}" +
                                        if (vpnState == VpnState.Connected) ". Tap Connect to switch." else ""
                                }
                                .onFailure { importMessage = "Import failed: ${it.message}" }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Import node from clipboard")
                    }

                    TextButton(
                        onClick = { startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Set up system kill switch (Always-on VPN)")
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(
                            onClick = {
                                runCatching {
                                    XrayConfigBuilder.build(
                                        XrayConfigBuilder.extractOutbound(outboundText),
                                        XrayVpnService.MTU
                                    )
                                }.onSuccess { _ ->
                                    inputError = null
                                    SecureStore.save(this@MainActivity, outboundText)
                                    requestVpnAndStart()
                                }.onFailure {
                                    inputError = "Invalid config: ${it.message}"
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Connect")
                        }

                        OutlinedButton(
                            onClick = {
                                inputError = null
                                stopVpn()
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Disconnect")
                        }
                    }
                }
            }
        }
    }

    private fun clipboardText(): String =
        getSystemService(ClipboardManager::class.java).primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()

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

    private fun clearClipboard() {
        if (Build.VERSION.SDK_INT >= 28) {
            getSystemService(ClipboardManager::class.java).clearPrimaryClip()
        }
    }
}
