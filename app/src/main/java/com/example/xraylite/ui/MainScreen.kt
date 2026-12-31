package com.example.xraylite.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.xraylite.BuildConfig
import com.example.xraylite.config.AppMode
import com.example.xraylite.config.AppPrefs
import com.example.xraylite.config.NodeImporter
import com.example.xraylite.config.SecureStore
import com.example.xraylite.config.SecurityPolicy
import com.example.xraylite.config.XrayConfigBuilder
import com.example.xraylite.vpn.VpnState
import com.example.xraylite.vpn.VpnStatus
import com.example.xraylite.vpn.XrayVpnService

@Composable
fun MainScreen(
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    readClipboard: () -> String,
    clearClipboard: () -> Unit,
    openVpnSettings: () -> Unit
) {
    val context = LocalContext.current
    val state by VpnStatus.state.collectAsState()

    // Holds credentials, so it is deliberately not in the saved instance state.
    var config by remember { mutableStateOf(SecureStore.load(context)) }
    var lanBypass by remember { mutableStateOf(AppPrefs.lanBypass(context)) }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var draft by remember { mutableStateOf<String?>(null) }
    var draftError by remember { mutableStateOf<String?>(null) }
    var showApps by rememberSaveable { mutableStateOf(false) }

    val failed = state as? VpnState.Failed
    val active = state == VpnState.Connected || state == VpnState.Connecting || failed?.blocking == true

    fun check(text: String) = runCatching {
        XrayConfigBuilder.build(XrayConfigBuilder.extractOutbound(text), XrayVpnService.MTU)
    }

    fun connect() {
        check(config)
            .onSuccess { message = null; onConnect() }
            .onFailure { message = if (config.isBlank()) "Add a node first" else it.message }
    }

    fun saveConfig(text: String) {
        config = text
        SecureStore.save(context, text)
        message = null
        // Switches over without dropping the tunnel.
        if (active) onConnect()
    }

    fun pasteNode() {
        runCatching { SecurityPolicy.harden(NodeImporter.import(readClipboard()).outbound) }
            .onSuccess { saveConfig(it.toString(2)); clearClipboard() }
            .onFailure { message = "Import failed: ${it.message}" }
    }

    if (showApps) {
        AppPickerScreen(onClose = { changed ->
            showApps = false
            if (changed && active) onConnect()
        })
        return
    }

    Surface(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.safeDrawingPadding().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("XrayLite", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = { showSettings = true }) { Text("Settings") }
            }

            Spacer(Modifier.weight(1f))

            Button(
                onClick = { if (active) onDisconnect() else connect() },
                shape = CircleShape,
                colors = if (state == VpnState.Connected) ButtonDefaults.buttonColors()
                else ButtonDefaults.filledTonalButtonColors(),
                modifier = Modifier.size(176.dp)
            ) {
                Text(if (active) "Disconnect" else "Connect", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(20.dp))
            Text(
                when (state) {
                    VpnState.Disconnected -> "Not connected"
                    VpnState.Connecting -> "Connecting…"
                    VpnState.Connected -> "Connected"
                    is VpnState.Failed -> if (failed?.blocking == true) "Traffic blocked" else "Failed"
                },
                style = MaterialTheme.typography.titleMedium
            )
            (message ?: failed?.reason)?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    maxLines = 4
                )
            }
            if (failed?.blocking == true) TextButton(onClick = ::connect) { Text("Retry") }

            Spacer(Modifier.weight(1f))

            val appMode = remember { AppPrefs.appMode(context) }
            if (appMode != AppMode.ALL) {
                Text("Per-app: ${appMode.label.lowercase()}", style = MaterialTheme.typography.bodySmall)
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    val summary = remember(config) { nodeSummary(config) }
                    Text(summary, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = ::pasteNode) { Text("Paste from clipboard") }
                        TextButton(onClick = { draft = config; draftError = null }) { Text("Edit") }
                    }
                }
            }
        }
    }

    draft?.let { text ->
        AlertDialog(
            onDismissRequest = { draft = null },
            title = { Text("Node JSON") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { draft = it; draftError = null },
                    isError = draftError != null,
                    supportingText = draftError?.let { error -> { Text(error) } },
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Password
                    ),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 320.dp)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    check(text)
                        .onSuccess { saveConfig(text); draft = null }
                        // The dialog stays open, so a typo does not cost the whole edit.
                        .onFailure { draftError = it.message }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { draft = null }) { Text("Cancel") } }
        )
    }

    if (showSettings) {
        AlertDialog(
            onDismissRequest = { showSettings = false },
            title = { Text("Settings") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Bypass local network")
                            Text(
                                "Reach LAN addresses directly, outside the proxy",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Switch(
                            checked = lanBypass,
                            onCheckedChange = {
                                lanBypass = it
                                AppPrefs.setLanBypass(context, it)
                                if (active) onConnect()
                            }
                        )
                    }
                    LanShareSetting(onChanged = { if (active) onConnect() })
                    TextButton(onClick = { showSettings = false; showApps = true }) {
                        Text("Per-app proxy")
                    }
                    TextButton(onClick = openVpnSettings) { Text("System kill switch (Always-on VPN)") }
                    Text(
                        "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showSettings = false }) { Text("Done") } }
        )
    }
}

/** Protocol and server only, never IDs or passwords. */
private fun nodeSummary(config: String): String {
    if (config.isBlank()) return "No node"
    return runCatching {
        val outbound = XrayConfigBuilder.extractOutbound(config)
        val settings = outbound.optJSONObject("settings")
        val address = settings?.optString("address").orEmpty()
        val server = if (address.isEmpty()) "" else " · $address:${settings?.optInt("port")}"
        outbound.getString("protocol").uppercase() + server
    }.getOrDefault("Invalid node")
}
