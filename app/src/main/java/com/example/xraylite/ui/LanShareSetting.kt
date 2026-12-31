package com.example.xraylite.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.example.xraylite.config.AppPrefs
import com.example.xraylite.config.LanShare
import java.net.Inet4Address
import java.net.NetworkInterface

@Composable
fun LanShareSetting(onChanged: () -> Unit) {
    val context = LocalContext.current
    var share by remember { mutableStateOf(AppPrefs.lanShare(context)) }

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Share over LAN")
                Text(
                    "Proxy for other devices. Not encrypted on the LAN: use your hotspot or a trusted Wi-Fi.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Switch(
                checked = share != null,
                onCheckedChange = {
                    AppPrefs.setLanShare(context, it)
                    share = AppPrefs.lanShare(context)
                    onChanged()
                }
            )
        }
        share?.let {
            val addresses = remember { lanAddresses() }
            SelectionContainer {
                Text(
                    "SOCKS5 or HTTP, while connected\n" +
                        "Server: ${addresses.ifEmpty { "join Wi-Fi or start a hotspot" }}\n" +
                        "Port: ${LanShare.PORT}\n" +
                        "User: ${LanShare.USER}\n" +
                        "Password: ${it.password}",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

/** This phone's private IPv4 addresses, leaving out the tunnel and mobile data. */
private fun lanAddresses(): String = runCatching {
    NetworkInterface.getNetworkInterfaces().asSequence()
        .filter { it.isUp && listOf("tun", "rmnet", "ccmni").none { prefix -> it.name.startsWith(prefix) } }
        .flatMap { it.inetAddresses.asSequence() }
        .filter { it is Inet4Address && it.isSiteLocalAddress }
        .mapNotNull { it.hostAddress }
        .joinToString()
}.getOrDefault("")
