package com.example.xraylite

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.xraylite.config.XrayConfigBuilder
import com.example.xraylite.vpn.VpnState
import com.example.xraylite.vpn.XrayVpnService

class MainActivity : ComponentActivity() {

    private var pendingConfigJson: String? = null

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            pendingConfigJson?.let { startVpn(it) }
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* The VPN works either way; only the notification is hidden. */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= 33 && savedInstanceState == null &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val prefs = getSharedPreferences("xraylite", MODE_PRIVATE)

        setContent {
            MaterialTheme {
                var outboundText by rememberSaveable {
                    mutableStateOf(prefs.getString("outbound", "").orEmpty())
                }
                var inputError by rememberSaveable { mutableStateOf<String?>(null) }
                val vpnState by XrayVpnService.state.collectAsState()
                val statusText = inputError ?: when (val s = vpnState) {
                    VpnState.Disconnected -> "Disconnected"
                    VpnState.Connecting -> "Connecting..."
                    VpnState.Connected -> "Connected"
                    is VpnState.Failed -> "Failed: ${s.reason}"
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
                        },
                        label = { Text("Paste Xray outbound JSON") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(
                            onClick = {
                                runCatching {
                                    XrayConfigBuilder.build(
                                        XrayConfigBuilder.extractOutbound(outboundText),
                                        XrayVpnService.MTU
                                    )
                                }.onSuccess {
                                    inputError = null
                                    prefs.edit().putString("outbound", outboundText).apply()
                                    requestVpnAndStart(it)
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

    private fun requestVpnAndStart(configJson: String) {
        val intent = VpnService.prepare(this)
        if (intent != null) {
            pendingConfigJson = configJson
            vpnPermissionLauncher.launch(intent)
        } else {
            startVpn(configJson)
        }
    }

    private fun startVpn(configJson: String) {
        val intent = Intent(this, XrayVpnService::class.java).apply {
            action = XrayVpnService.ACTION_START
            putExtra(XrayVpnService.EXTRA_CONFIG_JSON, configJson)
        }
        startForegroundService(intent)
    }

    private fun stopVpn() {
        val intent = Intent(this, XrayVpnService::class.java).apply {
            action = XrayVpnService.ACTION_STOP
        }
        startService(intent)
    }
}
