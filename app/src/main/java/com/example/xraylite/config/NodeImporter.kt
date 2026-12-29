package com.example.xraylite.config

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.util.Base64

data class ImportedNode(val name: String, val outbound: JSONObject)

/** Turns clipboard text (vless/vmess/trojan/ss share link, or Xray JSON) into an outbound. */
object NodeImporter {

    private val SCHEMES = listOf("vless://", "vmess://", "trojan://", "ss://")

    fun import(text: String): ImportedNode {
        val trimmed = text.trim()
        require(trimmed.isNotEmpty()) { "Clipboard is empty" }
        if (trimmed.startsWith("{")) {
            val outbound = XrayConfigBuilder.extractOutbound(trimmed)
            return ImportedNode(outbound.getString("protocol"), outbound)
        }
        // With several links, the first supported one is imported.
        val link = trimmed.lineSequence().map { it.trim() }
            .firstOrNull { line -> SCHEMES.any { line.startsWith(it, ignoreCase = true) } }
        requireNotNull(link) { "No vless, vmess, trojan or ss link found" }
        return when (link.substringBefore("://").lowercase()) {
            "vmess" -> vmess(link)
            "ss" -> shadowsocks(link)
            else -> vlessOrTrojan(link)
        }
    }

    private fun vlessOrTrojan(link: String): ImportedNode {
        val protocol = link.substringBefore("://").lowercase()
        val body = link.substringAfter("://").substringBefore('#')
        val authority = body.substringBefore('?').trimEnd('/')
        require('@' in authority) { "Link has no user ID or password" }
        val secret = decode(authority.substringBeforeLast('@'))
        val (host, port) = hostPort(authority.substringAfterLast('@'))
        val query = query(body)

        val settings = JSONObject().put("address", host).put("port", port)
        if (protocol == "vless") {
            settings.put("id", secret).put("encryption", query["encryption"] ?: "none")
            query["flow"]?.let { settings.put("flow", it) }
        } else {
            settings.put("password", secret)
        }
        // Trojan links imply TLS when they do not say otherwise.
        val security = query["security"] ?: if (protocol == "trojan") "tls" else "none"
        return node(link, host, protocol, settings, stream(query, security))
    }

    private fun vmess(link: String): ImportedNode {
        val json = JSONObject(base64(link.substringAfter("://").substringBefore('#')))
        fun field(key: String) = json.optString(key).takeIf { it.isNotEmpty() }

        val host = requireNotNull(field("add")) { "vmess link has no address" }
        val settings = JSONObject()
            .put("address", host)
            .put("port", port(json.optString("port")))
            .put("id", requireNotNull(field("id")) { "vmess link has no ID" })
            .put("security", field("scy") ?: "auto")

        val network = field("net") ?: "tcp"
        val query = buildMap {
            put("type", network)
            for (key in listOf("host", "path", "sni", "alpn", "fp")) field(key)?.let { put(key, it) }
            // vmess reuses "path" and "type" with a different meaning per transport.
            if (network == "grpc") {
                field("path")?.let { put("serviceName", it) }
                field("type")?.let { put("mode", it) }
                field("host")?.let { put("authority", it) }
            } else if (network == "xhttp") {
                field("type")?.let { put("mode", it) }
            } else {
                field("type")?.let { put("headerType", it) }
            }
        }
        val security = if (field("tls") == "tls") "tls" else "none"
        val name = field("ps") ?: host
        return node(link, host, "vmess", settings, stream(query, security)).copy(name = name)
    }

    private fun shadowsocks(link: String): ImportedNode {
        var body = link.substringAfter("://").substringBefore('#')
        require("plugin=" !in body) { "Shadowsocks plugins are not supported" }
        body = body.substringBefore('?').trimEnd('/')
        // Legacy form: the whole "method:password@host:port" is base64.
        if ('@' !in body) body = base64(body)
        require('@' in body) { "Invalid ss link" }

        var user = body.substringBeforeLast('@')
        user = if (':' in user) decode(user) else base64(decode(user))
        require(':' in user) { "ss link has no method and password" }
        val (host, port) = hostPort(body.substringAfterLast('@'))

        val settings = JSONObject()
            .put("address", host)
            .put("port", port)
            .put("method", user.substringBefore(':'))
            .put("password", user.substringAfter(':'))
        return node(link, host, "shadowsocks", settings, null)
    }

    private fun stream(query: Map<String, String>, security: String): JSONObject {
        require(query["allowInsecure"] !in setOf("1", "true")) {
            "This link disables certificate checks (allowInsecure), which is not supported"
        }
        val network = when (val type = query["type"] ?: "tcp") {
            "tcp", "raw" -> "raw"
            "ws", "grpc", "httpupgrade", "xhttp" -> type
            else -> throw IllegalArgumentException("Transport \"$type\" is not supported")
        }
        val stream = JSONObject().put("network", network).put("security", security)

        val transport = JSONObject()
        when (network) {
            "raw" -> if (query["headerType"] == "http") {
                val request = JSONObject().put("path", list(query["path"] ?: "/"))
                query["host"]?.let { request.put("headers", JSONObject().put("Host", list(it))) }
                transport.put("header", JSONObject().put("type", "http").put("request", request))
            }
            "grpc" -> {
                transport.put("serviceName", query["serviceName"].orEmpty())
                transport.put("multiMode", query["mode"] == "multi")
                query["authority"]?.let { transport.put("authority", it) }
            }
            else -> {
                query["path"]?.let { transport.put("path", it) }
                query["host"]?.let { transport.put("host", it) }
                if (network == "xhttp") {
                    query["mode"]?.let { transport.put("mode", it) }
                    query["extra"]?.let { transport.put("extra", JSONObject(it)) }
                }
            }
        }
        if (transport.length() > 0) stream.put("${network}Settings", transport)

        if (security == "tls" || security == "reality") {
            val tls = JSONObject()
            query["sni"]?.let { tls.put("serverName", it) }
            query["fp"]?.let { tls.put("fingerprint", it) }
            if (security == "tls") {
                query["alpn"]?.let { tls.put("alpn", list(it)) }
                query["ech"]?.let { tls.put("echConfigList", it) }
                query["pcs"]?.let { tls.put("pinnedPeerCertSha256", it) }
                query["vcn"]?.let { tls.put("verifyPeerCertByName", it) }
            } else {
                tls.put("publicKey", requireNotNull(query["pbk"]) { "REALITY link has no public key" })
                query["sid"]?.let { tls.put("shortId", it) }
                query["spx"]?.let { tls.put("spiderX", it) }
                query["pqv"]?.let { tls.put("mldsa65Verify", it) }
            }
            stream.put("${security}Settings", tls)
        } else {
            require(security == "none") { "Security \"$security\" is not supported" }
        }
        return stream
    }

    private fun node(
        link: String, host: String, protocol: String, settings: JSONObject, stream: JSONObject?
    ): ImportedNode {
        val outbound = JSONObject().put("protocol", protocol).put("settings", settings)
        stream?.let { outbound.put("streamSettings", it) }
        val fragment = link.substringAfter('#', "")
        val name = runCatching { decode(fragment) }.getOrDefault(fragment)
        return ImportedNode(name.ifBlank { host }, outbound)
    }

    private fun query(body: String): Map<String, String> =
        body.substringAfter('?', "").split('&')
            .filter { '=' in it }
            .associate { it.substringBefore('=') to decode(it.substringAfter('=')) }
            .filterValues { it.isNotEmpty() }

    private fun hostPort(value: String): Pair<String, Int> {
        val host = value.substringBeforeLast(':').removePrefix("[").removeSuffix("]")
        require(':' in value && host.isNotEmpty()) { "Link has no server address and port" }
        return host to port(value.substringAfterLast(':'))
    }

    private fun port(value: String): Int =
        requireNotNull(value.toIntOrNull()?.takeIf { it in 1..65535 }) { "Invalid port" }

    private fun list(csv: String) = JSONArray(csv.split(',').map { it.trim() })

    // Percent-decoding only: a literal "+" stays a "+".
    private fun decode(value: String): String =
        URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")

    private fun base64(value: String): String {
        val normalized = value.trim().trimEnd('/', '=').replace('-', '+').replace('_', '/')
        return String(Base64.getDecoder().decode(normalized), Charsets.UTF_8)
    }
}
