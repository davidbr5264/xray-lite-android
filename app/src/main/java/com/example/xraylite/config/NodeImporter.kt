package com.example.xraylite.config

import org.json.JSONObject
import java.net.URLDecoder

data class ImportedNode(val name: String, val outbound: JSONObject)

/** Turns clipboard text (vless:// REALITY link, or Xray JSON) into an outbound. */
object NodeImporter {

    fun import(text: String): ImportedNode {
        val trimmed = text.trim()
        require(trimmed.isNotEmpty()) { "Clipboard is empty" }
        if (trimmed.startsWith("{")) {
            return ImportedNode("vless", Node.extractOutbound(trimmed))
        }
        // With several links, the first VLESS one is imported.
        val link = trimmed.lineSequence().map { it.trim() }
            .firstOrNull { it.startsWith("vless://", ignoreCase = true) }
        requireNotNull(link) { "No vless link found" }

        val body = link.substringAfter("://").substringBefore('#')
        val authority = body.substringBefore('?').trimEnd('/')
        require('@' in authority) { "Link has no user ID" }
        val id = decode(authority.substringBeforeLast('@'))
        val server = authority.substringAfterLast('@')
        val host = server.substringBeforeLast(':').removePrefix("[").removeSuffix("]")
        val port = server.substringAfterLast(':').toIntOrNull()
        require(':' in server && host.isNotEmpty() && port != null) { "Link has no server address and port" }
        val query = body.substringAfter('?', "").split('&')
            .filter { '=' in it }
            .associate { it.substringBefore('=') to decode(it.substringAfter('=')) }
            .filterValues { it.isNotEmpty() }

        val settings = JSONObject().put("address", host).put("port", port).put("id", id)
            .put("encryption", query["encryption"] ?: "none")
            .put("flow", query["flow"].orEmpty())
        val reality = JSONObject().put("fingerprint", query["fp"] ?: "chrome")
        for ((from, to) in listOf(
            "sni" to "serverName", "pbk" to "publicKey", "sid" to "shortId",
            "spx" to "spiderX", "pqv" to "mldsa65Verify"
        )) query[from]?.let { reality.put(to, it) }
        val stream = JSONObject()
            .put("network", query["type"] ?: "raw")
            .put("security", query["security"] ?: "none")
            .put("realitySettings", reality)
        val outbound = JSONObject().put("protocol", "vless")
            .put("settings", settings).put("streamSettings", stream)

        val fragment = link.substringAfter('#', "")
        val name = runCatching { decode(fragment) }.getOrDefault(fragment)
        return ImportedNode(name.ifBlank { host }, outbound)
    }

    // Percent-decoding only: a literal "+" stays a "+".
    private fun decode(value: String): String =
        URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
}
